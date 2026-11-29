// ── SHARED (phase 3 / S3-a) ─────────────────────────────────────────────────
// Split out of android/app/src/main/java/com/aegis/chat/ui/Appearance.kt, which
// the phase-3 plan classified as "A 直接搬 / no Android dependency". That was
// **wrong by one object**: `NotificationPrefsStore` (same file, lines 172–230)
// holds an `android.content.Context` + `SharedPreferences` and is referenced
// from 7 live call sites, so it stays Android — see
// `android/.../ui/AppearanceStore.kt`.
//
// Moved here (8 of the 9 declarations, unchanged apart from the one edit below):
//   ThemeAccent · NightMode · isNightNow() · ChatBackground · themeStateLabel()
//   · NotificationPrefs · identityPalette · identityColor()
//
// The single edit: `isNightNow()`'s `java.time.LocalTime.now().hour`
//   → `com.aegis.chat.platform.CommonTime.localHourNow()`
// (the seam was declared for exactly this call site). Same wall-clock hour, same
// 22:00–07:00 window, no `java.time` in common code and no desugaring beyond
// what `CommonTime` already documents.
//
// Package unchanged (`com.aegis.chat.ui`) → the 6 `isNightNow()` and 8
// `identityColor()` call sites plus every `ThemeAccent` / `NightMode` /
// `ChatBackground` / `NotificationPrefs` reader compile with no import edit.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.ui

import androidx.compose.ui.graphics.Color
import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.platform.CommonTime

// ---------------------------------------------------------------------------
// Appearance options: theme accent, auto night mode, chat background,
// notification preferences and the UI language list.
// ---------------------------------------------------------------------------

enum class ThemeAccent(
    val lightPrimary: Color,
    val lightOnPrimary: Color,
    val lightPrimaryContainer: Color,
    val lightOnPrimaryContainer: Color,
    val darkPrimary: Color,
    val darkOnPrimary: Color,
    val darkPrimaryContainer: Color,
    val darkOnPrimaryContainer: Color,
) {
    Teal(
        lightPrimary = Color(0xFF006A67),
        lightOnPrimary = Color(0xFFFFFFFF),
        lightPrimaryContainer = Color(0xFF9CF1EA),
        lightOnPrimaryContainer = Color(0xFF00201E),
        darkPrimary = Color(0xFF80D5CF),
        darkOnPrimary = Color(0xFF003735),
        darkPrimaryContainer = Color(0xFF00504D),
        darkOnPrimaryContainer = Color(0xFF9CF1EA),
    ),
    Blue(
        lightPrimary = Color(0xFF0061A4),
        lightOnPrimary = Color(0xFFFFFFFF),
        lightPrimaryContainer = Color(0xFFD1E4FF),
        lightOnPrimaryContainer = Color(0xFF001D36),
        darkPrimary = Color(0xFF9ECAFF),
        darkOnPrimary = Color(0xFF003258),
        darkPrimaryContainer = Color(0xFF00497D),
        darkOnPrimaryContainer = Color(0xFFD1E4FF),
    ),
    Purple(
        lightPrimary = Color(0xFF6750A4),
        lightOnPrimary = Color(0xFFFFFFFF),
        lightPrimaryContainer = Color(0xFFEADDFF),
        lightOnPrimaryContainer = Color(0xFF21005D),
        darkPrimary = Color(0xFFD0BCFF),
        darkOnPrimary = Color(0xFF381E72),
        darkPrimaryContainer = Color(0xFF4F378B),
        darkOnPrimaryContainer = Color(0xFFEADDFF),
    ),
    Orange(
        lightPrimary = Color(0xFF8B5000),
        lightOnPrimary = Color(0xFFFFFFFF),
        lightPrimaryContainer = Color(0xFFFFDCBE),
        lightOnPrimaryContainer = Color(0xFF2D1600),
        darkPrimary = Color(0xFFFFB870),
        darkOnPrimary = Color(0xFF4A2800),
        darkPrimaryContainer = Color(0xFF693C00),
        darkOnPrimaryContainer = Color(0xFFFFDCBE),
    ),
    Green(
        lightPrimary = Color(0xFF386A20),
        lightOnPrimary = Color(0xFFFFFFFF),
        lightPrimaryContainer = Color(0xFFB8F397),
        lightOnPrimaryContainer = Color(0xFF072100),
        darkPrimary = Color(0xFF9DD67D),
        darkOnPrimary = Color(0xFF0F3900),
        darkPrimaryContainer = Color(0xFF235100),
        darkOnPrimaryContainer = Color(0xFFB8F397),
    ),
    ;

    /** Localised name; a getter so it follows a language change without a restart. */
    val label: String
        get() = when (this) {
            Teal -> stringsNow().themeAccentTeal
            Blue -> stringsNow().themeAccentBlue
            Purple -> stringsNow().themeAccentPurple
            Orange -> stringsNow().themeAccentOrange
            Green -> stringsNow().themeAccentGreen
        }
}

