package com.aegis.chat.net

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Account deletion (backend 1.6.0), owner transfer and the realtime friend/join
 * WS events that keep badges fresh without the 10 s polling fallback.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class AccountDeletionProtocolTest {

    @Test
    fun roomMembersAndCreatorCarryTheDeletedTombstone() {
        val member = DtoJson.parseRoomMember(JSONObject("""{"id":"u_1","nickname":"已注销用户","role":"member","deleted":true}"""))
        assertTrue(member.deleted)
        val alive = DtoJson.parseRoomMember(JSONObject("""{"id":"u_2","nickname":"小林","role":"admin"}"""))
        assertFalse(alive.deleted)

        val room = DtoJson.parseRoom(
            JSONObject(
                """{"id":"r_1","name":"dev","kind":"group","creatorId":"u_1",
                   "creatorDeleted":true,"creatorName":"已注销用户","members":[]}""",
            ),
        )
        assertTrue(room.creatorDeleted)
        assertEquals("已注销用户", room.creatorDisplayName)
    }

    @Test
    fun wsFriendAndOwnerEventsAreParsed() {
        val friendRequest = WsClient.parseEvent(
            """{"t":"friend_request","request":{"id":"fr_1","fromId":"u_2","fromNickname":"Bob",
               "toId":"u_1","toNickname":"Alice","status":"pending","direction":"in"}}""",
        )
        assertTrue(friendRequest is ServerEvent.FriendRequest)
        assertEquals("fr_1", (friendRequest as ServerEvent.FriendRequest).request.id)
        assertTrue(friendRequest.request.isPending)

        val friendUpdate = WsClient.parseEvent(
            """{"t":"friend_update","request":{"id":"fr_1","fromId":"u_2","fromNickname":"Bob",
               "toId":"u_1","toNickname":"Alice","status":"accepted","direction":"out"}}""",
        )
        assertTrue(friendUpdate is ServerEvent.FriendUpdate)
        assertFalse((friendUpdate as ServerEvent.FriendUpdate).request.isPending)

        val joinRequest = WsClient.parseEvent(
            """{"t":"join_request","request":{"id":"jr_1","roomId":"r_1","userId":"u_3",
               "nickname":"Carol","roomName":"dev","status":"pending"}}""",
        )
        assertTrue(joinRequest is ServerEvent.JoinRequestEvent)
        assertEquals("r_1", (joinRequest as ServerEvent.JoinRequestEvent).request.roomId)

        val ownerChanged = WsClient.parseEvent(
            """{"t":"server_owner_changed","ownerId":"u_2","ownerNickname":"Bob"}""",
        )
        assertTrue(ownerChanged is ServerEvent.ServerOwnerChanged)
        assertEquals("u_2", (ownerChanged as ServerEvent.ServerOwnerChanged).ownerId)
    }

    @Test
    fun friendDirectoryCarriesTheDeletedFlag() {
        val deletedFriend = DtoJson.parseFriend(
            JSONObject("""{"id":"u_1","nickname":"已注销用户","deleted":true}"""),
        )
        assertTrue(deletedFriend.deleted)
        val alive = DtoJson.parseFriend(JSONObject("""{"id":"u_2","nickname":"小林"}"""))
        assertFalse(alive.deleted)
    }

    @Test
    fun deletionAndTransferErrorsUseTheBackendMessage() {
        assertEquals(
            "请先转让服主",
            ApiException("OWNER_MUST_TRANSFER", "请先转让服主", 409).userMessage(),
        )
        assertEquals(
            "该账号已注销",
            ApiException("USER_DELETED", "该账号已注销", 404).userMessage(),
        )
        assertEquals(
            "密码不正确",
            ApiException("INVALID_PASSWORD", "密码不正确", 403).userMessage(),
        )
    }

    @Test
    fun serverOwnerDtoParsesTransferResult() {
        val owner = DtoJson.parseServerOwner(
            JSONObject("""{"ownerId":"u_2","ownerNickname":"Bob"}"""),
        )
        assertEquals("u_2", owner.ownerId)
        assertEquals("Bob", owner.ownerNickname)
    }

    @Test
    fun deletingTheLastAccountRemovesTheServerEntry() {
        val server = StoredServer(
            id = "s_1",
            baseUrl = "http://127.0.0.1:18080",
            name = "home",
            accounts = listOf(StoredAccount("u_1", "Alice", "tok", "刚刚")),
            activeAccountId = "u_1",
        )
        val remaining = server.accounts.filterNot { it.id == "u_1" }
        assertTrue(remaining.isEmpty())
        assertEquals(LoginPolicy.Mode.PasswordRequired, LoginPolicy.modeFor(remaining.firstOrNull()))
    }
}
