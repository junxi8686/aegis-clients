package com.aegis.chat.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.net.ApiException
import com.aegis.chat.net.AttachmentEnc
import com.aegis.chat.net.CardUserDto
import com.aegis.chat.net.DtoJson
import org.json.JSONObject

/**
 * Lifecycle of one queued outgoing message.
 *
 * ```
 *            enqueue               attempt starts
 *   (new) ──────────► Queued ──────────────► Sending
 *                       ▲   │                    │
 *      backoff timer    │   │ 2xx + server echo  │
 *                       │   └──────────────► delivered (row removed)
 *                       │                        │
 *                       │ 5th retryable failure  │ non-retryable 4xx
 *                       └──── Failed  ◄──────────┴──► Permanent
 * ```
 *
 * [Failed] means "the automatic retries ran out"; [Permanent] means "retrying
 * this unchanged will never work" (400/401/403/404/409/413, missing key, lost
 * attachment bytes). Both keep the message on disk with a retry button, so
 * nothing the user typed is ever thrown away.
 */
enum class OutboxState {
    /** Waiting for its turn or for the backoff window to open. */
    Queued,

    /** An attempt is on the wire right now (also the state a crash recovers from). */
    Sending,

    /** Retries exhausted ([OutboxPolicy.MAX_ATTEMPTS]); manual retry only. */
    Failed,

    /** Non-retryable failure; manual retry only. */
    Permanent,
    ;

    /** True for the two states that show a failed bubble + retry button. */
    val isFailure: Boolean get() = this == Failed || this == Permanent
}

/**
 * One persisted outgoing message.
 *
 * [clientMsgId] is the queue's unique key *and* the server's idempotency key,
 * so a retry can never create a second message server-side. Attachment bytes
 * are deliberately not persisted (they stay in memory for the length of the
 * attempt): only an attachment that already reached `/uploads` can be resumed
 * after a restart, through [attachmentId] + [attachmentEnc].
 */
data class OutboxEntry(
    val clientMsgId: String,
    val roomId: String,
    /** null for plain text, `image`/`file`/`voice` for attachments. */
    val kind: String? = null,
    val text: String = "",
    val fileName: String? = null,
    val fileMime: String? = null,
    val fileSize: Long = 0L,
    val durationMs: Long = 0L,
    /**
     * 0.1.13 名片消息：`kind = "card"` 时指向的那个人（服务端存 `cardUserId`）。
     *
     * 目标**必须是服务器上的活跃用户**，所以点「发送名片」时拿到的是真实 id，
     * 不是一个昵称字符串——昵称可以重复，id 不会。
     */
    val cardUserId: String? = null,
    /**
     * 名片里那张卡的资料快照（昵称 / 数字 ID / 头像），只在**本机**用：
     * 待发气泡要立刻画得出卡片，不能等服务器把 `cardUser` 回过来。
     *
     * 发出去时只发 [cardUserId]——资料由服务端解析，客户端不能伪造别人的名片。
     */
    val cardUser: CardUserDto? = null,
    val replyToId: String? = null,
    val replyToSender: String? = null,
    val replyToText: String? = null,
    /** `/uploads` id once the (already encrypted) blob is stored server-side. */
    val attachmentId: String? = null,
    val attachmentEnc: AttachmentEnc? = null,
    /**
     * True when the message was composed for a room that carries E2EE history.
     * Such an entry may never be delivered as plaintext, even if this device
     * lost the key between enqueue and attempt.
     */
    val requireEncryption: Boolean = false,
    val createdAt: Long = 0L,
    val attempts: Int = 0,
    val nextAttemptAt: Long = 0L,
    val state: OutboxState = OutboxState.Queued,
    /** Last backend reason (already user-facing) shown under the failed bubble. */
    val lastError: String? = null,
) {
    val isAttachment: Boolean get() = kind == "image" || kind == "file" || kind == "voice"

    /** 0.1.13：这条排队中的消息是名片（`kind = "card"` + 目标 id）。 */
    val isCard: Boolean get() = kind == "card" && !cardUserId.isNullOrBlank()

    fun toLocalMessage(
        myId: String,
        timeLabel: String,
        localBytes: ByteArray? = null,
        uploading: Boolean = false,
    ): Message = Message(
        id = LOCAL_ID + clientMsgId,
        text = text,
        time = timeLabel,
        mine = true,
        senderId = myId,
        roomId = roomId,
        replyToId = replyToId,
        replyToSender = replyToSender,
        replyToText = replyToText,
        status = if (state.isFailure) MessageStatus.Failed else MessageStatus.Pending,
        clientMsgId = clientMsgId,
        failureReason = if (state.isFailure) {
            lastError
        } else {
            // Still queued: show the retry counter instead of an error.
            OutboxPolicy.progressLabel(attempts, state)
        },
        kind = kind,
        fileName = fileName,
        fileMime = fileMime,
        fileSize = fileSize,
        durationMs = durationMs,
        cardUserId = cardUserId,
        cardUser = cardUser,
        attachmentId = attachmentId,
        attachmentEnc = attachmentEnc,
        attachmentUploading = uploading,
        localImageBytes = localBytes?.takeIf { kind == "image" },
        localFileBytes = localBytes?.takeIf { kind == "file" || kind == "voice" },
        encrypted = requireEncryption || attachmentEnc != null,
        createdAtMillis = createdAt,
    )

    companion object {
        const val LOCAL_ID = "local-"
    }
}

