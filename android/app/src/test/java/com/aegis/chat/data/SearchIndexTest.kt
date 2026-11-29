package com.aegis.chat.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aegis.chat.e2ee.MemorySecretStore
import com.aegis.chat.net.RoomDto
import com.aegis.chat.net.RoomMember
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID
import kotlin.system.measureNanoTime

/**
 * Encrypted cross-conversation index: CJK bigram matching, incremental
 * add/edit/delete, per-record AES-GCM sealing and the 10k-message budget.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SearchIndexTest {

    private lateinit var context: Context
    private lateinit var cache: ChatCache
    private lateinit var dir: File
    private lateinit var secrets: MemorySecretStore
    private lateinit var index: SearchIndex

    private val serverId = "s_search"
    private val accountId = "u_search"
    private val roomId = "r_search"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dir = File(context.cacheDir, "search-index-${UUID.randomUUID()}").apply { mkdirs() }
        secrets = MemorySecretStore()
        cache = ChatCache(context, serverId, accountId)
        cache.clear()
        cache.saveRooms(listOf(room(roomId, "技术交流")))
        index = SearchIndex(context, serverId, accountId, secrets, dir).attach(cache)
    }

    @After
    fun tearDown() {
        index.close()
        cache.close()
        dir.deleteRecursively()
    }

    private fun room(id: String, name: String) = RoomDto(
        id = id,
        name = name,
        kind = "group",
        members = listOf(RoomMember(id = accountId, nickname = "我")),
        createdAt = "2026-10-25T12:00:00.000Z",
    )

    private fun message(
        id: String,
        seq: Long,
        text: String,
        roomId: String = this.roomId,
        kind: String? = null,
        createdAtMillis: Long = 1_760_000_000_000L + seq * 60_000,
        fileName: String? = null,
        durationMs: Long = 0L,
    ) = CachedMessage(
        id = id,
        roomId = roomId,
        seq = seq,
        senderId = "u_2",
        senderName = "小林",
        text = text,
        replyToId = null,
        replyToSender = null,
        replyToText = null,
        forwardedFrom = null,
        pinned = false,
        edited = false,
        // ChatCache 落库的是 `created_at`（ISO 串），读回时 createdAtMillis 由它派生
        // （ReadTracker.epochMillis）。只给 createdAtMillis、不给 ISO 串的 fixture
        // 过一遍 SQLite 会变成 0，时间范围过滤就会把三条都当成「时间未知」放过。
        createdAt = java.time.Instant.ofEpochMilli(createdAtMillis).toString(),
        createdAtMillis = createdAtMillis,
        clientMsgId = null,
        kind = kind,
        attachmentId = if (kind == null) null else "att_$id",
        encrypted = false,
        notEncrypted = true,
        decryptFailed = false,
        status = MessageStatus.Sent,
        fileName = fileName,
        durationMs = durationMs,
    )

    private fun messageFile(): File = dir.listFiles()!!.first { it.name.endsWith(".idx") }

    @Test
    fun chineseBigramMatchesAndHighlights() {
        cache.saveMessages(
            listOf(
                message("m1", 1, "服务器保留多久？默认 30 天"),
                message("m2", 2, "明天开黑，三缺一"),
            ),
        )
        index.syncAll(cache)

        val outcome = index.search("服务")
        assertEquals(1, outcome.hits.size)
        val hit = outcome.hits.single()
        assertEquals("m1", hit.entry.messageId)
        assertEquals(SearchMessageType.Text, hit.entry.type)
        assertTrue("snippet should contain the match: ${hit.snippet}", hit.snippet.contains("服务"))
        assertTrue("match must be highlighted", hit.highlights.isNotEmpty())
        val painted = hit.highlights.map { hit.snippet.substring(it.first, it.last + 1) }
        assertTrue("highlight range must cover the bigram, got $painted", painted.contains("服务"))

        // Single character and Latin word queries both work.
        assertEquals(1, index.search("服").hits.size)
        assertEquals(1, index.search("开黑").hits.size)
        assertEquals(0, index.search("不存在的词").hits.size)
    }

    @Test
    fun latinQueryMatchesBySubstring() {
        cache.saveMessages(listOf(message("m1", 1, "deploy the Server tonight")))
        index.syncAll(cache)
        // Whole word hits through the posting list, the prefix falls back to a
        // linear verify and still matches.
        assertEquals(1, index.search("server").hits.size)
        assertEquals(1, index.search("serv").hits.size)
        assertEquals(1, index.search("tonight").hits.size)
    }

    @Test
    fun deleteRemovesMessageFromIndex() {
        cache.saveMessages(
            listOf(message("m1", 1, "服务器保留多久"), message("m2", 2, "服务器又挂了")),
        )
        index.syncAll(cache)
        assertEquals(2, index.search("服务").hits.size)

        cache.deleteMessage(roomId, "m1")
        assertTrue("cache write must mark the room dirty", index.hasPendingChanges())
        index.flushPending()

        val remaining = index.search("服务")
        assertEquals(1, remaining.hits.size)
        assertEquals("m2", remaining.hits.single().entry.messageId)
    }

    @Test
    fun editReplacesIndexedText() {
        cache.saveMessages(listOf(message("m1", 1, "旧的关键字")))
        index.syncAll(cache)
        assertEquals(1, index.search("关键字").hits.size)

        cache.saveMessage(message("m1", 1, "换成了新内容").copy(edited = true))
        index.flushPending()

        assertEquals(0, index.search("关键字").hits.size)
        assertEquals(1, index.search("新内容").hits.size)
    }

    @Test
    fun indexFileNeverContainsPlaintext() {
        val secretWord = "绝密关键词服务器"
        val secretToken = "s3cr3tToken"
        cache.saveMessages(
            listOf(
                message("m1", 1, "$secretWord 保留多久"),
                message("m2", 2, "token is $secretToken"),
            ),
        )
        index.syncAll(cache)
        assertEquals(1, index.search("绝密").hits.size)
        assertEquals(1, index.search("s3cr3t").hits.size)

        val raw = messageFile().readBytes()
        assertTrue("index file should not be empty", raw.size > 64)
        assertFalse(
            "UTF-8 plaintext leaked into the index file",
            String(raw, Charsets.UTF_8).contains("绝密"),
        )
        assertFalse(
            "latin plaintext leaked into the index file",
            String(raw, Charsets.ISO_8859_1).contains(secretToken),
        )
        assertTrue(
            "raw secret bytes found in the index file",
            indexOf(raw, secretWord.toByteArray(Charsets.UTF_8)) < 0,
        )
        assertTrue(
            "raw token bytes found in the index file",
            indexOf(raw, secretToken.toByteArray(Charsets.UTF_8)) < 0,
        )
        // Sanity: the plaintext really is in the cache, so the assertion above
        // is not vacuous.
        assertTrue(
            "cache no longer holds the message",
            cache.loadMessages(roomId).any { it.text.contains(secretWord) },
        )
    }

    @Test
    fun tamperedRecordIsDroppedInsteadOfCorruptingTheIndex() {
        cache.saveMessages(
            listOf(message("m1", 1, "服务器保留多久"), message("m2", 2, "服务器又挂了")),
        )
        index.syncAll(cache)
        assertEquals(2, index.stats().entries)

        // Flip one byte inside the last sealed record: GCM authentication must
        // reject that row without taking the rest of the file down.
        val file = messageFile()
        val raw = file.readBytes()
        raw[raw.size - 4] = (raw[raw.size - 4].toInt() xor 0xFF).toByte()
        file.writeBytes(raw)

        val reopened = SearchIndex(context, serverId, accountId, secrets, dir)
        try {
            assertEquals(1, reopened.stats().entries)
            assertEquals(1, reopened.search("服务").hits.size)
        } finally {
            reopened.close()
        }
    }

    @Test
    fun anotherAccountCannotReadTheIndex() {
        cache.saveMessages(listOf(message("m1", 1, "服务器保留多久")))
        index.syncAll(cache)
        val sealed = messageFile().readBytes()
        File(dir, "search_other_scope.idx").writeBytes(sealed)

        val foreign = SearchIndex(context, "other", "scope", secrets, dir)
        try {
            assertEquals(0, foreign.stats().entries)
            assertTrue(foreign.search("服务").hits.isEmpty())
        } finally {
            foreign.close()
        }
    }

    @Test
    fun filtersByTypeAndTimeWindow() {
        val now = 1_760_000_000_000L
        cache.saveMessages(
            listOf(
                message("m1", 1, "报告在服务器上", createdAtMillis = now - 2 * 24 * 60 * 60 * 1000L),
                message(
                    "m2",
                    2,
                    "服务器截图",
                    kind = "image",
                    fileName = "服务器拓扑.png",
                    createdAtMillis = now - 40L * 24 * 60 * 60 * 1000,
                ),
                message(
                    "m3",
                    3,
                    "服务器语音",
                    kind = "voice",
                    durationMs = 4_200,
                    // 400 天：落在 Week/Year 之外，Year 断言（[m1, m2]）才有区分度；
                    // 原来的 200 天在 365 天窗口内，Year 会连 m3 一起返回。
                    createdAtMillis = now - 400L * 24 * 60 * 60 * 1000,
                ),
            ),
        )
        index.syncAll(cache)

        assertEquals(3, index.search("服务").hits.size)
        assertEquals(
            setOf("m2"),
            index.search("服务", SearchFilters(types = setOf(SearchMessageType.Image)))
                .hits.map { it.entry.messageId }.toSet(),
        )
        assertEquals(
            setOf("m3"),
            index.search("服务", SearchFilters(types = setOf(SearchMessageType.Voice)))
                .hits.map { it.entry.messageId }.toSet(),
        )
        assertEquals(
            setOf("m1"),
            index.search("服务", SearchFilters(range = SearchTimeRange.Week, nowMillis = now))
                .hits.map { it.entry.messageId }.toSet(),
        )
        assertEquals(
            setOf("m1", "m2"),
            index.search("服务", SearchFilters(range = SearchTimeRange.Year, nowMillis = now))
                .hits.map { it.entry.messageId }.toSet(),
        )
        assertEquals(
            setOf("m1", "m2", "m3"),
            index.search("服务", SearchFilters(roomIds = setOf(roomId)))
                .hits.map { it.entry.messageId }.toSet(),
        )
        assertTrue(
            index.search("服务", SearchFilters(roomIds = setOf("r_elsewhere"))).hits.isEmpty(),
        )
    }

    @Test
    fun tenThousandMessagesSearchUnder200Millis() {
        val rooms = (0 until 4).map { room("r_perf_$it", "性能群 $it") }
        cache.saveRooms(rooms)
        val messages = ArrayList<CachedMessage>(10_000)
        for (position in 0 until 10_000) {
            val room = rooms[position % rooms.size]
            messages.add(
                message(
                    id = "perf-$position",
                    seq = position.toLong() + 1,
                    text = "第 $position 条消息：服务器保留策略需要确认，release 计划在 alpha 阶段复核。",
                    roomId = room.id,
                ),
            )
        }
        cache.saveMessages(messages)

        val syncNanos = measureNanoTime { index.syncAll(cache) }
        assertEquals(10_000, index.stats().entries)

        // First query pays the one-off posting-list build; later queries are the
        // steady-state path the UI actually hits while typing.
        val cold = index.search("服务器保留")
        val warm = index.search("服务器保留")
        val roomOnly = index.search(
            "服务器",
            SearchFilters(types = setOf(SearchMessageType.Text), range = SearchTimeRange.All),
        )

        println(
            "SearchIndex perf: sync=${syncNanos / 1_000_000}ms " +
                "cold=${cold.tookMillis}ms warm=${warm.tookMillis}ms " +
                "filtered=${roomOnly.tookMillis}ms hits=${warm.hits.size}",
        )
        assertTrue("match count too small: ${warm.hits.size}", warm.hits.size >= 100)
        assertTrue("warm search took ${warm.tookMillis}ms", warm.tookMillis < 200)
        assertTrue("filtered search took ${roomOnly.tookMillis}ms", roomOnly.tookMillis < 200)
    }

    @Test
    fun tokenizerUsesCharactersAndBigrams() {
        val tokens = SearchTokenizer.tokenize("服务器 abc12 测试")
        assertTrue(tokens.contains("服"))
        assertTrue(tokens.contains("服务"))
        assertTrue(tokens.contains("务器"))
        assertTrue(tokens.contains("abc12"))
        assertTrue(tokens.contains("测"))

        val plan = SearchTokenizer.plan("服务器")
        assertEquals(listOf("服务", "务器"), plan.required)
    }

    @Test
    fun statsReportEncryptedJournal() {
        cache.saveMessages(listOf(message("m1", 1, "服务器保留多久")))
        index.syncAll(cache)
        val stats = index.stats()
        assertEquals(1, stats.entries)
        assertEquals(1, stats.rooms)
        assertTrue(stats.records >= 1)
        assertTrue(stats.bytes > 0)
        // A test store is not Keystore-backed, and the UI says so.
        assertFalse(stats.keystoreBacked)
        assertNotNull(secrets.read("search_index_master_v1"))
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || haystack.size < needle.size) return -1
        outer@ for (position in 0..haystack.size - needle.size) {
            for (offset in needle.indices) {
                if (haystack[position + offset] != needle[offset]) continue@outer
            }
            return position
        }
        return -1
    }
}
