package com.aegis.chat.data

import android.content.Context
import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.net.ApiClient
import com.aegis.chat.net.ServerStore
import com.aegis.chat.notify.ChatNotificationManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The "兜底" half of the keep-alive design: one REST pass over every logged-in
 * account that reports **how many** messages are waiting per conversation and
 * posts one grouped notification. It never decrypts anything (E2EE payloads are
 * opaque to the notification layer), so the notification reads
 * "3 条新消息" and the real text appears when the user opens the app.
 *
 * Two callers:
 *  - [PeriodicSyncWorker] — every 15 minutes, when no persistent connection runs;
 *  - [com.aegis.chat.service.ConnectionService] — every 60 s while the realtime
 *    notification is up but the app UI is gone (swiped away), which is the only
 *    moment the in-process WebSocket cannot exist.
 *
 * The seq cursor ([SeqCursorStore]) makes it idempotent: the same message is
 * announced once, and a cursor that jumped over deleted rows is not re-requested.
 */
object BackgroundPoller {

    /** One conversation with waiting messages, ready for the notification. */
    data class DigestLine(
        val roomId: String,
        val serverName: String,
        val roomName: String,
        val count: Int,
        val atLeast: Boolean,
        /** Do-not-disturb conversation: counted, but the notification stays silent. */
        val muted: Boolean,
    ) {
        fun title(strings: Strings = stringsNow()): String =
            roomName.ifBlank { serverName.ifBlank { strings.notifNewMessage } }

        fun countLabel(strings: Strings = stringsNow()): String = when {
            atLeast -> strings.notifNewMessagesAtLeast(SeqGap.PAGE_LIMIT)
            count == 1 -> strings.notifOneNewMessage
            else -> strings.notifNewMessages(count)
        }
    }

    data class Summary(
        val lines: List<DigestLine>,
        val total: Int,
        val notified: Boolean,
        val errors: Int,
    ) {
        val hasNew: Boolean get() = lines.isNotEmpty()
    }

    /**
     * One full pass. [notify] false = only measure (used by tests / dry runs).
     *
     * Failures are per-account and per-room: one unreachable server must not stop
     * the others, and the whole pass never throws — WorkManager would otherwise
     * mark a healthy run as failed.
     */
    suspend fun poll(
        context: Context,
        notify: Boolean = true,
        onlyServerId: String? = null,
    ): Summary = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val store = ServerStore(app)
        val cursorStore = SeqCursorStore(app)
        val lines = mutableListOf<DigestLine>()
        var errors = 0
        var pendingTotal = 0

        store.list().forEach server@{ server ->
            if (onlyServerId != null && server.id != onlyServerId) return@server
            val account = server.activeAccount?.takeIf { it.isLoggedIn } ?: return@server
            val api = ApiClient(server.baseUrl, tokenProvider = { account.token })
            val rooms = runCatching { api.rooms() }.getOrNull()
            if (rooms == null) {
                errors += 1
                return@server
            }
            val catchUp = MessageCatchUp(api, cursorStore, server.id, account.id)
            val cache = runCatching { ChatCache(app, server.id, account.id) }.getOrNull()
            // One query instead of one per room: DND conversations still count as
            // unread but must not make a sound.
            val mutedRooms = runCatching { cache?.mutedRoomIds().orEmpty() }.getOrDefault(emptySet())
            try {
                rooms.forEach room@{ room ->
                    val muted = room.id in mutedRooms
                    // Cursor = "already announced or already read"; both count as seen.
                    val readSeq = runCatching { cache?.lastReadSeq(room.id) ?: 0L }.getOrDefault(0L)
                    val since = maxOf(catchUp.cursorFor(room.id), readSeq)
                    val peek = catchUp.peek(room.id, since)
                    if (!peek.ok) {
                        errors += 1
                        return@room
                    }
                    if (peek.visible <= 0) return@room
                    // Visible in the top bar while the pass runs ("正在同步 N 条").
                    pendingTotal += peek.visible
                    SyncProgress.begin(pendingTotal)
                    lines += DigestLine(
                        roomId = room.id,
                        serverName = server.name,
                        roomName = room.name,
                        count = peek.visible,
                        atLeast = peek.atLeast,
                        muted = muted,
                    )
                    // Advance only after the notification is (about to be) posted:
                    // a crash in between re-announces instead of losing the message.
                    // A truncated page ("200+") stops at the newest row it actually
                    // saw, so the next pass keeps counting the rest honestly.
                    cursorStore.markSynced(
                        server.id,
                        account.id,
                        room.id,
                        if (peek.atLeast) peek.newestSeq else peek.lastSeq,
                    )
                    cursorStore.addSkipped(server.id, account.id, room.id, peek.skipped)
                }
            } finally {
                runCatching { cache?.close() }
            }
        }

        SyncProgress.clear()
        val sorted = lines.sortedByDescending { it.count }
        var notified = false
        if (notify && sorted.isNotEmpty() && !AppVisibility.isForeground) {
            notified = ChatNotificationManager.notifyBackgroundDigest(app, sorted)
        }
        Summary(
            lines = sorted,
            total = sorted.sumOf { it.count },
            notified = notified,
            errors = errors,
        )
    }
}
