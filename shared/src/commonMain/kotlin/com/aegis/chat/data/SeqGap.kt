// ── SHARED (phase 1) ─────────────────────────────────────────────────────
// Moved here from android/app/src/main/java/com/aegis/chat/data/SeqGap.kt.
// That copy is still the one Android compiles until `shared/` is added to
// android/app/build.gradle.kts (phase 2); delete it then. See shared/README.md.
// ─────────────────────────────────────────────────────────────────────────

package com.aegis.chat.data

import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.defaultStrings

/**
 * Half-open-in-the-middle range of `seq` numbers that will never be delivered:
 * `(fromExclusive, toInclusive]`. `size` is how many seqs it covers.
 */
data class SeqWindow(val fromExclusive: Long, val toInclusive: Long) {
    val size: Long get() = (toInclusive - fromExclusive).coerceAtLeast(0L)
    val isEmpty: Boolean get() = size <= 0L
}

/**
 * What to do with one `GET /rooms/:id/messages?afterSeq=&limit=` response.
 *
 * [nextSince] is the cursor for the next request (never moves backwards),
 * [done] says the backlog is finished, [skipped] lists the seq ranges the server
 * will not hand out to this account.
 */
data class GapFillStep(
    val nextSince: Long,
    val done: Boolean,
    val arrived: Int,
    val skipped: List<SeqWindow>,
    val moreExpected: Boolean,
) {
    val skippedCount: Int get() = skipped.sumOf { it.size }.toInt()
}

/**
 * Sequence-gap arithmetic for "上线补洞" (task-19).
 *
 * ## Why `seq` is not contiguous
 *
 * The server assigns `seq = room.lastSeq + 1` for every visible message and then
 * filters with `seq > afterSeq && isVisible(message, me)`:
 *
 *  - `DELETE ?scope=all` sets `deletedAt` → that seq disappears for everybody;
 *  - `DELETE ?scope=me` pushes the user id into `deletedFor` → it disappears for
 *    *this* account only, so two devices of the same account can see different
 *    holes at the same `seq`;
 *  - editing/forwarding/voice messages do not consume extra seqs, but blocked
 *    users' rows are dropped from the history (`isVisible` is the only filter),
 *    and a member who leaves and rejoins still sees the old rows — either way,
 *    **holes are normal, not an error**.
 *
 * ## The bug this file exists to prevent
 *
 * A naive sync loop pages while `page.messages.isNotEmpty()`. If the next 300
 * seqs were all deleted, the page comes back empty **with `lastSeq` far ahead**,
 * the loop stops, the cursor never advances, and every reconnect asks the same
 * dead range again — the client is stuck offline forever while the server is
 * perfectly healthy. [step] therefore:
 *
 *  1. advances the cursor to the newest *visible* seq in the page;
 *  2. **skips the whole invisible tail** (`since → serverMax`) when the page is
 *     empty, marking it as skipped;
 *  3. stops only when the server returned fewer rows than the requested limit
 *     (that is the server's own "no more visible rows" signal) or the page
 *     budget is spent.
 *
 * Everything here is pure Kotlin, covered by `KeepAliveTest`.
 */
object SeqGap {

    /** Server clamps `limit` to 200 (`MAX_MESSAGE_PAGE`). */
    const val PAGE_LIMIT: Int = 200

    /**
     * Pages per catch-up run. 20 × 200 = 4 000 messages in one go; the rest is
     * left for the next resume so a huge backlog never blocks the socket
     * heartbeat or the notification worker.
     */
    const val MAX_PAGES: Int = 20

    /** Invisible seq ranges inside `(since, serverMax]`. */
    fun holes(
        since: Long,
        receivedSeqs: List<Long>,
        serverMax: Long,
        includeTail: Boolean,
    ): List<SeqWindow> {
        val visible = receivedSeqs.filter { it > since }.distinct().sorted()
        val holes = mutableListOf<SeqWindow>()
        var previous = since
        for (seq in visible) {
            // previous + 1 .. seq - 1 never arrived.
            if (seq > previous + 1) holes.add(SeqWindow(previous, seq - 1))
            if (seq > previous) previous = seq
        }
        if (includeTail && serverMax > previous) {
            holes.add(SeqWindow(previous, serverMax))
        }
        return holes
    }

    /**
     * Plans the next request from one page.
     *
     * @param since the `afterSeq` this page was requested with.
     * @param receivedSeqs seqs in the response (any order, duplicates tolerated).
     * @param serverMax `page.lastSeq` — the room's highest seq, invisible ones included.
     * @param pageLimit the `limit` that was requested (not the returned size).
     * @param pagesFetched 1-based number of pages fetched so far in this run.
     * @param maxPages budget for this run.
     */
    fun step(
        since: Long,
        receivedSeqs: List<Long>,
        serverMax: Long,
        pageLimit: Int = PAGE_LIMIT,
        pagesFetched: Int = 1,
        maxPages: Int = MAX_PAGES,
    ): GapFillStep {
        val limit = pageLimit.coerceAtLeast(1)
        val visible = receivedSeqs.filter { it > since }.distinct().sorted()
        val newest = visible.lastOrNull()

        var cursor = since
        if (newest != null) cursor = maxOf(cursor, newest)

        // An empty page is not "caught up" unless the server agrees: lastSeq is
        // the room's newest seq, so anything after `since` is invisible to me.
        // Jump the cursor over it or every future sync repeats the same request.
        if (visible.isEmpty() && serverMax > cursor) cursor = serverMax

        // The server slices to `limit` *after* filtering, so a short page means
        // "no more visible rows after `since`" — the backlog is fully accounted
        // for, tail holes included.
        val exhausted = visible.size < limit
        val budgetSpent = pagesFetched >= maxPages.coerceAtLeast(1)
        val done = exhausted || budgetSpent

        return GapFillStep(
            nextSince = cursor.coerceAtLeast(since),
            done = done,
            arrived = visible.size,
            skipped = holes(since, visible, serverMax, includeTail = exhausted),
            moreExpected = !done,
        )
    }

    /**
     * How many messages are still unknown between [since] and [serverMax].
     * Used for the "正在同步 N 条消息" label; it is an upper bound, because the
     * invisible seqs are counted before we know they are holes.
     */
    fun pendingCount(since: Long, serverMax: Long): Int =
        (serverMax - since).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()

    /** Cheap estimate for labels: `>= 200` is shown as "200+". */
    fun describePending(
        since: Long,
        serverMax: Long,
        strings: Strings = defaultStrings(),
    ): String {
        val pending = pendingCount(since, serverMax)
        return when {
            pending <= 0 -> ""
            pending >= PAGE_LIMIT -> strings.bgSyncingAtLeast(PAGE_LIMIT)
            else -> strings.bgSyncingCount(pending)
        }
    }

    /**
     * True when a gap looks like the seq counter jumped (server restored from a
     * backup, a room migrated, or a `lastSeq` reset). Such a gap is bigger than
     * any realistic page, so treating it as holes would hide real messages:
     * the caller must instead re-sync from scratch (`since = 0`).
     */
    fun looksLikeCounterReset(since: Long, serverMax: Long): Boolean =
        since > 0L && serverMax in 1L until since

    /**
     * Merge helper for callers that keep a list of known seqs: returns the seqs
     * present in the page but missing locally, oldest first.
     */
    fun newlyArrived(knownSeqs: Set<Long>, receivedSeqs: List<Long>): List<Long> =
        receivedSeqs.filter { it > 0L && it !in knownSeqs }.distinct().sorted()
}
