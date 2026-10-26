package com.aegis.chat

import com.aegis.chat.data.HomeRow
import com.aegis.chat.data.Message
import com.aegis.chat.data.ReadTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unread counters, ✓✓ read receipts and conversation ordering (pure JVM). */
class ReadTrackerTest {

    private fun message(seq: Long, senderId: String, system: Boolean = false) = Message(
        id = "m_$seq",
        text = "x",
        time = "",
        senderId = senderId,
        roomId = "r_1",
        seq = seq,
        system = system,
    )

    @Test
    fun unreadCountsOnlyMessagesAfterTheLocalReadCursor() {
        val messages = listOf(
            message(1, "u_me"),
            message(2, "u_2"),
            message(3, "u_2"),
            message(4, "u_me"),
        )
        assertEquals(2, ReadTracker.unreadCount(messages, lastReadSeq = 1, myId = "u_me"))
        assertEquals(0, ReadTracker.unreadCount(messages, lastReadSeq = 4, myId = "u_me"))
        // Own messages never count as unread.
        assertEquals(2, ReadTracker.unreadCount(messages, lastReadSeq = 0, myId = "u_me"))
    }

    @Test
    fun systemRowsAreNotUnread() {
        val messages = listOf(message(5, "u_2", system = true))
        assertEquals(0, ReadTracker.unreadCount(messages, 0, "u_me"))
    }

    @Test
    fun doubleTickRequiresAnotherMembersReadCursor() {
        val reads = mapOf("u_me" to 10L, "u_2" to 5L)
        assertTrue(ReadTracker.isReadByOthers(reads, "u_me", seq = 5))
        assertTrue(ReadTracker.isReadByOthers(reads, "u_me", seq = 4))
        assertFalse(ReadTracker.isReadByOthers(reads, "u_me", seq = 6))
        // My own cursor alone does not produce a double tick.
        assertFalse(ReadTracker.isReadByOthers(mapOf("u_me" to 10L), "u_me", seq = 1))
    }

    @Test
    fun homeRowsSortUnreadFirstThenNewest() {
        val rows = listOf(
            HomeRow("a", true, "A", "", "", unread = 0, color = androidx.compose.ui.graphics.Color.Unspecified, initial = "A", lastMessageAtMillis = 300),
            HomeRow("b", true, "B", "", "", unread = 2, color = androidx.compose.ui.graphics.Color.Unspecified, initial = "B", lastMessageAtMillis = 100),
            HomeRow("c", true, "C", "", "", unread = 1, color = androidx.compose.ui.graphics.Color.Unspecified, initial = "C", lastMessageAtMillis = 200),
            HomeRow("d", true, "D", "", "", unread = 0, color = androidx.compose.ui.graphics.Color.Unspecified, initial = "D", lastMessageAtMillis = 400),
        )
        val sorted = ReadTracker.sortHomeRows(rows).map { it.id }
        // Unread conversations first (newest among them), then read ones newest-first.
        assertEquals(listOf("c", "b", "d", "a"), sorted)
    }

    @Test
    fun epochMillisParsesServerTimestamps() {
        assertEquals(0L, ReadTracker.epochMillis(null))
        assertEquals(0L, ReadTracker.epochMillis("not-a-date"))
        assertTrue(ReadTracker.epochMillis("2026-10-25T12:00:00.000Z") > 0)
    }
}
