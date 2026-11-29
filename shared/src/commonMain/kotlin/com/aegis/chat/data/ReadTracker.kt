// ── SHARED (phase 4 / S4) ────────────────────────────────────────────────────
// Moved from android/app/src/main/java/com/aegis/chat/data/ — package unchanged.
//
// The one edit: `java.time.Instant.parse` → `CommonTime.parseIsoInstantMillis`.
// commonMain cannot see `java.time`; `CommonTime` is the module's expect object
// and its Android actual runs the identical `Instant.parse` first. Two small
// behaviour deltas, both in the "better" direction and both already true for
// every other ISO timestamp in the app:
//   - `+08:00` offsets now parse (the old body only accepted `…Z`, and returned
//     0 for an offset stamp);
//   - blank / garbage still returns 0 (the null from CommonTime, coalesced).
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.data

import com.aegis.chat.platform.CommonTime

/**
 * Pure rules behind the chat list and the delivery ticks.
 *
 * These were extracted from `ChatSession` so they can be unit-tested on the JVM
 * without Compose, SQLite, a device or a server:
 *  - unread = messages with `seq > lastReadSeq` not sent by me;
 *  - ✓✓ (read by someone else) = another member's read cursor covers this seq;
 *  - the conversation list sorts unread conversations first, then by the last
 *    message time (newest first) so the UI can render `rows` as given.
 */
object ReadTracker {

    /** Number of messages in [messages] that the user has not read yet. */
    fun unreadCount(messages: List<Message>, lastReadSeq: Long, myId: String): Int =
        messages.count { it.seq > lastReadSeq && it.senderId != myId && !it.system }

    /** True when at least one *other* member's read cursor covers [seq]. */
    fun isReadByOthers(reads: Map<String, Long>, myId: String, seq: Long): Boolean =
        seq > 0 && reads.any { (userId, lastSeq) -> userId != myId && lastSeq >= seq }

    fun maxSeq(messages: List<Message>): Long = messages.maxOfOrNull { it.seq } ?: 0L

    /**
     * Unread conversations first, then newest conversation first. Ties fall back
     * to the title so the list order is stable across recompositions.
     */
    fun sortHomeRows(rows: List<HomeRow>): List<HomeRow> = rows.sortedWith(
        compareByDescending<HomeRow> { it.unread > 0 }
            .thenByDescending { it.lastMessageAtMillis }
            .thenBy { it.title },
    )

    /** Parses an ISO-8601 server timestamp to epoch millis (0 when invalid). */
    fun epochMillis(iso: String?): Long = CommonTime.parseIsoInstantMillis(iso) ?: 0L
}
