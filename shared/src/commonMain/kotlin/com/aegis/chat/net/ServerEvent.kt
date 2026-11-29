// ── SHARED (phase 4 / S4-3) ─────────────────────────────────────────────────
// Moved here from `android/app/.../chat/net/WsClient.kt` (byte-for-byte, plus
// the visibility note on [MigrateSignalBus.publish]) because
// `data/MigrateClient` — which now lives in `shared/` — subscribes to
// `migrate_request` / `migrate_done` / `migrate_cancelled` through it, and a
// common declaration cannot name a type that only exists in the Android module.
//
// The Android `WsClient` keeps the transport (OkHttp + `org.json`) and just
// references these declarations from the same package, so no import changed.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.net

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Typed events pushed by the server over `/ws?token=…`. */
sealed interface ServerEvent {
    /** Handshake finished. [reconnected] is true after a dropped connection. */
    data class Connected(val reconnected: Boolean) : ServerEvent

    data class Message(val message: MessageDto) : ServerEvent
    data class Edited(val message: MessageDto) : ServerEvent

    data class Deleted(
        val messageId: String,
        val roomId: String,
        val scope: String,
        val actorId: String?,
    ) : ServerEvent

    data class Pinned(val message: MessageDto, val pinned: Boolean) : ServerEvent

    /**
     * Read receipts: [userId]'s cursor advanced to [lastSeq] in [roomId].
     *
     * 0.1.5 多设备：[lastSeq] 始终是**用户级折叠值**（该账号所有设备里最远的已读位置），
     * [deviceSeq] 才是 [deviceId] 那台设备自己的位置。服务端按连接自己的 deviceId
     * 记账，客户端只拿它更新该设备的明细，不能用它回退本机的已读位置。
     */
    data class Read(
        val roomId: String,
        val userId: String,
        val lastSeq: Long,
        /** 上报这条已读的设备；旧后端不下发 → null。 */
        val deviceId: String? = null,
        /** 该设备自己的已读位置（旧后端不下发时等于 [lastSeq]）。 */
        val deviceSeq: Long = 0L,
        val updatedAt: String? = null,
    ) : ServerEvent

    /**
     * 0.1.5 草稿：同账号**其它设备**刚刚把 [roomId] 的草稿改成 [text]。
     *
     * 服务端只推给同账号的其它设备，所以收到就说明不是本机这次输入的内容；
     * [text] 为 null 表示草稿被清除（发送/手动清空）。
     */
    data class Draft(
        val roomId: String,
        val userId: String,
        val text: String?,
        val updatedAt: String?,
    ) : ServerEvent

    /** Presence: [userId] came online ([online] = true) or went offline. */
    data class Presence(val userId: String, val online: Boolean) : ServerEvent

    /** Full member list refresh for one room. */
    data class Members(val roomId: String, val members: List<RoomMember>) : ServerEvent

    data class MemberJoined(val roomId: String, val member: RoomMember) : ServerEvent

    data class MemberLeft(val roomId: String, val userId: String, val nickname: String) : ServerEvent

    /** A member's role changed (`creator`/`admin`/`member`). */
    data class MemberUpdated(
        val roomId: String,
        val userId: String,
        val role: String,
    ) : ServerEvent

    /** Room metadata/permissions/approval changed; carries the full room object. */
    data class RoomUpdated(val roomId: String, val room: RoomDto) : ServerEvent

    data class RoomDeleted(val roomId: String) : ServerEvent

    data class Error(val code: String, val message: String) : ServerEvent

    /**
     * A relayed 1:1 call signalling frame. The server forwards the caller's
     * frame type unchanged and adds [fromUserId], so `call:offer` is also what
     * the callee receives.
     */
    data class CallSignal(
        val type: String,
        val callId: String,
        val fromUserId: String,
        val toUserId: String,
        val sdp: String?,
        val candidate: IceCandidateDto?,
    ) : ServerEvent

