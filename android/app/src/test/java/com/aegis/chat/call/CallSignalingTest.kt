package com.aegis.chat.call

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests for the call state machine and the permission policy. No
 * Android, WebRTC or network: every transition is deterministic.
 */
class CallSignalingTest {

    private fun outgoing(
        callId: String = "c1",
        media: CallMedia = CallMedia.Video,
        peer: String = "u2",
    ): CallState = CallStateMachine.reduce(
        CallState(),
        CallEvent.StartOutgoing(callId, peer, "Bob", media),
    )

    private fun incoming(callId: String = "c2", media: CallMedia = CallMedia.Video): CallState =
        CallStateMachine.reduce(CallState(), CallEvent.IncomingOffer(callId, "u1", media))

    private fun active(callId: String = "c1", media: CallMedia = CallMedia.Video): CallState {
        var state = outgoing(callId, media)
        state = CallStateMachine.reduce(state, CallEvent.RemoteAnswer(callId))
        return CallStateMachine.reduce(state, CallEvent.MediaConnected(callId, 1_000L))
    }

    @Test
    fun outgoingCallWalksThroughDialingConnectingActive() {
        var state = outgoing()
        assertEquals(CallPhase.Dialing, state.phase)
        assertEquals(CallDirection.Outgoing, state.direction)
        assertEquals(CallMedia.Video, state.media)
        assertTrue(state.speakerOn)
        assertTrue(state.isOngoing)
        assertEquals("Bob", state.peerName)

        state = CallStateMachine.reduce(state, CallEvent.RemoteAnswer("c1"))
        assertEquals(CallPhase.Connecting, state.phase)
        state = CallStateMachine.reduce(state, CallEvent.MediaConnected("c1", 5_000L))
        assertEquals(CallPhase.Active, state.phase)
        assertEquals(5_000L, state.startedAtMillis)
    }

    @Test
    fun audioCallStartsOnEarpieceAndWithoutCamera() {
        val state = outgoing(media = CallMedia.Audio)
        assertFalse(state.speakerOn)
        assertFalse(state.cameraEnabled)
        assertFalse(state.videoEnabled)
    }

    @Test
    fun incomingCallRingsThenAccepts() {
        var state = incoming()
        assertEquals(CallPhase.Ringing, state.phase)
        assertEquals(CallDirection.Incoming, state.direction)
        state = CallStateMachine.reduce(state, CallEvent.LocalAccept)
        assertEquals(CallPhase.Connecting, state.phase)
        assertEquals(CallDirection.Incoming, state.direction)
        state = CallStateMachine.reduce(state, CallEvent.MediaConnected("c2", 2_000L))
        assertEquals(CallPhase.Active, state.phase)
    }

    @Test
    fun incomingCallCanBeRejected() {
        val state = CallStateMachine.reduce(incoming(), CallEvent.LocalReject)
        assertEquals(CallPhase.Ended, state.phase)
        assertEquals(CallEndReason.LocalReject, state.endReason)
        assertFalse(state.isOngoing)
    }

    @Test
    fun remoteBusyRejectAndUnavailableAreShownToCaller() {
        val busy = CallStateMachine.reduce(outgoing(), CallEvent.RemoteBusy("c1"))
        assertEquals(CallEndReason.Busy, busy.endReason)

        val rejected = CallStateMachine.reduce(outgoing(), CallEvent.RemoteReject("c1"))
        assertEquals(CallEndReason.RemoteReject, rejected.endReason)

        val unavailable = CallStateMachine.reduce(
            outgoing(),
            CallEvent.Unavailable("c1", "CALL_TARGET_OFFLINE"),
        )
        assertEquals(CallEndReason.Unavailable, unavailable.endReason)
        assertEquals("对方不在线（需要双方同时在线）", unavailable.detail)
    }

