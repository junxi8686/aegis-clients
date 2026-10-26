package com.aegis.chat.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aegis.chat.net.RoomDto
import com.aegis.chat.net.RoomMember
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** SQLite offline cache: rooms, messages, read cursors and mute flags. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ChatCacheTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    private fun cache(serverId: String = "s_1", accountId: String = "u_1") =
        ChatCache(context, serverId, accountId)

    private fun message(
        id: String,
        seq: Long,
        senderId: String = "u_2",
        createdAt: String = "2026-10-25T12:00:%02d.000Z".format(seq),
    ) = CachedMessage(
        id = id,
        roomId = "r_1",
        seq = seq,
        senderId = senderId,
        senderName = "小林",
        text = "m$seq",
        replyToId = null,
        replyToSender = null,
        replyToText = null,
        forwardedFrom = null,
        pinned = false,
        edited = false,
        createdAt = createdAt,
        createdAtMillis = ReadTracker.epochMillis(createdAt),
        clientMsgId = null,
        kind = null,
        attachmentId = null,
        encrypted = false,
        notEncrypted = true,
        decryptFailed = false,
        status = MessageStatus.Sent,
    )

    private fun room(id: String = "r_1", name: String = "综合") = RoomDto(
        id = id,
        name = name,
        kind = "channel",
        members = listOf(RoomMember("u_1", "我"), RoomMember("u_2", "小林")),
        createdAt = "2026-10-25T12:00:00.000Z",
    )

    @Test
    fun roomsRoundTripWithLocalFlagsPreserved() {
        val cache = cache()
        cache.clear()
        cache.saveRooms(listOf(room()))
        cache.setLastReadSeq("r_1", 5)
        cache.setMuted("r_1", true)

        // A later server refresh must not wipe the local read/mute state.
        cache.saveRooms(listOf(room(name = "综合（改名）")))
        val rooms = cache.loadRooms()
        assertEquals(1, rooms.size)
        assertEquals("综合（改名）", rooms.single().name)
        assertEquals(5L, rooms.single().lastReadSeq)
        assertTrue(rooms.single().muted)
        assertEquals(setOf("r_1"), cache.mutedRoomIds())
        cache.close()
    }

    @Test
    fun messagesLoadOrderedAndLocalLastSeqTracksMaximum() {
        val cache = cache()
        cache.clear()
        cache.saveRooms(listOf(room()))
        cache.saveMessages(listOf(message("m_2", 2), message("m_1", 1), message("m_3", 3)))

        val loaded = cache.loadMessages("r_1")
        assertEquals(listOf("m_1", "m_2", "m_3"), loaded.map { it.id })
        assertEquals(3L, cache.localLastSeq("r_1"))
        assertEquals("m_3", cache.lastMessage("r_1")?.id)
        cache.close()
    }

    @Test
    fun unreadCountUsesPersistedReadCursorAndIgnoresMyMessages() {
        val cache = cache()
        cache.clear()
        cache.saveRooms(listOf(room()))
        cache.saveMessages(
            listOf(
                message("m_1", 1, senderId = "u_2"),
                message("m_2", 2, senderId = "u_1"),
                message("m_3", 3, senderId = "u_2"),
            ),
        )
        assertEquals(2, cache.unreadCount("r_1", myId = "u_1"))

        cache.setLastReadSeq("r_1", 2)
        assertEquals(1, cache.unreadCount("r_1", myId = "u_1"))

        // The read cursor is monotonic: a smaller value is ignored.
        cache.setLastReadSeq("r_1", 1)
        assertEquals(1, cache.unreadCount("r_1", myId = "u_1"))
        cache.close()
    }

    @Test
    fun pendingMessagesAreNotPersisted() {
        val cache = cache()
        cache.clear()
        cache.saveRooms(listOf(room()))
        cache.saveMessage(message("m_1", seq = 0))
        assertTrue(cache.loadMessages("r_1").isEmpty())
        cache.close()
    }

    @Test
    fun deletedMessagesDisappearFromCache() {
        val cache = cache()
        cache.clear()
        cache.saveRooms(listOf(room()))
        cache.saveMessages(listOf(message("m_1", 1), message("m_2", 2)))
        cache.deleteMessage("r_1", "m_2")
        assertEquals(listOf("m_1"), cache.loadMessages("r_1").map { it.id })
        cache.close()
    }

    @Test
    fun removingARoomFromTheServerPrunesItsMessages() {
        val cache = cache()
        cache.clear()
        cache.saveRooms(listOf(room("r_1"), room("r_2")))
        cache.saveMessages(listOf(message("m_1", 1)))
        assertEquals(1, cache.loadMessages("r_1").size)

        cache.saveRooms(listOf(room("r_2")))
        assertTrue(cache.loadMessages("r_1").isEmpty())
        assertEquals(listOf("r_2"), cache.loadRooms().map { it.id })
        cache.close()
    }

    @Test
    fun accountsAreIsolated() {
        val first = cache(serverId = "s_1", accountId = "u_1")
        val second = cache(serverId = "s_1", accountId = "u_2")
        first.clear()
        second.clear()
        first.saveRooms(listOf(room("r_1", "A的会话")))
        second.saveRooms(listOf(room("r_2", "B的会话")))

        assertEquals(listOf("r_1"), first.loadRooms().map { it.id })
        assertEquals(listOf("r_2"), second.loadRooms().map { it.id })
        first.close()
        second.close()
    }
}
