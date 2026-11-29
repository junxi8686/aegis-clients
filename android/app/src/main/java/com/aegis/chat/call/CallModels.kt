package com.aegis.chat.call

import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow

/**
 * One 1:1 call. The state is produced only by [CallStateMachine] from local UI
 * actions + signalling frames; the UI renders it read-only.
 */
enum class CallMedia { Audio, Video }

enum class CallDirection { Outgoing, Incoming }

enum class CallPhase { Idle, Dialing, Ringing, Connecting, Active, Ended }

/**
 * Why the **local** camera is not feeding the call.
 *
 * A video call whose camera dies keeps `media == CallMedia.Video` on purpose:
 * the peer may still be sending video, and the answer/offer must keep the video
 * m-line so that picture keeps arriving (requirement: "对方是视频、本机没有摄像头
 * → 仍能接收并显示对方画面"). Only the local picture goes away, and this enum is
 * what the call screen turns into one specific sentence (see
 * `Strings.callLocalVideoBanner`) instead of a black preview.
 *
 * Classification happens in [WebRtcEngine] (the only place that sees the OEM
 * error strings); the controller stores it in [CallState] and the UI renders it.
 */
enum class LocalVideoIssue {
    /** Camera streams normally, or the call never wanted video. */
    None,

    /** The WebRTC stack enumerates no camera (emulator, camera-less tablet). */
    NoCamera,

    /** CAMERA permission missing or revoked: the capture stack must not be touched. */
    PermissionDenied,

    /** The camera is held by another app / another camera client. */
    InUse,

    /** OEM Camera2 failure, device unplugged, frozen capture thread. */
    InitFailed,

    /** The user turned the camera off with the in-call button. */
    Disabled,
    ;

    /** True when the local preview must show a placeholder + the fallback banner. */
    val isFailure: Boolean get() = this != None && this != Disabled
}

/**
 * Why a call ended. Copy lives in [com.aegis.chat.call.CallStrings] so the data
 * layer never holds translatable text; the UI resolves the reason through
 * `Strings.callEndTitle(state)`.
 */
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
    /**
     * Why the local camera is not sending, if it is not. Never flips [media] to
     * audio: a video call with a dead camera still receives the peer's video.
     */
    val localVideoIssue: LocalVideoIssue = LocalVideoIssue.None,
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

    /** The camera could not be opened; the call continues without local video. */
    data class MediaDowngraded(val callId: String) : CallEvent

    /**
     * The camera died (or never existed) and the engine classified why. Unlike
     * [MediaDowngraded] this keeps the call a *video* call — the remote picture
     * still arrives, only the local preview turns into a placeholder.
     */
    data class LocalVideoUnavailable(val callId: String, val issue: LocalVideoIssue) : CallEvent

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
fun unavailableReasonText(code: String, strings: Strings = stringsNow()): String = when (code) {
    "CALL_TARGET_NOT_FOUND" -> strings.callUserNotFound
    "CALL_TARGET_OFFLINE" -> strings.callUserOffline
    "CALL_BLOCKED" -> strings.callUserDeclined
    "CALL_NOT_ALLOWED" -> strings.callNotFriends
    else -> strings.callUnreachableCode(code)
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
