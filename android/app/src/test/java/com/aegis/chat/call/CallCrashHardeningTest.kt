package com.aegis.chat.call

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aegis.chat.i18n.Lang
import com.aegis.chat.i18n.SelectedLangTag
import com.aegis.chat.i18n.StringsZh
import com.aegis.chat.log.AppLog
import com.aegis.chat.net.IceCandidateDto
import com.aegis.chat.net.ServerEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.webrtc.CameraVideoCapturer
import org.webrtc.CapturerObserver
import org.webrtc.PeerConnectionFactory
import org.webrtc.SurfaceTextureHelper
import java.util.concurrent.atomic.AtomicReference

/**
 * Crash regression tests for the 1:1 voice/video call path.
 *
 * The user report is "语音/视频通话会关掉、会闪退". Every test here corresponds
 * to a way the process used to die:
 *
 *  1. `check(!released)` in `WebRtcEngine.start()` → IllegalStateException on a
 *     second call with a released engine;
 *  2. `factory!!` in `startLocalVideo()` → NPE when WebRTC failed to init;
 *  3. a camera that is missing/busy/in a broken OEM state → the whole process
 *     crashed instead of falling back to a voice call;
 *  4. an engine exception escaping `CallController` → the call was left
 *     dangling with the foreground service still running.
 *
 * These run on the JVM (Robolectric) with a fake media stack: the real WebRTC
 * natives need a device, so [CallMediaHooks] and [CallEngine] are the seams.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class CallCrashHardeningTest {

    private val appContext: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        AppLog.clear()
        CallForegroundService.running = false
        // 断言的文案来自 Strings；Robolectric 默认系统语言是 en，这里固定中文，
        // 让 `stringsNow()` 解析到 StringsZh（与本类里按 StringsZh 精确断言一致）。
        SelectedLangTag.tag = Lang.ZH_CN.tag
    }

    @After
    fun tearDown() {
        CallForegroundService.running = false
        SelectedLangTag.reset()
    }

    // -- Engine: start() never throws -----------------------------------------

    @Test
    fun startAfterReleaseReturnsFalseInsteadOfThrowing() {
        val listener = RecordingListener()
        val engine = WebRtcEngine(
            context = appContext,
            media = CallMedia.Video,
            listener = listener,
            hooks = FakeHooks(),
        )

        engine.release()
        // Used to be `check(!released)` → IllegalStateException → crash.
        assertFalse(engine.start())
        assertNotNull(engine.startError)
        assertTrue(AppLog.snapshot().any { it.category == "CALL" && it.message.contains("released") })

        // A second call must not touch the released native objects either.
        engine.release()
        assertFalse(engine.start())
    }

    @Test
    fun engineStartFailureIsReportedNotThrown() {
        // WebRTC init failing (null factory) used to be an NPE / IllegalState.
        val listener = RecordingListener()
        val engine = WebRtcEngine(
            context = appContext,
            media = CallMedia.Audio,
            listener = listener,
            hooks = FakeHooks(factory = null),
        )

        assertFalse(engine.start())
        assertNotNull(engine.startError)
        assertTrue(engine.startError.orEmpty().contains("PeerConnectionFactory"))
        assertTrue(AppLog.snapshot().any { it.category == "CALL" && it.message.contains("engine start failed") })
    }

    // -- Engine: video path degrades instead of crashing -----------------------

    @Test
    fun startLocalVideoWithoutFactoryDoesNotNpe() {
        // `factory!!` lived here: a null factory used to NPE inside capture.
        val listener = RecordingListener()
        val capturer = FakeCapturer()
        val engine = WebRtcEngine(
            context = appContext,
            media = CallMedia.Video,
            listener = listener,
            hooks = FakeHooks(capturer = { CallMediaHooks.CapturerHandle(capturer, true) }),
        )

        assertFalse(engine.startLocalVideo(null))
        // i18n 后文案来自 Strings：用 StringsZh 的精确值断言，不依赖测试进程
        // 的默认语言（Robolectric 默认 en，旧断言写死中文会失败）。
        assertTrue(listener.videoUnavailable.any { it == StringsZh.callVideoChannelNotReady })
        assertFalse(capturer.started)
    }

    @Test
    fun missingCameraDegradesToAudioWithWarning() {
        val listener = RecordingListener()
        val engine = WebRtcEngine(
            context = appContext,
            media = CallMedia.Video,
            listener = listener,
            hooks = FakeHooks(capturer = { null }),
        )

        assertFalse(engine.startLocalVideo(null))
        assertTrue(listener.videoUnavailable.any { it == StringsZh.callNoCamera })
    }

    @Test
    fun brokenCameraStackDegradesToAudioWithWarning() {
        // Camera2Enumerator itself throwing (camera disabled / OEM bug).
        val listener = RecordingListener()
        val engine = WebRtcEngine(
            context = appContext,
            media = CallMedia.Video,
            listener = listener,
            hooks = FakeHooks(capturer = { throw IllegalStateException("camera disabled by policy") }),
        )

        assertFalse(engine.startLocalVideo(null))
        assertTrue(
            listener.videoUnavailable.any {
                it == StringsZh.callCameraInitFailed("camera disabled by policy")
            },
        )
        assertEquals(listOf(LocalVideoIssue.InitFailed), listener.videoIssues)
        assertTrue(AppLog.snapshot().any { it.category == "ERR" && it.message.contains("CALL.engine.capturer") })
    }

    @Test
    fun cameraErrorFromCaptureThreadDowngradesInsteadOfKillingTheProcess() {
        // Head suspect for "视频通话闪退": the OEM Camera2 stack reports the
        // failure on its capture thread (camera busy, device disconnected). It
        // used to reach the default uncaught handler and close the app.
        val listener = RecordingListener()
        val capturer = FakeCapturer()
        var events: CameraVideoCapturer.CameraEventsHandler? = null
        val hooks = object : CallMediaHooks {
            override fun createEglBase() = null

            override fun createPeerConnectionFactory(
                context: Context,
                eglContext: org.webrtc.EglBase.Context?,
            ): PeerConnectionFactory? = null

            override fun createCapturer(
                context: Context,
                events_: CameraVideoCapturer.CameraEventsHandler,
            ): CallMediaHooks.CapturerHandle {
                events = events_
                return CallMediaHooks.CapturerHandle(capturer, true)
            }
        }
        val engine = WebRtcEngine(
            context = appContext,
            media = CallMedia.Video,
            listener = listener,
            hooks = hooks,
        )

        // Creates the capturer (and therefore registers the events handler). The
        // fake stack has no peer-connection factory, so this only downgrades.
        assertFalse(engine.startLocalVideo(null))
        val handler = events
        assertNotNull(handler)

        // Fire on the "capture thread": must not throw, must stop capture and
        // must reach the listener instead of the uncaught-exception handler.
        handler!!.onCameraError("Camera device is in use by another app")
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(1, capturer.stopCalls)
        assertTrue(AppLog.snapshot().any { it.message.contains("camera failure (InUse)") })
        // The very first video failure wins the notice (the fake stack had
        // already reported the missing factory), so only check it reached one.
        assertTrue(listener.videoUnavailable.isNotEmpty())
    }

    @Test
    fun cameraPermissionDeniedNeverTouchesTheCameraStack() {
        // CAMERA revoked from Settings while the app was in the background: the
        // old code opened the device anyway and the failure surfaced on the
        // capture thread as a SecurityException nobody could explain.
        val listener = RecordingListener()
        var capturerRequested = false
        val hooks = object : CallMediaHooks {
            override fun createEglBase() = null

            override fun createPeerConnectionFactory(
                context: Context,
                eglContext: org.webrtc.EglBase.Context?,
            ): PeerConnectionFactory? = null

            override fun hasCameraPermission(context: Context): Boolean = false

            override fun createCapturer(
                context: Context,
                events: CameraVideoCapturer.CameraEventsHandler,
            ): CallMediaHooks.CapturerHandle? {
                capturerRequested = true
                return null
            }
        }
        val engine = WebRtcEngine(
            context = appContext,
            media = CallMedia.Video,
            listener = listener,
            hooks = hooks,
        )

        assertFalse(engine.startLocalVideo(null))
        assertFalse(capturerRequested)
        assertEquals(listOf(LocalVideoIssue.PermissionDenied), listener.videoIssues)
        assertEquals(listOf(StringsZh.callLocalVideoPermissionDenied), listener.videoUnavailable)
        engine.release()
    }

    @Test
    fun cameraInUseIsClassifiedFromTheOemMessage() {
        // "Camera device is in use by another app" must land on its own reason,
        // so the banner says "被其它应用占用" instead of the generic "启动失败".
        AppLog.clear()
        val listener = RecordingListener()
        val capturer = FakeCapturer()
        var events: CameraVideoCapturer.CameraEventsHandler? = null
        val hooks = object : CallMediaHooks {
            override fun createEglBase() = null

            override fun createPeerConnectionFactory(
                context: Context,
                eglContext: org.webrtc.EglBase.Context?,
            ): PeerConnectionFactory? = null

            override fun createCapturer(
                context: Context,
                events_: CameraVideoCapturer.CameraEventsHandler,
            ): CallMediaHooks.CapturerHandle {
                events = events_
                return CallMediaHooks.CapturerHandle(capturer, true)
            }
        }
        val engine = WebRtcEngine(
            context = appContext,
            media = CallMedia.Video,
            listener = listener,
            hooks = hooks,
        )

        // The fake stack has no factory, so the capture never starts; the camera
        // object is still created and its event handler registered.
        assertFalse(engine.startLocalVideo(null))
        events!!.onCameraError("Camera device is in use by another app")
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(AppLog.snapshot().any { it.message.contains("camera failure (InUse)") })
        assertEquals(1, capturer.stopCalls)
        engine.release()
    }

    // -- Controller: engine failure ends the call, no crash --------------------

    @Test
    fun engineExceptionEndsCallAndStopsForegroundService() {
        val notices = mutableListOf<String>()
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val controller = CallController(
            context = appContext,
            transport = FakeTransport(),
            scope = scope,
            onNotice = { notices += it },
            engineFactory = { _, _, _ -> FakeEngine(startThrows = true) },
        )
        CallForegroundService.running = true
        try {
            controller.start()
            controller.startOutgoing("u2", "Bob", CallMedia.Video)

            assertEquals(CallPhase.Ended, controller.state.phase)
            assertEquals(CallEndReason.Failed, controller.state.endReason)
            assertEquals(
                StringsZh.callStartFailed("EGL 初始化失败"),
                controller.state.detail,
            )
            // The foreground service must not be left running behind an ended call.
            assertFalse(CallForegroundService.running)
            assertTrue(AppLog.snapshot().any { it.category == "ERR" && it.message.contains("CALL.engine.start") })
            assertTrue(AppLog.snapshot().any { it.category == "CALL" && it.message.contains("call ended") })
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun engineFactoryFailureEndsCallInsteadOfCrashing() {
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val controller = CallController(
            context = appContext,
            transport = FakeTransport(),
            scope = scope,
            // The constructor of WebRtcEngine used to create EGL eagerly: a throw
            // here used to escape startOutgoing.
            engineFactory = { _, _, _ -> throw IllegalStateException("EglBase.create failed") },
        )
        try {
            controller.start()
            controller.startOutgoing("u2", "Bob", CallMedia.Video)

            assertEquals(CallPhase.Ended, controller.state.phase)
            assertEquals(CallEndReason.Failed, controller.state.endReason)
            assertTrue(controller.state.detail.contains("EglBase.create failed"))
            assertFalse(CallForegroundService.running)
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun cameraUnavailableKeepsTheVideoCallWithoutLocalPicture() {
        val notices = mutableListOf<String>()
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val engine = FakeEngine(videoAvailable = false)
        val controller = CallController(
            context = appContext,
            transport = FakeTransport(),
            scope = scope,
            onNotice = { notices += it },
            engineFactory = { _, _, listener -> engine.also { it.listener = listener } },
        )
        try {
            controller.start()
            controller.startOutgoing("u2", "Bob", CallMedia.Video)

            // Still a live *video* call — only the self-view is gone, so the
            // peer's picture keeps rendering (requirement 5).
            assertEquals(CallPhase.Dialing, controller.state.phase)
            assertEquals(CallMedia.Video, controller.state.media)
            assertFalse(controller.state.cameraEnabled)
            assertEquals(LocalVideoIssue.NoCamera, controller.state.localVideoIssue)
            assertTrue(controller.state.localVideoIssue.isFailure)
            assertEquals(false, engine.videoEnabled)
            assertTrue(notices.any { it == StringsZh.callCameraFallbackVoice })
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun cameraDiesMidCallAndDowngradesWithoutDroppingTheCall() {
        val notices = mutableListOf<String>()
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val engine = FakeEngine()
        val controller = CallController(
            context = appContext,
            transport = FakeTransport(),
            scope = scope,
            onNotice = { notices += it },
            engineFactory = { _, _, listener -> engine.also { it.listener = listener } },
        )
        try {
            controller.start()
            controller.startOutgoing("u2", "Bob", CallMedia.Video)
            assertEquals(CallMedia.Video, controller.state.media)

            // Camera thread reports a failure (camera used by another app).
            engine.listener?.onVideoUnavailable(
                LocalVideoIssue.InUse,
                "摄像头不可用（摄像头已断开），已按语音通话进行",
            )

            assertEquals(CallMedia.Video, controller.state.media)
            assertEquals(CallPhase.Dialing, controller.state.phase)
            assertEquals(LocalVideoIssue.InUse, controller.state.localVideoIssue)
            assertTrue(notices.any { it.contains("摄像头已断开") })
            assertFalse(controller.state.isEnded)
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun cameraToggleOnADeadCameraKeepsItOffWithAHint() {
        val notices = mutableListOf<String>()
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val engine = FakeEngine(videoAvailable = false)
        val controller = CallController(
            context = appContext,
            transport = FakeTransport(),
            scope = scope,
            onNotice = { notices += it },
            engineFactory = { _, _, listener -> engine.also { it.listener = listener } },
        )
        try {
            controller.start()
            controller.startOutgoing("u2", "Bob", CallMedia.Video)
            assertEquals(LocalVideoIssue.NoCamera, controller.state.localVideoIssue)

            controller.toggleCamera()

            // Pressing "camera on" must not flip the UI to a black preview.
            assertFalse(controller.state.cameraEnabled)
            assertEquals(LocalVideoIssue.NoCamera, controller.state.localVideoIssue)
            assertTrue(notices.any { it == StringsZh.callCameraStillUnavailable })
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun failedCameraFlipKeepsTheCurrentCamera() {
        val notices = mutableListOf<String>()
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val engine = FakeEngine()
        val controller = CallController(
            context = appContext,
            transport = FakeTransport(),
            scope = scope,
            onNotice = { notices += it },
            engineFactory = { _, _, listener -> engine.also { it.listener = listener } },
        )
        try {
            controller.start()
            controller.startOutgoing("u2", "Bob", CallMedia.Video)
            val frontBefore = controller.state.frontCamera

            // FakeEngine.switchCamera() reports "no capturer".
            controller.switchCamera()

            assertEquals(frontBefore, controller.state.frontCamera)
            assertFalse(controller.state.isEnded)
            assertTrue(notices.any { it == StringsZh.callFlipUnsupported })
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    // -- Diagnostics: a real crash must leave a readable stack -----------------

    @Test
    fun crashHandlerLogsStackToAppLogAndDelegates() {
        val original = Thread.getDefaultUncaughtExceptionHandler()
        val delegated = AtomicReference<Throwable?>(null)
        try {
            Thread.setDefaultUncaughtExceptionHandler { _, error -> delegated.set(error) }
            AppLog.resetCrashHandlerForTest()
            AppLog.installCrashHandler(appContext)
            val handler = Thread.getDefaultUncaughtExceptionHandler()
            assertNotNull(handler)

            val fatal = IllegalStateException("camera thread boom")
            handler.uncaughtException(Thread.currentThread(), fatal)

            // The throwable still reaches the default handler (process is killed
            // exactly as before — we only add diagnostics, never swallow).
            assertSame(fatal, delegated.get())

            val crashEntries = AppLog.snapshot().filter { it.category == "CRASH" }
            assertTrue(crashEntries.any { it.message.contains("IllegalStateException") })
            assertTrue(crashEntries.any { it.message.contains("camera thread boom") })
            // Stack frames, so "导出日志" shows the exact line.
            assertTrue(crashEntries.any { it.message.contains("CallCrashHardeningTest") })

            // Survives process death: exported log shows the persisted crash.
            val persisted = AppLog.lastCrash(appContext)
            assertNotNull(persisted)
            assertTrue(persisted.orEmpty().contains("camera thread boom"))
            assertTrue(AppLog.exportText(appContext).contains("last persisted crash"))
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(original)
            AppLog.clearLastCrash(appContext)
            AppLog.resetCrashHandlerForTest()
        }
    }

    @Test
    fun exportLogHasNoCrashSectionWhenNothingCrashed() {
        AppLog.clear()
        AppLog.clearLastCrash(appContext)
        val text = AppLog.exportText(appContext)
        assertTrue(text.contains("last persisted crash"))
        assertTrue(text.contains("(none)"))
    }

    // -- Fakes -----------------------------------------------------------------

    private class RecordingListener : CallEngine.Listener {
        val warnings = mutableListOf<String>()
        val videoUnavailable = mutableListOf<String>()
        val videoIssues = mutableListOf<LocalVideoIssue>()
        val ice = mutableListOf<IceCandidateDto>()
        val states = mutableListOf<CallEngine.ConnectionState>()

        override fun onIceCandidate(candidate: IceCandidateDto) {
            ice += candidate
        }

        override fun onConnectionState(connectionState: CallEngine.ConnectionState) {
            states += connectionState
        }

        override fun onWarning(message: String) {
            warnings += message
        }

        override fun onVideoUnavailable(issue: LocalVideoIssue, message: String) {
            videoIssues += issue
            videoUnavailable += message
        }
    }

    private class FakeHooks(
        private val factory: PeerConnectionFactory? = null,
        private val capturer: () -> CallMediaHooks.CapturerHandle? = { null },
    ) : CallMediaHooks {
        override fun createEglBase() = null

        override fun createPeerConnectionFactory(
            context: Context,
            eglContext: org.webrtc.EglBase.Context?,
        ): PeerConnectionFactory? = factory

        override fun createCapturer(
            context: Context,
            events: CameraVideoCapturer.CameraEventsHandler,
        ): CallMediaHooks.CapturerHandle? = capturer()
    }

    private class FakeCapturer : CameraVideoCapturer {
        var initialized = false
        var started = false
        var disposed = false
        var stopCalls = 0

        override fun initialize(
            surfaceTextureHelper: SurfaceTextureHelper?,
            context: Context?,
            capturerObserver: CapturerObserver?,
        ) {
            initialized = true
        }

        override fun startCapture(width: Int, height: Int, fps: Int) {
            started = true
        }

        override fun stopCapture() {
            started = false
            stopCalls += 1
        }

        override fun changeCaptureFormat(width: Int, height: Int, fps: Int) = Unit

        override fun dispose() {
            disposed = true
        }

        override fun isScreencast(): Boolean = false

        override fun switchCamera(handler: CameraVideoCapturer.CameraSwitchHandler?) = Unit

        override fun switchCamera(
            handler: CameraVideoCapturer.CameraSwitchHandler?,
            cameraName: String?,
        ) = Unit
    }

    private class FakeEngine(
        private val startThrows: Boolean = false,
        private val videoAvailable: Boolean = true,
        private val offerSdp: String? = "v=0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\n",
    ) : CallEngine {
        var listener: CallEngine.Listener? = null
        var videoEnabled: Boolean? = null
        var released = false
        override var startError: String? = null

        override fun start(): Boolean {
            if (startThrows) throw IllegalStateException("EGL 初始化失败")
            return videoAvailable
        }

        override fun createOffer(onResult: (String?) -> Unit) = onResult(offerSdp)

        override fun acceptRemoteOffer(offerSdp: String, onAnswer: (String?) -> Unit) =
            onAnswer(this.offerSdp)

        override fun applyRemoteAnswer(answerSdp: String) = Unit

        override fun addRemoteIce(candidate: IceCandidateDto) = Unit

        override fun setMicMuted(muted: Boolean) = Unit

        override fun setVideoEnabled(enabled: Boolean) {
            videoEnabled = enabled
        }

        override fun switchCamera(): Boolean = false

        override fun release() {
            released = true
        }
    }

    private class FakeTransport(
        override val isConnected: Boolean = true,
    ) : CallTransport {
        override val myUserId: String = "u1"
        val sent = mutableListOf<JSONObject>()
        override val events: Flow<ServerEvent> = emptyFlow()

        override fun send(frame: JSONObject): Boolean {
            sent += frame
            return true
        }
    }
}
