package com.aegis.chat.data

import android.content.Context

/**
 * Persisted notification preferences. Kept in `data/` (not the settings UI
 * model) so both the notifier and the settings screen can read the same source
 * of truth; [NotificationPlanner] turns them into a concrete decision.
 */
data class NotificationSettings(
    /** Master switch: off = never post a message notification. */
    val enabled: Boolean = true,
    val privateChats: Boolean = true,
    val channels: Boolean = true,
    val groups: Boolean = true,
    val sound: Boolean = true,
    val vibrate: Boolean = true,
    /** Show the message text in the notification body (off = "新消息"). */
    val preview: Boolean = true,
)

/** Everything needed to render one message notification. */
data class NotificationDecision(
    val notify: Boolean,
    val sound: Boolean,
    val vibrate: Boolean,
    /** True when the notification must make no sound/vibration (muted or prefs off). */
    val silent: Boolean,
    val title: String,
    val body: String,
    val groupKey: String,
)

/**
 * Pure decision rules for "does this incoming message notify the user?".
 * Extracted so the logic is unit-testable without Android:
 *  - foreground + same room open  -> no notification;
 *  - background or another room   -> notification;
 *  - muted conversation           -> notification, but silent (no sound/vibration);
 *  - master switch or kind switch off -> no notification.
 */
object NotificationPlanner {

    fun decide(
        settings: NotificationSettings,
        roomId: String,
        roomName: String,
        roomKind: String,
        senderName: String,
        text: String,
        isImage: Boolean,
        isCurrentRoom: Boolean,
        appInForeground: Boolean,
        muted: Boolean,
        unreadCount: Int,
    ): NotificationDecision {
        val kindEnabled = when (roomKind) {
            "dm" -> settings.privateChats
            "group" -> settings.groups
            else -> settings.channels
        }
        val visible = appInForeground && isCurrentRoom
        val notify = settings.enabled && kindEnabled && !visible
        val sender = senderName.ifBlank { roomName.ifBlank { "新消息" } }
        val title = if (roomKind == "dm") {
            sender
        } else {
            if (roomName.isBlank()) sender else "$sender（$roomName）"
        }
        val previewText = when {
            !settings.preview -> "新消息"
            isImage && text.isBlank() -> "[图片]"
            isImage -> "[图片] $text"
            text.isBlank() -> "新消息"
            else -> text
        }
        val body = when {
            unreadCount > 1 -> "$previewText · $unreadCount 条未读"
            else -> previewText
        }
        val silent = !settings.sound && !settings.vibrate
        return NotificationDecision(
            notify = notify,
            // Muted conversations still count as unread, but make no sound.
            sound = notify && !muted && settings.sound,
            vibrate = notify && !muted && settings.vibrate,
            title = title,
            body = body,
            groupKey = "room:$roomId",
            silent = silent || muted,
        )
    }
}

/** SharedPreferences store so the switches survive app restarts. */
class NotificationSettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun load(): NotificationSettings = NotificationSettings(
        enabled = prefs.getBoolean("enabled", true),
        privateChats = prefs.getBoolean("privateChats", true),
        channels = prefs.getBoolean("channels", true),
        groups = prefs.getBoolean("groups", true),
        sound = prefs.getBoolean("sound", true),
        vibrate = prefs.getBoolean("vibrate", true),
        preview = prefs.getBoolean("preview", true),
    )

    fun save(settings: NotificationSettings) {
        prefs.edit()
            .putBoolean("enabled", settings.enabled)
            .putBoolean("privateChats", settings.privateChats)
            .putBoolean("channels", settings.channels)
            .putBoolean("groups", settings.groups)
            .putBoolean("sound", settings.sound)
            .putBoolean("vibrate", settings.vibrate)
            .putBoolean("preview", settings.preview)
            .apply()
    }

    private companion object {
        const val NAME = "chatui_notification_settings"
    }
}
