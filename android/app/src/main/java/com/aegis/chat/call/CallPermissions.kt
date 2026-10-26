package com.aegis.chat.call

/**
 * Runtime-permission policy for calls, as pure functions so it can be tested on
 * the JVM. Permission strings are duplicated (instead of reading
 * `android.Manifest.permission.*`) to keep this file free of Android classes.
 *
 * Required: microphone always, camera for video.
 * Optional (requested together, never blocks the call): Bluetooth routing on
 * Android 12+ and the notification permission on Android 13+.
 */
object CallPermissions {
    const val RECORD_AUDIO = "android.permission.RECORD_AUDIO"
    const val CAMERA = "android.permission.CAMERA"
    const val BLUETOOTH_CONNECT = "android.permission.BLUETOOTH_CONNECT"
    const val POST_NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"

    private const val BLUETOOTH_SDK = 31
    private const val NOTIFICATION_SDK = 33

    /** Permissions without which the call cannot start. */
    fun requiredPermissions(media: CallMedia): List<String> = buildList {
        add(RECORD_AUDIO)
        if (media == CallMedia.Video) add(CAMERA)
    }

    /** Nice-to-have permissions requested in the same dialog. */
    fun optionalPermissions(sdkInt: Int): List<String> = buildList {
        if (sdkInt >= BLUETOOTH_SDK) add(BLUETOOTH_CONNECT)
        if (sdkInt >= NOTIFICATION_SDK) add(POST_NOTIFICATIONS)
    }

    /** Everything the system dialog should ask for, required first. */
    fun requestPermissions(media: CallMedia, sdkInt: Int): List<String> =
        (requiredPermissions(media) + optionalPermissions(sdkInt)).distinct()

    fun missingRequired(granted: Set<String>, media: CallMedia): List<String> =
        requiredPermissions(media).filterNot { it in granted }

    /** Chinese label used in the permission-denied toast/dialog. */
    fun permissionLabel(permission: String): String = when (permission) {
        RECORD_AUDIO -> "麦克风"
        CAMERA -> "相机"
        BLUETOOTH_CONNECT -> "蓝牙"
        POST_NOTIFICATIONS -> "通知"
        else -> permission.substringAfterLast('.')
    }

    /**
     * Full pre-flight check performed right before a call attempt (and before
     * accepting one with the granted permissions). [signalingConnected] is the
     * chat WebSocket state; without it no call frame can reach the peer.
     */
    fun checkStart(
        granted: Set<String>,
        media: CallMedia,
        sdkInt: Int,
        signalingConnected: Boolean,
    ): CallStartCheck {
        if (!signalingConnected) {
            return CallStartCheck(
                canStart = false,
                message = "与服务器的连接还没就绪，暂时无法通话",
            )
        }
        val missing = missingRequired(granted, media)
        if (missing.isNotEmpty()) {
            val labels = missing.joinToString("、") { permissionLabel(it) }
            val action = if (media == CallMedia.Video) "视频通话" else "语音通话"
            return CallStartCheck(
                canStart = false,
                message = "需要${labels}权限才能发起$action",
                missing = missing,
            )
        }
        // Optional permissions are intentionally not a blocker.
        return CallStartCheck(canStart = true)
    }

    /**
     * Detects whether the caller's SDP offer contains a usable video section.
     * Audio-only offers have no `m=video` line; a rejected video line has
     * port 0, which also counts as audio-only.
     */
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
}

/** Pre-flight result for starting (or accepting) a call. */
data class CallStartCheck(
    val canStart: Boolean,
    val message: String = "",
    val missing: List<String> = emptyList(),
)
