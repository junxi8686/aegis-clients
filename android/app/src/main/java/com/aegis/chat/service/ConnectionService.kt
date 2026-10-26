package com.aegis.chat.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import com.aegis.chat.notify.ChatNotificationManager

/**
 * Foreground service that keeps the chat process alive while the user is logged
 * in, so the in-app WebSocket keeps receiving messages (and posting local
 * notifications) when the app is in the background.
 *
 * There is no FCM/Google service in this self-hosted setup; this is the reason
 * notifications stop when the OS force-stops the app or the user swipes it away
 * from recents on some OEM ROMs. START_STICKY asks the system to recreate the
 * service after a low-memory kill; the UI reopens the socket on next launch.
 */
class ConnectionService : Service() {

    override fun onCreate() {
        super.onCreate()
        ChatNotificationManager.ensureChannels(this)
        startAsForeground(connected = false)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startAsForeground(connected)
        return START_STICKY
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startAsForeground(connected: Boolean) {
        val notification = ChatNotificationManager.connectionNotification(this, connected)
        if (Build.VERSION.SDK_INT >= 34) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val NOTIFICATION_ID = 4101

        @Volatile
        private var connected: Boolean = false

        @Volatile
        private var running: Boolean = false

        /** Starts (or keeps) the foreground service; safe to call repeatedly. */
        fun start(context: Context) {
            val intent = Intent(context, ConnectionService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ConnectionService::class.java))
        }

        /** Updates the "已连接/正在连接" text on the ongoing notification. */
        fun updateConnected(context: Context, isConnected: Boolean) {
            connected = isConnected
            running = true
            val notification = ChatNotificationManager.connectionNotification(context, isConnected)
            try {
                NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
            } catch (_: SecurityException) {
                // Notification permission revoked: the service keeps running.
            }
        }
    }
}
