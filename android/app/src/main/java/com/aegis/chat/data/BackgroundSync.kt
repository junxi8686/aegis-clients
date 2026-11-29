package com.aegis.chat.data

import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.aegis.chat.service.ConnectionService
import java.util.concurrent.TimeUnit

/**
 * Background-connection strategy (user decision: WeChat-like reliability without
 * FCM, without a self-hosted push service and without a mandatory permanent
 * notification):
 *
 *  - default: no FGS/persistent notification at all; a periodic WorkManager job
 *    (15 min, best effort) pulls counts/summaries and posts normal notifications;
 *  - "实时后台" switch ON: ConnectionService (dataSync FGS) keeps the WebSocket
 *    alive; Android forces one low-priority ongoing notification for it;
 *  - boot/app start: re-arm the periodic job, run one immediate check and
 *    restore the FGS only if the user opted in;
 *  - battery optimization: ask once after login + a dedicated guide entry
 *    (`ui/NotificationGuide.kt`) that also opens the vendor auto-start page.
 *
 * The preference file is shared with the settings switch in ui/SettingsTab.kt.
 */
object BackgroundSync {

    private const val PREFS_NAME = "chatui_realtime_background"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_BATTERY_PROMPTED = "battery_prompted"
    private const val KEY_LAST_MANUAL_CHECK = "last_manual_check"
    private const val WORK_NAME = "chatui-periodic-sync"
    private const val WORK_ONCE_NAME = "chatui-sync-now"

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
            // Turning the switch on is a "connect now", not "in a minute".
            ReconnectSignal.requestReconnect()
        } else {
            runCatching { ConnectionService.stop(context) }
        }
        // A fresh install of the FGS also needs its watchdog armed.
        ensurePeriodicSync(context)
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

    /** Current situation for the UI / the guide screen. */
    fun linkPlan(context: Context, loggedIn: Boolean): LinkPlan = BackgroundPolicy.linkPlan(
        realtimeEnabled = isRealtimeEnabled(context),
        loggedIn = loggedIn,
        hasNetwork = NetworkMonitor.isOnline(context),
        batteryOptimized = !isIgnoringBatteryOptimizations(context),
    )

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
            // The worker itself always returns success (best effort); this only
            // matters if the OS kills it mid-run.
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
            .build()
        runCatching {
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }

    /**
     * One check "right now" (after reboot, after re-login, from the guide screen).
     * Unique with REPLACE so repeated taps collapse into one run.
     */
    fun requestImmediateSync(context: Context) {
        val request = OneTimeWorkRequestBuilder<PeriodicSyncWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .build()
        runCatching {
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                WORK_ONCE_NAME,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }
    }

    /** Debounced "立即检查" for the UI: false = just did it, do not hammer the server. */
    fun requestManualCheck(context: Context, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val prefs = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val last = prefs.getLong(KEY_LAST_MANUAL_CHECK, 0L)
        if (!BackgroundPolicy.canManualCheckNow(last, nowMillis)) return false
        prefs.edit().putLong(KEY_LAST_MANUAL_CHECK, nowMillis).apply()
        requestImmediateSync(context)
        return true
    }

    fun restoreOnBoot(context: Context) {
        val restored = BackgroundPolicy.restoreOnBoot(isRealtimeEnabled(context))
        if (restored.schedulePeriodic) ensurePeriodicSync(context)
        if (restored.runImmediateSync) requestImmediateSync(context)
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
        // Delegated to the shared jump table so the fallback chain (direct request
        // → battery list → app details) lives in exactly one place.
        RomAutoStart.openBatteryOptimization(context)
    }

    /** Where the vendor auto-start page is, for the guide screen copy. */
    fun romFamily(context: Context): RomFamily =
        RomAutoStart.familyFor(Build.MANUFACTURER, Build.BRAND)
}
