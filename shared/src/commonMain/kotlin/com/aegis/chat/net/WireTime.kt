// ── SHARED (phase 2 → phase 3 / S1) ─────────────────────────────────────────
// **Forwarding aliases.** The real declarations moved to
// `com.aegis.chat.platform.CommonTime` when the UI layer's 40 `java.time` call
// sites got their own seam; these three names stay because phase 2 bound them into
// `net/ApiModels.kt` (`LifecycleDto.shutdownAtMillis` / `daysUntilShutdown` /
// `timelineLabel`), which is common code that must not churn for a rename.
//
// They are plain functions now, not `expect fun`s: the platform split lives in
// `platform/CommonTime.kt` + its two actuals, so there is exactly one
// expect/actual pair per capability instead of two competing ones. The old
// `androidMain/net/WireTime.android.kt` / `desktopMain/net/WireTime.desktop.kt`
// were removed in the same change — their bodies are
// `platform/CommonTime.{android,desktop}.kt`, expression-for-expression.
//
// New code (anything under `platform/` or any UI file moving in S3+) should call
// `CommonTime` directly; these stay only for the phase-2 call sites.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.net

import com.aegis.chat.platform.CommonTime

/** Wall-clock now, in epoch milliseconds. Re-export of [CommonTime.currentTimeMillis]. */
fun currentTimeMillis(): Long = CommonTime.currentTimeMillis()

/**
 * ISO-8601 → epoch millis (instant / offset / local, in that order), `null` when
 * unparseable. Re-export of [CommonTime.parseIsoInstantMillis].
 */
fun parseIsoInstantMillis(value: String?): Long? = CommonTime.parseIsoInstantMillis(value)

/**
 * Local `yyyy-MM-dd HH:mm`. Re-export of [CommonTime.formatLocalMinuteStamp].
 */
fun formatLocalMinuteStamp(epochMillis: Long): String =
    CommonTime.formatLocalMinuteStamp(epochMillis)
