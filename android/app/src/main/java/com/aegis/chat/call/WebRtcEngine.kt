package com.aegis.chat.call

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.log.AppLog
import com.aegis.chat.net.IceCandidateDto
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RendererCommon
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack

/**
 * Single-peer WebRTC session for a 1:1 call.
 *
 * Audio-only calls create just the microphone track; video calls additionally
 * capture from the front camera by default. The class is deliberately narrow:
 * it turns SDP/ICE callbacks into listener calls and exposes mute / camera /
 * renderer controls, while [CallController] owns the call state machine and the
 * WebSocket signalling.
 *
 * Crash policy (why this file is defensive): every native call here can throw on
 * a real device — `EglBase.create()` without a GL context, the camera being used
 * by another app, an OEM Camera2 stack that fails asynchronously in its capture
 * thread. Those used to reach the default uncaught handler and close the app, so
 * [start] catches everything: a fatal failure is reported via [startError] and a
 * missing/broken camera degrades the call to voice via
 * [CallEngine.Listener.onVideoUnavailable]. Nothing here throws at the caller.
 *
 * Media never touches the server: only SDP/ICE are relayed, STUN is used for
 * NAT traversal and no TURN server is configured by default (see
 * [TurnConfig]), therefore calls can fail on symmetric NAT / some mobile
 * networks.
 */
