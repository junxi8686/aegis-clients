package com.aegis.chat

import com.aegis.chat.data.NotificationPlanner
import com.aegis.chat.data.NotificationSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure rules for "does this incoming message notify the user?".
 *
 * Product behaviour (user's key requirement):
 *  - foreground + the same room open  -> no notification (already reading it);
 *  - background or another room       -> notification;
 *  - muted conversation               -> notification, but silent (no sound/vibrate);
 *  - master / kind switch off         -> no notification.
 */
class NotificationPlannerTest {

    private val settings = NotificationSettings()

    private fun decide(
        roomKind: String = "dm",
        isCurrentRoom: Boolean = false,
        foreground: Boolean = false,
        muted: Boolean = false,
        unreadCount: Int = 1,
        prefs: NotificationSettings = settings,
        text: String = "你好",
        isImage: Boolean = false,
        senderName: String = "小林",
        roomName: String = "小林",
    ) = NotificationPlanner.decide(
        settings = prefs,
        roomId = "r_1",
        roomName = roomName,
        roomKind = roomKind,
        senderName = senderName,
        text = text,
        isImage = isImage,
        isCurrentRoom = isCurrentRoom,
        appInForeground = foreground,
        muted = muted,
        unreadCount = unreadCount,
    )

    @Test
    fun foregroundInTheSameRoomDoesNotNotify() {
        val decision = decide(isCurrentRoom = true, foreground = true)
        assertFalse(decision.notify)
    }

    @Test
    fun backgroundOrAnotherRoomNotifies() {
        assertTrue(decide(isCurrentRoom = false, foreground = false).notify)
        assertTrue(decide(isCurrentRoom = false, foreground = true).notify)
    }

    @Test
    fun mutedConversationNotifiesSilentlyButKeepsUnreadCounting() {
        val decision = decide(isCurrentRoom = false, muted = true, unreadCount = 3)
        assertTrue(decision.notify)
        assertFalse(decision.sound)
        assertFalse(decision.vibrate)
        assertTrue(decision.silent)
        assertTrue(decision.body.contains("3 条未读"))
    }

    @Test
    fun masterSwitchOffSuppressesEverything() {
        val decision = decide(prefs = settings.copy(enabled = false))
        assertFalse(decision.notify)
    }

    @Test
    fun everyKindSwitchIsRespected() {
        assertFalse(decide(roomKind = "dm", prefs = settings.copy(privateChats = false)).notify)
        assertFalse(decide(roomKind = "group", prefs = settings.copy(groups = false)).notify)
        assertFalse(decide(roomKind = "channel", prefs = settings.copy(channels = false)).notify)
        assertTrue(decide(roomKind = "channel").notify)
    }

    @Test
    fun previewOffHidesTheText() {
        val decision = decide(prefs = settings.copy(preview = false), text = "机密内容")
        assertFalse(decision.body.contains("机密内容"))
        assertEquals("新消息", decision.body)
    }

    @Test
    fun imageMessagesShowPicturePlaceholder() {
        val decision = decide(isImage = true, text = "")
        assertEquals("[图片]", decision.body)
    }

    @Test
    fun titleUsesSenderAndRoomForGroups() {
        val dm = decide(roomKind = "dm", senderName = "小林", roomName = "小林")
        assertEquals("小林", dm.title)
        val group = decide(roomKind = "group", senderName = "小林", roomName = "开黑群")
        assertTrue(group.title.contains("小林"))
        assertTrue(group.title.contains("开黑群"))
    }

    @Test
    fun groupKeyIsPerRoom() {
        assertEquals("room:r_1", decide().groupKey)
    }
}
