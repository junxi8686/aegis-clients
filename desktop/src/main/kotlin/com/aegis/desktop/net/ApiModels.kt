package com.aegis.desktop.net

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// Typed REST/WS payloads for the Aegis backend.
//
// Field names are copied 1:1 from the Android client (android/.../net/ApiModels.kt)
// and from the server's `toPublicRoom` / `toPublicMessage` serializers: the
// desktop client must speak exactly the same wire contract, so nothing here is
// renamed or "improved".

/** `GET /server/info` */
@Serializable
data class ServerInfo(
    val name: String = "",
    val version: String? = null,
    val retentionDays: Int = 0,
    val registration: String = "open",
    val apiVersion: String? = null,
    val minClientVersion: String? = null,
    val features: List<String> = emptyList(),
    val avatarId: String? = null,
    val avatarUrl: String? = null,
) {
    val registrationOpen: Boolean get() = registration == "open"
    fun hasFeature(feature: String): Boolean = features.contains(feature)
}

@Serializable
data class UserInfo(
    val id: String = "",
    val nickname: String = "",
    val createdAt: String? = null,
)

/** `POST /auth/register` and `POST /auth/login` */
@Serializable
data class AuthResult(
    val token: String = "",
    val user: UserInfo = UserInfo(),
    val device: DeviceInfo? = null,
)

@Serializable
data class DeviceInfo(val id: String = "", val name: String = "")

@Serializable
data class RoomMember(
    val id: String = "",
    val nickname: String = "",
    val online: Boolean = false,
    val role: String = ROLE_MEMBER,
    val deleted: Boolean = false,
) {
    val isCreator: Boolean get() = role == ROLE_CREATOR
    val isAdminRole: Boolean get() = role == ROLE_ADMIN
    val isManager: Boolean get() = isCreator || isAdminRole

    companion object {
        const val ROLE_CREATOR = "creator"
        const val ROLE_ADMIN = "admin"
        const val ROLE_MEMBER = "member"
    }
}

@Serializable
data class RoomPermissions(
    val sendMessages: Boolean = false,
    val pinMessages: Boolean = false,
    val inviteUsers: Boolean = false,
    val kickUsers: Boolean = false,
    val changeInfo: Boolean = false,
    val deleteMessages: Boolean = false,
) {
    companion object {
        val allTrue = RoomPermissions(true, true, true, true, true, true)
        val none = RoomPermissions()
    }
}

/** A channel, group or DM as returned by `GET /rooms`. */
@Serializable
data class RoomDto(
    val id: String,
    val name: String = "",
    val kind: String = "",
    val members: List<RoomMember> = emptyList(),
    val createdAt: String? = null,
    val description: String = "",
    val creatorId: String? = null,
    val role: String? = null,
    val defaultPermissions: RoomPermissions? = null,
    val joinApproval: Boolean = false,
    val creatorName: String? = null,
    val creatorDeleted: Boolean = false,
) {
    val isChannel: Boolean get() = kind == "channel"
    val isDm: Boolean get() = kind == "dm"
    val isGroup: Boolean get() = kind == "group"
    val isManaged: Boolean get() = isChannel || isGroup
    val viewerRole: String get() = role ?: RoomMember.ROLE_MEMBER

    fun member(userId: String?): RoomMember? = members.firstOrNull { it.id == userId }

    fun otherMember(selfId: String): RoomMember? =
        members.firstOrNull { it.id != selfId }

    /** The name shown in the list: DMs are named after the other participant. */
    fun displayName(selfId: String): String = when {
        isDm -> otherMember(selfId)?.nickname?.takeIf { it.isNotBlank() } ?: name
        else -> name
    }

    fun permissionsFor(userId: String?): RoomPermissions {
        if (isDm) return RoomPermissions.allTrue
        val role = member(userId)?.role
            ?: if (userId != null && creatorId == userId) RoomMember.ROLE_CREATOR else RoomMember.ROLE_MEMBER
        if (role == RoomMember.ROLE_CREATOR || role == RoomMember.ROLE_ADMIN) return RoomPermissions.allTrue
        return defaultPermissions ?: RoomPermissions(sendMessages = isGroup, inviteUsers = true)
    }
}

