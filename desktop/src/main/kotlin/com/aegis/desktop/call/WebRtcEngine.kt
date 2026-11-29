package com.aegis.desktop.call

import dev.onvoid.webrtc.CreateSessionDescriptionObserver
import dev.onvoid.webrtc.PeerConnectionFactory
import dev.onvoid.webrtc.PeerConnectionObserver
import dev.onvoid.webrtc.RTCAnswerOptions
import dev.onvoid.webrtc.RTCBundlePolicy
import dev.onvoid.webrtc.RTCConfiguration
import dev.onvoid.webrtc.RTCContinualGatheringPolicy
import dev.onvoid.webrtc.RTCIceCandidate
import dev.onvoid.webrtc.RTCIceServer
import dev.onvoid.webrtc.RTCOfferOptions
import dev.onvoid.webrtc.RTCPeerConnection
import dev.onvoid.webrtc.RTCPeerConnectionState
import dev.onvoid.webrtc.RTCRtpTransceiver
import dev.onvoid.webrtc.RTCRtcpMuxPolicy
import dev.onvoid.webrtc.RTCSdpType
import dev.onvoid.webrtc.RTCSessionDescription
import dev.onvoid.webrtc.SetSessionDescriptionObserver
import dev.onvoid.webrtc.media.FourCC
import dev.onvoid.webrtc.media.MediaDevices
import dev.onvoid.webrtc.media.audio.AudioDevice
import dev.onvoid.webrtc.media.audio.AudioDeviceModule
import dev.onvoid.webrtc.media.audio.AudioLayer
import dev.onvoid.webrtc.media.audio.AudioOptions
import dev.onvoid.webrtc.media.audio.AudioTrack
import dev.onvoid.webrtc.media.audio.AudioTrackSource
import dev.onvoid.webrtc.media.video.VideoBufferConverter
import dev.onvoid.webrtc.media.video.VideoCaptureCapability
import dev.onvoid.webrtc.media.video.VideoDevice
import dev.onvoid.webrtc.media.video.VideoDeviceSource
import dev.onvoid.webrtc.media.video.VideoFrame
import dev.onvoid.webrtc.media.video.VideoTrack
import dev.onvoid.webrtc.media.video.VideoTrackSink
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The media side of a 1:1 call, as seen by [CallController] — the desktop
 * counterpart of the Android `CallEngine`. No method may throw: [start]
 * reports a fatal failure through [startError] and "audio only" through its
 * return value, so the controller ends the call with a readable reason or
 * downgrades video to voice.
 */
interface CallEngine {

    enum class ConnectionState { Connecting, Connected, Disconnected, Failed }

    interface Listener {
        fun onIceCandidate(candidate: IceCandidateDto)
        fun onConnectionState(state: ConnectionState)
        fun onWarning(message: String)

        /** The camera is unusable; the call continues with audio only. */
        fun onVideoUnavailable(message: String) = onWarning(message)
    }

    /** Non-null when the last [start] failed outright (the call cannot go on). */
    val startError: String?

    /**
     * Creates the peer connection and the local tracks. Never throws.
     *
     * @return true when the camera is capturing; false means "audio only".
     */
    fun start(): Boolean

    fun createOffer(onResult: (String?) -> Unit)
    fun acceptRemoteOffer(offerSdp: String, onAnswer: (String?) -> Unit)
    fun applyRemoteAnswer(answerSdp: String)
    fun addRemoteIce(candidate: IceCandidateDto)

    fun setMicMuted(muted: Boolean)
    fun setVideoEnabled(enabled: Boolean)

    /** Desktop: mute/unmute the remote audio ("扬声器" toggle). */
    fun setSpeakerEnabled(enabled: Boolean)

    fun switchCamera(): Boolean

    /** Re-points the capture source at a [CallDevices] descriptor; false if unusable. */
    fun useCamera(descriptor: String?): Boolean

    fun useMicrophone(descriptor: String?): Boolean
    fun useSpeaker(descriptor: String?): Boolean

