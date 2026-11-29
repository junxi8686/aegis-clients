// ── ANDROID PLATFORM HALF of the wire DTOs (phase 2) ─────────────────────────
// `org.json` (JSONObject / JSONArray) ships with the Android framework and does
// not exist in Kotlin common, so the DTO *shapes* moved to
// `shared/src/commonMain/kotlin/com/aegis/chat/net/ApiModels.kt` while every
// parser and encoder stayed here.
//
// Naming: `DtoJson.parseX(json) → X` and `DtoJson.encodeX(value) → JSONObject`
// (the old `X.fromJson(...)` / `x.toJson()` members). Call sites were updated
// mechanically — they are all inside this package, so no `import` changed for
// them; the three files outside the package that parse DTOs
// (`data/ChatCache.kt`, `data/OutboxStore.kt`) import [DtoJson] and nothing else.
//
// Why an object instead of `fun X.Companion.fromJson(...)` extension functions:
// a companion extension looks like a drop-in (`RoomDto.fromJson(json)`), but
// callable references to it (`RoomDto::fromJson`, used in 20 places) do not
// resolve through the class name. One explicit receiver keeps call sites and
// references unambiguous, and makes the `org.json` boundary greppable:
// `grep -rn "JSONObject" shared/` must stay empty.
//
// **Pre-existing bug fixed while moving** (documented in NOTES, behaviour
// decision left to the caller): the old `AuthResult.fromJson` passed
// `lowBandwidth = …`, but `AuthResult` has never had that field — the value
// lives on `ServerInfo` / `RoomDto`, which still parse it. The argument was
// dropped instead of inventing a new DTO field.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.net

import com.aegis.chat.data.PollOption
import com.aegis.chat.data.RoomPoll
import com.aegis.chat.data.parseRoomExtrasMillis
import org.json.JSONArray
import org.json.JSONObject

// ---------------------------------------------------------------------------
// Small org.json helpers shared by the REST and WebSocket parsers.
// ---------------------------------------------------------------------------

/**
 * `org.json` 的经典坑：`optString(key)` / `optString(key, default)` 在值是
 * **JSON null** 时返回**字符串 `"null"`**（`JSONObject.NULL` 被 `String.valueOf`
 * 转成了字面量），而不是 `null`，也不会走你给的默认值。
 *
 * 结果就是名字、群名片、标题里出现正体的 `null`（用户反馈的「名字显示成 NULL」）。
 * 所以所有字符串读口都从这里过一遍：字面量 `"null"` / `"NULL"` / `"undefined"`
 * 一律当成"服务端没给"。
 */
internal fun String?.withoutJsonNull(): String? = this?.takeUnless {
    it.isEmpty() ||
        it.equals("null", ignoreCase = true) ||
        it.equals("undefined", ignoreCase = true)
}

internal fun JSONObject.optText(key: String): String? = when {
    !has(key) || isNull(key) -> null
    else -> optString(key).withoutJsonNull()
}

/** `optString(key, fallback)` 的 null 安全版：JSON null / `"null"` 都退回 [fallback]。 */
internal fun JSONObject.text(key: String, fallback: String = ""): String =
    optText(key) ?: fallback

/**
 * 名字 / id / 枚举类字段的读口：[text] + 去首尾空白 + `"null"` 过滤。
 *
 * 正文（消息内容、简介、描述）走 [text]，**不 trim**——用户消息里的缩进和空行要留着。
 */
internal fun JSONObject.nameText(key: String, fallback: String = ""): String =
    cleanDisplayText(optText(key)) ?: fallback

/**
 * 干净的展示文字：去掉首尾空白，**JSON null 字面量**、空串和纯空白都变成 null。
 *
 * 名字类字段（昵称 / 群名片 / 会话标题）在 UI 里一律先过它，谁都不用再记
 * "`optString` 可能给 `null` 字符串"这件事。
 */
fun cleanDisplayText(value: String?): String? = value?.trim()?.withoutJsonNull()

/**
 * 名字的**唯一**兜底顺序：`cardName → senderDisplayName → senderName → id 前 6 位`。
 *
 * 任何一格是 `null` / `"null"` / 空白都会被跳过，所以返回值要么是真名字、要么是
 * id 的前 6 位、要么是 null（连 id 都没有）——**永远不会是 "null"**。
 */
fun displayNameOf(
    cardName: String? = null,
    displayName: String? = null,
    name: String? = null,
    id: String? = null,
): String? {
    cleanDisplayText(cardName)?.let { return it }
    cleanDisplayText(displayName)?.let { return it }
    cleanDisplayText(name)?.let { return it }
    return cleanDisplayText(id)?.take(6)
}

/**
 * 注册顺序分配的数字 ID（后端 1.10+）。
 *
 * 旧服务器完全没有 `uid` 字段、或者给了 0/负数/非数字时一律返回 null，
 * 界面据此把与 ID 相关的整行整块隐藏（不显示占位符，也不会崩）。
 */
internal fun JSONObject.optUid(key: String = "uid"): Long? {
    if (!has(key) || isNull(key)) return null
    val value = optLong(key, 0L)
    return if (value > 0L) value else null
}

