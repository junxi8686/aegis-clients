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
import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.data.BackgroundPoller
import com.aegis.chat.data.NotificationDecision

/**
 * Notification channels + posting for real incoming chat messages.
 *
 * Local-only: there is no FCM/Google service, so notifications are produced by
 * the app's own WebSocket while the process is alive, or by the 15-minute
 * worker / the keep-alive service's poller when it is not.
 *
 * Grouping (task-19):
 *  - one conversation = one group (`room:<id>`) with a child per message count
 *    plus a group summary, so Android collapses five messages from the same chat
 *    into a single stack instead of five rows;
 *  - several conversations = one InboxStyle digest (`background` group) posted by
 *    [notifyBackgroundDigest], so the pull-down tray reads like a list of chats;
 *  - a muted conversation still posts (the unread badge must keep counting) but
 *    is silent, and its digest line is marked as such.
 */
object ChatNotificationManager {

    const val CHANNEL_MESSAGES = "messages"
    const val CHANNEL_CONNECTION = "connection"
    const val CHANNEL_BACKGROUND = "background_sync"
    const val EXTRA_ROOM_ID = "com.aegis.chat.extra.ROOM_ID"

    /** Group key used by the "N 条新消息" digest of the worker/service. */
    const val GROUP_BACKGROUND = "background-digest"

    private const val SMALL_ICON = android.R.drawable.stat_notify_chat

    /** Child notification id for one conversation (stable per room). */
    fun roomNotificationId(roomId: String): Int = roomId.hashCode()

    /** Summary notification id for one conversation's group. */
    fun summaryNotificationId(groupKey: String): Int = ("summary:" + groupKey).hashCode()

    /** Fixed id for the multi-conversation digest. */
    const val BACKGROUND_DIGEST_ID = 4_200