class WebRtcEngine(
    context: Context,
    private val media: CallMedia,
    private val turn: TurnConfig? = null,
    private val listener: CallEngine.Listener,
    private val hooks: CallMediaHooks = CallMediaHooks.Default,
) : CallEngine {
    /** Optional self-hosted TURN relay; not configured by default. */
    data class TurnConfig(val url: String, val username: String, val password: String)

    private val appContext = context.applicationContext

    /** Call copy, read fresh so a language switch also affects camera warnings. */
    private val strings: Strings get() = stringsNow()
    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Built lazily inside [start]: `EglBase.create()` throws on devices without a
     * usable GL context, and audio calls do not need GL at all.
     */
    @Volatile
    private var eglBase: EglBase? = null

    private var startFailure: String? = null

    override val startError: String? get() = startFailure

    private var factory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null

    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null

    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var remoteVideoTrack: VideoTrack? = null
    private var capturer: CameraVideoCapturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var usingFrontCamera = true

    /**
     * Renderers that already ran `init()`; a second init or a re-add would crash.
     *
     * Backed by a [java.util.WeakHashMap] because a disposed renderer (Activity
     * recreation, Picture-in-Picture, a recomposition that swapped the engine)
     * must not be pinned by this bookkeeping: the engine outlives many
     * SurfaceViewRenderer instances during a long call.
     */
    private val initializedRenderers: MutableSet<SurfaceViewRenderer> =
        java.util.Collections.newSetFromMap(java.util.WeakHashMap())

    private val pendingRemoteCandidates = mutableListOf<IceCandidate>()
    private var remoteDescriptionSet = false

    private val localRenderers = mutableListOf<SurfaceViewRenderer>()
    private val remoteRenderers = mutableListOf<SurfaceViewRenderer>()

    private var connected = false
    private var released = false
    private var videoFailureReported = false

    /** Camera callbacks arrive on the capture thread: never touch UI state there. */
    private val cameraEvents = object : CameraVideoCapturer.CameraEventsHandler {
        override fun onCameraError(errorDescription: String?) {
            val raw = errorDescription ?: strings.callCameraErrorUnknown
            reportCaptureFailure(classifyCameraFailure(raw), raw)
        }

        override fun onCameraDisconnected() {
            reportCaptureFailure(LocalVideoIssue.InitFailed, strings.callCameraDisconnected)
        }

        override fun onCameraFreezed(errorDescription: String?) {
            reportCaptureFailure(
                LocalVideoIssue.InitFailed,
                errorDescription ?: strings.callCameraFrozen,
            )
        }

        override fun onCameraOpening(cameraName: String?) {
            AppLog.call("camera opening ${cameraName.orEmpty()}")
        }

        override fun onFirstFrameAvailable() {
            AppLog.call("camera first frame available")
        }

        override fun onCameraClosed() {
            AppLog.call("camera closed")
        }
    }

    /** The EGL context for UI renderers; null before [start] or after [release]. */
    val eglContext: EglBase.Context? get() = eglBase?.eglBaseContext

    /**
     * Creates the peer connection + local tracks. Never throws: returns true
     * only when the camera is capturing, false for audio-only. A fatal failure
     * is stored in [startError] and the caller must end the call.
     */
    override fun start(): Boolean {
        if (released) {
            // Second call on a finished engine (the classic "call twice" crash).
            startFailure = strings.callEngineReleased
            AppLog.call("engine.start ignored: already released")
            return false
        }
        startFailure = null
        return try {
            startInternal()
        } catch (t: Throwable) {
            AppLog.throwable("CALL.engine.start", t)
            runCatching { teardownMedia() }
            failStart(strings.callEngineStartFailed(t.javaClass.simpleName))
            false
        }
    }

    private fun startInternal(): Boolean {
        val wantsVideo = media == CallMedia.Video
        // Audio-only calls must not depend on EGL at all: no GL context on some
        // devices/emulators, and an audio call still has to work.
        val egl = if (wantsVideo) {
            try {
                ensureEgl()
            } catch (t: Throwable) {
                AppLog.throwable("CALL.engine.egl", t)
                null
            }
        } else {
            null
        }
        if (wantsVideo && egl == null) {
            // Video is impossible but the call is not: keep the call, drop video.
            reportVideoUnavailable(LocalVideoIssue.InitFailed, strings.callVideoInitFailedNoGl)
        }

        val pcFactory = hooks.createPeerConnectionFactory(appContext, egl?.eglBaseContext)
        if (pcFactory == null) return failStart(strings.callRtcInitFailedNoFactory)
        factory = pcFactory

        val pc = pcFactory.createPeerConnection(buildConfiguration(), PcObserver())
        if (pc == null) return failStart(strings.callPeerConnectionCreateFailed)
        peerConnection = pc

        // No media at all without the microphone track: this one is fatal, and it
        // is reported (never thrown) so the caller can end the call with a reason.
        try {
            val source = pcFactory.createAudioSource(MediaConstraints())
            val track = pcFactory.createAudioTrack(AUDIO_TRACK_ID, source)
            audioSource = source
            audioTrack = track
            pc.addTrack(track, listOf(STREAM_ID))
        } catch (t: Throwable) {
            AppLog.throwable("CALL.engine.audio", t)
            return failStart(strings.callEngineStartFailed(describeFailure(t)))
        }

        if (!wantsVideo || egl == null) return false
        return startLocalVideo(pc)
    }

    /** True once ICE reached CONNECTED and media can flow. */
    fun isConnected(): Boolean = connected

    private fun ensureEgl(): EglBase {
        eglBase?.let { return it }
        val created = hooks.createEglBase() ?: throw IllegalStateException(strings.callEglUnavailable)
        eglBase = created
        return created
    }

    /** Creates the caller's SDP offer (with local description applied). */
    override fun createOffer(onResult: (String?) -> Unit) {
        val pc = peerConnection
        if (pc == null) {
            onResult(null)
            return
        }
        try {
            pc.createOffer(
                object : SdpObserver {
                    override fun onCreateSuccess(description: SessionDescription) {
                        try {
                            pc.setLocalDescription(
                                object : SdpObserver {
                                    override fun onSetSuccess() = onResult(description.description)
                                    override fun onSetFailure(error: String?) = onResult(null)
                                    override fun onCreateSuccess(description: SessionDescription?) = Unit
                                    override fun onCreateFailure(error: String?) = Unit
                                },
                                description,
                            )
                        } catch (t: Throwable) {
                            AppLog.throwable("CALL.engine.offer", t)
                            onResult(null)
                        }
                    }

                    override fun onCreateFailure(error: String?) = onResult(null)
                    override fun onSetSuccess() = Unit
                    override fun onSetFailure(error: String?) = Unit
                },
                MediaConstraints(),
            )
        } catch (t: Throwable) {
            AppLog.throwable("CALL.engine.offer", t)
            onResult(null)
        }
    }

    /** Applies the remote offer, creates the local answer and sends it via [onAnswer]. */
    override fun acceptRemoteOffer(offerSdp: String, onAnswer: (String?) -> Unit) {
        val pc = peerConnection
        if (pc == null) {
            onAnswer(null)
            return
        }
        try {
            pc.setRemoteDescription(
                object : SdpObserver {
                    override fun onSetSuccess() {
                        remoteDescriptionSet = true
                        flushPendingCandidates()
                        pc.createAnswer(
                            object : SdpObserver {
                                override fun onCreateSuccess(description: SessionDescription) {
                                    try {
                                        pc.setLocalDescription(
                                            object : SdpObserver {
                                                override fun onSetSuccess() =
                                                    onAnswer(description.description)

                                                override fun onSetFailure(error: String?) = onAnswer(null)
                                                override fun onCreateSuccess(description: SessionDescription?) = Unit
                                                override fun onCreateFailure(error: String?) = Unit
                                            },
                                            description,
                                        )
                                    } catch (t: Throwable) {
                                        AppLog.throwable("CALL.engine.answer", t)
                                        onAnswer(null)
                                    }
                                }

                                override fun onCreateFailure(error: String?) = onAnswer(null)
                                override fun onSetSuccess() = Unit
                                override fun onSetFailure(error: String?) = Unit
                            },
                            MediaConstraints(),
                        )
                    }

                    override fun onSetFailure(error: String?) = onAnswer(null)
                    override fun onCreateSuccess(description: SessionDescription?) = Unit
                    override fun onCreateFailure(error: String?) = Unit
                },
                SessionDescription(SessionDescription.Type.OFFER, offerSdp),
            )
        } catch (t: Throwable) {
            AppLog.throwable("CALL.engine.offer", t)
            onAnswer(null)
        }
    }

    /** Applies the caller's answer on the callee side… and vice versa. */
    override fun applyRemoteAnswer(answerSdp: String) {
        val pc = peerConnection ?: return
        try {
            pc.setRemoteDescription(
                object : SdpObserver {
                    override fun onSetSuccess() {
                        remoteDescriptionSet = true
                        flushPendingCandidates()
                    }

                    override fun onSetFailure(error: String?) =
                        listener.onWarning(
                            strings.callApplyAnswerFailed(error ?: strings.commonUnknownError),
                        )

                    override fun onCreateSuccess(description: SessionDescription?) = Unit
                    override fun onCreateFailure(error: String?) = Unit
                },
                SessionDescription(SessionDescription.Type.ANSWER, answerSdp),
            )
        } catch (t: Throwable) {
            AppLog.throwable("CALL.engine.answer", t)
            listener.onWarning(strings.callApplyAnswerFailed(t.javaClass.simpleName))
        }
    }

    override fun addRemoteIce(candidate: IceCandidateDto) {
        if (released) return
        val ice = IceCandidate(candidate.sdpMid ?: "", candidate.sdpMLineIndex, candidate.candidate)
        val pc = peerConnection ?: return
        try {
            if (!remoteDescriptionSet) {
                pendingRemoteCandidates.add(ice)
            } else if (!pc.addIceCandidate(ice)) {
                listener.onWarning(strings.callAddIceFailed)
            }
        } catch (t: Throwable) {
            AppLog.throwable("CALL.engine.ice", t)
        }
    }

    override fun setMicMuted(muted: Boolean) {
        runCatching { audioTrack?.setEnabled(!muted) }
            .onFailure { AppLog.throwable("CALL.engine.mic", it) }
    }

    override fun setVideoEnabled(enabled: Boolean) {
        runCatching { videoTrack?.setEnabled(enabled) }
            .onFailure { AppLog.throwable("CALL.engine.video", it) }
    }

    /** Flips the camera; returns false when there is no video capturer. */
    override fun switchCamera(): Boolean {
        if (released) return false
        val capturer = capturer ?: return false
        return try {
            capturer.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
                override fun onCameraSwitchDone(isFrontFacing: Boolean) {
                    usingFrontCamera = isFrontFacing
                    mainHandler.post {
                        localRenderers.forEach { renderer ->
                            runCatching { renderer.setMirror(isFrontFacing) }
                        }
                    }
                }

                override fun onCameraSwitchError(errorDescription: String?) {
                    listener.onWarning(
                        strings.callSwitchCameraFailed(
                            errorDescription ?: strings.commonUnknownError,
                        ),
                    )
                }
            })
            true
        } catch (t: Throwable) {
            AppLog.throwable("CALL.engine.camera.switch", t)
            listener.onWarning(strings.callSwitchCameraFailed(t.javaClass.simpleName))
            false
        }
    }

    /** Attaches a Compose-hosted preview of the local camera (video calls only). */
    fun attachLocalRenderer(renderer: SurfaceViewRenderer) {
        if (released) return
        if (!initRenderer(renderer, mirror = usingFrontCamera)) return
        if (renderer !in localRenderers) {
            localRenderers.add(renderer)
            runCatching { videoTrack?.addSink(renderer) }
                .onFailure { AppLog.throwable("CALL.engine.localRender", it) }
        }
    }

    fun detachLocalRenderer(renderer: SurfaceViewRenderer) {
        localRenderers.remove(renderer)
        runCatching { videoTrack?.removeSink(renderer) }
    }

    /** Attaches the remote-party video surface. */
    fun attachRemoteRenderer(renderer: SurfaceViewRenderer) {
        if (released) return
        if (!initRenderer(renderer, mirror = false)) return
        if (renderer !in remoteRenderers) {
            remoteRenderers.add(renderer)
            runCatching { remoteVideoTrack?.addSink(renderer) }
                .onFailure { AppLog.throwable("CALL.engine.remoteRender", it) }
        }
    }

    fun detachRemoteRenderer(renderer: SurfaceViewRenderer) {
        remoteRenderers.remove(renderer)
        runCatching { remoteVideoTrack?.removeSink(renderer) }
    }

    /** `init()` runs once per renderer: a second call or a re-add would crash. */
    private fun initRenderer(renderer: SurfaceViewRenderer, mirror: Boolean): Boolean {
        val egl = eglBase ?: return false
        if (renderer in initializedRenderers) {
            runCatching { renderer.setMirror(mirror) }
            return true
        }
        return try {
            renderer.init(egl.eglBaseContext, null)
            renderer.setEnableHardwareScaler(true)
            renderer.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
            renderer.setMirror(mirror)
            initializedRenderers.add(renderer)
            true
        } catch (t: Throwable) {
            AppLog.throwable("CALL.engine.renderer", t)
            false
        }
    }

    /**
     * Creates the camera track and starts capture.
     *
     * [pc] is nullable on purpose: every check that can fail (no permission, no
     * capturer, no factory, no EGL) happens before the peer connection is touched,
     * so a broken camera can never NPE this path. Returns false when the call must
     * continue without local video.
     *
     * Order matters and mirrors the emulator report: **permission → capturer →
     * factory/EGL → track → capture**. The permission check is first because
     * opening a camera without it throws on the capture thread, where no UI can
     * explain it; enumerating the camera second keeps "no camera at all" the
     * message an emulator user actually sees.
     */
    internal fun startLocalVideo(pc: PeerConnection?): Boolean {
        if (released) return false

        // CAMERA can be revoked from Settings while the call is running; the
        // capture stack must not be opened in that state.
        val permitted = try {
            hooks.hasCameraPermission(appContext)
        } catch (t: Throwable) {
            AppLog.throwable("CALL.engine.cameraPermission", t)
            false
        }
        if (!permitted) {
            reportVideoUnavailable(
                LocalVideoIssue.PermissionDenied,
                strings.callLocalVideoPermissionDenied,
            )
            return false
        }

        val camera = try {
            hooks.createCapturer(appContext, cameraEvents)
        } catch (t: Throwable) {
            // Camera2Enumerator itself can throw (CAMERA_DISABLED / vendor bug),
            // and createCapturer throws when another app holds the device.
            AppLog.throwable("CALL.engine.capturer", t)
            reportVideoUnavailable(
                classifyCameraFailure(t),
                strings.callCameraInitFailed(describeFailure(t)),
            )
            return false
        }
        if (camera == null) {
            // Emulator / camera-less tablet: deviceNames is empty or the
            // enumerator refuses to build a capturer.
            reportVideoUnavailable(LocalVideoIssue.NoCamera, strings.callNoCamera)
            return false
        }

        val pcFactory = factory
        if (pcFactory == null) {
            disposeCapturer(camera.capturer)
            reportVideoUnavailable(LocalVideoIssue.InitFailed, strings.callVideoChannelNotReady)
            return false
        }
        val egl = eglBase
        if (egl == null) {
            disposeCapturer(camera.capturer)
            reportVideoUnavailable(LocalVideoIssue.InitFailed, strings.callGraphicsUnavailable)
            return false
        }

        val source = videoSource ?: run {
            val created = try {
                pcFactory.createVideoSource(false)
            } catch (t: Throwable) {
                AppLog.throwable("CALL.engine.videoSource", t)
                disposeCapturer(camera.capturer)
                reportVideoUnavailable(
                    LocalVideoIssue.InitFailed,
                    strings.callCameraStartFailed(describeFailure(t)),
                )
                return false
            }
            videoSource = created
            created
        }

        val track = videoTrack ?: run {
            val created = try {
                pcFactory.createVideoTrack(VIDEO_TRACK_ID, source)
            } catch (t: Throwable) {
                AppLog.throwable("CALL.engine.videoTrack", t)
                disposeCapturer(camera.capturer)
                reportVideoUnavailable(
                    LocalVideoIssue.InitFailed,
                    strings.callCameraStartFailed(describeFailure(t)),
                )
                return false
            }
            videoTrack = created
            // A re-negotiation is not implemented (MVP): the track is added once.
            runCatching { pc?.addTrack(created, listOf(STREAM_ID)) }
                .onFailure { AppLog.throwable("CALL.engine.addTrack", it) }
            localRenderers.forEach { renderer -> runCatching { created.addSink(renderer) } }
            created
        }

        capturer = camera.capturer
        usingFrontCamera = camera.frontFacing
        return try {
            val helper = SurfaceTextureHelper.create(CAPTURE_THREAD_NAME, egl.eglBaseContext)
            surfaceTextureHelper = helper
            camera.capturer.initialize(helper, appContext, source.capturerObserver)
            camera.capturer.startCapture(VIDEO_WIDTH, VIDEO_HEIGHT, VIDEO_FPS)
            runCatching { track.setEnabled(true) }
            AppLog.call("video capture started ${VIDEO_WIDTH}x${VIDEO_HEIGHT}@$VIDEO_FPS")
            true
        } catch (t: Throwable) {
            // Camera busy / OEM Camera2 failure: the call keeps going, only the
            // local picture is gone (the peer's still arrives).
            AppLog.throwable("CALL.engine.capture", t)
            stopVideoCapture()
            reportVideoUnavailable(
                classifyCameraFailure(t),
                strings.callCameraStartFailed(describeFailure(t)),
            )
            false
        }
    }

    /** Frees a capturer that never started; a half-initialized one leaks the camera. */
    private fun disposeCapturer(candidate: CameraVideoCapturer?) {
        runCatching { candidate?.stopCapture() }
        runCatching { candidate?.dispose() }
    }

    /** `IllegalStateException` / `SecurityException` instead of a raw message. */
    private fun describeFailure(t: Throwable): String {
        val message = t.message?.trim().orEmpty()
        return if (message.isEmpty()) t.javaClass.simpleName else message
    }

    /**
     * Turns an OEM error into the reason the UI shows.
     *
     * The strings come from the device (`"Camera device is in use by another
     * app"`, `"Camera 0 is disabled"`, vendor Chinese), so this is a best-effort
     * keyword match; anything unrecognised is [LocalVideoIssue.InitFailed], which
     * still degrades the call instead of crashing it.
     */
    private fun classifyCameraFailure(t: Throwable): LocalVideoIssue {
        if (t is SecurityException) return LocalVideoIssue.PermissionDenied
        return classifyCameraFailure(t.message)
    }

    private fun classifyCameraFailure(raw: String?): LocalVideoIssue {
        val text = raw.orEmpty().lowercase()
        if (text.isBlank()) return LocalVideoIssue.InitFailed
        return when {
            "in use" in text ||
                "already in use" in text ||
                "busy" in text ||
                "another app" in text ||
                "占用" in text -> LocalVideoIssue.InUse

            "permission" in text ||
                "denied" in text ||
                "not allowed" in text ||
                "security" in text ||
                "权限" in text -> LocalVideoIssue.PermissionDenied

            else -> LocalVideoIssue.InitFailed
        }
    }

    private fun reportVideoUnavailable(issue: LocalVideoIssue, message: String) {
        if (videoFailureReported) return
        videoFailureReported = true
        AppLog.call("video unavailable (${issue.name}): $message")
        runCatching { listener.onVideoUnavailable(issue, message) }
    }

    /** Called from the capture thread when the camera dies (or never opens). */
    private fun reportCaptureFailure(issue: LocalVideoIssue, reason: String) {
        mainHandler.post {
            if (released) return@post
            AppLog.call("camera failure (${issue.name}): $reason")
            stopVideoCapture()
            reportVideoUnavailable(issue, strings.callCameraUnavailableReason(reason))
        }
    }

    /**
     * Drops the camera but keeps audio, the peer connection **and the negotiated
     * video track** alive.
     *
     * The track is disabled, not disposed: it is still attached to a live peer
     * connection, and disposing it here is the native use-after-free that used to
     * kill the process — the connection keeps sending on it and teardown later
     * touches freed memory. Disposal happens once, in [teardownMedia].
     */
    private fun stopVideoCapture() {
        runCatching { capturer?.stopCapture() }
        localRenderers.forEach { renderer -> runCatching { videoTrack?.removeSink(renderer) } }
        runCatching { surfaceTextureHelper?.dispose() }
        runCatching { capturer?.dispose() }
        runCatching { videoTrack?.setEnabled(false) }
        capturer = null
        surfaceTextureHelper = null
    }

    private fun failStart(message: String): Boolean {
        startFailure = message
        AppLog.call("engine start failed: $message")
        return false
    }

    private fun buildConfiguration(): PeerConnection.RTCConfiguration {
        val iceServers = mutableListOf(
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
        )
        turn?.let {
            iceServers += PeerConnection.IceServer.builder(it.url)
                .setUsername(it.username)
                .setPassword(it.password)
                .createIceServer()
        }
        return PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
    }

    private fun flushPendingCandidates() {
        val pc = peerConnection ?: return
        pendingRemoteCandidates.forEach { candidate ->
            runCatching { pc.addIceCandidate(candidate) }
        }
        pendingRemoteCandidates.clear()
    }

    /** Frees every native resource; the engine cannot be started again. */
    override fun release() {
        if (released) return
        released = true
        teardownMedia()
        localRenderers.clear()
        remoteRenderers.clear()
        initializedRenderers.clear()
    }

    private fun teardownMedia() {
        runCatching { capturer?.stopCapture() }
        videoTrack?.let { track ->
            localRenderers.forEach { renderer -> runCatching { track.removeSink(renderer) } }
        }
        remoteVideoTrack?.let { track ->
            remoteRenderers.forEach { renderer -> runCatching { track.removeSink(renderer) } }
        }
        runCatching { surfaceTextureHelper?.dispose() }
        runCatching { capturer?.dispose() }
        runCatching { videoTrack?.dispose() }
        runCatching { videoSource?.dispose() }
        runCatching { audioTrack?.dispose() }
        runCatching { audioSource?.dispose() }
        runCatching {
            peerConnection?.close()
            peerConnection?.dispose()
        }
        runCatching { factory?.dispose() }
        runCatching { eglBase?.release() }
        capturer = null
        surfaceTextureHelper = null
        videoTrack = null
        videoSource = null
        audioTrack = null
        audioSource = null
        peerConnection = null
        factory = null
        eglBase = null
    }

    private inner class PcObserver : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState?) = Unit

        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) = Unit

        override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) {
            when (newState) {
                PeerConnection.PeerConnectionState.CONNECTED -> {
                    if (!connected) {
                        connected = true
                        listener.onConnectionState(CallEngine.ConnectionState.Connected)
                    }
                }

                PeerConnection.PeerConnectionState.DISCONNECTED ->
                    listener.onConnectionState(CallEngine.ConnectionState.Disconnected)

                PeerConnection.PeerConnectionState.FAILED ->
                    listener.onConnectionState(CallEngine.ConnectionState.Failed)

                else -> Unit
            }
        }

        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit

        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) = Unit

        override fun onIceCandidate(candidate: IceCandidate) {
            listener.onIceCandidate(
                IceCandidateDto(
                    candidate = candidate.sdp,
                    sdpMid = candidate.sdpMid,
                    sdpMLineIndex = candidate.sdpMLineIndex,
                ),
            )
        }

        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit

        override fun onAddStream(stream: MediaStream?) = Unit

        override fun onRemoveStream(stream: MediaStream?) = Unit

        override fun onDataChannel(dataChannel: DataChannel?) = Unit

        override fun onRenegotiationNeeded() = Unit

        override fun onTrack(transceiver: RtpTransceiver) {
            val track = transceiver.receiver.track()
            if (track is VideoTrack) {
                remoteVideoTrack = track
                remoteRenderers.forEach { renderer -> runCatching { track.addSink(renderer) } }
            }
        }
    }

    private companion object {
        const val STREAM_ID = "chatui-call-stream"
        const val AUDIO_TRACK_ID = "chatui-audio"
        const val VIDEO_TRACK_ID = "chatui-video"
        const val CAPTURE_THREAD_NAME = "ChatUiCapture"
        const val VIDEO_WIDTH = 640
        const val VIDEO_HEIGHT = 480
        const val VIDEO_FPS = 30
    }
}
