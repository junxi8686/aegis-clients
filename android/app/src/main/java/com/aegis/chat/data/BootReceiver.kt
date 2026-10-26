package com.aegis.chat.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Restores the background strategy after the device reboots:
 * re-arm the 15-minute periodic refresh and, only when the user switched the
 * "实时后台" option ON, restart the dataSync WebSocket service.
 *
 * Failures must never crash the boot flow, so everything is best-effort.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != "android.intent.action.QUICKBOOT_POWERON" &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }
        runCatching { BackgroundSync.restoreOnBoot(context.applicationContext) }
    }
}
