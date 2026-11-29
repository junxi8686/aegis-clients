// ── SHARED (phase 4 / S4-3) ─────────────────────────────────────────────────
// Moved here from `android/app/src/main/java/com/aegis/chat/data/MessageCatchUp.kt`.
//
// Two dependencies changed, everything else is byte-for-byte the same logic
// (page loop, counter-reset restart, skipped accounting, MAX_PAGES cap):
//   `net.ApiClient`     → [MessagesApi]  (only `messages(...)` was ever used)
//   `data.SeqCursorStore` → [SeqCursorApi]
//
// Android's `SeqCursorStore` implements [SeqCursorApi] and `ApiClient`
// implements [MessagesApi], so every Android call site
// (`BackgroundPoller`, `ChatSession`) compiles unchanged — the package is still
// `com.aegis.chat.data`, the constructor parameters just widened to interfaces.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.data

import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.net.MessageDto
import com.aegis.chat.net.MessagesApi
import com.aegis.chat.platform.CommonTime
import kotlinx.coroutines.CancellationException

/**
 * "上线补洞": after a reconnect (or after the 15-minute worker woke up) pull every
 * message the socket missed, page by page, and hand it to the caller's timeline.
 *
 * One instance per (server, account) pair. The engine never merges UI state
 * itself — [run] takes an `onPage` callback so the owner (chat list, worker,
 * foreground service) decides where the rows go.
 *
 * Behaviour worth knowing (all of it is unit-tested via [SeqGap]):
 *  - the cursor advances **even when a page is empty**, because the server may
 *    have nothing visible but still reports a bigger `lastSeq` (deleted rows,
 *    rows hidden for this account). Without that jump the client would ask for
 *    the same dead range after every reconnect, forever;
 *  - undeliverable ranges are counted in [Result.skipped] instead of being
 *    retried;
 *  - a run is capped at [SeqGap.MAX_PAGES] pages; if more is missing the result
 *    says `complete = false` and the next reconnect/worker tick continues from
 *    the persisted cursor.
 */
