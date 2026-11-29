package com.aegis.chat.net

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Group/channel management contract (backend 1.3.0): roles, permissions, invites. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class GroupProtocolTest {

    private val groupJson = """
        {
          "id": "r_group",
          "name": "dev-team",
          "kind": "group",
          "description": "研发讨论群",
          "creatorId": "u_creator",
          "role": "creator",
          "defaultPermissions": {
            "sendMessages": true,
            "pinMessages": false,
            "inviteUsers": true,
            "kickUsers": false,
            "changeInfo": false,
            "deleteMessages": false
          },
          "joinApproval": true,
          "members": [
            {"id": "u_creator", "nickname": "阿澈", "role": "creator"},
            {"id": "u_admin", "nickname": "小林", "role": "admin"},
            {"id": "u_member", "nickname": "路人甲", "role": "member"}
          ],
          "createdAt": "2026-10-25T12:00:00.000Z"
        }
    """.trimIndent()

    private fun group(): RoomDto = DtoJson.parseRoom(JSONObject(groupJson))

    @Test
    fun parsesRoomRolesPermissionsAndApproval() {
        val room = group()
        assertEquals("研发讨论群", room.description)
        assertEquals("u_creator", room.creatorId)
        assertEquals(RoomMember.ROLE_CREATOR, room.role)
        assertTrue(room.joinApproval)
        assertEquals(3, room.members.size)
        assertEquals(RoomMember.ROLE_ADMIN, room.member("u_admin")?.role)
        assertTrue(room.member("u_admin")!!.isManager)
        assertFalse(room.member("u_member")!!.isManager)
        assertNotNull(room.defaultPermissions)
        assertTrue(room.defaultPermissions!!.sendMessages)
        assertFalse(room.defaultPermissions!!.kickUsers)
    }

    @Test
    fun creatorAndAdminAlwaysHaveEveryPermission() {
        val room = group()
        val creator = room.permissionsFor("u_creator")
        val admin = room.permissionsFor("u_admin")
        assertTrue(creator.sendMessages && creator.kickUsers && creator.changeInfo)
        assertTrue(admin.sendMessages && admin.kickUsers && admin.changeInfo)
    }

    @Test
    fun memberPermissionsFollowTheDefaultBits() {
        val room = group()
        val member = room.permissionsFor("u_member")
        assertTrue(member.sendMessages) // group default true
        assertTrue(member.inviteUsers)
        assertFalse(member.pinMessages)
        assertFalse(member.kickUsers)
    }

    @Test
    fun channelMembersCannotSpeakWhenSendMessagesIsOff() {
        val channel = RoomDto(
            id = "r_channel",
            name = "公告",
            kind = "channel",
            members = listOf(
                RoomMember("u_creator", "阿澈", role = RoomMember.ROLE_CREATOR),
                RoomMember("u_member", "路人甲", role = RoomMember.ROLE_MEMBER),
            ),
            createdAt = null,
            creatorId = "u_creator",
            defaultPermissions = RoomPermissions(sendMessages = false, inviteUsers = true),
        )
        assertFalse(channel.permissionsFor("u_member").sendMessages)
        assertTrue(channel.permissionsFor("u_creator").sendMessages)
    }

    @Test
    fun dmPermissionsAreAlwaysWritable() {
        val dm = RoomDto(
            id = "r_dm",
            name = "小林",
            kind = "dm",
            members = listOf(RoomMember("u_1", "我"), RoomMember("u_2", "小林")),
            createdAt = null,
        )
        assertTrue(dm.permissionsFor("u_1").sendMessages)
        assertTrue(dm.permissionsFor("u_2").sendMessages)
    }

    @Test
    fun parsesInviteLinkAndJoinPreview() {
        val link = DtoJson.parseInviteLink(
            JSONObject("""{"roomId":"r_group","code":"ABC123","url":"/api/v1/join/ABC123","joinApproval":true}"""),
        )
        assertEquals("ABC123", link.code)
        assertEquals("/api/v1/join/ABC123", link.url)
        assertTrue(link.joinApproval)

        val preview = DtoJson.parseJoinPreview(
            JSONObject(
                """{"roomId":"r_group","name":"dev-team","kind":"group","description":"研发",
                   "memberCount":3,"joinApproval":true,"alreadyMember":false}""",
            ),
        )
        assertEquals(3, preview.memberCount)
        assertTrue(preview.joinApproval)
        assertFalse(preview.alreadyMember)
    }

    @Test
    fun parsesJoinedAndPendingJoinResults() {
        val joined = DtoJson.parseJoinResult(
            JSONObject("""{"status":"joined","room":{"id":"r_group","name":"dev-team","kind":"group","members":[]}}"""),
        )
        assertTrue(joined.isJoined)
        assertEquals("r_group", joined.room?.id)

        val pending = DtoJson.parseJoinResult(
            JSONObject(
                """{"status":"pending","room":{"id":"r_group","name":"dev-team","kind":"group","members":[]},
                   "request":{"id":"jr_1","roomId":"r_group","userId":"u_3","nickname":"阿白",
                              "roomName":"dev-team","message":"想加入","status":"pending"}}""",
            ),
        )
        assertFalse(pending.isJoined)
        assertEquals("pending", pending.request?.status)
        assertEquals("阿白", pending.request?.nickname)
    }

    @Test
    fun parsesJoinRequestList() {
        val request = DtoJson.parseJoinRequest(
            JSONObject(
                """{"id":"jr_2","roomId":"r_group","userId":"u_4","nickname":"路人乙",
                   "roomName":"dev-team","message":null,"status":"pending","createdAt":"2026-10-25T12:00:00.000Z"}""",
            ),
        )
        assertTrue(request.isPending)
        assertEquals("路人乙", request.nickname)
        assertEquals(null, request.message)
    }

    @Test
    fun wsParsesRoleRoomAndDeleteEvents() {
        val updated = WsClient.parseEvent(
            """{"t":"member_updated","roomId":"r_group","userId":"u_member","role":"admin"}""",
        )
        assertTrue(updated is ServerEvent.MemberUpdated)
        assertEquals("admin", (updated as ServerEvent.MemberUpdated).role)

        val roomUpdated = WsClient.parseEvent(
            """{"t":"room_updated","roomId":"r_group","room":$groupJson}""",
        )
        assertTrue(roomUpdated is ServerEvent.RoomUpdated)
        val room = (roomUpdated as ServerEvent.RoomUpdated).room
        assertEquals("dev-team", room.name)
        assertTrue(room.joinApproval)

        val deleted = WsClient.parseEvent("""{"t":"room_deleted","roomId":"r_group"}""")
        assertEquals("r_group", (deleted as ServerEvent.RoomDeleted).roomId)
    }

    @Test
    fun scanPayloadRecognizesGroupInviteLinks() {
        val http = ScanPayloadParser.parse("http://192.168.1.10:8080/api/v1/join/AbC123")
        assertTrue(http is ScanPayload.GroupInvite)
        http as ScanPayload.GroupInvite
        assertEquals("AbC123", http.code)
        assertEquals("http://192.168.1.10:8080", http.serverBaseUrl)

        val custom = ScanPayloadParser.parse("chatui://group?server=192.168.1.10:8080&code=XYZ")
        assertTrue(custom is ScanPayload.GroupInvite)
        custom as ScanPayload.GroupInvite
        assertEquals("XYZ", custom.code)
        assertNotNull(custom.serverBaseUrl)
    }

    @Test
    fun serverInviteLinkStillMeansAddServer() {
        val payload = ScanPayloadParser.parse("chatui://join?server=192.168.1.10:8080&name=home")
        assertTrue(payload is ScanPayload.ServerLink)
    }

    @Test
    fun permissionsRoundTripToJson() {
        val permissions = RoomPermissions(
            sendMessages = false,
            pinMessages = true,
            inviteUsers = false,
            kickUsers = true,
            changeInfo = false,
            deleteMessages = true,
        )
        val parsed = DtoJson.parseRoomPermissions(JSONObject(DtoJson.encodeRoomPermissions(permissions).toString()))
        assertEquals(permissions, parsed)
    }
}
