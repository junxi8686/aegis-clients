// ── SHARED (phase 1) ─────────────────────────────────────────────────────
// Moved here from android/app/src/main/java/com/aegis/chat/data/ReconnectBackoff.kt.
// That copy is still the one Android compiles until `shared/` is added to
// android/app/build.gradle.kts (phase 2); delete it then. See shared/README.md.
// ─────────────────────────────────────────────────────────────────────────

package com.aegis.chat.data

import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.defaultStrings

/**
 * Reconnect schedule for the keep-alive WebSocket (task-19).
 *
 * WeChat/Telegram on devices without Google push rely on one long-lived socket.
 * The schedule here is deliberately boring and finite:
 *
 *   attempt: 1     2     3     4     5     6     7+   (never gives up)
 *   delay:   1s    2s    4s    8s    16s   32s   60s  (cap)
 *
 * Rules that matter for the user experience:
 *  - **Reset on success**: a socket that opened once restarts the schedule at 1s,
 *    so a flapping Wi-Fi does not leave the app waiting a minute.
 *  - **Network change wins**: when the OS reports a usable network the retry is
 *    immediate (attempt resets to 1, no delay at all) — that is [nextAttempt] with
 *    `networkRestored = true`, used together with `ReconnectSignal`.
 *  - **Jitter** (0..20 % of the delay, upward only) keeps a server restart from
 *    getting every client back in the same millisecond.
 *
 * Pure Kotlin on purpose: the sequence is unit-tested in [KeepAliveTest], while
 * [com.aegis.chat.service.ConnectionService] turns it into a real watchdog.
 */
object ReconnectBackoff {

    /** First retry: one second after the drop. */
    const val INITIAL_DELAY_MS: Long = 1_000L

    /** Hard cap: one attempt per minute, forever. */
    const val MAX_DELAY_MS: Long = 60_000L

    /** Upward jitter budget, as a fraction of the base delay. */
    const val JITTER_RATIO: Double = 0.2

    /** Attempts are 1-based; attempt 0 means "connected / idle". */
    const val FIRST_ATTEMPT: Int = 1

    /**
     * Base delay for [attempt] (1-based), before jitter: 1s, 2s, 4s, …, 60s.
     * Never throws and never returns 0, so callers can `delay()` it directly.
     */
    fun delayFor(attempt: Int): Long {
        if (attempt <= FIRST_ATTEMPT) return INITIAL_DELAY_MS
        // 1 << 20 is already far past the cap; clamping the shift avoids overflow.
        val shift = (attempt - FIRST_ATTEMPT).coerceAtMost(20)
        val raw = INITIAL_DELAY_MS shl shift
        if (raw <= 0L || raw >= MAX_DELAY_MS) return MAX_DELAY_MS
        return raw
    }

    /**
     * [delayFor] plus upward jitter. [jitterFraction] is 0.0..1.0 of the jitter
     * budget; callers pass a random value, tests pass a fixed one.
     */
    fun delayWithJitter(attempt: Int, jitterFraction: Double): Long {
        val base = delayFor(attempt)
        val budget = (base * JITTER_RATIO).toLong()
        val extra = (budget * jitterFraction.coerceIn(0.0, 1.0)).toLong()
        return base + extra
    }

    /**
     * The attempt number to use for the next try.
     *
     * [networkRestored] means the OS just told us a network came back: connect
     * now and restart the schedule, so the user does not wait for the cap.
     */
    fun nextAttempt(previousAttempt: Int, networkRestored: Boolean = false): Int =
        if (networkRestored) FIRST_ATTEMPT else previousAttempt + 1

    /**
     * Which attempt a connection that has been down for [elapsedMillis] is on.
     * Used for the "正在重连（第 N 次）" copy, so the label always matches the
     * schedule above. Returns 0 for an elapsed time inside the first second.
     */
    fun attemptForElapsed(elapsedMillis: Long): Int {
        var elapsed = elapsedMillis
        if (elapsed <= 0L) return 0
        var attempt = 1
        while (elapsed > 0L) {
            val delay = delayFor(attempt)
            if (elapsed < delay) return attempt
            elapsed -= delay
            attempt += 1
            // Guard: after the cap the loop would otherwise spin for very long
            // uptimes. 1000 attempts ≈ 16 hours of downtime; good enough.
            if (attempt > 1_000) return attempt
        }
        return attempt
    }

    /** The first [attempts] delays, for documentation and tests. */
    fun schedule(attempts: Int): List<Long> =
        (FIRST_ATTEMPT..maxOf(FIRST_ATTEMPT, attempts)).map { delayFor(it) }

    /** Human copy for the connection bar / ongoing notification. */
    fun describe(attempt: Int, strings: Strings = defaultStrings()): String = when {
        attempt <= 0 -> strings.serverConnecting
        attempt == FIRST_ATTEMPT -> strings.bgRetrySoon
        delayFor(attempt) >= MAX_DELAY_MS -> strings.bgRetryEveryMinute
        else -> strings.bgRetryIn(
            (delayFor(attempt) / 1000).toInt(),
            attempt,
        )
    }
}
