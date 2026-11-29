// ── SHARED (phase 2) ─────────────────────────────────────────────────────────
// Moved here from android/app/src/main/java/com/aegis/chat/net/ApiModels.kt.
//
// What changed for commonMain — and nothing else:
//   - every `JSONObject` member is gone. `fromJson` / `fromResponse` / `listFrom`
//     / `toJson` / `toUpdateJson` / `toCreateJson` now live in the platform file
//     `android/app/.../net/DtoJson.kt` (`object DtoJson`), because `org.json` is
//     shipped by the Android framework and does not exist in common Kotlin;
//   - `java.time.Instant/ZoneId/DateTimeFormatter` and `System.currentTimeMillis`
//     are JVM-only, so the three time facts `LifecycleDto` needs go through
//     `expect`/`actual` (see `WireTime.kt`, `WireTime.android.kt`,
//     `WireTime.desktop.kt`). The Android actual is byte-for-byte the code that
//     used to sit in this file, so runtime behaviour is unchanged;
//   - `PollDto.toRoomPoll()` stays on the Android side (`DtoJson.toRoomPoll`)
//     because it maps into the UI model `com.aegis.chat.data.RoomPoll`, which
//     lives in `data/RoomExtrasModels.kt` and is not shared yet.
//
// Everything else — field names and order, defaults, computed properties, the
// `ROLE_*` / `STATUS_*` / `ENCRYPTION_*` / `STATE_*` constants — is identical to
// the Android original. That is the whole point of the move: the ~100 `import
// com.aegis.chat.net.X` lines in the hosts do not change.
//
// ── phase 5: these DTOs are now ALSO the desktop client's network model ──────
// `desktop/.../net/ApiModels.kt` used to carry its own 15 `@Serializable` copies
// and decode with kotlinx-serialization; this file is what it switches to, so
// every declaration below is `@Serializable` and speaks the **server's** JSON
// names, not just Android's `org.json` key strings:
//   - all 45 declarations (44 top-level + `AccountExportDto.RoomSummary`) are
//     annotated, so `com.aegis.chat.net.X.serializer()` exists for each;
//   - `@SerialName` appears **only** where the server key differs from the
//     Kotlin property name: `AttachmentEnc.version`/`MessageEnc.version` → `v`,
//     `MessageEnc.attachment` → `att`, the three migrate `expiresInSeconds` →
//     `expiresIn`, and `PollDto` (`createdById`/`createdByName`/`closesAt`/
//     `myVotes`). Everything else is 1:1 and deliberately unannotated;
//   - **every** constructor parameter has a default value, so a partial/legacy
//     response never throws `MissingFieldException`; a field the server sends as
//     `null` for a non-nullable property is coerced to that default by the
//     host's `Json { coerceInputValues = true }` (desktop `AegisJson`;
//     Android keeps its own `DtoJson` and its `optString`/`optInt` defaults);
//   - extra server fields stay unmodeled on purpose (`RoomDto.pinned`,
//     `MessageDto.att`, `AdminStats.bandwidth`, …) and are dropped by
//     `ignoreUnknownKeys`; see `/tmp/NOTES-shared-dto.md` for the full list.
// Android is unaffected: `DtoJson.kt` keeps parsing with `org.json`, and the
// only platform-side change is `features: Set<String>` → `List<String>` (the
// wire really is a JSON array) with a `.toSet()` where Android wants a set.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.net

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// ---------------------------------------------------------------------------
// Typed REST payloads for the M1 backend (see server/README.md).
// ---------------------------------------------------------------------------

/** `GET /api/v1/server/info` */
@Serializable
data class ServerInfo(
    val name: String = "",
    val version: String? = null,
    val retentionDays: Int = 0,
    /** `open` / `invite` / `closed`；缺字段时两个解析器都按 `open` 处理。 */
    val registration: String = "open",
    /** 1.7+: protocol version, minimum supported client, feature flags. */
    val apiVersion: String? = null,
    val minClientVersion: String? = null,
    /**
     * `/server/info` 的 `features[]`（JSON 数组，字符串）。
     *
     * 线上形态是**数组**，这里就用 [List]：kotlinx 反序列化数组到 List 是零转换，
     * 而 `Set` 在 common 里没有 `LinkedHashSet` 语义（顺序会丢），且 Android 的
     * `DtoJson.parseServerInfo` 过去用 `linkedSetOf` 只是一层去重包装。需要集合
     * 语义的调用方（Android 的 `MainActivity.serverFeatures`）在**平台侧** `.toSet()`。
     */
    val features: List<String> = emptyList(),
    /** 服务器头像（`/server/info` 与 `admin/settings` 同源）；未设置为 null。 */
    val avatarId: String? = null,
    val avatarUrl: String? = null,
    /**
     * 后端 0.1.9+：服务器版本（与 [version] 同值，字段名对齐登录响应）。
     * 旧后端只给 [version]，所以两处都读，见 `DtoJson.parseServerInfo`。
     */
    val serverVersion: String? = null,
    /** 后端 0.1.9+：建议的客户端版本（只是提示，不阻断）。 */
    val recommendedClientVersion: String? = null,
    /** 后端 0.1.9+：客户端协议下限；低于它的客户端写接口会收到 426。 */
    val minClientApiVersion: String? = null,
    /**
     * 后端 0.1.9+：服务器是否开了「低带宽模式」（服主在服务器设置里切换）。
     *
     * 客户端据它把会话列表切到 `?compact=1`、分页降到 30、WS 带 `?coalesce=1`。
     * 旧后端没有这个字段 → false（普通模式）。
     */
    val lowBandwidth: Boolean = false,
    /** 1.11+: 服务器生命周期（跑路/关停）状态，running 时也返回。 */
    val lifecycle: LifecycleDto? = null,
    /** 1.11+: 当前有效的全服紧急公告（过期/撤回后为 null）。 */
    val urgentNotice: UrgentNoticeDto? = null,
) {
    val isPlainHttpRegistrationOpen: Boolean get() = registration == "open"

    fun hasFeature(feature: String): Boolean = features.contains(feature)
}

@Serializable
data class UserInfo(
    val id: String = "",
    val nickname: String = "",
    val createdAt: String? = null,
    /**
     * 注册顺序分配的数字 ID（后端 1.10+，第一个注册的账号是 1）。
     * 旧服务器不返回这个字段 → null，界面据此隐藏 ID 行（不显示占位、不崩）。
     */
    val uid: Long? = null,
)

