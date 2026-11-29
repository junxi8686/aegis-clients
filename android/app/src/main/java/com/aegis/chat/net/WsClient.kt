package com.aegis.chat.net

import com.aegis.chat.data.DataSaver
import com.aegis.chat.data.NoticeHub
import com.aegis.chat.data.OfflineHub
import com.aegis.chat.data.RealtimeHub
import com.aegis.chat.data.ReconnectBackoff
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONException
import org.json.JSONObject
import kotlin.random.Random
import javax.net.ssl.SSLException

// `ServerEvent` / `IceCandidateDto` / `MigrateSignalBus` 已搬进
// `shared/.../chat/net/ServerEvent.kt`（S4-3）：`data/MigrateClient` 现在住在
// shared，它订阅的正是这三条迁移事件，所以事件类型必须跟它在一起。
// 同包，下面的解析代码一个字都不用改。

/**
 * WebSocket client for the M1 backend.
 *
 * `events()` is a cold flow: collecting it opens `ws(s)://host/ws?token=…` and
 * emits every parsed server event. On any failure it reconnects on
 * [ReconnectBackoff]'s schedule (1s → 2s → … → 60s cap, plus upward jitter).
 * Cancelling the collection closes the socket and stops the reconnect loop.
 *
 * 0.1.10 推送合并（服务端契约）：[coalesce] 为 true 时连接带 `?coalesce=1`，
 * 服务端会把 200ms/1s(低带宽 2s) /500ms(低带宽 1s) 窗口内的同类事件合并成一帧
 * `{t:"messages"|"presence"|"read", items:[…]}`；窗口里只剩 1 条时仍发单条帧。
 * 服务器开了低带宽模式后**即使连接没带 `?coalesce=1` 也会强制合并**，所以
 * [parseEvents] 无条件支持两种形态，不只是开了 [coalesce] 的连接才需要。
 */