    @Test
    fun unavailableCodesMapToHumanReasons() {
        assertEquals("找不到对方账号", unavailableReasonText("CALL_TARGET_NOT_FOUND"))
        assertEquals("对方拒绝接听你的通话", unavailableReasonText("CALL_BLOCKED"))
        assertEquals("你们还不是好友，也没有共同会话", unavailableReasonText("CALL_NOT_ALLOWED"))
        assertTrue(unavailableReasonText("CALL_OTHER").contains("CALL_OTHER"))
    }

    @Test
    fun timeoutsDifferForCallerAndCallee() {
        val caller = CallStateMachine.reduce(outgoing(), CallEvent.Timeout("c1"))
        assertEquals(CallEndReason.NoAnswer, caller.endReason)

        val callee = CallStateMachine.reduce(incoming(), CallEvent.Timeout("c2"))
        assertEquals(CallEndReason.Missed, callee.endReason)
    }

    @Test
    fun hangupAndSignallingLossEndTheCall() {
        val local = CallStateMachine.reduce(active(), CallEvent.LocalHangup)
        assertEquals(CallEndReason.LocalHangup, local.endReason)

        val remote = CallStateMachine.reduce(active(), CallEvent.RemoteHangup("c1"))
        assertEquals(CallEndReason.RemoteHangup, remote.endReason)

        val lost = CallStateMachine.reduce(active(), CallEvent.SignalingLost("c1"))
        assertEquals(CallEndReason.SignalingLost, lost.endReason)
    }

    @Test
    fun lateFramesFromAnotherCallAreIgnored() {
        var state = active()
        state = CallStateMachine.reduce(state, CallEvent.RemoteHangup("old-call"))
        assertEquals(CallPhase.Active, state.phase)

        val ringing = incoming()
        val answered = CallStateMachine.reduce(ringing, CallEvent.RemoteAnswer("c2"))
        assertEquals(CallPhase.Ringing, answered.phase)

        val dialing = outgoing()
        val earlyMedia = CallStateMachine.reduce(dialing, CallEvent.MediaConnected("c1", 1L))
        assertEquals(CallPhase.Dialing, earlyMedia.phase)
    }

    @Test
    fun secondIncomingOfferDoesNotReplaceAnOngoingCall() {
        val busy = CallStateMachine.reduce(active(), CallEvent.IncomingOffer("c9", "u9", CallMedia.Audio))
        assertEquals("c1", busy.callId)
        assertEquals(CallPhase.Active, busy.phase)
    }

    @Test
    fun muteSpeakerCameraAndFlipOnlyApplyToOngoingVideoCalls() {
        var state = active()
        state = CallStateMachine.reduce(state, CallEvent.ToggleMute)
        assertTrue(state.muted)
        state = CallStateMachine.reduce(state, CallEvent.ToggleMute)
        assertFalse(state.muted)
        state = CallStateMachine.reduce(state, CallEvent.ToggleSpeaker)
        assertFalse(state.speakerOn)
        state = CallStateMachine.reduce(state, CallEvent.ToggleCamera)
        assertFalse(state.cameraEnabled)
        assertFalse(state.videoEnabled)
        state = CallStateMachine.reduce(state, CallEvent.SwitchCamera)
        assertFalse(state.frontCamera)

        val idle = CallStateMachine.reduce(CallState(), CallEvent.ToggleMute)
        assertFalse(idle.muted)
        val audio = active(media = CallMedia.Audio)
        val cameraIgnored = CallStateMachine.reduce(audio, CallEvent.ToggleCamera)
        assertEquals(CallMedia.Audio, cameraIgnored.media)
        assertFalse(cameraIgnored.cameraEnabled)
    }

