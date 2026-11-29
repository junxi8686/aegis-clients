package com.aegis.chat.data

import com.aegis.chat.net.DtoJson
import com.aegis.chat.net.LifecycleDto
import com.aegis.chat.net.UrgentNoticeDto
import com.aegis.chat.net.optText
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.json.JSONObject

/**
 * 「服务端已经发了、客户端以前一个字都没接」的那批实时帧的旁路总线。
 *
 * 为什么不是往 `shared` 的 `ServerEvent` 里加十几个子类型：`ServerEvent` 是 shared
 * 模块的 sealed interface，桌面端 `AppState.kt` 对它写了**穷尽 when**，加成员等于顺手
 * 改掉桌面端的编译期契约（`room_mute_updated` 那次就是这么连累的）。这里照
 * [NoticeHub] 的做法开一条 Android 侧的旁路：`WsClient.onMessage` 里做一次廉价的
 * 关键字判断，命中才进来解析，解析出来的 [Signal] 投给所有订阅者。
 *
 * 分流（谁改哪份状态）：
 *  - 房间/成员层（名片、群主、邀请回执、私密聊天席位）→
 *    [`ChatSession`][com.aegis.chat.ui.ChatSession] 订阅，因为它已经是这些事实的
 *    唯一一份状态；
 *  - 宿主层（投票、精华、群文件、公告发布人、服务器设置、关停/紧急公告）→
 *    `MainActivity` 的 `ChatApp` 订阅，状态本来就在那儿。
 *
 * 两个订阅者收到的是同一批信号，各自 `when(kind)` 只认自己那几条，其余原样忽略。
 */
object RealtimeHub {

    const val KIND_HIGHLIGHT_ADDED = "highlight_added"
    const val KIND_HIGHLIGHT_REMOVED = "highlight_removed"
    const val KIND_MEMBER_CARD_UPDATED = "member_card_updated"
    const val KIND_ROOM_INVITE = "room_invite"
    const val KIND_POLL_CREATED = "poll_created"
    const val KIND_POLL_UPDATED = "poll_updated"
    const val KIND_POLL_CLOSED = "poll_closed"
    const val KIND_FILE_REMOVED = "file_removed"
    const val KIND_ROOM_OWNER_CHANGED = "room_owner_changed"
    const val KIND_ANNOUNCEMENT_SETTINGS = "announcement_settings"
    const val KIND_SERVER_SETTINGS = "server_settings"
    const val KIND_SERVER_LIFECYCLE = "server_lifecycle"
    const val KIND_URGENT_NOTICE = "urgent_notice"
    const val KIND_URGENT_NOTICE_REMOVED = "urgent_notice_removed"
    const val KIND_SECRET_SEAT_MOVED = "secret_seat_moved"
    const val KIND_HISTORY_CLEARED = "history_cleared"

    /**
     * `server_settings` 帧里的设置块（服务端 `publicSettings()`）。
     *
     * 字段一律可空：老服务端（0.1.9 之前）根本没有这一帧，而帧本身是**只增字段**的
     * 契约——缺的字段保持 JSON 缺省，宿主那边按「没给就不动」处理，不把现有界面
     * 值覆盖成空。
     */
    data class ServerSettings(
        val name: String? = null,
        val memberCap: Int? = null,
        val registration: String? = null,
        val retentionDays: Int? = null,
        val lowBandwidth: Boolean? = null,
        /** 全服公告「服主指定的发布人也能发」开关（`config.announcementAdminPost`）。 */
        val announcementAdminPost: Boolean? = null,
        val announcementRoomId: String? = null,
        val ownerId: String? = null,
        val ownerNickname: String? = null,
        /** `publicSettings()` 顺带把这两块也塞进来了（与专用帧同值）。 */
        val lifecycle: LifecycleDto? = null,
        val urgentNotice: UrgentNoticeDto? = null,
    )