    /** The server refused to reach the callee (offline / not allowed / blocked). */
    data class CallUnavailable(
        val callId: String,
        val toUserId: String,
        val code: String,
        val reason: String?,
    ) : ServerEvent

    /** A new friend-verification request was pushed to this (online) account. */
    data class FriendRequest(val request: FriendRequestDto) : ServerEvent

    /**
     * 私密聊天对方设备在申请补发密钥（服务端转发、**不落库**）。
     *
     * 只有「这两台设备」之间的私密聊天会产生它：
     *  - [roomId] 是那个 `encryption:"e2ee"` 的房间；
     *  - [epoch] 是对方要的那一代（0 = 「当前那一代」）；
     *  - [fromUserId] 是申请方账号；[fromNickname] 由服务端补上，方便直接取公钥。
     *
     * 收到后由 `ChatSession.onKeyRequest` 静默回应：把当前 epoch 的房间密钥按
     * 对方公钥重新包裹一次发布，「自动帮别人补发密钥」关掉时不响应。
     */
    data class KeyRequest(
        val roomId: String,
        val epoch: Int,
        val fromUserId: String,
        val fromNickname: String,
    ) : ServerEvent

    /**
     * 私密聊天：对方设备刚截了一张屏（服务端转发、**不落库**）。
     *
     * 服务端只把这一帧推给该房间的**另一名成员**，所以收到就是「对方截的」。
     * - [roomId] 那个 `encryption:"e2ee"` 的房间；
     * - [fromUserId] 截屏的一方（= 对方；服务端可能用 `userId` 下发，见 parseEvent）；
     * - [at] 截屏时刻（epoch 毫秒；旧后端不下发时为 0，去重仍用本机时钟）。
     *
     * 客户端只把它变成聊天页里的一条应用内提示（30 秒同房间去重，不弹窗）——
     * 不把「知道对方截屏」说成「已经拦住了」：Android 只有 14+ 才有官方回调。
     */
    data class ScreenCaptured(
        val roomId: String,
        val fromUserId: String,
        val at: Long,
    ) : ServerEvent

    /**
     * 私密聊天：对方把「禁止截屏与录屏」改成了 [enabled]。
     *
     * 与 [RoomDto.screenProtected] 同义。服务端权威值：客户端收到后更新该房间的
     * 状态，正在看这个私密聊天就立刻加/清 `FLAG_SECURE`（`SecureWindowEffect`）。
     * 旧后端不下发这一帧时，只靠 `room_updated` 里带的字段，行为不变。
     */
    data class ScreenProtected(
        val roomId: String,
        val enabled: Boolean,
    ) : ServerEvent

    /** An outgoing/incoming request was accepted/rejected; refresh lists at once. */
    data class FriendUpdate(val request: FriendRequestDto) : ServerEvent

    /** A pending join request for a room this account administers (1.8.0). */
    data class JoinRequestEvent(val request: JoinRequestDto) : ServerEvent

    /** Owner transfer: the server owner changed while this client is online. */
    data class ServerOwnerChanged(val ownerId: String, val ownerNickname: String) : ServerEvent

