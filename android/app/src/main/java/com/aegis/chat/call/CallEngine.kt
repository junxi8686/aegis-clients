package com.aegis.chat.call

import android.content.Context
import com.aegis.chat.net.IceCandidateDto
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.PeerConnectionFactory

/**
 * The media side of a 1:1 call, as seen by [CallController].
 *
 * The only production implementation is [WebRtcEngine]; the interface exists so
 * the "user tapped call → media failed" hardening can be unit-tested on the JVM
 * with a fake engine (the WebRTC natives need a real device).
 *
 * Contract for every implementation: no method may throw. [start] reports a
 * fatal failure through [startError] and "audio only" through its return value,
 * so [CallController] can either end the call with a readable reason or
 * downgrade a video call to a voice call.
 */
interface CallEngine {

    enum class ConnectionState { Connecting, Connected, Disconnected, Failed }

    interface Listener {
        fun onIceCandidate(candidate: IceCandidateDto)

        fun onConnectionState(connectionState: ConnectionState)

        fun onWarning(message: String)

        /**
         * The camera is unusable (missing, busy, permission revoked, OEM error,
         * unplugged). The call must continue **without local video**: [issue] is
         * what the preview placeholder explains, [message] the detail-rich
         * sentence shown as a toast.
         *
         * Delivered at most once per call ([WebRtcEngine] latches it), so a
         * camera that keeps erroring cannot spam the user.
         */
        fun onVideoUnavailable(issue: LocalVideoIssue, message: String)
    }

    /** Non-null when the last [start] failed outright (the call cannot go on). */
    val startError: String?

    /**
     * Creates the peer connection and the local tracks. Never throws.
     *
     * @return true when the camera is capturing; false means "audio only"
     * (either an audio call or a video call whose camera is unavailable) or
     * that [startError] was set.
     */
    fun start(): Boolean

    fun createOffer(onResult: (String?) -> Unit)

    fun acceptRemoteOffer(offerSdp: String, onAnswer: (String?) -> Unit)

    fun applyRemoteAnswer(answerSdp: String)

    fun addRemoteIce(candidate: IceCandidateDto)

    fun setMicMuted(muted: Boolean)

    fun setVideoEnabled(enabled: Boolean)

    /** Flips the camera; false when there is no usable video capturer. */
    fun switchCamera(): Boolean

    /** Stops capture and frees every native resource; safe to call repeatedly. */
    fun release()
}

/**
 * Seam over the native WebRTC entry points (EGL context, peer-connection
 * factory, camera capturer).
 *
 * Production always uses [Default]. The seam exists because those three calls
 * are the ones that throw on real devices (no GL context, camera busy, OEM
 * Camera2 quirks) and because they cannot run in a JVM unit test at all — the
 * tests inject a fake instead and assert that a failure never escapes.
 */
interface CallMediaHooks {

    /** A created capturer plus whether it looks at the front camera. */
    data class CapturerHandle(val capturer: CameraVideoCapturer, val frontFacing: Boolean)

    /** Null when the device has no usable GL context (video is then impossible). */
    fun createEglBase(): EglBase?

    /** Null when WebRTC itself failed to initialize. */
    fun createPeerConnectionFactory(context: Context, eglContext: EglBase.Context?): PeerConnectionFactory?

    /**
     * Whether CAMERA is granted right now (it can be revoked while the app is in
     * the background). Without it `Camera2Enumerator.createCapturer` opens the
     * device anyway and the failure lands on the capture thread as a
     * `SecurityException` — checked up front instead, so the call can degrade
     * with the right message.
     *
     * Default is `true` so a fake stack that does not model permissions still
     * exercises the capture path; the production stack checks for real.
     */
    fun hasCameraPermission(context: Context): Boolean = true

    /** Null when the device has no camera at all; may throw on a broken OEM stack. */
    fun createCapturer(
        context: Context,
        events: CameraVideoCapturer.CameraEventsHandler,
    ): CapturerHandle?

    companion object {
        /** Real WebRTC stack (device only). */
        val Default: CallMediaHooks = object : CallMediaHooks {

            override fun createEglBase(): EglBase = EglBase.create()

            /**
             * A revoked permission is checked here instead of being discovered on
             * the capture thread: `Camera2Enumerator.createCapturer` would throw
             * a `SecurityException` there, far from any UI that could explain it.
             */
            override fun hasCameraPermission(context: Context): Boolean = runCatching {
                context.checkSelfPermission(android.Manifest.permission.CAMERA) ==
                    android.content.pm.PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)

            override fun createPeerConnectionFactory(
                context: Context,
                eglContext: EglBase.Context?,
            ): PeerConnectionFactory {
                synchronized(INIT_LOCK) {
                    if (!factoryInitialized) {
                        PeerConnectionFactory.initialize(
                            PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
                                .setEnableInternalTracer(false)
                                .createInitializationOptions(),
                        )
                        factoryInitialized = true
                    }
                }
                val builder = PeerConnectionFactory.builder()
                if (eglContext != null) {
                    builder.setVideoEncoderFactory(DefaultVideoEncoderFactory(eglContext, true, true))
                    builder.setVideoDecoderFactory(DefaultVideoDecoderFactory(eglContext))
                }
                return builder.createPeerConnectionFactory()
            }

            override fun createCapturer(
                context: Context,
                events: CameraVideoCapturer.CameraEventsHandler,
            ): CapturerHandle? {
                if (!Camera2Enumerator.isSupported(context)) return null
                val enumerator = Camera2Enumerator(context)
                val names = enumerator.deviceNames
                if (names.isEmpty()) return null
                val front = names.firstOrNull { enumerator.isFrontFacing(it) }
                val back = names.firstOrNull { enumerator.isBackFacing(it) }
                val chosen = front ?: back ?: names.firstOrNull() ?: return null
                val capturer = enumerator.createCapturer(chosen, events) ?: return null
                return CapturerHandle(capturer, frontFacing = chosen == front)
            }
        }

        private val INIT_LOCK = Any()

        @Volatile
        private var factoryInitialized = false
    }
}