class MessageCatchUp(
    private val api: MessagesApi,
    private val store: SeqCursorApi,
    private val serverId: String,
    private val accountId: String,
) {

    /** Outcome of one catch-up run. */
    data class Result(
        /** Visible messages handed to `onPage`. */
        val arrived: Int,
        val pages: Int,
        /** Seqs that are gone for good (deleted / hidden for this account). */
        val skipped: Int,
        /** Cursor after this run; also persisted in [SeqCursorApi]. */
        val cursor: Long,
        val complete: Boolean,
        val lastSeq: Long,
    )

    /**
     * Pages from [sinceSeq] (exclusive) to the room's head.
     *
     * @param sinceSeq start cursor; pass [cursorFor] when the caller has no
     *   in-memory value.
     * @param onPage called once per non-empty page, in order, before the cursor
     *   is persisted — so a crash mid-page re-delivers instead of dropping rows.
     * @param onProgress `(pendingUpperBound)` for the "正在同步 N 条消息" label.
     */
    suspend fun run(
        roomId: String,
        sinceSeq: Long,
        onPage: suspend (messages: List<MessageDto>, step: GapFillStep) -> Unit = { _, _ -> },
        onProgress: (pending: Int) -> Unit = {},
    ): Result {
        var since = sinceSeq.coerceAtLeast(0L)
        var pages = 0
        var arrived = 0
        var skipped = 0
        var lastSeq = since
        var complete = false
        // A server whose `lastSeq` moved *backwards* (restore from backup, room
        // re-created) needs one restart from 0; a second one within the same run
        // would be a server bug, so it is reported as "incomplete" instead of
        // looping forever.
        var counterResetHandled = false

        while (pages < SeqGap.MAX_PAGES) {
            val page = try {
                api.messages(roomId, afterSeq = since, limit = SeqGap.PAGE_LIMIT)
            } catch (e: CancellationException) {
                // Never swallow cancellation: the collector is being torn down.
                throw e
            } catch (e: Exception) {
                // Network hiccup / session expired: keep what we have. The next
                // reconnect resumes from the persisted cursor.
                SyncProgress.clear()
                return Result(
                    arrived = arrived,
                    pages = pages,
                    skipped = skipped,
                    cursor = since,
                    complete = false,
                    lastSeq = lastSeq,
                )
            }
            pages += 1
            lastSeq = page.lastSeq

            // Server restored from a backup / room migrated: `lastSeq` is behind
            // the cursor. Restart this run from 0 instead of pretending that
            // everything is synced (and instead of trusting a stale watermark).
            if (!counterResetHandled && SeqGap.looksLikeCounterReset(since, page.lastSeq)) {
                counterResetHandled = true
                store.resetCursor(serverId, accountId, roomId)
                since = 0L
                continue
            }

            val step = SeqGap.step(
                since = since,
                receivedSeqs = page.messages.map { it.seq },
                serverMax = page.lastSeq,
                pageLimit = SeqGap.PAGE_LIMIT,
                pagesFetched = pages,
                maxPages = SeqGap.MAX_PAGES,
            )

            if (page.messages.isNotEmpty()) {
                arrived += page.messages.size
                onPage(page.messages, step)
            }

            skipped += step.skippedCount
            if (step.skippedCount > 0) {
                store.addSkipped(serverId, accountId, roomId, step.skippedCount)
            }

            since = store.markSynced(serverId, accountId, roomId, step.nextSince)
                .coerceAtLeast(step.nextSince)
            val pending = SeqGap.pendingCount(since, page.lastSeq)
            SyncProgress.begin(pending)
            onProgress(pending)

            if (step.done) {
                complete = true
                break
            }
        }

        store.markCatchUpFinished(serverId, accountId, roomId, CommonTime.currentTimeMillis())
        SyncProgress.clear()
        return Result(
            arrived = arrived,
            pages = pages,
            skipped = skipped,
            cursor = since,
            complete = complete,
            lastSeq = lastSeq,
        )
    }

    /** Persisted cursor for [roomId] (0 = never synced). */
    fun cursorFor(roomId: String): Long = store.cursor(serverId, accountId, roomId)

    /**
     * One cheap request, no cursor movement: how many visible messages wait for
     * this account. Used by the 15-minute worker, which must not download the
     * backlog (the user opens the app to read it).
     */
    suspend fun peek(roomId: String, sinceSeq: Long): Peek = try {
        val page = api.messages(roomId, afterSeq = sinceSeq, limit = SeqGap.PAGE_LIMIT)
        val step = SeqGap.step(
            since = sinceSeq,
            receivedSeqs = page.messages.map { it.seq },
            serverMax = page.lastSeq,
        )
        Peek(
            visible = step.arrived,
            atLeast = step.arrived >= SeqGap.PAGE_LIMIT,
            lastSeq = page.lastSeq,
            newestSeq = page.messages.maxOfOrNull { it.seq } ?: sinceSeq,
            skipped = step.skippedCount,
            ok = true,
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Peek(ok = false)
    }

    /** Result of [peek]; [ok] false means the server could not be reached. */
    data class Peek(
        val visible: Int = 0,
        /** True when the page was full, so the real number is larger. */
        val atLeast: Boolean = false,
        val lastSeq: Long = 0L,
        val newestSeq: Long = 0L,
        val skipped: Int = 0,
        val ok: Boolean = false,
    ) {
        /** Copy for a notification: "3 条新消息" / "200+ 条新消息". */
        fun countLabel(strings: Strings = stringsNow()): String = when {
            visible <= 0 -> strings.notifNewMessage
            atLeast -> strings.notifNewMessagesAtLeast(SeqGap.PAGE_LIMIT)
            else -> strings.notifNewMessages(visible)
        }
    }
}
