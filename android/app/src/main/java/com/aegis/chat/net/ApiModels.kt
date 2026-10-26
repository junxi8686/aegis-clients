package com.aegis.chat.net

import org.json.JSONArray
import org.json.JSONObject

// ---------------------------------------------------------------------------
// Typed REST payloads for the M1 backend (see server/README.md).
// ---------------------------------------------------------------------------

/** `GET /api/v1/server/info` */
data class ServerInfo(
    val name: String,
    val version: String?,
    val retentionDays: Int,
    val registration: String,
    /** 1.7+: protocol version, minimum supported client, feature flags. */
    val apiVersion: String? = null,
    val minClientVersion: String? = null,
    val features: Set<String> = emptySet(),
) {
    val isPlainHttpRegistrationOpen: Boolean get() = registration == "open"

    fun hasFeature(feature: String): Boolean = features.contains(feature)

    companion object {
        fun fromJson(json: JSONObject): ServerInfo {
            val features = linkedSetOf<String>()
            json.optJSONArray("features")?.let { array ->
                for (index in 0 until array.length()) {
                    array.optString(index, "").takeIf { it.isNotBlank() }?.let(features::add)
                }
            }
            return ServerInfo(
                name = json.optString("name", ""),
                version = json.optText("version"),
                retentionDays = json.optInt("retentionDays", 0),
                registration = json.optString("registration", "open"),
                apiVersion = json.optText("apiVersion"),
                minClientVersion = json.optText("minClientVersion"),
                features = features,
            )
        }
    }
}

data class UserInfo(
    val id: String,
    val nickname: String,
    val createdAt: String?,
) {
    companion object {
        fun fromJson(json: JSONObject): UserInfo = UserInfo(
            id = json.optString("id", ""),
            nickname = json.optString("nickname", ""),
            createdAt = json.optText("createdAt"),
        )
    }
}

/** `POST /auth/register` and `POST /auth/login` */
data class AuthResult(
    val token: String,
    val user: UserInfo,
) {
    companion object {
        fun fromJson(json: JSONObject): AuthResult {
            val user = json.optJSONObject("user")
            return AuthResult(
                token = json.optString("token", ""),
                user = if (user != null) UserInfo.fromJson(user) else UserInfo("", "", null),
            )
        }
    }
}

data class RoomMember(
    val id: String,
    val nickname: String,
    val online: Boolean = false,
    /** `creator`, `admin` or `member` (backend 1.3.0 role model). */
    val role: String = ROLE_MEMBER,
    /** Soft-deleted account (1.6.0): show "已注销用户", disable actions. */
    val deleted: Boolean = false,
) {
    val isCreator: Boolean get() = role == ROLE_CREATOR
    val isAdminRole: Boolean get() = role == ROLE_ADMIN
    /** Creator and admin bypass the room's default permission bits. */
    val isManager: Boolean get() = isCreator || isAdminRole

    companion object {
        const val ROLE_CREATOR = "creator"
        const val ROLE_ADMIN = "admin"
        const val ROLE_MEMBER = "member"

        fun fromJson(json: JSONObject): RoomMember = RoomMember(
            id = json.optString("id", json.optString("userId", "")),
            nickname = json.optString("nickname", json.optString("name", "")),
            online = json.optBoolean("online", false),
            role = json.optString("role", ROLE_MEMBER).ifBlank { ROLE_MEMBER },
            deleted = json.optBoolean("deleted", false),
        )
    }
}

/**
 * The six permission bits a group/channel can grant to ordinary members.
 * `creator`/`admin` always have every permission regardless of these defaults.
 */
