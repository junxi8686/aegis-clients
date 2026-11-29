package com.aegis.desktop.call

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.aegis.desktop.net.ServerEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Orchestrates one 1:1 call end to end — JVM port of the Android
 * `CallController`:
 *
 *  - signalling through [CallTransport] (the chat WebSocket);
 *  - the pure [CallStateMachine] for every transition;
 *  - a [CallEngine] (WebRTC) created lazily when the call actually starts.
 *
 * Android-only pieces are gone: no `AudioManager` route (WebRTC's own audio
 * device module plays out), no foreground service, no camera permissions.
 * "扬声器" maps to `setAudioPlayout` (remote audio on/off) and "静音" to the
 * microphone track, which is what a desktop user expects.
 *
 * The controller is Compose state (`state`, `elapsedSeconds`) so the call UI is
 * a pure function of it. It owns no global lifecycle: `AppState` creates one
 * per session and calls [release] on logout.
 *
 * Known MVP limits (same as Android): no renegotiation, no call waiting (a
 * second offer gets `call:busy`), no media reconnection after ICE failure, no
 * persistence across restarts.
 */
class CallController(
    private val transport: CallTransport,
    private val scope: CoroutineScope,
    private val peerName: (String) -> String = { it },
    private val onNotice: (String) -> Unit = {},
    private val turn: WebRtcEngine.TurnConfig? = null,
    /** Creates the media engine; overridable so tests can inject a fake. */
    private val engineFactory: (
        callId: String,
        media: CallMedia,
        selection: CallDevices.Selection,
        listener: CallEngine.Listener,
    ) -> CallEngine? = { _, media, selection, listener ->
        WebRtcEngine(media, selection, turn, listener)
    },
) {
    var state by mutableStateOf(CallState())
        private set

    var elapsedSeconds by mutableStateOf(0L)
        private set

    /** Final duration shown on the end card (0 when the call never connected). */
    var lastDurationSeconds by mutableStateOf(0L)
        private set

    /** Chosen camera/microphone/speaker; camera applies live, audio on next call. */
    var devices by mutableStateOf(CallDevices.Selection())
        private set

    private var engine: CallEngine? = null

    private var timeoutJob: Job? = null
    private var tickerJob: Job? = null

    /** Devices captured when the call started (a mid-call change applies live). */
    private var deviceSnapshot = CallDevices.Selection()

    private var pendingOfferSdp: String? = null

    /** Set by the engine when the camera dies: the downgrade notice uses it once. */
    private var pendingVideoUnavailable: String? = null

    /** The live engine, exposed so the call screen can attach frame renderers. */
    fun currentEngine(): WebRtcEngine? = engine as? WebRtcEngine

    private var remoteRenderer: CallFrameRenderer? = null
    private var localRenderer: CallFrameRenderer? = null

    /**
     * Wires the decoded WebRTC frames to Compose; null detaches them.
     *
     * The renderers are remembered even when no engine exists yet, because the
     * call screen may compose one frame before [createEngine] has run.
     */
    fun attachRenderers(remote: CallFrameRenderer?, local: CallFrameRenderer? = null) {
        remoteRenderer = remote
        localRenderer = local
        currentEngine()?.let { engine ->
            engine.remoteRenderer = remote
            engine.localRenderer = local
        }
    }

    // -- Outgoing -------------------------------------------------------------

    fun startOutgoing(peerUserId: String, peerDisplayName: String, media: CallMedia) {
        if (state.isOngoing) {
            onNotice("已在通话中")
            return
        }
        if (!transport.isConnected) {
            onNotice("尚未连接到服务器，无法发起通话")
            return
        }
        val callId = newCallId()
        deviceSnapshot = devices
        state = CallStateMachine.reduce(
            state,
            CallEvent.StartOutgoing(callId, peerUserId, peerDisplayName, media),
        )
        elapsedSeconds = 0L
        lastDurationSeconds = 0L

        val created = createEngine(callId, media) ?: return
        if (!startMedia(callId, media, created)) return

        created.createOffer { sdp ->
            scope.launch {
                if (state.callId != callId || !state.isOngoing) return@launch
                if (sdp.isNullOrBlank()) {
                    endWithFailure(callId, "无法生成本地 offer")
                    return@launch
                }
                if (!transport.send(CallWire.offer(peerUserId, callId, sdp))) {
                    endWithFailure(callId, "信令连接已断开，呼叫未发出")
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
            onNotice("来电信息不完整，已拒绝")
            rejectIncoming()
            return
        }
        val media = if (current.media == CallMedia.Video && withVideo) CallMedia.Video else CallMedia.Audio
        cancelTimeout()
        deviceSnapshot = devices
        if (media != current.media) {
            state = state.copy(media = CallMedia.Audio, cameraEnabled = false)
        }
        state = CallStateMachine.reduce(state, CallEvent.LocalAccept)

        val created = createEngine(current.callId, media) ?: return
        if (!startMedia(current.callId, media, created)) return
        created.acceptRemoteOffer(offer) { answer ->
            scope.launch {
                if (state.callId != current.callId || !state.isOngoing) return@launch
                if (answer.isNullOrBlank()) {
                    endWithFailure(current.callId, "无法生成 answer")
                    return@launch
                }
                pendingOfferSdp = null
                if (!transport.send(CallWire.answer(current.peerUserId, current.callId, answer))) {
                    endWithFailure(current.callId, "信令连接已断开，应答未发出")
                    return@launch
                }
                armTimeout(CONNECT_TIMEOUT_MS) {
                    if (state.callId == current.callId && state.phase == CallPhase.Connecting) {
                        endWithFailure(current.callId, "媒体连接超时")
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
            CallPhase.Dialing, CallPhase.Connecting, CallPhase.Active ->
                transport.send(CallWire.hangup(current.peerUserId, current.callId))
            CallPhase.Ringing -> transport.send(CallWire.reject(current.peerUserId, current.callId))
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
        runCatching { engine?.setMicMuted(state.muted) }
            .onFailure { onNotice("麦克风切换失败：${it.message.orEmpty()}") }
    }

    fun toggleSpeaker() {
        if (!state.isOngoing) return
        state = CallStateMachine.reduce(state, CallEvent.ToggleSpeaker)
        runCatching { engine?.setSpeakerEnabled(state.speakerOn) }
            .onFailure { onNotice("扬声器切换失败：${it.message.orEmpty()}") }
    }

    fun toggleCamera() {
        if (!state.isOngoing || state.media != CallMedia.Video) return
        state = CallStateMachine.reduce(state, CallEvent.ToggleCamera)
        runCatching { engine?.setVideoEnabled(state.cameraEnabled) }
            .onFailure { onNotice("摄像头切换失败：${it.message.orEmpty()}") }
    }

    fun switchCamera() {
        if (!state.isOngoing || state.media != CallMedia.Video) return
        val switched = runCatching { engine?.switchCamera() == true }.getOrDefault(false)
        if (switched) {
            state = CallStateMachine.reduce(state, CallEvent.SwitchCamera)
        } else {
            onNotice("没有可切换的摄像头")
        }
    }

    fun selectCamera(descriptor: String?) {
        devices = devices.copy(camera = descriptor)
        val current = engine as? WebRtcEngine ?: return
        if (!descriptor.isNullOrBlank() && current.useCamera(descriptor) == false) {
            onNotice("切换摄像头失败")
        }
    }

    fun selectMicrophone(descriptor: String?) {
        devices = devices.copy(microphone = descriptor)
        if (!descriptor.isNullOrBlank()) {
            runCatching { engine?.useMicrophone(descriptor) }
        }
    }

    fun selectSpeaker(descriptor: String?) {
        devices = devices.copy(speaker = descriptor)
        if (!descriptor.isNullOrBlank()) {
            runCatching { engine?.useSpeaker(descriptor) }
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
            runCatching {
                if (current.phase == CallPhase.Ringing) {
                    transport.send(CallWire.reject(current.peerUserId, current.callId))
                } else {
                    transport.send(CallWire.hangup(current.peerUserId, current.callId))
                }
            }
        }
        timeoutJob?.cancel()
        tickerJob?.cancel()
        timeoutJob = null
        tickerJob = null
        cleanupCall()
        state = CallState()
        elapsedSeconds = 0L
    }

    // -- Signalling -----------------------------------------------------------

    /** One frame from `WsClient`; anything that is not a call frame is ignored. */
    fun handleServerEvent(event: ServerEvent) {
        when (event) {
            is ServerEvent.Call -> handleSignal(event)
            is ServerEvent.CallUnavailable -> {
                val current = state
                if (current.isOngoing && current.callId == event.callId) {
                    endCall(CallEvent.Unavailable(event.callId, event.code))
                }
            }
            else -> Unit
        }
    }

    private fun handleSignal(signal: ServerEvent.Call) {
        when (signal.type) {
            "call:offer" -> onIncomingOffer(signal)

            "call:answer" -> {
                val current = state
                if (current.callId != signal.callId || current.phase != CallPhase.Dialing) return
                val sdp = signal.sdp
                if (sdp.isNullOrBlank()) {
                    endWithFailure(current.callId, "对方返回了空的 answer")
                    return
                }
                cancelTimeout()
                engine?.applyRemoteAnswer(sdp)
                state = CallStateMachine.reduce(state, CallEvent.RemoteAnswer(signal.callId))
                armTimeout(CONNECT_TIMEOUT_MS) {
                    if (state.callId == current.callId && state.phase == CallPhase.Connecting) {
                        endWithFailure(current.callId, "媒体连接超时")
                    }
                }
            }

            "call:ice" -> {
                val current = state
                val candidate = signal.candidate
                if (candidate != null && current.isOngoing && current.callId == signal.callId) {
                    engine?.addRemoteIce(candidate)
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

    private fun onIncomingOffer(signal: ServerEvent.Call) {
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
                media = mediaFromSdp(signal.sdp),
            ),
        )
        state = state.copy(peerName = peerName(signal.fromUserId))
        elapsedSeconds = 0L
        lastDurationSeconds = 0L
        armTimeout(INCOMING_RING_TIMEOUT_MS) {
            if (state.callId == signal.callId && state.phase == CallPhase.Ringing) {
                transport.send(CallWire.reject(signal.fromUserId, signal.callId))
                endCall(CallEvent.Timeout(signal.callId))
            }
        }
    }

    // -- Media ----------------------------------------------------------------

    /**
     * Builds the media engine. Every failure (native library missing, a broken
     * audio stack in the constructor) ends the call with a readable reason
     * instead of propagating.
     */
    private fun createEngine(callId: String, media: CallMedia): CallEngine? {
        var created: CallEngine? = null
        val listener = object : CallEngine.Listener {
            override fun onIceCandidate(candidate: IceCandidateDto) {
                scope.launch {
                    if (state.callId != callId || !state.isOngoing) return@launch
                    transport.send(CallWire.ice(state.peerUserId, callId, candidate))
                }
            }

            override fun onConnectionState(connectionState: CallEngine.ConnectionState) {
                scope.launch {
                    if (state.callId != callId) return@launch
                    when (connectionState) {
                        CallEngine.ConnectionState.Connected -> {
                            if (state.phase == CallPhase.Connecting) {
                                cancelTimeout()
                                state = CallStateMachine.reduce(
                                    state,
                                    CallEvent.MediaConnected(callId, System.currentTimeMillis()),
                                )
                                startTicker()
                            }
                        }

                        CallEngine.ConnectionState.Failed ->
                            endWithFailure(callId, "媒体连接失败（NAT 穿透可能被阻断，可配置 TURN）")

                        CallEngine.ConnectionState.Disconnected -> {
                            if (state.phase == CallPhase.Active) {
                                endWithFailure(callId, "媒体连接已断开")
                            }
                        }

                        CallEngine.ConnectionState.Connecting -> Unit
                    }
                }
            }

            override fun onWarning(message: String) {
                scope.launch { onNotice(message) }
            }

            override fun onVideoUnavailable(message: String) {
                pendingVideoUnavailable = message
                scope.launch {
                    if (state.callId != callId || !state.isOngoing) {
                        pendingVideoUnavailable = null
                        onNotice(message)
                        return@launch
                    }
                    downgradeToAudio(callId, created, message)
                }
            }
        }
        return try {
            val engine = engineFactory(callId, media, deviceSnapshot, listener)
            if (engine == null) {
                endWithFailure(callId, "媒体引擎不可用")
                null
            } else {
                created = engine
                this.engine = engine
                (engine as? WebRtcEngine)?.let { webRtc ->
                    webRtc.remoteRenderer = remoteRenderer
                    webRtc.localRenderer = localRenderer
                }
                engine
            }
        } catch (t: Throwable) {
            endWithFailure(callId, "通话启动失败：${t.message ?: t.javaClass.simpleName}")
            null
        }
    }

    /**
     * Runs `engine.start()` without letting anything escape: a fatal engine
     * failure ends the call, a missing camera only downgrades it to voice.
     *
     * @return false when the caller must stop (the call already ended).
     */
    private fun startMedia(callId: String, media: CallMedia, engine: CallEngine): Boolean {
        val videoStarted = try {
            engine.start()
        } catch (t: Throwable) {
            endWithFailure(callId, "通话启动失败：${t.message ?: t.javaClass.simpleName}")
            return false
        }
        engine.startError?.let { reason ->
            endWithFailure(callId, reason)
            return false
        }
        if (media == CallMedia.Video && !videoStarted) {
            downgradeToAudio(callId, engine)
        }
        return state.callId == callId && state.isOngoing
    }

    private fun downgradeToAudio(callId: String, engine: CallEngine?, message: String? = null) {
        if (state.callId != callId) return
        if (state.media != CallMedia.Video) return
        val notice = message ?: pendingVideoUnavailable ?: "摄像头不可用，已转为语音通话"
        pendingVideoUnavailable = null
        state = CallStateMachine.reduce(state, CallEvent.MediaDowngraded(callId))
        runCatching { engine?.setVideoEnabled(false) }
        onNotice(notice)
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
        pendingVideoUnavailable = null
        val mediaEngine = engine
        engine = null
        if (mediaEngine != null) {
            // One frame later: the call screen drops its frame renderers when the
            // state becomes Ended, and native resources must go after that.
            scope.launch {
                delay(400)
                runCatching { mediaEngine.release() }
            }
        }
        elapsedSeconds = 0L
    }

    companion object {
        /** Telegram-like ringing window before the caller gives up. */
        const val OUTGOING_RING_TIMEOUT_MS = 45_000L

        /** Missed-call window for the callee. */
        const val INCOMING_RING_TIMEOUT_MS = 45_000L

        /** ICE/media setup budget after an answer was exchanged. */
        const val CONNECT_TIMEOUT_MS = 30_000L
    }
}
