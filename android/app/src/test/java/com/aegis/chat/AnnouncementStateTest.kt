package com.aegis.chat

import com.aegis.chat.data.Message
import com.aegis.chat.net.RoomMember
import com.aegis.chat.ui.ANNOUNCEMENT_ROOM_ID
import com.aegis.chat.ui.AnnouncementPolicy
import com.aegis.chat.ui.MemberDirectory
import com.aegis.chat.ui.MentionAll
import com.aegis.chat.ui.Mutes
import com.aegis.chat.ui.Recall
import com.aegis.chat.ui.TOO_MANY_MENTIONS_HINT
import com.aegis.chat.ui.isAnnouncementRoom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.1.1 群管理 / 全服公告的状态单测（纯 JVM，不需要 Robolectric）。
 *
 * 覆盖三个最容易回归的地方：全服公告的输入栏状态、禁言倒计时文案、
 * 成员分组 + 撤回时限 + 「@所有人」的输入识别。
 */
class AnnouncementStateTest {

    private fun message(
        id: String = "m1",
        mine: Boolean = false,
        createdAtMillis: Long = 0L,
        mentionsAll: Boolean = false,
    ) = Message(
        id = id,
        text = "hi",
        time = "12:00",
        mine = mine,
        createdAtMillis = createdAtMillis,
        mentionsAll = mentionsAll,
    )

    private fun member(id: String, name: String, role: String) = RoomMember(
        id = id,
        nickname = name,
        online = false,
        role = role,
    )

    // -- 全服公告频道 -------------------------------------------------------

    @Test
    fun announcementRoomIsRecognisedByKindAndId() {
        assertTrue(isAnnouncementRoom(ANNOUNCEMENT_ROOM_ID, "announcement"))
        assertTrue(isAnnouncementRoom(ANNOUNCEMENT_ROOM_ID, ""))
        assertTrue(isAnnouncementRoom("r_other", "announcement"))
        assertFalse(isAnnouncementRoom("r_group", "group"))
        assertFalse(isAnnouncementRoom(null, null))
    }

    @Test
    fun onlyTheOwnerCanPostByDefault() {
        // 服务端 canPost=true（服主）
        assertTrue(
            AnnouncementPolicy.canPost(
                serverCanPost = true,
                myId = "u1",
                creatorId = "u1",
                myRole = RoomMember.ROLE_CREATOR,
            ),
        )
        // 服务端 canPost=false（普通成员）→ 输入栏整块换成置灰文字
        assertFalse(
            AnnouncementPolicy.canPost(
                serverCanPost = false,
                myId = "u2",
                creatorId = "u1",
                myRole = RoomMember.ROLE_MEMBER,
            ),
        )
    }

    @Test
    fun missingCanPostFallsBackToOwnerAndAdminSwitch() {
        // 老后端没有 canPost：服主恒可发
        assertTrue(
            AnnouncementPolicy.canPost(
                serverCanPost = null,
                myId = "u1",
                creatorId = "u1",
                myRole = RoomMember.ROLE_CREATOR,
            ),
        )
        // 管理员默认不可以，开关打开后可以
        assertFalse(
            AnnouncementPolicy.canPost(
                serverCanPost = null,
                myId = "u2",
                creatorId = "u1",
                myRole = RoomMember.ROLE_ADMIN,
            ),
        )
        assertTrue(
            AnnouncementPolicy.canPost(
                serverCanPost = null,
                myId = "u2",
                creatorId = "u1",
                myRole = RoomMember.ROLE_ADMIN,
                adminPost = true,
            ),
        )
        // 被指定为发布人的普通成员也可以
        assertTrue(
            AnnouncementPolicy.canPost(
                serverCanPost = null,
                myId = "u3",
                creatorId = "u1",
                myRole = RoomMember.ROLE_MEMBER,
                posters = listOf("u3"),
            ),
        )
        // 被禁言的人不能发（服务端同样 403 MUTED）
        assertFalse(
            AnnouncementPolicy.canPost(
                serverCanPost = true,
                myId = "u1",
                creatorId = "u1",
                myRole = RoomMember.ROLE_CREATOR,
                mutedUntilMillis = 2_000L,
                nowMillis = 1_000L,
            ),
        )
    }

