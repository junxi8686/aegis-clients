package com.aegis.desktop.net

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import kotlin.math.min
import com.aegis.desktop.call.IceCandidateDto
import kotlin.random.Random

/** Typed events pushed by the server over `/ws?token=…` (same set the Android client parses). */
sealed interface ServerEvent {
    data class Connected(val reconnected: Boolean) : ServerEvent
    data class Message(val message: MessageDto) : ServerEvent
    data class Edited(val message: MessageDto) : ServerEvent
    data class Deleted(val messageId: String, val roomId: String, val scope: String) : ServerEvent
    data class Pinned(val message: MessageDto, val pinned: Boolean) : ServerEvent
    data class Read(val roomId: String, val userId: String, val lastSeq: Long) : ServerEvent
    data class Presence(val userId: String, val online: Boolean) : ServerEvent
    data class Members(val roomId: String, val members: List<RoomMember>) : ServerEvent
    data class RoomDeleted(val roomId: String) : ServerEvent
    data class Error(val code: String, val message: String) : ServerEvent
    data class Disconnected(val reason: String?) : ServerEvent

    /**
     * One relayed call frame (`call:offer/answer/ice/hangup/busy/reject`).
     * Field names are the server contract shared with the Android client; only
     * `call:answer` carries `sdp` and only `call:ice` carries `candidate`.
     */
    data class Call(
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
    ) : ServerEvent
}

/**
 * WebSocket client for the Aegis backend.
 *
 * `events()` is a cold flow: collecting it opens `ws(s)://host/ws?token=…` and
 * emits every parsed event. Failures schedule an exponential-backoff reconnect
 * (1s → 2s → … capped at 30s, plus jitter); cancelling the collection closes
 * the socket.
 */
