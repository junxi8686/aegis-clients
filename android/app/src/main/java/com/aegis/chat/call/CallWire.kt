package com.aegis.chat.call

import com.aegis.chat.net.IceCandidateDto
import com.aegis.chat.net.ServerEvent
import kotlinx.coroutines.flow.Flow
import org.json.JSONObject

/**
 * Builds the WebSocket call frames documented in server/README.md. The server
 * only relays these fields, so they are kept exactly as the contract says:
 * `toUserId`, `callId`, optional `sdp` / `candidate`.
 */
object CallWire {

    fun offer(toUserId: String, callId: String, sdp: String): JSONObject =
        base("call:offer", toUserId, callId).put("sdp", sdp)

    fun answer(toUserId: String, callId: String, sdp: String): JSONObject =
        base("call:answer", toUserId, callId).put("sdp", sdp)

    fun ice(toUserId: String, callId: String, candidate: IceCandidateDto): JSONObject {
        val json = JSONObject()
            .put("candidate", candidate.candidate)
            .put("sdpMid", candidate.sdpMid ?: "")
            .put("sdpMLineIndex", candidate.sdpMLineIndex)
        return base("call:ice", toUserId, callId).put("candidate", json)
    }

    fun hangup(toUserId: String, callId: String): JSONObject =
        base("call:hangup", toUserId, callId)

    fun busy(toUserId: String, callId: String): JSONObject =
        base("call:busy", toUserId, callId)

    fun reject(toUserId: String, callId: String): JSONObject =
        base("call:reject", toUserId, callId)

    private fun base(type: String, toUserId: String, callId: String): JSONObject =
        JSONObject()
            .put("t", type)
            .put("toUserId", toUserId)
            .put("callId", callId)
}

/** The bridge between [CallController] and the live chat WebSocket. */
interface CallTransport {
    val myUserId: String
    val isConnected: Boolean

    /** Call frames received from the server (offer/answer/ice/…/unavailable). */
    val events: Flow<ServerEvent>

    /** Sends one call frame; false when the socket is not open (reconnecting). */
    fun send(frame: JSONObject): Boolean
}

/**
 * Thin adapter over `ChatSession`: the session owns the WebSocket, so it only
 * exposes "send one frame" and the call-event flow.
 */
class SessionCallTransport(
    override val myUserId: String,
    private val connected: () -> Boolean,
    private val sender: (JSONObject) -> Boolean,
    override val events: Flow<ServerEvent>,
) : CallTransport {
    override val isConnected: Boolean get() = connected()
    override fun send(frame: JSONObject): Boolean = sender(frame)
}
