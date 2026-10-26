package com.aegis.chat.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.aegis.chat.service.ConnectionService
import java.util.concurrent.TimeUnit

/**
 * Background-connection strategy (user decision: WeChat-like reliability without
 * a permanent notification):
 *
 *  - default: no FGS/persistent notification at all; a periodic WorkManager job
 *    (15 min, best effort) pulls new messages and posts normal notifications;
 *  - "实时后台" switch ON: ConnectionService (dataSync FGS) keeps the WebSocket
 *    alive; Android forces one low-priority ongoing notification for it;
 *  - boot/app start: re-arm the periodic job and restore the FGS only if the
 *    user opted in;
 *  - battery optimization: ask once after login (+ Settings entry provided by
 *    the UI) so the OS is less likely to freeze the process.
 *
 * The preference file is shared with the settings switch in ui/SettingsTab.kt.
 */
object BackgroundSync {

    private const val PREFS_NAME = "chatui_realtime_background"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_BATTERY_PROMPTED = "battery_prompted"
    private const val WORK_NAME = "chatui-periodic-sync"

    fun isRealtimeEnabled(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)

    fun setRealtimeEnabled(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
        if (enabled) {
            runCatching { ConnectionService.start(context) }
        } else {
            runCatching { ConnectionService.stop(context) }
        }
    }

    /** Applies the current switch (called on session start / app resume). */
    fun syncRealtimeService(context: Context, loggedIn: Boolean) {
        val enabled = isRealtimeEnabled(context)
        if (enabled && BackgroundPolicy.shouldRunForegroundService(enabled, loggedIn)) {
            runCatching { ConnectionService.start(context) }
        } else {
            runCatching { ConnectionService.stop(context) }
        }
    }

    /** Always safe to call repeatedly; KEEP avoids resetting the 15-min window. */
    fun ensurePeriodicSync(context: Context) {
        if (!BackgroundPolicy.shouldSchedulePeriodicWork()) return
        val request = PeriodicWorkRequestBuilder<PeriodicSyncWorker>(
            BackgroundPolicy.PERIODIC_INTERVAL_MINUTES,
            TimeUnit.MINUTES,
        )
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .build()
        runCatching {
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }

    fun restoreOnBoot(context: Context) {
        val restored = BackgroundPolicy.restoreOnBoot(isRealtimeEnabled(context))
        if (restored.schedulePeriodic) ensurePeriodicSync(context)
        if (restored.startForegroundService) {
            runCatching { ConnectionService.start(context) }
        }
    }

    /** True when the OS already exempts this app from battery optimization. */
    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return runCatching { power.isIgnoringBatteryOptimizations(context.packageName) }
            .getOrDefault(true)
    }

    /**
     * Shows the system "ignore battery optimization" dialog once. Some OEMs
     * reject the direct request; fall back to the battery-optimization list and
     * never crash if the intent is missing.
     */
    fun requestIgnoreBatteryOptimizationsOnce(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        if (isIgnoringBatteryOptimizations(context)) return
        val prefs = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_BATTERY_PROMPTED, false)) return
        prefs.edit().putBoolean(KEY_BATTERY_PROMPTED, true).apply()
        requestIgnoreBatteryOptimizations(context)
    }

    fun requestIgnoreBatteryOptimizations(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(direct)
            return
        } catch (_: Exception) {
            // OEM ROM without the direct-request activity.
        }
        val list = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(list) }
    }
}