data class RoomPermissions(
    val sendMessages: Boolean = false,
    val pinMessages: Boolean = false,
    val inviteUsers: Boolean = false,
    val kickUsers: Boolean = false,
    val changeInfo: Boolean = false,
    val deleteMessages: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("sendMessages", sendMessages)
        .put("pinMessages", pinMessages)
        .put("inviteUsers", inviteUsers)
        .put("kickUsers", kickUsers)
        .put("changeInfo", changeInfo)
        .put("deleteMessages", deleteMessages)

    companion object {
        val allTrue = RoomPermissions(true, true, true, true, true, true)
        val none = RoomPermissions()

        fun fromJson(json: JSONObject?): RoomPermissions? {
            if (json == null) return null
            return RoomPermissions(
                sendMessages = json.optBoolean("sendMessages", false),
                pinMessages = json.optBoolean("pinMessages", false),
                inviteUsers = json.optBoolean("inviteUsers", false),
                kickUsers = json.optBoolean("kickUsers", false),
                changeInfo = json.optBoolean("changeInfo", false),
                deleteMessages = json.optBoolean("deleteMessages", false),
            )
        }
    }
}

/** A channel, group or DM as returned by `GET /rooms` (backend 1.3.0 shape). */
data class RoomDto(
    val id: String,
    val name: String,
    val kind: String,
    val members: List<RoomMember>,
    val createdAt: String?,
    val description: String = "",
    val creatorId: String = "",
    /** The viewer's own role in this room (`creator`/`admin`/`member`). */
    val role: String = RoomMember.ROLE_MEMBER,
    val defaultPermissions: RoomPermissions? = null,
    val joinApproval: Boolean = false,
    /** 1.6.0: creator display name / tombstone flag (soft-deleted owner). */
    val creatorName: String? = null,
    val creatorDeleted: Boolean = false,
) {
    val isChannel: Boolean get() = kind == "channel"
    val isDm: Boolean get() = kind == "dm"
    val isGroup: Boolean get() = kind == "group"
    val isManaged: Boolean get() = isChannel || isGroup

    /** Display name of the creator, showing the tombstone for deleted owners. */
    val creatorDisplayName: String
        get() = if (creatorDeleted) "已注销用户" else creatorName.orEmpty()

    fun member(userId: String?): RoomMember? = members.firstOrNull { it.id == userId }

    /** Role of one member, falling back to the viewer role / creator id. */
    fun roleOf(userId: String?): String = when {
        userId.isNullOrBlank() -> RoomMember.ROLE_MEMBER
        member(userId) != null -> member(userId)!!.role
        creatorId == userId -> RoomMember.ROLE_CREATOR
        else -> RoomMember.ROLE_MEMBER
    }

    /** Effective permissions for one member; DMs are always writable. */
    fun permissionsFor(userId: String?): RoomPermissions {
        if (isDm) return RoomPermissions.allTrue
        val memberRole = roleOf(userId)
        if (memberRole == RoomMember.ROLE_CREATOR || memberRole == RoomMember.ROLE_ADMIN) {
            return RoomPermissions.allTrue
        }
        return defaultPermissions ?: RoomPermissions(
            sendMessages = isGroup,
            inviteUsers = true,
        )
    }

    companion object {
        fun fromJson(json: JSONObject): RoomDto {
            val members = mutableListOf<RoomMember>()
            val array = json.optJSONArray("members")
            if (array != null) {
                for (i in 0 until array.length()) {
                    array.optJSONObject(i)?.let { members.add(RoomMember.fromJson(it)) }
                }
            }
            return RoomDto(
                id = json.optString("id", ""),
                name = json.optString("name", ""),
                kind = json.optString("kind", ""),
                members = members,
                createdAt = json.optText("createdAt"),
                description = json.optString("description", ""),
                creatorId = json.optString("creatorId", ""),
                role = json.optString("role", RoomMember.ROLE_MEMBER).ifBlank { RoomMember.ROLE_MEMBER },
                defaultPermissions = RoomPermissions.fromJson(json.optJSONObject("defaultPermissions")),
                joinApproval = json.optBoolean("joinApproval", false),
                creatorName = json.optText("creatorName"),
                creatorDeleted = json.optBoolean("creatorDeleted", false),
            )
        }
    }
}