enum class NightMode {
    System,
    Off,
    Scheduled,
    ;

    /** Localised name; a getter so it follows a language change without a restart. */
    val label: String
        get() = when (this) {
            System -> stringsNow().nightModeSystem
            Off -> stringsNow().commonDisable
            Scheduled -> stringsNow().nightModeScheduled
        }
}

fun isNightNow(): Boolean {
    val hour = CommonTime.localHourNow()
    return hour >= 22 || hour < 7
}

/**
 * Chat background choice. There is deliberately no fixed tint any more: the
 * default follows the Material 3 theme (so it changes with the accent colour),
 * and users who want a picture pick one through the system photo picker — that
 * picture is stored by [CustomChatBackground].
 *
 * `light`/`dark` are kept (always unspecified) so the existing host code that
 * maps a choice onto a colour keeps compiling while the real background is
 * rendered by [ChatBackgroundLayer].
 */
enum class ChatBackground(
    val light: Color,
    val dark: Color,
) {
    Default(Color.Unspecified, Color.Unspecified),
    ;

    /** Localised name; a getter so it follows a language change without a restart. */
    val label: String
        get() = when (this) {
            Default -> stringsNow().chatBackgroundFollowTheme
        }
}

/** Human-readable theme state, e.g. `跟随主题：天蓝` / `跟随壁纸（Monet）`. */
fun themeStateLabel(
    accent: ThemeAccent,
    monet: Boolean,
    strings: Strings = stringsNow(),
): String = if (monet) {
    strings.themeFollowWallpaperMonet
} else {
    strings.themeFollowAccent(accent.label)
}


// The app has exactly one UI language (简体中文). There is deliberately no
// language picker: the copy and the backend messages are all Chinese.

data class NotificationPrefs(
    val privateChats: Boolean = true,
    val channels: Boolean = true,
    val groups: Boolean = true,
    val sound: Boolean = true,
    val vibrate: Boolean = true,
) {
    /** Real state summary (no invented counts): which message kinds are on. */
    val summary: String
        get() {
            val s = stringsNow()
            val kinds = buildList {
                if (privateChats) add(s.notifPrefPrivate)
                if (channels) add(s.groupChannel)
                if (groups) add(s.groupGroup)
            }
            return when {
                kinds.isEmpty() -> s.notifSummaryAllOff
                kinds.size == 3 && sound && vibrate -> s.notifSummaryAllOnSoundVibrate
                kinds.size == 3 -> s.notifSummaryAllOn
                else -> s.notifSummarySomeOn(kinds.joinToString(s.commonListSeparator))
            }
        }

    /** True when at least one message kind can notify. */
    val anyMessageEnabled: Boolean get() = privateChats || channels || groups
}

// ---------------------------------------------------------------------------
// Stable per-identity colours (rooms, senders). Deriving the colour from the
// server id keeps the same person/room the same colour across restarts without
// storing anything locally.
// ---------------------------------------------------------------------------

private val identityPalette = listOf(
    Color(0xFF006A67),
    Color(0xFF4B607C),
    Color(0xFF7D5260),
    Color(0xFF3F6E5A),
    Color(0xFF5E4B7C),
    Color(0xFF8B5000),
)

fun identityColor(key: String): Color =
    identityPalette[(key.hashCode() and 0x7fffffff) % identityPalette.size]