/**
 * 一条版本告警（后端 0.1.9+ 的 `warnings[]`）。
 *
 * 服务端只提示、不阻断（阻断由客户端按 `minClientVersion` 决定）：
 *  - `CLIENT_TOO_OLD`：客户端版本低于服务端要求的最低版本；
 *  - `SERVER_TOO_OLD_FOR_CLIENT`：客户端协议比服务端新，服务端旧；
 *  - `CLIENT_API_TOO_OLD`：客户端协议低于下限，读接口可用、写接口会 426。
 *
 * 老后端没有这个数组，或者只发字符串数组——两种都认（`DtoJson.parseVersionWarnings`）。
 */
@Serializable
data class VersionWarning(
    val code: String = "",
    val clientVersion: String? = null,
    val minClientVersion: String? = null,
    val serverVersion: String? = null,
    val clientApiVersion: String? = null,
    val serverApiVersion: String? = null,
    val minClientApiVersion: String? = null,
) {
    companion object {
        const val CLIENT_TOO_OLD = "CLIENT_TOO_OLD"
        const val SERVER_TOO_OLD_FOR_CLIENT = "SERVER_TOO_OLD_FOR_CLIENT"
        const val CLIENT_API_TOO_OLD = "CLIENT_API_TOO_OLD"
    }
}

/** `POST /auth/register` and `POST /auth/login` */
@Serializable
data class AuthResult(
    val token: String = "",
    val user: UserInfo = UserInfo(),
    /** 1.11+: 登录响应直接带关停状态，登录后就能弹倒计时，不用再请求一次。 */
    val lifecycle: LifecycleDto? = null,
    val urgentNotice: UrgentNoticeDto? = null,
    /**
     * 后端 0.1.9+：登录/注册响应里同样带一套版本字段，登录后不用再请求
     * `/server/info` 就能判断版本是否一致。旧后端全为 null。
     */
    val serverVersion: String? = null,
    val apiVersion: String? = null,
    val minClientVersion: String? = null,
    val minClientApiVersion: String? = null,
    val recommendedClientVersion: String? = null,
    /** 与 [ServerInfo.features] 同一份数组，登录响应里也带一份。 */
    val features: List<String> = emptyList(),
    /** 后端给出的版本告警（只提示，不阻断）。 */
    val warnings: List<VersionWarning> = emptyList(),
    /** `/auth/login` / `/auth/register` 回的 `device: {id,name}`（服务端必给）。 */
    val device: DeviceInfo? = null,
) {
    /** 登录响应的版本字段是否够用（老后端没有 → 客户端再拉一次 `/server/info`）。 */
    val hasVersionInfo: Boolean get() = !serverVersion.isNullOrBlank() || !minClientVersion.isNullOrBlank()
}

@Serializable
data class RoomMember(
    val id: String = "",
    val nickname: String = "",
    val online: Boolean = false,
    /** `creator`, `admin` or `member` (backend 1.3.0 role model). */
    val role: String = ROLE_MEMBER,
    /** Soft-deleted account (1.6.0): show "已注销用户", disable actions. */
    val deleted: Boolean = false,
    /** 注册顺序分配的数字 ID（1.10+）；旧服务器不给 → null，界面不展示。 */
    val uid: Long? = null,
    /**
     * 0.1.10 群名片（我在本群的昵称）：`PUT /rooms/:id/members/me/card` 写入，
     * `GET /rooms/:id/members` / `member_card_updated` 帧下发。空串 = 没设置。
     */
    val cardName: String = "",
    /**
     * 头像（服务端 `profileFieldsOf` 对 `members[]` 也下发）。未设置 / 已注销 → null，
     * 界面回落到首字母头像；字节仍走 `GET /uploads/:id`（[avatarId] 就是 upload id）。
     */
    val avatarId: String? = null,
    val avatarUrl: String? = null,
) {
    val isCreator: Boolean get() = role == ROLE_CREATOR
    val isAdminRole: Boolean get() = role == ROLE_ADMIN
    /** Creator and admin bypass the room's default permission bits. */
    val isManager: Boolean get() = isCreator || isAdminRole

    /**
     * 在本群里的显示名：群名片优先，没设置就退回昵称。
     *
     * 界面（成员列表、@ 列表、气泡）一律用它，别再自己写 `cardName.ifBlank { nickname }`：
     * 服务端以后改了优先级，只改这一处。
     */
    val displayName: String get() = cardName.ifBlank { nickname }

    companion object {
        const val ROLE_CREATOR = "creator"
        const val ROLE_ADMIN = "admin"
        const val ROLE_MEMBER = "member"
    }
}

/**
 * The six permission bits a group/channel can grant to ordinary members.
 * `creator`/`admin` always have every permission regardless of these defaults.
 */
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

/** A channel, group or DM as returned by `GET /rooms` (backend 1.3.0 shape). */
@Serializable
data class RoomDto(
    val id: String = "",
    val name: String = "",
    val kind: String = "",
    val members: List<RoomMember> = emptyList(),
    val createdAt: String? = null,
    val description: String = "",
    val creatorId: String = "",
    /** The viewer's own role in this room (`creator`/`admin`/`member`). */
    val role: String = RoomMember.ROLE_MEMBER,
    val defaultPermissions: RoomPermissions? = null,
    val joinApproval: Boolean = false,
    /** 1.6.0: creator display name / tombstone flag (soft-deleted owner). */
    val creatorName: String? = null,
    val creatorDeleted: Boolean = false,
    /**
     * 0.1.x 双模式（Telegram 式）：
     *  - `"server"` = 普通聊天/群/频道，服务器保管密钥，消息明文（TLS 传输）；
     *  - `"e2ee"`   = 私密聊天（Secret Chat），只有它做端到端加密、绑定设备。
     * 旧后端不下发该字段时为空串：此时发送侧按“本机是否曾有密文”兜底判断。
     */
    val encryption: String = "",
    /**
     * 私密聊天的「禁止截屏与录屏」（服务端字段，只对 `encryption == "e2ee"` 有意义）。
     *  - `true`   = 进入这个聊天时窗口加 `FLAG_SECURE`：截图失败、录屏黑屏、缩略图空白；
     *  - `false`  = 允许截屏，Android 14+ 会向对方发一条 `screen_captured` 提示；
     *  - `null`   = 后端还没下发这个字段（0.1.x 旧后端）：客户端按本机选择兜底，
     *               私密聊天默认按 `true` 处理（见 `SecretChatPrivacy.screenProtected`）。
     */
    val screenProtected: Boolean? = null,
    /**
     * 0.1.5 草稿（同账号跨设备共享，服务端只发给本人）。
     *
     * 会话列表**不展示**它的内容（列表预览始终是最后一条消息），只有进入会话时
     * 用它恢复输入框。旧后端不下发该字段 → null，按“没有草稿”处理。
     */
    val draft: DraftDto? = null,
    /**
     * 后端 0.1.9+ `GET /rooms?compact=1`：只回成员数、不回成员列表。
     *
     * 列表页只需要“几个人/未读数”，省流量模式下用 compact 拉列表，进房间前再用
     * `GET /rooms/:id/members` 拿完整成员。旧后端/非 compact 请求时为 null。
     */
    val memberCount: Int? = null,
    /**
     * 后端 0.1.9+：`GET /rooms` 也可能回 `lowBandwidth`（与 `/server/info` 同值）。
     * 权威值仍以 `/server/info` 为准，这里只做兜底，null = 这版后端没给。
     */
    val lowBandwidth: Boolean? = null,
) {
    val isChannel: Boolean get() = kind == "channel"
    val isDm: Boolean get() = kind == "dm"
    val isGroup: Boolean get() = kind == "group"
    val isManaged: Boolean get() = isChannel || isGroup

    /** True for a 私密聊天（`encryption:"e2ee"`）: the only end-to-end encrypted room. */
    val isE2ee: Boolean get() = encryption == ENCRYPTION_E2EE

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
        /** 普通聊天/群/频道：服务器保管密钥，消息明文（TLS 传输）。 */
        const val ENCRYPTION_SERVER = "server"

        /** 私密聊天（Secret Chat）：端到端加密、绑定设备、只 1:1。 */
        const val ENCRYPTION_E2EE = "e2ee"
    }
}

