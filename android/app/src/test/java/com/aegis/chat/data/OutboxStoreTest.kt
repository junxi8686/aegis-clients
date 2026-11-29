package com.aegis.chat.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aegis.chat.net.ApiException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The outgoing queue's state machine: enqueue → attempt → reconcile, the
 * 10s/30s/2min/10min backoff, permanent failures, restart recovery, and the
 * "one row per clientMsgId" guarantee the server idempotency relies on.
 */
class OutboxStoreTest {

    private var now = 1_000L

    private fun store(storage: OutboxStorage = MemoryOutboxStorage()): OutboxStore =
        OutboxStore(storage) { now }

    private fun entry(
        clientMsgId: String,
        roomId: String = "r_1",
        text: String = "hello",
        createdAt: Long = 100L,
        kind: String? = null,
    ) = OutboxEntry(
        clientMsgId = clientMsgId,
        roomId = roomId,
        text = text,
        kind = kind,
        createdAt = createdAt,
    )

    private fun api(code: String, message: String = code, status: Int = 0, retryAfter: Int = 0) =
        ApiException(code, message, status, retryAfter)

    // -- Enqueue / de-duplication --------------------------------------------

    @Test
    fun `same clientMsgId never enters the queue twice`() {
        val queue = store()
        assertTrue(queue.enqueue(entry("c1")))
        // A double tap / repeated enqueue is a no-op, not a second message.
        assertFalse(queue.enqueue(entry("c1", text = "hello again")))
        assertEquals(1, queue.all().size)
        assertEquals("hello", queue.get("c1")?.text)
    }

    @Test
    fun `successful attempt removes the row`() {
        val queue = store()
        queue.enqueue(entry("c1"))
        val claimed = queue.claimIfHead("c1", now)
        assertNotNull(claimed)
        assertEquals(OutboxState.Sending, claimed!!.state)
        assertTrue(queue.markSent("c1"))
        assertTrue(queue.all().isEmpty())
        assertFalse(queue.markSent("c1"))
    }

    // -- Backoff --------------------------------------------------------------

    @Test
    fun `retryable failures walk 10s 30s 2min 10min then give up`() {
        val queue = store()
        queue.enqueue(entry("c1"))
        assertEquals(OutboxState.Sending, queue.claimIfHead("c1", now)!!.state)

        val backoff = listOf(10_000L, 30_000L, 120_000L, 600_000L)
        backoff.forEachIndexed { index, delay ->
            now += 1
            val failed = queue.markFailure("c1", "无法连接服务器", retryable = true, now = now)!!
            assertEquals(OutboxState.Queued, failed.state)
            assertEquals(index + 1, failed.attempts)
            assertEquals(now + delay, failed.nextAttemptAt)
            // Not due yet: the pump must not hammer the server.
            assertNull(queue.nextDue(now))
            assertEquals(delay, queue.nextWakeAtMillis(now))
            now += delay
            assertEquals(OutboxState.Sending, queue.claim("c1", now)!!.state)
        }

        // Fifth failure: automatic retries stop, the bubble offers a manual one.
        val given = queue.markFailure("c1", "无法连接服务器", retryable = true, now = now)!!
        assertEquals(OutboxState.Failed, given.state)
        assertEquals(OutboxPolicy.MAX_ATTEMPTS, given.attempts)
        assertEquals(0L, given.nextAttemptAt)
        assertNull(queue.nextDue(now + 7 * 24 * 60 * 60 * 1000L))
        assertEquals(-1L, queue.nextWakeAtMillis(now))
    }

    @Test
    fun `non retryable failure is permanent until the user retries`() {
        val queue = store()
        queue.enqueue(entry("c1"))
        queue.claimIfHead("c1", now)
        val failed = queue.markFailure("c1", "你不是这个会话的成员", retryable = false, now = now)!!
        assertEquals(OutboxState.Permanent, failed.state)
        assertEquals(1, failed.attempts)
        assertEquals("你不是这个会话的成员", failed.lastError)
        assertNull(queue.nextDue(now))

        val retried = queue.retryNow("c1")!!
        assertEquals(OutboxState.Queued, retried.state)
        assertEquals(0, retried.attempts)
        assertNull(retried.lastError)
        assertEquals("c1", queue.nextDue(now)?.clientMsgId)
    }

