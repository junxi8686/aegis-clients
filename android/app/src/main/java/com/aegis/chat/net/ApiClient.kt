package com.aegis.chat.net

import android.util.Base64
import com.aegis.chat.data.RoomFilePage
import com.aegis.chat.data.RoomFileStats
import com.aegis.chat.data.RoomPoll
import com.aegis.chat.log.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * Thin suspend wrapper over the M1 REST API (`<baseUrl>/api/v1`).
 *
 * Every call runs on [Dispatchers.IO]; a non-2xx answer is turned into an
 * [ApiException] carrying the backend `code`/`message` so screens can show a
 * concrete reason instead of a silent failure. [tokenProvider] is read per
 * request, so the same client keeps working after a re-login.
 */
class ApiClient(
    baseUrl: String,
    private val client: OkHttpClient = TlsPinning.restClientFor(baseUrl),
    private val tokenProvider: () -> String? = { null },
    /**
     * 0.1.9：发给服务端的客户端版本，默认取编译进来的 `versionName`
     * （`BuildConfig.VERSION_NAME`）。测试/内部调用可以覆盖它来模拟旧客户端。
     */
    private val clientVersion: String = com.aegis.chat.AppInfo.versionName,
    // S4-3：能力接口在 `shared/.../chat/net/`，方法体一行没动。默认参数值写在
    // **接口**里（Kotlin 不许 override 重复默认值），这里只在构造参数上保留
    // 默认值，所以通过 `ApiClient` 具体类型调用的老代码一个字都不用改。
) : AuthApi,
    ServerApi,
    RoomsApi,
    MessagesApi,
    MediaApi,
    SocialApi,
    AdminApi,
    E2eeApi,
    PollsApi,
    RoomFilesApi,
    HighlightsApi,
    MigrateApi {
    private val rootUrl: String = baseUrl.trim().trimEnd('/')
    private val apiRoot: String = "$rootUrl/api/v1"

    /**
     * 最近一次 REST 往返的耗时（毫秒），`null` 表示还没发过请求。
     *
     * `data/DataSaver.kt` 据此调整分页大小：>1.5s 说明链路很慢（30 条一页），
     * <300ms 说明可以一次多要点（100 条一页）。旧调用方读不到就用默认值。
     */
    @Volatile
    private var lastRttMillis: Long? = null

    fun lastRtt(): Long? = lastRttMillis

    // -- Paths without auth ---------------------------------------------------

    /** `GET /server/info` — used by the add-server screen before any login. */
    override suspend fun serverInfo(): ServerInfo =
        DtoJson.parseServerInfo(parseObject(call("GET", "/server/info", authenticated = false)))

    /**
     * `GET /server/info` with a stored validator (`If-None-Match`).
     *
     * 后端 0.1.9 给 `/server/info` 加了内容哈希 ETag，命中时回 304 空体：省掉每次
     * 启动/轮询都重传一遍 features / lifecycle / 紧急公告。304 时 [Conditional.notModified]
     * 为 true、[Conditional.value] 为 null（调用方继续用缓存的那份 `ServerInfo`）。
     */
    override suspend fun serverInfoIfChanged(etag: String?): Conditional<ServerInfo> {
        val raw = execute(
            method = "GET",
            path = "/server/info",
            authenticated = false,
            ifNoneMatch = etag,
            allowNotModified = true,
        )
        if (raw.status == HTTP_NOT_MODIFIED) return Conditional(null, etag, notModified = true)
        return Conditional(DtoJson.parseServerInfo(parseObject(raw.text)), raw.etag, notModified = false)
    }

    /** `POST /auth/register`; [publicKey] is the device's E2EE identity public keyset. */
    override suspend fun register(
        nickname: String,
        password: String,
        invite: String?,
        deviceId: String?,
        deviceName: String?,
        publicKey: String?,
        clientVersion: String,
        clientApiVersion: String,
    ): AuthResult {
        val body = JSONObject()
            .put("nickname", nickname)
            .put("password", password)
        if (!invite.isNullOrBlank()) body.put("inviteCode", invite)
        if (!deviceId.isNullOrBlank()) body.put("deviceId", deviceId)
        if (!deviceName.isNullOrBlank()) body.put("deviceName", deviceName)
        if (!publicKey.isNullOrBlank()) body.put("publicKey", publicKey)
        putClientVersion(body, clientVersion, clientApiVersion)
        return DtoJson.parseAuthResult(parseObject(call("POST", "/auth/register", body, authenticated = false)))
    }

    /**
     * `POST /auth/login`
     *
     * [identifier] (backend 1.12+, `server-uid-login`) 可以是昵称，也可以是注册
     * 顺序分配的数字 ID。传了它就走新字段 `{identifier, password}`；不传则保持
     * 旧字段 `{nickname, password}`（老服务器、以及没升级的调用方）。旧服务器
     * 不认 `identifier`，回落逻辑在调用方（[com.aegis.chat.MainActivity]）。
     *
     * `clientVersion` / `clientApiVersion`（0.1.9）：老服务器忽略这两个字段；
     * 新服务器记进会话，并在响应里回 `warnings[]`（版本不一致的提示来源）。
     */
    override suspend fun login(
        nickname: String,
        password: String,
        deviceId: String?,
        deviceName: String?,
        identifier: String?,
        clientVersion: String,
        clientApiVersion: String,
    ): AuthResult {
        val body = JSONObject()
        val trimmedIdentifier = identifier?.trim()
        if (!trimmedIdentifier.isNullOrBlank()) {
            body.put("identifier", trimmedIdentifier)
        } else {
            body.put("nickname", nickname)
        }
        body.put("password", password)
        if (!deviceId.isNullOrBlank()) body.put("deviceId", deviceId)
        if (!deviceName.isNullOrBlank()) body.put("deviceName", deviceName)
        putClientVersion(body, clientVersion, clientApiVersion)
        return DtoJson.parseAuthResult(parseObject(call("POST", "/auth/login", body, authenticated = false)))
    }

    /** 请求体里的版本字段：空串不写（老服务端把空串当“没带”）。 */
    private fun putClientVersion(body: JSONObject, clientVersion: String, clientApiVersion: String) {
        if (clientVersion.isNotBlank()) body.put("clientVersion", clientVersion)
        if (clientApiVersion.isNotBlank()) body.put("clientApiVersion", clientApiVersion)
    }

    // -- Rooms ----------------------------------------------------------------

    /** `GET /rooms` — rooms the logged-in account is a member of. */
    override suspend fun rooms(compact: Boolean): List<RoomDto> =
        parseArray(call("GET", "/rooms", query = if (compact) COMPACT_QUERY else emptyMap()))
            .toJsonObjects()
            .map(DtoJson::parseRoom)

    /**
     * `GET /rooms` with a stored validator — 304 时不重新解析列表。
     *
     * [compact] 为 true 时加 `?compact=1`（后端 0.1.9）：只回 `memberCount`、不回
     * `members`，列表页用它，进房间前再拉一次成员。省流量模式下默认用 compact。
     */
    override suspend fun roomsIfChanged(etag: String?, compact: Boolean): Conditional<List<RoomDto>> {
        val query = if (compact) COMPACT_QUERY else emptyMap()
        val raw = execute(
            method = "GET",
            path = "/rooms",
            query = query,
            ifNoneMatch = etag,
            allowNotModified = true,
        )
        if (raw.status == HTTP_NOT_MODIFIED) return Conditional(null, etag, notModified = true)
        val rooms = parseArray(raw.text).toJsonObjects().map(DtoJson::parseRoom)
        return Conditional(rooms, raw.etag, notModified = false)
    }

    /** `POST /rooms` — group/channel creation with the 1.3.0 management fields. */
    override suspend fun createRoom(
        name: String,
        kind: String,
        description: String?,
        defaultPermissions: RoomPermissions?,
        joinApproval: Boolean?,
    ): RoomDto {
        val body = JSONObject().put("name", name).put("kind", kind)
        if (!description.isNullOrBlank()) body.put("description", description.trim())
        defaultPermissions?.let { body.put("defaultPermissions", DtoJson.encodeRoomPermissions(it)) }
        joinApproval?.let { body.put("joinApproval", it) }
        return DtoJson.parseRoom(parseObject(call("POST", "/rooms", body)))
    }

    /** `PATCH /rooms/:id` — name/description/permissions/approval (creator or admin). */
    override suspend fun updateRoom(
        roomId: String,
        name: String?,
        description: String?,
        defaultPermissions: RoomPermissions?,
        joinApproval: Boolean?,
    ): RoomDto {
        val body = JSONObject()
        if (name != null) body.put("name", name.trim())
        if (description != null) body.put("description", description.trim())
        defaultPermissions?.let { body.put("defaultPermissions", DtoJson.encodeRoomPermissions(it)) }
        joinApproval?.let { body.put("joinApproval", it) }
        return DtoJson.parseRoom(parseObject(call("PATCH", "/rooms/$roomId", body)))
    }

    /** `DELETE /rooms/:id` — creator only; deletes messages and join requests. */
    override suspend fun deleteRoom(roomId: String) {
        call("DELETE", "/rooms/$roomId")
    }

    // -- Roles / invite links / join approval --------------------------------

    /** `POST /rooms/:id/members/:nickname/promote` — creator only. */
    override suspend fun promoteMember(roomId: String, nickname: String): RoomDto? =
        parseRoomOrNull(call("POST", "/rooms/$roomId/members/$nickname/promote", JSONObject()))

    /** `POST /rooms/:id/members/:nickname/demote` — creator only. */
    override suspend fun demoteMember(roomId: String, nickname: String): RoomDto? =
        parseRoomOrNull(call("POST", "/rooms/$roomId/members/$nickname/demote", JSONObject()))

    /** `POST /rooms/:id/invite-link` — generate (or reset) the shareable code. */
    override suspend fun createInviteLink(roomId: String, reset: Boolean): InviteLinkDto {
        val body = JSONObject()
        if (reset) body.put("reset", true)
        return DtoJson.parseInviteLink(parseObject(call("POST", "/rooms/$roomId/invite-link", body)))
    }

    /** `GET /join/:code` — preview a group invite link before joining. */
    override suspend fun joinPreview(code: String): JoinPreviewDto =
        DtoJson.parseJoinPreview(parseObject(call("GET", "/join/$code")))

    /** `POST /rooms/join {code}` — join now or create a pending approval request. */
    override suspend fun joinRoom(code: String): JoinResultDto =
        DtoJson.parseJoinResult(parseObject(call("POST", "/rooms/join", JSONObject().put("code", code))))

    /** `GET /rooms/search?q=` — name search for joinable groups/channels. */
    override suspend fun searchRooms(query: String): List<RoomSearchDto> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return parseArray(call("GET", "/rooms/search", query = mapOf("q" to q)))
            .toJsonObjects()
            .map(DtoJson::parseRoomSearch)
            .filter { it.id.isNotBlank() }
    }

    /** `POST /rooms/:id/join` — join/apply by room id (result of a name search). */
    override suspend fun joinRoomById(roomId: String, message: String?): JoinResultDto {
        val body = JSONObject()
        if (!message.isNullOrBlank()) body.put("message", message)
        return DtoJson.parseJoinResult(parseObject(call("POST", "/rooms/$roomId/join", body)))
    }

    /** `POST /rooms/join-request {code, message?}` — explicit approval request. */
    override suspend fun requestJoin(code: String, message: String?): JoinResultDto {
        val body = JSONObject().put("code", code)
        if (!message.isNullOrBlank()) body.put("message", message)
        return DtoJson.parseJoinResult(parseObject(call("POST", "/rooms/join-request", body)))
    }

    /** `GET /rooms/:id/join-requests?status=` — creator/admin approval queue. */
    override suspend fun joinRequests(roomId: String, status: String): List<JoinRequestDto> =
        parseArray(call("GET", "/rooms/$roomId/join-requests", query = mapOf("status" to status)))
            .toJsonObjects()
            .map(DtoJson::parseJoinRequest)

    /** `POST /rooms/:id/join-requests/:requestId/approve` */
    override suspend fun approveJoinRequest(roomId: String, requestId: String): JoinRequestDto? {
        val json = parseObject(call("POST", "/rooms/$roomId/join-requests/$requestId/approve", JSONObject()))
        return json.optJSONObject("request")?.let(DtoJson::parseJoinRequest)
            ?: if (json.has("id")) DtoJson.parseJoinRequest(json) else null
    }

    /** `POST /rooms/:id/join-requests/:requestId/reject` */
    override suspend fun rejectJoinRequest(roomId: String, requestId: String): JoinRequestDto? {
        val json = parseObject(call("POST", "/rooms/$roomId/join-requests/$requestId/reject", JSONObject()))
        return json.optJSONObject("request")?.let(DtoJson::parseJoinRequest)
            ?: if (json.has("id")) DtoJson.parseJoinRequest(json) else null
    }

    /** `POST /rooms/dm` — opens (or reuses) the 2-person DM with [nickname]. */
    override suspend fun openDirectMessage(nickname: String): RoomDto {
        val body = JSONObject().put("nickname", nickname)
        return DtoJson.parseRoom(parseObject(call("POST", "/rooms/dm", body)))
    }

    /**
     * `POST /secret-chats/:nickname` — 开一个 **私密聊天**（Telegram 式 Secret Chat）。
     *
     * 服务端约定（task-27）：只有双方已经是好友时才允许；房间 `kind:"dm"` 且
     * `encryption:"e2ee"`，只在这两台设备之间有效。已有未结束的私密聊天时后端返回同一个房间。
     */
    override suspend fun createSecretChat(nickname: String): RoomDto =
        DtoJson.parseRoom(parseObject(call("POST", "/secret-chats/" + nickname.trim())))

    /**
     * `PATCH /rooms/:id/screen-protection {screenProtected}` — 私密聊天「禁止截屏与录屏」。
     *
     * 不能借用 `PATCH /rooms/:id`：服务端对 `kind:"dm"` 直接
     * `400 INVALID_PARAMETER「私聊不支持修改房间信息」`，私密聊天必须走这个专用端点。
     * 双方成员都可以改；服务端应广播 `room_updated`，对端的
     * [RoomDto.screenProtected] 随之更新（对端界面上的开关与 FLAG_SECURE 一起变）。
     *
     * 返回服务端回显的房间；后端只回 `{screenProtected}`（没有完整房间）时返回 null，
     * 调用方按本机乐观值兜底即可。
     *
     * 参数 [screenProtected] 就是 WS `screen_protected` 帧里的 `enabled`（同一个开关，
     * 只是服务端把房间上的字段叫 `screenProtected`）。调用点见 `MainActivity`
     * 的 `setSecretChatScreenProtected`：`SecretChatScreenState.choose` 先乐观生效，
     * 这里 PATCH 成功后 `confirm` 把权威值交还服务端。
     */
    override suspend fun setScreenProtected(roomId: String, screenProtected: Boolean): RoomDto? {
        val body = JSONObject().put("screenProtected", screenProtected)
        val json = parseObject(call("PATCH", "/rooms/$roomId/screen-protection", body))
        json.optJSONObject("room")?.let { return DtoJson.parseRoom(it) }
        if (json.optString("id", "").isNotBlank()) return DtoJson.parseRoom(json)
        return null
    }

    // -- E2EE key distribution -------------------------------------------------

    /**
     * `GET /users/:nickname/publicKey` — the account's X25519 identity public
     * keyset (base64), or null when it registered before E2EE existed.
     */
    override suspend fun userPublicKey(nickname: String): String? =
        parseObject(call("GET", "/users/$nickname/publicKey")).optText("publicKey")

    /** `GET /rooms/:id/keys` — 调用者自己的包裹密钥 + 当前 epoch（含历史 epoch 映射）。 */
    override suspend fun roomKeys(roomId: String): RoomKeysDto =
        DtoJson.parseRoomKeys(parseObject(call("GET", "/rooms/$roomId/keys")))

    /**
     * `PUT /rooms/:id/keys` — publishes one wrapped room key per member for
     * [epoch]. The server merges entries for the same epoch and never decrypts.
     * Returns the room's current epoch after the update.
     */
    override suspend fun putRoomKeys(roomId: String, epoch: Int, wrapped: Map<String, String>): Int {
        val keys = JSONObject()
        wrapped.forEach { (userId, blob) -> keys.put(userId, blob) }
        val body = JSONObject().put("epoch", epoch).put("wrapped", keys)
        return parseObject(call("PUT", "/rooms/$roomId/keys", body)).optInt("epoch", epoch)
    }

    /**
     * `PUT /rooms/:id/keys` — 一次补发多个 epoch 的包裹密钥（历史 epoch 修复用）。
     *
     * 后端 ≥1.9.1 用 `{epochs:{…}}` 一次提交；老后端会 400/404，此时自动退回
     * 逐 epoch 的单条提交（低 epoch 先，保持 currentEpoch 单调推进）。
     */
    override suspend fun putRoomKeysBatch(roomId: String, byEpoch: Map<Int, Map<String, String>>): Int {
        if (byEpoch.isEmpty()) return 0
        val epochs = JSONObject()
        byEpoch.toSortedMap().forEach { (epoch, wrapped) ->
            val bucket = JSONObject()
            wrapped.forEach { (userId, blob) -> bucket.put(userId, blob) }
            epochs.put(epoch.toString(), bucket)
        }
        return try {
            val body = JSONObject().put("epochs", epochs)
            parseObject(call("PUT", "/rooms/$roomId/keys", body)).optInt("epoch", byEpoch.keys.max())
        } catch (e: ApiException) {
            if (!e.isUnsupportedEndpoint && e.httpStatus != 400) throw e
            var epoch = 0
            byEpoch.toSortedMap().forEach { (single, wrapped) ->
                epoch = putRoomKeys(roomId, single, wrapped)
            }
            epoch
        }
    }

    /**
     * `GET /rooms/:id/keys/missing[?epoch=N]` — 当前（或指定）epoch 还缺包裹
     * 密钥的成员（仅房主/管理员）。老后端没有该接口时抛出 404 [ApiException]。
     */
    override suspend fun missingRoomKeyMembers(roomId: String, epoch: Int?): MissingRoomKeysDto {
        val query = if (epoch != null) linkedMapOf("epoch" to epoch.toString()) else emptyMap()
        return DtoJson.parseMissingRoomKeys(
            parseObject(call("GET", "/rooms/$roomId/keys/missing", query = query)),
        )
    }

    /**
     * `POST /rooms/:id/keys/rebind` —— 服务端 0.1.11 新增：把私密聊天的**设备席位**
     * 显式转移给这台设备，并一次性返回本账号的**全部 epoch** 包裹密钥。
     *
     * 为什么必须有：服务端对 `PUT /rooms/:id/keys` 做设备绑定
     * （`bindSecretChatDeviceOrThrow`，见 aegis-server `src/server.mjs:2236`）——
     * 席位在旧设备上时，新设备不但 `GET /rooms/:id/keys` 拿到空视图，
     * `PUT` 还会直接 `403 E2EE_DEVICE_UNAUTHORIZED`。只靠 GET 自动接管要求
     * **旧设备当前离线**（服务端看 WS 连接数），旧手机还开着就永远轮不到新设备。
     *
     * 幂等：当前设备已是席位 → 返回完整密钥（`moved:false`）。
     * 老服务端没有这个端点 → 抛 [ApiException]（404，`isUnsupportedEndpoint`）。
     */
    suspend fun rebindRoomKeys(roomId: String): RoomKeysDto =
        DtoJson.parseRoomKeys(parseObject(call("POST", "/rooms/$roomId/keys/rebind", JSONObject())))

    /**
     * `PUT /users/me/publicKey` —— 把**本机新生成**的身份公钥发布到账号上。
     *
     * 服务端 0.1.11 还没有这个端点（只有注册时的 `POST /auth/register {publicKey}`，
     * `PATCH /users/me` 也不吃 `publicKey`），调用会抛
     * `404 NOT_FOUND 接口不存在: PUT /api/v1/users/me/publicKey`。
     * 客户端仍然按文档先试它：服务端补齐后不用再改客户端。
     */
    suspend fun publishMyPublicKey(publicKey: String) {
        call("PUT", "/users/me/publicKey", JSONObject().put("publicKey", publicKey))
    }

    // -- Messages -------------------------------------------------------------

    /** `GET /rooms/:id/messages?afterSeq=&limit=` */
    override suspend fun messages(roomId: String, afterSeq: Long, limit: Int): MessagesPage {
        val query = linkedMapOf("afterSeq" to afterSeq.toString(), "limit" to limit.toString())
        return DtoJson.parseMessagesPage(
            parseObject(call("GET", "/rooms/$roomId/messages", query = query)),
        )
    }

    /**
     * `GET /rooms/:id/messages?beforeSeq=&limit=` —— **反向**翻页（往旧）。
     *
     * 服务端 0.1.13+ 起支持 `beforeSeq`（与 `afterSeq` 对称）：返回 seq **小于**它的
     * 那一页，页内仍按 seq 升序。`beforeSeq = 0` 表示「上界不限」= **最新一页**，
     * 所以首次进房间不必再靠「跳到最后一段」（那套做法会让新会话只显示最近约 150 条）。
     *
     * 下一页的游标用返回值里的 [MessagesPage.firstSeq]；[MessagesPage.hasMore] 为 false
     * 就是翻到底了。老服务端不认这个参数（会被忽略）→ 返回的是 `afterSeq=0` 那一页
     * （最老的一页），调用方按「翻不到更旧的就收手」处理即可，不会死循环。
     */
    suspend fun messagesBefore(roomId: String, beforeSeq: Long, limit: Int): MessagesPage {
        val query = linkedMapOf("beforeSeq" to beforeSeq.toString(), "limit" to limit.toString())
        return DtoJson.parseMessagesPage(
            parseObject(call("GET", "/rooms/$roomId/messages", query = query)),
        )
    }

    /**
     * `GET /rooms/:id/messages` with a stored validator (0.1.9 省流量）。
     *
     * 304 时 [Conditional.notModified] 为 true、[Conditional.value] 为 null：调用方
     * 继续用内存里那页消息，不重新解析（历史页在滚动时会被反复请求，解析也是开销）。
     * 分页大小建议用 `DataSaver.pageSize(lastRtt())`（低带宽模式 30 / 慢网 30 / 快网 100）。
     */
    override suspend fun messagesIfChanged(
        roomId: String,
        afterSeq: Long,
        limit: Int,
        etag: String?,
    ): Conditional<MessagesPage> {
        val query = linkedMapOf("afterSeq" to afterSeq.toString(), "limit" to limit.toString())
        val raw = execute(
            method = "GET",
            path = "/rooms/$roomId/messages",
            query = query,
            ifNoneMatch = etag,
            allowNotModified = true,
        )
        if (raw.status == HTTP_NOT_MODIFIED) return Conditional(null, etag, notModified = true)
        return Conditional(DtoJson.parseMessagesPage(parseObject(raw.text)), raw.etag, notModified = false)
    }

    /** `POST /rooms/:id/messages`. [clientMsgId] makes retries idempotent. */
    override suspend fun sendMessage(
        roomId: String,
        text: String,
        clientMsgId: String,
        replyToId: String?,
        forwardedFrom: String?,
        kind: String?,
        attachmentId: String?,
        enc: MessageEnc?,
        durationMs: Long?,
    ): MessageDto {
        val body = JSONObject()
            .put("clientMsgId", clientMsgId)
        // 私密聊天是「信封模式」：服务器要求 `text` 为空、内容整段在 `enc` 里
        // （非空 text 会被 403 E2EE_REQUIRED 拒绝）。带 enc 又不带明文时干脆不发
        // `text` 字段，服务端按"纯信封消息"处理；普通聊天的 text 原样发送。
        if (enc == null || text.isNotEmpty()) body.put("text", text)
        if (replyToId != null) body.put("replyToId", replyToId)
        if (forwardedFrom != null) body.put("forwardedFrom", forwardedFrom)
        if (kind != null) body.put("kind", kind)
        if (attachmentId != null) body.put("attachmentId", attachmentId)
        if (enc != null) body.put("enc", DtoJson.encodeMessageEnc(enc))
        if (durationMs != null) body.put("durationMs", durationMs)
        return DtoJson.parseMessage(
            parseObject(call("POST", "/rooms/$roomId/messages", body)),
        )
    }

    /** `PATCH /messages/:id` — [enc] replaces the E2EE metadata when re-encrypting. */
    override suspend fun editMessage(messageId: String, text: String, enc: MessageEnc?): MessageDto {
        val body = JSONObject()
        // 与发送同一条规则：信封模式（e2ee）不写 `text`（服务器要求恒空），
        // 普通房间照常写明文。
        if (enc == null || text.isNotEmpty()) body.put("text", text)
        if (enc != null) body.put("enc", DtoJson.encodeMessageEnc(enc))
        return DtoJson.parseMessage(parseObject(call("PATCH", "/messages/$messageId", body)))
    }

    /** `DELETE /messages/:id?scope=me|all` */
    /** 清空某会话的聊天记录（服务端一起删，双方都看不到）。 */
    suspend fun clearRoomHistory(roomId: String) {
        call("DELETE", "/rooms/$roomId/messages")
    }

    override suspend fun deleteMessage(messageId: String, scope: String) {
        require(scope == "me" || scope == "all") { "scope must be me or all" }
        call("DELETE", "/messages/$messageId", query = mapOf("scope" to scope))
    }

    /** `POST /messages/:id/forward` */
    override suspend fun forwardMessage(messageId: String, roomId: String): MessageDto {
        val body = JSONObject().put("roomId", roomId)
        return DtoJson.parseMessage(parseObject(call("POST", "/messages/$messageId/forward", body)))
    }

    /** `POST /messages/:id/pin` */
    override suspend fun pinMessage(messageId: String) {
        call("POST", "/messages/$messageId/pin", JSONObject())
    }

    /** `DELETE /messages/:id/pin` */
    override suspend fun unpinMessage(messageId: String) {
        call("DELETE", "/messages/$messageId/pin")
    }

    /** `DELETE /users/me {password}` — soft-delete this account (1.6.0). */
    override suspend fun deleteAccount(password: String) {
        call("DELETE", "/users/me", JSONObject().put("password", password))
    }

    /** `POST /admin/transfer-owner {nickname}` — owner-only ownership handover. */
    override suspend fun transferServerOwner(nickname: String): ServerOwnerDto =
        DtoJson.parseServerOwner(
            parseObject(call("POST", "/admin/transfer-owner", JSONObject().put("nickname", nickname))),
        )

    /** `GET /rooms/:id/pinned` */
    override suspend fun pinnedMessages(roomId: String): List<MessageDto> =
        parseArray(call("GET", "/rooms/$roomId/pinned")).toJsonObjects().map(DtoJson::parseMessage)

    // -- Admin ----------------------------------------------------------------

    /** `GET /admin/stats` — owner only; other members get 403. */
    override suspend fun adminStats(): AdminStats =
        DtoJson.parseAdminStats(parseObject(call("GET", "/admin/stats")))

    /**
     * `GET /admin/stats?light=1` —— 轻量版（0.1.13+，owner only）。
     *
     * 只回三个数字：`users` / `onlineUsers` / `messages`（外加 `light=true`）。
     * 设置页每 15 秒拉一次就用它：完整版会采样 CPU、算内存、遍历上传目录求存储字节，
     * 高频轮询纯属浪费。老服务端不认 `?light=1` → 回完整版（字段更全，解析结果一样能用）。
     */
    suspend fun adminStatsLight(): AdminStats =
        DtoJson.parseAdminStats(parseObject(call("GET", "/admin/stats", query = mapOf("light" to "1"))))

    /** `GET /admin/settings` — owner only; other members get 403. */
    override suspend fun adminSettings(): AdminSettings =
        DtoJson.parseAdminSettings(parseObject(call("GET", "/admin/settings")))

    /**
     * `PUT /admin/settings` — partial update, owner only. Only the non-null
     * fields are sent, so a screen can save one value without racing others.
     */
    override suspend fun updateAdminSettings(
        name: String?,
        memberCap: Int?,
        registration: String?,
        inviteCode: String?,
        retentionDays: Int?,
        /** 后端 0.1.9+：低带宽模式（会话列表不带成员 / 分页变小 / 推送合并）。 */
        lowBandwidth: Boolean?,
    ): AdminSettings {
        val body = JSONObject()
        if (name != null) body.put("name", name)
        if (memberCap != null) body.put("memberCap", memberCap)
        if (registration != null) body.put("registration", registration)
        if (inviteCode != null) body.put("inviteCode", inviteCode)
        if (retentionDays != null) body.put("retentionDays", retentionDays)
        if (lowBandwidth != null) body.put("lowBandwidth", lowBandwidth)
        return DtoJson.parseAdminSettings(parseObject(call("PUT", "/admin/settings", body)))
    }

    // -- Server lifecycle / urgent notice (§1.2) ------------------------------

    /** `GET /admin/lifecycle` — owner only; other members get 403. */
    override suspend fun lifecycle(): LifecycleDto? =
        DtoJson.parseLifecycleResponse(parseObject(call("GET", "/admin/lifecycle")))

    /**
     * `PUT /admin/lifecycle` — owner only. `immediate=true` 时服务端忽略 `shutdownAt`;
     * `state=running` 走 [cancelLifecycle] 更明确。
     */
    override suspend fun updateLifecycle(
        state: String,
        shutdownAt: String?,
        immediate: Boolean,
        note: String?,
        migrate: MigrateTargetDto?,
    ): LifecycleDto? {
        val body = JSONObject()
            .put("state", state)
            .put("immediate", immediate)
            .put(
                "shutdownAt",
                if (state == LifecycleDto.STATE_PENDING && !shutdownAt.isNullOrBlank()) shutdownAt
                else JSONObject.NULL,
            )
        if (note != null) body.put("note", note)
        body.put("migrate", migrate?.let { DtoJson.encodeMigrateTarget(it) } ?: JSONObject.NULL)
        return DtoJson.parseLifecycleResponse(parseObject(call("PUT", "/admin/lifecycle", body)))
    }

    /** `POST /admin/lifecycle/cancel` — 回到 running；服务端会补一条「关停已取消」公告。 */
    override suspend fun cancelLifecycle(): LifecycleDto? =
        DtoJson.parseLifecycleResponse(parseObject(call("POST", "/admin/lifecycle/cancel")))

    /** `GET /admin/urgent-notice` — 当前有效的全服紧急公告，没有就 null。 */
    override suspend fun urgentNotice(): UrgentNoticeDto? =
        DtoJson.parseUrgentNoticeResponse(parseObject(call("GET", "/admin/urgent-notice")))

    /** `POST /admin/urgent-notice {text, ttlHours?}` — 服务端上限 500 字，这里先截断。 */
    override suspend fun publishUrgentNotice(text: String, ttlHours: Int?): UrgentNoticeDto? {
        val body = JSONObject().put("text", text.take(UrgentNoticeDto.MAX_TEXT_LENGTH))
        if (ttlHours != null && ttlHours > 0) body.put("ttlHours", ttlHours)
        return DtoJson.parseUrgentNoticeResponse(parseObject(call("POST", "/admin/urgent-notice", body)))
    }

    /** `DELETE /admin/urgent-notice` — 撤回（幂等：本来就没有也算成功）。 */
    override suspend fun withdrawUrgentNotice() {
        call("DELETE", "/admin/urgent-notice")
    }

    // -- Uploads --------------------------------------------------------------

    /**
     * `POST /uploads` — the bytes are base64 encoded inside a JSON envelope
     * (that is the backend contract); the response id is stored in an
     * attachment message/post and the bytes are fetched back with
     * [downloadUpload].
     *
     * The body is streamed (see [ProgressUploadBody]) instead of being built as
     * one giant JSON string, and [onProgress] receives the real 0..1 fraction of
     * plaintext bytes written to the socket. It is invoked on the IO thread.
     */
    override suspend fun upload(
        filename: String,
        mime: String,
        bytes: ByteArray,
        onProgress: ((Float) -> Unit)?,
    ): UploadDto = withContext(Dispatchers.IO) {
        if (bytes.isEmpty()) throw ApiException("INVALID_PARAMETER", "不能上传空文件")
        var attempt = 0
        var lastError: ApiException? = null
        while (attempt < UPLOAD_ATTEMPTS) {
            attempt += 1
            try {
                val builder = Request.Builder()
                    .url(buildUrl("/uploads", emptyMap()))
                    .header("Accept", "application/json")
                    .post(ProgressUploadBody(filename, mime, bytes, onProgress))
                tokenProvider()?.takeIf { it.isNotBlank() }?.let {
                    builder.header("Authorization", "Bearer $it")
                }
                val started = System.currentTimeMillis()
                return@withContext client.newCall(builder.build()).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val error = parseError(
                            response.code,
                            text,
                            retryAfterSeconds = response.header("Retry-After")?.toIntOrNull() ?: 0,
                        )
                        AppLog.network("POST", "/uploads", response.code, System.currentTimeMillis() - started)
                        throw error
                    }
                    AppLog.network("POST", "/uploads", response.code, System.currentTimeMillis() - started)
                    DtoJson.parseUpload(parseObject(text))
                }
            } catch (e: ApiException) {
                lastError = e
                val retryable = e.isTransport || e.httpStatus == 429 || e.httpStatus in 500..599
                if (!retryable || attempt >= UPLOAD_ATTEMPTS) throw e
                backoff(attempt, e.retryAfterSeconds)
                onProgress?.invoke(0f)
            } catch (e: SocketTimeoutException) {
                lastError = ApiException.timeout(e)
                if (attempt >= UPLOAD_ATTEMPTS) throw lastError!!
                backoff(attempt, 0)
            } catch (e: IOException) {
                lastError = ApiException.network(e)
                if (attempt >= UPLOAD_ATTEMPTS) throw lastError!!
                backoff(attempt, 0)
            }
        }
        throw lastError ?: ApiException("NETWORK", "上传失败，请重试")
    }

    /** Retry-After wins when present; otherwise 1s, 2s exponential backoff (max 10s). */
    private fun backoff(attempt: Int, retryAfterSeconds: Int) {
        val delayMs = if (retryAfterSeconds > 0) {
            retryAfterSeconds * 1_000L
        } else {
            attempt * 1_000L
        }.coerceIn(0L, 10_000L)
        AppLog.event("UPLOAD", "retry #$attempt after ${delayMs}ms")
        runCatching { Thread.sleep(delayMs) }
    }

    /**
     * `GET /uploads/:id` — raw bytes. The endpoint requires the same
     * `Authorization` header as every other call, so the browser cannot be
     * handed a URL directly: the client downloads and decodes the image itself.
     */
    override suspend fun downloadUpload(uploadId: String): ByteArray = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url(buildUrl("/uploads/$uploadId", emptyMap()))
            .header("Accept", "image/*,application/octet-stream")
        tokenProvider()?.takeIf { it.isNotBlank() }?.let {
            builder.header("Authorization", "Bearer $it")
        }
        try {
            client.newCall(builder.get().build()).execute().use { response ->
                val body = response.body
                if (!response.isSuccessful) throw parseError(response.code, body?.string().orEmpty())
                if (body == null) throw ApiException("BAD_RESPONSE", "服务器返回了空附件")
                if (body.contentLength() > MAX_DOWNLOAD_BYTES) {
                    throw ApiException("FILE_TOO_LARGE", "附件太大，暂时无法在聊天里预览", 413)
                }
                body.bytes()
            }
        } catch (e: ApiException) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw ApiException.timeout(e)
        } catch (e: IOException) {
            throw ApiException.network(e)
        }
    }

    // -- Posts (server-wide timeline) -----------------------------------------

    /** `GET /posts?limit=` — newest first, all server members can read it. */
    override suspend fun posts(limit: Int): List<PostDto> =
        parseArray(call("GET", "/posts", query = mapOf("limit" to limit.toString())))
            .toJsonObjects()
            .map(DtoJson::parsePost)

    /** `POST /posts` — text and/or one uploaded attachment. */
    override suspend fun createPost(text: String, attachmentId: String?): PostDto {
        val body = JSONObject().put("text", text)
        if (attachmentId != null) body.put("attachmentId", attachmentId)
        return DtoJson.parsePost(parseObject(call("POST", "/posts", body)))
    }

    /** `PATCH /posts/:id` — author only; partial text / archived update. */
    override suspend fun updatePost(postId: String, text: String?, archived: Boolean?): PostDto {
        val body = JSONObject()
        if (text != null) body.put("text", text)
        if (archived != null) body.put("archived", archived)
        return DtoJson.parsePost(parseObject(call("PATCH", "/posts/$postId", body)))
    }

    /** `DELETE /posts/:id` — author only (physical delete). */
    override suspend fun deletePost(postId: String) {
        call("DELETE", "/posts/$postId")
    }

    // -- Devices --------------------------------------------------------------

    /** `GET /devices` — every device of the current account, `current` flagged. */
    override suspend fun devices(): List<DeviceDto> =
        parseArray(call("GET", "/devices")).toJsonObjects().map(DtoJson::parseDevice)

    /**
     * `GET /users/me/export` — 本人可带走的元数据（账号、好友、房间、动态）。
     *
     * 只返回调用者自己的东西：不含他人的消息，也不含任何密钥。服务端这条路由
     * 由服务端代理实现；服务器还没上线时这里会抛 404 `NOT_FOUND`，调用方
     * （设置 → 备份与导出）按“只有本地数据”继续导出，不阻塞整个流程。
     */
    override suspend fun myExport(): AccountExportDto =
        DtoJson.parseAccountExport(parseObject(call("GET", "/users/me/export")))

    /** `DELETE /devices/:id` — revoking the current device logs this token out. */
    override suspend fun revokeDevice(deviceId: String) {
        call("DELETE", "/devices/$deviceId")
    }

    /** `DELETE /devices?scope=others` — log every other device out. */
    override suspend fun revokeOtherDevices() {
        call("DELETE", "/devices", query = mapOf("scope" to "others"))
    }

    // -- 换手机迁移（0.1.6，服务端只做信令 + 不透明字节中转） ------------------

    /**
     * `POST /devices/migrate/start` — 旧设备生成 8 位一次性码（默认 5 分钟）。
     *
     * 同一台旧设备重新生成会把上一个还没被接管的码作废（`cancelledPrevious`），
     * 所以"重新生成"天然安全，不会留下一张还能用的旧二维码。
     */
    override suspend fun migrateStart(): MigrateStartDto =
        DtoJson.parseMigrateStart(parseObject(call("POST", "/devices/migrate/start", JSONObject())))

    /**
     * `POST /devices/migrate/accept {code}` — 新设备接管。
     *
     * 同一台新设备重复调用是幂等的（`reused:true`），另一台抢 → 409
     * `MIGRATE_CODE_USED`，发起迁移的旧设备自己调 → 400 `MIGRATE_SAME_DEVICE`。
     * 接管成功时服务端给旧设备推 WS `migrate_request`。
     */
    override suspend fun migrateAccept(code: String): MigrateAcceptDto = DtoJson.parseMigrateAccept(
        parseObject(call("POST", "/devices/migrate/accept", JSONObject().put("code", code))),
    )

    /**
     * `GET /devices/migrate/:code` — 补状态（WS 事件不落库、不重放）。
     *
     * 旧设备离线错过 `migrate_request` 后靠它发现"已经被接管"，再开始打包上传。
     */
    override suspend fun migrateStatus(code: String): MigrateStatusDto =
        DtoJson.parseMigrateStatus(parseObject(call("GET", "/devices/migrate/$code")))

    /** `POST /devices/migrate/complete {code}` — 码失效、中转包立即删除。 */
    override suspend fun migrateComplete(code: String): MigrateCompleteDto =
        DtoJson.parseMigrateComplete(
            parseObject(call("POST", "/devices/migrate/complete", JSONObject().put("code", code))),
        )

    /** `DELETE /devices/migrate/:code` — 取消，给另一台设备推 `migrate_cancelled`。 */
    override suspend fun migrateCancel(code: String): MigrateCancelDto =
        DtoJson.parseMigrateCancel(parseObject(call("DELETE", "/devices/migrate/$code")))

    /**
     * `HEAD /devices/migrate/:code/blob` — 服务端已收字节（`X-Migrate-Received-Bytes`）。
     *
     * 续传的唯一依据：中断/暂停/进程被杀之后，先 HEAD 拿到 [MigrateBlobInfo.receivedBytes]
     * 再从那一位继续 PUT，不重传已经收下的部分。
     */
    override suspend fun migrateBlobHead(code: String): MigrateBlobInfo {
        val answer = rawExchange(method = "HEAD", path = "/devices/migrate/$code/blob")
        // HEAD 没有 body：字节数在自定义头里，`Content-Length` 同值（老代理可能吞掉自定义头）。
        val received = answer.header(X_MIGRATE_RECEIVED_BYTES)?.toLongOrNull()
            ?: answer.header("content-length")?.toLongOrNull()
            ?: 0L
        return MigrateBlobInfo(
            maxBytes = answer.header(X_MIGRATE_MAX_BYTES)?.toLongOrNull() ?: 0L,
            receivedBytes = received,
            uploaded = received > 0L,
            downloadable = answer.header("x-migrate-status") == MigrateStatusDto.STATUS_ACCEPTED,
        )
    }

    /**
     * `PUT /devices/migrate/:code/blob?offset=N` — 上传一块（`application/octet-stream`）。
     *
     * [offset] 语义跟服务端一致：
     *  - `null` = 不带 offset 参数，交给服务端「从已收字节继续」；
     *  - `0L` = 丢弃已收字节重传；
     *  - 其它值必须**正好等于**服务端已收字节，否则 409 `MIGRATE_BLOB_OFFSET_MISMATCH`。
     *
     * [onProgress] 收到的是「这块 + 之前的偏移」后的全局已写字节数，回调在 OkHttp 写线程上。
     */
    override suspend fun migrateUploadBlob(
        code: String,
        offset: Long?,
        bytes: ByteArray,
        onProgress: ((Long, Long) -> Unit)?,
    ): MigrateBlobInfo {
        if (bytes.isEmpty()) throw ApiException("INVALID_PARAMETER", "不能上传空的分块")
        val query = if (offset == null) emptyMap() else mapOf("offset" to offset.toString())
        val answer = rawExchange(
            method = "PUT",
            path = "/devices/migrate/$code/blob",
            query = query,
            body = MigrateChunkBody(bytes, offset ?: 0L, onProgress),
            headers = mapOf("Accept" to "application/json"),
        )
        val json = parseObject(answer.text)
        return MigrateBlobInfo(
            maxBytes = json.optLong("maxBytes", 0L),
            receivedBytes = json.optLong("receivedBytes", 0L),
            uploaded = json.optBoolean(
                "uploaded",
                json.optLong("receivedBytes", 0L) > 0L,
            ),
            downloadable = false,
        )
    }

    /**
     * `GET /devices/migrate/:code/blob` — 把中转包拉到 [target]，支持 `Range` 续传。
     *
     * 返回文件最终的字节数。[resumeFrom] 是本地已下载的长度：>0 时带
     * `Range: bytes=<resumeFrom>-`，服务端回 206 就从那里接着写；如果代理忽略了
     * Range 回了 200，则把文件截断重写（宁可重下一次，也不拼出错位的包）。
     */
    override suspend fun migrateDownloadBlob(
        code: String,
        resumeFrom: Long,
        target: java.io.File,
        onProgress: ((Long, Long) -> Unit)?,
    ): Long = try {
        downloadBlobOnce(code, resumeFrom, target, onProgress)
    } catch (e: ApiException) {
        // 416：本地那份比服务器上的还长（上一次下载到一半被改过/文件被占过）。
        // 丢掉续传位置整包重下一次，比让用户看到 "HTTP 416" 好。
        if (e.httpStatus == 416 && resumeFrom > 0L) {
            downloadBlobOnce(code, 0L, target, onProgress)
        } else {
            throw e
        }
    }

    /** [migrateDownloadBlob] 的一次尝试；`206` 续写，`200` 截断重写。 */
    private suspend fun downloadBlobOnce(
        code: String,
        resumeFrom: Long,
        target: java.io.File,
        onProgress: ((Long, Long) -> Unit)?,
    ): Long {
        var written = 0L
        val headers = LinkedHashMap<String, String>()
        headers["Accept"] = "application/octet-stream"
        if (resumeFrom > 0L) headers["Range"] = "bytes=$resumeFrom-"
        rawExchange(
            method = "GET",
            path = "/devices/migrate/$code/blob",
            headers = headers,
            onBody = { response, declared ->
                val partial = response.code == 206 && resumeFrom > 0L
                val start = if (partial) resumeFrom else 0L
                // 总长优先取 Content-Range；代理吞掉它时用本块长度兜底，再不行就交给调用方。
                val total = contentRangeTotal(response)
                    ?: if (declared > 0L) start + declared else 0L
                java.io.RandomAccessFile(target, "rw").use { raf ->
                    raf.setLength(start)
                    raf.seek(start)
                    val input = response.body?.byteStream()
                    if (input != null) {
                        val buffer = ByteArray(BLOB_READ_BUFFER_BYTES)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            raf.write(buffer, 0, read)
                            written += read
                            onProgress?.invoke(start + written, total)
                        }
                    }
                }
            },
        )
        if (written <= 0L && target.length() <= 0L) {
            throw ApiException("MIGRATE_BLOB_NOT_FOUND", "旧设备还没有上传中转包")
        }
        return target.length()
    }

    // -- Read receipts / presence (task-15 contract) --------------------------

    /**
     * `POST /rooms/:id/read` — 按设备上报已读，服务端折叠成用户级。
     *
     * [deviceId] 空 = 服务端按当前会话自己的设备记账。带一个不属于本账号的设备会被
     * 服务端拒绝（400 `INVALID_DEVICE`），所以这里始终传 [ServerStore.deviceId]。
     * 返回值里 [ReadReceiptDto.lastSeq] 是用户级折叠值，[ReadReceiptDto.deviceLastSeq]
     * 才是这台设备自己的位置。
     */
    override suspend fun markRead(
        roomId: String,
        lastSeq: Long,
        deviceId: String?,
    ): ReadReceiptDto {
        val body = JSONObject().put("lastSeq", lastSeq)
        if (!deviceId.isNullOrBlank()) body.put("deviceId", deviceId)
        return DtoJson.parseReadReceipt(parseObject(call("POST", "/rooms/$roomId/read", body)))
    }

    /** `GET /rooms/:id/reads` — every member's last read seq (user-level fold). */
    override suspend fun roomReads(roomId: String): List<ReadStateDto> =
        parseArray(call("GET", "/rooms/$roomId/reads")).toJsonObjects().map(DtoJson::parseReadState)

    // -- Drafts (0.1.5, synced across the account's devices) ------------------

    /** `GET /rooms/:id/draft` — this account's draft for the room, or null. */
    override suspend fun roomDraft(roomId: String): DraftDto? {
        val json = parseObject(call("GET", "/rooms/$roomId/draft"))
        return json.optJSONObject("draft")?.let { DtoJson.parseDraft(it) }
    }

    /** `PUT /rooms/:id/draft` — save (≤4000 chars); an empty text clears it. */
    override suspend fun putDraft(roomId: String, text: String): DraftDto? {
        val json = parseObject(call("PUT", "/rooms/$roomId/draft", JSONObject().put("text", text)))
        return json.optJSONObject("draft")?.let { DtoJson.parseDraft(it) }
    }

    /** `DELETE /rooms/:id/draft` — clear the draft on every device. */
    override suspend fun deleteDraft(roomId: String) {
        call("DELETE", "/rooms/$roomId/draft")
    }

    /** `GET /rooms/:id/presence` — ids of online members (tolerant parser). */
    override suspend fun roomPresence(roomId: String): Set<String> =
        parsePresence(call("GET", "/rooms/$roomId/presence"))

    /** `GET /presence?ids=` — online flags for the given user ids. */
    override suspend fun presenceOf(ids: List<String>): Set<String> {
        if (ids.isEmpty()) return emptySet()
        return parsePresence(call("GET", "/presence", query = mapOf("ids" to ids.joinToString(","))))
    }

    // -- Room members (task-15 contract) --------------------------------------

    /** `GET /rooms/:id/members` — members of one room. */
    override suspend fun roomMembers(roomId: String): List<RoomMember> =
        parseMembers(call("GET", "/rooms/$roomId/members"))

    /**
     * `POST /rooms/:id/members` — 邀请好友进群（需要 inviteUsers 权限）。
     *
     * 0.1.14 起服务端是**审核制**：默认只创建一条 pending 邀请（响应
     * `{status:'pending', inviteId, …}`，没有房间对象），对方在通讯录「群审核」里
     * 同意后才真的进群。所以这里对 pending 响应返回 null——调用方按「已发送邀请」
     * 处理，不要当成成员变化。带 `force:true`（仅群主/管理员）才是直接加入。
     */
    override suspend fun addRoomMember(roomId: String, nickname: String): RoomDto? {
        val body = JSONObject().put("nickname", nickname)
        val text = call("POST", "/rooms/$roomId/members", body)
        val json = try {
            JSONObject(text)
        } catch (_: JSONException) {
            return null
        }
        if (json.optString("status", "") == "pending" || json.has("inviteId")) {
            return null
        }
        return if (json.optString("id", "").isNotBlank()) DtoJson.parseRoom(json) else null
    }

    /** `DELETE /rooms/:id/members/:nickname` — remove a member (admin only). */
    override suspend fun removeRoomMember(roomId: String, nickname: String): RoomDto? =
        parseRoomOrNull(call("DELETE", "/rooms/$roomId/members/$nickname"))

    /** `DELETE /rooms/:id/members/me` — leave a channel/group. */
    override suspend fun leaveRoom(roomId: String) {
        call("DELETE", "/rooms/$roomId/members/me")
    }

    // -- 通讯录「群审核」（0.1.14 审核制：邀请在群里发，处理在通讯录做） ----------

    /** `GET /rooms/invites` — 待处理邀请 + 待我审批的入群申请（`{items,count}`）。 */
    suspend fun roomInvites(): List<RoomInviteDto> =
        parseRoomInvites(call("GET", "/rooms/invites"))

    /**
     * `POST /rooms/invites/:inviteId/accept` — **同意后才真的进群**（写成员 + 广播）。
     * 返回服务端最新邀请对象（`status=accepted`），解析失败时返回 null。
     */
    suspend fun acceptRoomInvite(inviteId: String): RoomInviteDto? =
        parseRoomInviteOrNull(call("POST", "/rooms/invites/$inviteId/accept", JSONObject()))

    /** `POST /rooms/invites/:inviteId/reject` — 拒绝邀请：pending 的作废，不进群。 */
    suspend fun rejectRoomInvite(inviteId: String): RoomInviteDto? =
        parseRoomInviteOrNull(call("POST", "/rooms/invites/$inviteId/reject", JSONObject()))

    /**
     * `{items:[…]}`（服务端契约）或裸数组两种形态都认；缺 id/roomId 的条目直接丢掉，
     * 免得通讯录里出现点不动的空行。
     */
    private fun parseRoomInvites(text: String): List<RoomInviteDto> {
        val objects: List<JSONObject> = try {
            JSONArray(text).toJsonObjects()
        } catch (_: JSONException) {
            val json = try {
                JSONObject(text)
            } catch (e: JSONException) {
                throw ApiException.badResponse(e)
            }
            json.optJSONArray("items")?.toJsonObjects().orEmpty()
        }
        return objects.mapNotNull { parseRoomInvite(it) }
    }

    /** 单条邀请对象：`{ok,invite:{…}}` / `{invite:{…}}` / 裸对象都认。 */
    private fun parseRoomInviteOrNull(text: String): RoomInviteDto? {
        val json = try {
            JSONObject(text)
        } catch (_: JSONException) {
            return null
        }
        val target = json.optJSONObject("invite") ?: json
        return parseRoomInvite(target)
    }

    private fun parseRoomInvite(json: JSONObject): RoomInviteDto? {
        val id = json.text("id").trim()
        val roomId = json.text("roomId").trim()
        if (id.isEmpty() || roomId.isEmpty()) return null
        val inviterName = json.text("inviterName").trim()
        return RoomInviteDto(
            id = id,
            type = json.text("type", RoomInviteDto.TYPE_INVITE).ifBlank { RoomInviteDto.TYPE_INVITE },
            roomId = roomId,
            roomName = json.text("roomName").trim(),
            inviterId = json.text("inviterId").trim(),
            inviterName = inviterName,
            createdAt = json.optText("createdAt"),
            status = json.text("status", "pending").ifBlank { "pending" },
            requestId = json.optText("requestId")?.takeIf { it.isNotBlank() },
            userId = json.text("userId").trim(),
            userName = json.text("userName").trim().ifBlank { inviterName },
            message = json.optText("message")?.takeIf { it.isNotBlank() },
        )
    }

    // -- Account profile (task-15 contract) -----------------------------------

    /** `PATCH /users/me` — rename the current account (unique, ≤32 chars). */
    override suspend fun patchNickname(nickname: String): UserInfo =
        DtoJson.parseUserInfo(parseObject(call("PATCH", "/users/me", JSONObject().put("nickname", nickname))))

    /**
     * `GET /users/:nickname` — one account's profile (bio / avatar / presence).
     * Both `{…}` and `{user:{…}}` answers are accepted so the page keeps working
     * if the backend wraps the object.
     */
    override suspend fun getUserProfile(nickname: String): UserProfileDto {
        val json = parseObject(call("GET", "/users/$nickname"))
        return DtoJson.parseUserProfile(json.optJSONObject("user") ?: json)
    }

    /**
     * `GET /users/by-uid/:uid` — 按注册顺序分配的数字 ID 精确找人（后端 1.10+）。
     *
     * 返回对象与 [getUserProfile] 完全同构（含 uid/bio/头像/在线状态）。
     * 号码不存在（404 `USER_NOT_FOUND` / `USER_DELETED`）或服务器还没有这个接口
     * （老后端一律 404）都返回 null，调用方按「没找到」处理；网络与鉴权错误照常
     * 抛 [ApiException]，这样离线时不会假装「查无此人」。
     */
    override suspend fun getUserByUid(uid: Long): UserProfileDto? {
        if (uid <= 0L) return null
        val json = try {
            parseObject(call("GET", "/users/by-uid/$uid"))
        } catch (e: ApiException) {
            if (e.isUnsupportedEndpoint || e.httpStatus == 404) return null
            throw e
        }
        val dto = DtoJson.parseUserProfile(json.optJSONObject("user") ?: json)
        return if (dto.isUsable) dto else null
    }

    /**
     * 添加好友页的「昵称或数字 ID」查询：纯数字走 [getUserByUid]（精确命中注册
     * ID），其余按昵称走 `GET /users/:nickname`。两种都没命中都返回 null。
     */
    override suspend fun findUser(query: String): UserProfileDto? {
        val q = query.trim()
        if (q.isEmpty()) return null
        if (q.length <= MAX_UID_DIGITS && q.all { it in '0'..'9' }) {
            q.toLongOrNull()?.let { return getUserByUid(it) }
        }
        val json = try {
            parseObject(call("GET", "/users/$q"))
        } catch (e: ApiException) {
            if (e.isUnsupportedEndpoint || e.httpStatus == 404) return null
            throw e
        }
        val dto = DtoJson.parseUserProfile(json.optJSONObject("user") ?: json)
        return if (dto.isUsable) dto else null
    }

    /**
     * `PATCH /users/me` — the signed-in account's own bio / avatar. A null
     * argument is left untouched, so saving the bio never clears the avatar.
     * Renames go through [patchNickname] instead (uniqueness check lives there).
     */
    override suspend fun updateMyProfile(bio: String?, avatarId: String?): UserProfileDto {
        val body = JSONObject()
        if (bio != null) body.put("bio", bio)
        if (avatarId != null) body.put("avatarId", avatarId)
        return DtoJson.parseUserProfile(parseObject(call("PATCH", "/users/me", body)))
    }

    // -- Friends verification / blocks (task-15 contract) ---------------------

    /** `GET /friends` — accepted friends of the current account. */
    override suspend fun friends(): List<FriendDto> =
        parseArray(call("GET", "/friends")).toJsonObjects().map(DtoJson::parseFriend)

    /** `GET /friend-requests?direction=in|out` — verification requests. */
    override suspend fun friendRequests(direction: String): List<FriendRequestDto> =
        parseArray(call("GET", "/friend-requests", query = mapOf("direction" to direction)))
            .toJsonObjects()
            .map { DtoJson.parseFriendRequest(it, fallbackDirection = direction) }

    /** `POST /friend-requests` — send a verification request by nickname. */
    override suspend fun sendFriendRequest(nickname: String, message: String?): FriendRequestDto {
        val body = JSONObject().put("nickname", nickname)
        if (!message.isNullOrBlank()) body.put("message", message)
        return DtoJson.parseFriendRequest(parseObject(call("POST", "/friend-requests", body)))
    }

    /** `POST /friend-requests/:id/accept` — receiver only. */
    override suspend fun acceptFriendRequest(requestId: String) {
        call("POST", "/friend-requests/$requestId/accept", JSONObject())
    }

    /** `POST /friend-requests/:id/reject` — receiver only. */
    override suspend fun rejectFriendRequest(requestId: String) {
        call("POST", "/friend-requests/$requestId/reject", JSONObject())
    }

    /** `DELETE /friends/:nickname` — both directions are removed. */
    override suspend fun deleteFriend(nickname: String) {
        call("DELETE", "/friends/$nickname")
    }

    /** `PATCH /friends/:nickname` — set a remark for a friend. */
    override suspend fun updateFriendRemark(nickname: String, remark: String?): FriendDto =
        DtoJson.parseFriend(
            parseObject(call("PATCH", "/friends/$nickname", JSONObject().put("remark", remark ?: ""))),
        )

    /** `GET /blocks` — accounts this user blocked. */
    override suspend fun blocks(): List<FriendDto> =
        parseArray(call("GET", "/blocks")).toJsonObjects().map(DtoJson::parseFriend)

    /** `POST /blocks` — block an account by nickname. */
    override suspend fun blockUser(nickname: String) {
        call("POST", "/blocks", JSONObject().put("nickname", nickname))
    }

    /** `DELETE /blocks/:nickname` — unblock. */
    override suspend fun unblockUser(nickname: String) {
        call("DELETE", "/blocks/$nickname")
    }

    // -- Internals ------------------------------------------------------------

    /** One response that may legitimately be "not modified" (304). */
    private class RawResponse(val text: String, val status: Int, val etag: String?)

    private suspend fun call(
        method: String,
        path: String,
        body: JSONObject? = null,
        authenticated: Boolean = true,
        query: Map<String, String> = emptyMap(),
    ): String = execute(method, path, body, authenticated, query).text

    /**
     * The single HTTP round trip every call goes through.
     *
     * Keeps the original error mapping (backend `{error:{code,message}}` → [ApiException],
     * TLS / timeout / transport distinctions) and additionally surfaces the status and
     * `ETag`, which is what makes conditional GET possible. A 304 is only an error when
     * the caller did not opt into it ([allowNotModified]).
     */
    private suspend fun execute(
        method: String,
        path: String,
        body: JSONObject? = null,
        authenticated: Boolean = true,
        query: Map<String, String> = emptyMap(),
        ifNoneMatch: String? = null,
        allowNotModified: Boolean = false,
    ): RawResponse = withContext(Dispatchers.IO) {
        val request = buildRequest(method, path, body, authenticated, query, ifNoneMatch)
        try {
            val started = System.currentTimeMillis()
            client.newCall(request).execute().use { response ->
                val elapsed = System.currentTimeMillis() - started
                val notModified = response.code == HTTP_NOT_MODIFIED
                val text = if (notModified) "" else response.body?.string().orEmpty()
                if (!response.isSuccessful && !(notModified && allowNotModified)) {
                    AppLog.network(method, path, response.code, elapsed)
                    throw parseError(
                        response.code,
                        text,
                        retryAfterSeconds = response.header("Retry-After")?.toIntOrNull() ?: 0,
                    )
                }
                AppLog.network(method, path, response.code, elapsed)
                lastRttMillis = elapsed
                RawResponse(text = text, status = response.code, etag = response.header("ETag"))
            }
        } catch (e: ApiException) {
            throw e
        } catch (e: SSLException) {
            AppLog.networkFailed(method, path, 0, "TLS")
            // Certificate pinning / hostname / self-signed verification failure.
            throw ApiException(
                code = if (TlsPinning.isOfficial(rootUrl)) "CERT_PIN_MISMATCH" else "TLS_ERROR",
                message = if (TlsPinning.isOfficial(rootUrl)) {
                    "官方服务器证书与 App 内置证书不匹配，连接被拒绝（可能被中间人劫持）"
                } else {
                    "无法验证服务器的 TLS 证书（自签名证书需要客户端内置信任）"
                },
                cause = e,
            )
        } catch (e: SocketTimeoutException) {
            throw ApiException.timeout(e)
        } catch (e: IOException) {
            throw ApiException.network(e)
        }
    }

    /** Builds one request; every request carries the client version headers (0.1.9). */
    private fun buildRequest(
        method: String,
        path: String,
        body: JSONObject?,
        authenticated: Boolean,
        query: Map<String, String>,
        ifNoneMatch: String?,
    ): Request {
        val builder = Request.Builder()
            .url(buildUrl(path, query))
            .header("Accept", "application/json")
            // GET 没有请求体，版本只能走头；服务端 0.1.9 两边都认。
            .header(HEADER_CLIENT_VERSION, clientVersion)
            .header(HEADER_CLIENT_API_VERSION, VersionCompat.CLIENT_API_VERSION)
        if (authenticated) {
            tokenProvider()?.takeIf { it.isNotBlank() }?.let {
                builder.header("Authorization", "Bearer $it")
            }
        }
        if (!ifNoneMatch.isNullOrBlank()) builder.header("If-None-Match", ifNoneMatch)
        val requestBody = body?.toString()?.toRequestBody(JSON_MEDIA)
        when (method) {
            "GET" -> builder.get()
            "POST" -> builder.post(requestBody ?: EMPTY_JSON.toString().toRequestBody(JSON_MEDIA))
            "PUT" -> builder.put(requestBody ?: EMPTY_JSON.toString().toRequestBody(JSON_MEDIA))
            "PATCH" -> builder.patch(requestBody ?: EMPTY_JSON.toString().toRequestBody(JSON_MEDIA))
            "DELETE" -> if (requestBody != null) builder.delete(requestBody) else builder.delete()
            else -> throw IllegalArgumentException("unsupported method $method")
        }
        return builder.build()
    }

    private fun buildUrl(path: String, query: Map<String, String>): HttpUrl {
        val builder = "$apiRoot/".toHttpUrl().newBuilder()
        path.trim('/').split('/').filter { it.isNotEmpty() }.forEach(builder::addPathSegment)
        query.forEach { (key, value) -> builder.addQueryParameter(key, value) }
        return builder.build()
    }

    private fun parseObject(text: String): JSONObject = try {
        JSONObject(text)
    } catch (e: JSONException) {
        throw ApiException.badResponse(e)
    }

    private fun parseArray(text: String): JSONArray = try {
        JSONArray(text)
    } catch (e: JSONException) {
        throw ApiException.badResponse(e)
    }

    /** Parses a room object answer, or null when the endpoint answered `{ok:true}`. */
    private fun parseRoomOrNull(text: String): RoomDto? {
        val json = try {
            JSONObject(text)
        } catch (_: JSONException) {
            return null
        }
        return if (json.optString("id", "").isNotBlank()) DtoJson.parseRoom(json) else null
    }

    /** `GET /rooms/:id/members` may answer an array, `{members:[…]}` or a room. */
    private fun parseMembers(text: String): List<RoomMember> {
        val objects: List<JSONObject> = try {
            JSONArray(text).toJsonObjects()
        } catch (_: JSONException) {
            val json = try {
                JSONObject(text)
            } catch (e: JSONException) {
                throw ApiException.badResponse(e)
            }
            when {
                json.optJSONArray("members") != null -> json.optJSONArray("members")!!.toJsonObjects()
                json.optString("nickname", "").isNotBlank() -> listOf(json)
                else -> emptyList()
            }
        }
        return objects.map { DtoJson.parseRoomMember(it) }.filter { it.id.isNotBlank() || it.nickname.isNotBlank() }
    }

    /**
     * Tolerant presence parser: accepts `["u1"]`, `[{userId,online}]`,
     * `{online:["u1"]}` or `{u1:true}` so the client survives contract drift.
     */
    private fun parsePresence(text: String): Set<String> {
        if (text.isBlank()) return emptySet()
        val online = linkedSetOf<String>()
        try {
            val array = JSONArray(text)
            for (index in 0 until array.length()) {
                when (val item = array.opt(index)) {
                    is JSONObject -> {
                        val id = item.optString("userId", item.optString("id", ""))
                        if (id.isNotBlank() && item.optBoolean("online", true)) online.add(id)
                    }

                    is String -> if (item.isNotBlank()) online.add(item)
                    else -> Unit
                }
            }
            return online
        } catch (_: JSONException) {
            // Not an array; try the object shapes below.
        }
        val json = try {
            JSONObject(text)
        } catch (_: JSONException) {
            return emptySet()
        }
        json.optJSONArray("online")?.let { array ->
            for (index in 0 until array.length()) {
                array.optString(index).takeIf { it.isNotBlank() }?.let(online::add)
            }
        }
        json.optJSONArray("userIds")?.let { array ->
            for (index in 0 until array.length()) {
                array.optString(index).takeIf { it.isNotBlank() }?.let(online::add)
            }
        }
        json.optJSONObject("presence")?.let { map ->
            map.keys().forEach { id -> if (map.optBoolean(id, false)) online.add(id) }
        }
        if (online.isEmpty()) {
            json.keys().forEach { key ->
                if (key !in setOf("online", "userIds", "presence", "members") && json.optBoolean(key, false)) {
                    online.add(key)
                }
            }
        }
        return online
    }

    private fun parseError(
        status: Int,
        text: String,
        retryAfterSeconds: Int = 0,
    ): ApiException {
        var code = defaultCode(status)
        var message = "HTTP $status"
        try {
            val error = JSONObject(text).optJSONObject("error")
            if (error != null) {
                code = error.optString("code", code)
                message = error.optString("message", message)
            } else if (text.isNotBlank()) {
                message = text.take(200)
            }
        } catch (_: JSONException) {
            // A non-ChatUI server (proxy page, wrong port) answers with HTML.
            if (text.isNotBlank()) message = text.take(200)
        }
        return ApiException(code, message, status, retryAfterSeconds)
    }

    private fun defaultCode(status: Int): String = when (status) {
        400 -> "INVALID_PARAMETER"
        401 -> "UNAUTHORIZED"
        403 -> "FORBIDDEN"
        404 -> "NOT_FOUND"
        409 -> "CONFLICT"
        413 -> "PAYLOAD_TOO_LARGE"
        else -> if (status >= 500) "INTERNAL" else "HTTP_$status"
    }

    // -- 二进制收发（迁移中转包；不是 JSON-in/JSON-out，所以不走 [call]） --------

    /**
     * 一次"不是 JSON 进、JSON 出"的请求：`HEAD` 只看头、`PUT` 发裸字节、
     * `GET` 把正文流给 [onBody]。
     *
     * 和 [call] 共用同一套错误映射（[parseError] / TLS / 超时 / 断网），所以迁移页
     * 拿到的失败原因跟其它接口一模一样，不用另写一份文案判断。
     */
    private suspend fun rawExchange(
        method: String,
        path: String,
        query: Map<String, String> = emptyMap(),
        body: okhttp3.RequestBody? = null,
        headers: Map<String, String> = emptyMap(),
        onBody: ((okhttp3.Response, Long) -> Unit)? = null,
    ): RawAnswer = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(buildUrl(path, query))
        headers.forEach { (name, value) -> builder.header(name, value) }
        when (method) {
            "GET" -> builder.get()
            "HEAD" -> builder.head()
            "PUT" -> builder.put(body ?: ByteArray(0).toRequestBody(OCTET_MEDIA))
            "DELETE" -> builder.delete()
            else -> throw IllegalArgumentException("unsupported method $method")
        }
        val started = System.currentTimeMillis()
        try {
            client.newCall(builder.build()).execute().use { response ->
                val headerMap = response.headers.names()
                    .associate { it.lowercase(Locale.ROOT) to response.headers[it].orEmpty() }
                if (!response.isSuccessful) {
                    val text = response.body?.string().orEmpty()
                    AppLog.network(method, path, response.code, System.currentTimeMillis() - started)
                    throw parseError(
                        response.code,
                        text,
                        retryAfterSeconds = response.header("Retry-After")?.toIntOrNull() ?: 0,
                    )
                }
                if (onBody != null) {
                    // 正文可能几百 MB：交给调用方边读边写，绝不能整包读进内存。
                    onBody(response, response.body?.contentLength() ?: -1L)
                    AppLog.network(method, path, response.code, System.currentTimeMillis() - started)
                    RawAnswer(response.code, headerMap, "")
                } else {
                    val text = response.body?.string().orEmpty()
                    AppLog.network(method, path, response.code, System.currentTimeMillis() - started)
                    RawAnswer(response.code, headerMap, text)
                }
            }
        } catch (e: ApiException) {
            throw e
        } catch (e: SSLException) {
            throw tlsFailure(e)
        } catch (e: SocketTimeoutException) {
            throw ApiException.timeout(e)
        } catch (e: IOException) {
            throw ApiException.network(e)
        }
    }

    /** 证书固定/主机名/自签证书失败 → 和其他接口同一套错误码与文案。 */
    private fun tlsFailure(e: SSLException): ApiException = if (TlsPinning.isOfficial(rootUrl)) {
        ApiException(
            code = "CERT_PIN_MISMATCH",
            message = "官方服务器证书与 App 内置证书不匹配，连接被拒绝（可能被中间人劫持）",
            cause = e,
        )
    } else {
        ApiException(
            code = "TLS_ERROR",
            message = "无法验证服务器的 TLS 证书（自签名证书需要客户端内置信任）",
            cause = e,
        )
    }

    /** `Content-Range: bytes 100-999/1000` → 1000（没有就 null）。 */
    private fun contentRangeTotal(response: okhttp3.Response): Long? {
        val value = response.header("Content-Range") ?: return null
        val total = value.substringAfterLast('/', "").trim().toLongOrNull() ?: return null
        return total.takeIf { it > 0L }
    }

    // -- 0.1.10 群扩展：群文件 / 精华消息 / 群名片 / 群投票 ---------------------
    //
    // 契约见 `ApiModels.kt` 末尾那段注释（服务端 0.1.10）。
    // 约定：
    //   * 读接口直接返回界面模型，失败照常抛 [ApiException]（与其它读接口一致）；
    //   * 写接口返回 `null` = 成功、非空字符串 = 给用户看的错误文案，
    //     宿主拿到就能 `toast(...)`，不必在界面层再写一遍 try/catch。

    /**
     * `GET /rooms/:id/files?type=file|image|voice&cursor=&limit=`
     *
     * [cursor] 传 `null` 取第一页；下一页把上一页的 `nextCursor` 原样回传。
     * [type] 用 [RoomFilesWire] 的三个常量（服务端不认别的值）。
     */
    override suspend fun roomFiles(
        roomId: String,
        type: String,
        cursor: String?,
        limit: Int,
    ): RoomFilePage {
        val query = linkedMapOf("type" to type, "limit" to limit.toString())
        if (!cursor.isNullOrBlank()) query["cursor"] = cursor
        return RoomFileJson.page(parseObject(call("GET", "/rooms/$roomId/files", query = query)))
    }

    /** `GET /rooms/:id/files/stats` — 群文件页标题副行的「共 N 个 · 12.3 MB」。 */
    override suspend fun roomFileStats(roomId: String): RoomFileStats =
        RoomFileJson.stats(parseObject(call("GET", "/rooms/$roomId/files/stats")))

    /**
     * `DELETE /rooms/:id/files/:messageId` — 删掉一条带附件的消息。
     *
     * 服务端回 `{ok,removed,mode}`；`mode` 说明是「连消息一起删」还是「只从群文件隐藏」，
     * 客户端只关心成败，删完由宿主重拉第一页（本地列表不会自己去掉那一行）。
     */
    override suspend fun deleteRoomFile(roomId: String, messageId: String): String? = try {
        call("DELETE", "/rooms/$roomId/files/$messageId")
        null
    } catch (e: ApiException) {
        e.userMessage()
    }

    /** `GET /rooms/:id/highlights` — 精华消息（含 `canManage` 与上限 `max`）。 */
    override suspend fun roomHighlights(roomId: String): HighlightListDto =
        parseHighlightList(parseObject(call("GET", "/rooms/$roomId/highlights")))

    /** `POST /rooms/:id/highlights {messageId}` — 设为精华（有上限，超了服务端给文案）。 */
    override suspend fun addHighlight(roomId: String, messageId: String): String? = try {
        call("POST", "/rooms/$roomId/highlights", JSONObject().put("messageId", messageId))
        null
    } catch (e: ApiException) {
        e.userMessage()
    }

    /** `DELETE /rooms/:id/highlights/:messageId` — 移出精华。 */
    override suspend fun removeHighlight(roomId: String, messageId: String): String? = try {
        call("DELETE", "/rooms/$roomId/highlights/$messageId")
        null
    } catch (e: ApiException) {
        e.userMessage()
    }

    /**
     * `PUT /rooms/:id/members/me/card {cardName}` — 我在本群的昵称。
     *
     * 空串 = 恢复昵称（服务端语义，客户端不拦）。成功后新名片由服务端在
     * `GET /rooms/:id/members` 和 `member_card_updated` 帧里下发。
     */
    override suspend fun saveMyCardName(roomId: String, cardName: String): String? = try {
        val body = JSONObject().put("cardName", cardName.trim())
        call("PUT", "/rooms/$roomId/members/me/card", body)
        null
    } catch (e: ApiException) {
        e.userMessage()
    }

    /**
     * `POST /rooms/:id/polls` — 发起群投票。
     *
     * 投票是**独立资源**，不是一条聊天消息：成功后宿主用 [roomPolls] 重新拉列表，
     * 消息流里不会出现一条「投票消息」（服务端还没有这种消息类型）。
     * [durationHours] 为 null = 不限时（不下发该字段）。
     */
    override suspend fun createPoll(
        roomId: String,
        question: String,
        options: List<String>,
        multiple: Boolean,
        anonymous: Boolean,
        durationHours: Int?,
    ): String? = try {
        val body = JSONObject()
            .put("question", question.trim())
            .put("options", JSONArray(options.map { it.trim() }.filter { it.isNotEmpty() }))
            .put("multiple", multiple)
            .put("anonymous", anonymous)
        if (durationHours != null && durationHours > 0) body.put("durationHours", durationHours)
        call("POST", "/rooms/$roomId/polls", body)
        null
    } catch (e: ApiException) {
        e.userMessage()
    }

    /**
     * `GET /rooms/:id/polls?status=` — 群投票列表。
     *
     * [status] 可传 `open` / `closed`；不传由服务端给全部。答复可以是数组，
     * 也可以是 `{polls:[…]}`，两种都认（和 [parseMembers] 一样按宽松解析）。
     */
    override suspend fun roomPolls(roomId: String, status: String?): List<RoomPoll> {
        val query: Map<String, String> =
            if (status.isNullOrBlank()) emptyMap() else mapOf("status" to status)
        return parsePollList(call("GET", "/rooms/$roomId/polls", query = query))
    }

    /** `POST /rooms/:id/polls/:pollId/vote {optionIds[]}` — 投票/改票。 */
    override suspend fun votePoll(roomId: String, pollId: String, optionIds: List<String>): String? = try {
        val body = JSONObject().put("optionIds", JSONArray(optionIds))
        call("POST", "/rooms/$roomId/polls/$pollId/vote", body)
        null
    } catch (e: ApiException) {
        e.userMessage()
    }

    /** `POST /rooms/:id/polls/:pollId/close` — 提前结束（creator/admin）。 */
    override suspend fun closePoll(roomId: String, pollId: String): String? = try {
        call("POST", "/rooms/$roomId/polls/$pollId/close")
        null
    } catch (e: ApiException) {
        e.userMessage()
    }

    /**
     * `GET /rooms/:id/polls` 的正文：数组、`{items:[…]}`、`{polls:[…]}`、
     * `{data:{items/polls:[…]}}` 都认。
     *
     * **服务端 0.1.10 实际给的是 `{roomId, items, count, total, openCount,
     * closedCount, max, canCreate, canManage}`**（见 `aegis-server` 的
     * `GET /api/v1/rooms/:id/polls`），列表键叫 `items` 而不是 `polls`。
     * 以前这里只认 `polls`，于是「POST /polls 200 → GET /polls 200 → 界面上一张
     * 卡片都没有」——用户说的「投票用不了」就是这个（数据没流到 UI）。
     *
     * 没有 `id` 的条目直接丢掉（画不出「投票/改票」的目标）；空正文 = 空列表，
     * 这样老后端回 `{ok:true}` 时界面只是「没有投票」，不会报错。
     */
    private fun parsePollList(text: String): List<RoomPoll> {
        if (text.isBlank()) return emptyList()
        val objects: List<JSONObject> = try {
            JSONArray(text).toJsonObjects()
        } catch (_: JSONException) {
            val json = try {
                JSONObject(text)
            } catch (e: JSONException) {
                throw ApiException.badResponse(e)
            }
            pollArrayOf(json)
                ?: json.optJSONObject("data")?.let(::pollArrayOf)
                ?: emptyList()
        }
        return objects.map(DtoJson::parsePoll)
            .filter { it.id.isNotBlank() }
            .map(DtoJson::toRoomPoll)
    }

    /**
     * 列表正文里的投票数组：`items`（0.1.10 服务端）优先，其次 `polls`（老形状 /
     * 包装形状）。都没有 = null（交给上一层继续找包装，最后按空列表处理）。
     */
    private fun pollArrayOf(json: JSONObject): List<JSONObject>? =
        json.optJSONArray("items")?.toJsonObjects()
            ?: json.optJSONArray("polls")?.toJsonObjects()
            ?: json.optJSONObject("polls")?.optJSONArray("items")?.toJsonObjects()

    // -- 0.1.13 名片消息（kind = card）---------------------------------------

    /**
     * `POST /rooms/:id/messages` with `kind = "card"` + `cardUserId`.
     *
     * 名片是**结构化**消息：服务器只存 `cardUserId`（一个真实的用户 id），
     * 昵称/头像/`ID n` 由服务端解析后随消息下发 `cardUser`；所以昵称重复也不会
     * 发错人，目标注销后也只是降级成文本，不会指向另一个人。
     *
     * [text] 是给人看的那行字（`昵称` + 换行 + `ID n`）：老客户端不认识 `kind`
     * 时按普通文本读，历史里仍然看得懂这是谁的名片。
     *
     * 为什么不是给 [MessagesApi.sendMessage] 再加一个参数：那个签名在
     * `shared/.../MessagesApi.kt` 里，改它要动面向 desktop 的接口；名片只是
     * 多一个 body 字段，单独一个方法就够了。
     */
    suspend fun sendCardMessage(
        roomId: String,
        cardUserId: String,
        text: String,
        clientMsgId: String,
        replyToId: String? = null,
    ): MessageDto {
        val body = JSONObject()
            .put("clientMsgId", clientMsgId)
            .put("kind", "card")
            .put("cardUserId", cardUserId)
            .put("text", text)
        if (replyToId != null) body.put("replyToId", replyToId)
        return DtoJson.parseMessage(
            parseObject(call("POST", "/rooms/$roomId/messages", body)),
        )
    }

    /**
     * `GET /users/search?q=` — 按「昵称或数字 ID」找人，**永远返回候选列表**。
     *
     * 昵称可以重复，所以这个接口（0.1.13）回的是 `{ query, users: [...] }`：
     * 纯数字时 uid 精确命中排第一，非数字时按"完全相同 → 前缀 → 包含"排。
     *
     * 老服务器没有这个路由（`/users/search` 会被 `/users/:nickname` 接住，回 404
     * `USER_NOT_FOUND`；更老的连路由都没有 → 404/405）：一律返回空列表，调用方
     * 自己退回本地好友 + 精确查找，不会因为服务端旧就搜不了人。
     */
    suspend fun searchUsers(query: String, limit: Int = 20): List<UserProfileDto> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val json = try {
            parseObject(call("GET", "/users/search", query = mapOf("q" to q)))
        } catch (e: ApiException) {
            if (e.isUnsupportedEndpoint || e.httpStatus == 404 || e.httpStatus == 405) {
                return emptyList()
            }
            throw e
        }
        val array = json.optJSONArray("users") ?: json.optJSONArray("items") ?: return emptyList()
        return array.toJsonObjects()
            .map { DtoJson.parseUserProfile(it) }
            .filter { it.isUsable }
            .take(limit.coerceAtLeast(1))
    }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        /** 迁移中转包必须是这个 Content-Type（服务端 415 其它类型）。 */
        private val OCTET_MEDIA = "application/octet-stream".toMediaType()
        private val EMPTY_JSON = JSONObject()

        /** 304 Not Modified：条件请求命中，正文为空、直接复用本地缓存。 */
        private const val HTTP_NOT_MODIFIED = 304

        /** `GET /rooms?compact=1`：只回 memberCount，不回 members（后端 0.1.9）。 */
        private val COMPACT_QUERY = linkedMapOf("compact" to "1")

        /** 0.1.9：客户端版本头（GET 没有请求体，服务端也认这两个头）。 */
        const val HEADER_CLIENT_VERSION = "X-Aegis-Client-Version"
        const val HEADER_CLIENT_API_VERSION = "X-Aegis-Client-Api-Version"

        /** Refuse to pull a huge attachment into memory (the backend cap is 10 MB). */
        private const val MAX_DOWNLOAD_BYTES = 12L * 1024 * 1024

        /** 纯数字查询最多按这么多位当数字 ID 处理（超过就当昵称查，避免溢出）。 */
        private const val MAX_UID_DIGITS = 18

        /** Upload attempts including the first one (transport/429/5xx are retried). */
        private const val UPLOAD_ATTEMPTS = 3

        /** 中转包下载的读缓冲；续传/暂停都按整块落盘，不需要更大。 */
        private const val BLOB_READ_BUFFER_BYTES = 64 * 1024

        /** 服务端续传依据的响应头（`HEAD` 不带 body，只靠它们）。 */
        private const val X_MIGRATE_RECEIVED_BYTES = "x-migrate-received-bytes"
        private const val X_MIGRATE_MAX_BYTES = "x-migrate-max-bytes"

        /** Shared connection pool: REST and WebSocket both use it. */
        val sharedClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .writeTimeout(25, TimeUnit.SECONDS)
                .callTimeout(35, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build()
        }

        /**
         * Long-lived WebSocket connections must not inherit the REST call/read
         * timeouts (they would kill an idle socket), so they get their own
         * client with keep-alive pings instead.
         */
        val baseWebSocketClient: OkHttpClient by lazy {
            sharedClient.newBuilder()
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .callTimeout(0, TimeUnit.MILLISECONDS)
                .pingInterval(25, TimeUnit.SECONDS)
                .build()
        }

        /**
         * WebSocket client for [baseUrl]: uses certificate pinning for the
         * official HTTPS server and the normal system-CA client otherwise.
         */
        fun webSocketClient(baseUrl: String = ""): OkHttpClient =
            TlsPinning.webSocketClientFor(baseUrl, baseWebSocketClient)
    }
}