/**
 * 展示用成员数（0.1.9 低带宽模式 / 普通模式都能用）。
 *
 * 服主在服务器设置里开了低带宽模式后，客户端 `GET /rooms?compact=1` **只回
 * [RoomDto.memberCount]、不回 `members` 数组**；普通模式与旧后端则相反，只有
 * `members`。所以「N 人」这类**纯展示**一律走本函数，别直接 `members.size`
 * （compact 时会显示成 0 人）。
 *
 * **需要真实成员对象**的地方（E2EE 密钥协商、@人列表、踢人/设管理员/转让群主）
 * 必须继续用 `members`，成员为空时先 `ChatSession.refreshMembers(roomId)`
 * （进房间的 `openRoom` 已经预取一次，见 `ui/ChatSession.kt`）。
 */
fun RoomDto.memberCountOrSize(): Int = memberCount ?: members.size

/** `{v,alg,epoch}` for one encrypted attachment blob (server stores it opaque). */
@Serializable
data class AttachmentEnc(
    /** 线上是 `v`（Android `DtoJson.encodeAttachmentEnc` 写的就是 `v`）。 */
    @SerialName("v") val version: Int = 0,
    val alg: String = "",
    val epoch: Int = 0,
    /** Original file name (metadata is visible to the server, content is not). */
    val name: String = "",
    /** Plaintext size in bytes, so the bubble can render size before downloading. */
    val size: Long = 0L,
    val mime: String = "",
    /** Voice-message length in ms (0 for images/files); shown before playback. */
    val durationMs: Long = 0L,
)

/** Opaque E2EE metadata the server stores next to the ciphertext and never parses. */
@Serializable
data class MessageEnc(
    /** 线上是 `v`；`alg` / `epoch` 与属性同名。 */
    @SerialName("v") val version: Int = 0,
    val alg: String = "",
    val epoch: Int = 0,
    /**
     * Present when the message carries an encrypted attachment.
     *
     * 线上键是 `att`（信封里的 `enc.att`，Android `DtoJson` 读写同名）；desktop 旧
     * DTO 用默认名 `attachment`，两端会互相解不开附件——这里以 Android 的键为准。
     */
    @SerialName("att") val attachment: AttachmentEnc? = null,
    /**
     * 密文本体（base64，`CryptoCodec` payload 的 `ct` 字段）。
     *
     * 0.1.2 起服务器的 e2ee 房间**只接受信封**：`text` 必须为空，内容整段放在
     * `enc` 里。Android 以前把 `{v,alg,epoch,ct}` 整串塞进 `text`，会被服务器以
     * `E2EE_REQUIRED`（"只接受加密信封 enc"）拒绝。现在 `text` 留空、`ct` 放进
     * 信封；服务器依旧不解析它（opaque JSON）。
     *
     * null = 老格式（密文在 `text`）或纯附件消息（密文在附件 blob 里）。
     */
    @SerialName("ct") val ciphertext: String? = null,
)

/**
 * 0.1.13 名片上带着的那个人（服务端 `cardUser`）。
 *
 * 只有公开字段：昵称 / 数字 ID / 头像。**刻意不带** bio、在线状态、最后在线时间——
 * 一张被转发到别的群的名片不该把这些一起带过去。
 *
 * `uid` 是旧后端可能没有的顺序数字 ID：null 时界面只显示昵称，不显示 `ID n`。
 */
@Serializable
data class CardUserDto(
    val id: String = "",
    val nickname: String = "",
    val uid: Long? = null,
    val avatarId: String? = null,
    val avatarUrl: String? = null,
) {
    /** True when this payload can actually draw a card (id or nickname present). */
    val isUsable: Boolean get() = id.isNotBlank() || nickname.isNotBlank()
}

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
    /** `image` / `file` for attachment messages, null for plain text. */
    val kind: String? = null,
    /** `POST /uploads` id backing an attachment message. */
    val attachmentId: String? = null,
    /** E2EE metadata; null for legacy/plaintext messages. */
    val enc: MessageEnc? = null,
    /** Voice-message length (ms, 0 for other kinds); server stores it verbatim. */
    val durationMs: Long = 0L,
    /**
     * 0.1.10 群展示名：发送者在这个群里的名字（`senderDisplayName` 优先）。
     *
     * 两者都是快照，消息发出时的名字，历史消息不会因为改了群名片而变——
     * 这正是群里“当时是谁说的”需要的语义。旧后端不给 → null。
     */
    val senderCardName: String? = null,
    /** 服务端算好的最终展示名（群名片/昵称，等服务端决定优先级）。 */
    val senderDisplayName: String? = null,
    /**
     * 0.1.13 名片消息：`kind = "card"` 时指向的那个人（服务端原样存 `cardUserId`）。
     *
     * 历史消息、普通消息、老后端都没有这个字段 → null。
     */
    val cardUserId: String? = null,
    /**
     * 0.1.13 名片消息里那张「卡」的资料：昵称 / 数字 ID / 头像。
     *
     * 服务端**当下**解析后下发（目标注销后就是 null）——所以它可能比 [cardUserId]
     * 先失效：`cardUserId != null && cardUser == null` 就是"名片上的人已经走了"，
     * 客户端按纯文本渲染，不崩、也不留一个点不动的空卡片。
     */
    val cardUser: CardUserDto? = null,
) {
    val isEdited: Boolean get() = editedAt != null
    val isDeleted: Boolean get() = deletedAt != null
    val isImage: Boolean get() = kind == "image" && attachmentId != null
    val isVoice: Boolean get() = kind == "voice" && attachmentId != null

    /** 0.1.13：这条是名片消息（有 `cardUser` 才画得出卡片，见 [cardUser]）。 */
    val isCard: Boolean get() = kind == "card" && cardUser != null

    /**
     * 气泡上显示的名字：`senderDisplayName ?: senderCardName ?: nickname`。
     *
     * 中间两者为空（旧后端）时行为与以前完全一致。
     */
    val senderLabel: String
        get() = senderDisplayName?.takeIf { it.isNotBlank() }
            ?: senderCardName?.takeIf { it.isNotBlank() }
            ?: senderName
}

