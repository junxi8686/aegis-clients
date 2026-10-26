package com.aegis.chat.net

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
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
import kotlin.math.min
import kotlin.random.Random
import javax.net.ssl.SSLException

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

    /** Read receipts: [userId]'s cursor advanced to [lastSeq] in [roomId]. */
    data class Read(val roomId: String, val userId: String, val lastSeq: Long) : ServerEvent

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

    /** An outgoing/incoming request was accepted/rejected; refresh lists at once. */
    data class FriendUpdate(val request: FriendRequestDto) : ServerEvent

    /** A pending join request for a room this account administers (1.8.0). */
    data class JoinRequestEvent(val request: JoinRequestDto) : ServerEvent

    /** Owner transfer: the server owner changed while this client is online. */
    data class ServerOwnerChanged(val ownerId: String, val ownerNickname: String) : ServerEvent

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
 * WebSocket client for the M1 backend.
 *
 * `events()` is a cold flow: collecting it opens `ws(s)://host/ws?token=…` and
 * emits every parsed server event. On any failure it reconnects with
 * exponential backoff (1s → 2s → … capped at 30s, plus jitter). Cancelling the
 * collection closes the socket and stops the reconnect loop.
 */
class WsClient(
    baseUrl: String,
    private val client: OkHttpClient = ApiClient.webSocketClient(baseUrl),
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

    /** Closes the socket; the collector will not auto-reconnect after this. */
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
        // Declared before use so the reconnect loop can call it; assigned below.
        var connect: () -> Unit = {}

        fun scheduleReconnect() {
            if (stopped || !isActive || reconnectScheduled) return
            reconnectScheduled = true
            attempt += 1
            // 1s, 2s, 4s, 8s, 16s, then 30s cap.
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
                    // Not logged in yet: retry later rather than hammering the server.
                    scheduleReconnect()
                } else {
                    val url = wsHttpUrl.newBuilder()
                        .addQueryParameter("token", token)
                        .build()
                    val request = Request.Builder().url(url).build()
                    socket = client.newWebSocket(request, object : WebSocketListener() {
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
    }

    companion object {
        /** Parses one text frame. Returns null for `pong` and unknown frames. */
        fun parseEvent(text: String): ServerEvent? = try {
            val json = JSONObject(text)
            when (json.optString("t")) {
                "pong" -> null
                "message" -> json.optJSONObject("message")
                    ?.let { ServerEvent.Message(MessageDto.fromJson(it)) }
                "edited" -> json.optJSONObject("message")
                    ?.let { ServerEvent.Edited(MessageDto.fromJson(it)) }
                "deleted" -> ServerEvent.Deleted(
                    messageId = json.optString("messageId", ""),
                    roomId = json.optString("roomId", ""),
                    scope = json.optString("scope", "me"),
                    actorId = json.optText("userId") ?: json.optText("senderId"),
                )
                "pinned" -> json.optJSONObject("message")
                    ?.let { ServerEvent.Pinned(MessageDto.fromJson(it), pinned = true) }
                "unpinned" -> json.optJSONObject("message")
                    ?.let { ServerEvent.Pinned(MessageDto.fromJson(it), pinned = false) }
                "read" -> ServerEvent.Read(
                    roomId = json.optString("roomId", ""),
                    userId = json.optString("userId", ""),
                    lastSeq = json.optLong("lastSeq", 0L),
                )
                "presence" -> ServerEvent.Presence(
                    userId = json.optString("userId", ""),
                    online = json.optBoolean("online", false),
                )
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
                        room = RoomDto.fromJson(room),
                    )
                }
                "room_deleted" -> ServerEvent.RoomDeleted(json.optString("roomId", ""))
                "friend_request" -> json.optJSONObject("request")
                    ?.let { ServerEvent.FriendRequest(FriendRequestDto.fromJson(it)) }
                "friend_update" -> json.optJSONObject("request")
                    ?.let { ServerEvent.FriendUpdate(FriendRequestDto.fromJson(it)) }
                "join_request" -> json.optJSONObject("request")
                    ?.let { ServerEvent.JoinRequestEvent(JoinRequestDto.fromJson(it)) }
                "server_owner_changed" -> ServerEvent.ServerOwnerChanged(
                    ownerId = json.optString("ownerId", ""),
                    ownerNickname = json.optString("ownerNickname", ""),
                )
                "call:offer", "call:answer", "call:ice", "call:hangup", "call:busy", "call:reject" ->
                    ServerEvent.CallSignal(
                        type = json.optString("t"),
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
        } catch (_: JSONException) {
            ServerEvent.Error("BAD_FRAME", "无法解析服务器事件")
        }

        /** Member objects from the server use `{id,nickname[,online][,role]}` or `{userId,name}`. */
        fun parseMember(json: JSONObject?): RoomMember {
            if (json == null) return RoomMember("", "")
            return RoomMember(
                id = json.optString("id", json.optString("userId", "")),
                nickname = json.optString("nickname", json.optString("name", "")),
                online = json.optBoolean("online", false),
                role = json.optString("role", RoomMember.ROLE_MEMBER),
            )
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
