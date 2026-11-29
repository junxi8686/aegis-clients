package com.aegis.chat.data

import android.content.Context

/**
 * "把通知权限和自启动都打开，杀后台也收得到" — when to show that once.
 *
 * The prompt is deliberately rare: a dismissible nag on every launch is how users
 * learn to ignore it. It appears at most once per install (and again after a
 * major upgrade that clears the flag), only for a logged-in session, and only
 * when at least one of the two things it can fix is actually broken.
 */
data class GuidePrompt(
    val shouldShow: Boolean,
    /** Notifications blocked at OS level (Android 13+ permission or channel master). */
    val notificationsBlocked: Boolean,
    /** The OS may freeze the process (battery optimization still on). */
    val batteryRestricted: Boolean,
    /** A vendor ROM where auto-start matters. */
    val domesticRom: Boolean,
)

object GuidePrompts {

    private const val PREFS_NAME = "chatui_keepalive_guide"
    private const val KEY_SHOWN = "shown_at"

    /** Pure decision, unit-tested. */
    fun decide(
        alreadyShown: Boolean,
        loggedIn: Boolean,
        notificationsAllowed: Boolean,
        ignoringBatteryOptimizations: Boolean,
        domesticRom: Boolean,
    ): GuidePrompt {
        val blocked = !notificationsAllowed
        val restricted = !ignoringBatteryOptimizations
        return GuidePrompt(
            shouldShow = loggedIn && !alreadyShown && (blocked || restricted || domesticRom),
            notificationsBlocked = blocked,
            batteryRestricted = restricted,
            domesticRom = domesticRom,
        )
    }

    /** Reads the one-shot flag and the live system state, then applies [decide]. */
    fun evaluate(context: Context, loggedIn: Boolean): GuidePrompt {
        val prefs = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val shown = prefs.getBoolean(KEY_SHOWN, false)
        val family = RomAutoStart.familyFor(
            android.os.Build.MANUFACTURER,
            android.os.Build.BRAND,
        )
        return decide(
            alreadyShown = shown,
            loggedIn = loggedIn,
            notificationsAllowed = runCatching {
                com.aegis.chat.notify.ChatNotificationManager.canPostNotifications(context)
            }.getOrDefault(true),
            ignoringBatteryOptimizations = BackgroundSync.isIgnoringBatteryOptimizations(context),
            domesticRom = family.isDomestic,
        )
    }

    /** Marks the one-shot prompt as used (also called when the user dismisses it). */
    fun markShown(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SHOWN, true)
            .apply()
    }

    /** "重新显示引导" in Settings. */
    fun reset(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_SHOWN)
            .apply()
    }
}