/** `POST /admin/transfer-owner` — the new owner of this server (1.6.0). */
@Serializable
data class ServerOwnerDto(
    val ownerId: String = "",
    val ownerNickname: String = "",
)

/** `GET /rooms/search?q=` — one joinable group/channel (no invite code needed). */
@Serializable
data class RoomSearchDto(
    val id: String = "",
    val name: String = "",
    /** 搜索结果的 `kind` 缺省按 `group`（`DtoJson.parseRoomSearch` 同值）。 */
    val kind: String = "group",
    val memberCount: Int = 0,
    val joinApproval: Boolean = false,
)

/**
 * `GET /rooms/:id/keys` — 调用者自己在该房间的包裹密钥。
 *
 * [keys] 是向后兼容字段：仅当前 epoch 的 `{userId: blob}`（老服务器只有这个）。
 * [keysByEpoch] 是 `{epoch: {userId: blob}}`，覆盖调用者自己的**全部历史 epoch**；
 * 老服务器不返回时为空，客户端需退回 [keys]（见 `E2eeApi.RoomKeyBundle`）。
 */
@Serializable
data class RoomKeysDto(
    val epoch: Int = 0,
    val keys: Map<String, String> = emptyMap(),
    val keysByEpoch: Map<Int, Map<String, String>> = emptyMap(),
    val keyEpochs: List<Int> = emptyList(),
    /**
     * 本机是不是这个私密聊天的**绑定设备**（服务端 0.1.2+ 的 `deviceBound`）。
     *
     * - `true`  → 这台设备持有席位，`keys/keysByEpoch` 是真实可解包的；
     * - `false` → 席位属于同账号的另一台设备：服务器**不报错**，返回空视图；
     * - `null`  → 老后端没这个字段，按"有钥匙就算绑定"处理。
     *
     * 客户端据此决定"要不要继续重试领取"，不据此弹任何提示（用户要求：缺密钥
     * 只降级成单条消息占位）。
     */
    val deviceBound: Boolean? = null,
) {
    /**
     * 本账号在 [targetEpoch] 的包裹 blob：先查历史桶，再退回旧字段 [keys]。
     *
     * 从 desktop 的旧 DTO 搬进来（`com.aegis.desktop.net.RoomKeysDto.ownBlob`），
     * 这样桌面切到 shared 后 `E2eeAccount` 的调用点不用改。`keysByEpoch` 的键在
     * 线上是字符串（`{"1": {...}}`），kotlinx 用 `Map<Int, _>` 直接读取。
     */
    fun ownBlob(userId: String, targetEpoch: Int): String? {
        keysByEpoch[targetEpoch]?.get(userId)?.takeIf { it.isNotBlank() }?.let { return it }
        return if (targetEpoch == epoch) keys[userId]?.takeIf { it.isNotBlank() } else null
    }

    /** 服务端有本账号 blob 的全部 epoch（升序）。 */
    fun epochsFor(userId: String): List<Int> {
        val all = linkedSetOf<Int>()
        keysByEpoch.keys.sorted().forEach { if (ownBlob(userId, it) != null) all.add(it) }
        if (epoch >= 1 && ownBlob(userId, epoch) != null) all.add(epoch)
        return all.sorted()
    }
}

/**
 * `GET /rooms/:id/keys/missing` — 当前（或指定）epoch 还缺包裹密钥的房间成员。
 * 仅房主/管理员可读；老服务器没有该接口时客户端按“不支持”降级。
 */
@Serializable
data class MissingRoomKeysDto(
    val epoch: Int = 0,
    val missing: List<String> = emptyList(),
)

/** `POST /uploads` — an uploaded image/file the server stores for us. */
@Serializable
data class UploadDto(
    val id: String = "",
    val url: String = "",
    val filename: String = "",
    val mime: String = "",
    val size: Long = 0L,
    val createdAt: String? = null,
)

/** One server-wide post from `GET /posts` (the "动态" timeline). */
@Serializable
data class PostDto(
    val id: String = "",
    val authorId: String = "",
    val authorName: String = "",
    val text: String = "",
    val attachmentId: String? = null,
    val createdAt: String? = null,
    val archived: Boolean = false,
)

/** One logged-in device of the current account from `GET /devices`. */
@Serializable
data class DeviceDto(
    val id: String = "",
    val name: String = "",
    val lastSeen: String? = null,
    val current: Boolean = false,
    /**
     * 0.1.5 多设备：这台设备此刻是否还握着一条活跃的 WS 连接。
     * 同一账号在手机 + 平板上同时在线时会有多台为 true；旧后端不下发 → false。
     */
    val online: Boolean = false,
    /** 0.1.5：这台设备上仍有效的登录会话数（旧后端不下发 → 0）。 */
    val sessions: Int = 0,
)

// -- 0.1.6 换手机迁移（/devices/migrate/*） -----------------------------------
// 服务端只做三件事：发一次性码、推 WS 信令、存一段**不透明字节**。它不解析、
// 不解密、不落明文——包里的内容是客户端自己用 `.aegisbak`（AegisBackup + 口令）
// 密封过的。所以下面这些 DTO 全部只描述「谁在搬、搬到哪一步、搬了多少字节」。

/** 中转包的元信息（`start`/`accept`/`status` 的 `blob` 字段）。 */
@Serializable
data class MigrateBlobInfo(
    /** 服务端收包上限（默认 200MB），用来在本地先拦一次再上传。 */
    val maxBytes: Long = 0L,
    /** 服务端已经收到的字节数（`HEAD` 的 `X-Migrate-Received-Bytes` 同值）。 */
    val receivedBytes: Long = 0L,
    /** 中转包里已经有内容。 */
    val uploaded: Boolean = false,
    /** 当前角色能不能下载（只有接管的新设备可以）。 */
    val downloadable: Boolean = false,
)