    /**
     * 一帧旁路信号。
     *
     * 不复用 `ServerEvent`：这些帧大多**只有 id**（`highlight_added` 没有摘要、
     * `poll_updated` 没有「我投了谁」），下游要按自己的语义合并，塞进共享事件类型反而
     * 会诱导别人直接把帧体当成最终状态用。
     */
    data class Signal(
        /** 服务端的 `t` 原值（见上面的 `KIND_*`）。 */
        val kind: String,
        /** 帧所属房间；`server_settings` / `server_lifecycle` / `urgent_notice*` 为空。 */
        val roomId: String = "",
        // -- highlight_added / highlight_removed / file_removed -----------------
        val messageId: String = "",
        val attachmentId: String = "",
        /** 操作者（`byId` / `removedBy`）。 */
        val actorId: String = "",
        val actorName: String = "",
        val createdAt: String? = null,
        // -- highlight_added 的展示要素（0.1.13+，老服务端一个都没有 → 空串/null） ----
        /**
         * 原消息的摘要（正文前 80 字；纯附件消息是 `[图片]`/`[文件]`/`[语音]`）。
         *
         * 空串 = 老服务端没给 → 调用方必须退回「标脏 + 重拉 `/highlights`」，
         * 不能拿空串当摘要插一行（用户会看到一行空白，以为坏了）。
         */
        val excerpt: String = "",
        /** 原消息发送者（不是操作者；操作者是 [actorId]/[actorName]）。 */
        val senderId: String = "",
        val senderName: String = "",
        /** 原消息的 `kind`（image/file/voice/…；纯文本为 null）。 */
        val messageKind: String? = null,
        /** 原消息在房间里的 seq：跳到原消息 / 排序用。 */
        val seq: Long = 0L,
        // -- member_card_updated / secret_seat_moved ---------------------------
        /** 名片/席位所属的**那个成员**（私密聊天里就是我自己）。 */
        val userId: String = "",
        val nickname: String = "",
        /** 空串 = 已清除名片（服务端回 `null`），界面回落昵称。 */
        val cardName: String = "",
        val updatedBy: String = "",
        // -- room_invite --------------------------------------------------------
        val roomName: String = "",
        val inviterName: String = "",
        // -- room_owner_changed -------------------------------------------------
        val creatorId: String = "",
        val creatorName: String = "",
        val previousOwnerId: String = "",
        // -- poll_created / poll_updated / poll_closed --------------------------
        /**
         * 整张投票（服务端 `toPublicRoomPoll`）。
         *
         * 0.1.13+ 起帧是**按收件人视角**生成的：`poll.myOptionIds` 就是「我」投了哪些，
         * 配合 [viewerId] 可以直接覆盖本地卡片。老服务端的帧按「旁观者」生成
         * （`viewer = null`，`myOptionIds` 恒空、且没有 [viewerId]）——那种情况必须保留
         * 本地的 `myOptionIds`，否则会把刚打的勾抹掉。
         */
        val poll: RoomPoll? = null,
        val pollId: String = "",
        val closedById: String = "",
        /**
         * 这一帧是给哪个收件人算的（服务端 0.1.13+ 的 `viewerId`）。
         *
         * 只有等于**我自己**时，`poll` 里的 `myOptionIds` / `canClose` 才是我的视角；
         * 空串 = 老服务端（旁观者视角），下游按老逻辑处理。
         */
        val viewerId: String = "",
        // -- announcement_settings ---------------------------------------------
        val adminPost: Boolean? = null,
        val posters: List<String> = emptyList(),
        // -- server_settings ----------------------------------------------------
        val settings: ServerSettings? = null,
        // -- server_lifecycle / urgent_notice / urgent_notice_removed -----------
        val lifecycle: LifecycleDto? = null,
        val urgentNotice: UrgentNoticeDto? = null,
        val urgentNoticeId: String = "",
        // -- secret_seat_moved --------------------------------------------------
        val fromDeviceId: String = "",
        val toDeviceId: String = "",
        val at: String? = null,
    )

    /**
     * 缓冲 32 帧：这些帧都很小、也都不重放，订阅者（`ChatSession` 与 `ChatApp`）
     * 各自在主线程上处理，正常使用不会追不上。丢一帧的后果也只是「下一次轮询/进页面
     * 才更新」，不会让谁卡住。
     */
    private val _signals = MutableSharedFlow<Signal>(replay = 0, extraBufferCapacity = 32)

    val signals: SharedFlow<Signal> = _signals.asSharedFlow()

    fun publish(signal: Signal) {
        _signals.tryEmit(signal)
    }