/**
 * Pure retry policy: backoff steps, what counts as retryable and when to give
 * up. Kept free of Android so the whole matrix is unit-testable.
 *
 * Backoff is 10s → 30s → 2min → 10min after the 1st..4th failure; the 5th
 * failure stops the automatic retries (5 attempts in total).
 */
object OutboxPolicy {
    const val MAX_ATTEMPTS = 5

    /** Delay after the n-th failed attempt (1-based). */
    val BACKOFF_MILLIS: LongArray = longArrayOf(10_000L, 30_000L, 120_000L, 600_000L)

    fun backoffMillis(failedAttempt: Int): Long = when {
        failedAttempt <= 0 -> 0L
        failedAttempt >= BACKOFF_MILLIS.size -> BACKOFF_MILLIS.last()
        else -> BACKOFF_MILLIS[failedAttempt - 1]
    }

    /**
     * Retryable = "the same request could work later": offline/timeout/bad
     * response, 5xx, 408 and 429 (the server even says how long to wait).
     * Everything else in the 4xx family is a permanent rejection, as are the
     * client-side refusals (no room key, lost attachment bytes, TLS pin).
     */
    fun isRetryable(error: ApiException?): Boolean {
        if (error == null) return true
        when (error.code) {
            "E2EE_UNAVAILABLE", "ATTACHMENT_LOST", "NO_ROOM", "CERT_PIN_MISMATCH", "TLS_ERROR" -> return false
        }
        if (error.isTransport) return true
        if (error.retryAfterSeconds > 0) return true
        val status = error.httpStatus
        return when {
            status <= 0 -> true
            status == 408 || status == 429 -> true
            status in 500..599 -> true
            status in 400..499 -> false
            else -> status >= 500
        }
    }

    /** State after the [attempts]-th failure of [retryable] kind. */
    fun nextState(attempts: Int, retryable: Boolean): OutboxState = when {
        !retryable -> OutboxState.Permanent
        attempts >= MAX_ATTEMPTS -> OutboxState.Failed
        else -> OutboxState.Queued
    }

    /** "第 3/5 次失败，2 分钟后再试" — shown under a queued/failed bubble. */
    fun progressLabel(
        attempts: Int,
        state: OutboxState,
        strings: Strings = stringsNow(),
    ): String? = when {
        state.isFailure -> strings.bgOutboxStopped("$attempts/$MAX_ATTEMPTS", MAX_ATTEMPTS)
        attempts <= 0 -> null
        else -> strings.bgOutboxRetry(attempts, MAX_ATTEMPTS)
    }
}

/** Pluggable persistence so the queue can be tested without SQLite. */
interface OutboxStorage {
    fun load(): List<OutboxEntry>
    fun put(entry: OutboxEntry)
    fun delete(clientMsgId: String)
    fun clear()
}

/** In-memory backend: used by unit tests and by sessions without a cache. */
class MemoryOutboxStorage : OutboxStorage {
    private val rows = LinkedHashMap<String, OutboxEntry>()

    override fun load(): List<OutboxEntry> = rows.values.toList()
    override fun put(entry: OutboxEntry) {
        rows[entry.clientMsgId] = entry
    }

    override fun delete(clientMsgId: String) {
        rows.remove(clientMsgId)
    }