/** 参与迁移的一台设备（`oldDevice` / `newDevice` / `start` 的 `device`）。 */
@Serializable
data class MigrateDeviceDto(
    val id: String = "",
    val name: String = "",
    val online: Boolean = false,
    /** 信令是否真的推到了这台设备（不在线时 false，状态以服务端记录为准）。 */
    val notified: Boolean = false,
)

/** `POST /devices/migrate/start`（旧设备）→ 8 位一次性码。 */
@Serializable
data class MigrateStartDto(
    val code: String = "",
    /** 线上键是 `expiresIn`（秒），见 `migrationView()` / `POST /devices/migrate/start`。 */
    @SerialName("expiresIn") val expiresInSeconds: Int = DEFAULT_EXPIRES_IN_SECONDS,
    val expiresAt: String? = null,
    val serverTime: String? = null,
    val device: MigrateDeviceDto? = null,
    val blob: MigrateBlobInfo = MigrateBlobInfo(),
    /** 同一台旧设备重新生成时，这次作废掉的旧码张数。 */
    val cancelledPrevious: Int = 0,
) {
    companion object {
        /** 服务端默认 5 分钟（`--migrate-ttl` 只用于自测）。 */
        const val DEFAULT_EXPIRES_IN_SECONDS = 300
    }
}

/** `POST /devices/migrate/accept {code}`（新设备接管）。 */
@Serializable
data class MigrateAcceptDto(
    val code: String = "",
    val status: String = MigrateStatusDto.STATUS_ACCEPTED,
    /** 同一台新设备重复 accept 的幂等标记（扫码/网络重试）。 */
    val reused: Boolean = false,
    val acceptedAt: String? = null,
    val sessionExpiresAt: String? = null,
    /** 线上键是 `expiresIn`（秒）。 */
    @SerialName("expiresIn") val expiresInSeconds: Int = 0,
    val oldDevice: MigrateDeviceDto? = null,
    val newDevice: MigrateDeviceDto? = null,
    val blob: MigrateBlobInfo = MigrateBlobInfo(),
)

/**
 * `GET /devices/migrate/:code` —— 迁移状态。
 *
 * 旧设备的 WS 事件**不落库、不重放**（服务端只戳一下），所以离线错过
 * `migrate_request` 后靠这条接口补状态，客户端据此开始打包上传。
 */
@Serializable
data class MigrateStatusDto(
    val code: String = "",
    val status: String = STATUS_PENDING,
    /** `initiator`（旧设备）/ `target`（新设备）/ `observer`。 */
    val role: String = ROLE_OBSERVER,
    val expiresAt: String? = null,
    /** 线上键是 `expiresIn`（秒，过期/已完成为 0）。 */
    @SerialName("expiresIn") val expiresInSeconds: Int = 0,
    val acceptedAt: String? = null,
    val sessionExpiresAt: String? = null,
    val completedAt: String? = null,
    val oldDevice: MigrateDeviceDto? = null,
    val newDevice: MigrateDeviceDto? = null,
    val blob: MigrateBlobInfo = MigrateBlobInfo(),
) {
    val isInitiator: Boolean get() = role == ROLE_INITIATOR
    val isTarget: Boolean get() = role == ROLE_TARGET
    val isAccepted: Boolean get() = status == STATUS_ACCEPTED
    val isCompleted: Boolean get() = status == STATUS_COMPLETED
    val isTerminal: Boolean
        get() = status == STATUS_COMPLETED || status == STATUS_CANCELLED || status == STATUS_EXPIRED

    companion object {
        const val ROLE_INITIATOR = "initiator"
        const val ROLE_TARGET = "target"
        const val ROLE_OBSERVER = "observer"

        const val STATUS_PENDING = "pending"
        const val STATUS_ACCEPTED = "accepted"
        const val STATUS_COMPLETED = "completed"
        const val STATUS_CANCELLED = "cancelled"
        const val STATUS_EXPIRED = "expired"
    }
}

/** `POST /devices/migrate/complete {code}` —— 码立刻失效、中转包立刻删除。 */
@Serializable
data class MigrateCompleteDto(
    val status: String = MigrateStatusDto.STATUS_COMPLETED,
    val blobBytes: Long = 0L,
    val blobPurged: Boolean = true,
)

/** `DELETE /devices/migrate/:code` —— 取消（参与双方都能调）。 */
@Serializable
data class MigrateCancelDto(
    val status: String = MigrateStatusDto.STATUS_CANCELLED,
    val blobBytes: Long = 0L,
    val blobPurged: Boolean = true,
)

/**
 * 0.1.5 草稿：`PUT/GET /rooms/:id/draft` 的 `draft` 对象，也出现在 `GET /rooms` 的每一项里。
 * 空文本不会以对象形式出现（服务端用 `null` 表示没有草稿）。
 */
@Serializable
data class DraftDto(
    val text: String = "",
    val updatedAt: String? = null,
)

/**
 * `POST /rooms/:id/read` 的回执（0.1.5 多设备）。
 *
 * [lastSeq] 是这个账号**所有设备折叠后的用户级**已读位置（对端看到的就是它），
 * [deviceLastSeq] 才是刚上报的这台设备自己的位置。两者不同说明另一台设备读得更远。
 */
@Serializable
data class ReadReceiptDto(
    val userId: String = "",
    val deviceId: String? = null,
    val lastSeq: Long = 0L,
    val deviceLastSeq: Long = 0L,
    val updatedAt: String? = null,
)

/** `GET` / `PUT /admin/settings` (owner only). */
@Serializable
data class AdminSettings(
    val name: String = "",
    val memberCap: Int = 0,
    val registration: String = "open",
    val inviteCode: String = "",
    val retentionDays: Int = 0,
    /**
     * 后端 0.1.9+：低带宽模式（服主开关）。
     *
     * 打开后服务器把会话列表压成 compact、把每页条数降到 30、把 200ms 内的推送合并，
     * 省的是服务器的上行带宽；客户端只读这个值来决定请求参数。
     */
    val lowBandwidth: Boolean = false,
)

/** `GET /rooms/:id/messages?afterSeq=…`（或 `?beforeSeq=…`，反向翻页）。 */
@Serializable
data class MessagesPage(
    val messages: List<MessageDto> = emptyList(),
    val lastSeq: Long = 0L,
    /**
     * 本页第一条的 `seq`（空页为 0）。服务端 0.1.13+ 起给：反向翻页时拿它当下一页
     * 的 `beforeSeq` 游标（`firstSeq` 之前就是更早的消息）。
     */
    val firstSeq: Long = 0L,
    /** 同方向继续翻还有没有内容（`beforeSeq` = 更早的还有；`afterSeq` = 更新的还有）。 */
    val hasMore: Boolean = false,
)