class WsClient(
    baseUrl: String,
    private val tokenProvider: () -> String?,
) {
    private val wsUrl: String = EndpointParser.parse(baseUrl)?.wsUrl
        ?: throw IllegalArgumentException("invalid server address: $baseUrl")

    /** OkHttp only understands http/https URLs; it upgrades them to WebSocket. */
    private val wsHttpUrl = run {
        val httpized = when {
            wsUrl.startsWith("wss:", ignoreCase = true) -> "https:" + wsUrl.substring(4)
            wsUrl.startsWith("ws:", ignoreCase = true) -> "http:" + wsUrl.substring(3)
            else -> wsUrl
        }
        httpized.toHttpUrl()
    }

    @Volatile
    private var socket: WebSocket? = null

    /** Sends one frame; false when the socket is not open yet. */
    fun send(json: JsonObject): Boolean = socket?.send(json.toString()) ?: false

    fun sendRead(roomId: String, lastSeq: Long): Boolean = send(
        buildJsonObject {
            put("t", "read")
            put("roomId", roomId)
            put("lastSeq", lastSeq)
        },
    )

    fun isOpen(): Boolean = socket != null

    fun close() {
        val current = socket
        socket = null
        current?.close(1000, null)
    }

    fun events(): Flow<ServerEvent> = callbackFlow {
        var stopped = false
        var attempt = 0
        var everConnected = false
        var reconnectScheduled = false
        var connect: () -> Unit = {}

        fun scheduleReconnect() {
            if (stopped || !isActive || reconnectScheduled) return
            reconnectScheduled = true
            attempt += 1
            val baseDelay = min(30_000L, 1_000L shl min(attempt - 1, 5))
            val jitter = Random.nextLong(0L, baseDelay / 4 + 1L)
            launch {
                delay(baseDelay + jitter)
                reconnectScheduled = false
                if (!stopped && isActive) connect()
            }
        }

        connect = {
            if (!stopped && isActive) {
                val token = tokenProvider()
                if (token.isNullOrBlank()) {
                    scheduleReconnect()
                } else {
                    val url = wsHttpUrl.newBuilder().addQueryParameter("token", token).build()
                    socket = ApiClient.webSocketClient.newWebSocket(
                        Request.Builder().url(url).build(),
                        object : WebSocketListener() {
                            override fun onOpen(webSocket: WebSocket, response: Response) {
                                attempt = 0
                                socket = webSocket
                                trySend(ServerEvent.Connected(reconnected = everConnected))
                                everConnected = true
                            }

                            override fun onMessage(webSocket: WebSocket, text: String) {
                                parseEvent(text)?.let { trySend(it) }
                            }

                            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                                webSocket.close(1000, null)
                            }

                            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                                if (socket === webSocket) socket = null
                                trySend(ServerEvent.Disconnected(reason.ifBlank { "连接已关闭" }))
                                scheduleReconnect()
                            }

                            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                                if (socket === webSocket) socket = null
                                trySend(ServerEvent.Disconnected(t.message ?: "连接失败"))
                                scheduleReconnect()
                            }
                        },
                    )
                }
            }
        }

        connect()
        awaitClose {
            stopped = true
            socket?.cancel()
            socket = null
        }
    }

    companion object {
        /** Parses one text frame; null for `pong` and unknown frames. */
        fun parseEvent(text: String): ServerEvent? = try {
            val json = AegisJson.parseToJsonElement(text).jsonObject
            when (json["t"]?.jsonPrimitive?.contentOrNull) {
                null, "pong" -> null
                "message" -> json["message"]?.let {
                    ServerEvent.Message(AegisJson.decodeFromJsonElement(MessageDto.serializer(), it))
                }
                "edited" -> json["message"]?.let {
                    ServerEvent.Edited(AegisJson.decodeFromJsonElement(MessageDto.serializer(), it))
                }
                "deleted" -> ServerEvent.Deleted(
                    messageId = json["messageId"]?.jsonPrimitive?.contentOrNull ?: "",
                    roomId = json["roomId"]?.jsonPrimitive?.contentOrNull ?: "",
                    scope = json["scope"]?.jsonPrimitive?.contentOrNull ?: "me",
                )
                "pinned", "unpinned" -> json["message"]?.let {
                    ServerEvent.Pinned(
                        AegisJson.decodeFromJsonElement(MessageDto.serializer(), it),
                        pinned = json["t"]?.jsonPrimitive?.contentOrNull == "pinned",
                    )
                }
                "read" -> ServerEvent.Read(
                    roomId = json.string("roomId"),
                    userId = json.string("userId"),
                    lastSeq = json["lastSeq"]?.jsonPrimitive?.longOrNull ?: 0L,
                )
                "presence" -> ServerEvent.Presence(
                    userId = json.string("userId"),
                    online = json["online"]?.jsonPrimitive?.booleanOrNull ?: false,
                )
                "members" -> ServerEvent.Members(
                    roomId = json.string("roomId"),
                    members = (json["members"] as? kotlinx.serialization.json.JsonArray)
                        ?.mapNotNull { element ->
                            runCatching {
                                AegisJson.decodeFromJsonElement(RoomMember.serializer(), element)
                            }.getOrNull()
                        }.orEmpty(),
                )
                "room_deleted" -> ServerEvent.RoomDeleted(json.string("roomId"))
                "call:offer", "call:answer", "call:ice", "call:hangup", "call:busy", "call:reject" ->
                    ServerEvent.Call(
                        type = json.string("t"),
                        callId = json.string("callId"),
                        fromUserId = json.string("fromUserId"),
                        toUserId = json.string("toUserId"),
                        sdp = json["sdp"]?.jsonPrimitive?.contentOrNull,
                        candidate = (json["candidate"] as? JsonObject)?.let { candidate ->
                            IceCandidateDto(
                                candidate = candidate.string("candidate"),
                                sdpMid = candidate["sdpMid"]?.jsonPrimitive?.contentOrNull,
                                sdpMLineIndex = candidate["sdpMLineIndex"]?.jsonPrimitive?.intOrNull ?: 0,
                            )
                        },
                    )
                "call:unavailable" -> ServerEvent.CallUnavailable(
                    callId = json.string("callId"),
                    toUserId = json.string("toUserId"),
                    code = json.string("code"),
                )
                "error" -> ServerEvent.Error(json.string("code", "ERROR"), json.string("message"))
                else -> null
            }
        } catch (_: Exception) {
            ServerEvent.Error("BAD_FRAME", "无法解析服务器事件")
        }

        private fun JsonObject.string(key: String, fallback: String = ""): String =
            this[key]?.jsonPrimitive?.contentOrNull ?: fallback

        @Suppress("unused")
        private fun JsonObject.int(key: String): Int? = this[key]?.let { it as? JsonPrimitive }?.intOrNull
    }
}
