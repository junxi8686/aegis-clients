// ── ANDROID HOST (phase 3 / S3-a) ───────────────────────────────────────────
// The one declaration of `ui/Appearance.kt` that stays on Android.
//
// `NotificationPrefsStore` keeps the persisted notification toggles in one
// `SharedPreferences` file, so it needs `Context` — the phase-3 plan classified
// the whole `Appearance.kt` as "A 直接搬 / no Android dependency" because the
// file had no `android.*` **import** (the type was written fully qualified); the
// review of S3-a caught it. Everything else in that file is now
// `shared/src/commonMain/kotlin/com/aegis/chat/ui/Appearance.kt`.
//
// Body is the original `object` verbatim; the only edit is cosmetic — the five
// fully-qualified names (`android.content.Context`, `android.content.
// SharedPreferences`, `androidx.compose.runtime.mutableStateOf`) became imports
// now that the object owns a file.
//
// Call sites (7): `MainActivity`, `SettingsTab` (×4), `ThemeAndUnreadTest`,
// `SettingsTab` again — all in the same package `com.aegis.chat.ui`, so no
// import changed. `NotificationPrefs` itself lives in shared, which is why the
// store still compiles unchanged.
//
// S4/S5 can replace the store with `AppEnv.prefs` (`store = "chatui_notification_prefs"`)
// — the seam exists; this batch only moves.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateOf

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
    private var appContext: Context? = null
    private var prefs: SharedPreferences? = null

    private val currentState = mutableStateOf(NotificationPrefs())

    /** Compose-observable current value (updated by [update]). */
    var current: NotificationPrefs
        get() = currentState.value
        private set(value) {
            currentState.value = value
        }

    fun attach(context: Context) {
        val app = context.applicationContext
        if (appContext === app) return
        appContext = app
        prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        current = readFromPrefs()
    }

    fun update(context: Context, next: NotificationPrefs) {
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