/** `GET /admin/stats` (owner only). */
@Serializable
data class AdminStats(
    val cpuPercent: Double = 0.0,
    val memoryPercent: Double = 0.0,
    val uptimeSeconds: Long = 0L,
    val users: Int = 0,
    val rooms: Int = 0,
    val channels: Int = 0,
    val groups: Int = 0,
    val dms: Int = 0,
    val messages: Int = 0,
    val storageBytes: Long = 0L,
    val retentionDays: Int = 0,
    /** Total disk quota (0 when the backend does not report it). */
    val storageTotalBytes: Long = 0L,
    /** Live online users (-1 when unknown/not reported). */
    val onlineUsers: Int = -1,
    /** Round-trip latency to the server (-1 when unknown). */
    val latencyMs: Long = -1L,
    /**
     * 0.1.9+：`bandwidth` 段里的累计上行字节（`GET /admin/stats.bandwidth.bytesIn`）。
     *
     * 服务端只在**进程内**累加，重启清零，所以这是「本次运行」的量；旧后端没有这一段
     * → 0（界面按「没有这个数」隐藏带宽行）。
     */
    val bandwidthIn: Long = 0L,
    /** 0.1.9+：`bandwidth.bytesOut` —— 本次运行累计下行字节。 */
    val bandwidthOut: Long = 0L,
)

// ---------------------------------------------------------------------------
// Read receipts / presence / friends / blocks (task-15 contract).
// ---------------------------------------------------------------------------

/** 0.1.5：一台设备在某房间里的已读明细（`GET /rooms/:id/reads` 的 `devices[]`）。 */
@Serializable
data class DeviceReadDto(
    val deviceId: String = "",
    val lastReadSeq: Long = 0L,
    val updatedAt: String? = null,
)

/**
 * One member's read cursor from `GET /rooms/:id/reads`.
 *
 * [lastSeq] 仍是**用户级折叠值**（该账号所有设备里最大的已读位置），对端 ✓✓
 * 与未读数都只认它；[devices] 只是明细（0.1.5 多设备），旧后端不下发 → 空列表。
 */
@Serializable
data class ReadStateDto(
    val userId: String = "",
    val lastSeq: Long = 0L,
    val devices: List<DeviceReadDto> = emptyList(),
)

/** One accepted friend from `GET /friends` (also used for `GET /blocks`). */
@Serializable
data class FriendDto(
    val id: String = "",
    val nickname: String = "",
    val remark: String? = null,
    val createdAt: String? = null,
    /** Soft-deleted account (1.6.0): grey, not clickable, no DM/call. */
    val deleted: Boolean = false,
    /**
     * Profile extras the friend list carries in the same answer as
     * `GET /users/:nickname`. Defaults keep older backends (which only send
     * id/nickname/remark) working unchanged.
     */
    val bio: String = "",
    val avatarId: String? = null,
    val avatarUrl: String? = null,
    val online: Boolean = false,
    val lastSeenAt: String? = null,
    /** 注册顺序分配的数字 ID（1.10+）；旧服务器不给 → null，列表里不展示。 */
    val uid: Long? = null,
)

/**
 * One account's public profile from `GET /users/:nickname` (and the answer of
 * `PATCH /users/me`). Everything except id/nickname is optional so a backend
 * that has not shipped the profile extras yet still parses.
 */
@Serializable
data class UserProfileDto(
    val id: String = "",
    val nickname: String = "",
    /** Soft-deleted account: the host greys the page out and hides actions. */
    val deleted: Boolean = false,
    /** Account creation time (ISO-8601); the profile page shows it as 加入于. */
    val createdAt: String? = null,
    val bio: String = "",
    /** Upload id of the avatar; the bytes come from `GET /uploads/:id`. */
    val avatarId: String? = null,
    /** Convenience URL the backend may build for the same avatar. */
    val avatarUrl: String? = null,
    val online: Boolean = false,
    val lastSeenAt: String? = null,
    /**
     * 注册顺序分配的数字 ID（1.10+）。他人资料页用它核对身份；
     * 旧服务器不返回 → null，页面隐藏 ID 行。
     */
    val uid: Long? = null,
) {
    /** True when this answer actually carries a usable profile. */
    val isUsable: Boolean get() = id.isNotBlank() || nickname.isNotBlank()
}

/** One friend-verification request (`GET /friend-requests?direction=in|out`). */
@Serializable
data class FriendRequestDto(
    val id: String = "",
    val fromId: String = "",
    val fromNickname: String = "",
    val toId: String = "",
    val toNickname: String = "",
    val message: String? = null,
    /** `pending`, `accepted` or `rejected`. */
    val status: String = "pending",
    val createdAt: String? = null,
    /** `in` / `out`；线上不带这个字段，是客户端按请求方向补的。 */
    val direction: String = "in",
) {
    val isPending: Boolean get() = status == "pending"
}

// ---------------------------------------------------------------------------
// Group / channel management (backend 1.3.0 contract).
// ---------------------------------------------------------------------------

/** `POST /rooms/:id/invite-link` */
@Serializable
data class InviteLinkDto(
    val roomId: String = "",
    val code: String = "",
    val url: String = "",
    val joinApproval: Boolean = false,
)

/** `GET /join/:code` — preview before actually joining. */
@Serializable
data class JoinPreviewDto(
    val roomId: String = "",
    val name: String = "",
    val kind: String = "",
    val description: String = "",
    val memberCount: Int = 0,
    val joinApproval: Boolean = false,
    val alreadyMember: Boolean = false,
)

/** One pending/accepted/rejected join request from a room's approval queue. */
@Serializable
data class JoinRequestDto(
    val id: String = "",
    val roomId: String = "",
    val userId: String = "",
    val nickname: String = "",
    val roomName: String = "",
    val message: String? = null,
    val status: String = "pending",
    val createdAt: String? = null,
) {
    val isPending: Boolean get() = status == "pending"
}

/**
 * 通讯录「群邀请」的一条（`GET /rooms/invites` 的 `items[]`）。
 *
 * 服务端把两类东西合并进同一个收件箱，字段统一、用 [type] 区分：
 * - [TYPE_INVITE]：别人把我**直接拉进群**留下的回执（成员已经生效，不需要我同意），
 *   同意 = 留在群里，拒绝 = 退出该群；
 * - [TYPE_JOIN_REQUEST]：别人申请加入我有权限管理的群，等我审批，
 *   处理走 `POST /rooms/:id/join-requests/:requestId/approve|reject`（[requestId]）。
 */