    /** 关键字表：一次性便宜判断，命中才 `JSONObject` 解析（见 [looksLikeSignal]）。 */
    private val KEYWORDS = arrayOf(
        KIND_HIGHLIGHT_ADDED,
        KIND_HIGHLIGHT_REMOVED,
        KIND_MEMBER_CARD_UPDATED,
        KIND_ROOM_INVITE,
        KIND_POLL_CREATED,
        KIND_POLL_UPDATED,
        KIND_POLL_CLOSED,
        KIND_FILE_REMOVED,
        KIND_ROOM_OWNER_CHANGED,
        KIND_ANNOUNCEMENT_SETTINGS,
        KIND_SERVER_SETTINGS,
        KIND_SERVER_LIFECYCLE,
        // 同时覆盖 urgent_notice / urgent_notice_removed 两帧。
        "urgent_notice",
        KIND_SECRET_SEAT_MOVED,
        KIND_HISTORY_CLEARED,
    )

    /**
     * 这一帧**可能**是旁路帧吗（[com.aegis.chat.net.WsClient] 的入口判断）。
     *
     * 只是 `contains`，不做 JSON 解析：普通消息/回执帧不该为这条旁路多付一次解析。
     * 消息正文里恰好写了 "room_invite" 也没关系——[parse] 会按 `t` 精确匹配后返回 null。
     */
    fun looksLikeSignal(text: String): Boolean = KEYWORDS.any { text.contains(it) }

    /**
     * 从一帧原始 WS 文本里取出旁路信号；不是这批帧就返回 null。
     *
     * 所有字段读取都是「宽松 + 不臆造」：缺字段留默认值，`JSON null` 当没有
     * （`optString` 会把 null 变成字面量 "null"，那种脏值绝不能进界面）。
     */
    fun parse(text: String): Signal? {
        val json = try {
            JSONObject(text)
        } catch (_: Exception) {
            return null
        }
        // 本客户端的帧类型统一叫 `t`；个别老实现用 `type`（与 WsClient 一致）。
        val kind = json.optString("t").ifBlank { json.optString("type") }
        val roomId = json.optString("roomId", json.optString("room", ""))
        return when (kind) {
            KIND_HIGHLIGHT_ADDED -> Signal(
                kind = kind,
                roomId = roomId,
                messageId = json.optString("messageId", ""),
                actorId = json.optString("byId", ""),
                actorName = json.optString("byName", ""),
                createdAt = json.optText("createdAt"),
                // 0.1.13+ 加法字段：老服务端没有 → 空串 / null / 0，下游据此退回「重拉列表」。
                excerpt = json.optString("excerpt", ""),
                senderId = json.optString("senderId", ""),
                senderName = json.optString("senderName", ""),
                messageKind = json.optText("kind"),
                seq = json.optLong("seq", 0L),
            )

            KIND_HIGHLIGHT_REMOVED -> Signal(
                kind = kind,
                roomId = roomId,
                messageId = json.optString("messageId", ""),
                actorId = json.optString("byId", ""),
            )

            KIND_FILE_REMOVED -> Signal(
                kind = kind,
                roomId = roomId,
                messageId = json.optString("messageId", ""),
                attachmentId = json.optString("attachmentId", ""),
                actorId = json.optString("removedBy", ""),
                actorName = json.optString("removedByName", ""),
            )

            KIND_MEMBER_CARD_UPDATED -> Signal(
                kind = kind,
                roomId = roomId,
                userId = json.optString("userId", ""),
                nickname = json.optString("nickname", ""),
                // 服务端清除名片时给 `null` → 空串（界面回落昵称），不是字面量 "null"。
                cardName = json.optText("cardName").orEmpty(),
                updatedBy = json.optString("updatedBy", ""),
            )

            KIND_ROOM_INVITE -> Signal(
                kind = kind,
                roomId = roomId,
                roomName = json.optString("roomName", ""),
                actorId = json.optString("inviterId", ""),
                inviterName = json.optString("inviterName", ""),
            )

            KIND_ROOM_OWNER_CHANGED -> Signal(
                kind = kind,
                roomId = roomId,
                creatorId = json.optString("creatorId", ""),
                creatorName = json.optString("creatorName", ""),
                previousOwnerId = json.optString("previousOwnerId", ""),
            )

            KIND_POLL_CREATED, KIND_POLL_UPDATED, KIND_POLL_CLOSED -> Signal(
                kind = kind,
                roomId = roomId,
                pollId = json.optString("pollId", ""),
                closedById = json.optString("closedById", ""),
                // 0.1.13+：帧是按收件人视角生成的，`viewerId` 告诉下游「这份 myVotes 是谁的」。
                viewerId = json.optString("viewerId", ""),
                // 三帧都带整张投票（`poll`），换票时还带 voterCount。
                // 没有 `poll` 的坏帧不算信号（下游无从落地）。
                poll = json.optJSONObject("poll")?.let { pollOf(it) },
            ).takeIf { it.poll != null }

            KIND_ANNOUNCEMENT_SETTINGS -> Signal(
                kind = kind,
                roomId = roomId,
                adminPost = if (json.has("adminPost")) json.optBoolean("adminPost", false) else null,
                posters = json.optJSONArray("posters")?.let { parseStringArray(it) }.orEmpty(),
            )

            KIND_SERVER_SETTINGS -> Signal(
                kind = kind,
                settings = json.optJSONObject("settings")?.let { settingsOf(it) },
            ).takeIf { it.settings != null }

            KIND_SERVER_LIFECYCLE -> Signal(
                kind = kind,
                lifecycle = DtoJson.parseLifecycle(json.optJSONObject("lifecycle")),
            ).takeIf { it.lifecycle != null }

            KIND_URGENT_NOTICE -> Signal(
                kind = kind,
                urgentNotice = DtoJson.parseUrgentNotice(json.optJSONObject("urgentNotice")),
            ).takeIf { it.urgentNotice != null }

            KIND_URGENT_NOTICE_REMOVED -> Signal(
                kind = kind,
                urgentNoticeId = json.optText("id").orEmpty(),
            )

            KIND_HISTORY_CLEARED -> Signal(
                kind = kind,
                roomId = roomId,
                actorId = json.optString("byUserId", ""),
                createdAt = json.optText("at"),
            )
            KIND_SECRET_SEAT_MOVED -> Signal(
                kind = kind,
                roomId = roomId,
                userId = json.optString("userId", ""),
                fromDeviceId = json.optString("fromDeviceId", ""),
                toDeviceId = json.optString("toDeviceId", ""),
                at = json.optText("at"),
            )

            else -> null
        }
    }

