package com.aegis.chat.call

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.aegis.chat.MainActivity
import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.log.AppLog

/**
 * Foreground service that keeps an ongoing 1:1 call alive while the app is in
 * the background, with the Android 14 `microphone`/`camera`/`phoneCall` service
 * types declared in the manifest.
 *
 * Incoming ringing only posts a high-importance full-screen notification; the
 * service itself starts after the callee accepts (when the microphone/camera
 * permissions required by those foreground types are actually granted).
 */
class CallForegroundService : Service() {

    override fun onCreate() {
        super.onCreate()
        runCatching { CallNotifier.ensureChannels(this) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Any failure here (missing FGS type permission, background start
        // restrictions, revoked notification permission) must never crash the
        // process: stop the service and let the in-app call screen continue.
        try {
            when (intent?.action) {
                ACTION_START -> {
                    val peerName = intent.getStringExtra(EXTRA_PEER).orEmpty()
                    val video = intent.getBooleanExtra(EXTRA_VIDEO, false)
                    running = true
                    AppLog.call("foreground service start video=$video")
                    startAsForeground(
                        CallNotifier.ongoingNotification(this, peerName, video, dialing = true),
                        video,
                    )
                }

                ACTION_UPDATE -> {
                    val peerName = intent.getStringExtra(EXTRA_PEER).orEmpty()
                    val video = intent.getBooleanExtra(EXTRA_VIDEO, false)
                    if (running) {
                        runCatching {
                            NotificationManagerCompat.from(this).notify(
                                CallNotifier.NOTIFICATION_ID,
                                CallNotifier.ongoingNotification(this, peerName, video, dialing = false),
                            )
                        }
                    }
                }

                ACTION_STOP -> stopSelf()
            }
        } catch (error: Throwable) {
            AppLog.throwable("CALL.service.onStart", error)
            running = false
            runCatching { stopSelf() }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startAsForeground(notification: Notification, video: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val fullTypes = callTypes(video)
            try {
                ServiceCompat.startForeground(this, CallNotifier.NOTIFICATION_ID, notification, fullTypes)
                AppLog.call("foreground service started types=$fullTypes")
                return
            } catch (error: Throwable) {
                // Some OEM/API combinations reject the phoneCall type without a
                // dialer role; fall back to the capture types only.
                AppLog.throwable("CALL.service.phoneCallType", error)
                val captureTypes = captureTypes(video)
                try {
                    ServiceCompat.startForeground(
                        this,
                        CallNotifier.NOTIFICATION_ID,
                        notification,
                        captureTypes,
                    )
                    AppLog.call("foreground service started (capture types=$captureTypes)")
                    return
                } catch (captureError: Throwable) {
                    // Last resort: plain startForeground below.
                    AppLog.throwable("CALL.service.captureTypes", captureError)
                }
            }
        }
        try {
            startForeground(CallNotifier.NOTIFICATION_ID, notification)
            AppLog.call("foreground service started (plain)")
        } catch (error: Throwable) {
            // The call UI keeps working in-process even without a foreground
            // slot; stop the service so Android does not kill the process for a
            // silently-failed FGS.
            AppLog.throwable("CALL.service.plain", error)
            running = false
            runCatching { stopSelf() }
        }
    }

    private fun callTypes(video: Boolean): Int {
        var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if (video) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        return types or ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
    }

    private fun captureTypes(video: Boolean): Int {
        var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if (video) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        return types
    }

    companion object {
        private const val ACTION_START = "com.aegis.chat.call.START"
        private const val ACTION_UPDATE = "com.aegis.chat.call.UPDATE"
        private const val ACTION_STOP = "com.aegis.chat.call.STOP"
        private const val EXTRA_PEER = "peer"
        private const val EXTRA_VIDEO = "video"

        /**
         * True while the service holds a call notification. Internal (not
         * private) so a unit test can assert the call teardown really stopped
         * the foreground service.
         */
        @Volatile
        internal var running = false

        /** Starts the foreground service for an outgoing/accepted call. */
        fun start(context: Context, peerName: String, video: Boolean) {
            val intent = Intent(context, CallForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_PEER, peerName)
                putExtra(EXTRA_VIDEO, video)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ContextCompat.startForegroundService(context, intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        /** Refreshes the ongoing notification text (dialing → in call). */
        fun update(context: Context, peerName: String, video: Boolean) {
            if (!running) return
            val intent = Intent(context, CallForegroundService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_PEER, peerName)
                putExtra(EXTRA_VIDEO, video)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ContextCompat.startForegroundService(context, intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        /** Stops the service and removes both call notifications. */
        fun stop(context: Context) {
            running = false
            runCatching { context.stopService(Intent(context, CallForegroundService::class.java)) }
            CallNotifier.cancelIncoming(context)
        }

        /** Posts the full-screen "incoming call" notification (no service yet). */
        fun showIncoming(context: Context, peerName: String, video: Boolean) {
            CallNotifier.showIncoming(context, peerName, video)
        }

        fun hideIncoming(context: Context) = CallNotifier.cancelIncoming(context)
    }
}

/** Channels + notification builders shared by the service and the controller. */
object CallNotifier {
    const val NOTIFICATION_ID = 4201
    private const val INCOMING_ID = 4202

    private const val CHANNEL_INCOMING = "incoming_calls"
    private const val CHANNEL_ONGOING = "call_ongoing"

    fun ensureChannels(context: Context, strings: Strings = stringsNow()) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_INCOMING) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_INCOMING,
                    strings.callNotificationIncoming,
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = strings.callNotificationIncomingBody
                    enableVibration(true)
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                },
            )
        }
        if (manager.getNotificationChannel(CHANNEL_ONGOING) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ONGOING,
                    strings.callInProgress,
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = strings.callNotificationOngoingBody
                    setShowBadge(false)
                    setSound(null, null)
                },
            )
        }
    }