    fun ensureChannels(context: Context, strings: Strings = stringsNow()) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_MESSAGES) == null) {
            val channel = NotificationChannel(
                CHANNEL_MESSAGES,
                strings.notifChatMessages,
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = strings.notifChatMessagesDesc
                enableVibration(true)
                enableLights(true)
            }
            manager.createNotificationChannel(channel)
        }
        if (manager.getNotificationChannel(CHANNEL_CONNECTION) == null) {
            val channel = NotificationChannel(
                CHANNEL_CONNECTION,
                strings.notifConnectionChannel,
                NotificationManager.IMPORTANCE_MIN,
            ).apply {
                description = strings.notifConnectionChannelDesc
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }
            manager.createNotificationChannel(channel)
        } else {
            // 这条通道只是「前台服务必须挂一条通知」的容器，正文是静态的。以前按
            // IMPORTANCE_LOW 建的，会占状态栏；系统不允许就地改级别，所以删掉重建
            // （这里没有任何用户可配置项，删了不会丢设置）。
            val existing = manager.getNotificationChannel(CHANNEL_CONNECTION)
            if (existing != null && existing.importance > NotificationManager.IMPORTANCE_MIN) {
                manager.deleteNotificationChannel(CHANNEL_CONNECTION)
                manager.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_CONNECTION,
                        strings.notifConnectionChannel,
                        NotificationManager.IMPORTANCE_MIN,
                    ).apply {
                        description = strings.notifConnectionChannelDesc
                        setShowBadge(false)
                        setSound(null, null)
                        enableVibration(false)
                    },
                )
            }
        }
        if (manager.getNotificationChannel(CHANNEL_BACKGROUND) == null) {
            val channel = NotificationChannel(
                CHANNEL_BACKGROUND,
                strings.notifBackgroundCheck,
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = strings.notifBackgroundCheckDesc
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

    /** PendingIntent that opens the app on the chat list (digest notifications). */
    private fun openAppIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context,
            BACKGROUND_DIGEST_ID,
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
            .setGroupSummary(false)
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
        val posted = runCatching {
            NotificationManagerCompat.from(context).notify(roomNotificationId(roomId), builder.build())
        }.isSuccess
        if (posted) {
            RecentMessages.record(decision.groupKey, decision.body, decision.title)
            postGroupSummary(context, decision, roomId, unreadCount)
        }
    }

    /**
     * Collapses every message of one conversation into a single stack. Android
     * hides the children behind this summary when the user taps the group, so the
     * tray shows one row per chat with "N 条新消息".
     */
    private fun postGroupSummary(
        context: Context,
        decision: NotificationDecision,
        roomId: String,
        unreadCount: Int,
    ) {
        val s = stringsNow()
        val lines = RecentMessages.lines(decision.groupKey)
        val text = if (unreadCount > 1) s.notifUnreadCount(unreadCount) else decision.body
        val style = NotificationCompat.InboxStyle().setBigContentTitle(decision.title)
        lines.takeLast(5).forEach { style.addLine(it) }
        if (lines.isNotEmpty()) {
            style.setSummaryText(
                if (unreadCount > 1) s.notifUnreadCount(unreadCount) else s.notifNewMessage,
            )
        }
        val summary = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(SMALL_ICON)
            .setContentTitle(decision.title)
            .setContentText(text)
            .setStyle(style)
            .setGroup(decision.groupKey)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setNumber(unreadCount)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openRoomIntent(context, roomId))
            .build()
        runCatching {
            NotificationManagerCompat.from(context)
                .notify(summaryNotificationId(decision.groupKey), summary)
        }
    }

    /**
     * One digest for every conversation with waiting messages — posted by
     * [com.aegis.chat.data.BackgroundPoller] when the socket is not running.
     * Returns true when it was actually posted.
     */
    fun notifyBackgroundDigest(context: Context, lines: List<BackgroundPoller.DigestLine>): Boolean {
        if (lines.isEmpty()) return false
        if (!canPostNotifications(context)) return false
        val s = stringsNow()
        ensureChannels(context, s)
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        val total = lines.sumOf { it.count }
        val allMuted = lines.all { it.muted }
        val style = NotificationCompat.InboxStyle().setBigContentTitle(s.notifNewMessages(total))
        lines.take(5).forEach { line ->
            val prefix = if (line.muted) "🔕 " else ""
            style.addLine("$prefix${line.title(s)} · ${line.countLabel(s)}")
        }
        if (lines.size > 5) style.setSummaryText(s.notifMoreChats(lines.size - 5))
        val first = lines.first()
        val builder = NotificationCompat.Builder(context, CHANNEL_BACKGROUND)
            .setSmallIcon(SMALL_ICON)
            .setContentTitle(
                if (lines.size == 1) first.title(s) else s.notifChatsWithNew(lines.size),
            )
            .setContentText(
                if (lines.size == 1) {
                    first.countLabel(s)
                } else {
                    s.notifOpenToView(total)
                },
            )
            .setStyle(style)
            .setNumber(total)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setGroup(GROUP_BACKGROUND)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(
                if (lines.size == 1) openRoomIntent(context, first.roomId) else openAppIntent(context),
            )
            .setPriority(
                if (allMuted) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_DEFAULT,
            )
        // Every conversation in DND: count them, never make a sound.
        if (allMuted) {
            builder.setSilent(true)
            builder.setVibrate(longArrayOf())
            builder.setSound(null)
        }
        return runCatching {
            manager.notify(BACKGROUND_DIGEST_ID, builder.build())
            true
        }.getOrDefault(false)
    }

    /**
     * 前台服务那条**静态**常驻通知（Android 8+ 强制要求前台服务挂一条，见
     * [Strings.bgPersistentRequired]）。
     *
     * 连接状态**不进系统通知**：以前这里会写「正在连接服务器…／已连接／断线重连」，
     * 每次状态变化都重发一次，冷启动就弹一条「正在连接服务器」，用户明确不要
     * （连接/断线/重连一律只在界面里用轻提示，见 MainActivity 的 link 提示）。
     * 所以这条通知的正文只有一个不变的中性文案，不再随 LinkStatusStore 变化。
     */
    fun connectionNotification(context: Context): Notification {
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
        val s = stringsNow()
        return NotificationCompat.Builder(context, CHANNEL_CONNECTION)
            .setSmallIcon(SMALL_ICON)
            .setContentTitle(s.appName)
            .setContentText(s.notifConnectionIdle)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setContentIntent(pending)
            .build()
    }

    /** Clears every notification of one conversation (opened / read). */
    fun clearRoom(context: Context, roomId: String, groupKey: String) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(roomNotificationId(roomId))
            NotificationManagerCompat.from(context).cancel(summaryNotificationId(groupKey))
        }
        RecentMessages.clear(groupKey)
    }

    /**
     * Last few lines per group, so the group summary can show the actual texts
     * without keeping a database of notifications. Bounded on purpose.
     */
    private object RecentMessages {
        private const val PER_GROUP = 5
        private const val GROUPS = 8
        private val byGroup = LinkedHashMap<String, ArrayDeque<String>>()

        @Synchronized
        fun record(groupKey: String, body: String, title: String) {
            val queue = byGroup.getOrPut(groupKey) { ArrayDeque() }
            queue.addLast(
                if (body.isBlank()) title else stringsNow().notifTitleBody(title, body),
            )
            while (queue.size > PER_GROUP) queue.removeFirst()
            // Keep the map small: drop the oldest conversations first.
            while (byGroup.size > GROUPS) {
                val oldest = byGroup.keys.firstOrNull() ?: break
                byGroup.remove(oldest)
            }
        }

        @Synchronized
        fun lines(groupKey: String): List<String> = byGroup[groupKey]?.toList().orEmpty()

        @Synchronized
        fun clear(groupKey: String) {
            byGroup.remove(groupKey)
        }
    }
}