// `Conditional` / `MigrateApi` 已搬进 `shared/.../chat/net/`（S4-3），同包，无需 import。

// `MigrateApi` 已搬进 `shared/src/jvmCommonMain/.../net/MigrateApi.kt`（S4-3）：
// `MigrateClient` 现在住在 shared，接口必须跟它在一起；同包，`ApiClient` 的
// `: … MigrateApi` 声明和 8 个实现都不需要改。

/** [ApiClient.rawExchange] 的应答：状态码、小写化头部、以及（非流式时的）正文。 */
private class RawAnswer(
    val status: Int,
    private val headers: Map<String, String>,
    val text: String,
) {
    fun header(name: String): String? = headers[name.lowercase(Locale.ROOT)]
}

/**
 * 中转包的一块：`application/octet-stream` + 精确 `Content-Length`。
 *
 * 服务端按 `Content-Length` 判断这块有多大（缺了就 411），并且要求
 * `Content-Type` 正好是 octet-stream（否则 415），所以这两样都不能省。
 * [onProgress] 传的是**全局**已写字节（`offsetBase + 本块已写`）与**本块总长**，
 * 在 OkHttp 的写线程上回调。
 */
private class MigrateChunkBody(
    private val bytes: ByteArray,
    private val offsetBase: Long,
    private val onProgress: ((Long, Long) -> Unit)?,
) : RequestBody() {

    override fun contentType(): MediaType = OCTET_MEDIA

    override fun contentLength(): Long = bytes.size.toLong()

    override fun writeTo(sink: BufferedSink) {
        onProgress?.invoke(offsetBase, bytes.size.toLong())
        var written = 0
        while (written < bytes.size) {
            val count = minOf(WRITE_CHUNK_BYTES, bytes.size - written)
            sink.write(bytes, written, count)
            written += count
            onProgress?.invoke(offsetBase + written, bytes.size.toLong())
        }
    }

    private companion object {
        val OCTET_MEDIA: MediaType = "application/octet-stream".toMediaType()

        /** 小块写，进度条才动得起来（服务端是流式落盘，块大小无所谓）。 */
        const val WRITE_CHUNK_BYTES = 32 * 1024
    }
}

/**
 * 用**本机已登录的会话**造一个 [ApiClient]：同一个 `baseUrl`、同一个 token、
 * 同一套证书锁定客户端（`TlsPinning.restClientFor`）。
 *
 * 给没有宿主作用域的地方用（名片选择层的「按昵称/ID 找人」就是：它是一个
 * Compose 弹层，拿不到 `MainActivity` 那个 `api` 闭包）。没登录 / 没有活跃服务器
 * 时返回 null，调用方按"离线"处理。
 *
 * 每次都新建一个 [ApiClient]：它本身只包一个 `OkHttpClient` 引用和几个不可变字段，
 * 真正的连接池在 `TlsPinning.restClientFor` 里共享，所以反复调用不会攒连接。
 */
fun apiClientFor(context: android.content.Context): ApiClient? = runCatching {
    val store = ServerStore(context)
    val server = store.lastActiveServerId()?.let(store::find)
    val token = server?.activeAccount?.token
    if (server == null || token == null) {
        null
    } else {
        ApiClient(baseUrl = server.baseUrl, tokenProvider = { token })
    }
}.getOrNull()
