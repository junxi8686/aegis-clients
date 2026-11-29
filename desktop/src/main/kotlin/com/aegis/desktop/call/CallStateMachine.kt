package com.aegis.desktop.call

/**
 * Pure 1:1 call state machine — a verbatim port of
 * `android/app/src/main/java/com/aegis/chat/call/CallStateMachine.kt` with the
 * Android `Strings` dependency dropped (copy moved to `CallStrings.kt`).
 *
 * No Compose, WebRTC or network dependency: every transition (ringing, busy,
 * reject, timeout, hangup, mute, camera) is plain data in → data out, so it can
 * be exercised from a unit test without a display or a microphone.
 *
 * Preconditions are defensive: a frame from an old call, an answer while no
 * call is dialing, or an ICE-connected callback after the call ended all leave
 * the state untouched.
 */
object CallStateMachine {

    fun reduce(state: CallState, event: CallEvent): CallState = when (event) {
        is CallEvent.StartOutgoing -> {
            if (state.isOngoing) {
                state
            } else {
                CallState(
                    phase = CallPhase.Dialing,
                    callId = event.callId,
                    direction = CallDirection.Outgoing,
                    peerUserId = event.peerUserId,
                    peerName = event.peerName,
                    media = event.media,
                    // Desktop output is always audible; a video call additionally
                    // starts with the camera on.
                    speakerOn = true,
                    cameraEnabled = event.media == CallMedia.Video,
                )
            }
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
                    speakerOn = true,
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

        is CallEvent.MediaDowngraded ->
            if (state.isOngoing && state.media == CallMedia.Video && state.matches(event.callId)) {
                state.copy(media = CallMedia.Audio, cameraEnabled = false)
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
                state.ended(CallEndReason.Unavailable, unavailableReasonText(event.code))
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

        CallEvent.ToggleCamera ->
            if (state.isOngoing && state.media == CallMedia.Video) {
                state.copy(cameraEnabled = !state.cameraEnabled)
            } else {
                state
            }

        CallEvent.SwitchCamera ->
            if (state.isOngoing && state.media == CallMedia.Video) {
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
