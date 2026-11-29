package com.aegis.desktop.net

import com.aegis.chat.net.ApiException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

// `ApiException` is `shared`'s (`com.aegis.chat.net.ApiException`, imported above),
// not a desktop copy: the type is wire-level, not transport-level, and shared's
// version is a strict superset (adds `retryAfterSeconds`, `isUnauthorized` /
// `isTransport` / `isUnsupportedEndpoint` and `userMessage()`), so every call site
// in this module is source-compatible. What stays here is only the *transport*:
// OkHttp + `java.io` / `java.util.concurrent` error mapping and the kotlinx JSON
// wiring — the part that has no `commonMain` equivalent.

/**
 * Suspend wrapper over the Aegis REST API (`<baseUrl>/api/v1`).
 *
 * Mirrors `android/.../net/ApiClient.kt`: same paths, same bodies, same
 * error mapping. `tokenProvider` is read per request so a re-login keeps the
 * same instance usable.
 */
class ApiClient(
    baseUrl: String,
    private val tokenProvider: () -> String? = { null },
    private val client: OkHttpClient = sharedClient,
) {
    private val rootUrl: String = baseUrl.trim().trimEnd('/')
    private val apiRoot: String = "$rootUrl/api/v1"

    suspend fun serverInfo(): ServerInfo =
        decode(call("GET", "/server/info", authenticated = false), ServerInfo.serializer())

    suspend fun login(
        nickname: String,
        password: String,
        deviceId: String? = null,
        deviceName: String? = null,
    ): AuthResult {
        val body = buildJsonObject {
            put("nickname", nickname)
            put("password", password)
            if (!deviceId.isNullOrBlank()) put("deviceId", deviceId)
            if (!deviceName.isNullOrBlank()) put("deviceName", deviceName)
        }
        return decode(call("POST", "/auth/login", body, authenticated = false), AuthResult.serializer())
    }

    suspend fun register(
        nickname: String,
        password: String,
        inviteCode: String? = null,
        deviceId: String? = null,
        deviceName: String? = null,
        publicKey: String? = null,
    ): AuthResult {
        val body = buildJsonObject {
            put("nickname", nickname)
            put("password", password)
            if (!inviteCode.isNullOrBlank()) put("inviteCode", inviteCode)
            if (!deviceId.isNullOrBlank()) put("deviceId", deviceId)
            if (!deviceName.isNullOrBlank()) put("deviceName", deviceName)
            if (!publicKey.isNullOrBlank()) put("publicKey", publicKey)
        }
        return decode(call("POST", "/auth/register", body, authenticated = false), AuthResult.serializer())
    }

    /** `GET /rooms` — every room this account belongs to. */
    suspend fun rooms(): List<RoomDto> = decode(
        call("GET", "/rooms"),
        kotlinx.serialization.builtins.ListSerializer(RoomDto.serializer()),
    )

    /** `GET /rooms/:id/messages?afterSeq=&limit=` */
    suspend fun messages(roomId: String, afterSeq: Long = 0L, limit: Int = 50): MessagesPage =
        decode(
            call(
                "GET", "/rooms/$roomId/messages",
                query = linkedMapOf("afterSeq" to afterSeq.toString(), "limit" to limit.toString()),
            ),
            MessagesPage.serializer(),
        )

    /** `POST /rooms/:id/messages`; [clientMsgId] keeps retries idempotent. */
    suspend fun sendMessage(
        roomId: String,
        text: String,
        clientMsgId: String,
        enc: MessageEnc? = null,
        replyToId: String? = null,
    ): MessageDto {
        val body = buildJsonObject {
            put("text", text)
            put("clientMsgId", clientMsgId)
            if (replyToId != null) put("replyToId", replyToId)
            if (enc != null) put("enc", AegisJson.encodeToJsonElement(MessageEnc.serializer(), enc))
        }
        return decode(call("POST", "/rooms/$roomId/messages", body), MessageDto.serializer())
    }

    /** `POST /rooms/:id/read` — read receipt for this account. */
    suspend fun markRead(roomId: String, lastSeq: Long) {
        call("POST", "/rooms/$roomId/read", buildJsonObject { put("lastSeq", lastSeq) })
    }

    /** `GET /rooms/:id/keys` — this account's own HPKE-wrapped room keys. */
    suspend fun roomKeys(roomId: String): RoomKeysDto =
        decode(call("GET", "/rooms/$roomId/keys"), RoomKeysDto.serializer())

    /** `PUT /rooms/:id/keys` — publish the wrapped keys for one epoch. */
    suspend fun putRoomKeys(roomId: String, epoch: Int, wrapped: Map<String, String>): Int {
        val body = buildJsonObject {
            put("epoch", epoch)
            put(
                "wrapped",
                kotlinx.serialization.json.JsonObject(wrapped.mapValues { (_, value) ->
                    kotlinx.serialization.json.JsonPrimitive(value)
                }),
            )
        }
        val answer = call("PUT", "/rooms/$roomId/keys", body)
        return AegisJson.parseToJsonElement(answer).let { element ->
            (element as? JsonObject)?.get("epoch")?.toString()?.trim('"')?.toIntOrNull() ?: epoch
        }
    }

    /** `GET /users/:nickname/publicKey` — the peer's HPKE identity public keyset. */
    suspend fun userPublicKey(nickname: String): String? {
        val answer = call("GET", "/users/$nickname/publicKey")
        val element = AegisJson.parseToJsonElement(answer) as? JsonObject ?: return null
        return element["publicKey"]?.toString()?.trim('"')?.takeIf { it.isNotBlank() && it != "null" }
    }

    /** `GET /rooms/:id/members` — the server's authoritative member snapshot. */
    suspend fun roomMembers(roomId: String): List<RoomMember> = decode(
        call("GET", "/rooms/$roomId/members"),
        kotlinx.serialization.builtins.ListSerializer(RoomMember.serializer()),
    )

    // -- internals ------------------------------------------------------------

    private suspend fun call(
        method: String,
        path: String,
        body: JsonObject? = null,
        authenticated: Boolean = true,
        query: Map<String, String> = emptyMap(),
    ): String = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url(buildUrl(path, query))
            .header("Accept", "application/json")
        if (authenticated) {
            tokenProvider()?.takeIf { it.isNotBlank() }?.let { builder.header("Authorization", "Bearer $it") }
        }
        val requestBody = (body?.toString() ?: "{}").toRequestBody(JSON_MEDIA)
        when (method) {
            "GET" -> builder.get()
            "POST" -> builder.post(requestBody)
            "PUT" -> builder.put(requestBody)
            "PATCH" -> builder.patch(requestBody)
            "DELETE" -> builder.delete()
            else -> throw IllegalArgumentException("unsupported method $method")
        }
        try {
            client.newCall(builder.build()).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw parseError(response.code, text)
                text
            }
        } catch (e: ApiException) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw ApiException("TIMEOUT", "服务器响应超时", cause = e)
        } catch (e: IOException) {
            throw ApiException("NETWORK", "无法连接服务器：${e.message ?: "网络错误"}", cause = e)
        }
    }

    private fun buildUrl(path: String, query: Map<String, String>): HttpUrl {
        val builder = "$apiRoot/".toHttpUrl().newBuilder()
        path.trim('/').split('/').filter { it.isNotEmpty() }.forEach(builder::addPathSegment)
        query.forEach { (key, value) -> builder.addQueryParameter(key, value) }
        return builder.build()
    }

    private inline fun <T> decode(text: String, serializer: kotlinx.serialization.DeserializationStrategy<T>): T =
        try {
            AegisJson.decodeFromString(serializer, text)
        } catch (e: Exception) {
            throw ApiException("BAD_RESPONSE", "服务器返回了无法解析的数据", cause = e)
        }

    private fun parseError(status: Int, text: String): ApiException {
        var code = defaultCode(status)
        var message = "HTTP $status"
        runCatching {
            val detail = AegisJson.decodeFromString(ApiErrorBody.serializer(), text).error
            if (detail != null) {
                code = detail.code.ifBlank { code }
                message = detail.message.ifBlank { message }
            }
        }.onFailure {
            if (text.isNotBlank()) message = text.take(200)
        }
        return ApiException(code, message, status)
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

        /** Shared connection pool for REST; the WebSocket has its own long-lived client. */
        val sharedClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .writeTimeout(25, TimeUnit.SECONDS)
                .callTimeout(35, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build()
        }

        /** WebSocket client: no read/ call timeout, keep-alive pings instead. */
        val webSocketClient: OkHttpClient by lazy {
            sharedClient.newBuilder()
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .callTimeout(0, TimeUnit.MILLISECONDS)
                .pingInterval(25, TimeUnit.SECONDS)
                .build()
        }
    }
}
