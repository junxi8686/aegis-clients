package com.aegis.chat.data

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.aegis.chat.notify.ChatNotificationManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Best-effort 15-minute background refresh, used whenever the realtime service is
 * off (the default) or the system killed it anyway.
 *
 * It answers exactly one question — "how many new messages are waiting, in which
 * conversation" — and posts **one** grouped notification. It deliberately does
 * not download or merge the backlog: E2EE payloads are opaque here, and the user
 * opening the app is what pulls the messages (see [MessageCatchUp], which the chat
 * screen and the service use for that).
 *
 * Duplicate suppression lives in [SeqCursorStore]: the last announced `seq` per
 * room is persisted, so a message is announced once even if the worker runs late,
 * runs twice, or the process dies between two ticks.
 */
class PeriodicSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        runCatching {
            ChatNotificationManager.ensureChannels(applicationContext)
            // The worker counts as "background": make sure the in-app socket does
            // not double-notify if the app happens to be open when it runs.
            BackgroundPoller.poll(applicationContext)
        }
        // Always success: a failed worker gets retried with its own backoff, which
        // would hammer an unreachable self-hosted server. The next 15-minute tick
        // is the retry.
        Result.success()
    }
}
