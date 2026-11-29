package com.aegis.chat.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.aegis.chat.net.AttachmentEnc
import com.aegis.chat.net.DtoJson
import com.aegis.chat.net.RoomDto
import com.aegis.chat.net.RoomMember
import com.aegis.chat.net.RoomPermissions
import org.json.JSONArray
import org.json.JSONObject

/** A cached conversation row (rooms table), including local-only flags. */
data class CachedRoom(
    val id: String,
    val name: String,
    val kind: String,
    val members: List<RoomMember>,
    val createdAt: String?,
    val lastReadSeq: Long,
    val muted: Boolean,
    val lastMessageAtMillis: Long,
    val description: String = "",
    val creatorId: String = "",
    val role: String = RoomMember.ROLE_MEMBER,
    val defaultPermissions: RoomPermissions? = null,
    val joinApproval: Boolean = false,
    /**
     * 后端 0.1.9+ `GET /rooms?compact=1` 只回成员数、不回成员列表。
     *
     * 缓存里存下来，重启后列表仍能显示「N 人」，不必为了人数再拉一次完整成员表；
     * null = 这版后端/这次请求没给（界面按 `members.size` 兜底）。
     */
    val memberCount: Int? = null,
) {
    fun toRoomDto(): RoomDto = RoomDto(
        id = id,
        name = name,
        kind = kind,
        members = members,
        createdAt = createdAt,
        description = description,
        creatorId = creatorId,
        role = role,
        defaultPermissions = defaultPermissions,
        joinApproval = joinApproval,
        memberCount = memberCount,
    )
}

/** One cached message (messages table). Text is stored after E2EE decryption. */
data class CachedMessage(
    val id: String,
    val roomId: String,
    val seq: Long,
    val senderId: String,
    val senderName: String,
    val text: String,
    val replyToId: String?,
    val replyToSender: String?,
    val replyToText: String?,
    val forwardedFrom: String?,
    val pinned: Boolean,
    val edited: Boolean,
    val createdAt: String?,
    val createdAtMillis: Long,
    val clientMsgId: String?,
    val kind: String?,
    val attachmentId: String?,
    val encrypted: Boolean,
    val notEncrypted: Boolean,
    val decryptFailed: Boolean,
    val status: MessageStatus,
    /** Original file name for file/attachment messages. */
    val fileName: String? = null,
    val fileMime: String? = null,
    /** Plaintext attachment size. */
    val fileSize: Long = 0L,
    /** Epoch metadata of the encrypted attachment blob (null = legacy plaintext). */
    val attachmentEnc: AttachmentEnc? = null,
    /** True when the attachment blob could not be decrypted (wrong epoch key). */
    val attachmentFailed: Boolean = false,
    /** Voice-message length in ms (0 for text/image/file rows). */
    val durationMs: Long = 0L,
    /**
     * 0.1.13 名片消息：服务端存的 `cardUserId`（目标注销后仍然保留的原始引用）。
     *
     * 空 = 不是名片 / 老消息。离线重启后气泡还能认出"这是名片"，靠的就是这一列。
     */
    val cardUserId: String? = null,
    /**
     * 0.1.13 名片里那张卡的资料（昵称 / 数字 ID / 头像），按 JSON 存一列。
     *
     * null = 目标已注销或老消息：气泡退回文本渲染（[Message.text] 里本来就带着
     * 昵称和 ID，读起来仍然是一个人的名片）。
     */
    val cardUser: com.aegis.chat.net.CardUserDto? = null,
)

/**
 * Called after every local write to the message table so derived structures
 * (today: [SearchIndex]) can fold in the delta instead of rescanning everything.
 *
 * [roomId] is the touched conversation, or null when the whole scope changed
 * (room list refresh / [ChatCache.clear]).
 */
fun interface MessageWriteListener {
    fun onMessagesChanged(roomId: String?)
}

/**
 * Offline-first cache for one (server, account) pair, backed by SQLite.
 *
 * The chat screens render from this cache first and then sync only the
 * difference from `lastSeq`; it also keeps the local-only chat state that the
 * backend does not have: `last_read_seq` (unread counters / read reporting) and
 * `muted` (do-not-disturb).
 *
 * One file (`chat_cache.db`) holds every account; every row is keyed by
 * `(server_id, account_id)` so switching accounts never mixes data.
 */
