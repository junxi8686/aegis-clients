package com.aegis.chat.net

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aegis.chat.data.MessageStatus
import com.aegis.chat.ui.ChatSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * End-to-end chat flows against one real backend (1.2.0 contract): two real
 * accounts, REST + WebSocket, read receipts, presence, friend verification and
 * room member management.
 *
 * Opt-in and skipped by default (`CHATUI_LIVE_BASE_URL`). Point it at a
 * throwaway local server only — it registers accounts and creates rooms.
 *
 * ```
 * $env:CHATUI_LIVE_BASE_URL="http://127.0.0.1:18080"
 * ```
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class LiveChatFlowTest {

    private fun requireBaseUrl(): String {
        val base = System.getenv("CHATUI_LIVE_BASE_URL")
        assumeTrue("CHATUI_LIVE_BASE_URL not set; skipping live chat flow test", !base.isNullOrBlank())
        return base!!
    }

    private fun nickname(prefix: String): String =
        prefix + "_" + UUID.randomUUID().toString().replace("-", "").take(10)

    private fun clientMsgId(): String = "cmid-" + UUID.randomUUID().toString()

    /** Collects server events into a buffered channel so tests can await one. */
    private class EventPump(client: WsClient, scope: CoroutineScope) {
        private val channel = Channel<ServerEvent>(Channel.UNLIMITED)
        private val job = scope.launch {
            client.events().collect { event -> channel.send(event) }
        }

        suspend fun await(
            timeoutMs: Long = 20_000,
            predicate: (ServerEvent) -> Boolean,
        ): ServerEvent = withTimeout(timeoutMs) {
            while (true) {
                val event = channel.receive()
                if (predicate(event)) return@withTimeout event
            }
            // Unreachable: the loop only exits through the return above or the
            // timeout cancellation. Kept so the lambda has a ServerEvent type.
            throw IllegalStateException("unreachable")
        }

        fun stop() {
            job.cancel()
        }
    }

    private suspend fun awaitCondition(timeoutMs: Long = 15_000, condition: () -> Boolean) {
        withTimeout(timeoutMs) {
            while (!condition()) delay(50)
        }
    }

    @Test
    fun realTwoAccountChatFlow() = runBlocking {
        val baseUrl = requireBaseUrl()
        val password = "secret123"
        val anonymous = ApiClient(baseUrl)

        // 1) Two real accounts.
        val nicknameA = nickname("flowA")
        val nicknameB = nickname("flowB")
        val accountA = anonymous.register(nicknameA, password)
        val accountB = anonymous.register(nicknameB, password)
        val apiA = ApiClient(baseUrl, tokenProvider = { accountA.token })
        val apiB = ApiClient(baseUrl, tokenProvider = { accountB.token })
        println("LIVE registered A=${accountA.user.id}/${accountA.user.nickname} B=${accountB.user.id}/${accountB.user.nickname}")

        // Backend 1.2.0 only allows a DM between friends: verify first.
        LiveTestSupport.becomeFriends(apiA, apiB, nicknameA, nicknameB)

        // 2) A creates a real channel (creator is the only member).
        val channel = apiA.createRoom("频道-" + UUID.randomUUID().toString().take(6))
        assertEquals("channel", channel.kind)
        assertEquals(1, channel.members.size)
        println("LIVE channel -> id=${channel.id} name=${channel.name} members=${channel.members.size}")

        // 3) …and a DM with B by nickname.
        val dm = apiA.openDirectMessage(nicknameB)
        assertEquals("dm", dm.kind)
        assertEquals(2, dm.members.size)
        assertTrue(dm.members.any { it.nickname.equals(nicknameB, ignoreCase = true) })
        val bRooms = apiB.rooms()
        assertTrue("B sees the DM created by A", bRooms.any { it.id == dm.id && it.kind == "dm" })
        println("LIVE dm -> id=${dm.id} name=${dm.name} B rooms=${bRooms.size}")

        // 4) Both accounts subscribe to the real WebSocket.
        val eventsA = EventPump(WsClient(baseUrl) { accountA.token }, this)
        val eventsB = EventPump(WsClient(baseUrl) { accountB.token }, this)
        eventsA.await { it is ServerEvent.Connected }
        eventsB.await { it is ServerEvent.Connected }
        println("LIVE ws connected for both accounts")

        // 5) A sends, B receives over WS and also pulls over REST.
        val firstText = "你好 B，这是 A 的第一条消息"
        val message1 = apiA.sendMessage(dm.id, firstText, clientMsgId())
        val receivedB = eventsB.await { event ->
            event is ServerEvent.Message && event.message.id == message1.id
        } as ServerEvent.Message
        assertEquals(firstText, receivedB.message.text)
        assertEquals(dm.id, receivedB.message.roomId)
        val bPulled = apiB.messages(dm.id, afterSeq = 0, limit = 50)
        assertTrue("B GET messages contains A's message", bPulled.messages.any { it.id == message1.id })
        println("LIVE A send -> seq=${message1.seq}; B ws seq=${receivedB.message.seq}; B pull=${bPulled.messages.size} messages")

        // 6) `clientMsgId` is idempotent.
        val resent = apiA.sendMessage(dm.id, firstText, message1.clientMsgId!!)
        assertEquals(message1.id, resent.id)
        assertEquals(1, apiA.messages(dm.id, 0, 50).messages.count { it.id == message1.id })
        println("LIVE clientMsgId idempotent -> resent returns ${resent.id}")

        // 7) B replies with a real replyToId quote.
        val reply = apiB.sendMessage(dm.id, "收到，B 回复 A", clientMsgId(), replyToId = message1.id)
        assertEquals(message1.id, reply.replyToId)
        eventsA.await { event -> event is ServerEvent.Message && event.message.id == reply.id }
        println("LIVE reply -> ${reply.id} replyToId=${reply.replyToId}")

        // 8) A edits its own message; B sees the edit over WS.
        val editedText = "你好 B（A 已编辑）"
        val edited = apiA.editMessage(message1.id, editedText)
        assertNotNull("edit must set editedAt", edited.editedAt)
        assertEquals(editedText, edited.text)
        eventsB.await { event ->
            event is ServerEvent.Edited && event.message.id == message1.id &&
                event.message.text == editedText
        }
        println("LIVE edit -> editedAt=${edited.editedAt}")

        // 9) Delete scope semantics.
        apiB.deleteMessage(reply.id, scope = "me")
        assertTrue("B no longer sees its own reply", apiB.messages(dm.id, 0, 50).messages.none { it.id == reply.id })
        assertTrue("A still sees B's reply", apiA.messages(dm.id, 0, 50).messages.any { it.id == reply.id })
        val forbiddenDelete = runCatching { apiA.deleteMessage(reply.id, scope = "all") }.exceptionOrNull()
        assertTrue("deleting someone else's message is 403", forbiddenDelete is ApiException)
        assertEquals(403, (forbiddenDelete as ApiException).httpStatus)
        println("LIVE delete scope=me hides only for B; A scope=all denied (${forbiddenDelete.code})")

        // 10) Pin / unpin.
        val pinnedTarget = apiA.sendMessage(dm.id, "这条消息会被置顶", clientMsgId())
        apiA.pinMessage(pinnedTarget.id)
        assertTrue(apiA.pinnedMessages(dm.id).any { it.id == pinnedTarget.id && it.pinned })
        eventsA.await { event -> event is ServerEvent.Pinned && event.message.id == pinnedTarget.id }
        apiA.unpinMessage(pinnedTarget.id)
        assertTrue(apiA.pinnedMessages(dm.id).none { it.id == pinnedTarget.id })
        println("LIVE pin/unpin -> GET pinned reflects the real state")

        // 11) Pin permission is a server role policy (1.3.0): either denied with
        //     403 or allowed for members. The client only surfaces the backend
        //     answer, so accept both and keep the state consistent.
        val pinByB = runCatching { apiB.pinMessage(pinnedTarget.id) }.exceptionOrNull()
        if (pinByB is ApiException) {
            assertEquals(403, pinByB.httpStatus)
            println("LIVE pin permission -> B denied (${pinByB.code}: ${pinByB.message})")
        } else {
            apiB.unpinMessage(pinnedTarget.id)
            println("LIVE pin permission -> allowed by server role policy")
        }

        // 12) Forward into the channel; the server writes the original author.
        apiA.pinMessage(pinnedTarget.id)
        val forwarded = apiA.forwardMessage(pinnedTarget.id, channel.id)
        assertEquals(channel.id, forwarded.roomId)
        assertEquals(accountA.user.nickname, forwarded.forwardedFrom)
        assertTrue(apiA.messages(channel.id, 0, 50).messages.any { it.id == forwarded.id })
        println("LIVE forward -> ${forwarded.id} room=${forwarded.roomId} forwardedFrom=${forwarded.forwardedFrom}")

        // 13) Channel isolation: B is not a member until invited.
        val notMember = runCatching { apiB.messages(channel.id, 0, 50) }.exceptionOrNull()
        assertTrue(notMember is ApiException)
        assertEquals(403, (notMember as ApiException).httpStatus)
        println("LIVE channel isolation -> B denied (${notMember.code})")

        // 14) Delete for everyone.
        apiA.deleteMessage(pinnedTarget.id, scope = "all")
        eventsB.await { event ->
            event is ServerEvent.Deleted && event.messageId == pinnedTarget.id && event.scope == "all"
        }
        assertTrue(apiA.messages(dm.id, 0, 50).messages.none { it.id == pinnedTarget.id })
        assertTrue(apiA.pinnedMessages(dm.id).none { it.id == pinnedTarget.id })
        println("LIVE delete scope=all -> gone for everyone, pin cleared")

        // 15) afterSeq paging.
        val pageMessages = (1..3).map { index ->
            apiA.sendMessage(dm.id, "分页消息 $index", clientMsgId())
        }
        val afterFirst = apiA.messages(dm.id, afterSeq = pageMessages.first().seq, limit = 50)
        assertTrue(afterFirst.messages.none { it.seq <= pageMessages.first().seq })
        assertTrue(afterFirst.messages.any { it.seq == pageMessages.last().seq })
        val firstPage = apiA.messages(dm.id, afterSeq = 0, limit = 1)
        assertEquals(1, firstPage.messages.size)
        assertTrue(firstPage.lastSeq >= pageMessages.last().seq)
        println("LIVE paging -> afterSeq=${pageMessages.first().seq} returned ${afterFirst.messages.size}; limit=1 ok lastSeq=${firstPage.lastSeq}")

        // 16) Restart simulation.
        val reloginA = anonymous.login(nicknameA, password)
        val restarted = ApiClient(baseUrl, tokenProvider = { reloginA.token })
        val restoredRooms = restarted.rooms()
        assertTrue(
            "channels + DM survive a restart",
            restoredRooms.any { it.id == dm.id } && restoredRooms.any { it.id == channel.id },
        )
        val restoredHistory = restarted.messages(dm.id, afterSeq = 0, limit = 100)
        assertTrue(restoredHistory.messages.any { it.id == message1.id && it.text == editedText })
        println("LIVE restart -> rooms=${restoredRooms.size} dmHistory=${restoredHistory.messages.size}")

        eventsA.stop()
        eventsB.stop()
        println("LIVE two-account chat flow PASSED")
    }

    /**
     * Drives the real [ChatSession] (the class the Compose screens use) against
     * the live backend: room load, optimistic pending→sent send, WS receive,
     * edit/edited flag, pin, reply, delete-for-everyone and forward.
     */
    @Test
    fun realChatSessionOptimisticSendAndRealtimeUpdates() = runBlocking {
        val baseUrl = requireBaseUrl()
        val password = "secret123"
        val anonymous = ApiClient(baseUrl)
        val nicknameA = nickname("sessA")
        val nicknameB = nickname("sessB")
        val accountA = anonymous.register(nicknameA, password)
        val accountB = anonymous.register(nicknameB, password)
        val apiA = ApiClient(baseUrl, tokenProvider = { accountA.token })
        val apiB = ApiClient(baseUrl, tokenProvider = { accountB.token })
        LiveTestSupport.becomeFriends(apiA, apiB, nicknameA, nicknameB)
        val dm = apiA.openDirectMessage(nicknameB)

        val session = ChatSession(
            baseUrl = baseUrl,
            actor = StoredAccount(accountA.user.id, accountA.user.nickname, accountA.token, "刚刚"),
        )
        val listenJob = launch { session.listen() }
        try {
            awaitCondition { session.wsConnected }
            assertNull("GET /rooms must succeed", session.refreshRooms())
            val dmRoom = session.rooms.first { it.id == dm.id }
            assertNull("room history must load", session.openRoom(dmRoom))
            println("LIVE session -> room=${dm.id} memberCount=${dmRoom.members.size} wsConnected=${session.wsConnected}")

            assertNull("send must succeed", session.send("session hello"))
            val sent = session.messages.single()
            assertEquals(MessageStatus.Sent, sent.status)
            assertTrue("server id must replace the local id", !sent.id.startsWith("local-"))
            assertTrue(sent.seq > 0)
            assertTrue(apiB.messages(dm.id, 0, 50).messages.any { it.text == "session hello" })
            println("LIVE session optimistic send -> id=${sent.id} seq=${sent.seq} status=${sent.status}")

            val fromB = apiB.sendMessage(dm.id, "B 通过 WS 推送", clientMsgId())
            awaitCondition { session.messages.any { it.id == fromB.id } }
            println("LIVE session ws receive -> ${fromB.id}")

            assertNull(session.editMessage(sent.id, "session hello v2"))
            val edited = session.messages.first { it.id == sent.id }
            assertTrue("edited flag comes from editedAt", edited.edited)
            assertNull(session.setPinned(sent.id, true))
            assertTrue(session.pinned.any { it.id == sent.id })
            assertNull(session.setPinned(sent.id, false))
            assertTrue(session.pinned.none { it.id == sent.id })
            println("LIVE session edit/pin -> text=${edited.text} edited=${edited.edited}")

            assertNull(session.send("session reply", replyToId = fromB.id))
            val reply = session.messages.last { it.text == "session reply" }
            assertEquals(fromB.id, reply.replyToId)
            assertNull(session.deleteMessage(sent.id, forEveryone = true))
            assertTrue("deleted-for-all disappears locally", session.messages.none { it.id == sent.id })
            println("LIVE session reply/delete -> reply=${reply.id} replyTo=${reply.replyToId}")

            val channel = apiA.createRoom("转发目标-" + UUID.randomUUID().toString().take(6))
            assertNull(session.forwardMessage(fromB.id, channel.id))
            val forwarded = apiA.messages(channel.id, 0, 50).messages
            assertTrue(forwarded.any { it.forwardedFrom == accountB.user.nickname })
            println("LIVE session forward -> forwardedFrom=${accountB.user.nickname} room=${channel.id}")
        } finally {
            listenJob.cancel()
        }
        println("LIVE chat session flow PASSED")
    }

    /**
     * Task-15 endpoints end to end: friend verification gate -> DM, read
     * receipts (the ✓✓ data), presence, room member add/remove, block/unblock
     * and delete-friend.
     */
    @Test
    fun realReceiptsPresenceFriendsAndMembers() = runBlocking {
        val baseUrl = requireBaseUrl()
        val password = "secret123"
        val anonymous = ApiClient(baseUrl)
        val nicknameA = nickname("recA")
        val nicknameB = nickname("recB")
        val accountA = anonymous.register(nicknameA, password)
        val accountB = anonymous.register(nicknameB, password)
        val apiA = ApiClient(baseUrl, tokenProvider = { accountA.token })
        val apiB = ApiClient(baseUrl, tokenProvider = { accountB.token })

        // 1) DM is friend-gated: refused until the request is accepted.
        val deniedDm = runCatching { apiA.openDirectMessage(nicknameB) }.exceptionOrNull()
        assertTrue("DM before friendship is refused", deniedDm is ApiException)
        println("LIVE dm gate -> ${(deniedDm as ApiException).code}")

        val request = apiA.sendFriendRequest(nicknameB, "你好，我是 A")
        val incoming = apiB.friendRequests("in")
        assertTrue(incoming.any { it.id == request.id && it.isPending })
        apiB.acceptFriendRequest(request.id)
        assertTrue(apiA.friends().any { it.nickname.equals(nicknameB, ignoreCase = true) })
        assertTrue(apiB.friends().any { it.nickname.equals(nicknameA, ignoreCase = true) })
        println("LIVE friend verification -> accepted, both friend lists contain each other")

        val dm = apiA.openDirectMessage(nicknameB)
        val eventsA = EventPump(WsClient(baseUrl) { accountA.token }, this)
        val eventsB = EventPump(WsClient(baseUrl) { accountB.token }, this)
        eventsA.await { it is ServerEvent.Connected }
        eventsB.await { it is ServerEvent.Connected }

        // 2) Read receipts: B reads A's message -> A sees B's cursor + WS event.
        val message = apiA.sendMessage(dm.id, "read me", clientMsgId())
        eventsB.await { it is ServerEvent.Message && it.message.id == message.id }
        apiB.markRead(dm.id, message.seq)
        val reads = apiA.roomReads(dm.id)
        assertTrue(reads.any { it.userId == accountB.user.id && it.lastSeq >= message.seq })
        val readEvent = eventsA.await { event ->
            event is ServerEvent.Read && event.roomId == dm.id && event.userId == accountB.user.id
        } as ServerEvent.Read
        assertTrue(readEvent.lastSeq >= message.seq)
        println("LIVE receipts -> B lastSeq=${readEvent.lastSeq} (double tick source)")

        // 3) Presence: room presence reports the online member.
        val presence = apiA.roomPresence(dm.id)
        assertTrue("B is reported online", accountB.user.id in presence)
        println("LIVE presence -> online ids=$presence")

        // 4) Member management: invite B into A's channel, then remove B.
        val channel = apiA.createRoom("成员测试-" + UUID.randomUUID().toString().take(6))
        val withB = apiA.addRoomMember(channel.id, nicknameB)
        val members = apiA.roomMembers(channel.id)
        assertTrue(members.any { it.id == accountB.user.id })
        assertTrue("B now sees the channel", apiB.rooms().any { it.id == channel.id })
        assertEquals(2, members.size)
        println("LIVE members -> invited=${withB != null} members=${members.map { it.nickname }}")

        eventsB.await { event -> event is ServerEvent.Members && event.roomId == channel.id }
        apiA.removeRoomMember(channel.id, nicknameB)
        // The removed account is no longer a room member, so the broadcast goes
        // to the remaining members (A); B notices through its room list instead.
        eventsA.await { event ->
            event is ServerEvent.MemberLeft && event.roomId == channel.id &&
                event.userId == accountB.user.id
        }
        assertTrue(apiB.rooms().none { it.id == channel.id })
        println("LIVE members -> B removed, member_left received by A; B's room list no longer has it")

        // 5) Block: A can no longer message B; unblock restores it.
        apiB.blockUser(nicknameA)
        val blocked = runCatching { apiA.sendMessage(dm.id, "blocked?", clientMsgId()) }.exceptionOrNull()
        assertTrue("blocked send is refused", blocked is ApiException)
        assertEquals(403, (blocked as ApiException).httpStatus)
        println("LIVE block -> ${blocked.code}")
        apiB.unblockUser(nicknameA)
        apiA.sendMessage(dm.id, "unblocked", clientMsgId())
        println("LIVE block -> unblocked and message accepted")

        // 6) Deleting the friend removes both sides.
        apiB.deleteFriend(nicknameA)
        assertTrue(apiA.friends().isEmpty())
        println("LIVE friend delete -> both sides removed")

        eventsA.stop()
        eventsB.stop()
        println("LIVE receipts/presence/friends/members flow PASSED")
    }
}