    @Test
    fun `transport errors retry but a rejected 4xx does not`() {
        assertTrue(OutboxPolicy.isRetryable(api("NETWORK", "offline")))
        assertTrue(OutboxPolicy.isRetryable(api("TIMEOUT", "timeout")))
        assertTrue(OutboxPolicy.isRetryable(api("BAD_RESPONSE", "garbage")))
        assertTrue(OutboxPolicy.isRetryable(api("INTERNAL", "boom", 500)))
        assertTrue(OutboxPolicy.isRetryable(api("RATE_LIMITED", "slow down", 429)))
        assertTrue(OutboxPolicy.isRetryable(api("TIMEOUT", "server timeout", 408)))
        assertFalse(OutboxPolicy.isRetryable(api("INVALID_PARAMETER", "bad", 400)))
        assertFalse(OutboxPolicy.isRetryable(api("FORBIDDEN", "no", 403)))
        assertFalse(OutboxPolicy.isRetryable(api("ROOM_NOT_FOUND", "gone", 404)))
        assertFalse(OutboxPolicy.isRetryable(api("CONFLICT", "clash", 409)))
        assertFalse(OutboxPolicy.isRetryable(api("FILE_TOO_LARGE", "big", 413)))
        // Client-side refusals: retrying the identical request cannot help.
        assertFalse(OutboxPolicy.isRetryable(api("E2EE_UNAVAILABLE", "no key")))
        assertFalse(OutboxPolicy.isRetryable(api("ATTACHMENT_LOST", "bytes gone")))
        assertFalse(OutboxPolicy.isRetryable(api("CERT_PIN_MISMATCH", "pin")))
    }

    // -- Ordering -------------------------------------------------------------

    @Test
    fun `a room head blocks younger messages so history cannot be reordered`() {
        val queue = store()
        queue.enqueue(entry("c1", createdAt = 100))
        queue.enqueue(entry("c2", createdAt = 200))
        queue.enqueue(entry("c3", roomId = "r_2", createdAt = 150))

        // c2 is younger than c1 → it may not overtake it.
        assertNull(queue.claimIfHead("c2", now))
        assertEquals("c1", queue.claimIfHead("c1", now)!!.clientMsgId)
        // Another room is not blocked by r_1's head.
        assertEquals("c3", queue.claimIfHead("c3", now)!!.clientMsgId)

        // While c1 is in flight/backoff, c2 still waits: same room, older first.
        queue.markFailure("c1", "offline", retryable = true, now = now)
        assertNull(queue.claimIfHead("c2", now))
        assertNull(queue.nextDue(now))
        now += OutboxPolicy.backoffMillis(1)
        assertEquals("c1", queue.nextDue(now)!!.clientMsgId)
    }

    // -- Restart --------------------------------------------------------------

    @Test
    fun `a killed process resumes the queue in createdAt order`() {
        val storage = MemoryOutboxStorage()
        val before = OutboxStore(storage) { now }
        before.enqueue(entry("c2", createdAt = 200))
        before.enqueue(entry("c1", createdAt = 100))
        before.enqueue(entry("c3", roomId = "r_2", createdAt = 300))
        // The process dies with c1 on the wire: its state is still Sending.
        before.claim("c1", now)
        assertEquals(OutboxState.Sending, storage.load().first { it.clientMsgId == "c1" }.state)

        val after = OutboxStore(storage) { now }
        assertEquals(listOf("c1", "c2", "c3"), after.all().map { it.clientMsgId })
        // Caught mid-attempt = due again; the server's clientMsgId idempotency
        // turns the repeated POST into the same stored message.
        assertEquals(OutboxState.Queued, after.get("c1")?.state)
        assertEquals("c1", after.nextDue(now)?.clientMsgId)
        // Everything else survived untouched, including a retry window.
        assertEquals(3, after.all().size)
    }

    @Test
    fun `backoff window survives a restart`() {
        val storage = MemoryOutboxStorage()
        val before = OutboxStore(storage) { now }
        before.enqueue(entry("c1"))
        before.claimIfHead("c1", now)
        before.markFailure("c1", "offline", retryable = true, now = now)

        val after = OutboxStore(storage) { now }
        assertEquals(1, after.get("c1")?.attempts)
        // Not due yet — a restart must not turn into an immediate retry storm.
        assertNull(after.nextDue(now))
        now += OutboxPolicy.backoffMillis(1)
        assertEquals("c1", after.nextDue(now)?.clientMsgId)
    }

    // -- List badge -----------------------------------------------------------

    @Test
    fun `failed counts feed the per conversation red dot`() {
        val queue = store()
        queue.enqueue(entry("c1"))
        queue.enqueue(entry("c2"))
        queue.enqueue(entry("c3", roomId = "r_2"))
        queue.enqueue(entry("c4", roomId = "r_2"))
        assertEquals(emptyMap<String, Int>(), queue.failedCounts())

        queue.claimIfHead("c1", now)
        queue.markFailure("c1", "forbidden", retryable = false, now = now)
        queue.claimIfHead("c3", now)
        queue.markFailure("c3", "offline", retryable = true, now = now)

        // Only the permanently failed row keeps the dot; a queued retry does not.
        assertEquals(mapOf("r_1" to 1), queue.failedCounts())
    }

    // -- Bubble projection ----------------------------------------------------