/** `{v,alg,epoch}` for one encrypted attachment blob. */
@Serializable
data class AttachmentEnc(
    @SerialName("v") val version: Int = 0,
    val alg: String = "",
    val epoch: Int = 0,
    val name: String = "",
    val size: Long = 0L,
    val mime: String = "",
    val durationMs: Long = 0L,
)

/** Opaque E2EE metadata the server stores next to the ciphertext and never parses. */
@Serializable
data class MessageEnc(
    @SerialName("v") val version: Int = 0,
    val alg: String = "",
    val epoch: Int = 0,
    /** Present when the message carries an encrypted attachment (`enc.att`). */
    val attachment: AttachmentEnc? = null,
)

/** One message object (same shape in REST and in WebSocket events). */
@Serializable
data class MessageDto(
    val id: String = "",
    val roomId: String = "",
    val seq: Long = 0L,
    val senderId: String = "",
    val senderName: String = "",
    val text: String = "",
    val replyToId: String? = null,
    val forwardedFrom: String? = null,
    val pinned: Boolean = false,
    val editedAt: String? = null,
    val deletedAt: String? = null,
    val createdAt: String? = null,
    val clientMsgId: String? = null,
    val kind: String? = null,
    val attachmentId: String? = null,
    val enc: MessageEnc? = null,
    val durationMs: Long = 0L,
) {
    val isDeleted: Boolean get() = deletedAt != null
    val isEdited: Boolean get() = editedAt != null
    val isImage: Boolean get() = kind == "image" && attachmentId != null
    val isVoice: Boolean get() = kind == "voice" && attachmentId != null
}

/** `GET /rooms/:id/messages?afterSeq=…` */
@Serializable
data class MessagesPage(
    val messages: List<MessageDto> = emptyList(),
    val lastSeq: Long = 0L,
)

/**
 * `GET /rooms/:id/keys` — the caller's own wrapped room keys.
 *
 * `keys` is the legacy field: only the current epoch, `{userId: blob}`.
 * `keysByEpoch` is `{epoch: {userId: blob}}` and covers the caller's whole
 * history on new backends.
 */
@Serializable
data class RoomKeysDto(
    val epoch: Int = 0,
    val keys: Map<String, String> = emptyMap(),
    val keysByEpoch: Map<Int, Map<String, String>> = emptyMap(),
    val keyEpochs: List<Int> = emptyList(),
) {
    /** This account's wrapped blob for [targetEpoch], history first. */
    fun ownBlob(userId: String, targetEpoch: Int): String? {
        keysByEpoch[targetEpoch]?.get(userId)?.takeIf { it.isNotBlank() }?.let { return it }
        return if (targetEpoch == epoch) keys[userId]?.takeIf { it.isNotBlank() } else null
    }

    /** Every epoch the server has a blob for. */
    fun epochsFor(userId: String): List<Int> {
        val all = linkedSetOf<Int>()
        keysByEpoch.keys.sorted().forEach { if (ownBlob(userId, it) != null) all.add(it) }
        if (epoch >= 1 && ownBlob(userId, epoch) != null) all.add(epoch)
        return all.sorted()
    }
}

@Serializable
data class ReadStateDto(val userId: String = "", val lastSeq: Long = 0L)

/** `{"error":{"code":"…","message":"…"}}` */
@Serializable
data class ApiErrorBody(val error: ApiErrorDetail? = null)

@Serializable
data class ApiErrorDetail(val code: String = "ERROR", val message: String = "")

/** Shared JSON configuration: tolerant to new server fields, strict about types. */
val AegisJson: Json = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    encodeDefaults = true
    explicitNulls = false
    isLenient = false
}
