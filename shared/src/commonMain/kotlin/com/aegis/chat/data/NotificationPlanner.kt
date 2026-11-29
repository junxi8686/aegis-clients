// ── SHARED (phase 4 / S4) ────────────────────────────────────────────────────
// Split out of android/app/src/main/java/com/aegis/chat/data/NotificationPlanner.kt.
// Package unchanged.
//
// This half is the *decision* side: two value types plus one pure object, no
// Context. The other half — `NotificationSettingsStore`, the SharedPreferences
// persistence — stays in the Android module (`data/NotificationSettingsStore.kt`)
// and reads/writes the same `NotificationSettings` through this module, because
// it is in the same package and the app already depends on `shared`.
//
// Why split instead of move: the rules are the part the UI and the notifier both
// need to reason about (`ui/NotificationGuide.kt`, `notify/ChatNotificationManager`),
// and they are the part the JVM unit tests exercise. Nothing in this file
// changed except `stringsNow()`'s owner, which was already `shared`.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.data

import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow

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
        strings: Strings = stringsNow(),
    ): NotificationDecision {
        val kindEnabled = when (roomKind) {
            "dm" -> settings.privateChats
            "group" -> settings.groups
            else -> settings.channels
        }
        val visible = appInForeground && isCurrentRoom
        val notify = settings.enabled && kindEnabled && !visible
        val sender = senderName.ifBlank {
            roomName.ifBlank { strings.notifNewMessage }
        }
        val title = if (roomKind == "dm") {
            sender
        } else {
            if (roomName.isBlank()) sender else strings.notifTitleWithRoom(sender, roomName)
        }
        val previewText = when {
            !settings.preview -> strings.notifNewMessage
            isImage && text.isBlank() -> strings.notifImagePreviewBracketed
            isImage -> strings.notifImageWithText(text)
            text.isBlank() -> strings.notifNewMessage
            else -> text
        }
        val body = when {
            unreadCount > 1 -> strings.notifPreviewUnread(previewText, unreadCount)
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
