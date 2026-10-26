package com.aegis.chat.call

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.aegis.chat.net.IceCandidateDto
import com.aegis.chat.net.ServerEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * Orchestrates one 1:1 call end to end:
 *
 *  - signalling through [CallTransport] (the chat WebSocket);
 *  - the pure [CallStateMachine] for every state transition;
 *  - a [WebRtcEngine] for media (created lazily once permissions are granted);
 *  - [CallAudioRoute] (MODE_IN_COMMUNICATION / speaker) and
 *    [CallForegroundService] (Android 14 call foreground service).
 *
 * The controller is Compose-state (`state`, `elapsedSeconds`) so the call UI is
 * a pure function of it. It owns no global lifecycle: the host composable calls
 * [start] once and [release] on dispose.
 *
 * Known MVP limits: no renegotiation, no call waiting (a second offer gets
 * `call:busy`), no media reconnection after ICE failure, and no
 * persistence across process death.
 */
class CallController(
    private val context: Context,
    private val transport: CallTransport,
    private val scope: CoroutineScope,
    private val peerName: (String) -> String = { it },
    private val onNotice: (String) -> Unit = {},
    private val turn: WebRtcEngine.TurnConfig? = null,
) {
    var state by mutableStateOf(CallState())
        private set

    var elapsedSeconds by mutableStateOf(0L)
        private set

    /** Final duration shown on the end card (0 when the call never connected). */
    var lastDurationSeconds by mutableStateOf(0L)
        private set

    private var webRtc: WebRtcEngine? = null
    private val audioRoute = CallAudioRoute(context)

    private var eventJob: Job? = null
    private var timeoutJob: Job? = null
    private var tickerJob: Job? = null

    private var pendingOfferSdp: String? = null
    private var started = false

    /** Engine is exposed read-only so the call screen can attach video surfaces. */
    fun currentEngine(): WebRtcEngine? = webRtc

    /** Starts collecting call frames. Safe to call once per controller. */
    fun start() {
        if (started) return
        started = true
        eventJob = scope.launch {
            transport.events.collect { event -> handleEvent(event) }
        }
    }

    // -- Outgoing -------------------------------------------------------------

    fun startOutgoing(peerUserId: String, peerDisplayName: String, media: CallMedia) {
        if (state.isOngoing) {
            onNotice("当前已有通话进行中")
            return
        }
        if (!transport.isConnected) {
            onNotice("与服务器的连接还没就绪，暂时无法通话")
            return
        }
        val callId = newCallId()
        state = CallStateMachine.reduce(
            state,
            CallEvent.StartOutgoing(callId, peerUserId, peerDisplayName, media),
        )
        elapsedSeconds = 0L
        lastDurationSeconds = 0L
        CallForegroundService.start(context, peerDisplayName, media == CallMedia.Video)
        audioRoute.start(state.speakerOn)

        val engine = createEngine(callId, media) ?: return
        val videoStarted = try {
            engine.start()
        } catch (e: Exception) {
            endWithFailure(callId, "WebRTC 初始化失败：${e.message ?: e.javaClass.simpleName}")
            return
        }
        if (media == CallMedia.Video && !videoStarted) {
            downgradeToAudio(callId, engine)
        }

        engine.createOffer { sdp ->
            scope.launch {
                if (state.callId != callId || !state.isOngoing) return@launch
                if (sdp.isNullOrBlank()) {
                    endWithFailure(callId, "无法创建通话 Offer（WebRTC 协商失败）")
                    return@launch
                }
                if (!transport.send(CallWire.offer(peerUserId, callId, sdp))) {
                    endWithFailure(callId, "信令连接已断开，无法发起通话")
                    return@launch
                }
                armTimeout(OUTGOING_RING_TIMEOUT_MS) {
                    if (state.callId == callId && state.phase == CallPhase.Dialing) {
                        transport.send(CallWire.hangup(peerUserId, callId))
                        endCall(CallEvent.Timeout(callId))
                    }
                }
            }
        }
    }

    // -- Incoming -------------------------------------------------------------

    fun acceptIncoming(withVideo: Boolean = true) {
        val current = state
        if (current.phase != CallPhase.Ringing) return
        val offer = pendingOfferSdp
        if (offer.isNullOrBlank()) {
            onNotice("来电信息不完整，无法接听")
            rejectIncoming()
            return
        }
        val media = if (current.media == CallMedia.Video && withVideo) CallMedia.Video else CallMedia.Audio
        cancelTimeout()
        CallForegroundService.hideIncoming(context)
        CallForegroundService.start(context, current.peerName, media == CallMedia.Video)
        audioRoute.start(current.speakerOn && media == CallMedia.Video)
        if (media != current.media) {
            state = state.copy(media = CallMedia.Audio, cameraEnabled = false, speakerOn = false)
        }
        state = CallStateMachine.reduce(state, CallEvent.LocalAccept)

        val engine = createEngine(current.callId, media) ?: return
        val videoStarted = try {
            engine.start()
        } catch (e: Exception) {
            endWithFailure(current.callId, "WebRTC 初始化失败：${e.message ?: e.javaClass.simpleName}")
            return
        }
        if (media == CallMedia.Video && !videoStarted) {
            downgradeToAudio(current.callId, engine)
        }
        engine.acceptRemoteOffer(offer) { answer ->
            scope.launch {
                if (state.callId != current.callId || !state.isOngoing) return@launch
                if (answer.isNullOrBlank()) {
                    endWithFailure(current.callId, "无法创建通话 Answer（WebRTC 协商失败）")
                    return@launch
                }
                pendingOfferSdp = null
                if (!transport.send(CallWire.answer(current.peerUserId, current.callId, answer))) {
                    endWithFailure(current.callId, "信令连接已断开，无法接听")
                    return@launch
                }
                armTimeout(CONNECT_TIMEOUT_MS) {
                    if (state.callId == current.callId && state.phase == CallPhase.Connecting) {
                        endWithFailure(current.callId, "媒体连接超时（可能是 NAT/防火墙限制）")
                    }
                }
            }
        }
    }

    fun rejectIncoming() {
        val current = state
        if (current.phase != CallPhase.Ringing) return
        cancelTimeout()
        transport.send(CallWire.reject(current.peerUserId, current.callId))
        endCall(CallEvent.LocalReject)
    }

    // -- Controls -------------------------------------------------------------

    fun hangup() {
        val current = state
        when (current.phase) {
            CallPhase.Dialing -> transport.send(CallWire.hangup(current.peerUserId, current.callId))
            CallPhase.Ringing -> transport.send(CallWire.reject(current.peerUserId, current.callId))
            CallPhase.Connecting, CallPhase.Active ->
                transport.send(CallWire.hangup(current.peerUserId, current.callId))
            else -> Unit
        }
        if (!state.isOngoing) return
        cancelTimeout()
        endCall(CallEvent.LocalHangup)
    }

    fun dismissEnded() {
        if (!state.isEnded) return
        state = CallStateMachine.reduce(state, CallEvent.Dismiss)
        elapsedSeconds = 0L
    }

    fun toggleMute() {
        if (!state.isOngoing) return
        state = CallStateMachine.reduce(state, CallEvent.ToggleMute)
        webRtc?.setMicMuted(state.muted)
    }

    fun toggleSpeaker() {
        if (!state.isOngoing) return
        state = CallStateMachine.reduce(state, CallEvent.ToggleSpeaker)
        audioRoute.setSpeaker(state.speakerOn)
    }

    fun toggleCamera() {
        if (!state.isOngoing || state.media != CallMedia.Video) return
        state = CallStateMachine.reduce(state, CallEvent.ToggleCamera)
        webRtc?.setVideoEnabled(state.cameraEnabled)
    }

    fun switchCamera() {
        if (!state.isOngoing || state.media != CallMedia.Video) return
        val switched = webRtc?.switchCamera() == true
        if (switched) {
            state = CallStateMachine.reduce(state, CallEvent.SwitchCamera)
        } else {
            onNotice("当前设备无法切换摄像头")
        }
    }

    /** Called by the host when the chat WebSocket drops. */
    fun onSignalingLost() {
        val current = state
        if (!current.isOngoing) return
        endCall(CallEvent.SignalingLost(current.callId))
    }

    /** Stops everything and forgets the call; safe to call repeatedly. */
    fun release() {
        val current = state
        if (current.isOngoing) {
            if (current.phase == CallPhase.Ringing) {
                transport.send(CallWire.reject(current.peerUserId, current.callId))
            } else {
                transport.send(CallWire.hangup(current.peerUserId, current.callId))
            }
        }
        eventJob?.cancel()
        eventJob = null
        cleanupCall()
        state = CallState()
        elapsedSeconds = 0L
        started = false
    }

    // -- Signalling -----------------------------------------------------------

    private fun handleEvent(event: ServerEvent) {
        when (event) {
            is ServerEvent.CallSignal -> handleSignal(event)
            is ServerEvent.CallUnavailable -> {
                val current = state
                if (current.isOngoing && current.callId == event.callId) {
                    endCall(CallEvent.Unavailable(event.callId, event.code))
                }
            }

            else -> Unit
        }
    }

    private fun handleSignal(signal: ServerEvent.CallSignal) {
        when (signal.type) {
            "call:offer" -> onIncomingOffer(signal)
            "call:answer" -> {
                val current = state
                if (current.callId != signal.callId || current.phase != CallPhase.Dialing) return
                val sdp = signal.sdp
                if (sdp.isNullOrBlank()) {
                    endWithFailure(current.callId, "对方返回的 Answer 为空")
                    return
                }
                cancelTimeout()
                webRtc?.applyRemoteAnswer(sdp)
                state = CallStateMachine.reduce(state, CallEvent.RemoteAnswer(signal.callId))
                armTimeout(CONNECT_TIMEOUT_MS) {
                    if (state.callId == current.callId && state.phase == CallPhase.Connecting) {
                        endWithFailure(current.callId, "媒体连接超时（可能是 NAT/防火墙限制）")
                    }
                }
            }

            "call:ice" -> {
                val current = state
                val candidate = signal.candidate
                if (candidate != null && current.isOngoing && current.callId == signal.callId) {
                    webRtc?.addRemoteIce(candidate)
                }
            }

            "call:hangup" -> {
                val current = state
                if (current.isOngoing && current.callId == signal.callId) {
                    cancelTimeout()
                    endCall(CallEvent.RemoteHangup(signal.callId))
                }
            }

            "call:reject" -> {
                val current = state
                if (current.phase == CallPhase.Dialing && current.callId == signal.callId) {
                    cancelTimeout()
                    endCall(CallEvent.RemoteReject(signal.callId))
                }
            }

            "call:busy" -> {
                val current = state
                if (current.phase == CallPhase.Dialing && current.callId == signal.callId) {
                    cancelTimeout()
                    endCall(CallEvent.RemoteBusy(signal.callId))
                }
            }
        }
    }

    private fun onIncomingOffer(signal: ServerEvent.CallSignal) {
        if (signal.fromUserId.isBlank() || signal.callId.isBlank()) return
        if (state.isOngoing) {
            // Call waiting is not part of the MVP: tell the caller we are busy.
            transport.send(CallWire.busy(signal.fromUserId, signal.callId))
            return
        }
        pendingOfferSdp = signal.sdp
        state = CallStateMachine.reduce(
            state,
            CallEvent.IncomingOffer(
                callId = signal.callId,
                peerUserId = signal.fromUserId,
                media = CallPermissions.mediaFromSdp(signal.sdp),
            ),
        )
        state = state.copy(peerName = peerName(signal.fromUserId))
        elapsedSeconds = 0L
        lastDurationSeconds = 0L
        CallForegroundService.showIncoming(context, state.peerName, state.media == CallMedia.Video)
        armTimeout(INCOMING_RING_TIMEOUT_MS) {
            if (state.callId == signal.callId && state.phase == CallPhase.Ringing) {
                transport.send(CallWire.reject(signal.fromUserId, signal.callId))
                endCall(CallEvent.Timeout(signal.callId))
            }
        }
    }

    // -- Media ----------------------------------------------------------------

    private fun createEngine(callId: String, media: CallMedia): WebRtcEngine? = try {
        WebRtcEngine(
            context = context,
            media = media,
            turn = turn,
            listener = object : WebRtcEngine.Listener {
                override fun onIceCandidate(candidate: IceCandidateDto) {
                    scope.launch {
                        if (state.callId != callId || !state.isOngoing) return@launch
                        transport.send(CallWire.ice(state.peerUserId, callId, candidate))
                    }
                }

                override fun onConnectionState(connectionState: WebRtcEngine.ConnectionState) {
                    scope.launch {
                        if (state.callId != callId) return@launch
                        when (connectionState) {
                            WebRtcEngine.ConnectionState.Connected -> {
                                if (state.phase == CallPhase.Connecting) {
                                    cancelTimeout()
                                    state = CallStateMachine.reduce(
                                        state,
                                        CallEvent.MediaConnected(callId, System.currentTimeMillis()),
                                    )
                                    startTicker()
                                    CallForegroundService.update(
                                        context,
                                        state.peerName,
                                        state.media == CallMedia.Video,
                                    )
                                }
                            }

                            WebRtcEngine.ConnectionState.Failed ->
                                endWithFailure(callId, "媒体连接失败（可能是 NAT/防火墙限制）")

                            WebRtcEngine.ConnectionState.Disconnected -> {
                                if (state.phase == CallPhase.Active) {
                                    endWithFailure(callId, "媒体连接已断开")
                                }
                            }

                            WebRtcEngine.ConnectionState.Connecting -> Unit
                        }
                    }
                }

                override fun onWarning(message: String) {
                    scope.launch { onNotice(message) }
                }
            },
        ).also { webRtc = it }
    } catch (e: Exception) {
        endWithFailure(callId, "WebRTC 初始化失败：${e.message ?: e.javaClass.simpleName}")
        null
    }

    private fun downgradeToAudio(callId: String, engine: WebRtcEngine) {
        if (state.callId != callId) return
        state = CallStateMachine.reduce(state, CallEvent.MediaDowngraded(callId))
        engine.setVideoEnabled(false)
        CallForegroundService.update(context, state.peerName, video = false)
        onNotice("摄像头不可用，已按语音通话进行")
    }

    private fun endWithFailure(callId: String, message: String) {
        if (state.callId != callId || !state.isOngoing) return
        cancelTimeout()
        endCall(CallEvent.Failed(callId, message))
    }

    // -- Lifecycle helpers ----------------------------------------------------

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (true) {
                val startedAt = state.startedAtMillis
                elapsedSeconds = if (startedAt > 0) {
                    ((System.currentTimeMillis() - startedAt) / 1000L).coerceAtLeast(0L)
                } else {
                    0L
                }
                delay(500)
            }
        }
    }

    private fun armTimeout(timeoutMs: Long, onTimeout: () -> Unit) {
        timeoutJob?.cancel()
        timeoutJob = scope.launch {
            delay(timeoutMs)
            onTimeout()
        }
    }

    private fun cancelTimeout() {
        timeoutJob?.cancel()
        timeoutJob = null
    }

    /** Transitions to an ended state, remembers the duration and frees media. */
    private fun endCall(event: CallEvent) {
        if (state.phase == CallPhase.Active) {
            lastDurationSeconds = elapsedSeconds
        }
        state = CallStateMachine.reduce(state, event)
        cleanupCall()
    }

    private fun cleanupCall() {
        cancelTimeout()
        tickerJob?.cancel()
        tickerJob = null
        pendingOfferSdp = null
        // The native engine is released one frame later: the call screen drops
        // its SurfaceViewRenderers when the state becomes Ended, and those must
        // be detached before the shared EGL context goes away.
        val engine = webRtc
        webRtc = null
        if (engine != null) {
            scope.launch {
                delay(400)
                runCatching { engine.release() }
            }
        }
        audioRoute.stop()
        CallForegroundService.stop(context)
        elapsedSeconds = 0L
    }

    private companion object {
        /** Telegram-like ringing window before the caller gives up. */
        const val OUTGOING_RING_TIMEOUT_MS = 45_000L

        /** Missed-call window for the callee. */
        const val INCOMING_RING_TIMEOUT_MS = 45_000L

        /** ICE/media setup budget after an answer was exchanged. */
        const val CONNECT_TIMEOUT_MS = 30_000L
    }
}
