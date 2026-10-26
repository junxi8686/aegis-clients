package com.aegis.chat.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.aegis.chat.MainActivity
import com.aegis.chat.net.ApiClient
import com.aegis.chat.net.ServerStore
import com.aegis.chat.notify.ChatNotificationManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Best-effort 15-minute background refresh used when the realtime foreground
 * service is OFF (the default). It never decrypts messages: E2EE payloads are
 * opaque, so the notification only says how many new messages a room has; the
 * real content is read after the user opens the app.
 *
 * Duplicate suppression: the last notified `seq` per room is persisted, so the
 * same messages are not announced again on the next tick.
 */
class PeriodicSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        runCatching {
            val context = applicationContext
            val store = ServerStore(context)
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            var total = 0
            store.list().forEach { server ->
                val account = server.activeAccount?.takeIf { it.isLoggedIn } ?: return@forEach
                val api = ApiClient(server.baseUrl) { account.token }
                val rooms = runCatching { api.rooms() }.getOrNull() ?: return@forEach
                val cache = ChatCache(context, server.id, account.id)
                rooms.forEach { room ->
                    val roomKey = "${server.id}:${room.id}"
                    val localAfter = maxOf(cache.lastReadSeq(room.id), prefs.getLong(roomKey, 0L))
                    val page = runCatching {
                        api.messages(room.id, afterSeq = localAfter, limit = 20)
                    }.getOrNull() ?: return@forEach
                    val incoming = page.messages.filter {
                        it.senderId != account.id && !it.isDeleted
                    }
                    if (incoming.isEmpty()) return@forEach
                    val newest = incoming.last().seq
                    notifyNewMessages(context, server.name, room.name, room.id, incoming.size)
                    prefs.edit().putLong(roomKey, newest).apply()
                    total += incoming.size
                }
                cache.close()
            }
            if (total > 0) Result.success() else Result.success()
        }.getOrElse { Result.success() } // best effort: never let the OS mark it failed
    }

    private fun notifyNewMessages(
        context: Context,
        serverName: String,
        roomName: String,
        roomId: String,
        count: Int,
    ) {
        ChatNotificationManager.ensureChannels(context)
        if (!ChatNotificationManager.canPostNotifications(context)) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            manager.getNotificationChannel(CHANNEL_SYNC) == null
        ) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_SYNC, "后台消息检查", NotificationManager.IMPORTANCE_DEFAULT)
                    .apply {
                        description = "实时后台关闭时，每 15 分钟检查一次新消息（尽力而为）"
                    },
            )
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(ChatNotificationManager.EXTRA_ROOM_ID, roomId)
        }
        val pending = PendingIntent.getActivity(
            context,
            roomId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_SYNC)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(roomName.ifBlank { serverName })
            .setContentText("$count 条新消息（后台检查，内容端到端加密）")
            .setAutoCancel(true)
            .setContentIntent(pending)
            .setGroup(serverName)
            .setNumber(count)
            .build()
        runCatching { manager.notify(roomId.hashCode(), notification) }
    }

    private companion object {
        const val PREFS_NAME = "chatui_periodic_sync"
        const val CHANNEL_SYNC = "background_sync"
    }
}
