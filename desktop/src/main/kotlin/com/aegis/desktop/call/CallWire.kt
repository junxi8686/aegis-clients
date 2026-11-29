package com.aegis.desktop.call

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Builds the WebSocket call frames documented in `server/README.md`
 * (`call:offer/answer/ice/hangup/busy/reject`), exactly like the Android
 * client's `CallWire` — the server only relays `toUserId`, `callId` and the
 * optional `sdp` / `candidate`, so the field names are part of the contract.
 *
 * The desktop client speaks kotlinx.serialization JSON instead of org.json
 * (the desktop WebSocket already serialises with it), hence `JsonObject` here.
 */
object CallWire {

    fun offer(toUserId: String, callId: String, sdp: String): JsonObject =
        sdpFrame("call:offer", toUserId, callId, sdp)

    fun answer(toUserId: String, callId: String, sdp: String): JsonObject =
        sdpFrame("call:answer", toUserId, callId, sdp)

    fun ice(toUserId: String, callId: String, candidate: IceCandidateDto): JsonObject =
        buildJsonObject {
            put("t", "call:ice")
            put("toUserId", toUserId)
            put("callId", callId)
            putJsonObject("candidate") {
                put("candidate", candidate.candidate)
                put("sdpMid", candidate.sdpMid ?: "")
                put("sdpMLineIndex", candidate.sdpMLineIndex)
            }
        }

    fun hangup(toUserId: String, callId: String): JsonObject =
        base("call:hangup", toUserId, callId)

    fun busy(toUserId: String, callId: String): JsonObject =
        base("call:busy", toUserId, callId)

    fun reject(toUserId: String, callId: String): JsonObject =
        base("call:reject", toUserId, callId)

    fun unavailable(toUserId: String, callId: String, code: String): JsonObject =
        buildJsonObject {
            put("t", "call:unavailable")
            put("toUserId", toUserId)
            put("callId", callId)
            put("code", code)
        }

    private fun sdpFrame(type: String, toUserId: String, callId: String, sdp: String): JsonObject =
        buildJsonObject {
            put("t", type)
            put("toUserId", toUserId)
            put("callId", callId)
            put("sdp", sdp)
        }

    private fun base(type: String, toUserId: String, callId: String): JsonObject =
        buildJsonObject {
            put("t", type)
            put("toUserId", toUserId)
            put("callId", callId)
        }
}

/**
 * The bridge between [CallController] and the live chat WebSocket.
 *
 * Unlike Android (which reads `transport.events`), the desktop controller is
 * fed by [com.aegis.desktop.AppState] through [CallController.handleServerEvent]:
 * the WebSocket there is a cold `callbackFlow`, and collecting it twice would
 * open two sockets.
 */
interface CallTransport {
    val myUserId: String
    val isConnected: Boolean

    /** Sends one call frame; false when the socket is not open (reconnecting). */
    fun send(frame: JsonObject): Boolean
}

/** Thin adapter over `WsClient`: the session owns the socket, this only sends. */
class SessionCallTransport(
    override val myUserId: String,
    private val connected: () -> Boolean,
    private val sender: (JsonObject) -> Boolean,
) : CallTransport {
    override val isConnected: Boolean get() = connected()
    override fun send(frame: JsonObject): Boolean = sender(frame)
}