    /** `publicSettings()` → [ServerSettings]（缺字段保持 null，不填假值）。 */
    private fun settingsOf(json: JSONObject): ServerSettings = ServerSettings(
        name = json.optText("name"),
        memberCap = json.optIntOrNull("memberCap"),
        registration = json.optText("registration"),
        retentionDays = json.optIntOrNull("retentionDays"),
        lowBandwidth = json.optBooleanOrNull("lowBandwidth"),
        announcementAdminPost = json.optBooleanOrNull("announcementAdminPost"),
        announcementRoomId = json.optText("announcementRoomId"),
        ownerId = json.optText("ownerId"),
        ownerNickname = json.optText("ownerNickname"),
        lifecycle = DtoJson.parseLifecycle(json.optJSONObject("lifecycle")),
        urgentNotice = DtoJson.parseUrgentNotice(json.optJSONObject("urgentNotice")),
    )

    /** 线上投票 → 界面模型（复用列表接口那套解析，两条路只有一份映射）。 */
    private fun pollOf(json: JSONObject): RoomPoll? {
        val dto = DtoJson.parsePoll(json)
        return if (dto.id.isBlank()) null else DtoJson.toRoomPoll(dto)
    }

    private fun parseStringArray(array: org.json.JSONArray): List<String> {
        val out = ArrayList<String>(array.length())
        for (index in 0 until array.length()) {
            val value = array.optString(index, "")
            // `optString` 会把 JSON null 变成 "null"：剔掉，别当成一个 userId。
            if (value.isNotBlank() && value != "null" && value !in out) out.add(value)
        }
        return out
    }

    /** 键存在且不是 JSON null 才给值（`optInt` 的默认值会把"没给"和"给了 0"混起来）。 */
    private fun JSONObject.optIntOrNull(key: String): Int? =
        if (has(key) && !isNull(key)) optInt(key, 0) else null

    private fun JSONObject.optBooleanOrNull(key: String): Boolean? =
        if (has(key) && !isNull(key)) optBoolean(key, false) else null
}