/** `{v,alg,epoch}` for one encrypted attachment blob (server stores it opaque). */
data class AttachmentEnc(
    val version: Int,
    val alg: String,
    val epoch: Int,
    /** Original file name (metadata is visible to the server, content is not). */
    val name: String = "",
    /** Plaintext size in bytes, so the bubble can render size before downloading. */
    val size: Long = 0L,
    val mime: String = "",
    /** Voice-message length in ms (0 for images/files); shown before playback. */
    val durationMs: Long = 0L,
) {
    fun toJson(): JSONObject {
        val json = JSONObject()
            .put("v", version)
            .put("alg", alg)
            .put("epoch", epoch)
        if (name.isNotBlank()) json.put("name", name)
        if (size > 0) json.put("size", size)
        if (mime.isNotBlank()) json.put("mime", mime)
        if (durationMs > 0) json.put("durationMs", durationMs)
        return json
    }

    companion object {
        fun fromJson(json: JSONObject?): AttachmentEnc? {
            if (json == null) return null
            if (!json.has("v") || !json.has("alg") || !json.has("epoch")) return null
            return AttachmentEnc(
                version = json.optInt("v", 0),
                alg = json.optString("alg", ""),
                epoch = json.optInt("epoch", 0),
                name = json.optString("name", ""),
                size = json.optLong("size", 0L),
                mime = json.optString("mime", ""),
                durationMs = json.optLong("durationMs", 0L),
            )
        }
    }
}

/** Opaque E2EE metadata the server stores next to the ciphertext and never parses. */
data class MessageEnc(
    val version: Int,
    val alg: String,
    val epoch: Int,
    /** Present when the message carries an encrypted attachment (`enc.att`). */
    val attachment: AttachmentEnc? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("v", version)
        .put("alg", alg)
        .put("epoch", epoch)
        .apply { attachment?.let { put("att", it.toJson()) } }

    companion object {
        fun fromJson(json: JSONObject?): MessageEnc? {
            if (json == null) return null
            if (!json.has("v") || !json.has("alg") || !json.has("epoch")) return null
            return MessageEnc(
                version = json.optInt("v", 0),
                alg = json.optString("alg", ""),
                epoch = json.optInt("epoch", 0),
                attachment = AttachmentEnc.fromJson(json.optJSONObject("att")),
            )
        }
    }
}

/** One message object (same shape in REST and in WebSocket events). */
data class MessageDto(
    val id: String,
    val roomId: String,
    val seq: Long,
    val senderId: String,
    val senderName: String,
    val text: String,
    val replyToId: String?,
    val forwardedFrom: String?,
    val pinned: Boolean,
    val editedAt: String?,
    val deletedAt: String?,
    val createdAt: String?,
    val clientMsgId: String?,
    /** `image` / `file` for attachment messages, null for plain text. */
    val kind: String? = null,
    /** `POST /uploads` id backing an attachment message. */
    val attachmentId: String? = null,
    /** E2EE metadata; null for legacy/plaintext messages. */
    val enc: MessageEnc? = null,
    /** Voice-message length (ms, 0 for other kinds); server stores it verbatim. */
    val durationMs: Long = 0L,
) {
    val isEdited: Boolean get() = editedAt != null
    val isDeleted: Boolean get() = deletedAt != null
    val isImage: Boolean get() = kind == "image" && attachmentId != null
    val isVoice: Boolean get() = kind == "voice" && attachmentId != null

    companion object {
        fun fromJson(json: JSONObject): MessageDto = MessageDto(
            id = json.optString("id", ""),
            roomId = json.optString("roomId", ""),
            seq = json.optLong("seq", 0L),
            senderId = json.optString("senderId", ""),
            senderName = json.optString("senderName", ""),
            text = json.optString("text", ""),
            replyToId = json.optText("replyToId"),
            forwardedFrom = json.optText("forwardedFrom"),
            pinned = json.optBoolean("pinned", false),
            editedAt = json.optText("editedAt"),
            deletedAt = json.optText("deletedAt"),
            createdAt = json.optText("createdAt"),
            clientMsgId = json.optText("clientMsgId"),
            kind = json.optText("kind"),
            attachmentId = json.optText("attachmentId"),
            enc = MessageEnc.fromJson(json.optJSONObject("enc")),
            durationMs = json.optLong("durationMs", 0L),
        )
    }
}

