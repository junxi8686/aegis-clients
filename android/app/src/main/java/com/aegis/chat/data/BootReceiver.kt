package com.aegis.chat.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Restores the background strategy after the device reboots (or after an app
 * update, which kills the process the same way):
 *
 *  - re-arm the 15-minute periodic refresh;
 *  - enqueue **one immediate** check, so the first message check after a reboot is
 *    seconds away instead of a full interval;
 *  - restart the dataSync keep-alive service when the user switched "实时后台" ON;
 *  - reset the link state (a reboot means "not connected", and the notification
 *    must not claim otherwise).
 *
 * Failures must never crash the boot flow, so everything is best-effort and
 * `runCatching`-guarded.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in HANDLED) return
        val app = context.applicationContext
        runCatching {
            LinkStatusStore.reset()
            ReconnectSignal.requestReconnect()
            BackgroundSync.restoreOnBoot(app)
        }
        // A MY_PACKAGE_REPLACED run also needs the worker re-armed even if the
        // restore above failed halfway.
        runCatching { BackgroundSync.ensurePeriodicSync(app) }
    }

    private companion object {
        /**
         * Actions this receiver reacts to. Two of them (`QUICKBOOT_POWERON`) are
         * only delivered when they are also listed in the manifest's
         * `intent-filter`; the AndroidManifest is owned by the integration step, so
         * they are handled here defensively but may simply never arrive until the
         * filter is extended.
         */
        val HANDLED = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            "android.intent.action.QUICKBOOT_POWERON",
            "android.intent.action.HTC.QUICKBOOT_POWERON",
            Intent.ACTION_MY_PACKAGE_REPLACED,
        )
    }
}
