package com.aegis.chat.call

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.log.AppLog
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
    /**
     * Creates the media engine. Overridable so the crash-hardening paths can be
     * exercised on the JVM with a fake engine (WebRTC needs a device).
     */
    private val engineFactory: (String, CallMedia, CallEngine.Listener) -> CallEngine? =
        { _, media, listener -> WebRtcEngine(context, media, turn, listener) },
) {
    /** Copy for the notices raised from background callbacks, in the current language. */
    private val strings: Strings get() = stringsNow()

    var state by mutableStateOf(CallState())
        private set

    var elapsedSeconds by mutableStateOf(0L)
        private set

    /** Final duration shown on the end card (0 when the call never connected). */
    var lastDurationSeconds by mutableStateOf(0L)
        private set

    private var webRtc: CallEngine? = null
    private val audioRoute = CallAudioRoute(context)

    private var eventJob: Job? = null
    private var timeoutJob: Job? = null
    private var tickerJob: Job? = null

    private var pendingOfferSdp: String? = null
    private var started = false

    /** Set by the engine when the camera dies: the fallback notice uses it once. */
    private var pendingVideoUnavailable: String? = null

    /** Classified reason the engine sent with [pendingVideoUnavailable]. */
    private var pendingVideoIssue: LocalVideoIssue? = null

    /** Engine is exposed read-only so the call screen can attach video surfaces. */
    fun currentEngine(): WebRtcEngine? = webRtc as? WebRtcEngine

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
            onNotice(strings.callAlreadyInCall)
            return
        }
        if (!transport.isConnected) {
            onNotice(strings.callNotReady)
            return
        }
        val callId = newCallId()
        AppLog.call("outgoing start callId=$callId video=${media == CallMedia.Video} peer=$peerUserId")
        state = CallStateMachine.reduce(
            state,
            CallEvent.StartOutgoing(callId, peerUserId, peerDisplayName, media),
        )
        elapsedSeconds = 0L
        lastDurationSeconds = 0L
        startCallInfrastructure(peerDisplayName, media, state.speakerOn)

        val engine = createEngine(callId, media) ?: return
        if (!startMedia(callId, media, engine)) return

        engine.createOffer { sdp ->
            scope.launch {
                if (state.callId != callId || !state.isOngoing) return@launch
                if (sdp.isNullOrBlank()) {
                    endWithFailure(callId, strings.callOfferFailed)
                    return@launch
                }
                if (!transport.send(CallWire.offer(peerUserId, callId, sdp))) {
                    endWithFailure(callId, strings.callSignalingClosed)
                    return@launch
                }
                AppLog.call("outgoing offer sent callId=$callId")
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
            onNotice(strings.callIncomingIncomplete)
            rejectIncoming()
            return
        }
        // The *offer* decides whether a video pipeline exists. Even when we cannot
        // send video (no permission / no camera) the answer must keep the video
        // m-line, otherwise the peer's picture is rejected and the call screen
        // would stay black for the whole call.
        val media = current.media
        val wantsCamera = media == CallMedia.Video && withVideo
        cancelTimeout()
        runCatching { CallForegroundService.hideIncoming(context) }
            .onFailure { AppLog.throwable("CALL.service", it) }
        AppLog.call(
            "incoming accept callId=${current.callId} " +
                "video=${media == CallMedia.Video} camera=$wantsCamera",
        )
        startCallInfrastructure(
            peerDisplay = current.peerName,
            media = media,
            speakerOn = current.speakerOn,
        )
        state = CallStateMachine.reduce(state, CallEvent.LocalAccept)
        if (media == CallMedia.Video && !wantsCamera) {
            // Explicit reason up front: the engine will confirm it (and toast it)
            // as soon as it tries to open the camera.
            state = state.copy(
                cameraEnabled = false,
                localVideoIssue = LocalVideoIssue.PermissionDenied,
            )
        }

        val engine = createEngine(current.callId, media) ?: return
        if (!startMedia(current.callId, media, engine)) return
        engine.acceptRemoteOffer(offer) { answer ->
            scope.launch {
                if (state.callId != current.callId || !state.isOngoing) return@launch
                if (answer.isNullOrBlank()) {
                    endWithFailure(current.callId, strings.callAnswerCreateFailed)
                    return@launch
                }
                pendingOfferSdp = null
                if (!transport.send(CallWire.answer(current.peerUserId, current.callId, answer))) {
                    endWithFailure(current.callId, strings.callSignalingClosedAnswer)
                    return@launch
                }
                AppLog.call("incoming answer sent callId=${current.callId}")
                armTimeout(CONNECT_TIMEOUT_MS) {
                    if (state.callId == current.callId && state.phase == CallPhase.Connecting) {
                        endWithFailure(current.callId, strings.callMediaTimeout)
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
        runCatching { webRtc?.setMicMuted(state.muted) }
            .onFailure { AppLog.throwable("CALL.engine.mic", it) }
    }

    fun toggleSpeaker() {
        if (!state.isOngoing) return
        state = CallStateMachine.reduce(state, CallEvent.ToggleSpeaker)
        runCatching { audioRoute.setSpeaker(state.speakerOn) }
            .onFailure { AppLog.throwable("CALL.audio", it) }
    }

    fun toggleCamera() {
        if (!state.isOngoing || state.media != CallMedia.Video) return
        if (state.localVideoIssue.isFailure) {
            // No camera to turn back on: flipping the flag would only produce a
            // black preview. Say it and keep the state as it is.
            onNotice(strings.callCameraStillUnavailable)
            return
        }
        state = CallStateMachine.reduce(state, CallEvent.ToggleCamera)
        runCatching { webRtc?.setVideoEnabled(state.cameraEnabled) }
            .onFailure { AppLog.throwable("CALL.engine.video", it) }
    }

    /**
     * Flips front/back. A capturer that refuses (single camera, camera already
     * dead, OEM bug) keeps the current camera and only shows a hint — the call
     * never ends because of a failed flip.
     */
    fun switchCamera() {
        if (!state.isOngoing || state.media != CallMedia.Video) return
        if (state.localVideoIssue.isFailure) {
            onNotice(strings.callCameraStillUnavailable)
            return
        }
        val switched = try {
            webRtc?.switchCamera() == true
        } catch (t: Throwable) {
            AppLog.throwable("CALL.engine.camera.switch", t)
            false
        }
        if (switched) {
            state = CallStateMachine.reduce(state, CallEvent.SwitchCamera)
        } else {
            onNotice(strings.callFlipUnsupported)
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
            }.onFailure { AppLog.throwable("CALL.signal", it) }
        }
        AppLog.call("controller release callId=${current.callId} phase=${current.phase}")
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
                    endWithFailure(current.callId, strings.callAnswerEmpty)
                    return
                }
                cancelTimeout()
                webRtc?.applyRemoteAnswer(sdp)
                state = CallStateMachine.reduce(state, CallEvent.RemoteAnswer(signal.callId))
                armTimeout(CONNECT_TIMEOUT_MS) {
                    if (state.callId == current.callId && state.phase == CallPhase.Connecting) {
                        endWithFailure(current.callId, strings.callMediaTimeout)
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

    /**
     * Builds the media engine. Every failure (EGL, WebRTC init, a broken OEM
     * stack in the constructor) ends the call with a readable reason instead of
     * propagating: this is the path the "點通話就閃退" reports went through.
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
                                runCatching {
                                    CallForegroundService.update(
                                        context,
                                        state.peerName,
                                        state.media == CallMedia.Video,
                                    )
                                }.onFailure { AppLog.throwable("CALL.service", it) }
                                AppLog.call("media connected callId=$callId")
                            }
                        }

                        CallEngine.ConnectionState.Failed ->
                            endWithFailure(callId, strings.callMediaFailed)

                        CallEngine.ConnectionState.Disconnected -> {
                            if (state.phase == CallPhase.Active) {
                                endWithFailure(callId, strings.callMediaDisconnected)
                            }
                        }

                        CallEngine.ConnectionState.Connecting -> Unit
                    }
                }
            }

            override fun onWarning(message: String) {
                AppLog.call("engine warning callId=$callId: $message")
                scope.launch { onNotice(message) }
            }

            override fun onVideoUnavailable(issue: LocalVideoIssue, message: String) {
                AppLog.call("video unavailable callId=$callId issue=${issue.name}: $message")
                pendingVideoUnavailable = message
                pendingVideoIssue = issue
                scope.launch {
                    if (state.callId != callId || !state.isOngoing) {
                        pendingVideoUnavailable = null
                        pendingVideoIssue = null
                        onNotice(message)
                        return@launch
                    }
                    // The engine reports during start(); startMedia() already
                    // applied that reason synchronously. Re-applying would toast
                    // the same sentence twice.
                    if (state.localVideoIssue.isFailure && !state.cameraEnabled) return@launch
                    applyLocalVideoFallback(callId, created, issue, message)
                }
            }
        }
        return try {
            val engine = engineFactory(callId, media, listener)
            if (engine == null) {
                endWithFailure(callId, strings.callEngineUnavailable)
                null
            } else {
                created = engine
                webRtc = engine
                engine
            }
        } catch (t: Throwable) {
            AppLog.throwable("CALL.engine.create", t)
            endWithFailure(callId, strings.callStartFailed(t.message ?: t.javaClass.simpleName))
            null
        }
    }

    /**
     * Runs `engine.start()` without letting anything escape: a fatal engine
     * failure ends the call ("通话启动失败：…"), a missing camera only drops the
     * **local** picture — the call itself, and the remote video, continue.
     *
     * @return false when the caller must stop (the call already ended).
     */
    private fun startMedia(callId: String, media: CallMedia, engine: CallEngine): Boolean {
        val videoStarted = try {
            engine.start()
        } catch (t: Throwable) {
            AppLog.throwable("CALL.engine.start", t)
            endWithFailure(callId, strings.callStartFailed(t.message ?: t.javaClass.simpleName))
            return false
        }
        engine.startError?.let { reason ->
            endWithFailure(callId, strings.callStartFailed(reason))
            return false
        }
        if (media == CallMedia.Video && !videoStarted) {
            // The engine reported *why* through the listener; if it did not (a
            // stack that just returns false), fall back to the generic sentence.
            applyLocalVideoFallback(
                callId = callId,
                engine = engine,
                issue = pendingVideoIssue ?: LocalVideoIssue.NoCamera,
                message = pendingVideoUnavailable ?: strings.callCameraFallbackVoice,
            )
        }
        return state.callId == callId && state.isOngoing
    }

    /** Foreground service + audio route: nice to have, but never fatal. */
    private fun startCallInfrastructure(peerDisplay: String, media: CallMedia, speakerOn: Boolean) {
        runCatching { CallForegroundService.start(context, peerDisplay, media == CallMedia.Video) }
            .onFailure { AppLog.throwable("CALL.service", it) }
        runCatching { audioRoute.start(speakerOn) }
            .onFailure {
                AppLog.throwable("CALL.audio", it)
                onNotice(strings.callAudioInitFailed)
            }
    }

    /**
     * Drops the local picture and keeps the call.
     *
     * The call stays a video call on purpose: the peer's video keeps arriving
     * (the SDP was negotiated with a video section), and the screen shows a
     * person placeholder where the self-view was, plus the reason. Only the
     * outgoing camera stream is gone.
     */
    private fun applyLocalVideoFallback(
        callId: String,
        engine: CallEngine?,
        issue: LocalVideoIssue,
        message: String? = null,
    ) {
        if (state.callId != callId) return
        val notice = message ?: pendingVideoUnavailable ?: strings.callCameraFallbackVoice
        pendingVideoUnavailable = null
        pendingVideoIssue = null
        if (state.media != CallMedia.Video) {
            // Audio call: there was no local video to lose, just explain.
            onNotice(notice)
            return
        }
        state = CallStateMachine.reduce(
            state,
            CallEvent.LocalVideoUnavailable(callId, issue.takeIf { it.isFailure } ?: LocalVideoIssue.InitFailed),
        )
        runCatching { engine?.setVideoEnabled(false) }
            .onFailure { AppLog.throwable("CALL.engine.video", it) }
        AppLog.call("local video off callId=$callId issue=${state.localVideoIssue.name}: $notice")
        onNotice(notice)
    }

    private fun endWithFailure(callId: String, message: String) {
        if (state.callId != callId || !state.isOngoing) return
        AppLog.call("call failed callId=$callId: $message")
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
        val previousPhase = state.phase
        state = CallStateMachine.reduce(state, event)
        AppLog.call(
            "call ended phase=$previousPhase -> ${state.phase} " +
                "reason=${state.endReason} detail=${state.detail}",
        )
        cleanupCall()
    }

    private fun cleanupCall() {
        cancelTimeout()
        tickerJob?.cancel()
        tickerJob = null
        pendingOfferSdp = null
        pendingVideoUnavailable = null
        pendingVideoIssue = null
        // The native engine is released one frame later: the call screen drops
        // its SurfaceViewRenderers when the state becomes Ended, and those must
        // be detached before the shared EGL context goes away.
        val engine = webRtc
        webRtc = null
        if (engine != null) {
            scope.launch {
                delay(400)
                try {
                    engine.release()
                } catch (t: Throwable) {
                    AppLog.throwable("CALL.engine.release", t)
                }
            }
        }
        runCatching { audioRoute.stop() }
            .onFailure { AppLog.throwable("CALL.audio", it) }
        runCatching { CallForegroundService.stop(context) }
            .onFailure { AppLog.throwable("CALL.service", it) }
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