    /** Stops capture and frees every native resource; safe to call repeatedly. */
    fun release()
}

/**
 * WebRTC media implementation on top of `dev.onvoid.webrtc:webrtc-java`.
 *
 * Verified on Debian 13 / x86_64 with webrtc-java 1.0.2 (see
 * `NOTES-desktop-calls.md`): the bundled `libwebrtc-java-linux-x86_64.so`
 * loads from the classpath, a full local offer/answer/ICE loop reaches
 * CONNECTED, a 640x480 camera frame is converted to RGBA natively and audio
 * device selection through a custom [AudioDeviceModule] works.
 *
 * Threading: WebRTC callbacks arrive on native threads; the renderers are
 * invoked from there (they must copy the pixels before returning — the
 * `ByteArray` passed to [CallFrameRenderer] is freshly allocated per frame) and
 * everything that touches Compose state is bounced to the controller's main
 * dispatcher.
 */
class WebRtcEngine(
    private val media: CallMedia,
    private val selection: CallDevices.Selection,
    private val turn: TurnConfig? = null,
    private val listener: CallEngine.Listener,
) : CallEngine {

    /** Optional self-hosted TURN relay; STUN-only when null (same as Android). */
    data class TurnConfig(val url: String, val username: String, val password: String)

    /** Where decoded frames go; set by the call screen. May be null. */
    @Volatile
    var remoteRenderer: CallFrameRenderer? = null

    /** Local camera preview (small self-view). */
    @Volatile
    var localRenderer: CallFrameRenderer? = null

    @Volatile
    private var factory: PeerConnectionFactory? = null

    @Volatile
    private var peerConnection: RTCPeerConnection? = null

    @Volatile
    private var audioSource: AudioTrackSource? = null

    @Volatile
    private var audioTrack: AudioTrack? = null

    @Volatile
    private var audioModule: AudioDeviceModule? = null

    @Volatile
    private var videoSource: VideoDeviceSource? = null

    @Volatile
    private var videoTrack: VideoTrack? = null

    @Volatile
    private var remoteVideoTrack: VideoTrack? = null

    @Volatile
    private var remoteSink: VideoTrackSink? = null

    @Volatile
    private var localSink: VideoTrackSink? = null

    @Volatile
    private var currentCamera: VideoDevice? = null

    @Volatile
    private var videoActive = false

    @Volatile
    private var started = false

    @Volatile
    private var startFailure: String? = null

    private val released = AtomicBoolean(false)
    private val renderBusy = AtomicBoolean(false)
    private val pendingCandidates = mutableListOf<IceCandidateDto>()

    override val startError: String? get() = startFailure

    // -- Start ----------------------------------------------------------------

    override fun start(): Boolean {
        if (started) return videoActive
        started = true
        return try {
            // A custom module lets the dropdown pick a concrete microphone /
            // speaker; without it WebRTC still works with the system default.
            val module = runCatching { AudioDeviceModule(AudioLayer.kPlatformDefaultAudio) }.getOrNull()
            audioModule = module
            module?.let { applyAudioSelection(it) }

            val builder = PeerConnectionFactory.builder()
            if (module != null) builder.setAudioDeviceModule(module)
            val created = builder.build()
            factory = created

            val pc = created.createPeerConnection(buildConfiguration(), Observer())
            if (pc == null) {
                startFailure = "无法创建 PeerConnection"
                return false
            }
            peerConnection = pc

            val source = created.createAudioSource(
                AudioOptions().apply {
                    echoCancellation = true
                    autoGainControl = true
                    noiseSuppression = true
                },
            )
            val track = created.createAudioTrack(AUDIO_TRACK_ID, source)
            audioSource = source
            audioTrack = track
            pc.addTrack(track, listOf(STREAM_ID))

            if (media != CallMedia.Video) return false
            startLocalVideo(created, pc)
        } catch (t: Throwable) {
            startFailure = "WebRTC 初始化失败：${t.message ?: t.javaClass.simpleName}"
            false
        }
    }

    private fun applyAudioSelection(module: AudioDeviceModule) {
        selection.microphone?.let { descriptor ->
            val device = runCatching { module.recordingDevices.firstOrNull { it.descriptor == descriptor } }
                .getOrNull()
            if (device != null) runCatching { module.setRecordingDevice(device) }
        }
        selection.speaker?.let { descriptor ->
            val device = runCatching { module.playoutDevices.firstOrNull { it.descriptor == descriptor } }
                .getOrNull()
            if (device != null) runCatching { module.setPlayoutDevice(device) }
        }
    }

    private fun startLocalVideo(created: PeerConnectionFactory, pc: RTCPeerConnection): Boolean {
        val cameras = runCatching { MediaDevices.getVideoCaptureDevices() }.getOrDefault(emptyList())
        if (cameras.isEmpty()) {
            listener.onVideoUnavailable("没有检测到摄像头，已转为语音通话")
            return false
        }
        val device = selection.camera?.let { descriptor ->
            cameras.firstOrNull { it.descriptor == descriptor }
        } ?: cameras.firstOrNull()
        if (device == null) {
            listener.onVideoUnavailable("没有检测到摄像头，已转为语音通话")
            return false
        }

        val capabilities = runCatching { MediaDevices.getVideoCaptureCapabilities(device) }
            .getOrDefault(emptyList())
        val capability = capabilities.firstOrNull { it.width == 640 && it.height == 480 }
            ?: capabilities.firstOrNull()
            ?: VideoCaptureCapability(640, 480, 30)

        val source = VideoDeviceSource()
        return try {
            source.setVideoCaptureDevice(device)
            source.setVideoCaptureCapability(capability)
            source.start()
            val track = created.createVideoTrack(VIDEO_TRACK_ID, source)
            val sink = VideoTrackSink { frame -> deliver(frame, local = true) }
            track.addSink(sink)
            pc.addTrack(track, listOf(STREAM_ID))
            videoSource = source
            videoTrack = track
            localSink = sink
            currentCamera = device
            videoActive = true
            true
        } catch (t: Throwable) {
            runCatching { source.stop() }
            runCatching { source.dispose() }
            listener.onVideoUnavailable("摄像头打开失败：${t.message ?: t.javaClass.simpleName}")
            false
        }
    }

    private fun buildConfiguration(): RTCConfiguration = RTCConfiguration().apply {
        iceServers = buildList {
            add(RTCIceServer().apply { urls = listOf(DEFAULT_STUN_URL) })
            turn?.let { relay ->
                add(
                    RTCIceServer().apply {
                        urls = listOf(relay.url)
                        username = relay.username
                        password = relay.password
                    },
                )
            }
        }
        bundlePolicy = RTCBundlePolicy.MAX_BUNDLE
        rtcpMuxPolicy = RTCRtcpMuxPolicy.REQUIRE
        continualGatheringPolicy = RTCContinualGatheringPolicy.GATHER_CONTINUALLY
    }

    // -- Signalling -----------------------------------------------------------

    override fun createOffer(onResult: (String?) -> Unit) {
        val pc = peerConnection ?: run { onResult(null); return }
        pc.createOffer(
            RTCOfferOptions(),
            object : CreateSessionDescriptionObserver {
                override fun onSuccess(description: RTCSessionDescription) {
                    pc.setLocalDescription(
                        description,
                        object : SetSessionDescriptionObserver {
                            override fun onSuccess() = onResult(description.sdp)
                            override fun onFailure(error: String) {
                                listener.onWarning("设置本地描述失败：$error")
                                onResult(null)
                            }
                        },
                    )
                }

                override fun onFailure(error: String) {
                    listener.onWarning("生成 offer 失败：$error")
                    onResult(null)
                }
            },
        )
    }

    override fun acceptRemoteOffer(offerSdp: String, onAnswer: (String?) -> Unit) {
        val pc = peerConnection ?: run { onAnswer(null); return }
        pc.setRemoteDescription(
            RTCSessionDescription(RTCSdpType.OFFER, offerSdp),
            object : SetSessionDescriptionObserver {
                override fun onSuccess() {
                    flushPendingCandidates()
                    pc.createAnswer(
                        RTCAnswerOptions(),
                        object : CreateSessionDescriptionObserver {
                            override fun onSuccess(description: RTCSessionDescription) {
                                pc.setLocalDescription(
                                    description,
                                    object : SetSessionDescriptionObserver {
                                        override fun onSuccess() = onAnswer(description.sdp)
                                        override fun onFailure(error: String) {
                                            listener.onWarning("设置本地描述失败：$error")
                                            onAnswer(null)
                                        }
                                    },
                                )
                            }

                            override fun onFailure(error: String) {
                                listener.onWarning("生成 answer 失败：$error")
                                onAnswer(null)
                            }
                        },
                    )
                }

                override fun onFailure(error: String) {
                    listener.onWarning("设置远端 offer 失败：$error")
                    onAnswer(null)
                }
            },
        )
    }

    override fun applyRemoteAnswer(answerSdp: String) {
        val pc = peerConnection ?: return
        pc.setRemoteDescription(
            RTCSessionDescription(RTCSdpType.ANSWER, answerSdp),
            object : SetSessionDescriptionObserver {
                override fun onSuccess() = flushPendingCandidates()
                override fun onFailure(error: String) {
                    listener.onWarning("设置远端 answer 失败：$error")
                }
            },
        )
    }

    override fun addRemoteIce(candidate: IceCandidateDto) {
        val pc = peerConnection ?: return
        if (pc.remoteDescription == null) {
            synchronized(pendingCandidates) { pendingCandidates += candidate }
            return
        }
        applyCandidate(pc, candidate)
    }

    private fun flushPendingCandidates() {
        val pc = peerConnection ?: return
        val queued = synchronized(pendingCandidates) {
            pendingCandidates.toList().also { pendingCandidates.clear() }
        }
        queued.forEach { applyCandidate(pc, it) }
    }

    private fun applyCandidate(pc: RTCPeerConnection, candidate: IceCandidateDto) {
        if (candidate.candidate.isBlank()) return
        runCatching {
            pc.addIceCandidate(
                RTCIceCandidate(candidate.sdpMid ?: "", candidate.sdpMLineIndex, candidate.candidate),
            )
        }.onFailure { listener.onWarning("添加 ICE 候选失败：${it.message}") }
    }

    // -- Controls -------------------------------------------------------------

    override fun setMicMuted(muted: Boolean) {
        runCatching { audioTrack?.setEnabled(!muted) }
    }

    override fun setVideoEnabled(enabled: Boolean) {
        runCatching { videoTrack?.setEnabled(enabled) }
        val source = videoSource ?: return
        runCatching { if (enabled) source.start() else source.stop() }
    }

    override fun setSpeakerEnabled(enabled: Boolean) {
        runCatching { peerConnection?.setAudioPlayout(enabled) }
    }

    override fun switchCamera(): Boolean {
        val cameras = runCatching { MediaDevices.getVideoCaptureDevices() }.getOrDefault(emptyList())
        if (cameras.size < 2) return false
        val currentIndex = cameras.indexOfFirst { it.descriptor == currentCamera?.descriptor }
        val next = cameras[(currentIndex + 1).mod(cameras.size)]
        return useCamera(next.descriptor)
    }

    override fun useCamera(descriptor: String?): Boolean {
        val source = videoSource ?: return false
        val device = CallDevices.camera(descriptor) ?: return false
        if (device.descriptor == currentCamera?.descriptor) return true
        return try {
            source.stop()
            source.setVideoCaptureDevice(device)
            source.start()
            currentCamera = device
            true
        } catch (t: Throwable) {
            listener.onWarning("切换摄像头失败：${t.message ?: t.javaClass.simpleName}")
            false
        }
    }

    override fun useMicrophone(descriptor: String?): Boolean {
        val module = audioModule ?: return false
        val device = findAudioDevice(descriptor, module.recordingDevices) ?: return false
        return runCatching { module.setRecordingDevice(device) }.isSuccess
    }

    override fun useSpeaker(descriptor: String?): Boolean {
        val module = audioModule ?: return false
        val device = findAudioDevice(descriptor, module.playoutDevices) ?: return false
        return runCatching { module.setPlayoutDevice(device) }.isSuccess
    }

    private fun findAudioDevice(descriptor: String?, devices: List<AudioDevice>): AudioDevice? {
        if (descriptor.isNullOrBlank()) return null
        return devices.firstOrNull { it.descriptor == descriptor }
    }

    // -- Frames ---------------------------------------------------------------

    private fun deliver(frame: VideoFrame, local: Boolean) {
        val renderer = if (local) localRenderer else remoteRenderer
        if (renderer == null) return
        // One conversion at a time: a slow UI thread drops frames instead of
        // queueing them up (the capture pipeline keeps running regardless).
        if (!renderBusy.compareAndSet(false, true)) return
        try {
            val buffer = frame.buffer
            val width = buffer.width
            val height = buffer.height
            if (width <= 0 || height <= 0) return
            val pixels = ByteArray(width * height * 4)
            VideoBufferConverter.convertFromI420(buffer, pixels, FourCC.RGBA)
            renderer.onFrame(width, height, pixels)
        } catch (_: Throwable) {
            // A dropped frame is never worth ending the call over.
        } finally {
            renderBusy.set(false)
        }
    }

    // -- Peer connection callbacks -------------------------------------------

    private inner class Observer : PeerConnectionObserver {
        override fun onIceCandidate(candidate: RTCIceCandidate) {
            listener.onIceCandidate(
                IceCandidateDto(
                    candidate = candidate.sdp,
                    sdpMid = candidate.sdpMid,
                    sdpMLineIndex = candidate.sdpMLineIndex,
                ),
            )
        }

        override fun onConnectionChange(newState: RTCPeerConnectionState) {
            listener.onConnectionState(
                when (newState) {
                    RTCPeerConnectionState.CONNECTED -> CallEngine.ConnectionState.Connected
                    RTCPeerConnectionState.DISCONNECTED -> CallEngine.ConnectionState.Disconnected
                    RTCPeerConnectionState.FAILED -> CallEngine.ConnectionState.Failed
                    else -> CallEngine.ConnectionState.Connecting
                },
            )
        }

        override fun onTrack(transceiver: RTCRtpTransceiver) {
            val track = runCatching { transceiver.receiver?.track as? VideoTrack }.getOrNull() ?: return
            val sink = VideoTrackSink { frame -> deliver(frame, local = false) }
            runCatching { track.addSink(sink) }
            remoteVideoTrack = track
            remoteSink = sink
        }
    }

    // -- Teardown -------------------------------------------------------------

    override fun release() {
        if (!released.compareAndSet(false, true)) return
        runCatching { remoteSink?.let { sink -> remoteVideoTrack?.removeSink(sink) } }
        runCatching { localSink?.let { sink -> videoTrack?.removeSink(sink) } }
        runCatching { videoSource?.stop() }
        runCatching { peerConnection?.close() }
        runCatching { videoTrack?.dispose() }
        runCatching { audioTrack?.dispose() }
        runCatching { videoSource?.dispose() }
        runCatching { audioSource?.dispose() }
        // The factory owns the AudioDeviceModule, so disposing it is enough.
        runCatching { factory?.dispose() }
        videoTrack = null
        audioTrack = null
        videoSource = null
        audioSource = null
        audioModule = null
        peerConnection = null
        factory = null
        remoteVideoTrack = null
        remoteSink = null
        localSink = null
        videoActive = false
    }

    private companion object {
        const val AUDIO_TRACK_ID = "aegis-audio"
        const val VIDEO_TRACK_ID = "aegis-video"
        const val STREAM_ID = "aegis-call"
        const val DEFAULT_STUN_URL = "stun:stun.l.google.com:19302"
    }
}

