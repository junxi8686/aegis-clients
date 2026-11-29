package com.aegis.chat.data

import android.content.Context

/**
 * SharedPreferences backend for [NotificationSettings] — the persistence half of
 * the file that used to be `data/NotificationPlanner.kt`.
 *
 * Phase 4/S4 moved the *decision* half (`NotificationSettings` /
 * `NotificationDecision` / `NotificationPlanner`) to `shared`, because those are
 * pure and the UI + notifier both need them. What is left here is the only part
 * that genuinely needs a `Context`, so it stays in the Android module. Package
 * name is unchanged, which is why no call site of either half changed.
 */
class NotificationSettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun load(): NotificationSettings = NotificationSettings(
        enabled = prefs.getBoolean("enabled", true),
        privateChats = prefs.getBoolean("privateChats", true),
        channels = prefs.getBoolean("channels", true),
        groups = prefs.getBoolean("groups", true),
        sound = prefs.getBoolean("sound", true),
        vibrate = prefs.getBoolean("vibrate", true),
        preview = prefs.getBoolean("preview", true),
    )

    fun save(settings: NotificationSettings) {
        prefs.edit()
            .putBoolean("enabled", settings.enabled)
            .putBoolean("privateChats", settings.privateChats)
            .putBoolean("channels", settings.channels)
            .putBoolean("groups", settings.groups)
            .putBoolean("sound", settings.sound)
            .putBoolean("vibrate", settings.vibrate)
            .putBoolean("preview", settings.preview)
            .apply()
    }

    private companion object {
        const val NAME = "chatui_notification_settings"
    }
}