class WsClient(
    baseUrl: String,
    private val client: OkHttpClient = ApiClient.webSocketClient(baseUrl),
    /**
     * 这条连接要不要声明合并推送（`?coalesce=1`）。
     *
     * 真正决定 URL 的是 [wantsCoalesce]：它把这里给的值和 `DataSaver.lowBandwidth`
     * 取或——服主中途打开低带宽模式时，下一次重连就会自动带上参数，不必重建 WsClient。
     */
    private val coalesce: Boolean = false,
    private val tokenProvider: () -> String?,
) {
    private val wsBaseUrl: String =
        EndpointParser.parse(baseUrl)?.wsUrl
            ?: throw IllegalArgumentException("invalid server address: $baseUrl")

    /**
     * OkHttp only parses http/https URLs, so the ws URL is converted for the
     * request builder; OkHttp upgrades it to a real WebSocket afterwards.
     */
    private val wsHttpUrl: HttpUrl = run {
        val httpized = when {
            wsBaseUrl.startsWith("wss:", ignoreCase = true) -> "https:" + wsBaseUrl.substring(4)
            wsBaseUrl.startsWith("ws:", ignoreCase = true) -> "http:" + wsBaseUrl.substring(3)
            else -> wsBaseUrl
        }
        httpized.toHttpUrl()
    }

    /** The live socket, or null while connecting/reconnecting. */
    @Volatile
    private var socket: WebSocket? = null

    /**
     * Sends one JSON frame on the current socket (thread-safe). Returns false
     * when the socket is not open, e.g. while reconnecting, so callers can show
     * a clear "信令未连接" error instead of silently dropping the frame.
     */
    fun send(json: JSONObject): Boolean = socket?.send(json.toString()) ?: false

    fun isOpen(): Boolean = socket != null

    /**
     * 现在这条连接要不要带 `?coalesce=1`。
     *
     * 构造时给的 [coalesce]，或者服务器已经开了低带宽模式（`DataSaver.lowBandwidth`
     * 来自 `/server/info`）：服务端在低带宽模式下对所有连接强制合并，这里跟着声明
     * 一次没有坏处，重连时也不会漏掉刚被打开的开关。
     */
    private fun wantsCoalesce(): Boolean = coalesce || DataSaver.lowBandwidth

    /** Closes the socket; the collector will not auto-reconnect after this. */
    fun close() {
        val current = socket
        socket = null
        current?.close(1000, null)
    }

    /**
     * 事件流。
     *
     * 合并帧一次会投递 N 条（一帧 30 条消息时就是 30 次 `trySend`），所以下游
     * 用无界缓冲而不是 `callbackFlow` 默认的 64 槽：主线程正在处理上一帧时，
     * 后面的合并帧不会被 `trySend` 静默丢掉（丢一条 = 少一条消息）。
     */
    fun events(): Flow<ServerEvent> = callbackFlow {
        var stopped = false
        var attempt = 0
        var everConnected = false
        var reconnectScheduled = false
        /** 最近一次连不上的原因（给下线弹窗用，便于用户/客服判断是网络还是鉴权）。 */
        var lastFailure: String? = null
        // Declared before use so the reconnect loop can call it; assigned below.
        var connect: () -> Unit = {}

        fun scheduleReconnect() {
            if (stopped || !isActive || reconnectScheduled) return
            // 已经判定「本机已下线」：不要再偷偷连回去（否则界面又转起「正在重连」）。
            if (OfflineHub.offline) {
                stopped = true
                return
            }
            // 重连**不是**无限的：连续失败这么多次就停下来，交给冒泡到 Activity 根的
            // 下线弹窗（用户手动「重新连接」）。以前这里「never give up」，于是被踢 /
            // 断网久了以后界面永远停在「正在重连…」。
            if (attempt >= MAX_ATTEMPTS_BEFORE_OFFLINE) {
                stopped = true
                OfflineHub.linkDown(reason = lastFailure)
                return
            }
            reconnectScheduled = true
            attempt += 1
            // One schedule for the whole app: data/ReconnectBackoff (1s → 2s → … → 60s,
            // upward jitter), the same one ConnectionService's watchdog uses. No local
            // cap here — a second "min(30_000, …)" would drift away from it again.
            val delayMs = ReconnectBackoff.delayWithJitter(attempt, Random.nextDouble())
            launch {
                delay(delayMs)
                reconnectScheduled = false
                if (!stopped && isActive) connect()
            }
        }

        /** 这个关闭码是「服务端说这个会话没了」吗（M1 约定 4001/4401，兼容 4003/4403）。 */
        fun isAuthCloseCode(code: Int): Boolean = code == 4001 || code == 4003 ||
            code == 4401 || code == 4403

        /** 握手被拒（token 无效）：OkHttp 在 onFailure 里给 response。 */
        fun isAuthHttpCode(code: Int): Boolean = code == 401 || code == 403

        connect = {
            if (!stopped && isActive && !OfflineHub.offline) {
                val token = tokenProvider()
                if (token.isNullOrBlank()) {
                    // Not logged in yet: retry later rather than hammering the server.
                    scheduleReconnect()
                } else {
                    val url = wsHttpUrl.newBuilder()
                        .addQueryParameter("token", token)
                        .apply { if (wantsCoalesce()) addQueryParameter("coalesce", "1") }
                        .build()
                    val request = Request.Builder().url(url).build()
                    socket = client.newWebSocket(request, object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            attempt = 0
                            lastFailure = null
                            socket = webSocket
                            // 连上了：上一轮的「已下线」结论作废（否则弹窗会压在能用的界面上）。
                            OfflineHub.onConnected()
                            trySend(ServerEvent.Connected(reconnected = everConnected))
                            everConnected = true
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            // 群公告板的两帧（`notice_updated` / `notice_read`）不进
                            // `ServerEvent`（它是 shared 的 sealed interface，桌面端有穷尽
                            // when），走一条 Android 侧的旁路总线。关键字判断很便宜：
                            // 普通消息帧不会多付一次 JSON 解析。
                            if (text.contains(NoticeHub.KIND_UPDATED) || text.contains(NoticeHub.KIND_READ)) {
                                NoticeHub.parse(text)?.let { signal -> NoticeHub.publish(signal) }
                            }
                            // 0.1.14：其余「服务端发了、`ServerEvent` 里没有」的帧
                            // （投票/精华/群文件/名片/群主/邀请/公告设置/服务器设置/
                            // 关停/紧急公告/私密聊天席位）走同一条旁路，见
                            // `data/RealtimeHub.kt`。判断只是一次 `contains`，普通帧
                            // 不会多付 JSON 解析；`parse` 会按 `t` 精确匹配再决定要不要发。
                            if (RealtimeHub.looksLikeSignal(text)) {
                                RealtimeHub.parse(text)?.let { signal -> RealtimeHub.publish(signal) }
                            }
                            // 0.1.10：一帧里可能有 1 条，也可能有多条（合并帧
                            // `{t:"messages", items:[…]}`）。逐条当单条帧投递，
                            // 下游（ChatSession.applyEvent）完全不用认识"合并"。
                            parseEvents(text).forEach { event ->
                                // 0.1.6：迁移信令同时进全局总线，迁移页不必依赖 ChatSession。
                                if (isMigrateSignal(event)) MigrateSignalBus.publish(event)
                                trySend(event)
                            }
                        }

                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                            // 关闭码是服务端说的「这个会话没了」：先记下来，别让
                            // 之后的 1000 把结论吞掉（order 上是 onClosing → onClosed）。
                            if (isAuthCloseCode(code)) {
                                stopped = true
                                OfflineHub.authRevoked(reason = reason.ifBlank { "会话已失效" })
                            }
                            webSocket.close(1000, null)
                        }

                        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                            if (socket === webSocket) socket = null
                            trySend(ServerEvent.Disconnected(reason.ifBlank { "连接已关闭" }))
                            if (isAuthCloseCode(code) || OfflineHub.offline) {
                                stopped = true
                                return
                            }
                            scheduleReconnect()
                        }

                        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                            if (socket === webSocket) socket = null
                            if (t is SSLException) {
                                // Pinning / hostname / self-signed verification failure:
                                // surface a concrete message before the reconnect attempt.
                                trySend(
                                    ServerEvent.Error(
                                        "CERT_PIN_MISMATCH",
                                        "服务器证书校验失败，无法建立加密连接（内置证书不匹配）",
                                    ),
                                )
                            }
                            lastFailure = t.message ?: "连接失败"
                            // 握手 401/403：token 已经被服务端作废（换了设备登录、被管理员
                            // 踢掉、token 过期）。这种重连一万次也不会成功，直接停下 +
                            // 让用户重新登录，而不是永远转「正在重连…」。
                            val httpCode = response?.code ?: 0
                            if (isAuthHttpCode(httpCode)) {
                                stopped = true
                                OfflineHub.authRevoked(reason = "服务器拒绝了这台设备的登录（HTTP $httpCode）")
                                trySend(
                                    ServerEvent.Error(
                                        "SESSION_REVOKED",
                                        "登录状态已失效，请重新登录",
                                    ),
                                )
                                trySend(ServerEvent.Disconnected("登录状态已失效"))
                                return
                            }
                            trySend(ServerEvent.Disconnected(t.message ?: "连接失败"))
                            scheduleReconnect()
                        }
                    })
                }
            }
        }

        connect()
        awaitClose {
            stopped = true
            socket?.cancel()
            socket = null
        }
    }.buffer(Channel.UNLIMITED)

    companion object {

        /**
         * 连续失败多少次就停下来、交给「已下线」弹窗。
         *
         * 6 次 ≈ 1+2+4+8+16+32 秒（[ReconnectBackoff]），也就是一分钟左右连不上；
         * 再往后重连的收益极低（多半是服务器挂了 / 网络彻底不通 / token 失效），
         * 而界面会一直停在「正在重连…」。用户手动点「重新连接」可以立刻再来一轮。
         */
        const val MAX_ATTEMPTS_BEFORE_OFFLINE = 6

        /**
         * 这条事件要不要同时投进 [MigrateSignalBus]。
         *
         * 只放行迁移三件套：其它事件已经有 `ChatSession` 的消费者，再投一份只会
         * 让迁移页在无关事件上被唤醒。
         */
        fun isMigrateSignal(event: ServerEvent): Boolean =
            event is ServerEvent.MigrateRequest ||
                event is ServerEvent.MigrateDone ||
                event is ServerEvent.MigrateCancelled
        /**
         * 解析一帧，返回它携带的**全部**事件（0…n 条）。
         *
         * 服务端 0.1.9/0.1.10 的合并帧（`?coalesce=1` 连接，或服主开了低带宽模式后
         * 对所有连接）把同一窗口里的同类事件装进一帧：
         *  - `{t:"messages", items:[<message>…]}`（200ms 窗口）；
         *  - `{t:"presence", items:[{userId,online}…]}`（1s，低带宽 2s）；
         *  - `{t:"read", items:[{roomId,userId,deviceId,lastSeq,deviceSeq,updatedAt}…]}`
         *    （500ms，低带宽 1s）。
         * 窗口里只剩 1 条时服务端仍发原来的单条帧（`{t:"message"}` / 扁平的
         * `{t:"presence",…}` / `{t:"read",…}`），所以两种形态都要认。
         *
         * 坏帧（不是 JSON）返回一条 `BAD_FRAME`，与旧的 [parseEvent] 一致。
         */
        fun parseEvents(text: String): List<ServerEvent> = try {
            val json = JSONObject(text)
            // 本客户端的帧类型统一叫 `t`；`screen_captured` 早期实现用的是 `type`，
            // 服务端原样转发时两把键都可能在，这里 `t` 优先、`type` 兜底。
            val frameType = json.optString("t").ifBlank { json.optString("type") }
            when (frameType) {
                // messages 的 items 里是完整的 message 对象（不是 `{message:{…}}`）。
                "messages" -> coalescedItems(json) { ServerEvent.Message(DtoJson.parseMessage(it)) }
                // presence / read 的单条帧把字段摊在顶层、没有 items 键 → 走单条分支。
                "presence" -> coalescedOrSingle(json, frameType) { presenceOf(it) }
                "read" -> coalescedOrSingle(json, frameType) { readOf(it) }
                else -> listOfNotNull(parseSingleFrame(json, frameType))
            }
        } catch (_: JSONException) {
            listOf(ServerEvent.Error("BAD_FRAME", "无法解析服务器事件"))
        }

        /**
         * 单条帧（0.1.9 之前的老形态，也是合并窗口里只剩 1 条时的形态）。
         * 返回 null 表示 `pong` 或不认识的帧；坏帧返回 [ServerEvent.Error]。
         */
        fun parseEvent(text: String): ServerEvent? = parseEvents(text).firstOrNull()

        /** `items` 里逐项映射成事件；缺 `items` 或空数组 → 空列表（不臆造事件）。 */
        private fun coalescedItems(
            json: JSONObject,
            map: (JSONObject) -> ServerEvent?,
        ): List<ServerEvent> {
            val items = json.optJSONArray("items") ?: return emptyList()
            val events = ArrayList<ServerEvent>(items.length())
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: continue
                map(item)?.let(events::add)
            }
            return events
        }

        /** 有 `items` 走合并分支，没有就走摊平的单条分支。 */
        private fun coalescedOrSingle(
            json: JSONObject,
            frameType: String,
            map: (JSONObject) -> ServerEvent?,
        ): List<ServerEvent> =
            if (json.optJSONArray("items") != null) {
                coalescedItems(json, map)
            } else {
                listOfNotNull(parseSingleFrame(json, frameType))
            }

        /** 合并帧与单条帧共用的 presence 读取（字段一样，只是包不包在 items 里）。 */
        private fun presenceOf(json: JSONObject): ServerEvent.Presence = ServerEvent.Presence(
            userId = json.optString("userId", ""),
            online = json.optBoolean("online", false),
        )

        /**
         * 合并帧与单条帧共用的 read 读取。
         *
         * `deviceSeq` 在合并帧里可能是 JSON `null`（服务端没下发）→ 按"旧后端不下发"
         * 处理，回落成 `lastSeq`，而不是把它当成 0 覆盖掉这台设备的已读位置。
         */
        private fun readOf(json: JSONObject): ServerEvent.Read = ServerEvent.Read(
            roomId = json.optString("roomId", ""),
            userId = json.optString("userId", ""),
            lastSeq = json.optLong("lastSeq", 0L),
            deviceId = json.optText("deviceId"),
            deviceSeq = if (json.has("deviceSeq") && !json.isNull("deviceSeq")) {
                json.optLong("deviceSeq", 0L)
            } else {
                json.optLong("lastSeq", 0L)
            },
            updatedAt = json.optText("updatedAt"),
        )

        /** 单条帧的帧体分派（原 `parseEvent` 的 when 主体，行为不变）。 */
        private fun parseSingleFrame(json: JSONObject, frameType: String): ServerEvent? =
            when (frameType) {
                "pong" -> null
                "message" -> json.optJSONObject("message")
                    ?.let { ServerEvent.Message(DtoJson.parseMessage(it)) }
                "edited" -> json.optJSONObject("message")
                    ?.let { ServerEvent.Edited(DtoJson.parseMessage(it)) }
                "deleted" -> ServerEvent.Deleted(
                    messageId = json.optString("messageId", ""),
                    roomId = json.optString("roomId", ""),
                    scope = json.optString("scope", "me"),
                    actorId = json.optText("userId") ?: json.optText("senderId"),
                )
                "pinned" -> json.optJSONObject("message")
                    ?.let { ServerEvent.Pinned(DtoJson.parseMessage(it), pinned = true) }
                "unpinned" -> json.optJSONObject("message")
                    ?.let { ServerEvent.Pinned(DtoJson.parseMessage(it), pinned = false) }
                "read" -> readOf(json)
                // 0.1.5 草稿：同账号其它设备改了草稿（`draft` 为 null = 已清除）。
                "draft" -> {
                    val draft = json.optJSONObject("draft")
                    ServerEvent.Draft(
                        roomId = json.optString("roomId", ""),
                        userId = json.optString("userId", ""),
                        text = draft?.optString("text", ""),
                        updatedAt = draft?.optText("updatedAt"),
                    )
                }
                "presence" -> presenceOf(json)
                "members" -> ServerEvent.Members(
                    roomId = json.optString("roomId", ""),
                    members = parseMemberArray(json.optJSONArray("members")),
                )
                "member_joined" -> ServerEvent.MemberJoined(
                    roomId = json.optString("roomId", ""),
                    member = parseMember(json.optJSONObject("member")),
                )
                "member_left" -> ServerEvent.MemberLeft(
                    roomId = json.optString("roomId", ""),
                    userId = json.optString("userId", json.optString("memberId", "")),
                    nickname = json.optString("nickname", ""),
                )
                "member_updated" -> ServerEvent.MemberUpdated(
                    roomId = json.optString("roomId", ""),
                    userId = json.optString("userId", ""),
                    role = json.optString("role", RoomMember.ROLE_MEMBER),
                )
                "room_updated" -> {
                    val room = json.optJSONObject("room")
                    if (room == null) null else ServerEvent.RoomUpdated(
                        roomId = json.optString("roomId", room.optString("id", "")),
                        room = DtoJson.parseRoom(room),
                    )
                }
                "room_deleted" -> ServerEvent.RoomDeleted(json.optString("roomId", ""))
                "friend_request" -> json.optJSONObject("request")
                    ?.let { ServerEvent.FriendRequest(DtoJson.parseFriendRequest(it)) }
                // 私密聊天密钥补发申请（服务端只转发给该房间的另一台设备，不落库）。
                "key_request", "key:request" -> ServerEvent.KeyRequest(
                    roomId = json.optString("roomId", json.optString("room", "")),
                    epoch = json.optInt("epoch", 0),
                    fromUserId = json.optString("fromUserId", json.optString("userId", "")),
                    fromNickname = json.optString(
                        "fromNickname",
                        json.optString("nickname", ""),
                    ),
                )
                // 私密聊天：对方截了屏（服务端只转发给该房间的另一台设备，不落库）。
                "screen_captured", "screen:captured" -> ServerEvent.ScreenCaptured(
                    roomId = json.optString("roomId", json.optString("room", "")),
                    fromUserId = json.optString("fromUserId", json.optString("userId", "")),
                    at = json.optLong("at", 0L),
                )
                // 私密聊天：对方改了「禁止截屏与录屏」。字段名与服务端 RoomDto 一致。
                "screen_protected", "screen:protected" -> ServerEvent.ScreenProtected(
                    roomId = json.optString("roomId", json.optString("room", "")),
                    enabled = json.optBoolean(
                        "enabled",
                        json.optBoolean("screenProtected", true),
                    ),
                )
                "friend_update" -> json.optJSONObject("request")
                    ?.let { ServerEvent.FriendUpdate(DtoJson.parseFriendRequest(it)) }
                "join_request" -> json.optJSONObject("request")
                    ?.let { ServerEvent.JoinRequestEvent(DtoJson.parseJoinRequest(it)) }
                "server_owner_changed" -> ServerEvent.ServerOwnerChanged(
                    ownerId = json.optString("ownerId", ""),
                    ownerNickname = json.optString("ownerNickname", ""),
                )
                // 0.1.6 换手机迁移信令：只单播给本账号的某一台设备。
                "migrate_request" -> ServerEvent.MigrateRequest(
                    code = json.optString("code", ""),
                    newDeviceId = json.optString("newDeviceId", ""),
                    newDeviceName = json.optString("newDeviceName", ""),
                )
                "migrate_done" -> ServerEvent.MigrateDone(
                    code = json.optString("code", ""),
                    byDeviceId = json.optString("byDeviceId", ""),
                    byDeviceName = json.optString("byDeviceName", ""),
                    blobBytes = json.optLong("blobBytes", 0L),
                )
                "migrate_cancelled" -> ServerEvent.MigrateCancelled(
                    code = json.optString("code", ""),
                    byDeviceId = json.optString("byDeviceId", ""),
                )
                // 禁言变更（全员/单人，含解除）：整间房的禁言快照。收到就刷新输入栏，
                // 不必等用户发一条消息被 403 MUTED 之后才去拉 `GET /rooms`。
                // `memberMutes` 是 `{userId: untilIso}`；老服务端只给 `mutedUserIds` 时
                // 也能用（到期时间交给 `GET /rooms` 补）。
                "room_mute_updated", "mute_updated" -> ServerEvent.RoomMuteUpdated(
                    roomId = json.optString("roomId", json.optString("room", "")),
                    muteAll = json.optBoolean("muteAll", false),
                    muteAllUntil = json.optText("muteAllUntil"),
                    mutedUserIds = parseStringArray(json.optJSONArray("mutedUserIds")),
                    memberMutes = parseMuteMap(json.optJSONObject("memberMutes")),
                    userId = json.optText("userId"),
                    byUserId = json.optText("byUserId"),
                    action = json.optString("action", "mute_all"),
                    updatedAt = json.optText("updatedAt"),
                )
                "call:offer", "call:answer", "call:ice", "call:hangup", "call:busy", "call:reject" ->
                    ServerEvent.CallSignal(
                        type = frameType,
                        callId = json.optString("callId", ""),
                        fromUserId = json.optString("fromUserId", ""),
                        toUserId = json.optString("toUserId", ""),
                        sdp = json.optText("sdp"),
                        candidate = json.optJSONObject("candidate")?.let { candidate ->
                            IceCandidateDto(
                                candidate = candidate.optString("candidate", ""),
                                sdpMid = candidate.optText("sdpMid"),
                                sdpMLineIndex = candidate.optInt("sdpMLineIndex", 0),
                            )
                        },
                    )
                "call:unavailable" -> ServerEvent.CallUnavailable(
                    callId = json.optString("callId", ""),
                    toUserId = json.optString("toUserId", ""),
                    code = json.optString("code", ""),
                    reason = json.optText("reason"),
                )
                "error" -> ServerEvent.Error(
                    code = json.optString("code", "ERROR"),
                    message = json.optString("message", ""),
                )
                else -> null
            }

        /** `["u_a","u_b"]` → List<String>（跳过空串，保序去重）。 */
        fun parseStringArray(array: org.json.JSONArray?): List<String> {
            if (array == null) return emptyList()
            val out = ArrayList<String>(array.length())
            for (index in 0 until array.length()) {
                // `optString` 会把 JSON `null` 变成字符串 "null"，这里一并滤掉。
                val value = array.optString(index, "").withoutJsonNull()
                if (!value.isNullOrBlank() && value !in out) out.add(value)
            }
            return out
        }

        /**
         * `{userId: untilIso}` → `Map<String, String>`（`null` / 空串的值跳过）。
         *
         * 键是 userId，值是该成员单人禁言的到期时间（ISO）；全员禁言单独在
         * `muteAll` / `muteAllUntil` 里，不出现在这张表。
         */
        fun parseMuteMap(json: JSONObject?): Map<String, String> {
            if (json == null) return emptyMap()
            val out = LinkedHashMap<String, String>()
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val value = json.text(key)
                if (key.isNotBlank() && value.isNotBlank()) out[key] = value
            }
            return out
        }

        /**
         * Members of a room from `members` / `member_joined`.
         *
         * 0.1.14：`members` 快照在旧服务端里只有 `{id, nickname}`
         * （`aegis-server` 的 `publicRoomMembers`）——没有 `role` / `cardName` /
         * `online` / 头像。整份覆盖会把「我是管理员」抹成普通成员（管理入口当场
         * 消失）、群名片清空、绿点全灭（R12/R13 的根因在客户端这一侧）。
         *
         * 这里给**帧里没有 `role` 键**的情况留一个哨兵：`role` = 空串 =「这份载荷
         * 没给角色」，由 `ChatSession.mergeMemberSnapshot` 按 id 保留旧值。
         * 真·普通成员服务端会显式给 `"member"`，不会被误判成"没给"。
         */
        fun parseMember(json: JSONObject?): RoomMember {
            if (json == null) return RoomMember("", "")
            val parsed = DtoJson.parseRoomMember(json)
            // `role` 缺失或显式 null 都算「这份载荷没给角色」。
            val roleGiven = json.has("role") && !json.isNull("role")
            return if (roleGiven) parsed else parsed.copy(role = "")
        }

        fun parseMemberArray(array: org.json.JSONArray?): List<RoomMember> {
            if (array == null) return emptyList()
            val members = ArrayList<RoomMember>(array.length())
            for (index in 0 until array.length()) {
                array.optJSONObject(index)?.let { members.add(parseMember(it)) }
            }
            return members.filter { it.id.isNotBlank() || it.nickname.isNotBlank() }
        }
    }
}