    // -- 撤回 ---------------------------------------------------------------

    @Test
    fun recallWindowIsTwoMinutes() {
        val now = 10_000_000L
        val fresh = message(mine = true, createdAtMillis = now - 30_000L)
        val stale = message(mine = true, createdAtMillis = now - 3 * 60_000L)
        assertTrue(Recall.canRecall(fresh, now))
        assertFalse(Recall.canRecall(stale, now))
        assertTrue(Recall.tooLate(stale, now))
        assertFalse(Recall.tooLate(fresh, now))
        assertEquals("撤回", Recall.primaryLabel(fresh, canRecallNow = true))
        assertEquals("超过 2 分钟，不能撤回了", Recall.TOO_LATE_HINT)
    }

    @Test
    fun deleteMessagesPermissionIgnoresTheWindow() {
        val now = 10_000_000L
        val stale = message(mine = true, createdAtMillis = now - 60 * 60_000L)
        assertTrue(Recall.canRecall(stale, now, canDeleteAny = true))
        // 别人的消息只有有权限的人能删
        val other = message(mine = false, createdAtMillis = now - 1_000L)
        assertFalse(Recall.canRecall(other, now))
        assertTrue(Recall.canRecall(other, now, canDeleteAny = true))
    }

    @Test
    fun localPendingRowIsAlwaysRecallable() {
        // 还没有服务端时间戳（本地刚发出）不算超时
        val pending = message(mine = true, createdAtMillis = 0L)
        assertTrue(Recall.canRecall(pending, nowMillis = 1L))
    }

    // -- 禁言 ---------------------------------------------------------------

    @Test
    fun muteCountdownUsesMinutes() {
        val now = 1_000_000L
        assertEquals(
            "你被禁言，还有 12 分钟",
            Mutes.countdownText(now + 12 * 60_000L, now),
        )
        // 剩余不足一分钟向上取整成「1 分钟」，不显示 0
        assertEquals("你被禁言，还有 1 分钟", Mutes.countdownText(now + 1_000L, now))
        // 到期后没有文案，输入栏恢复
        assertNull(Mutes.countdownText(now - 1L, now))
        // 全员永久禁言
        assertEquals("你被禁言了，需管理员解除", Mutes.countdownText(Long.MAX_VALUE, now))
    }

    @Test
    fun muteDurationsAndIsoRoundTrip() {
        assertEquals("1 小时", MUTE_LABEL(60))
        assertEquals("2 天", MUTE_LABEL(2 * 24 * 60))
        val iso = Mutes.millisToIso(1_700_000_000_000L)
        assertEquals(1_700_000_000_000L, Mutes.isoToMillis(iso))
        assertNull(Mutes.isoToMillis(null))
        assertNull(Mutes.isoToMillis("not-a-date"))
    }

    @Test
    fun personalMuteWinsAndManagersBypassMuteAll() {
        val now = 1_000_000L
        // 个人禁言（全员禁言开着也一样）
        assertEquals(
            now + 60_000L,
            Mutes.myMuteUntil(
                myId = "u2",
                myRole = RoomMember.ROLE_MEMBER,
                personalUntilMillis = now + 60_000L,
                muteAll = true,
                muteAllUntilMillis = now + 600_000L,
                nowMillis = now,
            ),
        )
        // 全员禁言：普通成员被拦，群主/管理员豁免
        assertEquals(
            now + 600_000L,
            Mutes.myMuteUntil(
                myId = "u2",
                myRole = RoomMember.ROLE_MEMBER,
                personalUntilMillis = null,
                muteAll = true,
                muteAllUntilMillis = now + 600_000L,
                nowMillis = now,
            ),
        )
        assertEquals(
            0L,
            Mutes.myMuteUntil(
                myId = "u1",
                myRole = RoomMember.ROLE_CREATOR,
                personalUntilMillis = null,
                muteAll = true,
                muteAllUntilMillis = now + 600_000L,
                nowMillis = now,
            ),
        )
        // 永久全员禁言
        assertEquals(
            Long.MAX_VALUE,
            Mutes.myMuteUntil(
                myId = "u2",
                myRole = RoomMember.ROLE_MEMBER,
                personalUntilMillis = null,
                muteAll = true,
                muteAllUntilMillis = null,
                nowMillis = now,
            ),
        )
    }