internal fun JSONArray.toJsonObjects(): List<JSONObject> {
    val result = ArrayList<JSONObject>(length())
    for (i in 0 until length()) {
        optJSONObject(i)?.let(result::add)
    }
    return result
}

/**
 * Every `JSONObject → DTO` conversion of the wire layer, plus the few encoders
 * the REST client needs to build request bodies.
 */
object DtoJson {

    // -- server / auth ------------------------------------------------------

    fun parseServerInfo(json: JSONObject): ServerInfo {
        // `features` 在线上是 JSON 数组，DTO 里也是 `List<String>`；去重/保持顺序
        // 仍在解析这一层做（`linkedSetOf` → `toList()`），赋值处不再转换。
        val features = linkedSetOf<String>()
        json.optJSONArray("features")?.let { array ->
            for (index in 0 until array.length()) {
                array.optString(index, "").takeIf { it.isNotBlank() }?.let(features::add)
            }
        }
        // `serverVersion` 是 0.1.9 的对齐字段；1.7~0.1.8 只有 `version`。
        val version = json.optText("serverVersion") ?: json.optText("version")
        return ServerInfo(
            name = json.nameText("name"),
            version = json.optText("version") ?: version,
            retentionDays = json.optInt("retentionDays", 0),
            registration = json.text("registration", "open"),
            apiVersion = json.optText("apiVersion"),
            minClientVersion = json.optText("minClientVersion"),
            features = features.toList(),
            // 服务器头像（`/server/info` 与 `admin/settings` 同源），0.1.x 之后才有。
            avatarId = json.optText("avatarId"),
            avatarUrl = json.optText("avatarUrl"),
            serverVersion = version,
            recommendedClientVersion = json.optText("recommendedClientVersion"),
            minClientApiVersion = json.optText("minClientApiVersion"),
            // 可能平铺，也可能包在 settings 里（服务端两种布局都出现过）。
            lowBandwidth = json.optBoolean(
                "lowBandwidth",
                json.optJSONObject("settings")?.optBoolean("lowBandwidth", false) ?: false,
            ),
            // 服务器可能把这两块包在 settings 里（旧版本布局），两种都认。
            lifecycle = parseLifecycle(
                json.optJSONObject("lifecycle")
                    ?: json.optJSONObject("settings")?.optJSONObject("lifecycle"),
            ),
            urgentNotice = parseUrgentNotice(
                json.optJSONObject("urgentNotice")
                    ?: json.optJSONObject("settings")?.optJSONObject("urgentNotice"),
            ),
        )
    }

    fun parseUserInfo(json: JSONObject): UserInfo = UserInfo(
        id = json.nameText("id"),
        nickname = json.nameText("nickname"),
        createdAt = json.optText("createdAt"),
        uid = json.optUid(),
    )

    fun parseVersionWarning(json: JSONObject): VersionWarning = VersionWarning(
        code = json.optString("code", "").ifBlank { json.optString("warning", "") },
        clientVersion = json.optText("clientVersion"),
        minClientVersion = json.optText("minClientVersion"),
        serverVersion = json.optText("serverVersion"),
        clientApiVersion = json.optText("clientApiVersion"),
        serverApiVersion = json.optText("serverApiVersion"),
        minClientApiVersion = json.optText("minClientApiVersion"),
    )

    /** `[{code:…}]`, `["CLIENT_TOO_OLD"]` 或缺失（老后端）都解析成列表。 */
    fun parseVersionWarnings(json: JSONObject?): List<VersionWarning> {
        val array = json?.optJSONArray("warnings") ?: return emptyList()
        val out = mutableListOf<VersionWarning>()
        for (index in 0 until array.length()) {
            val warning: VersionWarning? = when (val item = array.opt(index)) {
                is JSONObject -> parseVersionWarning(item)
                is String -> item.takeIf { it.isNotBlank() }?.let { VersionWarning(code = it) }
                else -> null
            }
            if (warning != null) out += warning
        }
        return out
    }

    fun parseAuthResult(json: JSONObject): AuthResult {
        val user = json.optJSONObject("user")
        val features = linkedSetOf<String>()
        json.optJSONArray("features")?.let { array ->
            for (index in 0 until array.length()) {
                array.optString(index, "").takeIf { it.isNotBlank() }?.let(features::add)
            }
        }
        return AuthResult(
            token = json.optString("token", ""),
            user = if (user != null) parseUserInfo(user) else UserInfo("", "", null),
            lifecycle = parseLifecycle(json.optJSONObject("lifecycle")),
            urgentNotice = parseUrgentNotice(json.optJSONObject("urgentNotice")),
            serverVersion = json.optText("serverVersion") ?: json.optText("version"),
            apiVersion = json.optText("apiVersion"),
            minClientVersion = json.optText("minClientVersion"),
            minClientApiVersion = json.optText("minClientApiVersion"),
            recommendedClientVersion = json.optText("recommendedClientVersion"),
            features = features.toList(),
            warnings = parseVersionWarnings(json),
            // 登录/注册响应里的 `device: {id,name}`（DTO 新增字段，只做映射）。
            device = json.optJSONObject("device")?.let { parseDeviceInfo(it) },
        )
    }

    // -- rooms --------------------------------------------------------------