    override fun clear() = rows.clear()
}

/**
 * SQLite queue, one row per `clientMsgId`, scoped by `(server, account)` the
 * same way [ChatCache] is. A separate file keeps schema migrations of the chat
 * cache from ever wiping pending sends.
 */
class SqliteOutboxStorage(
    context: Context,
    private val serverId: String,
    private val accountId: String,
) : OutboxStorage {
    private val helper = Helper(context.applicationContext)

    private val db: SQLiteDatabase get() = helper.writableDatabase

    private fun scopeArgs(vararg extra: String): Array<String> =
        arrayOf(serverId, accountId) + extra

    override fun load(): List<OutboxEntry> {
        val result = ArrayList<OutboxEntry>()
        db.query(TABLE, COLUMNS, SCOPE, scopeArgs(), null, null, "created_at ASC").use { cursor ->
            while (cursor.moveToNext()) result.add(cursor.toEntry())
        }
        return result
    }

    override fun put(entry: OutboxEntry) {
        db.insertWithOnConflict(TABLE, null, entry.toValues(), SQLiteDatabase.CONFLICT_REPLACE)
    }

    override fun delete(clientMsgId: String) {
        db.delete(TABLE, "$SCOPE AND client_msg_id=?", scopeArgs(clientMsgId))
    }

    override fun clear() {
        db.delete(TABLE, SCOPE, scopeArgs())
    }

    fun close() = helper.close()

    private fun android.database.Cursor.toEntry(): OutboxEntry {
        fun text(column: String): String? {
            val index = getColumnIndexOrThrow(column)
            return if (isNull(index)) null else getString(index)
        }
        return OutboxEntry(
            clientMsgId = getString(getColumnIndexOrThrow("client_msg_id")),
            roomId = getString(getColumnIndexOrThrow("room_id")),
            kind = text("kind"),
            text = getString(getColumnIndexOrThrow("text")).orEmpty(),
            fileName = text("file_name"),
            fileMime = text("file_mime"),
            fileSize = getLong(getColumnIndexOrThrow("file_size")),
            durationMs = getLong(getColumnIndexOrThrow("duration_ms")),
            cardUserId = text("card_user_id"),
            cardUser = text("card_user")?.let { raw ->
                runCatching { DtoJson.parseCardUser(JSONObject(raw)) }.getOrNull()
            },
            replyToId = text("reply_to_id"),
            replyToSender = text("reply_to_sender"),
            replyToText = text("reply_to_text"),
            attachmentId = text("attachment_id"),
            attachmentEnc = text("attachment_enc")?.let { raw ->
                runCatching { DtoJson.parseAttachmentEnc(JSONObject(raw)) }.getOrNull()
            },
            requireEncryption = getInt(getColumnIndexOrThrow("require_encryption")) != 0,
            createdAt = getLong(getColumnIndexOrThrow("created_at")),
            attempts = getInt(getColumnIndexOrThrow("attempts")),
            nextAttemptAt = getLong(getColumnIndexOrThrow("next_attempt_at")),
            state = runCatching {
                OutboxState.valueOf(getString(getColumnIndexOrThrow("state")))
            }.getOrDefault(OutboxState.Queued),
            lastError = text("last_error"),
        )
    }

    private fun OutboxEntry.toValues(): ContentValues = ContentValues().apply {
        put("server_id", serverId)
        put("account_id", accountId)
        put("client_msg_id", clientMsgId)
        put("room_id", roomId)
        put("kind", kind)
        put("text", text)
        put("file_name", fileName)
        put("file_mime", fileMime)
        put("file_size", fileSize)
        put("duration_ms", durationMs)
        put("card_user_id", cardUserId)
        put("card_user", cardUser?.let { DtoJson.encodeCardUser(it).toString() })
        put("reply_to_id", replyToId)
        put("reply_to_sender", replyToSender)
        put("reply_to_text", replyToText)
        put("attachment_id", attachmentId)
        put("attachment_enc", attachmentEnc?.let { DtoJson.encodeAttachmentEnc(it) }?.toString())
        put("require_encryption", if (requireEncryption) 1 else 0)
        put("created_at", createdAt)
        put("attempts", attempts)
        put("next_attempt_at", nextAttemptAt)
        put("state", state.name)
        put("last_error", lastError)
    }

    private class Helper(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {
        override fun onCreate(database: SQLiteDatabase) {
            database.execSQL(
                """
                CREATE TABLE $TABLE (
                    server_id TEXT NOT NULL,
                    account_id TEXT NOT NULL,
                    client_msg_id TEXT NOT NULL,
                    room_id TEXT NOT NULL,
                    kind TEXT,
                    text TEXT NOT NULL,
                    file_name TEXT,
                    file_mime TEXT,
                    file_size INTEGER NOT NULL DEFAULT 0,
                    duration_ms INTEGER NOT NULL DEFAULT 0,
                    card_user_id TEXT,
                    card_user TEXT,
                    reply_to_id TEXT,
                    reply_to_sender TEXT,
                    reply_to_text TEXT,
                    attachment_id TEXT,
                    attachment_enc TEXT,
                    require_encryption INTEGER NOT NULL DEFAULT 0,
                    created_at INTEGER NOT NULL DEFAULT 0,
                    attempts INTEGER NOT NULL DEFAULT 0,
                    next_attempt_at INTEGER NOT NULL DEFAULT 0,
                    state TEXT NOT NULL DEFAULT 'Queued',
                    last_error TEXT,
                    PRIMARY KEY (server_id, account_id, client_msg_id)
                )
                """.trimIndent(),
            )
            database.execSQL(
                "CREATE INDEX idx_outbox_room ON $TABLE (server_id, account_id, room_id, created_at)",
            )
        }

        override fun onUpgrade(database: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            // The queue is the only copy of undelivered messages: never drop
            // rows on upgrade, just make sure the table exists.
            database.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE (
                    server_id TEXT NOT NULL,
                    account_id TEXT NOT NULL,
                    client_msg_id TEXT NOT NULL,
                    room_id TEXT NOT NULL,
                    kind TEXT,
                    text TEXT NOT NULL,
                    file_name TEXT,
                    file_mime TEXT,
                    file_size INTEGER NOT NULL DEFAULT 0,
                    duration_ms INTEGER NOT NULL DEFAULT 0,
                    card_user_id TEXT,
                    card_user TEXT,
                    reply_to_id TEXT,
                    reply_to_sender TEXT,
                    reply_to_text TEXT,
                    attachment_id TEXT,
                    attachment_enc TEXT,
                    require_encryption INTEGER NOT NULL DEFAULT 0,
                    created_at INTEGER NOT NULL DEFAULT 0,
                    attempts INTEGER NOT NULL DEFAULT 0,
                    next_attempt_at INTEGER NOT NULL DEFAULT 0,
                    state TEXT NOT NULL DEFAULT 'Queued',
                    last_error TEXT,
                    PRIMARY KEY (server_id, account_id, client_msg_id)
                )
                """.trimIndent(),
            )
            // 老库（v1）没有名片两列：ALTER 补上，已有的未发消息一条都不丢。
            addColumnIfMissing(database, "card_user_id", "TEXT")
            addColumnIfMissing(database, "card_user", "TEXT")
        }

        /** `ALTER TABLE ... ADD COLUMN`，列已经存在就跳过（幂等）。 */
        private fun addColumnIfMissing(database: SQLiteDatabase, column: String, type: String) {
            val exists = database.rawQuery("PRAGMA table_info($TABLE)", null).use { cursor ->
                var found = false
                val nameIndex = cursor.getColumnIndex("name")
                while (cursor.moveToNext()) {
                    if (nameIndex >= 0 && cursor.getString(nameIndex) == column) {
                        found = true
                        break
                    }
                }
                found
            }
            if (!exists) database.execSQL("ALTER TABLE $TABLE ADD COLUMN $column $type")
        }
    }

    private companion object {
        const val DB_NAME = "chat_outbox.db"
        // v2 加名片消息的 card_user_id / card_user（0.1.13）。队列里的未发消息是
        // 唯一副本，所以老库用 ALTER TABLE 加列，绝不重建表。
        const val DB_VERSION = 2
        const val TABLE = "outbox"
        const val SCOPE = "server_id=? AND account_id=?"
        val COLUMNS = arrayOf(
            "client_msg_id", "room_id", "kind", "text", "file_name", "file_mime",
            "file_size", "duration_ms", "card_user_id", "card_user",
            "reply_to_id", "reply_to_sender", "reply_to_text",
            "attachment_id", "attachment_enc", "require_encryption", "created_at",
            "attempts", "next_attempt_at", "state", "last_error",
        )
    }
}

/**
 * The outgoing queue: a small state machine over [OutboxStorage].
 *
 * Ordering rule: messages go out **oldest `createdAt` first, per room**, and a
 * room's head always blocks the messages queued behind it — a retry therefore
 * can never jump ahead of an earlier message and reorder the history. The
 * server's `seq` remains the authority for the rendered order once delivered.
 *
 * The whole object is `@Synchronized`: the app mutates it from the composer's
 * coroutine and from the background pump.
 */
class OutboxStore(
    private val storage: OutboxStorage,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val entries = LinkedHashMap<String, OutboxEntry>()

    init {
        // A row still marked Sending means the process died mid-attempt. It is
        // due again immediately; the server's clientMsgId idempotency turns the
        // duplicate POST into the same stored message instead of a second one.
        storage.load().forEach { stored ->
            val recovered = if (stored.state == OutboxState.Sending) {
                stored.copy(state = OutboxState.Queued, nextAttemptAt = 0L)
            } else {
                stored
            }
            entries[recovered.clientMsgId] = recovered
            if (recovered !== stored) storage.put(recovered)
        }
    }

    fun now(): Long = clock()

    /** Everything still queued/failed, oldest first. */
    @Synchronized
    fun all(): List<OutboxEntry> = entries.values.sortedWith(ENTRY_ORDER)

    @Synchronized
    fun get(clientMsgId: String): OutboxEntry? = entries[clientMsgId]

    @Synchronized
    fun forRoom(roomId: String): List<OutboxEntry> = all().filter { it.roomId == roomId }

    @Synchronized
    fun hasRoomItems(roomId: String): Boolean = forRoom(roomId).isNotEmpty()

    /**
     * Adds [entry] to the queue. Returns false (and changes nothing) when the
     * `clientMsgId` is already queued — the id is the queue's unique key, so a
     * double tap, a stale recomposition or a retried enqueue cannot duplicate.
     */
    @Synchronized
    fun enqueue(entry: OutboxEntry): Boolean {
        if (entries.containsKey(entry.clientMsgId)) return false
        val stored = entry.copy(
            state = OutboxState.Queued,
            attempts = 0,
            nextAttemptAt = 0L,
            createdAt = if (entry.createdAt > 0) entry.createdAt else clock(),
        )
        entries[stored.clientMsgId] = stored
        storage.put(stored)
        return true
    }

    /** The room's oldest not-yet-delivered message (Queued or Sending). */
    @Synchronized
    fun roomHead(roomId: String): OutboxEntry? =
        entries.values
            .filter { it.roomId == roomId && (it.state == OutboxState.Queued || it.state == OutboxState.Sending) }
            .minWithOrNull(ENTRY_ORDER)

    /** Oldest due message across all rooms, or null when nothing is due. */
    @Synchronized
    fun nextDue(now: Long): OutboxEntry? =
        entries.values.mapNotNull { roomHead(it.roomId) }
            .distinctBy { it.clientMsgId }
            .filter { it.state == OutboxState.Queued && it.nextAttemptAt <= now }
            .minWithOrNull(ENTRY_ORDER)

    /**
     * Claims [clientMsgId] for an inline attempt, but only when it is its
     * room's head: a fresh message then never overtakes an older queued one.
     */
    @Synchronized
    fun claimIfHead(clientMsgId: String, now: Long): OutboxEntry? {
        val entry = entries[clientMsgId] ?: return null
        if (entry.state != OutboxState.Queued) return null
        if (roomHead(entry.roomId)?.clientMsgId != clientMsgId) return null
        return claim(entry, now)
    }

    /** Marks the entry Sending and returns the copy the caller must deliver. */
    @Synchronized
    fun claim(clientMsgId: String, now: Long): OutboxEntry? {
        val entry = entries[clientMsgId] ?: return null
        if (entry.state != OutboxState.Queued || entry.nextAttemptAt > now) return null
        val sending = entry.copy(state = OutboxState.Sending)
        entries[clientMsgId] = sending
        storage.put(sending)
        return sending
    }

    /** Records the uploaded attachment so a crash after upload can still send. */
    @Synchronized
    fun markUploaded(clientMsgId: String, attachmentId: String, enc: AttachmentEnc?): OutboxEntry? {
        val entry = entries[clientMsgId] ?: return null
        val updated = entry.copy(attachmentId = attachmentId, attachmentEnc = enc ?: entry.attachmentEnc)
        entries[clientMsgId] = updated
        storage.put(updated)
        return updated
    }

    /** Delivered (2xx or matching server echo): the row leaves the queue. */
    @Synchronized
    fun markSent(clientMsgId: String): Boolean {
        if (entries.remove(clientMsgId) == null) return false
        storage.delete(clientMsgId)
        return true
    }

    /**
     * Applies one failed attempt and returns the new state, or null when the
     * row is gone (already delivered/removed while the request was in flight).
     */
    @Synchronized
    fun markFailure(
        clientMsgId: String,
        message: String?,
        retryable: Boolean,
        now: Long = clock(),
    ): OutboxEntry? {
        val entry = entries[clientMsgId] ?: return null
        val attempts = entry.attempts + 1
        val state = OutboxPolicy.nextState(attempts, retryable)
        val updated = entry.copy(
            attempts = attempts,
            state = state,
            nextAttemptAt = if (state == OutboxState.Queued) now + OutboxPolicy.backoffMillis(attempts) else 0L,
            lastError = message?.takeIf { it.isNotBlank() } ?: entry.lastError,
        )
        entries[clientMsgId] = updated
        storage.put(updated)
        return updated
    }

    /** "重试" on a failed bubble: back to the queue, attempts reset, due now. */
    @Synchronized
    fun retryNow(clientMsgId: String): OutboxEntry? {
        val entry = entries[clientMsgId] ?: return null
        val updated = entry.copy(
            state = OutboxState.Queued,
            attempts = 0,
            nextAttemptAt = 0L,
            lastError = null,
        )
        entries[clientMsgId] = updated
        storage.put(updated)
        return updated
    }

    @Synchronized
    fun remove(clientMsgId: String): Boolean {
        if (entries.remove(clientMsgId) == null) return false
        storage.delete(clientMsgId)
        return true
    }

    /** ms until the earliest scheduled retry, or -1 when nothing is scheduled. */
    @Synchronized
    fun nextWakeAtMillis(now: Long): Long {
        val earliest = entries.values.mapNotNull { roomHead(it.roomId) }
            .distinctBy { it.clientMsgId }
            .filter { it.state == OutboxState.Queued }
            .minOfOrNull { it.nextAttemptAt }
            ?: return -1L
        return (earliest - now).coerceAtLeast(0L)
    }

    /** roomId → number of messages stuck in Failed/Permanent (the red dot). */
    @Synchronized
    fun failedCounts(): Map<String, Int> {
        val counts = LinkedHashMap<String, Int>()
        entries.values.filter { it.state.isFailure }.forEach { entry ->
            counts[entry.roomId] = (counts[entry.roomId] ?: 0) + 1
        }
        return counts
    }

    @Synchronized
    fun clear() {
        entries.clear()
        storage.clear()
    }

    private fun claim(entry: OutboxEntry, now: Long): OutboxEntry? {
        if (entry.nextAttemptAt > now) return null
        val sending = entry.copy(state = OutboxState.Sending)
        entries[entry.clientMsgId] = sending
        storage.put(sending)
        return sending
    }

    private companion object {
        val ENTRY_ORDER: Comparator<OutboxEntry> =
            compareBy<OutboxEntry> { it.createdAt }.thenBy { it.clientMsgId }
    }
}

/**
 * Process-wide bridge between the queue and the parts of the UI that cannot
 * receive a new parameter (the home list row and the failed bubble).
 *
 * The live [com.aegis.chat.ui.ChatSession] owns the queue and keeps both fields
 * fresh; the list only reads them. Same pattern as the voice-playback loader
 * the host installs — no Context, no DI container.
 */
object OutboxAlerts {
    /** roomId → number of failed messages; drives the home-list red dot. */
    var failedRooms by mutableStateOf<Map<String, Int>>(emptyMap())
        private set

    /** Set by the live session: discards one failed local message by key. */
    var discardFailed: ((clientMsgId: String) -> Unit)? = null

    fun publish(counts: Map<String, Int>) {
        if (failedRooms != counts) failedRooms = counts
    }

    fun clear() {
        if (failedRooms.isNotEmpty()) failedRooms = emptyMap()
    }
}