    // -- 成员分组 / 搜索 ----------------------------------------------------

    @Test
    fun membersAreGroupedByRoleInOwnerFirstOrder() {
        val members = listOf(
            member("u2", "Bob", RoomMember.ROLE_MEMBER),
            member("u1", "Alice", RoomMember.ROLE_CREATOR),
            member("u3", "Cara", RoomMember.ROLE_ADMIN),
            member("u4", "Dave", RoomMember.ROLE_MEMBER),
        )
        val sections = MemberDirectory.group(members)
        assertEquals(listOf("群主", "管理员", "成员"), sections.map { it.title })
        assertEquals(listOf("Alice"), sections[0].members.map { it.nickname })
        assertEquals(listOf("Bob", "Dave"), sections[2].members.map { it.nickname })
    }

    @Test
    fun memberSearchFiltersAndDropsEmptySections() {
        val members = listOf(
            member("u1", "Alice", RoomMember.ROLE_CREATOR),
            member("u2", "Bob", RoomMember.ROLE_MEMBER),
        )
        val hits = MemberDirectory.group(members, query = "bo", myId = "u1")
        assertEquals(1, hits.size)
        assertEquals("成员", hits[0].title)
        assertEquals(listOf("Bob"), hits[0].members.map { it.nickname })
        assertTrue(MemberDirectory.group(members, query = "zzz", myId = "u1").isEmpty())
        assertEquals(200L, MemberDirectory.SEARCH_DEBOUNCE_MS)
    }

    // -- @所有人 ------------------------------------------------------------

    @Test
    fun mentionAllOnlyOfferedForManagers() {
        val members = MentionAll.allowed(RoomMember.ROLE_MEMBER, canPinMessages = false)
        assertFalse(members)
        assertFalse(MentionAll.shouldOffer("@", members))
        assertTrue(MentionAll.allowed(RoomMember.ROLE_CREATOR, canPinMessages = false))
        assertTrue(MentionAll.allowed(RoomMember.ROLE_MEMBER, canPinMessages = true))
    }

    @Test
    fun typingAtSignOpensTheSheetOnlyForABareAt() {
        assertTrue(MentionAll.shouldOffer("@", allowed = true))
        assertTrue(MentionAll.shouldOffer("大家好 @", allowed = true))
        assertFalse(MentionAll.shouldOffer("大家好@", allowed = true))
        assertFalse(MentionAll.shouldOffer("@所有人", allowed = true))
        assertFalse(MentionAll.shouldOffer("", allowed = true))
    }

    @Test
    fun mentionTokenIsInsertedAndDetected() {
        assertEquals("@所有人 ", MentionAll.insert("@"))
        assertEquals("hi @所有人 ", MentionAll.insert("hi @"))
        assertTrue(MentionAll.carriesMentionAll("hi @所有人 今晚发版"))
        assertFalse(MentionAll.carriesMentionAll("hi"))
        assertEquals("@所有人太频繁，请稍后", TOO_MANY_MENTIONS_HINT)
    }

    @Test
    fun mentionAllSurvivesTheMessageModel() {
        // 气泡高亮读的就是 Message.mentionsAll（net 层补齐字段后即刻生效）。
        assertTrue(message(mentionsAll = true).mentionsAll)
        assertFalse(message().mentionsAll)
    }

    private fun MUTE_LABEL(minutes: Long): String = Mutes.durationLabel(minutes)
}
