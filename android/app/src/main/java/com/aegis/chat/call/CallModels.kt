package com.aegis.chat.call

/**
 * One 1:1 call. The state is produced only by [CallStateMachine] from local UI
 * actions + signalling frames; the UI renders it read-only.
 */
enum class CallMedia { Audio, Video }

enum class CallDirection { Outgoing, Incoming }

enum class CallPhase { Idle, Dialing, Ringing, Connecting, Active, Ended }

enum class CallEndReason(val title: String) {
    None(""),
    LocalHangup("已挂断"),
    RemoteHangup("对方已挂断"),
    LocalReject("已拒绝"),
    RemoteReject("对方已拒绝"),
    Busy("对方正在通话中"),
    NoAnswer("对方无应答"),
    Missed("未接来电"),
    Unavailable("无法接通"),
    PermissionDenied("缺少通话权限"),
    SignalingLost("与服务器的连接已断开"),
    Failed("通话失败"),
}

data class CallState(
    val phase: CallPhase = CallPhase.Idle,
    val callId: String = "",
    val direction: CallDirection = CallDirection.Outgoing,
    val peerUserId: String = "",
    val peerName: String = "",
    val media: CallMedia = CallMedia.Audio,
    val muted: Boolean = false,
    /** Speaker on by default only for video calls; audio calls start on earpiece. */
    val speakerOn: Boolean = false,
    val cameraEnabled: Boolean = true,
    val frontCamera: Boolean = true,
    val startedAtMillis: Long = 0L,
    val endReason: CallEndReason = CallEndReason.None,
    val detail: String = "",
) {
    val isVisible: Boolean get() = phase != CallPhase.Idle
    val isOngoing: Boolean
        get() = phase == CallPhase.Dialing || phase == CallPhase.Ringing ||
            phase == CallPhase.Connecting || phase == CallPhase.Active
    val isActive: Boolean get() = phase == CallPhase.Active
    val isEnded: Boolean get() = phase == CallPhase.Ended
    val videoEnabled: Boolean get() = media == CallMedia.Video && cameraEnabled
    val endTitle: String get() = endReason.title.ifBlank { "通话已结束" }
}

/**
 * Everything that can move a call forward. Events carrying a [callId] are
 * ignored when they belong to another call, so a late frame can never hijack a
 * new call.
 */
sealed interface CallEvent {
    data class StartOutgoing(
        val callId: String,
        val peerUserId: String,
        val peerName: String,
        val media: CallMedia,
    ) : CallEvent

    data class IncomingOffer(
        val callId: String,
        val peerUserId: String,
        val media: CallMedia,
    ) : CallEvent

    data class RemoteAnswer(val callId: String) : CallEvent

    /** First successful ICE connection; starts the call timer. */
    data class MediaConnected(val callId: String, val atMillis: Long) : CallEvent

    /** The camera could not be opened; continue as a voice call. */
    data class MediaDowngraded(val callId: String) : CallEvent

    data class RemoteHangup(val callId: String) : CallEvent
    data class RemoteReject(val callId: String) : CallEvent
    data class RemoteBusy(val callId: String) : CallEvent
    data class Unavailable(val callId: String, val code: String) : CallEvent
    data class Timeout(val callId: String) : CallEvent
    data class SignalingLost(val callId: String) : CallEvent
    data class Failed(val callId: String, val message: String) : CallEvent

    /** The callee accepted the incoming offer. */
    data object LocalAccept : CallEvent

    /** The callee declined the incoming offer. */
    data object LocalReject : CallEvent

    data object LocalHangup : CallEvent

    data object ToggleMute : CallEvent
    data object ToggleSpeaker : CallEvent
    data object ToggleCamera : CallEvent
    data object SwitchCamera : CallEvent

    /** Clears an ended call back to Idle. */
    data object Dismiss : CallEvent
}

/** Human text for the server's `call:unavailable` code. */
fun unavailableReasonText(code: String): String = when (code) {
    "CALL_TARGET_NOT_FOUND" -> "找不到对方账号"
    "CALL_TARGET_OFFLINE" -> "对方不在线（需要双方同时在线）"
    "CALL_BLOCKED" -> "对方拒绝接听你的通话"
    "CALL_NOT_ALLOWED" -> "你们还不是好友，也没有共同会话"
    else -> "无法接通（$code）"
}

/** Creates a unique call id that is safe to relay and short (≤128 chars). */
fun newCallId(): String = "call-" + java.util.UUID.randomUUID().toString().replace("-", "").take(24)

/** `01:05` / `1:02:03`, used by the in-call timer. */
fun formatCallDuration(totalSeconds: Long): String {
    val seconds = totalSeconds.coerceAtLeast(0L)
    val minutes = seconds / 60
    val hours = minutes / 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes % 60, seconds % 60)
    } else {
        "%02d:%02d".format(minutes % 60, seconds % 60)
    }
}
