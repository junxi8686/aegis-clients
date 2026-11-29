// ── SHARED (phase 2) ─────────────────────────────────────────────────────────
// Moved here from android/app/src/main/java/com/aegis/chat/data/ChatTimeline.kt.
//
// The logic is byte-for-byte the same. Two things changed, both forced by
// `commonMain`:
//   - the default for `withReplySnapshots(strings = …)` used to be the Android
//     app's `stringsNow()`, which follows the *app's* language preference.
//     `shared` does own `stringsNow()` (phase 2.5), but a **default parameter**
//     must not read mutable host state: the output would then depend on when the
//     host happened to run `AppLanguage.attach()`. So the default stays "the copy
//     for the OS language" (`i18n/defaultStrings()`), and the caller that renders
//     copy passes `stringsNow()` explicitly — Android does that in
//     `ui/ChatSession.kt`, so the rendered language is unchanged there;
//   - the KDoc referenced Compose; still true, but no Compose type is used here —
//     this object stays a pure function set over `List<Message>`.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.data

import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.defaultStrings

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
        // 注意：这里**返回的是新列表**，即使 incoming 为空也不要把 current 原样返回。
        //
        // 调用方（ChatSession.mergeIncoming）的写法是
        //     val merged = merge(serverMessages, incoming)
        //     serverMessages.clear()
        //     serverMessages.addAll(merged)
        // 一旦 incoming 为空、merge 又原样返回同一个 `serverMessages` 实例，
        // `clear()` 会把 merged 一起清空 → 界面上的消息**全部消失**
        // （真机日志：`before=8 incoming=0 merged=8` 然后 `after-addAll rows=0`，
        // 且 list 与 mergedList 的 identityHashCode 相同）。
        if (incoming.isEmpty()) return current.toList()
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
     *
     * [strings] defaults to the copy for the OS language; hosts that own a
     * language preference pass their own (Android: `stringsNow()`).
     */
    fun withReplySnapshots(
        messages: List<Message>,
        strings: Strings = defaultStrings(),
    ): List<Message> {
        val byId = messages.associateBy { it.id }
        return messages.map { message ->
            val replyId = message.replyToId ?: return@map message
            if (message.replyToSender != null && message.replyToText != null) return@map message
            val quoted = byId[replyId]
            message.copy(
                replyToSender = message.replyToSender ?: quoted?.displaySender
                    ?: strings.replyOriginalDeleted,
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