@Serializable
data class RoomInviteDto(
    val id: String = "",
    val type: String = TYPE_INVITE,
    val roomId: String = "",
    val roomName: String = "",
    val inviterId: String = "",
    /** 邀请人昵称；入群申请里是申请人的昵称。 */
    val inviterName: String = "",
    val createdAt: String? = null,
    val status: String = "pending",
    /** 仅 `join_request`：审批用的申请 id。 */
    val requestId: String? = null,
    /** 仅 `join_request`：申请人的 id / 昵称（与 inviterId / inviterName 同值，语义更清楚）。 */
    val userId: String = "",
    val userName: String = "",
    val message: String? = null,
) {
    val isJoinRequest: Boolean get() = type == TYPE_JOIN_REQUEST
    val isInvite: Boolean get() = !isJoinRequest

    /** 房间没了也能显示个不空的名字，避免 UI 出现空白行。 */
    val roomTitle: String get() = roomName.trim().ifBlank { "未命名群聊" }

    companion object {
        const val TYPE_INVITE: String = "invite"
        const val TYPE_JOIN_REQUEST: String = "join_request"
    }
}

/** `POST /rooms/join` / `POST /rooms/join-request`: joined directly or pending approval. */
@Serializable
data class JoinResultDto(
    val status: String = "",
    val room: RoomDto? = null,
    val request: JoinRequestDto? = null,
) {
    val isJoined: Boolean get() = status == "joined"
}

// ---------------------------------------------------------------------------
// 服务器生命周期（关停/跑路）+ 全服紧急公告
// 契约：aegis-server/docs/server-lifecycle-spec.md §1.1 / §1.4
// ---------------------------------------------------------------------------

/** `lifecycle.migrate`：服主推荐的新服务器，客户端只做「预填 + 跳登录」，不搬数据。 */
@Serializable
data class MigrateTargetDto(
    val name: String = "",
    val url: String = "",
    /** 可选证书指纹（自签证书锁定用，端口页会读它）。 */
    val fingerprint: String? = null,
) {
    /** 没有地址就无法预填，界面上「迁移到新服务器」按钮直接隐藏。 */
    val isUsable: Boolean get() = url.isNotBlank()
}

/**
 * `GET /api/v1/admin/lifecycle`（以及 `/server/info`、登录响应里的同名字段）。
 *
 * `running` 正常运行；`pending` 已排期（[shutdownAt] 到期后服务端自动转 `closed`）；
 * `closed` 已关停——已有账号仍可登录读历史，但所有写操作返回 `403 SERVER_CLOSED`。
 */
@Serializable
data class LifecycleDto(
    val state: String = STATE_RUNNING,
    val shutdownAt: String? = null,
    val immediate: Boolean = false,
    val note: String = "",
    val migrate: MigrateTargetDto? = null,
    val updatedAt: String? = null,
    val updatedBy: String? = null,
) {
    val isRunning: Boolean get() = state == STATE_RUNNING
    val isPending: Boolean get() = state == STATE_PENDING
    val isClosed: Boolean get() = state == STATE_CLOSED

    /**
     * 写操作是否应当被拒绝：`closed`，或已排期且 `immediate=true`
     * （服务端下一次请求就转 `closed`，客户端不必等那一次往返）。
     */
    val blocksWrites: Boolean get() = isClosed || (isPending && immediate)

    /** 关停时间戳（毫秒）；没填或解析失败为 null。 */
    val shutdownAtMillis: Long? get() = parseIsoInstantMillis(shutdownAt)

    /** 距关停还有几天（向上取整；今天关停 = 0；已过期 / 无时间 = null）。 */
    fun daysUntilShutdown(nowMillis: Long = currentTimeMillis()): Long? {
        val at = shutdownAtMillis ?: return null
        val delta = at - nowMillis
        if (delta <= 0L) return 0L
        return (delta + DAY_MILLIS - 1L) / DAY_MILLIS
    }

    /** 「还有 5 天」/「今天关停」/「已关停」——列表卡片与弹窗共用一句话。 */
    fun timelineLabel(nowMillis: Long = currentTimeMillis()): String = when {
        isClosed -> "已关停"
        isPending -> {
            val days = daysUntilShutdown(nowMillis)
            when {
                days == null -> "已排期关停"
                days <= 0L -> "今天关停"
                days == 1L -> "还有 1 天"
                else -> "还有 $days 天"
            }
        }

        else -> "运行中"
    }

    /** 关停时间的人话（本地时区 `yyyy-MM-dd HH:mm`）；没有就 null。 */
    fun shutdownDateLabel(): String? {
        val millis = shutdownAtMillis ?: return null
        return formatLocalMinuteStamp(millis)
    }

    /**
     * 关停倒计时弹窗的去重键：同一次关停计划内只弹一次。
     * 客户端再按 serverId 分桶存（见 `ui/UrgentNoticeDialogs.kt` 的 prefs）。
     */
    val dedupeKey: String get() = listOf(state, shutdownAt.orEmpty(), immediate.toString()).joinToString("|")

    companion object {
        const val STATE_RUNNING = "running"
        const val STATE_PENDING = "pending"
        const val STATE_CLOSED = "closed"

        private const val DAY_MILLIS = 24L * 60L * 60L * 1000L
    }
}

/** `POST/GET/DELETE /api/v1/admin/urgent-notice`（仅服主，`text` ≤ 500 字）。 */
@Serializable
data class UrgentNoticeDto(
    /** 去重键：同一条（同 id）只弹一次，服主改了内容换了 id 会重新弹。 */
    val id: String = "",
    val text: String = "",
    val createdAt: String? = null,
    /** 有效期（小时）；0 = 不自动过期，靠服主撤回。 */
    val ttlHours: Int = 0,
) {
    val isUsable: Boolean get() = id.isNotBlank() && text.isNotBlank()

    /** 实时预览 / 输入校验用：服务端上限 500 字。 */
    val length: Int get() = text.length

    companion object {
        const val MAX_TEXT_LENGTH = 500
    }
}

// ---------------------------------------------------------------------------
// 本人数据导出（备份与导出页用的元数据，不含他人消息与任何密钥）
// ---------------------------------------------------------------------------

