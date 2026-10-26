package com.aegis.chat.call

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.aegis.chat.net.IceCandidateDto
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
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
 * Media never touches the server: only SDP/ICE are relayed, STUN is used for
 * NAT traversal and no TURN server is configured by default (see
 * [TurnConfig]), therefore calls can fail on symmetric NAT / some mobile
 * networks.
 */
class WebRtcEngine(
    context: Context,
    private val media: CallMedia,
    private val turn: TurnConfig? = null,
    private val listener: Listener,
) {
    /** Optional self-hosted TURN relay; not configured by default. */
    data class TurnConfig(val url: String, val username: String, val password: String)

    enum class ConnectionState { Connecting, Connected, Disconnected, Failed }

    interface Listener {
        fun onIceCandidate(candidate: IceCandidateDto)
        fun onConnectionState(connectionState: ConnectionState)
        fun onWarning(message: String)
    }

    private val appContext = context.applicationContext
    private val eglBase: EglBase = EglBase.create()
    private val mainHandler = Handler(Looper.getMainLooper())

    val eglContext: EglBase.Context get() = eglBase.eglBaseContext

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

    private val pendingRemoteCandidates = mutableListOf<IceCandidate>()
    private var remoteDescriptionSet = false

    private val localRenderers = mutableListOf<SurfaceViewRenderer>()
    private val remoteRenderers = mutableListOf<SurfaceViewRenderer>()

    private var connected = false
    private var released = false

    /** Creates the peer connection + local tracks. Returns true when video capture started. */
    fun start(): Boolean {
        check(!released) { "WebRtcEngine already released" }
        synchronized(INIT_LOCK) {
            if (!factoryInitialized) {
                PeerConnectionFactory.initialize(
                    PeerConnectionFactory.InitializationOptions.builder(appContext)
                        .setEnableInternalTracer(false)
                        .createInitializationOptions(),
                )
                factoryInitialized = true
            }
        }
        val pcFactory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase.eglBaseContext))
            .createPeerConnectionFactory()
        factory = pcFactory

        val pc = pcFactory.createPeerConnection(buildConfiguration(), PcObserver())
            ?: throw IllegalStateException("无法创建 PeerConnection（WebRTC 初始化失败）")
        peerConnection = pc

        val source = pcFactory.createAudioSource(MediaConstraints())
        val track = pcFactory.createAudioTrack(AUDIO_TRACK_ID, source)
        audioSource = source
        audioTrack = track
        pc.addTrack(track, listOf(STREAM_ID))

        if (media != CallMedia.Video) return false
        return startLocalVideo(pc)
    }

    /** True once ICE reached CONNECTED and media can flow. */
    fun isConnected(): Boolean = connected

    /** Creates the caller's SDP offer (with local description applied). */
    fun createOffer(onResult: (String?) -> Unit) {
        val pc = peerConnection ?: return onResult(null)
        pc.createOffer(
            object : SdpObserver {
                override fun onCreateSuccess(description: SessionDescription) {
                    pc.setLocalDescription(
                        object : SdpObserver {
                            override fun onSetSuccess() = onResult(description.description)
                            override fun onSetFailure(error: String?) = onResult(null)
                            override fun onCreateSuccess(description: SessionDescription?) = Unit
                            override fun onCreateFailure(error: String?) = Unit
                        },
                        description,
                    )
                }

                override fun onCreateFailure(error: String?) = onResult(null)
                override fun onSetSuccess() = Unit
                override fun onSetFailure(error: String?) = Unit
            },
            MediaConstraints(),
        )
    }

    /** Applies the remote offer, creates the local answer and sends it via [onAnswer]. */
    fun acceptRemoteOffer(offerSdp: String, onAnswer: (String?) -> Unit) {
        val pc = peerConnection ?: return onAnswer(null)
        pc.setRemoteDescription(
            object : SdpObserver {
                override fun onSetSuccess() {
                    remoteDescriptionSet = true
                    flushPendingCandidates()
                    pc.createAnswer(
                        object : SdpObserver {
                            override fun onCreateSuccess(description: SessionDescription) {
                                pc.setLocalDescription(
                                    object : SdpObserver {
                                        override fun onSetSuccess() = onAnswer(description.description)
                                        override fun onSetFailure(error: String?) = onAnswer(null)
                                        override fun onCreateSuccess(description: SessionDescription?) = Unit
                                        override fun onCreateFailure(error: String?) = Unit
                                    },
                                    description,
                                )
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
    }

    /** Applies the caller's answer on the callee side… and vice versa. */
    fun applyRemoteAnswer(answerSdp: String) {
        val pc = peerConnection ?: return
        pc.setRemoteDescription(
            object : SdpObserver {
                override fun onSetSuccess() {
                    remoteDescriptionSet = true
                    flushPendingCandidates()
                }

                override fun onSetFailure(error: String?) =
                    listener.onWarning("应用对方 Answer 失败：${error ?: "未知错误"}")

                override fun onCreateSuccess(description: SessionDescription?) = Unit
                override fun onCreateFailure(error: String?) = Unit
            },
            SessionDescription(SessionDescription.Type.ANSWER, answerSdp),
        )
    }

    fun addRemoteIce(candidate: IceCandidateDto) {
        if (released) return
        val ice = IceCandidate(candidate.sdpMid ?: "", candidate.sdpMLineIndex, candidate.candidate)
        val pc = peerConnection ?: return
        if (!remoteDescriptionSet) {
            pendingRemoteCandidates.add(ice)
        } else if (!pc.addIceCandidate(ice)) {
            listener.onWarning("添加对方 ICE 候选失败")
        }
    }

    fun setMicMuted(muted: Boolean) {
        audioTrack?.setEnabled(!muted)
    }

    fun setVideoEnabled(enabled: Boolean) {
        videoTrack?.setEnabled(enabled)
    }

    /** Flips the camera; returns false when there is no video capturer. */
    fun switchCamera(): Boolean {
        val capturer = capturer ?: return false
        capturer.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFrontFacing: Boolean) {
                usingFrontCamera = isFrontFacing
                mainHandler.post { localRenderers.forEach { it.setMirror(isFrontFacing) } }
            }

            override fun onCameraSwitchError(errorDescription: String?) {
                listener.onWarning("切换摄像头失败：${errorDescription ?: "未知错误"}")
            }
        })
        return true
    }

    /** Attaches a Compose-hosted preview of the local camera (video calls only). */
    fun attachLocalRenderer(renderer: SurfaceViewRenderer) {
        initRenderer(renderer, mirror = usingFrontCamera)
        if (renderer !in localRenderers) {
            localRenderers.add(renderer)
            videoTrack?.addSink(renderer)
        }
    }

    fun detachLocalRenderer(renderer: SurfaceViewRenderer) {
        localRenderers.remove(renderer)
        videoTrack?.removeSink(renderer)
    }

    /** Attaches the remote-party video surface. */
    fun attachRemoteRenderer(renderer: SurfaceViewRenderer) {
        initRenderer(renderer, mirror = false)
        if (renderer !in remoteRenderers) {
            remoteRenderers.add(renderer)
            remoteVideoTrack?.addSink(renderer)
        }
    }

    fun detachRemoteRenderer(renderer: SurfaceViewRenderer) {
        remoteRenderers.remove(renderer)
        remoteVideoTrack?.removeSink(renderer)
    }

    private fun initRenderer(renderer: SurfaceViewRenderer, mirror: Boolean) {
        renderer.init(eglBase.eglBaseContext, null)
        renderer.setEnableHardwareScaler(true)
        renderer.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
        renderer.setMirror(mirror)
    }

    private fun startLocalVideo(pc: PeerConnection): Boolean {
        val camera = createCapturer()
        if (camera == null) {
            listener.onWarning("这台设备没有可用的摄像头，已按语音通话进行")
            return false
        }
        capturer = camera
        val source = factory!!.createVideoSource(false)
        videoSource = source
        val track = factory!!.createVideoTrack(VIDEO_TRACK_ID, source)
        videoTrack = track
        pc.addTrack(track, listOf(STREAM_ID))
        localRenderers.forEach(track::addSink)

        val helper = SurfaceTextureHelper.create("ChatUiCapture", eglBase.eglBaseContext)
        surfaceTextureHelper = helper
        camera.initialize(helper, appContext, source.capturerObserver)
        camera.startCapture(VIDEO_WIDTH, VIDEO_HEIGHT, VIDEO_FPS)
        return true
    }

    private fun createCapturer(): CameraVideoCapturer? {
        if (!Camera2Enumerator.isSupported(appContext)) return null
        val enumerator = Camera2Enumerator(appContext)
        val names = enumerator.deviceNames
        if (names.isEmpty()) return null
        val front = names.firstOrNull { enumerator.isFrontFacing(it) }
        val back = names.firstOrNull { enumerator.isBackFacing(it) }
        val chosen = front ?: back ?: names.first()
        usingFrontCamera = chosen == front || (front == null && chosen == names.first() && back == null)
        return enumerator.createCapturer(chosen, null)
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
        pendingRemoteCandidates.forEach { pc.addIceCandidate(it) }
        pendingRemoteCandidates.clear()
    }

    fun release() {
        if (released) return
        released = true
        runCatching { capturer?.stopCapture() }
        localRenderers.forEach { runCatching { videoTrack?.removeSink(it) } }
        remoteRenderers.forEach { runCatching { remoteVideoTrack?.removeSink(it) } }
        localRenderers.clear()
        remoteRenderers.clear()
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
        runCatching { eglBase.release() }
        peerConnection = null
        factory = null
    }

    private inner class PcObserver : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState?) = Unit

        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) = Unit

        override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) {
            when (newState) {
                PeerConnection.PeerConnectionState.CONNECTED -> {
                    if (!connected) {
                        connected = true
                        listener.onConnectionState(ConnectionState.Connected)
                    }
                }

                PeerConnection.PeerConnectionState.DISCONNECTED ->
                    listener.onConnectionState(ConnectionState.Disconnected)

                PeerConnection.PeerConnectionState.FAILED ->
                    listener.onConnectionState(ConnectionState.Failed)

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
                remoteRenderers.forEach(track::addSink)
            }
        }
    }

    private companion object {
        val INIT_LOCK = Any()

        @Volatile
        var factoryInitialized = false

        const val STREAM_ID = "chatui-call-stream"
        const val AUDIO_TRACK_ID = "chatui-audio"
        const val VIDEO_TRACK_ID = "chatui-video"
        const val VIDEO_WIDTH = 640
        const val VIDEO_HEIGHT = 480
        const val VIDEO_FPS = 30
    }
}
