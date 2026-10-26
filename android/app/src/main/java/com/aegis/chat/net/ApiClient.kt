package com.aegis.chat.net

import android.util.Base64
import com.aegis.chat.log.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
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
) {
    private val rootUrl: String = baseUrl.trim().trimEnd('/')
    private val apiRoot: String = "$rootUrl/api/v1"

    // -- Paths without auth ---------------------------------------------------

    /** `GET /server/info` — used by the add-server screen before any login. */
    suspend fun serverInfo(): ServerInfo =
        ServerInfo.fromJson(parseObject(call("GET", "/server/info", authenticated = false)))

    /** `POST /auth/register`; [publicKey] is the device's E2EE identity public keyset. */
    suspend fun register(
        nickname: String,
        password: String,
        invite: String? = null,
        deviceId: String? = null,
        deviceName: String? = null,
        publicKey: String? = null,
    ): AuthResult {
        val body = JSONObject()
            .put("nickname", nickname)
            .put("password", password)
        if (!invite.isNullOrBlank()) body.put("inviteCode", invite)
        if (!deviceId.isNullOrBlank()) body.put("deviceId", deviceId)
        if (!deviceName.isNullOrBlank()) body.put("deviceName", deviceName)
        if (!publicKey.isNullOrBlank()) body.put("publicKey", publicKey)
        return AuthResult.fromJson(parseObject(call("POST", "/auth/register", body, authenticated = false)))
    }

    /** `POST /auth/login` */
    suspend fun login(
        nickname: String,
        password: String,
        deviceId: String? = null,
        deviceName: String? = null,
    ): AuthResult {
        val body = JSONObject()
            .put("nickname", nickname)
            .put("password", password)
        if (!deviceId.isNullOrBlank()) body.put("deviceId", deviceId)
        if (!deviceName.isNullOrBlank()) body.put("deviceName", deviceName)
        return AuthResult.fromJson(parseObject(call("POST", "/auth/login", body, authenticated = false)))
    }

    // -- Rooms ----------------------------------------------------------------

    /** `GET /rooms` — rooms the logged-in account is a member of. */
    suspend fun rooms(): List<RoomDto> =
        parseArray(call("GET", "/rooms")).toJsonObjects().map(RoomDto::fromJson)

    /** `POST /rooms` — group/channel creation with the 1.3.0 management fields. */
    suspend fun createRoom(
        name: String,
        kind: String = "channel",
        description: String? = null,
        defaultPermissions: RoomPermissions? = null,
        joinApproval: Boolean? = null,
    ): RoomDto {
        val body = JSONObject().put("name", name).put("kind", kind)
        if (!description.isNullOrBlank()) body.put("description", description.trim())
        defaultPermissions?.let { body.put("defaultPermissions", it.toJson()) }
        joinApproval?.let { body.put("joinApproval", it) }
        return RoomDto.fromJson(parseObject(call("POST", "/rooms", body)))
    }

    /** `PATCH /rooms/:id` — name/description/permissions/approval (creator or admin). */
    suspend fun updateRoom(
        roomId: String,
        name: String? = null,
        description: String? = null,
        defaultPermissions: RoomPermissions? = null,
        joinApproval: Boolean? = null,
    ): RoomDto {
        val body = JSONObject()
        if (name != null) body.put("name", name.trim())
        if (description != null) body.put("description", description.trim())
        defaultPermissions?.let { body.put("defaultPermissions", it.toJson()) }
        joinApproval?.let { body.put("joinApproval", it) }
        return RoomDto.fromJson(parseObject(call("PATCH", "/rooms/$roomId", body)))
    }

    /** `DELETE /rooms/:id` — creator only; deletes messages and join requests. */
    suspend fun deleteRoom(roomId: String) {
        call("DELETE", "/rooms/$roomId")
    }

    // -- Roles / invite links / join approval --------------------------------

    /** `POST /rooms/:id/members/:nickname/promote` — creator only. */
    suspend fun promoteMember(roomId: String, nickname: String): RoomDto? =
        parseRoomOrNull(call("POST", "/rooms/$roomId/members/$nickname/promote", JSONObject()))

    /** `POST /rooms/:id/members/:nickname/demote` — creator only. */
    suspend fun demoteMember(roomId: String, nickname: String): RoomDto? =
        parseRoomOrNull(call("POST", "/rooms/$roomId/members/$nickname/demote", JSONObject()))

    /** `POST /rooms/:id/invite-link` — generate (or reset) the shareable code. */
    suspend fun createInviteLink(roomId: String, reset: Boolean = false): InviteLinkDto {
        val body = JSONObject()
        if (reset) body.put("reset", true)
        return InviteLinkDto.fromJson(parseObject(call("POST", "/rooms/$roomId/invite-link", body)))
    }

    /** `GET /join/:code` — preview a group invite link before joining. */
    suspend fun joinPreview(code: String): JoinPreviewDto =
        JoinPreviewDto.fromJson(parseObject(call("GET", "/join/$code")))

    /** `POST /rooms/join {code}` — join now or create a pending approval request. */
    suspend fun joinRoom(code: String): JoinResultDto =
        JoinResultDto.fromJson(parseObject(call("POST", "/rooms/join", JSONObject().put("code", code))))

    /** `GET /rooms/search?q=` — name search for joinable groups/channels. */
    suspend fun searchRooms(query: String): List<RoomSearchDto> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return parseArray(call("GET", "/rooms/search", query = mapOf("q" to q)))
            .toJsonObjects()
            .map(RoomSearchDto::fromJson)
            .filter { it.id.isNotBlank() }
    }

    /** `POST /rooms/:id/join` — join/apply by room id (result of a name search). */
    suspend fun joinRoomById(roomId: String, message: String? = null): JoinResultDto {
        val body = JSONObject()
        if (!message.isNullOrBlank()) body.put("message", message)
        return JoinResultDto.fromJson(parseObject(call("POST", "/rooms/$roomId/join", body)))
    }

    /** `POST /rooms/join-request {code, message?}` — explicit approval request. */
    suspend fun requestJoin(code: String, message: String? = null): JoinResultDto {
        val body = JSONObject().put("code", code)
        if (!message.isNullOrBlank()) body.put("message", message)
        return JoinResultDto.fromJson(parseObject(call("POST", "/rooms/join-request", body)))
    }

    /** `GET /rooms/:id/join-requests?status=` — creator/admin approval queue. */
    suspend fun joinRequests(roomId: String, status: String = "pending"): List<JoinRequestDto> =
        parseArray(call("GET", "/rooms/$roomId/join-requests", query = mapOf("status" to status)))
            .toJsonObjects()
            .map(JoinRequestDto::fromJson)

    /** `POST /rooms/:id/join-requests/:requestId/approve` */
    suspend fun approveJoinRequest(roomId: String, requestId: String): JoinRequestDto? {
        val json = parseObject(call("POST", "/rooms/$roomId/join-requests/$requestId/approve", JSONObject()))
        return json.optJSONObject("request")?.let(JoinRequestDto::fromJson)
            ?: if (json.has("id")) JoinRequestDto.fromJson(json) else null
    }

    /** `POST /rooms/:id/join-requests/:requestId/reject` */
    suspend fun rejectJoinRequest(roomId: String, requestId: String): JoinRequestDto? {
        val json = parseObject(call("POST", "/rooms/$roomId/join-requests/$requestId/reject", JSONObject()))
        return json.optJSONObject("request")?.let(JoinRequestDto::fromJson)
            ?: if (json.has("id")) JoinRequestDto.fromJson(json) else null
    }

    /** `POST /rooms/dm` — opens (or reuses) the 2-person DM with [nickname]. */
    suspend fun openDirectMessage(nickname: String): RoomDto {
        val body = JSONObject().put("nickname", nickname)
        return RoomDto.fromJson(parseObject(call("POST", "/rooms/dm", body)))
    }

    // -- E2EE key distribution -------------------------------------------------

    /**
     * `GET /users/:nickname/publicKey` — the account's X25519 identity public
     * keyset (base64), or null when it registered before E2EE existed.
     */
    suspend fun userPublicKey(nickname: String): String? =
        parseObject(call("GET", "/users/$nickname/publicKey")).optText("publicKey")

    /** `GET /rooms/:id/keys` — the caller's own wrapped room key + current epoch. */
    suspend fun roomKeys(roomId: String): RoomKeysDto =
        RoomKeysDto.fromJson(parseObject(call("GET", "/rooms/$roomId/keys")))

    /**
     * `PUT /rooms/:id/keys` — publishes one wrapped room key per member for
     * [epoch]. The server merges entries for the same epoch and never decrypts.
     * Returns the room's current epoch after the update.
     */
    suspend fun putRoomKeys(roomId: String, epoch: Int, wrapped: Map<String, String>): Int {
        val keys = JSONObject()
        wrapped.forEach { (userId, blob) -> keys.put(userId, blob) }
        val body = JSONObject().put("epoch", epoch).put("wrapped", keys)
        return parseObject(call("PUT", "/rooms/$roomId/keys", body)).optInt("epoch", epoch)
    }

    // -- Messages -------------------------------------------------------------

    /** `GET /rooms/:id/messages?afterSeq=&limit=` */
    suspend fun messages(roomId: String, afterSeq: Long = 0L, limit: Int = 50): MessagesPage {
        val query = linkedMapOf("afterSeq" to afterSeq.toString(), "limit" to limit.toString())
        return MessagesPage.fromJson(
            parseObject(call("GET", "/rooms/$roomId/messages", query = query)),
        )
    }

    /** `POST /rooms/:id/messages`. [clientMsgId] makes retries idempotent. */
    suspend fun sendMessage(
        roomId: String,
        text: String,
        clientMsgId: String,
        replyToId: String? = null,
        forwardedFrom: String? = null,
        kind: String? = null,
        attachmentId: String? = null,
        enc: MessageEnc? = null,
        durationMs: Long? = null,
    ): MessageDto {
        val body = JSONObject()
            .put("text", text)
            .put("clientMsgId", clientMsgId)
        if (replyToId != null) body.put("replyToId", replyToId)
        if (forwardedFrom != null) body.put("forwardedFrom", forwardedFrom)
        if (kind != null) body.put("kind", kind)
        if (attachmentId != null) body.put("attachmentId", attachmentId)
        if (enc != null) body.put("enc", enc.toJson())
        if (durationMs != null) body.put("durationMs", durationMs)
        return MessageDto.fromJson(
            parseObject(call("POST", "/rooms/$roomId/messages", body)),
        )
    }

    /** `PATCH /messages/:id` — [enc] replaces the E2EE metadata when re-encrypting. */
    suspend fun editMessage(messageId: String, text: String, enc: MessageEnc? = null): MessageDto {
        val body = JSONObject().put("text", text)
        if (enc != null) body.put("enc", enc.toJson())
        return MessageDto.fromJson(parseObject(call("PATCH", "/messages/$messageId", body)))
    }

    /** `DELETE /messages/:id?scope=me|all` */
    suspend fun deleteMessage(messageId: String, scope: String = "me") {
        require(scope == "me" || scope == "all") { "scope must be me or all" }
        call("DELETE", "/messages/$messageId", query = mapOf("scope" to scope))
    }

    /** `POST /messages/:id/forward` */
    suspend fun forwardMessage(messageId: String, roomId: String): MessageDto {
        val body = JSONObject().put("roomId", roomId)
        return MessageDto.fromJson(parseObject(call("POST", "/messages/$messageId/forward", body)))
    }

    /** `POST /messages/:id/pin` */
    suspend fun pinMessage(messageId: String) {
        call("POST", "/messages/$messageId/pin", JSONObject())
    }

    /** `DELETE /messages/:id/pin` */
    suspend fun unpinMessage(messageId: String) {
        call("DELETE", "/messages/$messageId/pin")
    }

    /** `DELETE /users/me {password}` — soft-delete this account (1.6.0). */
    suspend fun deleteAccount(password: String) {
        call("DELETE", "/users/me", JSONObject().put("password", password))
    }

    /** `POST /admin/transfer-owner {nickname}` — owner-only ownership handover. */
    suspend fun transferServerOwner(nickname: String): ServerOwnerDto =
        ServerOwnerDto.fromJson(
            parseObject(call("POST", "/admin/transfer-owner", JSONObject().put("nickname", nickname))),
        )

    /** `GET /rooms/:id/pinned` */
    suspend fun pinnedMessages(roomId: String): List<MessageDto> =
        parseArray(call("GET", "/rooms/$roomId/pinned")).toJsonObjects().map(MessageDto::fromJson)

    // -- Admin ----------------------------------------------------------------

    /** `GET /admin/stats` — owner only; other members get 403. */
    suspend fun adminStats(): AdminStats =
        AdminStats.fromJson(parseObject(call("GET", "/admin/stats")))

    /** `GET /admin/settings` — owner only; other members get 403. */
    suspend fun adminSettings(): AdminSettings =
        AdminSettings.fromJson(parseObject(call("GET", "/admin/settings")))

    /**
     * `PUT /admin/settings` — partial update, owner only. Only the non-null
     * fields are sent, so a screen can save one value without racing others.
     */
    suspend fun updateAdminSettings(
        name: String? = null,
        memberCap: Int? = null,
        registration: String? = null,
        inviteCode: String? = null,
        retentionDays: Int? = null,
    ): AdminSettings {
        val body = JSONObject()
        if (name != null) body.put("name", name)
        if (memberCap != null) body.put("memberCap", memberCap)
        if (registration != null) body.put("registration", registration)
        if (inviteCode != null) body.put("inviteCode", inviteCode)
        if (retentionDays != null) body.put("retentionDays", retentionDays)
        return AdminSettings.fromJson(parseObject(call("PUT", "/admin/settings", body)))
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
    suspend fun upload(
        filename: String,
        mime: String,
        bytes: ByteArray,
        onProgress: ((Float) -> Unit)? = null,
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
                    UploadDto.fromJson(parseObject(text))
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
    suspend fun downloadUpload(uploadId: String): ByteArray = withContext(Dispatchers.IO) {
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
    suspend fun posts(limit: Int = 50): List<PostDto> =
        parseArray(call("GET", "/posts", query = mapOf("limit" to limit.toString())))
            .toJsonObjects()
            .map(PostDto::fromJson)

    /** `POST /posts` — text and/or one uploaded attachment. */
    suspend fun createPost(text: String, attachmentId: String? = null): PostDto {
        val body = JSONObject().put("text", text)
        if (attachmentId != null) body.put("attachmentId", attachmentId)
        return PostDto.fromJson(parseObject(call("POST", "/posts", body)))
    }

    /** `PATCH /posts/:id` — author only; partial text / archived update. */
    suspend fun updatePost(postId: String, text: String? = null, archived: Boolean? = null): PostDto {
        val body = JSONObject()
        if (text != null) body.put("text", text)
        if (archived != null) body.put("archived", archived)
        return PostDto.fromJson(parseObject(call("PATCH", "/posts/$postId", body)))
    }

    /** `DELETE /posts/:id` — author only (physical delete). */
    suspend fun deletePost(postId: String) {
        call("DELETE", "/posts/$postId")
    }

    // -- Devices --------------------------------------------------------------

    /** `GET /devices` — every device of the current account, `current` flagged. */
    suspend fun devices(): List<DeviceDto> =
        parseArray(call("GET", "/devices")).toJsonObjects().map(DeviceDto::fromJson)

    /** `DELETE /devices/:id` — revoking the current device logs this token out. */
    suspend fun revokeDevice(deviceId: String) {
        call("DELETE", "/devices/$deviceId")
    }

    /** `DELETE /devices?scope=others` — log every other device out. */
    suspend fun revokeOtherDevices() {
        call("DELETE", "/devices", query = mapOf("scope" to "others"))
    }

    // -- Read receipts / presence (task-15 contract) --------------------------

    /** `POST /rooms/:id/read` — monotonic per-user read cursor. */
    suspend fun markRead(roomId: String, lastSeq: Long) {
        call("POST", "/rooms/$roomId/read", JSONObject().put("lastSeq", lastSeq))
    }

    /** `GET /rooms/:id/reads` — every member's last read seq. */
    suspend fun roomReads(roomId: String): List<ReadStateDto> =
        parseArray(call("GET", "/rooms/$roomId/reads")).toJsonObjects().map(ReadStateDto::fromJson)

    /** `GET /rooms/:id/presence` — ids of online members (tolerant parser). */
    suspend fun roomPresence(roomId: String): Set<String> =
        parsePresence(call("GET", "/rooms/$roomId/presence"))

    /** `GET /presence?ids=` — online flags for the given user ids. */
    suspend fun presenceOf(ids: List<String>): Set<String> {
        if (ids.isEmpty()) return emptySet()
        return parsePresence(call("GET", "/presence", query = mapOf("ids" to ids.joinToString(","))))
    }

    // -- Room members (task-15 contract) --------------------------------------

    /** `GET /rooms/:id/members` — members of one room. */
    suspend fun roomMembers(roomId: String): List<RoomMember> =
        parseMembers(call("GET", "/rooms/$roomId/members"))

    /** `POST /rooms/:id/members` — add a friend by nickname (admin only). */
    suspend fun addRoomMember(roomId: String, nickname: String): RoomDto? {
        val body = JSONObject().put("nickname", nickname)
        return parseRoomOrNull(call("POST", "/rooms/$roomId/members", body))
    }

    /** `DELETE /rooms/:id/members/:nickname` — remove a member (admin only). */
    suspend fun removeRoomMember(roomId: String, nickname: String): RoomDto? =
        parseRoomOrNull(call("DELETE", "/rooms/$roomId/members/$nickname"))

    /** `DELETE /rooms/:id/members/me` — leave a channel/group. */
    suspend fun leaveRoom(roomId: String) {
        call("DELETE", "/rooms/$roomId/members/me")
    }

    // -- Account profile (task-15 contract) -----------------------------------

    /** `PATCH /users/me` — rename the current account (unique, ≤32 chars). */
    suspend fun patchNickname(nickname: String): UserInfo =
        UserInfo.fromJson(parseObject(call("PATCH", "/users/me", JSONObject().put("nickname", nickname))))

    // -- Friends verification / blocks (task-15 contract) ---------------------

    /** `GET /friends` — accepted friends of the current account. */
    suspend fun friends(): List<FriendDto> =
        parseArray(call("GET", "/friends")).toJsonObjects().map(FriendDto::fromJson)

    /** `GET /friend-requests?direction=in|out` — verification requests. */
    suspend fun friendRequests(direction: String = "in"): List<FriendRequestDto> =
        parseArray(call("GET", "/friend-requests", query = mapOf("direction" to direction)))
            .toJsonObjects()
            .map { FriendRequestDto.fromJson(it, fallbackDirection = direction) }

    /** `POST /friend-requests` — send a verification request by nickname. */
    suspend fun sendFriendRequest(nickname: String, message: String? = null): FriendRequestDto {
        val body = JSONObject().put("nickname", nickname)
        if (!message.isNullOrBlank()) body.put("message", message)
        return FriendRequestDto.fromJson(parseObject(call("POST", "/friend-requests", body)))
    }

    /** `POST /friend-requests/:id/accept` — receiver only. */
    suspend fun acceptFriendRequest(requestId: String) {
        call("POST", "/friend-requests/$requestId/accept", JSONObject())
    }

    /** `POST /friend-requests/:id/reject` — receiver only. */
    suspend fun rejectFriendRequest(requestId: String) {
        call("POST", "/friend-requests/$requestId/reject", JSONObject())
    }

    /** `DELETE /friends/:nickname` — both directions are removed. */
    suspend fun deleteFriend(nickname: String) {
        call("DELETE", "/friends/$nickname")
    }

    /** `PATCH /friends/:nickname` — set a remark for a friend. */
    suspend fun updateFriendRemark(nickname: String, remark: String?): FriendDto =
        FriendDto.fromJson(
            parseObject(call("PATCH", "/friends/$nickname", JSONObject().put("remark", remark ?: ""))),
        )

    /** `GET /blocks` — accounts this user blocked. */
    suspend fun blocks(): List<FriendDto> =
        parseArray(call("GET", "/blocks")).toJsonObjects().map(FriendDto::fromJson)

    /** `POST /blocks` — block an account by nickname. */
    suspend fun blockUser(nickname: String) {
        call("POST", "/blocks", JSONObject().put("nickname", nickname))
    }

    /** `DELETE /blocks/:nickname` — unblock. */
    suspend fun unblockUser(nickname: String) {
        call("DELETE", "/blocks/$nickname")
    }

    // -- Internals ------------------------------------------------------------

    private suspend fun call(
        method: String,
        path: String,
        body: JSONObject? = null,
        authenticated: Boolean = true,
        query: Map<String, String> = emptyMap(),
    ): String = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url(buildUrl(path, query))
            .header("Accept", "application/json")
        if (authenticated) {
            tokenProvider()?.takeIf { it.isNotBlank() }?.let {
                builder.header("Authorization", "Bearer $it")
            }
        }
        val requestBody = body?.toString()?.toRequestBody(JSON_MEDIA)
        when (method) {
            "GET" -> builder.get()
            "POST" -> builder.post(requestBody ?: EMPTY_JSON.toString().toRequestBody(JSON_MEDIA))
            "PUT" -> builder.put(requestBody ?: EMPTY_JSON.toString().toRequestBody(JSON_MEDIA))
            "PATCH" -> builder.patch(requestBody ?: EMPTY_JSON.toString().toRequestBody(JSON_MEDIA))
            "DELETE" -> if (requestBody != null) builder.delete(requestBody) else builder.delete()
            else -> throw IllegalArgumentException("unsupported method $method")
        }
        try {
            val started = System.currentTimeMillis()
            client.newCall(builder.build()).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    AppLog.network(method, path, response.code, System.currentTimeMillis() - started)
                    throw parseError(
                        response.code,
                        text,
                        retryAfterSeconds = response.header("Retry-After")?.toIntOrNull() ?: 0,
                    )
                }
                AppLog.network(method, path, response.code, System.currentTimeMillis() - started)
                text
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
        return if (json.optString("id", "").isNotBlank()) RoomDto.fromJson(json) else null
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
        return objects.map { RoomMember.fromJson(it) }.filter { it.id.isNotBlank() || it.nickname.isNotBlank() }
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

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val EMPTY_JSON = JSONObject()

        /** Refuse to pull a huge attachment into memory (the backend cap is 10 MB). */
        private const val MAX_DOWNLOAD_BYTES = 12L * 1024 * 1024

        /** Upload attempts including the first one (transport/429/5xx are retried). */
        private const val UPLOAD_ATTEMPTS = 3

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