    @Test
    fun cameraFailureDropsLocalVideoWithoutEndingTheVideoCall() {
        // The call keeps `media == Video` on purpose: the peer's picture must keep
        // arriving (requirement: 对方是视频、本机没有摄像头 → 仍能接收对方画面).
        val state = CallStateMachine.reduce(active(), CallEvent.MediaDowngraded("c1"))
        assertEquals(CallMedia.Video, state.media)
        assertFalse(state.cameraEnabled)
        assertEquals(LocalVideoIssue.NoCamera, state.localVideoIssue)
        assertEquals(CallPhase.Active, state.phase)

        // Only meaningful for video calls.
        val audio = active(media = CallMedia.Audio)
        val unchanged = CallStateMachine.reduce(audio, CallEvent.MediaDowngraded("c1"))
        assertEquals(CallMedia.Audio, unchanged.media)
        assertEquals(LocalVideoIssue.None, unchanged.localVideoIssue)
    }

    @Test
    fun localVideoIssueKeepsTheFirstReasonAndBlocksReEnablingTheCamera() {
        var state = active()
        state = CallStateMachine.reduce(state, CallEvent.LocalVideoUnavailable("c1", LocalVideoIssue.InUse))
        assertEquals(LocalVideoIssue.InUse, state.localVideoIssue)
        assertFalse(state.cameraEnabled)

        // A later generic OEM error must not overwrite "camera in use".
        state = CallStateMachine.reduce(state, CallEvent.LocalVideoUnavailable("c1", LocalVideoIssue.InitFailed))
        assertEquals(LocalVideoIssue.InUse, state.localVideoIssue)

        // Turning the camera back on is refused while it is broken…
        val stillOff = CallStateMachine.reduce(state, CallEvent.ToggleCamera)
        assertFalse(stillOff.cameraEnabled)
        assertEquals(LocalVideoIssue.InUse, stillOff.localVideoIssue)

        // …and a flip cannot pretend to work either.
        val sameCamera = CallStateMachine.reduce(state, CallEvent.SwitchCamera)
        assertEquals(state.frontCamera, sameCamera.frontCamera)
    }

    @Test
    fun turningTheCameraOffByHandIsNotAFailure() {
        var state = active()
        state = CallStateMachine.reduce(state, CallEvent.ToggleCamera)
        assertFalse(state.cameraEnabled)
        assertEquals(LocalVideoIssue.Disabled, state.localVideoIssue)
        assertFalse(state.localVideoIssue.isFailure)

        state = CallStateMachine.reduce(state, CallEvent.ToggleCamera)
        assertTrue(state.cameraEnabled)
        assertEquals(LocalVideoIssue.None, state.localVideoIssue)
    }

    @Test
    fun dismissClearsOnlyEndedCalls() {
        val ended = CallStateMachine.reduce(outgoing(), CallEvent.RemoteReject("c1"))
        val cleared = CallStateMachine.reduce(ended, CallEvent.Dismiss)
        assertEquals(CallPhase.Idle, cleared.phase)
        assertEquals("", cleared.callId)

        val active = active()
        assertEquals(CallPhase.Active, CallStateMachine.reduce(active, CallEvent.Dismiss).phase)
    }

    @Test
    fun callDurationIsFormatted() {
        assertEquals("00:00", formatCallDuration(0))
        assertEquals("00:09", formatCallDuration(9))
        assertEquals("01:05", formatCallDuration(65))
        assertEquals("1:01:01", formatCallDuration(3_661))
        assertEquals("00:00", formatCallDuration(-5))
    }

    @Test
    fun callIdsAreUniqueAndRelaySafe() {
        val first = newCallId()
        val second = newCallId()
        assertTrue(first.startsWith("call-"))
        assertNotEquals(first, second)
        assertTrue(first.length <= 128)
        assertTrue(first.all { it.isLetterOrDigit() || it == '-' })
    }

    // -- Permissions ----------------------------------------------------------

    @Test
    fun requiredPermissionsDependOnMedia() {
        assertEquals(
            listOf(CallPermissions.RECORD_AUDIO),
            CallPermissions.requiredPermissions(CallMedia.Audio),
        )
        assertEquals(
            listOf(CallPermissions.RECORD_AUDIO, CallPermissions.CAMERA),
            CallPermissions.requiredPermissions(CallMedia.Video),
        )
    }

