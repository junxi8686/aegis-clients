package com.aegis.chat

import com.aegis.chat.data.ChatTimeline
import com.aegis.chat.data.Message
import com.aegis.chat.data.MessageStatus
import com.aegis.chat.i18n.Lang
import com.aegis.chat.i18n.stringsFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests for the timeline rules that back the optimistic chat UI:
 * seq ordering, id/clientMsgId de-duplication, pending → sent replacement,
 * failure state and reply-quote snapshots.
 */
class ChatTimelineTest {

    private fun serverMessage(
        id: String,
        seq: Long,
        text: String = "m-$id",
        clientMsgId: String? = null,
        senderId: String = "u_other",
        replyToId: String? = null,
        pinned: Boolean = false,
    ): Message = Message(
        id = id,
        sender = if (senderId == "u_me") null else "Alice",
        text = text,
        time = "21:00",
        mine = senderId == "u_me",
        senderId = senderId,
        roomId = "r_1",
        seq = seq,
        clientMsgId = clientMsgId,
        replyToId = replyToId,
        pinned = pinned,
    )

    private fun pendingMessage(localId: String, clientMsgId: String, text: String = "hello"): Message =
        Message(
            id = localId,
            text = text,
            time = "21:01",
            mine = true,
            senderId = "u_me",
            roomId = "r_1",
            status = MessageStatus.Pending,
            clientMsgId = clientMsgId,
        )

    @Test
    fun mergeSortsBySeqAndKeepsPendingLast() {
        val current = listOf(serverMessage("m_2", 2), pendingMessage("local-1", "cmid-1"))
        val merged = ChatTimeline.merge(current, listOf(serverMessage("m_1", 1)))

        assertEquals(listOf("m_1", "m_2", "local-1"), merged.map { it.id })
        assertEquals(MessageStatus.Pending, merged.last().status)
    }

    @Test
    fun mergeDeduplicatesByServerId() {
        val first = serverMessage("m_1", 1, text = "旧")
        val updated = serverMessage("m_1", 1, text = "新")
        val merged = ChatTimeline.merge(listOf(first), listOf(updated))

        assertEquals(1, merged.size)
        assertEquals("新", merged.single().text)
    }

    @Test
    fun serverEchoReplacesMatchingPendingRow() {
        val pending = pendingMessage("local-abc", "cmid-abc")
        val echo = serverMessage("m_9", 9, text = "hello", clientMsgId = "cmid-abc", senderId = "u_me")

        val merged = ChatTimeline.merge(listOf(pending), listOf(echo))

        assertEquals(1, merged.size)
        assertEquals("m_9", merged.single().id)
        assertEquals(MessageStatus.Sent, merged.single().status)
        assertNull(merged.single().failureReason)
    }

    @Test
    fun failedRowKeepsIdempotencyKeyForRetry() {
        val pending = pendingMessage("local-abc", "cmid-abc")
        val failed = ChatTimeline.withStatus(
            listOf(pending),
            "local-abc",
            MessageStatus.Failed,
            failureReason = "网络不可用",
        ).single()

        assertEquals(MessageStatus.Failed, failed.status)
        assertEquals("网络不可用", failed.failureReason)
        assertEquals("cmid-abc", failed.clientMsgId)

        val retried = ChatTimeline.withStatus(listOf(failed), "local-abc", MessageStatus.Pending)
            .single()
        assertEquals(MessageStatus.Pending, retried.status)
        assertNull(retried.failureReason)
    }

    @Test
    fun removeDropsOnlyTheRequestedRow() {
        val rows = listOf(serverMessage("m_1", 1), serverMessage("m_2", 2))
        assertEquals(listOf("m_1"), ChatTimeline.remove(rows, "m_2").map { it.id })
    }

    @Test
    fun replySnapshotComesFromReferencedMessage() {
        val original = serverMessage("m_1", 1, text = "原消息", senderId = "u_me")
        val reply = serverMessage("m_2", 2, text = "回复", replyToId = "m_1")

        val resolved = ChatTimeline.withReplySnapshots(listOf(original, reply), stringsFor(Lang.ZH_CN))
        val quoted = resolved.first { it.id == "m_2" }

        assertEquals("我", quoted.replyToSender)
        assertEquals("原消息", quoted.replyToText)
    }

    @Test
    fun replySnapshotFallsBackWhenOriginalIsGone() {
        val reply = serverMessage("m_2", 2, text = "回复", replyToId = "m_gone")
        val quoted = ChatTimeline.withReplySnapshots(listOf(reply), stringsFor(Lang.ZH_CN)).single()

        assertEquals("原消息已删除", quoted.replyToSender)
        assertNull(quoted.replyToText)
    }

    @Test
    fun pinnedListIsNewestLastAndExcludesSystemRows() {
        val rows = listOf(
            serverMessage("m_1", 1, pinned = true),
            serverMessage("m_3", 3, pinned = true),
            Message(id = "sys-deleted-m_x", text = "你删除了一条消息", time = "", system = true, seq = 2, pinned = true),
        )

        val pinned = ChatTimeline.pinnedFrom(rows)
        assertEquals(listOf("m_1", "m_3"), pinned.map { it.id })
        assertTrue(pinned.none { it.system })
    }
}
