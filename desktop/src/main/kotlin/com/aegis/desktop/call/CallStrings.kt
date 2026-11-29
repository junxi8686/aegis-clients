package com.aegis.desktop.call

/**
 * All user-visible call copy, in one place — the desktop counterpart of the
 * Android `CallStrings.kt`. Keeping it out of [CallState] means the state
 * machine and the controller stay language-free data/logic.
 */
fun callEndReason(reason: CallEndReason): String = when (reason) {
    CallEndReason.None -> ""
    CallEndReason.LocalHangup -> "通话已结束"
    CallEndReason.RemoteHangup -> "对方已挂断"
    CallEndReason.LocalReject -> "已拒绝"
    CallEndReason.RemoteReject -> "对方已拒绝"
    CallEndReason.Busy -> "对方正在通话中"
    CallEndReason.NoAnswer -> "对方无人接听"
    CallEndReason.Missed -> "未接来电"
    CallEndReason.Unavailable -> "暂时无法接通"
    CallEndReason.PermissionDenied -> "缺少麦克风/摄像头权限"
    CallEndReason.SignalingLost -> "连接已断开，通话结束"
    CallEndReason.Failed -> "通话失败"
}

/** Headline of the end card: the reason, or the generic "call ended". */
fun callEndTitle(state: CallState): String =
    callEndReason(state.endReason).ifBlank { "通话已结束" }

fun mediaLabel(media: CallMedia): String = when (media) {
    CallMedia.Audio -> "语音通话"
    CallMedia.Video -> "视频通话"
}

/** One-line status under the peer name. */
fun callStatusText(state: CallState): String = when (state.phase) {
    CallPhase.Idle -> ""
    CallPhase.Dialing -> "正在呼叫…"
    CallPhase.Ringing -> if (state.direction == CallDirection.Incoming) "来电" else "等待接听…"
    CallPhase.Connecting -> "正在连接…"
    CallPhase.Active -> "通话中"
    CallPhase.Ended -> callEndTitle(state)
}