    @Test
    fun optionalPermissionsFollowTheAndroidVersion() {
        assertTrue(CallPermissions.optionalPermissions(30).isEmpty())
        assertEquals(
            listOf(CallPermissions.BLUETOOTH_CONNECT),
            CallPermissions.optionalPermissions(31),
        )
        assertEquals(
            listOf(CallPermissions.BLUETOOTH_CONNECT, CallPermissions.POST_NOTIFICATIONS),
            CallPermissions.optionalPermissions(34),
        )
    }

    @Test
    fun requestListHasNoDuplicatesAndStartsWithRequired() {
        val requested = CallPermissions.requestPermissions(CallMedia.Video, 34)
        assertEquals(requested.size, requested.distinct().size)
        assertEquals(CallPermissions.RECORD_AUDIO, requested.first())
        assertTrue(CallPermissions.CAMERA in requested)
    }

    @Test
    fun missingRequiredOnlyCoversMicrophoneAndCamera() {
        val granted = setOf(CallPermissions.RECORD_AUDIO)
        assertEquals(
            listOf(CallPermissions.CAMERA),
            CallPermissions.missingRequired(granted, CallMedia.Video),
        )
        assertTrue(CallPermissions.missingRequired(granted, CallMedia.Audio).isEmpty())
    }

    @Test
    fun preflightBlocksWithoutSignallingOrPermissions() {
        val noSignal = CallPermissions.checkStart(
            granted = setOf(CallPermissions.RECORD_AUDIO),
            media = CallMedia.Audio,
            sdkInt = 34,
            signalingConnected = false,
        )
        assertFalse(noSignal.canStart)
        assertTrue(noSignal.message.contains("连接"))

        val noMic = CallPermissions.checkStart(
            granted = emptySet(),
            media = CallMedia.Audio,
            sdkInt = 34,
            signalingConnected = true,
        )
        assertFalse(noMic.canStart)
        assertTrue(noMic.message.contains("麦克风"))
        assertEquals(listOf(CallPermissions.RECORD_AUDIO), noMic.missing)

        // Bluetooth/notifications never block a call.
        val ok = CallPermissions.checkStart(
            granted = setOf(CallPermissions.RECORD_AUDIO),
            media = CallMedia.Audio,
            sdkInt = 34,
            signalingConnected = true,
        )
        assertTrue(ok.canStart)
        assertTrue(ok.message.isEmpty())
    }

    @Test
    fun permissionLabelsAreHumanReadable() {
        assertEquals("麦克风", CallPermissions.permissionLabel(CallPermissions.RECORD_AUDIO))
        assertEquals("相机", CallPermissions.permissionLabel(CallPermissions.CAMERA))
        assertEquals("蓝牙", CallPermissions.permissionLabel(CallPermissions.BLUETOOTH_CONNECT))
        assertEquals("通知", CallPermissions.permissionLabel(CallPermissions.POST_NOTIFICATIONS))
    }

    @Test
    fun mediaTypeComesFromTheOfferSdp() {
        val video = "v=0\r\no=- 1 1 IN IP4 127.0.0.1\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\nm=video 9 UDP/TLS/RTP/SAVPF 96\r\n"
        val audio = "v=0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\n"
        val rejectedVideo = "v=0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\nm=video 0 UDP/TLS/RTP/SAVPF 96\r\n"
        assertEquals(CallMedia.Video, CallPermissions.mediaFromSdp(video))
        assertEquals(CallMedia.Audio, CallPermissions.mediaFromSdp(audio))
        assertEquals(CallMedia.Audio, CallPermissions.mediaFromSdp(rejectedVideo))
        assertEquals(CallMedia.Audio, CallPermissions.mediaFromSdp(null))
        assertEquals(CallMedia.Audio, CallPermissions.mediaFromSdp(""))
    }
}
