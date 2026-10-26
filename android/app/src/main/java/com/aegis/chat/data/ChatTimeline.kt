package com.aegis.chat.data

/**
 * Pure (Android-free) message-list operations shared by the live chat session.
 *
 * The backend gives every message a per-room `seq`; the client also keeps local
 * optimistic rows (pending → sent / failed) keyed by `clientMsgId`. Keeping this
 * logic in one object makes the tricky parts — ordering, de-duplication,
 * reply-quote snapshots — unit-testable without Compose, a device or a server.
 */
object ChatTimeline {

    /**
     * Merges [incoming] into [current]:
     *  - de-duplicates by server id;
     *  - replaces a pending local row when a server row with the same
     *    `clientMsgId` arrives (the echo of our own send);
     *  - keeps server messages ordered by `seq`, with local pending/failed rows
     *    at the end in their original order.
     */
    fun merge(current: List<Message>, incoming: List<Message>): List<Message> {
        if (incoming.isEmpty()) return current
        val result = current.toMutableList()
        incoming.forEach { message ->
            message.clientMsgId?.let { key ->
                val pendingIndex = result.indexOfFirst {
                    it.clientMsgId == key && it.status != MessageStatus.Sent
                }
                if (pendingIndex >= 0) result.removeAt(pendingIndex)
            }
            val existing = result.indexOfFirst { it.id == message.id }
            if (existing >= 0) {
                result[existing] = message
            } else {
                result.add(message)
            }
        }
        return ordered(result)
    }

    fun mergeOne(current: List<Message>, message: Message): List<Message> =
        merge(current, listOf(message))

    fun remove(current: List<Message>, messageId: String): List<Message> =
        current.filterNot { it.id == messageId }

    /** Replaces every row with [messageId] using [transform]. */
    fun update(
        current: List<Message>,
        messageId: String,
        transform: (Message) -> Message,
    ): List<Message> = current.map { if (it.id == messageId) transform(it) else it }

    /** Flips [MessageStatus] (Pending/Failed) without touching server fields. */
    fun withStatus(
        current: List<Message>,
        messageId: String,
        status: MessageStatus,
        failureReason: String? = null,
    ): List<Message> = update(current, messageId) {
        it.copy(status = status, failureReason = failureReason)
    }

    /**
     * Fills the reply-quote snapshot (sender + text) from the referenced message
     * when it is still in memory. Rows whose original is gone keep a stable
     * "原消息已删除" placeholder instead of being dropped.
     */
    fun withReplySnapshots(messages: List<Message>): List<Message> {
        val byId = messages.associateBy { it.id }
        return messages.map { message ->
            val replyId = message.replyToId ?: return@map message
            if (message.replyToSender != null && message.replyToText != null) return@map message
            val quoted = byId[replyId]
            message.copy(
                replyToSender = message.replyToSender ?: quoted?.displaySender ?: "原消息已删除",
                replyToText = message.replyToText ?: quoted?.text,
            )
        }
    }

    /** Newest pinned message last, mirroring the banner's "newest wins" rule. */
    fun pinnedFrom(messages: List<Message>): List<Message> =
        messages.filter { it.pinned && !it.system }.sortedBy { it.seq }

    private fun ordered(messages: List<Message>): List<Message> {
        val (settled, local) = messages.partition { it.status == MessageStatus.Sent }
        // Ties (same seq, e.g. cached + echoed rows) break deterministically so
        // list keys/order never flip between recompositions.
        val sorted = settled.sortedWith(
            compareBy<Message> { it.seq }
                .thenBy { it.createdAtMillis }
                .thenBy { it.id },
        )
        return sorted + local
    }
}