/** `POST /admin/transfer-owner` — the new owner of this server (1.6.0). */
data class ServerOwnerDto(
    val ownerId: String,
    val ownerNickname: String,
) {
    companion object {
        fun fromJson(json: JSONObject): ServerOwnerDto = ServerOwnerDto(
            ownerId = json.optString("ownerId", ""),
            ownerNickname = json.optString("ownerNickname", ""),
        )
    }
}

/** `GET /rooms/search?q=` — one joinable group/channel (no invite code needed). */
data class RoomSearchDto(
    val id: String,
    val name: String,
    val kind: String,
    val memberCount: Int,
    val joinApproval: Boolean,
) {
    companion object {
        fun fromJson(json: JSONObject): RoomSearchDto = RoomSearchDto(
            id = json.optString("id", ""),
            name = json.optString("name", ""),
            kind = json.optString("kind", "group"),
            memberCount = json.optInt("memberCount", 0),
            joinApproval = json.optBoolean("joinApproval", false),
        )
    }
}

/** `GET /rooms/:id/keys` — the caller's wrapped room key for the current epoch. */
data class RoomKeysDto(
    val epoch: Int,
    val keys: Map<String, String>,
) {
    companion object {
        fun fromJson(json: JSONObject): RoomKeysDto {
            val keys = linkedMapOf<String, String>()
            val objectKeys = json.optJSONObject("keys")
            if (objectKeys != null) {
                objectKeys.keys().forEach { userId ->
                    val value = objectKeys.optString(userId, "")
                    if (value.isNotBlank()) keys[userId] = value
                }
            }
            return RoomKeysDto(epoch = json.optInt("epoch", 0), keys = keys)
        }
    }
}


/** `POST /uploads` — an uploaded image/file the server stores for us. */
data class UploadDto(
    val id: String,
    val url: String,
    val filename: String,
    val mime: String,
    val size: Long,
    val createdAt: String?,
) {
    companion object {
        fun fromJson(json: JSONObject): UploadDto = UploadDto(
            id = json.optString("id", ""),
            url = json.optString("url", ""),
            filename = json.optString("filename", ""),
            mime = json.optString("mime", ""),
            size = json.optLong("size", 0L),
            createdAt = json.optText("createdAt"),
        )
    }
}

/** One server-wide post from `GET /posts` (the "动态" timeline). */
data class PostDto(
    val id: String,
    val authorId: String,
    val authorName: String,
    val text: String,
    val attachmentId: String?,
    val createdAt: String?,
    val archived: Boolean,
) {
    companion object {
        fun fromJson(json: JSONObject): PostDto = PostDto(
            id = json.optString("id", ""),
            authorId = json.optString("authorId", ""),
            authorName = json.optString("authorName", ""),
            text = json.optString("text", ""),
            attachmentId = json.optText("attachmentId"),
            createdAt = json.optText("createdAt"),
            archived = json.optBoolean("archived", false),
        )
    }
}

/** One logged-in device of the current account from `GET /devices`. */
data class DeviceDto(
    val id: String,
    val name: String,
    val lastSeen: String?,
    val current: Boolean,
) {
    companion object {
        fun fromJson(json: JSONObject): DeviceDto = DeviceDto(
            id = json.optString("id", ""),
            name = json.optString("name", "").ifBlank { "未命名设备" },
            lastSeen = json.optText("lastSeen"),
            current = json.optBoolean("current", false),
        )
    }
}

/** `GET` / `PUT /admin/settings` (owner only). */
data class AdminSettings(
    val name: String,
    val memberCap: Int,
    val registration: String,
    val inviteCode: String,
    val retentionDays: Int,
) {
    companion object {
        fun fromJson(json: JSONObject): AdminSettings = AdminSettings(
            name = json.optString("name", ""),
            memberCap = json.optInt("memberCap", 0),
            registration = json.optString("registration", "open"),
            inviteCode = json.optString("inviteCode", ""),
            retentionDays = json.optInt("retentionDays", 0),
        )
    }
}

