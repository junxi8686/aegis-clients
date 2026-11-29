package com.aegis.chat.data

import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow

/**
 * Pure decisions for the "keep background connection" strategy, unit-tested
 * without Android:
 *
 *  - default OFF: no foreground service, no persistent notification; the system
 *    may check messages roughly every 15 minutes (WorkManager);
 *  - user turns it ON in Settings: the dataSync foreground service keeps the
 *    WebSocket alive (one low-priority notification is unavoidable on Android);
 *  - the periodic fallback is always scheduled so a killed process still gets a
 *    best-effort refresh later.
 *
 * Since task-19 the same object also answers "what should happen to the
 * connection in this situation", so the three failure scenarios (process killed,
 * network lost, OEM background restrictions) can be reasoned about — and tested —
 * in one place instead of being smeared across the service and the UI.
 */
object BackgroundPolicy {

    /** Android requires a visible notification for any foreground service. */
    fun fgsNotificationUnavailableHint(strings: Strings = stringsNow()): String =
        strings.bgPersistentRequired

    const val PERIODIC_INTERVAL_MINUTES: Long = 15L

    /** A manual "立即检查" should not hammer the server. */
    const val MIN_MANUAL_CHECK_GAP_MS: Long = 30_000L

    fun shouldRunForegroundService(realtimeEnabled: Boolean, loggedIn: Boolean): Boolean =
        realtimeEnabled && loggedIn

    fun shouldSchedulePeriodicWork(): Boolean = true

    fun shouldStartPeriodicNow(realtimeEnabled: Boolean): Boolean = !realtimeEnabled

    /**
     * After boot: restore the WS service only when the user opted in; always
     * re-arm the periodic worker so a killed process can catch up.
     */
    fun restoreOnBoot(realtimeEnabled: Boolean): BootRestore =
        BootRestore(
            startForegroundService = realtimeEnabled,
            schedulePeriodic = true,
            // The first minutes after a reboot are exactly when the app is not
            // opened by the user, so do not wait a full 15-minute window.
            runImmediateSync = true,
        )

    /**
     * How the keep-alive should behave right now.
     *
     * @param realtimeEnabled the Settings switch (常驻长连接).
     * @param loggedIn an account with a token exists.
     * @param hasNetwork a usable network is up.
     * @param batteryOptimized the OS may freeze us (battery optimization still on).
     */
    fun linkPlan(
        realtimeEnabled: Boolean,
        loggedIn: Boolean,
        hasNetwork: Boolean,
        batteryOptimized: Boolean,
        strings: Strings = stringsNow(),
    ): LinkPlan {
        val service = shouldRunForegroundService(realtimeEnabled, loggedIn)
        return LinkPlan(
            keepForegroundService = service,
            // The socket is only worth opening when there is something to talk to.
            openSocket = loggedIn && hasNetwork,
            // Without a network the retry loop should idle, not spin.
            retryWhenNetworkReturns = loggedIn && !hasNetwork,
            // Doze/OEM freezes can kill the socket silently: poll as a backstop.
            relyOnPeriodicWork = true,
            warning = when {
                !loggedIn -> null
                !hasNetwork -> strings.bgDisconnectedReconnect
                batteryOptimized && service -> strings.bgBatteryLimits
                batteryOptimized -> strings.bgBatteryOn
                else -> null
            },
        )
    }

    /** Minimum interval guard for the manual "立即检查/立即重连" actions. */
    fun canManualCheckNow(lastCheckAtMillis: Long, nowMillis: Long): Boolean =
        nowMillis - lastCheckAtMillis >= MIN_MANUAL_CHECK_GAP_MS
}

data class BootRestore(
    val startForegroundService: Boolean,
    val schedulePeriodic: Boolean,
    /** Enqueue a one-off sync so the first check after a reboot is not 15 min away. */
    val runImmediateSync: Boolean = false,
)

/** Everything the connection layer needs to know for the current situation. */
data class LinkPlan(
    val keepForegroundService: Boolean,
    val openSocket: Boolean,
    val retryWhenNetworkReturns: Boolean,
    val relyOnPeriodicWork: Boolean,
    /** One-line explanation for the settings screen; null when all is well. */
    val warning: String?,
)
