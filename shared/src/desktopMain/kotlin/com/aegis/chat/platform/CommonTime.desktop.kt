// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// Desktop actual of `CommonTime`.
//
// The JVM side is the easy one: `java.time` is part of the JDK (the module targets
// JVM 17 bytecode, runs on 21), so this is the same body as the Android actual —
// kept as a separate file on purpose, mirroring the `WireTime.android.kt` /
// `WireTime.desktop.kt` pair phase 2 established. A shared `jvmMain` source set
// would save these 90 lines but would also silently pull `java.io.File`,
// `java.util.prefs` etc. into a "portable" source set; the notes in
// `/tmp/NOTES-shared-phase3-plan.md` §9.2 option ③ explain why that trade is not
// worth it.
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

private val formatterCache = ConcurrentHashMap<String, DateTimeFormatter>()

private fun formatterFor(pattern: String): DateTimeFormatter =
    formatterCache.getOrPut(pattern) { DateTimeFormatter.ofPattern(pattern) }

private fun formatWith(pattern: String, epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis)
        .atZone(ZoneId.systemDefault())
        .format(formatterFor(pattern))

private fun localDate(epochMillis: Long): LocalDate =
    Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).toLocalDate()
