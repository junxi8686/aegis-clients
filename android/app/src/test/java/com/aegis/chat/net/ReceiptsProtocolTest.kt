package com.aegis.chat.net

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** JSON parsing for the task-15 realtime/ friend contracts. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ReceiptsProtocolTest {

    @Test
    fun parsesReadEvent() {
        val event = WsClient.parseEvent(
            """{"t":"read","roomId":"r_1","userId":"u_2","lastSeq":12}""",
        )
        assertTrue(event is ServerEvent.Read)
        val read = event as ServerEvent.Read
        assertEquals("r_1", read.roomId)
        assertEquals("u_2", read.userId)
        assertEquals(12L, read.lastSeq)
    }

    @Test
    fun parsesPresenceBothDirections() {
        val online = WsClient.parseEvent("""{"t":"presence","userId":"u_2","online":true}""")
        assertTrue((online as ServerEvent.Presence).online)
        val offline = WsClient.parseEvent("""{"t":"presence","userId":"u_2","online":false}""")
        assertFalse((offline as ServerEvent.Presence).online)
    }

    @Test
    fun parsesMemberSnapshotWithOnlineFlags() {
        val event = WsClient.parseEvent(
            """{"t":"members","roomId":"r_1","members":[
                 {"id":"u_1","nickname":"我","online":true},
                 {"id":"u_2","nickname":"小林","online":false}]}""",
        )
        assertTrue(event is ServerEvent.Members)
        val members = (event as ServerEvent.Members).members
        assertEquals(2, members.size)
        assertTrue(members[0].online)
        assertFalse(members[1].online)
        assertEquals("小林", members[1].nickname)
    }

    @Test
    fun parsesMemberJoinedAndLeft() {
        val joined = WsClient.parseEvent(
            """{"t":"member_joined","roomId":"r_1","member":{"id":"u_3","nickname":"阿澈"}}""",
        )
        assertEquals("u_3", (joined as ServerEvent.MemberJoined).member.id)

        val left = WsClient.parseEvent(
            """{"t":"member_left","roomId":"r_1","userId":"u_3","nickname":"阿澈"}""",
        )
        assertEquals("u_3", (left as ServerEvent.MemberLeft).userId)
        assertEquals("阿澈", left.nickname)
    }

    @Test
    fun roomMemberParsesOnlineFlag() {
        assertTrue(DtoJson.parseRoomMember(org.json.JSONObject("""{"id":"u_1","nickname":"我","online":true}""")).online)
        assertFalse(DtoJson.parseRoomMember(org.json.JSONObject("""{"id":"u_2","nickname":"小林"}""")).online)
    }

    @Test
    fun friendRequestNullNicknamesStayEmpty() {
        val json = org.json.JSONObject(
            """{"id":"f_1","fromId":"u_1","fromNickname":null,"toId":"u_2","toNickname":"小林",
                "message":null,"status":"pending","createdAt":"2026-10-25T12:00:00.000Z"}""",
        )
        val request = DtoJson.parseFriendRequest(json)
        assertEquals("", request.fromNickname)
        assertEquals("小林", request.toNickname)
        assertTrue(request.isPending)
    }

    @Test
    fun friendAndBlockDtosParse() {
        val friend = DtoJson.parseFriend(
            org.json.JSONObject("""{"id":"u_2","nickname":"小林","remark":"同事","createdAt":"2026-10-25T12:00:00.000Z"}"""),
        )
        assertEquals("u_2", friend.id)
        assertEquals("同事", friend.remark)
        val blocked = DtoJson.parseFriend(org.json.JSONObject("""{"id":"u_3","nickname":"路人甲"}"""))
        assertEquals("路人甲", blocked.nickname)
    }
}