    fun parseRoomMember(json: JSONObject): RoomMember = RoomMember(
        id = json.nameText("id", json.nameText("userId")),
        // 昵称/群名片可能显式是 JSON null（服务端 profileFieldsOf 之外的字段）：
        // 用 text() 读，绝不把字面量 "null" 当名字带进界面。
        nickname = json.nameText("nickname", json.nameText("name")),
        online = json.optBoolean("online", false),
        role = json.nameText("role", RoomMember.ROLE_MEMBER).ifBlank { RoomMember.ROLE_MEMBER },
        deleted = json.optBoolean("deleted", false),
        uid = json.optUid(),
        cardName = json.nameText("cardName", json.nameText("card_name")),
        // 服务端 `profileFieldsOf` 对 members[] 也下发头像（未设置为 null）。
        avatarId = json.optText("avatarId"),
        avatarUrl = json.optText("avatarUrl"),
    )

    fun parseRoomPermissions(json: JSONObject?): RoomPermissions? {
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

    fun encodeRoomPermissions(value: RoomPermissions): JSONObject = JSONObject()
        .put("sendMessages", value.sendMessages)
        .put("pinMessages", value.pinMessages)
        .put("inviteUsers", value.inviteUsers)
        .put("kickUsers", value.kickUsers)
        .put("changeInfo", value.changeInfo)
        .put("deleteMessages", value.deleteMessages)

    fun parseRoom(json: JSONObject): RoomDto {
        val members = mutableListOf<RoomMember>()
        val array = json.optJSONArray("members")
        if (array != null) {
            for (i in 0 until array.length()) {
                array.optJSONObject(i)?.let { members.add(parseRoomMember(it)) }
            }
        }
        return RoomDto(
            id = json.nameText("id"),
            name = json.nameText("name"),
            kind = json.nameText("kind"),
            members = members,
            createdAt = json.optText("createdAt"),
            description = json.text("description"),
            creatorId = json.nameText("creatorId"),
            role = json.nameText("role", RoomMember.ROLE_MEMBER).ifBlank { RoomMember.ROLE_MEMBER },
            defaultPermissions = parseRoomPermissions(json.optJSONObject("defaultPermissions")),
            joinApproval = json.optBoolean("joinApproval", false),
            creatorName = json.optText("creatorName"),
            creatorDeleted = json.optBoolean("creatorDeleted", false),
            // 0.1.x 双模式：缺字段（旧后端）时留空，发送侧再兜底判断。
            encryption = json.text("encryption").ifBlank {
                if (json.optBoolean("e2ee", false)) RoomDto.ENCRYPTION_E2EE else ""
            },
            // 截屏保护：null 表示后端没这个字段（不是“关”），交给本机兜底。
            screenProtected = if (json.has("screenProtected")) {
                json.optBoolean("screenProtected")
            } else {
                null
            },
            // 草稿只在本人请求时下发（服务端 `draft: {text,updatedAt}|null`）。
            draft = json.optJSONObject("draft")?.let { parseDraft(it) },
            // compact 列表：只有 memberCount，没有 members 数组。
            memberCount = if (json.has("memberCount")) json.optInt("memberCount", 0) else null,
            lowBandwidth = if (json.has("lowBandwidth")) json.optBoolean("lowBandwidth") else null,
        )
    }

    fun parseRoomSearch(json: JSONObject): RoomSearchDto = RoomSearchDto(
        id = json.nameText("id"),
        name = json.nameText("name"),
        kind = json.nameText("kind", "group").ifBlank { "group" },
        memberCount = json.optInt("memberCount", 0),
        joinApproval = json.optBoolean("joinApproval", false),
    )

    fun parseServerOwner(json: JSONObject): ServerOwnerDto = ServerOwnerDto(
        ownerId = json.nameText("ownerId"),
        ownerNickname = json.nameText("ownerNickname"),
    )

    fun parseRoomKeys(json: JSONObject): RoomKeysDto {
        val keys = linkedMapOf<String, String>()
        val objectKeys = json.optJSONObject("keys")
        if (objectKeys != null) {
            objectKeys.keys().forEach { userId ->
                val value = objectKeys.optString(userId, "")
                if (value.isNotBlank()) keys[userId] = value
            }
        }
        val byEpoch = linkedMapOf<Int, Map<String, String>>()
        val history = json.optJSONObject("keysByEpoch")
        if (history != null) {
            val epochKeys = mutableListOf<String>()
            val iterator = history.keys()
            while (iterator.hasNext()) epochKeys.add(iterator.next())
            for (rawEpoch in epochKeys) {
                val epoch = rawEpoch.toIntOrNull()
                if (epoch == null || epoch < 1) continue
                val bucket = history.optJSONObject(rawEpoch) ?: continue
                val wrapped = linkedMapOf<String, String>()
                val userIterator = bucket.keys()
                val userIds = mutableListOf<String>()
                while (userIterator.hasNext()) userIds.add(userIterator.next())
                for (userId in userIds) {
                    val value = bucket.optString(userId, "")
                    if (value.isNotBlank()) wrapped[userId] = value
                }
                if (wrapped.isNotEmpty()) byEpoch[epoch] = wrapped
            }
        }
        val epochs = mutableListOf<Int>()
        val epochArray = json.optJSONArray("keyEpochs")
        if (epochArray != null) {
            for (index in 0 until epochArray.length()) {
                val epoch = epochArray.optInt(index, 0)
                if (epoch >= 1) epochs.add(epoch)
            }
        }
        val sortedEpochs = if (epochs.isNotEmpty()) epochs.distinct().sorted() else byEpoch.keys.sorted()
        return RoomKeysDto(
            epoch = json.optInt("epoch", 0),
            keys = keys,
            keysByEpoch = byEpoch,
            keyEpochs = sortedEpochs,
            // 服务端 0.1.2+ 的席位判定：false = 席位在别的设备上（keys 恒空）。
            // 老后端没这个字段 → null，按"有钥匙就算能领"处理。
            deviceBound = if (json.has("deviceBound")) json.optBoolean("deviceBound") else null,
        )
    }

    fun parseMissingRoomKeys(json: JSONObject): MissingRoomKeysDto {
        val ids = mutableListOf<String>()
        val array = json.optJSONArray("missing")
        if (array != null) {
            for (index in 0 until array.length()) {
                val id = array.optString(index, "")
                if (id.isNotBlank()) ids.add(id)
            }
        } else {
            // 有些实现只给 missingMembers[{id,nickname}]。
            val members = json.optJSONArray("missingMembers")
            if (members != null) {
                for (index in 0 until members.length()) {
                    val id = members.optJSONObject(index)?.nameText("id").orEmpty()
                    if (id.isNotBlank()) ids.add(id)
                }
            }
        }
        return MissingRoomKeysDto(epoch = json.optInt("epoch", 0), missing = ids)
    }

    private fun parseRoomSummary(json: JSONObject): AccountExportDto.RoomSummary =
        AccountExportDto.RoomSummary(
            id = json.nameText("id"),
            name = json.nameText("name"),
            kind = json.nameText("kind"),
            createdAt = json.optText("createdAt"),
        )

    // -- messages -----------------------------------------------------------

    fun parseAttachmentEnc(json: JSONObject?): AttachmentEnc? {
        if (json == null) return null
        if (!json.has("v") || !json.has("alg") || !json.has("epoch")) return null
        return AttachmentEnc(
            version = json.optInt("v", 0),
            alg = json.optString("alg", ""),
            epoch = json.optInt("epoch", 0),
            name = json.nameText("name"),
            size = json.optLong("size", 0L),
            mime = json.text("mime"),
            durationMs = json.optLong("durationMs", 0L),
        )
    }

    fun encodeAttachmentEnc(value: AttachmentEnc): JSONObject {
        val json = JSONObject()
            .put("v", value.version)
            .put("alg", value.alg)
            .put("epoch", value.epoch)
        if (value.name.isNotBlank()) json.put("name", value.name)
        if (value.size > 0) json.put("size", value.size)
        if (value.mime.isNotBlank()) json.put("mime", value.mime)
        if (value.durationMs > 0) json.put("durationMs", value.durationMs)
        return json
    }

    fun parseMessageEnc(json: JSONObject?): MessageEnc? {
        if (json == null) return null
        if (!json.has("v") || !json.has("alg") || !json.has("epoch")) return null
        return MessageEnc(
            version = json.optInt("v", 0),
            alg = json.optString("alg", ""),
            epoch = json.optInt("epoch", 0),
            attachment = parseAttachmentEnc(json.optJSONObject("att")),
            // 0.1.2 信封：密文本体在 `enc.ct`；老消息没有它（密文在 `text`）。
            ciphertext = json.optText("ct"),
        )
    }

    fun encodeMessageEnc(value: MessageEnc): JSONObject = JSONObject()
        .put("v", value.version)
        .put("alg", value.alg)
        .put("epoch", value.epoch)
        .apply {
            value.attachment?.let { put("att", encodeAttachmentEnc(it)) }
            value.ciphertext?.takeIf { it.isNotBlank() }?.let { put("ct", it) }
        }

    fun parseMessage(json: JSONObject): MessageDto = MessageDto(
        id = json.nameText("id"),
        roomId = json.nameText("roomId"),
        seq = json.optLong("seq", 0L),
        senderId = json.nameText("senderId"),
        // 三条名字字段都过 text()：服务端对没有群名片的成员会下发
        // `senderCardName: null`，optString 会把它读成 "null" 并原样显示成气泡上的名字。
        senderName = json.nameText("senderName"),
        text = json.text("text"),
        replyToId = json.optText("replyToId"),
        forwardedFrom = json.optText("forwardedFrom"),
        pinned = json.optBoolean("pinned", false),
        editedAt = json.optText("editedAt"),
        deletedAt = json.optText("deletedAt"),
        createdAt = json.optText("createdAt"),
        clientMsgId = json.optText("clientMsgId"),
        kind = json.optText("kind"),
        attachmentId = json.optText("attachmentId"),
        enc = parseMessageEnc(json.optJSONObject("enc")),
        durationMs = json.optLong("durationMs", 0L),
        senderCardName = json.optText("senderCardName"),
        senderDisplayName = json.optText("senderDisplayName"),
        // 0.1.13 名片：老消息/老后端没有这两个字段 → null（界面按普通文本渲染）。
        cardUserId = json.optText("cardUserId"),
        cardUser = parseCardUser(json.optJSONObject("cardUser")),
    )

    /**
     * `cardUser`：名片里带着的那个人（服务端 `toCardUser`）。
     *
     * 目标注销后服务端下发的是 JSON null → 这里回 null，气泡退回文本渲染。
     * 字段全缺（老后端）也回 null：不编一个空白卡片出来。
     */
    fun parseCardUser(json: JSONObject?): CardUserDto? {
        if (json == null) return null
        val dto = CardUserDto(
            id = json.nameText("id", json.nameText("userId")),
            nickname = json.nameText("nickname", json.nameText("name")),
            uid = json.optUid(),
            avatarId = json.optText("avatarId"),
            avatarUrl = json.optText("avatarUrl"),
        )
        return if (dto.isUsable) dto else null
    }

    /**
     * [parseCardUser] 的反向：把 `cardUser` 原样写回 JSON。
     *
     * 只给本机缓存用（`data/ChatCache.kt` 存成一列），**不发回服务器**——名片由
     * 服务端按 `cardUserId` 解析，客户端不该有机会伪造别人的资料。
     * `uid` 为 null 时**不写这个键**，读回来仍然是 null（不是 0）。
     */
    fun encodeCardUser(value: CardUserDto): JSONObject = JSONObject()
        .put("id", value.id)
        .put("nickname", value.nickname)
        .apply {
            value.uid?.let { put("uid", it) }
            value.avatarId?.let { put("avatarId", it) }
            value.avatarUrl?.let { put("avatarUrl", it) }
        }

    fun parseMessagesPage(json: JSONObject): MessagesPage {
        val messages = mutableListOf<MessageDto>()
        val array = json.optJSONArray("messages")
        if (array != null) {
            for (i in 0 until array.length()) {
                array.optJSONObject(i)?.let { messages.add(parseMessage(it)) }
            }
        }
        return MessagesPage(
            messages = messages,
            lastSeq = json.optLong("lastSeq", 0L),
            // 0.1.13+ 加法字段：老服务端没有 → 0 / false（调用方按「不知道」处理）。
            firstSeq = if (json.has("firstSeq") && !json.isNull("firstSeq")) {
                json.optLong("firstSeq", 0L)
            } else {
                0L
            },
            hasMore = json.optBoolean("hasMore", false),
        )
    }

    // -- devices / posts / uploads -----------------------------------------

    fun parseUpload(json: JSONObject): UploadDto = UploadDto(
        id = json.nameText("id"),
        url = json.text("url"),
        filename = json.text("filename"),
        mime = json.text("mime"),
        size = json.optLong("size", 0L),
        createdAt = json.optText("createdAt"),
    )

    fun parsePost(json: JSONObject): PostDto = PostDto(
        id = json.nameText("id"),
        authorId = json.nameText("authorId"),
        authorName = json.nameText("authorName"),
        text = json.text("text"),
        attachmentId = json.optText("attachmentId"),
        createdAt = json.optText("createdAt"),
        archived = json.optBoolean("archived", false),
    )

    /** `{id,name}`：登录/注册响应里的 `device`（`DeviceInfo`，不是设备列表的 [DeviceDto]）。 */
    fun parseDeviceInfo(json: JSONObject): DeviceInfo = DeviceInfo(
        id = json.nameText("id"),
        name = json.nameText("name"),
    )

    fun parseDevice(json: JSONObject): DeviceDto = DeviceDto(
        id = json.nameText("id"),
        name = json.nameText("name").ifBlank { "未命名设备" },
        lastSeen = json.optText("lastSeen"),
        current = json.optBoolean("current", false),
        online = json.optBoolean("online", false),
        sessions = json.optInt("sessions", 0),
    )

    // -- device migration (0.1.6) ------------------------------------------

    fun parseMigrateBlob(json: JSONObject?): MigrateBlobInfo {
        if (json == null) return MigrateBlobInfo()
        val received = json.optLong("receivedBytes", 0L)
        return MigrateBlobInfo(
            maxBytes = json.optLong("maxBytes", 0L),
            receivedBytes = received,
            uploaded = json.optBoolean("uploaded", received > 0L),
            downloadable = json.optBoolean("downloadable", false),
        )
    }

    fun parseMigrateDevice(json: JSONObject?): MigrateDeviceDto? {
        if (json == null) return null
        val id = json.nameText("id")
        val name = json.nameText("name")
        if (id.isBlank() && name.isBlank()) return null
        return MigrateDeviceDto(
            id = id,
            name = name.ifBlank { id },
            online = json.optBoolean("online", false),
            notified = json.optBoolean("notified", false),
        )
    }

    fun parseMigrateStart(json: JSONObject): MigrateStartDto = MigrateStartDto(
        code = json.optString("code", ""),
        expiresInSeconds = json.optInt("expiresIn", MigrateStartDto.DEFAULT_EXPIRES_IN_SECONDS),
        expiresAt = json.optText("expiresAt"),
        serverTime = json.optText("serverTime"),
        device = parseMigrateDevice(json.optJSONObject("device")),
        blob = parseMigrateBlob(json.optJSONObject("blob")),
        cancelledPrevious = json.optInt("cancelledPrevious", 0),
    )

    fun parseMigrateAccept(json: JSONObject): MigrateAcceptDto = MigrateAcceptDto(
        code = json.optString("code", ""),
        status = json.optString("status", MigrateStatusDto.STATUS_ACCEPTED),
        reused = json.optBoolean("reused", false),
        acceptedAt = json.optText("acceptedAt"),
        sessionExpiresAt = json.optText("sessionExpiresAt"),
        expiresInSeconds = json.optInt("expiresIn", 0),
        oldDevice = parseMigrateDevice(json.optJSONObject("oldDevice")),
        newDevice = parseMigrateDevice(json.optJSONObject("newDevice")),
        blob = parseMigrateBlob(json.optJSONObject("blob")),
    )

    fun parseMigrateStatus(json: JSONObject): MigrateStatusDto = MigrateStatusDto(
        code = json.optString("code", ""),
        status = json.optString("status", MigrateStatusDto.STATUS_PENDING),
        role = json.optString("role", MigrateStatusDto.ROLE_OBSERVER),
        expiresAt = json.optText("expiresAt"),
        expiresInSeconds = json.optInt("expiresIn", 0),
        acceptedAt = json.optText("acceptedAt"),
        sessionExpiresAt = json.optText("sessionExpiresAt"),
        completedAt = json.optText("completedAt"),
        oldDevice = parseMigrateDevice(json.optJSONObject("oldDevice")),
        newDevice = parseMigrateDevice(json.optJSONObject("newDevice")),
        blob = parseMigrateBlob(json.optJSONObject("blob")),
    )

    fun parseMigrateComplete(json: JSONObject): MigrateCompleteDto = MigrateCompleteDto(
        status = json.optString("status", MigrateStatusDto.STATUS_COMPLETED),
        blobBytes = json.optLong("blobBytes", 0L),
        blobPurged = json.optBoolean("blobPurged", true),
    )

    fun parseMigrateCancel(json: JSONObject): MigrateCancelDto = MigrateCancelDto(
        status = json.optString("status", MigrateStatusDto.STATUS_CANCELLED),
        blobBytes = json.optLong("blobBytes", 0L),
        blobPurged = json.optBoolean("blobPurged", true),
    )

    // -- draft / receipts / admin ------------------------------------------

    fun parseDraft(json: JSONObject): DraftDto = DraftDto(
        text = json.text("text"),
        updatedAt = json.optText("updatedAt"),
    )

    fun parseReadReceipt(json: JSONObject): ReadReceiptDto = ReadReceiptDto(
        userId = json.optString("userId", ""),
        deviceId = json.optText("deviceId"),
        lastSeq = json.optLong("lastSeq", 0L),
        deviceLastSeq = json.optLong("deviceLastSeq", json.optLong("lastSeq", 0L)),
        updatedAt = json.optText("updatedAt"),
    )

    fun parseAdminSettings(json: JSONObject): AdminSettings = AdminSettings(
        name = json.nameText("name"),
        memberCap = json.optInt("memberCap", 0),
        registration = json.optString("registration", "open"),
        inviteCode = json.nameText("inviteCode"),
        retentionDays = json.optInt("retentionDays", 0),
        lowBandwidth = json.optBoolean(
            "lowBandwidth",
            json.optJSONObject("settings")?.optBoolean("lowBandwidth", false) ?: false,
        ),
    )

    fun parseAdminStats(json: JSONObject): AdminStats = AdminStats(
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
        // 0.1.9+：`bandwidth: {bytesIn, bytesOut, …}`（进程内累加，重启清零）。老后端
        // 没有这一段 → 两个 0，界面据此隐藏「带宽」行而不是显示 0 B。
        bandwidthIn = json.optJSONObject("bandwidth")?.optLong("bytesIn", 0L) ?: 0L,
        bandwidthOut = json.optJSONObject("bandwidth")?.optLong("bytesOut", 0L) ?: 0L,
    )

    // -- reads / friends / profiles ----------------------------------------

    fun parseDeviceRead(json: JSONObject): DeviceReadDto = DeviceReadDto(
        deviceId = json.nameText("deviceId"),
        lastReadSeq = json.optLong("lastReadSeq", json.optLong("lastSeq", 0L)),
        updatedAt = json.optText("updatedAt"),
    )

    fun parseReadState(json: JSONObject): ReadStateDto = ReadStateDto(
        userId = json.nameText("userId", json.nameText("id")),
        lastSeq = json.optLong("lastSeq", 0L),
        devices = json.optJSONArray("devices")?.toJsonObjects()
            ?.map { parseDeviceRead(it) }
            .orEmpty(),
    )

    fun parseFriend(json: JSONObject): FriendDto = FriendDto(
        id = json.nameText("id", json.nameText("userId")),
        nickname = json.nameText("nickname"),
        remark = json.optText("remark"),
        createdAt = json.optText("createdAt"),
        deleted = json.optBoolean("deleted", false),
        bio = json.text("bio"),
        avatarId = json.optText("avatarId"),
        avatarUrl = json.optText("avatarUrl"),
        online = json.optBoolean("online", false),
        lastSeenAt = json.optText("lastSeenAt"),
        uid = json.optUid(),
    )

    fun parseUserProfile(json: JSONObject): UserProfileDto = UserProfileDto(
        id = json.nameText("id", json.nameText("userId")),
        nickname = json.nameText("nickname", json.nameText("name")),
        deleted = json.optBoolean("deleted", false),
        createdAt = json.optText("createdAt"),
        bio = json.text("bio"),
        avatarId = json.optText("avatarId"),
        avatarUrl = json.optText("avatarUrl"),
        online = json.optBoolean("online", false),
        lastSeenAt = json.optText("lastSeenAt"),
        uid = json.optUid(),
    )

    fun parseFriendRequest(json: JSONObject, fallbackDirection: String = "in"): FriendRequestDto =
        FriendRequestDto(
            id = json.nameText("id"),
            fromId = json.nameText("fromId", json.nameText("fromUserId")),
            fromNickname = json.nameText("fromNickname", json.nameText("from")),
            toId = json.nameText("toId", json.nameText("toUserId")),
            toNickname = json.nameText("toNickname", json.nameText("to")),
            message = json.optText("message"),
            status = json.text("status", "pending").ifBlank { "pending" },
            createdAt = json.optText("createdAt"),
            direction = json.text("direction", fallbackDirection).ifBlank { fallbackDirection },
        )

    // -- invites / join requests -------------------------------------------

    fun parseInviteLink(json: JSONObject): InviteLinkDto = InviteLinkDto(
        roomId = json.nameText("roomId"),
        code = json.nameText("code"),
        url = json.text("url"),
        joinApproval = json.optBoolean("joinApproval", false),
    )

    fun parseJoinPreview(json: JSONObject): JoinPreviewDto = JoinPreviewDto(
        roomId = json.nameText("roomId"),
        name = json.nameText("name"),
        kind = json.nameText("kind"),
        description = json.text("description"),
        memberCount = json.optInt("memberCount", 0),
        joinApproval = json.optBoolean("joinApproval", false),
        alreadyMember = json.optBoolean("alreadyMember", false),
    )

    fun parseJoinRequest(json: JSONObject): JoinRequestDto = JoinRequestDto(
        id = json.nameText("id"),
        roomId = json.nameText("roomId"),
        userId = json.nameText("userId"),
        nickname = json.nameText("nickname"),
        roomName = json.nameText("roomName"),
        message = json.optText("message"),
        status = json.text("status", "pending").ifBlank { "pending" },
        createdAt = json.optText("createdAt"),
    )

    fun parseJoinResult(json: JSONObject): JoinResultDto = JoinResultDto(
        status = json.text("status"),
        room = json.optJSONObject("room")?.let { parseRoom(it) },
        request = json.optJSONObject("request")?.let { parseJoinRequest(it) },
    )

    // -- lifecycle / urgent notice -----------------------------------------

    fun parseMigrateTarget(json: JSONObject?): MigrateTargetDto? {
        if (json == null) return null
        val name = json.nameText("name")
        val url = json.text("url")
        val fingerprint = json.optText("fingerprint")
        if (name.isBlank() && url.isBlank() && fingerprint.isNullOrBlank()) return null
        return MigrateTargetDto(name = name, url = url, fingerprint = fingerprint)
    }

    fun encodeMigrateTarget(value: MigrateTargetDto): JSONObject {
        val json = JSONObject().put("name", value.name).put("url", value.url)
        if (!value.fingerprint.isNullOrBlank()) json.put("fingerprint", value.fingerprint)
        return json
    }

    fun parseLifecycle(json: JSONObject?): LifecycleDto? {
        if (json == null) return null
        val state = json.optString("state", LifecycleDto.STATE_RUNNING)
            .ifBlank { LifecycleDto.STATE_RUNNING }
        return LifecycleDto(
            state = state,
            shutdownAt = json.optText("shutdownAt"),
            immediate = json.optBoolean("immediate", false),
            note = json.text("note"),
            migrate = parseMigrateTarget(json.optJSONObject("migrate")),
            updatedAt = json.optText("updatedAt"),
            updatedBy = json.optText("updatedBy"),
        )
    }

    /**
     * 兼容两种响应形状：直接是 lifecycle 对象，或 `{ "lifecycle": {...} }`。
     * 也兼容 `{ "settings": { "lifecycle": ... } }`（旧布局）。
     */
    fun parseLifecycleResponse(json: JSONObject?): LifecycleDto? {
        if (json == null) return null
        if (json.has("state")) return parseLifecycle(json)
        return parseLifecycle(
            json.optJSONObject("lifecycle")
                ?: json.optJSONObject("settings")?.optJSONObject("lifecycle"),
        )
    }

    /** 管理页保存用：`PUT /admin/lifecycle` 的请求体。 */
    fun encodeLifecycleUpdate(value: LifecycleDto): JSONObject {
        val json = JSONObject()
            .put("state", value.state)
            .put("immediate", value.immediate)
            .put("note", value.note)
        if (value.state == LifecycleDto.STATE_PENDING && !value.shutdownAt.isNullOrBlank()) {
            json.put("shutdownAt", value.shutdownAt)
        }
        json.put("migrate", value.migrate?.let { encodeMigrateTarget(it) } ?: JSONObject.NULL)
        return json
    }

    fun parseUrgentNotice(json: JSONObject?): UrgentNoticeDto? {
        if (json == null) return null
        val text = json.text("text")
        val id = json.nameText("id")
        if (text.isBlank() && id.isBlank()) return null
        return UrgentNoticeDto(
            id = id,
            text = text,
            createdAt = json.optText("createdAt"),
            ttlHours = json.optInt("ttlHours", 0),
        )
    }

    /** 兼容 `{notice: {...}}` 与裸对象；`{}` / null = 当前没有公告。 */
    fun parseUrgentNoticeResponse(json: JSONObject?): UrgentNoticeDto? {
        if (json == null) return null
        if (json.has("id") || json.has("text")) return parseUrgentNotice(json)
        return parseUrgentNotice(json.optJSONObject("notice") ?: json.optJSONObject("urgentNotice"))
    }

    fun encodeUrgentNoticeCreate(value: UrgentNoticeDto): JSONObject {
        val json = JSONObject().put("text", value.text)
        if (value.ttlHours > 0) json.put("ttlHours", value.ttlHours)
        return json
    }

    // -- account export -----------------------------------------------------

    fun parseAccountExport(json: JSONObject): AccountExportDto {
        val accountJson = json.optJSONObject("account")
            ?: json.takeIf { it.nameText("nickname").isNotBlank() }
        return AccountExportDto(
            account = accountJson?.let { parseUserInfo(it) },
            friends = json.arrayOf("friends").map { parseFriend(it) },
            rooms = json.arrayOf("rooms").map { parseRoomSummary(it) },
            posts = json.arrayOf("posts").map { parsePost(it) },
            exportedAt = json.optText("exportedAt") ?: json.optText("generatedAt"),
        )
    }

    /** Array at [key], also looking one level into a `data` wrapper. */
    private fun JSONObject.arrayOf(key: String): List<JSONObject> =
        optJSONArray(key)?.toJsonObjects()
            ?: optJSONObject("data")?.optJSONArray(key)?.toJsonObjects()
            ?: emptyList()

    // -- polls (0.1.10) -----------------------------------------------------

    fun parsePollOption(json: JSONObject): PollOptionDto = PollOptionDto(
        // 服务端没给 id 时用下标记（见 parsePoll），界面按 id 画「已投」标记。
        id = json.nameText("id"),
        text = json.text("text"),
        votes = json.optInt("votes", 0),
    )

    fun parsePoll(json: JSONObject): PollDto {
        val options = json.optJSONArray("options")?.toJsonObjects().orEmpty()
            .mapIndexed { index, option ->
                val dto = parsePollOption(option)
                if (dto.id.isBlank()) dto.copy(id = index.toString()) else dto
            }
        val mine = json.optJSONArray("myOptionIds")
            ?: json.optJSONArray("votedOptionIds")
            ?: json.optJSONArray("myVotes")
        val myIds = ArrayList<String>(mine?.length() ?: 0)
        if (mine != null) {
            for (index in 0 until mine.length()) {
                mine.optString(index, "").takeIf { it.isNotBlank() }?.let(myIds::add)
            }
        }
        return PollDto(
            id = json.optString("id", ""),
            question = json.text("question"),
            options = options,
            multiple = json.optBoolean("multiple", false),
            anonymous = json.optBoolean("anonymous", false),
            // 0.1.10 起服务端 `toPublicRoomPoll` 给的是 createdById/createdByName，
            // 老实现读 creatorId/creatorName 会一直是空串——先读新名，老名作兜底。
            creatorId = json.optText("createdById") ?: json.optString("creatorId", ""),
            creatorName = json.optText("createdByName") ?: json.optString("creatorName", ""),
            createdAt = json.optText("createdAt"),
            endsAt = json.optText("closesAt")
                ?: json.optText("endsAt")
                ?: json.optText("endsAtMillis"),
            closed = json.optBoolean("closed", false) || json.optBoolean("ended", false),
            myOptionIds = myIds,
            voterCount = json.optInt("voterCount", 0),
        )
    }

    /**
     * 投票线上形态 → 界面模型（`com.aegis.chat.data.RoomPoll`）。
     *
     * Stays on the Android side (was `PollDto.toRoomPoll()`): `RoomPoll`,
     * `PollOption` and `parseRoomExtrasMillis` live in `data/RoomExtrasModels.kt`,
     * which is UI-layer and not shared yet — moving it would drag the whole
     * extras model set along in phase 2.
     */
    fun toRoomPoll(value: PollDto): RoomPoll {
        val mapped = value.options.mapIndexed { index, option ->
            PollOption(
                id = option.id.ifBlank { index.toString() },
                text = option.text,
                votes = option.votes,
            )
        }
        return RoomPoll(
            id = value.id,
            question = value.question,
            options = mapped,
            multiple = value.multiple,
            anonymous = value.anonymous,
            creatorId = value.creatorId,
            creatorName = value.creatorName,
            createdAtMillis = parseRoomExtrasMillis(value.createdAt),
            // 0 = 服务端没给截止时间 → null（界面显示「不限时」）。
            endsAtMillis = parseRoomExtrasMillis(value.endsAt).takeIf { it > 0L },
            closed = value.closed,
            myOptionIds = value.myOptionIds.toSet(),
            voterCount = value.voterCount,
        )
    }
}
