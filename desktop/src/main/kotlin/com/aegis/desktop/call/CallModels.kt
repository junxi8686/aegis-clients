package com.aegis.desktop.call

/**
 * One 1:1 call — data layer for the desktop client.
 *
 * Ported from `android/app/src/main/java/com/aegis/chat/call/CallModels.kt`
 * (same phases, reasons and event set) with the Android-only pieces removed:
 *
 *  - no front/back camera bookkeeping; desktop cameras are chosen by device
 *    descriptor (see `CallDevices.kt`);
 *  - [CallState.speakerOn] means "remote audio is audible" (desktop has no
 *    earpiece/speakerphone split), and it starts ON for every call.
 *
 * The state is produced only by [CallStateMachine]; the UI renders it read-only.
 */
enum class CallMedia { Audio, Video }

enum class CallDirection { Outgoing, Incoming }

enum class CallPhase { Idle, Dialing, Ringing, Connecting, Active, Ended }

/** Why a call ended. Copy lives in `CallStrings.kt`, never on the enum. */
enum class CallEndReason {
    None,
    LocalHangup,
    RemoteHangup,
    LocalReject,
    RemoteReject,
    Busy,
    NoAnswer,
    Missed,
    Unavailable,
    PermissionDenied,
    SignalingLost,
    Failed,
}

/** One ICE candidate as relayed by the server (`call:ice`). */
data class IceCandidateDto(
    val candidate: String,
    val sdpMid: String? = null,
    val sdpMLineIndex: Int = 0,
)

data class CallState(
    val phase: CallPhase = CallPhase.Idle,
    val callId: String = "",
    val direction: CallDirection = CallDirection.Outgoing,
    val peerUserId: String = "",
    val peerName: String = "",
    val media: CallMedia = CallMedia.Audio,
    val muted: Boolean = false,
    /** Desktop: remote audio on/off. Always starts on (no earpiece to protect). */
    val speakerOn: Boolean = true,
    val cameraEnabled: Boolean = true,
    /** Kept for parity with the wire model; desktop switches cameras by device. */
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
}

/**
 * Everything that can move a call forward. Events carrying a [callId] are
 * ignored when they belong to another call, so a late frame can never hijack a
 * new call (same guarantee as the Android client).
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

    data object LocalAccept : CallEvent
    data object LocalReject : CallEvent
    data object LocalHangup : CallEvent
    data object ToggleMute : CallEvent
    data object ToggleSpeaker : CallEvent
    data object ToggleCamera : CallEvent
    data object SwitchCamera : CallEvent
    data object Dismiss : CallEvent
}

/** Human text for the server's `call:unavailable` code. */
fun unavailableReasonText(code: String): String = when (code) {
    "CALL_TARGET_NOT_FOUND" -> "对方账号不存在"
    "CALL_TARGET_OFFLINE" -> "对方不在线"
    "CALL_BLOCKED" -> "对方拒接了你的通话"
    "CALL_NOT_ALLOWED" -> "你们还不是好友"
    else -> "暂时无法接通（$code）"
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
        "%02d:%02d".format(minutes, seconds % 60)
    }
}

/** An SDP that carries a live `m=video` line means the caller wants video. */
fun mediaFromSdp(sdp: String?): CallMedia {
    if (sdp.isNullOrBlank()) return CallMedia.Audio
    val hasVideo = sdp.lineSequence().any { line ->
        val trimmed = line.trim()
        if (!trimmed.startsWith("m=video ")) {
            false
        } else {
            val port = trimmed.removePrefix("m=video ").substringBefore(' ').toIntOrNull()
            port == null || port != 0
        }
    }
    return if (hasVideo) CallMedia.Video else CallMedia.Audio
}

/** A decoded RGBA frame handed from WebRTC to Compose (see `CallScreen.kt`). */
fun interface CallFrameRenderer {
    fun onFrame(width: Int, height: Int, rgba: ByteArray)
}
