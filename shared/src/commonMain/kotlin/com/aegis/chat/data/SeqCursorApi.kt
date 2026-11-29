// ── SHARED (phase 4 / S4-3) ─────────────────────────────────────────────────
// The second half of `MessageCatchUp`'s dependency lift: the watermark store.
//
// Why an interface instead of moving `SeqCursorStore` itself: the store is a
// `SharedPreferences` wrapper (`constructor(context: Context)`), and `Context`
// only exists in `androidMain`. This interface is the draft §4.4 of
// `/tmp/NOTES-shared-s4-data.md`, landed verbatim — `SeqCursorStore` already
// implements every method with exactly these signatures, so the Android class
// only grew `: SeqCursorApi` + `override` keywords (bodies untouched).
//
// **Default values live here** (`clear`): Kotlin forbids an override from
// repeating them, so `serverId: String? = null, accountId: String? = null` was
// moved off `SeqCursorStore` and onto this declaration. The override inherits
// them, so every existing `store.clear()` call keeps working unchanged.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.data

/**
 * Per-(server, account, room) sync watermark that [MessageCatchUp] reads and
 * advances. Persistence is the host's business; the engine only needs these
 * eight operations.
 */
interface SeqCursorApi {

    /** Highest seq merged/skipped for the room; 0 means "never synced". */
    fun cursor(serverId: String, accountId: String, roomId: String): Long

    /** Moves the watermark forward (monotonic); returns the resulting cursor. */
    fun markSynced(serverId: String, accountId: String, roomId: String, seq: Long): Long

    /** Drops the watermark (server restored from a backup / room re-created). */
    fun resetCursor(serverId: String, accountId: String, roomId: String)

    /** Seqs known to be undeliverable (deleted / hidden); informational. */
    fun skipped(serverId: String, accountId: String, roomId: String): Long

    /** Adds to the undeliverable counter; returns the new total. */
    fun addSkipped(serverId: String, accountId: String, roomId: String, count: Int): Long

    /** When the last catch-up run finished, epoch millis (0 = never). */
    fun lastCatchUpAt(serverId: String, accountId: String, roomId: String): Long

    fun markCatchUpFinished(
        serverId: String,
        accountId: String,
        roomId: String,
        nowMillis: Long,
    )

    /** Wipes one account (`accountId` given), one server, or everything. */
    fun clear(serverId: String? = null, accountId: String? = null)
}