/**
 * `GET /users/me/export` — 账号本人可带走的那部分元数据：账号信息、好友列表、
 * 已加入的房间、自己发过的动态。
 *
 * 约定（服务端实现见 /tmp/NOTES-client-export.md，缺接口时客户端按本地数据照常导出）：
 * ```json
 * { "account": {"id","nickname","createdAt"},
 *   "friends": [{"id","nickname","remark","createdAt"}],
 *   "rooms":   [{"id","name","kind","createdAt"}],
 *   "posts":   [{"id","text","createdAt","archived"}],
 *   "exportedAt": "2026-11-28T12:00:00.000Z" }
 * ```
 *
 * 解析刻意宽松：`account` 缺失时退回顶层字段，数组缺失时当作空列表，
 * 这样老服务端（返回 `{ok:true}` 或部分字段）也不会让导出流程失败。
 * 房间只保留摘要（[RoomSummary]），不需要成员表——这是备份的元数据摘要，
 * 不是会话数据本身。
 */
@Serializable
data class AccountExportDto(
    val account: UserInfo? = null,
    val friends: List<FriendDto> = emptyList(),
    val rooms: List<RoomSummary> = emptyList(),
    val posts: List<PostDto> = emptyList(),
    val exportedAt: String? = null,
) {
    /** 一方房间里的一行摘要（`GET /users/me/export` 的 `rooms[]`）。 */
    @Serializable
    data class RoomSummary(
        val id: String = "",
        val name: String = "",
        val kind: String = "",
        val createdAt: String? = null,
    )

    /** 写进备份包的一段人可读摘要（导出页只展示、不做解析）。 */
    fun summaryForBackup(): String = buildString {
        append("账号 ").append(account?.nickname.orEmpty().ifBlank { "未知" })
        account?.id?.takeIf { it.isNotBlank() }?.let { append(" (").append(it).append(')') }
        append('\n')
        append("好友 ").append(friends.size)
        friends.take(20).map { it.remark?.takeIf(String::isNotBlank) ?: it.nickname }
            .filter { it.isNotBlank() }
            .takeIf { it.isNotEmpty() }
            ?.let { append("：").append(it.joinToString("、")) }
        append('\n')
        append("房间 ").append(rooms.size)
        rooms.take(20).map { it.name }
            .filter { it.isNotBlank() }
            .takeIf { it.isNotEmpty() }
            ?.let { append("：").append(it.joinToString("、")) }
        append('\n')
        append("动态 ").append(posts.size)
        exportedAt?.takeIf { it.isNotBlank() }?.let { append('\n').append("服务器导出时间 ").append(it) }
    }
}

// ---------------------------------------------------------------------------
// 0.1.10 群扩展：群投票（线上形态）
//
// 服务端契约（0.1.10，smoke 2410 项全绿）：
//   POST   /rooms/:id/polls / GET /rooms/:id/polls?status= /
//   POST   /rooms/:id/polls/:pollId/vote {optionIds[]} / POST .../close
//
// `RoomFileItem` / `RoomFileStats` / `HighlightItem` 三个模型由界面层定义在
// `data/RoomExtrasModels.kt`；因此群文件/精华的 **解析器**（`RoomFileJson` /
// `HighlightJson`）和 `HighlightListDto` 仍留在 android 侧
// （`net/DtoJson.kt` / `net/RoomExtrasJson.kt`），只有投票的两个**线上 DTO**
// 搬进了 common。映射到界面模型仍走 `DtoJson.toRoomPoll`。
// ---------------------------------------------------------------------------

/** 投票选项（线上形态）：`{id,text,votes}`。 */
@Serializable
data class PollOptionDto(
    val id: String = "",
    val text: String = "",
    val votes: Int = 0,
)

/**
 * 一个群投票（线上形态）。
 *
 * 服务端 0.1.10 的投票是**独立资源**（`room.polls`），不是一条聊天消息：
 * 票数/结束状态只能靠 `GET /rooms/:id/polls` 或 WS `poll_updated` 刷新，
 * 绝不会从消息流里带出来。
 *
 * [myOptionIds] 兼容三种写法（`myOptionIds` / `votedOptionIds` / `myVotes`），
 * 老服务端只给其中一个也能画出「已投」标记。
 */
@Serializable
data class PollDto(
    val id: String = "",
    val question: String = "",
    val options: List<PollOptionDto> = emptyList(),
    val multiple: Boolean = false,
    val anonymous: Boolean = false,
    /** 线上键是 `createdById`（服务端 `toPublicRoomPoll`），不是 `creatorId`。 */
    @SerialName("createdById") val creatorId: String = "",
    /** 线上键是 `createdByName`。 */
    @SerialName("createdByName") val creatorName: String = "",
    val createdAt: String? = null,
    /** 线上键是 `closesAt`（ISO-8601；不限时为 null）。 */
    @SerialName("closesAt") val endsAt: String? = null,
    val closed: Boolean = false,
    /** 线上键是 `myVotes`（本账号投过的选项 id 列表）。 */
    @SerialName("myVotes") val myOptionIds: List<String> = emptyList(),
    val voterCount: Int = 0,
)

// ---------------------------------------------------------------------------
// 会话 / 错误体（桌面端从 `com.aegis.desktop.net` 搬过来的三个类）
// ---------------------------------------------------------------------------

/**
 * `POST /auth/login` / `POST /auth/register` 的 `device: {id,name}`。
 *
 * 服务端在同一个响应里回本机设备（注册时现生成、登录时就是请求里的 deviceId），
 * 桌面端据此显示「已作为 Pixel 6 登录」。Android 侧历史上没有读这个字段，
 * 所以它是**新增但全默认**的：老响应没有 `device` 时反序列化仍成功。
 */
@Serializable
data class DeviceInfo(
    val id: String = "",
    val name: String = "",
)

/**
 * 错误响应体：`{"error":{"code":"…","message":"…", …}}`
 * （服务端 `HttpError` → `sendJson` 的唯一形状）。
 *
 * `error` 里除了 `code`/`message` 还可能带 `extra`（如 426 的 `clientApiVersion` /
 * `minClientVersion` / `serverVersion`），那些键用 [kotlinx.serialization.json.Json]
 * 的 `ignoreUnknownKeys` 忽略掉，需要时再往 [ApiErrorDetail] 加字段。
 */
@Serializable
data class ApiErrorBody(
    val error: ApiErrorDetail? = null,
)

/** [ApiErrorBody] 的内层：错误码 + 人话。桌面 `ApiClient.parseError` 读这两个字段。 */
@Serializable
data class ApiErrorDetail(
    /** 机器码，如 `AUTH_FAILED` / `FORBIDDEN` / `CLIENT_UPGRADE_REQUIRED`。 */
    val code: String = "ERROR",
    /** 可直接展示的中文消息；缺省时调用方回落到 `HTTP <status>`。 */
    val message: String = "",
)
