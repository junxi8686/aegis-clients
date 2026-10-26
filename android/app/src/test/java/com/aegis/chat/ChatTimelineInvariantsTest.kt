package com.aegis.chat

import com.aegis.chat.data.ChatTimeline
import com.aegis.chat.data.Message
import com.aegis.chat.data.MessageStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for the user-reported "messages overlap / the list goes
 * blank" bug: the published timeline must always have unique, non-blank ids and
 * a deterministic order, even when a cached row and a WS echo arrive together.
 */
class ChatTimelineInvariantsTest {

    private fun message(
        id: String,
        seq: Long,
        clientMsgId: String? = null,
        status: MessageStatus = MessageStatus.Sent,
        text: String = "m$seq",
        createdAtMillis: Long = seq * 1_000,
    ) = Message(
        id = id,
        text = text,
        time = "21:00",
        seq = seq,
        status = status,
        clientMsgId = clientMsgId,
        createdAtMillis = createdAtMillis,
        roomId = "r_1",
    )

    @Test
    fun serverEchoWithTheSameIdReplacesTheCachedRowInsteadOfDuplicatingIt() {
        val cached = message("m_1", 1, text = "old")
        val echoed = message("m_1", 1, text = "new")
        val merged = ChatTimeline.merge(listOf(cached), listOf(echoed))
        assertEquals(1, merged.size)
        assertEquals("new", merged.single().text)
    }

    @Test
    fun pendingRowIsReplacedByTheServerRowWithTheSameClientMsgId() {
        val pending = message("local-cmid-1", 0, clientMsgId = "cmid-1", status = MessageStatus.Pending)
        val sent = message("m_10", 10, clientMsgId = "cmid-1")
        val merged = ChatTimeline.merge(listOf(pending), listOf(sent))
        assertEquals(listOf("m_10"), merged.map { it.id })
    }

    @Test
    fun sameSeqTiesAreOrderedDeterministically() {
        val a = message("m_a", 5, createdAtMillis = 2_000)
        val b = message("m_b", 5, createdAtMillis = 1_000)
        val c = message("m_c", 5, createdAtMillis = 1_000)
        val merged = ChatTimeline.merge(emptyList(), listOf(a, b, c))
        assertEquals(listOf("m_b", "m_c", "m_a"), merged.map { it.id })
    }

    @Test
    fun mergingNeverProducesDuplicateOrBlankIds() {
        val rows = listOf(
            message("m_1", 1),
            message("m_1", 1, text = "echo"),
            message("m_2", 2),
        )
        val merged = ChatTimeline.merge(emptyList(), rows)
        assertEquals(merged.size, merged.map { it.id }.distinct().size)
        assertTrue(merged.all { it.id.isNotBlank() })
    }

    @Test
    fun pendingRowsStayAtTheEndOrderedByLocalArrival() {
        val first = message("local-1", 0, clientMsgId = "c1", status = MessageStatus.Pending)
        val second = message("local-2", 0, clientMsgId = "c2", status = MessageStatus.Failed)
        val merged = ChatTimeline.merge(listOf(message("m_1", 1)), listOf(first, second))
        assertEquals(listOf("m_1", "local-1", "local-2"), merged.map { it.id })
    }
}