    fun showIncoming(context: Context, peerName: String, video: Boolean) {
        try {
            val s = stringsNow()
            ensureChannels(context, s)
            val contentIntent = appPendingIntent(context)
            val builder = NotificationCompat.Builder(context, CHANNEL_INCOMING)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle(if (video) s.callIncomingVideo else s.callIncomingVoice)
                .setContentText(peerName.ifBlank { s.callNotificationUnknownContact })
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setOngoing(true)
                .setAutoCancel(false)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setContentIntent(contentIntent)
            // Full-screen intent (lockscreen/background incoming call) is
            // optional: missing USE_FULL_SCREEN_INTENT/permission must only
            // downgrade the notification, never crash.
            if (contentIntent != null) builder.setFullScreenIntent(contentIntent, true)
            NotificationManagerCompat.from(context).notify(INCOMING_ID, builder.build())
        } catch (_: Throwable) {
            // Notification permission revoked / OEM restriction: the in-app
            // ringing screen still shows and the call is still acceptible.
        }
    }

    fun cancelIncoming(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(INCOMING_ID) }
    }

    fun ongoingNotification(
        context: Context,
        peerName: String,
        video: Boolean,
        dialing: Boolean,
        strings: Strings = stringsNow(),
    ): Notification = NotificationCompat.Builder(context, CHANNEL_ONGOING)
        .setSmallIcon(android.R.drawable.stat_notify_chat)
        .setContentTitle(
            when {
                dialing && video -> strings.callNotificationVideoStarting
                dialing -> strings.callNotificationVoiceStarting
                video -> strings.callNotificationVideoOngoing
                else -> strings.callNotificationVoiceOngoing
            },
        )
        .setContentText(peerName.ifBlank { strings.callNotificationOneToOne })
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setCategory(NotificationCompat.CATEGORY_CALL)
        .setOngoing(true)
        .setSilent(true)
        .setShowWhen(false)
        .setContentIntent(appPendingIntent(context))
        .build()

    /** Null instead of throwing: PendingIntent creation can fail on some OEMs. */
    private fun appPendingIntent(context: Context): PendingIntent? = runCatching {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }.getOrNull()
}
