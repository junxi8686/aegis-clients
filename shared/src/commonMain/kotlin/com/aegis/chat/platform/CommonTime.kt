// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// The 40 `java.time` / `SimpleDateFormat` call sites of the UI layer, behind one
// `expect object`.
//
// This absorbs `net/WireTime.kt` (phase 2), which stays as a forwarding alias so
// its call sites (`net/ApiModels.kt` and anything else that imported
// `com.aegis.chat.net.currentTimeMillis`) keep compiling unchanged.
//
// Both actuals are `java.time`:
//  - desktop: part of the JDK;
//  - Android: **requires core library desugaring**, which this module already
//    enables (`build.gradle.kts` → `isCoreLibraryDesugaringEnabled = true` +
//    `desugar_jdk_libs`), and which the app enables too. That is the same
//    contract `WireTime.android.kt` shipped under since phase 2, so behaviour on
//    API 24/25 is unchanged (D8 rewrites `java.time` → `j$.time` at dex time).
//    A host that turns desugaring off would crash on 24/25 — the alternative
//    (`Calendar`/`SimpleDateFormat` fallback) is listed in
//    `/tmp/NOTES-shared-s1.md` §待编译验证 as the fallback if that ever changes.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

/**
 * Time, in the app's *presentation* shapes.
 *
 * Everything here formats in the platform default time zone, because that is
 * what the old call sites did (`ZoneId.systemDefault()`, `SimpleDateFormat`
 * without an explicit zone). Locale-independent numeric patterns only — the ones
 * the UI actually uses are `HH:mm`, `MM-dd`, `yyyy-MM-dd HH:mm`; call [format]
 * with a custom pattern only when a screen genuinely needs something else, not
 * as an escape hatch for a timestamp that should have been a `Strings` field.
 */
expect object CommonTime {

    /** Wall-clock now, epoch milliseconds. */
    fun currentTimeMillis(): Long

    /**
     * Parses an ISO-8601 timestamp into epoch millis.
     *
     * Three shapes, in this order: instant with `Z` (`2026-12-05T00:00:00Z`),
     * offset date-time (`+08:00`), local date-time without a zone (interpreted in
     * the platform default zone). `null` for blank/garbage — callers treat that
     * as "no usable time", never as an error.
     */
    fun parseIsoInstantMillis(value: String?): Long?

    /**
     * `yyyy-MM-dd HH:mm` in local time.
     *
     * This is the "关停时间" label of the server-lifecycle screens and the
     * backup/announcement timestamps; kept as its own name because it was a
     * top-level function in `net/WireTime.kt` before phase 3.
     */
    fun formatLocalMinuteStamp(epochMillis: Long): String

    /** `HH:mm` — chat bubbles, call durations' timestamps. */
    fun formatHhMm(epochMillis: Long): String

    /** `MM-dd` — friend list "最后在线", message list headers. */
    fun formatMonthDay(epochMillis: Long): String

    /** Arbitrary numeric pattern. See the note above about not abusing it. */
    fun format(epochMillis: Long, pattern: String): String

    /** Two instants fall on the same local calendar day (search date grouping). */
    fun isSameLocalDay(aMillis: Long, bMillis: Long): Boolean

    /** [epochMillis] is today in the platform default zone. */
    fun isToday(epochMillis: Long): Boolean

    /** Local hour of "now", 0–23. `Appearance.isNightNow()`. */
    fun localHourNow(): Int
}