/** `GET /rooms/:id/messages?afterSeq=…` */
data class MessagesPage(
    val messages: List<MessageDto>,
    val lastSeq: Long,
) {
    companion object {
        fun fromJson(json: JSONObject): MessagesPage {
            val messages = mutableListOf<MessageDto>()
            val array = json.optJSONArray("messages")
            if (array != null) {
                for (i in 0 until array.length()) {
                    array.optJSONObject(i)?.let { messages.add(MessageDto.fromJson(it)) }
                }
            }
            return MessagesPage(messages, json.optLong("lastSeq", 0L))
        }
    }
}

/** `GET /admin/stats` (owner only). */
data class AdminStats(
    val cpuPercent: Double,
    val memoryPercent: Double,
    val uptimeSeconds: Long,
    val users: Int,
    val rooms: Int,
    val channels: Int,
    val groups: Int,
    val dms: Int,
    val messages: Int,
    val storageBytes: Long,
    val retentionDays: Int,
    /** Total disk quota (0 when the backend does not report it). */
    val storageTotalBytes: Long = 0L,
    /** Live online users (-1 when unknown/not reported). */
    val onlineUsers: Int = -1,
    /** Round-trip latency to the server (-1 when unknown). */
    val latencyMs: Long = -1L,
) {
    companion object {
        fun fromJson(json: JSONObject): AdminStats = AdminStats(
            cpuPercent = json.optDouble("cpuPercent", 0.0),
            memoryPercent = json.optDouble("memoryPercent", 0.0),
            uptimeSeconds = json.optLong("uptimeSeconds", 0L),
            users = json.optInt("users", 0),
            rooms = json.optInt("rooms", 0),
            channels = json.optInt("channels", 0),
            groups = json.optInt("groups", 0),
            dms = json.optInt("dms", 0),
            messages = json.optInt("messages", 0),
            storageBytes = json.optLong("storageBytes", 0L),
            retentionDays = json.optInt("retentionDays", 0),
            storageTotalBytes = json.optLong("storageTotalBytes", 0L),
            onlineUsers = if (json.has("onlineUsers")) json.optInt("onlineUsers", -1) else -1,
            latencyMs = if (json.has("latencyMs")) json.optLong("latencyMs", -1L) else -1L,
        )
    }
}

// ---------------------------------------------------------------------------
// Read receipts / presence / friends / blocks (task-15 contract).
// ---------------------------------------------------------------------------

/** One member's read cursor from `GET /rooms/:id/reads`. */
data class ReadStateDto(val userId: String, val lastSeq: Long) {
    companion object {
        fun fromJson(json: JSONObject): ReadStateDto = ReadStateDto(
            userId = json.optString("userId", json.optString("id", "")),
            lastSeq = json.optLong("lastSeq", 0L),
        )
    }
}

/** One accepted friend from `GET /friends` (also used for `GET /blocks`). */
data class FriendDto(
    val id: String,
    val nickname: String,
    val remark: String?,
    val createdAt: String?,
    /** Soft-deleted account (1.6.0): grey, not clickable, no DM/call. */
    val deleted: Boolean = false,
) {
    companion object {
        fun fromJson(json: JSONObject): FriendDto = FriendDto(
            id = json.optString("id", json.optString("userId", "")),
            nickname = json.optString("nickname", ""),
            remark = json.optText("remark"),
            createdAt = json.optText("createdAt"),
            deleted = json.optBoolean("deleted", false),
        )
    }
}

