package com.aegis.chat.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import com.aegis.chat.data.AppVisibility
import com.aegis.chat.data.BackgroundPoller
import com.aegis.chat.data.LinkPhase
import com.aegis.chat.data.LinkStatusStore
import com.aegis.chat.data.NetworkMonitor
import com.aegis.chat.data.ReconnectBackoff
import com.aegis.chat.data.ReconnectSignal
import com.aegis.chat.notify.ChatNotificationManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.random.Random

/**
 * Foreground service that keeps the chat process alive while the user is logged
 * in, so the in-app WebSocket keeps receiving messages (and posting local
 * notifications) when the app is in the background.
 *
 * There is no FCM/Google service in this self-hosted setup. The reliability model
 * is the one WeChat/Telegram use on ROMs without Google push, in three layers:
 *
 *  1. **常驻连接**: `START_STICKY` + `stopWithTask=false`. A low-memory kill makes
 *     the system recreate this service with a null intent; we immediately ask the
 *     UI to re-open the socket and put the ongoing notification back.
 *  2. **重连节奏 + 网络变化**: while the socket is down this service walks
 *     [ReconnectBackoff] (1s → 2s → … → 60s, never gives up) and emits
 *     `ReconnectSignal` — the socket itself only retries on its own schedule when
 *     the app UI owns it, so the two never fight. [NetworkMonitor] additionally
 *     asks for an immediate retry whenever a network appears.
 *  3. **兜底轮询**: when the UI is gone (task swiped away) the in-process socket
 *     cannot exist at all. The service then polls the REST delta every
 *     [POLL_INTERVAL_MS] and posts one grouped "N 条新消息" notification, which
 *     is what actually delivers messages while the app is closed. With the
 *     service off, the 15-minute WorkManager job does the same thing (slower).
 */
class ConnectionService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var watchdog: Job? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        ChatNotificationManager.ensureChannels(this)
        NetworkMonitor.attach(this)
        startAsForeground()
        startWatchdog()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // A null intent means the system recreated us after a kill (START_STICKY):
        // that is exactly the moment to ask the UI for a fresh socket.
        if (intent == null) {
            LinkStatusStore.onDropped(hasNetwork = NetworkMonitor.isOnline(this))
            ReconnectSignal.requestReconnect()
        }
        startAsForeground()
        return START_STICKY
    }

    /**
     * Swiping the app away must not stop the connection: `stopWithTask=false`
     * keeps us alive. The composition (and with it the socket) *is* gone though,
     * so the link state is forced to "reconnecting" — that is what puts the
     * poller in charge of delivering messages until the user opens the app again,
     * and it stops the ongoing notification from claiming "已连接" while the
     * socket no longer exists.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        LinkStatusStore.onDropped(hasNetwork = NetworkMonitor.isOnline(this))
        requestImmediatePoll()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        running = false
        watchdog?.cancel()
        scope.cancel()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // -- internals ------------------------------------------------------------

    private fun startAsForeground() {
        val notification = ChatNotificationManager.connectionNotification(this)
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

    /**
     * Reconnect driver. Two independent duties in one loop:
     *  - while the socket is down, tick the [ReconnectBackoff] schedule;
     *  - while the UI is not visible, poll the REST delta on a slow cadence.
     */
    private fun startWatchdog() {
        if (watchdog != null) return
        watchdog = scope.launch {
            var attempt = 0
            var lastPollAt = 0L
            while (isActive) {
                val status = LinkStatusStore.snapshot()
                val online = status.phase == LinkPhase.Online
                if (online) {
                    attempt = 0
                } else {
                    attempt = ReconnectBackoff.nextAttempt(attempt)
                    LinkStatusStore.onAttempt(attempt)
                }

                // Background delivery: with the UI gone the socket cannot exist, so
                // the poller is what actually keeps messages arriving. While the
                // socket is still alive in the background (user pressed Home) the
                // WebSocket already notifies — polling then would double-notify.
                val needsPoll = !AppVisibility.isForeground && !online
                val dueForPoll = needsPoll &&
                    System.currentTimeMillis() - lastPollAt >= POLL_INTERVAL_MS
                if (dueForPoll) {
                    lastPollAt = System.currentTimeMillis()
                    runCatching { BackgroundPoller.poll(this@ConnectionService) }
                }

                val sleep = if (online) {
                    ONLINE_TICK_MS
                } else {
                    val base = ReconnectBackoff.delayFor(attempt)
                    val jitter = Random.nextLong(0L, (base * ReconnectBackoff.JITTER_RATIO).toLong() + 1L)
                    // A network change wakes us earlier via `ReconnectSignal`.
                    base + jitter
                }
                if (!online) ReconnectSignal.requestReconnect()
                delay(sleep.coerceAtLeast(MIN_TICK_MS))
            }
        }
    }

    private fun requestImmediatePoll() {
        scope.launch {
            runCatching { BackgroundPoller.poll(this@ConnectionService) }
        }
    }

    companion object {
        private const val NOTIFICATION_ID = 4101

        /** Socket alive and UI visible: just keep the process warm. */
        private const val ONLINE_TICK_MS = 30_000L

        /** UI gone: REST polling cadence (cheap: one list request per account). */
        private const val POLL_INTERVAL_MS = 60_000L

        private const val MIN_TICK_MS = 500L

        @Volatile
        private var connected: Boolean = false

        @Volatile
        private var running: Boolean = false

        /** Starts (or keeps) the foreground service; safe to call repeatedly. */
        fun start(context: Context) {
            val intent = Intent(context, ConnectionService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, ConnectionService::class.java)) }
        }

        fun isRunning(): Boolean = running

        /**
         * 只记下连接状态，**不发任何通知**。
         *
         * 以前这里会按「已连接 / 正在连接」重发那条常驻通知：冷启动一瞬间就弹一条
         * 「正在连接服务器」，用户明确不要连接状态进系统通知。现在连接/断线/重连
         * 只在界面里用轻提示（MainActivity 的 link snackbar），常驻通知的正文是
         * 静态的 [ChatNotificationManager.connectionNotification]。
         */
        fun updateConnected(isConnected: Boolean) {
            connected = isConnected
        }

        /** 当前是否在线（仅供界面/诊断读取；服务自己用 [LinkStatusStore]）。 */
        fun isConnected(): Boolean = connected
    }
}
