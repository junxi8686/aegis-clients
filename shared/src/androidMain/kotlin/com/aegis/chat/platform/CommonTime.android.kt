// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// Android actual of `commonMain/kotlin/com/aegis/chat/platform/CommonTime.kt`.
//
// This is the *merged* body of phase 2's `net/WireTime.android.kt` (kept
// expression-for-expression, including the three-shape ISO-8601 fallback chain)
// plus the seven members the UI layer needs for its 40 `java.time` call sites.
//
// `java.time` needs API 26 at runtime; minSdk is 24. The module enables core
// library desugaring (`build.gradle.kts`), and so does the app, so D8 rewrites
// these references to `j$.time.*` for API 24/25 — this is the same contract
// WireTime shipped under since phase 2, not a new risk. See
// `/tmp/NOTES-shared-s1.md` for the `Calendar` fallback if a host ever drops
// desugaring.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap

actual object CommonTime {

    actual fun currentTimeMillis(): Long = System.currentTimeMillis()

    actual fun parseIsoInstantMillis(value: String?): Long? {
        val text = value?.trim().orEmpty()
        if (text.isEmpty()) return null
        return runCatching { Instant.parse(text).toEpochMilli() }
            .recoverCatching { OffsetDateTime.parse(text).toInstant().toEpochMilli() }
            .recoverCatching {
                LocalDateTime.parse(text)
                    .atZone(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli()
            }
            .getOrNull()
    }

    actual fun formatLocalMinuteStamp(epochMillis: Long): String =
        formatWith("yyyy-MM-dd HH:mm", epochMillis)

    actual fun formatHhMm(epochMillis: Long): String = formatWith("HH:mm", epochMillis)

    actual fun formatMonthDay(epochMillis: Long): String = formatWith("MM-dd", epochMillis)

    actual fun format(epochMillis: Long, pattern: String): String =
        formatWith(pattern, epochMillis)

    actual fun isSameLocalDay(aMillis: Long, bMillis: Long): Boolean =
        localDate(aMillis) == localDate(bMillis)

    actual fun isToday(epochMillis: Long): Boolean =
        localDate(epochMillis) == LocalDate.now()

    actual fun localHourNow(): Int = ZonedDateTime.now().hour
}

// Formatters are immutable and thread-safe; caching them keeps `DateTimeFormatter
// .ofPattern` (the expensive part) out of every bubble render.
private val formatterCache = ConcurrentHashMap<String, DateTimeFormatter>()

private fun formatterFor(pattern: String): DateTimeFormatter =
    formatterCache.getOrPut(pattern) { DateTimeFormatter.ofPattern(pattern) }

private fun formatWith(pattern: String, epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis)
        .atZone(ZoneId.systemDefault())
        .format(formatterFor(pattern))

private fun localDate(epochMillis: Long): LocalDate =
    Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).toLocalDate()