/** One friend-verification request (`GET /friend-requests?direction=in|out`). */
data class FriendRequestDto(
    val id: String,
    val fromId: String,
    val fromNickname: String,
    val toId: String,
    val toNickname: String,
    val message: String?,
    /** `pending`, `accepted` or `rejected`. */
    val status: String,
    val createdAt: String?,
    val direction: String,
) {
    val isPending: Boolean get() = status == "pending"

    companion object {
        fun fromJson(json: JSONObject, fallbackDirection: String = "in"): FriendRequestDto = FriendRequestDto(
            id = json.optString("id", ""),
            fromId = json.optString("fromId", json.optString("fromUserId", "")),
            fromNickname = json.optText("fromNickname") ?: json.optText("from").orEmpty(),
            toId = json.optString("toId", json.optString("toUserId", "")),
            toNickname = json.optText("toNickname") ?: json.optText("to").orEmpty(),
            message = json.optText("message"),
            status = json.optString("status", "pending"),
            createdAt = json.optText("createdAt"),
            direction = json.optString("direction", fallbackDirection),
        )
    }
}

// ---------------------------------------------------------------------------
// Group / channel management (backend 1.3.0 contract).
// ---------------------------------------------------------------------------

/** `POST /rooms/:id/invite-link` */
data class InviteLinkDto(
    val roomId: String,
    val code: String,
    val url: String,
    val joinApproval: Boolean,
) {
    companion object {
        fun fromJson(json: JSONObject): InviteLinkDto = InviteLinkDto(
            roomId = json.optString("roomId", ""),
            code = json.optString("code", ""),
            url = json.optString("url", ""),
            joinApproval = json.optBoolean("joinApproval", false),
        )
    }
}

/** `GET /join/:code` — preview before actually joining. */
data class JoinPreviewDto(
    val roomId: String,
    val name: String,
    val kind: String,
    val description: String,
    val memberCount: Int,
    val joinApproval: Boolean,
    val alreadyMember: Boolean,
) {
    companion object {
        fun fromJson(json: JSONObject): JoinPreviewDto = JoinPreviewDto(
            roomId = json.optString("roomId", ""),
            name = json.optString("name", ""),
            kind = json.optString("kind", ""),
            description = json.optString("description", ""),
            memberCount = json.optInt("memberCount", 0),
            joinApproval = json.optBoolean("joinApproval", false),
            alreadyMember = json.optBoolean("alreadyMember", false),
        )
    }
}

/** One pending/accepted/rejected join request from a room's approval queue. */
data class JoinRequestDto(
    val id: String,
    val roomId: String,
    val userId: String,
    val nickname: String,
    val roomName: String,
    val message: String?,
    val status: String,
    val createdAt: String?,
) {
    val isPending: Boolean get() = status == "pending"

    companion object {
        fun fromJson(json: JSONObject): JoinRequestDto = JoinRequestDto(
            id = json.optString("id", ""),
            roomId = json.optString("roomId", ""),
            userId = json.optString("userId", ""),
            nickname = json.optString("nickname", ""),
            roomName = json.optString("roomName", ""),
            message = json.optText("message"),
            status = json.optString("status", "pending"),
            createdAt = json.optText("createdAt"),
        )
    }
}

/** `POST /rooms/join` / `POST /rooms/join-request`: joined directly or pending approval. */
data class JoinResultDto(
    val status: String,
    val room: RoomDto?,
    val request: JoinRequestDto?,
) {
    val isJoined: Boolean get() = status == "joined"

    companion object {
        fun fromJson(json: JSONObject): JoinResultDto = JoinResultDto(
            status = json.optString("status", ""),
            room = json.optJSONObject("room")?.let(RoomDto::fromJson),
            request = json.optJSONObject("request")?.let(JoinRequestDto::fromJson),
        )
    }
}

// ---------------------------------------------------------------------------
// Small org.json helpers shared by the REST and WebSocket parsers.
// ---------------------------------------------------------------------------

internal fun JSONObject.optText(key: String): String? = when {
    !has(key) || isNull(key) -> null
    else -> optString(key)
}

internal fun JSONArray.toJsonObjects(): List<JSONObject> {
    val result = ArrayList<JSONObject>(length())
    for (i in 0 until length()) {
        optJSONObject(i)?.let(result::add)
    }
    return result
}
