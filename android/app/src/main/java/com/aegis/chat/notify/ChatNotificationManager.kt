package com.aegis.chat.notify

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.aegis.chat.MainActivity
import com.aegis.chat.data.NotificationDecision

/**
 * Notification channels + posting for real incoming chat messages.
 *
 * Local-only: there is no FCM/Google service, so notifications are produced by
 * the app's own WebSocket while the process is alive. A muted conversation still
 * posts (the unread badge must keep counting) but is silent.
 */
object ChatNotificationManager {

    const val CHANNEL_MESSAGES = "messages"
    const val CHANNEL_CONNECTION = "connection"
    const val EXTRA_ROOM_ID = "com.aegis.chat.extra.ROOM_ID"

    private const val SMALL_ICON = android.R.drawable.stat_notify_chat

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_MESSAGES) == null) {
            val channel = NotificationChannel(
                CHANNEL_MESSAGES,
                "聊天消息",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "收到新消息时的提醒（可在设置里关闭）"
                enableVibration(true)
                enableLights(true)
            }
            manager.createNotificationChannel(channel)
        }
        if (manager.getNotificationChannel(CHANNEL_CONNECTION) == null) {
            val channel = NotificationChannel(
                CHANNEL_CONNECTION,
                "连接状态",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "保持与自托管服务器的连接（低优先级常驻通知）"
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    /** True when the user allowed notifications (Android 13+ runtime permission included). */
    fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    /** PendingIntent that opens the app straight into one room. */
    fun openRoomIntent(context: Context, roomId: String): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_ROOM_ID, roomId)
        }
        return PendingIntent.getActivity(
            context,
            roomId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /** One message notification; [roomId] identifies the conversation (and its group). */
    fun notifyMessage(
        context: Context,
        decision: NotificationDecision,
        roomId: String,
        unreadCount: Int,
    ) {
        if (!decision.notify || !canPostNotifications(context)) return
        ensureChannels(context)
        val builder = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(SMALL_ICON)
            .setContentTitle(decision.title)
            .setContentText(decision.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(decision.body))
            .setPriority(
                if (decision.silent) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH,
            )
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setGroup(decision.groupKey)
            .setNumber(unreadCount)
            .setAutoCancel(true)
            .setContentIntent(openRoomIntent(context, roomId))
        if (decision.silent) {
            builder.setSilent(true)
            builder.setDefaults(0)
            builder.setVibrate(longArrayOf())
        } else {
            if (!decision.sound) builder.setSound(null)
            if (!decision.vibrate) builder.setVibrate(longArrayOf())
        }
        NotificationManagerCompat.from(context).notify(roomId.hashCode(), builder.build())
    }

    /** Notification used by [ConnectionService] to stay in the foreground. */
    fun connectionNotification(context: Context, connected: Boolean): Notification {
        ensureChannels(context)
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, CHANNEL_CONNECTION)
            .setSmallIcon(SMALL_ICON)
            .setContentTitle("Aegis 正在保持连接")
            .setContentText(
                if (connected) {
                    "实时后台已开启 · 新消息会提醒；可在设置里关闭"
                } else {
                    "正在连接服务器…"
                },
            )
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setContentIntent(pending)
            .build()
    }
}
