package com.aegis.chat.call

import com.aegis.chat.i18n.Strings

/**
 * Copy for [CallEndReason], resolved in the UI layer.
 *
 * Keeping it here (and not on the enum) means `call/` stays free of user-visible
 * text: the state machine only ever stores a reason, and the screen decides how
 * to say it in the current language.
 */
fun Strings.callEndReason(reason: CallEndReason): String = when (reason) {
    CallEndReason.None -> ""
    CallEndReason.LocalHangup -> callEndedSelf
    CallEndReason.RemoteHangup -> callEndedPeer
    CallEndReason.LocalReject -> callDeclinedSelf
    CallEndReason.RemoteReject -> callDeclinedPeer
    CallEndReason.Busy -> callPeerBusy
    CallEndReason.NoAnswer -> callNoAnswer
    CallEndReason.Missed -> callMissed
    CallEndReason.Unavailable -> callUnreachable
    CallEndReason.PermissionDenied -> callNoPermission
    CallEndReason.SignalingLost -> callSignalDisconnected
    CallEndReason.Failed -> callFailed
}

/** Headline of the end card: the reason, or the generic "call ended". */
fun Strings.callEndTitle(state: CallState): String =
    callEndReason(state.endReason).ifBlank { callEnded }

/**
 * One sentence for [LocalVideoIssue], shown as a banner over the call video.
 *
 * The call is **not** downgraded to voice: the peer's picture keeps arriving and
 * only the self-view turns into a placeholder, so the copy says what happened to
 * the camera rather than "the call changed type".
 */
fun Strings.callLocalVideoBanner(issue: LocalVideoIssue): String = when (issue) {
    LocalVideoIssue.None -> ""
    LocalVideoIssue.Disabled -> callLocalVideoOff
    LocalVideoIssue.NoCamera -> callNoCamera
    LocalVideoIssue.PermissionDenied -> callLocalVideoPermissionDenied
    LocalVideoIssue.InUse -> callLocalVideoInUse
    LocalVideoIssue.InitFailed -> callLocalVideoFailed
}

/**
 * Label under the person icon that replaces the self-view. The banner explains
 * the *why*; this is only the "there is no picture here" part, so it depends on
 * whether the user turned the camera off or the camera cannot be shown at all.
 */
fun Strings.callLocalVideoPreviewText(state: CallState): String = when {
    state.localVideoIssue.isFailure -> callLocalVideoPlaceholder
    // Camera "on" but nothing renders (engine gone): still not "camera off".
    state.cameraEnabled -> callLocalVideoPlaceholder
    else -> callLocalVideoOff
}
