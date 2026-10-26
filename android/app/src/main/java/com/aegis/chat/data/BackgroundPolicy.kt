package com.aegis.chat.data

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
 */
object BackgroundPolicy {

    /** Android requires a visible notification for any foreground service. */
    const val FGS_NOTIFICATION_UNAVAILABLE_HINT: String =
        "Android 要求前台服务必须显示一条常驻通知，无法完全隐藏"

    const val PERIODIC_INTERVAL_MINUTES: Long = 15L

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
        )
}

data class BootRestore(
    val startForegroundService: Boolean,
    val schedulePeriodic: Boolean,
)