    @Test
    fun `queued rows project to pending bubbles and failures keep the reason`() {
        val queue = store()
        queue.enqueue(entry("c1", text = "hi"))
        val pending = queue.get("c1")!!.toLocalMessage("u_me", "10:00")
        assertEquals("local-c1", pending.id)
        assertEquals(MessageStatus.Pending, pending.status)
        assertEquals("hi", pending.text)
        assertEquals("u_me", pending.senderId)
        assertTrue(pending.mine)
        assertNull(pending.failureReason)

        queue.claimIfHead("c1", now)
        now += 1
        val retrying = queue.markFailure("c1", "无法连接服务器", retryable = true, now = now)!!
        val retryingRow = retrying.toLocalMessage("u_me", "10:00")
        assertEquals(MessageStatus.Pending, retryingRow.status)
        assertEquals("第 1/5 次失败，稍后自动重试", retryingRow.failureReason)

        val dead = queue.markFailure("c1", "没有权限", retryable = false, now = now)!!
        val deadRow = dead.toLocalMessage("u_me", "10:00")
        assertEquals(MessageStatus.Failed, deadRow.status)
        assertEquals("没有权限", deadRow.failureReason)
    }

    @Test
    fun `local ids round trip so the ui can address a queued row`() {
        val queue = store()
        queue.enqueue(entry("cmid-7"))
        val row = queue.get("cmid-7")!!.toLocalMessage("u_me", "10:00")
        assertTrue(row.id.startsWith(OutboxEntry.LOCAL_ID))
        assertEquals("cmid-7", row.id.removePrefix(OutboxEntry.LOCAL_ID))
    }

    @Test
    fun `attachments project their local bytes and upload state`() {
        val queue = store()
        queue.enqueue(entry("c1", kind = "image"))
        queue.claimIfHead("c1", now)
        val row = queue.get("c1")!!.toLocalMessage(
            myId = "u_me",
            timeLabel = "10:00",
            localBytes = byteArrayOf(1, 2, 3),
            uploading = true,
        )
        assertEquals("image", row.kind)
        assertTrue(row.attachmentUploading)
        assertEquals(3, row.localImageBytes?.size)
        assertNull(row.localFileBytes)
    }
}

/**
 * The real SQLite backend: the queue must survive a process restart on disk and
 * stay scoped to one (server, account) pair.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class OutboxSqliteStorageTest {

    private lateinit var context: Context

    @org.junit.Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        SqliteOutboxStorage(context, "s_1", "u_1").clear()
        SqliteOutboxStorage(context, "s_1", "u_2").clear()
    }

    private fun storage(serverId: String = "s_1", accountId: String = "u_1") =
        SqliteOutboxStorage(context, serverId, accountId)

    private fun entry(clientMsgId: String, roomId: String = "r_1", createdAt: Long = 100L) =
        OutboxEntry(
            clientMsgId = clientMsgId,
            roomId = roomId,
            text = "queued-$clientMsgId",
            requireEncryption = true,
            createdAt = createdAt,
        )

    @Test
    fun `rows and their retry window survive a new store instance`() {
        val first = OutboxStore(storage()) { 1_000L }
        first.enqueue(entry("c1"))
        first.enqueue(entry("c2", createdAt = 200L))
        first.claimIfHead("c1", 1_000L)
        first.markFailure("c1", "无法连接服务器", retryable = true, now = 1_000L)

        val second = OutboxStore(storage()) { 1_000L }
        assertEquals(listOf("c1", "c2"), second.all().map { it.clientMsgId })
        val restored = second.get("c1")!!
        assertEquals("queued-c1", restored.text)
        assertTrue(restored.requireEncryption)
        assertEquals("无法连接服务器", restored.lastError)
        assertEquals(1, restored.attempts)
        // The 10s window is persisted: a restart is not a free retry.
        assertEquals(11_000L, restored.nextAttemptAt)
        assertNull(second.nextDue(1_000L))
        assertEquals("c1", second.nextDue(11_000L)?.clientMsgId)
    }

    @Test
    fun `the primary key keeps one row per clientMsgId`() {
        val first = OutboxStore(storage()) { 1_000L }
        assertTrue(first.enqueue(entry("c1")))
        assertFalse(OutboxStore(storage()) { 1_000L }.enqueue(entry("c1")))

        val second = OutboxStore(storage()) { 1_000L }
        assertEquals(1, second.all().size)

        second.markSent("c1")
        assertEquals(0, OutboxStore(storage()) { 1_000L }.all().size)
    }

    @Test
    fun `accounts and servers never mix`() {
        OutboxStore(storage()) { 1_000L }.enqueue(entry("c1"))
        assertTrue(OutboxStore(storage(accountId = "u_2")) { 1_000L }.all().isEmpty())
        assertTrue(OutboxStore(storage(serverId = "s_2")) { 1_000L }.all().isEmpty())
        assertEquals(1, OutboxStore(storage()) { 1_000L }.all().size)
    }

    @Test
    fun `a row caught mid-attempt is retried after the restart`() {
        val queue = OutboxStore(storage()) { 1_000L }
        queue.enqueue(entry("c1"))
        queue.claimIfHead("c1", 1_000L)
        assertEquals(OutboxState.Sending, storage().load().single().state)

        val restarted = OutboxStore(storage()) { 1_000L }
        assertEquals(OutboxState.Queued, restarted.get("c1")?.state)
        assertEquals("c1", restarted.nextDue(1_000L)?.clientMsgId)
    }
}
