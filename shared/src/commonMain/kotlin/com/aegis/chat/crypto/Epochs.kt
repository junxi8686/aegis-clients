// ── SHARED (S4 / 第二刀) ─────────────────────────────────────────────────
// The only part of `crypto/{RoomKey,EpochManager}.kt` that is genuinely free of
// Tink: the epoch arithmetic. Extracted here so both hosts can share it, and so
// `android/.../crypto/{RoomKey,EpochManager}.kt` keeps its public API and just
// delegates (no call site changes anywhere).
//
// Everything else in those two classes is a `KeysetHandle` wrapper and cannot
// follow — see §3 of /tmp/NOTES-shared-s4-crypto.md for the per-file verdict.
// ─────────────────────────────────────────────────────────────────────────

package com.aegis.chat.crypto

/**
 * Room-key epoch arithmetic.
 *
 * An epoch is the generation of a room's symmetric key: epoch 1 is minted when
 * the room is created, and every membership change (invite / kick / leave) mints
 * `current + 1` so that removed members cannot read anything new. Old epochs
 * stay readable, so the numbering has to be stable forever — the value travels
 * in every encrypted payload (`{v,alg,epoch,ct}`) and is part of one member's
 * persisted key blob.
 *
 * Kept dependency-free on purpose: the numbers are the one piece of the E2EE
 * layer that a plain JVM unit test (or a future non-JVM client) can exercise
 * without Tink.
 */
object Epochs {

    /** Epoch of the key a room is created with. `RoomKey.generate` rejects 0. */
    const val FIRST: Int = 1

    /** True when [epoch] may be used as a room-key generation. */
    fun isValid(epoch: Int): Boolean = epoch >= FIRST

    /**
     * Throws [CryptoException] when [epoch] is not a usable generation.
     *
     * The message is the one `RoomKey` has always thrown, kept verbatim so a
     * caller that greps logs (or a test that asserts on it) sees no change.
     */
    fun validate(epoch: Int) {
        if (!isValid(epoch)) throw CryptoException("epoch must be >= 1, got $epoch")
    }

    /** The epoch a membership change moves [currentEpoch] to. */
    fun next(currentEpoch: Int): Int = currentEpoch + 1

    /**
     * Highest epoch in [keys], or 0 when the map is empty.
     *
     * 0 (not [FIRST]) is the established answer for "nothing known yet": the
     * callers hand it to `EpochManager`, whose constructor then fails with
     * "no room key for active epoch 0" instead of silently picking epoch 1.
     */
    fun highest(keys: Map<Int, *>): Int = keys.keys.maxOrNull() ?: 0
}