    /**
     * 禁言变更（WS `room_mute_updated`）：**整间房**的禁言快照。
     *
     * 服务端在 `PATCH /rooms/:id {muteAll}` 与
     * `POST /rooms/:id/members/:userId/mute` 成功之后广播给该房间所有在线成员。
     *
     * 为什么需要这一帧：禁言 UI 读的是 `GET /rooms` 的 `muteAll` / `members[].muteUntil`，
     * 以前只有自己发消息被 403 `MUTED` 之后客户端才去重拉——于是"管理员禁言了，
     * 被禁言的人界面不变，一发消息才突然变成禁言态"。收到这一帧就该立刻刷新输入栏
     * 与成员列表，不需要用户做任何操作。
     *
     * - [muteAll] / [muteAllUntil]：全员禁言当前值（已到期 = `false` / `null`）；
     * - [memberMutes]：仍在生效的单人禁言 `userId → untilIso`（已到期/已解除不在里面）；
     * - [mutedUserIds]：[memberMutes] 的键（给不做 map 解析的调用方）；
     * - [userId]：这次变更针对的成员（全员禁言时为 null）；
     * - [byUserId]：操作者；[action]：`mute_all` / `member_mute`。
     *
     * 旧服务端不发这一帧 → 客户端行为与以前一致（只能靠 `GET /rooms` 刷新）。
     */
    data class RoomMuteUpdated(
        val roomId: String,
        val muteAll: Boolean = false,
        val muteAllUntil: String? = null,
        val mutedUserIds: List<String> = emptyList(),
        val memberMutes: Map<String, String> = emptyMap(),
        val userId: String? = null,
        val byUserId: String? = null,
        val action: String = "mute_all",
        val updatedAt: String? = null,
    ) : ServerEvent

    /**
     * 0.1.6 换手机·旧设备被新设备接管了。
     *
     * 服务端只把这条**单播给发起迁移的那台旧设备**（按 deviceId 精确匹配），
     * 离线时直接丢掉、不落库、不重放——旧设备下次连上后用
     * `GET /devices/migrate/:code` 补状态，所以客户端两条路都要走。
     */
    data class MigrateRequest(
        val code: String,
        val newDeviceId: String,
        val newDeviceName: String,
    ) : ServerEvent

    /** 0.1.6 另一方 `complete` 了：码已失效、中转包已删除，本方可以收尾。 */
    data class MigrateDone(
        val code: String,
        val byDeviceId: String,
        val byDeviceName: String,
        val blobBytes: Long,
    ) : ServerEvent

    /** 0.1.6 另一方取消了迁移（含"旧设备被撤销"导致的服务端作废）。 */
    data class MigrateCancelled(
        val code: String,
        val byDeviceId: String,
    ) : ServerEvent

    /** The socket dropped; a reconnect is scheduled unless the flow is cancelled. */
    data class Disconnected(val reason: String?) : ServerEvent
}

/** One ICE candidate as relayed by the server (JSON shape from server/README.md). */
data class IceCandidateDto(
    val candidate: String,
    val sdpMid: String?,
    val sdpMLineIndex: Int,
)

/**
 * 迁移信令的全局总线（0.1.6）。
 *
 * 为什么要有它：迁移事件是**单播给本账号某一台设备**的，而收 WS 的地方是
 * `ChatSession`（本功能的写入范围之外，不能改）。所以 `WsClient` 解析出一条迁移
 * 事件时同时往这里投一份，迁移页/后台等待接管都能自己订阅，而不必让
 * `ChatSession` 认识迁移这个功能。
 *
 * 用 `extraBufferCapacity` 的 `MutableSharedFlow`：投递永不阻塞 WS 读线程，
 * 没有订阅者时直接丢掉（跟服务端"不落库、不重放"的语义一致——状态以
 * `GET /devices/migrate/:code` 为准）。
 *
 * S4-3：总线随 [ServerEvent] 一起搬进 `shared`，因为 `data/MigrateClient`
 * 的默认参数写的就是 `MigrateSignalBus.events`。`publish` 由 `internal` 放宽成
 * `public`：投递方 `WsClient` 在 android 模块，跨模块看不见 shared 的 `internal`。
 * 语义没变——仍然只该由 `WsClient` 在解析到迁移事件时调用。
 */
object MigrateSignalBus {

    private val _events = MutableSharedFlow<ServerEvent>(extraBufferCapacity = 32)

    /** 订阅：`migrate_request` / `migrate_done` / `migrate_cancelled`。 */
    val events: SharedFlow<ServerEvent> = _events.asSharedFlow()

    /** 只给 [WsClient] 用：解析到一条迁移事件时投一份。 */
    fun publish(event: ServerEvent) {
        _events.tryEmit(event)
    }
}
