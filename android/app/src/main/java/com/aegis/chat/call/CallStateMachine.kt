package com.aegis.chat.call

import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow

/**
 * Pure 1:1 call state machine. No Android, WebRTC or network dependency, so
 * every transition (ringing, busy, reject, timeout, hangup, mute, camera flip)
 * is unit-tested without a device.
 *
 * Preconditions are defensive: a frame from an old call, an answer while no
 * call is dialing, or an ICE-connected callback after the call ended all leave
 * the state untouched.
 */
object CallStateMachine {

    fun reduce(
        state: CallState,
        event: CallEvent,
        strings: Strings = stringsNow(),
    ): CallState = when (event) {
        is CallEvent.StartOutgoing -> {
            if (state.isOngoing) state else CallState(
                phase = CallPhase.Dialing,
                callId = event.callId,
                direction = CallDirection.Outgoing,
                peerUserId = event.peerUserId,
                peerName = event.peerName,
                media = event.media,
                speakerOn = event.media == CallMedia.Video,
                cameraEnabled = event.media == CallMedia.Video,
            )
        }

        is CallEvent.IncomingOffer -> {
            if (state.isOngoing) {
                state
            } else {
                CallState(
                    phase = CallPhase.Ringing,
                    callId = event.callId,
                    direction = CallDirection.Incoming,
                    peerUserId = event.peerUserId,
                    peerName = state.peerName,
                    media = event.media,
                    speakerOn = event.media == CallMedia.Video,
                    cameraEnabled = event.media == CallMedia.Video,
                )
            }
        }

        is CallEvent.RemoteAnswer ->
            if (state.phase == CallPhase.Dialing && state.matches(event.callId)) {
                state.copy(phase = CallPhase.Connecting)
            } else {
                state
            }

        is CallEvent.MediaConnected ->
            if (state.phase == CallPhase.Connecting && state.matches(event.callId)) {
                state.copy(phase = CallPhase.Active, startedAtMillis = event.atMillis)
            } else {
                state
            }

        // A video call without a camera stays a video call: the answer keeps the
        // video m-line, so the peer's picture still arrives and the UI can show
        // "已切换为语音通话" over the remote video instead of going black.
        is CallEvent.MediaDowngraded ->
            if (state.isOngoing && state.media == CallMedia.Video && state.matches(event.callId)) {
                state.copy(cameraEnabled = false, localVideoIssue = LocalVideoIssue.NoCamera)
            } else {
                state
            }

        is CallEvent.LocalVideoUnavailable ->
            if (state.isOngoing && state.matches(event.callId) && event.issue.isFailure) {
                state.copy(
                    cameraEnabled = false,
                    // The first reason wins: a later generic OEM error must not
                    // overwrite "摄像头被占用" with "初始化失败".
                    localVideoIssue = if (state.localVideoIssue.isFailure) {
                        state.localVideoIssue
                    } else {
                        event.issue
                    },
                )
            } else {
                state
            }

        is CallEvent.RemoteHangup ->
            if (state.isOngoing && state.matches(event.callId)) {
                state.ended(CallEndReason.RemoteHangup)
            } else {
                state
            }

        is CallEvent.RemoteReject ->
            if (state.phase == CallPhase.Dialing && state.matches(event.callId)) {
                state.ended(CallEndReason.RemoteReject)
            } else {
                state
            }

        is CallEvent.RemoteBusy ->
            if (state.phase == CallPhase.Dialing && state.matches(event.callId)) {
                state.ended(CallEndReason.Busy)
            } else {
                state
            }

        is CallEvent.Unavailable ->
            if (state.isOngoing && state.matches(event.callId)) {
                state.ended(CallEndReason.Unavailable, unavailableReasonText(event.code, strings))
            } else {
                state
            }

        is CallEvent.Timeout ->
            if (state.matches(event.callId)) {
                when (state.phase) {
                    CallPhase.Dialing -> state.ended(CallEndReason.NoAnswer)
                    CallPhase.Ringing -> state.ended(CallEndReason.Missed)
                    else -> state
                }
            } else {
                state
            }

        is CallEvent.SignalingLost ->
            if (state.isOngoing && state.matches(event.callId)) {
                state.ended(CallEndReason.SignalingLost)
            } else {
                state
            }

        is CallEvent.Failed ->
            if (state.isOngoing && state.matches(event.callId)) {
                state.ended(CallEndReason.Failed, event.message)
            } else {
                state
            }

        CallEvent.LocalAccept ->
            if (state.phase == CallPhase.Ringing) {
                state.copy(phase = CallPhase.Connecting, direction = CallDirection.Incoming)
            } else {
                state
            }

        CallEvent.LocalReject ->
            if (state.phase == CallPhase.Ringing) {
                state.ended(CallEndReason.LocalReject)
            } else {
                state
            }

        CallEvent.LocalHangup ->
            when (state.phase) {
                CallPhase.Dialing, CallPhase.Connecting, CallPhase.Active ->
                    state.ended(CallEndReason.LocalHangup)
                CallPhase.Ringing -> state.ended(CallEndReason.LocalReject)
                else -> state
            }

        CallEvent.ToggleMute ->
            if (state.isOngoing) state.copy(muted = !state.muted) else state

        CallEvent.ToggleSpeaker ->
            if (state.isOngoing) state.copy(speakerOn = !state.speakerOn) else state

        // Turning the camera back on is only possible when the camera works: a
        // failed camera would otherwise flip the UI to a black preview.
        CallEvent.ToggleCamera ->
            if (state.isOngoing && state.media == CallMedia.Video) {
                when {
                    state.cameraEnabled -> state.copy(
                        cameraEnabled = false,
                        localVideoIssue = LocalVideoIssue.Disabled,
                    )

                    state.localVideoIssue.isFailure -> state

                    else -> state.copy(
                        cameraEnabled = true,
                        localVideoIssue = LocalVideoIssue.None,
                    )
                }
            } else {
                state
            }

        // Flipping needs a live capturer; without one the current camera stays.
        CallEvent.SwitchCamera ->
            if (state.isOngoing && state.media == CallMedia.Video && !state.localVideoIssue.isFailure) {
                state.copy(frontCamera = !state.frontCamera)
            } else {
                state
            }

        CallEvent.Dismiss ->
            if (state.phase == CallPhase.Ended) CallState() else state
    }

    private fun CallState.matches(id: String): Boolean = callId.isNotEmpty() && callId == id

    private fun CallState.ended(reason: CallEndReason, detail: String = ""): CallState =
        copy(phase = CallPhase.Ended, endReason = reason, detail = detail)
}