class ChatCache(
    context: Context,
    private val serverId: String,
    private val accountId: String,
) {
    private val appContext: Context = context.applicationContext
    private val helper = Helper(context.applicationContext)

    /**
     * Persisted outgoing queue for this same (server, account) pair. It lives
     * in its own SQLite file (see [SqliteOutboxStorage]) so a chat-cache schema
     * rebuild can never throw away messages that were not delivered yet.
     */
    fun openOutbox(): OutboxStore =
        OutboxStore(SqliteOutboxStorage(appContext, serverId, accountId))

    /**
     * Server id this cache is scoped to. It is the same id the session uses for
     * [SeqCursorStore], so the 15-minute poller ([BackgroundPoller]) and the
     * live socket share one catch-up watermark per room instead of downloading
     * the same backlog twice under two different keys.
     */
    val serverScope: String get() = serverId

    /** Catch-up watermark for this (server, account) pair. */
    fun seqCursorStore(): SeqCursorStore = SeqCursorStore(appContext)

    private val writeListeners =
        java.util.concurrent.CopyOnWriteArrayList<MessageWriteListener>()

    /** Registers a listener for every message-table write (search index, etc.). */
    fun addMessageWriteListener(listener: MessageWriteListener) {
        writeListeners.addIfAbsent(listener)
    }

    fun removeMessageWriteListener(listener: MessageWriteListener) {
        writeListeners.remove(listener)
    }

    private fun notifyMessagesChanged(roomId: String?) {
        if (writeListeners.isEmpty()) return
        writeListeners.forEach { listener ->
            runCatching { listener.onMessagesChanged(roomId) }
        }
    }

    // -- Rooms ----------------------------------------------------------------

    fun loadRooms(): List<CachedRoom> {
        val result = ArrayList<CachedRoom>()
        db.query(
            ROOMS,
            ROOM_COLUMNS,
            "$SCOPE AND room_id IS NOT NULL",
            scopeArgs(),
            null,
            null,
            "last_message_at DESC",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val membersJson = cursor.getString(cursor.getColumnIndexOrThrow("members"))
                result.add(
                    CachedRoom(
                        id = cursor.getString(cursor.getColumnIndexOrThrow("room_id")),
                        name = cursor.getString(cursor.getColumnIndexOrThrow("name")),
                        kind = cursor.getString(cursor.getColumnIndexOrThrow("kind")),
                        members = decodeMembers(membersJson),
                        createdAt = cursor.getStringOrNull("created_at"),
                        lastReadSeq = cursor.getLong(cursor.getColumnIndexOrThrow("last_read_seq")),
                        muted = cursor.getInt(cursor.getColumnIndexOrThrow("muted")) != 0,
                        lastMessageAtMillis = cursor.getLong(cursor.getColumnIndexOrThrow("last_message_at")),
                        description = cursor.getStringOrNull("description").orEmpty(),
                        creatorId = cursor.getStringOrNull("creator_id").orEmpty(),
                        role = cursor.getStringOrNull("role") ?: RoomMember.ROLE_MEMBER,
                        defaultPermissions = cursor.getStringOrNull("default_permissions")?.let { raw ->
                            try {
                                DtoJson.parseRoomPermissions(JSONObject(raw))
                            } catch (_: Exception) {
                                null
                            }
                        },
                        joinApproval = cursor.getInt(cursor.getColumnIndexOrThrow("join_approval")) != 0,
                        memberCount = cursor.getIntOrNull("member_count"),
                    ),
                )
            }
        }
        return result
    }

    /**
     * Upserts the server room list. Local-only columns (`last_read_seq`,
     * `muted`, `last_message_at`) are preserved; rooms that disappeared from
     * the server are removed together with their cached messages.
     */
    fun saveRooms(rooms: List<RoomDto>) {
        val database = db
        database.beginTransaction()
        try {
            rooms.forEach { room ->
                val values = ContentValues().apply {
                    put("server_id", serverId)
                    put("account_id", accountId)
                    put("room_id", room.id)
                    put("name", room.name)
                    put("kind", room.kind)
                    put("members", encodeMembers(room.members))
                    put("created_at", room.createdAt)
                    put("description", room.description)
                    put("creator_id", room.creatorId)
                    put("role", room.role)
                    put("default_permissions", room.defaultPermissions?.let { DtoJson.encodeRoomPermissions(it) }?.toString())
                    put("join_approval", if (room.joinApproval) 1 else 0)
                    put("member_count", room.memberCount)
                }
                database.insertWithOnConflict(ROOMS, null, values, SQLiteDatabase.CONFLICT_IGNORE)
                val update = ContentValues().apply {
                    put("name", room.name)
                    put("kind", room.kind)
                    put("members", encodeMembers(room.members))
                    put("created_at", room.createdAt)
                    put("description", room.description)
                    put("creator_id", room.creatorId)
                    put("role", room.role)
                    put("default_permissions", room.defaultPermissions?.let { DtoJson.encodeRoomPermissions(it) }?.toString())
                    put("join_approval", if (room.joinApproval) 1 else 0)
                    // compact 列表的成员数：只在服务端这次给了的时候覆盖，null 不写
                    // （避免把上一次完整列表算出来的人数抹掉）。
                    if (room.memberCount != null) put("member_count", room.memberCount)
                }
                database.update(
                    ROOMS,
                    update,
                    "$SCOPE AND room_id=?",
                    scopeArgs(room.id),
                )
            }
            val keep = rooms.map { it.id }
            val keepArgs = scopeArgs() + keep.toTypedArray()
            val keepClause = if (keep.isEmpty()) "0" else "room_id NOT IN (${keep.joinToString(",") { "?" }})"
            // Remove rooms (and their messages) that are no longer on the server.
            database.delete(ROOMS, "$SCOPE AND $keepClause", keepArgs.let {
                if (keep.isEmpty()) scopeArgs() else it
            })
            database.delete(MESSAGES, "$SCOPE AND $keepClause", keepArgs.let {
                if (keep.isEmpty()) scopeArgs() else it
            })
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
        // Rooms and their messages may have been removed from the server.
        notifyMessagesChanged(null)
    }

    fun lastReadSeq(roomId: String): Long =
        db.query(
            ROOMS,
            arrayOf("last_read_seq"),
            "$SCOPE AND room_id=?",
            scopeArgs(roomId),
            null,
            null,
            null,
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else 0L }

    fun setLastReadSeq(roomId: String, seq: Long) {
        if (seq <= 0) return
        val values = ContentValues().apply { put("last_read_seq", seq) }
        db.update(ROOMS, values, "$SCOPE AND room_id=? AND last_read_seq<?", scopeArgs(roomId, seq))
    }

    fun mutedRoomIds(): Set<String> {
        val ids = linkedSetOf<String>()
        db.query(
            ROOMS,
            arrayOf("room_id"),
            "$SCOPE AND muted=1",
            scopeArgs(),
            null,
            null,
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) ids.add(cursor.getString(0))
        }
        return ids
    }

    fun setMuted(roomId: String, muted: Boolean) {
        val values = ContentValues().apply { put("muted", if (muted) 1 else 0) }
        db.update(ROOMS, values, "$SCOPE AND room_id=?", scopeArgs(roomId))
    }

    fun lastMessage(roomId: String): CachedMessage? =
        db.query(
            MESSAGES,
            MESSAGE_COLUMNS,
            "$SCOPE AND room_id=?",
            scopeArgs(roomId),
            null,
            null,
            "seq DESC",
            "1",
        ).use { cursor -> if (cursor.moveToFirst()) cursor.toCachedMessage() else null }

    // -- Messages -------------------------------------------------------------

    fun loadMessages(roomId: String): List<CachedMessage> {
        val result = ArrayList<CachedMessage>()
        db.query(
            MESSAGES,
            MESSAGE_COLUMNS,
            "$SCOPE AND room_id=?",
            scopeArgs(roomId),
            null,
            null,
            "seq ASC",
        ).use { cursor ->
            while (cursor.moveToNext()) result.add(cursor.toCachedMessage())
        }
        return result
    }

    fun localLastSeq(roomId: String): Long =
        db.query(
            MESSAGES,
            arrayOf("MAX(seq)"),
            "$SCOPE AND room_id=?",
            scopeArgs(roomId),
            null,
            null,
            null,
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else 0L }

    fun saveMessages(messages: List<CachedMessage>) {
        if (messages.isEmpty()) return
        val database = db
        database.beginTransaction()
        try {
            messages.forEach { message ->
                // Pending/failed rows have seq == 0 and stay memory-only.
                if (message.seq <= 0) return@forEach
                database.insertWithOnConflict(
                    MESSAGES,
                    null,
                    message.toValues(),
                    SQLiteDatabase.CONFLICT_REPLACE,
                )
                val lastAt = ContentValues().apply { put("last_message_at", message.createdAtMillis) }
                database.update(
                    ROOMS,
                    lastAt,
                    "$SCOPE AND room_id=? AND last_message_at<?",
                    scopeArgs(message.roomId, message.createdAtMillis),
                )
            }
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
        // New message, edit and recall all land here as an upsert of one row.
        messages.map { it.roomId }.distinct().forEach(::notifyMessagesChanged)
    }

    fun saveMessage(message: CachedMessage) = saveMessages(listOf(message))

    /** 清空某个房间的本地消息（服务端「清空聊天记录」时同步调用）。 */
    fun clearMessages(roomId: String) {
        val removed = db.delete(MESSAGES, "$SCOPE AND room_id=?", scopeArgs(roomId))
        if (removed > 0) notifyMessagesChanged(roomId)
    }

    fun deleteMessage(roomId: String, messageId: String) {
        val removed = db.delete(MESSAGES, "$SCOPE AND room_id=? AND id=?", scopeArgs(roomId, messageId))
        if (removed > 0) notifyMessagesChanged(roomId)
    }

    /** Unread messages for a room according to its persisted read cursor. */
    fun unreadCount(roomId: String, myId: String): Int = db.query(
        MESSAGES,
        arrayOf("COUNT(*)"),
        "$SCOPE AND room_id=? AND seq>(SELECT last_read_seq FROM $ROOMS WHERE $SCOPE AND room_id=?) " +
            "AND sender_id<>? AND status=?",
        scopeArgs() + arrayOf(roomId) + scopeArgs(roomId) + arrayOf(myId, MessageStatus.Sent.name),
        null,
        null,
        null,
    ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }

    fun clear() {
        db.delete(MESSAGES, SCOPE, scopeArgs())
        db.delete(ROOMS, SCOPE, scopeArgs())
        notifyMessagesChanged(null)
    }

    fun close() = helper.close()

    // -- Internals ------------------------------------------------------------

    private val db: SQLiteDatabase get() = helper.writableDatabase

    private fun scopeArgs(vararg extra: Any?): Array<String> =
        arrayOf(serverId, accountId) + extra.map { it.toString() }

    private fun CachedMessage.toValues(): ContentValues = ContentValues().apply {
        put("server_id", serverId)
        put("account_id", accountId)
        put("room_id", roomId)
        put("id", id)
        put("seq", seq)
        put("sender_id", senderId)
        put("sender_name", senderName)
        put("text", text)
        put("reply_to_id", replyToId)
        put("reply_to_sender", replyToSender)
        put("reply_to_text", replyToText)
        put("forwarded_from", forwardedFrom)
        put("pinned", if (pinned) 1 else 0)
        put("edited_at", if (edited) "" else null)
        put("created_at", createdAt)
        put("client_msg_id", clientMsgId)
        put("kind", kind)
        put("attachment_id", attachmentId)
        put("encrypted", if (encrypted) 1 else 0)
        put("not_encrypted", if (notEncrypted) 1 else 0)
        put("decrypt_failed", if (decryptFailed) 1 else 0)
        put("status", status.name)
        put("file_name", fileName)
        put("file_mime", fileMime)
        put("file_size", fileSize)
        put("attachment_enc", attachmentEnc?.let { DtoJson.encodeAttachmentEnc(it) }?.toString())
        put("attachment_failed", if (attachmentFailed) 1 else 0)
        put("duration_ms", durationMs)
        // 名片：目标 id 直接存；卡片资料序列化成一列（老行是 NULL → null）。
        put("card_user_id", cardUserId)
        put("card_user", cardUser?.let { DtoJson.encodeCardUser(it).toString() })
    }

    private fun android.database.Cursor.toCachedMessage(): CachedMessage = CachedMessage(
        id = getString(getColumnIndexOrThrow("id")),
        roomId = getString(getColumnIndexOrThrow("room_id")),
        seq = getLong(getColumnIndexOrThrow("seq")),
        senderId = getString(getColumnIndexOrThrow("sender_id")),
        senderName = getString(getColumnIndexOrThrow("sender_name")),
        text = getString(getColumnIndexOrThrow("text")),
        replyToId = getStringOrNull("reply_to_id"),
        replyToSender = getStringOrNull("reply_to_sender"),
        replyToText = getStringOrNull("reply_to_text"),
        forwardedFrom = getStringOrNull("forwarded_from"),
        pinned = getInt(getColumnIndexOrThrow("pinned")) != 0,
        edited = getStringOrNull("edited_at") != null,
        createdAt = getStringOrNull("created_at"),
        createdAtMillis = ReadTracker.epochMillis(getStringOrNull("created_at")),
        clientMsgId = getStringOrNull("client_msg_id"),
        kind = getStringOrNull("kind"),
        attachmentId = getStringOrNull("attachment_id"),
        encrypted = getInt(getColumnIndexOrThrow("encrypted")) != 0,
        notEncrypted = getInt(getColumnIndexOrThrow("not_encrypted")) != 0,
        decryptFailed = getInt(getColumnIndexOrThrow("decrypt_failed")) != 0,
        status = runCatching {
            MessageStatus.valueOf(getString(getColumnIndexOrThrow("status")))
        }.getOrDefault(MessageStatus.Sent),
        fileName = getStringOrNull("file_name"),
        fileMime = getStringOrNull("file_mime"),
        fileSize = getLong(getColumnIndexOrThrow("file_size")),
        attachmentEnc = getStringOrNull("attachment_enc")?.let { raw ->
            runCatching { DtoJson.parseAttachmentEnc(JSONObject(raw)) }.getOrNull()
        },
        attachmentFailed = getInt(getColumnIndexOrThrow("attachment_failed")) != 0,
        durationMs = getLong(getColumnIndexOrThrow("duration_ms")),
        // 名片（v6 列）：老库/老行两列都是 NULL → null，气泡按文本渲染。
        cardUserId = getStringOrNull("card_user_id"),
        cardUser = getStringOrNull("card_user")?.let { raw ->
            runCatching { DtoJson.parseCardUser(JSONObject(raw)) }.getOrNull()
        },
    )

    private fun android.database.Cursor.getStringOrNull(column: String): String? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getString(index)
    }

    /** 可空整数列（`member_count`）：列为 NULL 或不存在 → null，不把"没给"当成 0。 */
    private fun android.database.Cursor.getIntOrNull(column: String): Int? {
        val index = getColumnIndex(column)
        if (index < 0 || isNull(index)) return null
        return getInt(index)
    }

    private fun encodeMembers(members: List<RoomMember>): String = JSONArray().apply {
        members.forEach { member ->
            put(
                JSONObject()
                    .put("id", member.id)
                    .put("nickname", member.nickname)
                    .put("role", member.role)
                    .put("online", member.online)
                    .put("deleted", member.deleted),
            )
        }
    }.toString()

    private fun decodeMembers(raw: String?): List<RoomMember> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList(array.length()) {
                for (index in 0 until array.length()) {
                    array.optJSONObject(index)?.let {
                        add(DtoJson.parseRoomMember(it))
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private class Helper(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {
        override fun onCreate(database: SQLiteDatabase) {
            database.execSQL(
                """
                CREATE TABLE $ROOMS (
                    server_id TEXT NOT NULL,
                    account_id TEXT NOT NULL,
                    room_id TEXT NOT NULL,
                    name TEXT NOT NULL,
                    kind TEXT NOT NULL,
                    members TEXT NOT NULL,
                    created_at TEXT,
                    last_read_seq INTEGER NOT NULL DEFAULT 0,
                    muted INTEGER NOT NULL DEFAULT 0,
                    last_message_at INTEGER NOT NULL DEFAULT 0,
                    description TEXT NOT NULL DEFAULT '',
                    creator_id TEXT NOT NULL DEFAULT '',
                    role TEXT NOT NULL DEFAULT 'member',
                    default_permissions TEXT,
                    join_approval INTEGER NOT NULL DEFAULT 0,
                    member_count INTEGER,
                    PRIMARY KEY (server_id, account_id, room_id)
                )
                """.trimIndent(),
            )
            database.execSQL(
                """
                CREATE TABLE $MESSAGES (
                    server_id TEXT NOT NULL,
                    account_id TEXT NOT NULL,
                    room_id TEXT NOT NULL,
                    id TEXT NOT NULL,
                    seq INTEGER NOT NULL,
                    sender_id TEXT NOT NULL,
                    sender_name TEXT NOT NULL,
                    text TEXT NOT NULL,
                    reply_to_id TEXT,
                    reply_to_sender TEXT,
                    reply_to_text TEXT,
                    forwarded_from TEXT,
                    pinned INTEGER NOT NULL DEFAULT 0,
                    edited_at TEXT,
                    created_at TEXT,
                    client_msg_id TEXT,
                    kind TEXT,
                    attachment_id TEXT,
                    encrypted INTEGER NOT NULL DEFAULT 0,
                    not_encrypted INTEGER NOT NULL DEFAULT 0,
                    decrypt_failed INTEGER NOT NULL DEFAULT 0,
                    status TEXT NOT NULL DEFAULT 'Sent',
                    file_name TEXT,
                    file_mime TEXT,
                    file_size INTEGER NOT NULL DEFAULT 0,
                    attachment_enc TEXT,
                    attachment_failed INTEGER NOT NULL DEFAULT 0,
                    duration_ms INTEGER NOT NULL DEFAULT 0,
                    card_user_id TEXT,
                    card_user TEXT,
                    PRIMARY KEY (server_id, account_id, id)
                )
                """.trimIndent(),
            )
            database.execSQL(
                "CREATE INDEX idx_messages_room_seq ON $MESSAGES (server_id, account_id, room_id, seq)",
            )
        }

        override fun onUpgrade(database: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            // Local cache only: rebuild instead of a lossy migration.
            database.execSQL("DROP TABLE IF EXISTS $MESSAGES")
            database.execSQL("DROP TABLE IF EXISTS $ROOMS")
            onCreate(database)
        }
    }

    private companion object {
        const val DB_NAME = "chat_cache.db"
        // v4 adds the voice-message duration column; v5 adds rooms.member_count
        // （compact 列表只给人数，重启后不用为了人数再拉一次完整成员表）；
        // v6 加名片消息的 card_user_id / card_user（离线时名片也画得出来）。
        // 升级策略本来就是"本地缓存整表重建"，所以加列不需要写迁移。
        const val DB_VERSION = 6
        const val ROOMS = "rooms"
        const val MESSAGES = "messages"
        const val SCOPE = "server_id=? AND account_id=?"
        val ROOM_COLUMNS = arrayOf(
            "room_id", "name", "kind", "members", "created_at",
            "last_read_seq", "muted", "last_message_at",
            "description", "creator_id", "role", "default_permissions", "join_approval",
            "member_count",
        )
        val MESSAGE_COLUMNS = arrayOf(
            "id", "room_id", "seq", "sender_id", "sender_name", "text",
            "reply_to_id", "reply_to_sender", "reply_to_text", "forwarded_from",
            "pinned", "edited_at", "created_at", "client_msg_id", "kind",
            "attachment_id", "encrypted", "not_encrypted", "decrypt_failed", "status",
            "file_name", "file_mime", "file_size", "attachment_enc", "attachment_failed",
            "duration_ms", "card_user_id", "card_user",
        )
    }
}
