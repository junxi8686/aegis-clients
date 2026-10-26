package com.aegis.chat.ui

import androidx.compose.ui.graphics.Color

// ---------------------------------------------------------------------------
// Appearance options: theme accent, auto night mode, chat background,
// notification preferences and the UI language list.
// ---------------------------------------------------------------------------

enum class ThemeAccent(
    val label: String,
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
        label = "青绿",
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
        label = "天蓝",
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
        label = "紫罗兰",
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
        label = "暖橙",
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
        label = "草木绿",
        lightPrimary = Color(0xFF386A20),
        lightOnPrimary = Color(0xFFFFFFFF),
        lightPrimaryContainer = Color(0xFFB8F397),
        lightOnPrimaryContainer = Color(0xFF072100),
        darkPrimary = Color(0xFF9DD67D),
        darkOnPrimary = Color(0xFF0F3900),
        darkPrimaryContainer = Color(0xFF235100),
        darkOnPrimaryContainer = Color(0xFFB8F397),
    ),
}

enum class NightMode(val label: String) {
    System("跟随系统"),
    Off("关闭"),
    Scheduled("定时 22:00–07:00"),
}

fun isNightNow(): Boolean {
    val hour = java.time.LocalTime.now().hour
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
    val label: String,
    val light: Color,
    val dark: Color,
) {
    Default("跟随主题", Color.Unspecified, Color.Unspecified),
}

/** Human-readable theme state, e.g. `跟随主题：天蓝` / `跟随壁纸（Monet）`. */
fun themeStateLabel(accent: ThemeAccent, monet: Boolean): String =
    if (monet) "跟随壁纸（Monet）" else "跟随主题：${accent.label}"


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
            val kinds = buildList {
                if (privateChats) add("私聊")
                if (channels) add("频道")
                if (groups) add("群聊")
            }
            return when {
                kinds.isEmpty() -> "全部关闭"
                kinds.size == 3 && sound && vibrate -> "全部开启 · 声音 + 震动"
                kinds.size == 3 -> "全部开启"
                else -> "已开启：" + kinds.joinToString("、")
            }
        }

    /** True when at least one message kind can notify. */
    val anyMessageEnabled: Boolean get() = privateChats || channels || groups
}

/**
 * Persisted notification preferences, shared with the data layer through one
 * SharedPreferences file. The settings UI reads/writes this store directly, so
 * toggles survive restarts even before the host wires its own state to it.
 *
 * Contract for chat-dev / MainActivity:
 *   `NotificationPrefsStore.current()`              // read
 *   `NotificationPrefsStore.update(context, next)`  // write
 *   prefs file: "chatui_notification_prefs"
 */
object NotificationPrefsStore {

    private const val PREFS_NAME = "chatui_notification_prefs"
    private var appContext: android.content.Context? = null
    private var prefs: android.content.SharedPreferences? = null

    private val currentState = androidx.compose.runtime.mutableStateOf(NotificationPrefs())

    /** Compose-observable current value (updated by [update]). */
    var current: NotificationPrefs
        get() = currentState.value
        private set(value) {
            currentState.value = value
        }

    fun attach(context: android.content.Context) {
        val app = context.applicationContext
        if (appContext === app) return
        appContext = app
        prefs = app.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
        current = readFromPrefs()
    }

    fun update(context: android.content.Context, next: NotificationPrefs) {
        attach(context)
        current = next
        prefs?.edit()
            ?.putBoolean(KEY_PRIVATE, next.privateChats)
            ?.putBoolean(KEY_CHANNELS, next.channels)
            ?.putBoolean(KEY_GROUPS, next.groups)
            ?.putBoolean(KEY_SOUND, next.sound)
            ?.putBoolean(KEY_VIBRATE, next.vibrate)
            ?.apply()
    }

    private fun readFromPrefs(): NotificationPrefs = NotificationPrefs(
        privateChats = prefs?.getBoolean(KEY_PRIVATE, true) ?: true,
        channels = prefs?.getBoolean(KEY_CHANNELS, true) ?: true,
        groups = prefs?.getBoolean(KEY_GROUPS, true) ?: true,
        sound = prefs?.getBoolean(KEY_SOUND, true) ?: true,
        vibrate = prefs?.getBoolean(KEY_VIBRATE, true) ?: true,
    )

    private const val KEY_PRIVATE = "privateChats"
    private const val KEY_CHANNELS = "channels"
    private const val KEY_GROUPS = "groups"
    private const val KEY_SOUND = "sound"
    private const val KEY_VIBRATE = "vibrate"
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
