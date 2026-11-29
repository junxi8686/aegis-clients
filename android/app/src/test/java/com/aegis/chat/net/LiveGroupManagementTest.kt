package com.aegis.chat.net

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * End-to-end group/channel management against a real backend 1.3.0:
 * roles, permission matrix, invite links, join approval, kick/leave/delete and
 * the realtime `member_updated` / `room_updated` / `room_deleted` events.
 *
 * Opt-in (`CHATUI_LIVE_BASE_URL`), throwaway local server only.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class LiveGroupManagementTest {

    private class EventPump(client: WsClient, scope: CoroutineScope) {
        private val channel = Channel<ServerEvent>(Channel.UNLIMITED)
        private val job = scope.launch { client.events().collect { channel.send(it) } }

        suspend fun await(
            timeoutMs: Long = 20_000,
            predicate: (ServerEvent) -> Boolean,
        ): ServerEvent = withTimeout(timeoutMs) {
            while (true) {
                val event = channel.receive()
                if (predicate(event)) return@withTimeout event
            }
            throw IllegalStateException("unreachable")
        }

        fun stop() = job.cancel()
    }

    private fun requireBaseUrl(): String {
        val base = System.getenv("CHATUI_LIVE_BASE_URL")
        assumeTrue("CHATUI_LIVE_BASE_URL not set; skipping live group test", !base.isNullOrBlank())
        return base!!
    }

    private fun nickname(prefix: String): String =
        prefix + "_" + UUID.randomUUID().toString().replace("-", "").take(10)

    private suspend fun becomeFriends(apiA: ApiClient, apiB: ApiClient, nameA: String, nameB: String) {
        val request = apiA.sendFriendRequest(nameB, "群管理联调")
        apiB.acceptFriendRequest(apiB.friendRequests("in").first { it.id == request.id }.id)
        assertTrue(apiA.friends().any { it.nickname.equals(nameB, ignoreCase = true) })
        println("LIVE group friends -> $nameA <-> $nameB")
    }

    @Test
    fun realGroupManagementFlow() = runBlocking {
        val baseUrl = requireBaseUrl()
        val password = "secret123"
        val anonymous = ApiClient(baseUrl)
        val nameA = nickname("grpA")
        val nameB = nickname("grpB")
        val nameC = nickname("grpC")
        val accA = anonymous.register(nameA, password)
        val accB = anonymous.register(nameB, password)
        val accC = anonymous.register(nameC, password)
        val apiA = ApiClient(baseUrl, tokenProvider = { accA.token })
        val apiB = ApiClient(baseUrl, tokenProvider = { accB.token })
        val apiC = ApiClient(baseUrl, tokenProvider = { accC.token })
        becomeFriends(apiA, apiB, nameA, nameB)

        // 1) Create a group: creator role + default permission bits come back.
        val group = apiA.createRoom("联调群-" + UUID.randomUUID().toString().take(6), kind = "group")
        assertEquals("group", group.kind)
        assertEquals(RoomMember.ROLE_CREATOR, group.role)
        assertEquals(accA.user.id, group.creatorId)
        assertNotNull(group.defaultPermissions)
        println("LIVE group created -> id=${group.id} role=${group.role} perms=${group.defaultPermissions}")

        // 2) Invite B (friend) and check member roles.
        apiA.addRoomMember(group.id, nameB)
        val members = apiA.roomMembers(group.id)
        assertEquals(RoomMember.ROLE_CREATOR, members.first { it.id == accA.user.id }.role)
        assertEquals(RoomMember.ROLE_MEMBER, members.first { it.id == accB.user.id }.role)
        assertTrue(apiB.rooms().any { it.id == group.id })
        println("LIVE group members -> ${members.map { "${it.nickname}:${it.role}" }}")

        // WS: B must see room_updated when A changes permissions.
        val eventsB = EventPump(WsClient(baseUrl) { accB.token }, this)
        eventsB.await { it is ServerEvent.Connected }

        // 3) Member may not edit room info (403 FORBIDDEN, backend message shown).
        val forbiddenPatch = runCatching {
            apiB.updateRoom(group.id, name = "hacked")
        }.exceptionOrNull()
        assertTrue("member cannot patch room", forbiddenPatch is ApiException)
        assertEquals(403, (forbiddenPatch as ApiException).httpStatus)
        println("LIVE permission -> member PATCH denied (${forbiddenPatch.code})")

        // 4) `sendMessages=false` blocks ordinary members but not the creator.
        apiA.updateRoom(
            group.id,
            defaultPermissions = RoomPermissions(
                sendMessages = false,
                pinMessages = false,
                inviteUsers = true,
                kickUsers = false,
                changeInfo = false,
                deleteMessages = false,
            ),
        )
        eventsB.await { it is ServerEvent.RoomUpdated && it.room.id == group.id }
        val mutedSend = runCatching {
            apiB.sendMessage(group.id, "may i speak?", "cmid-" + UUID.randomUUID())
        }.exceptionOrNull()
        assertTrue("member send denied", mutedSend is ApiException)
        assertEquals(403, (mutedSend as ApiException).httpStatus)
        apiA.sendMessage(group.id, "creator can still speak", "cmid-" + UUID.randomUUID())
        println("LIVE permission -> sendMessages=false blocks member (${(mutedSend as ApiException).code}), creator ok")

        // 5) Promote/demote: admin bypasses default permissions.
        apiA.promoteMember(group.id, nameB)
        eventsB.await {
            it is ServerEvent.MemberUpdated && it.userId == accB.user.id && it.role == RoomMember.ROLE_ADMIN
        }
        assertEquals(RoomMember.ROLE_ADMIN, apiA.roomMembers(group.id).first { it.id == accB.user.id }.role)
        apiB.sendMessage(group.id, "admin can speak", "cmid-" + UUID.randomUUID())
        apiA.demoteMember(group.id, nameB)
        assertEquals(RoomMember.ROLE_MEMBER, apiA.roomMembers(group.id).first { it.id == accB.user.id }.role)
        apiA.updateRoom(
            group.id,
            defaultPermissions = RoomPermissions(sendMessages = true, inviteUsers = true),
        )
        println("LIVE roles -> promote/demote works, admin bypasses permissions")

        // 6) Invite link + auto join + preview.
        val link = apiA.createInviteLink(group.id)
        assertTrue(link.code.isNotBlank())
        assertTrue(link.url.contains(link.code))
        val preview = apiC.joinPreview(link.code)
        assertEquals(group.id, preview.roomId)
        assertEquals(2, preview.memberCount)
        assertFalse(preview.alreadyMember)
        val joined = apiC.joinRoom(link.code)
        assertTrue(joined.isJoined)
        assertTrue(apiC.rooms().any { it.id == group.id })
        println("LIVE invite -> code=${link.code} preview.memberCount=${preview.memberCount} C joined")

        // 7) Channel default "only admins can post" + read-only for members.
        val channel = apiA.createRoom("公告频道-" + UUID.randomUUID().toString().take(6), kind = "channel")
        assertFalse("channel default sendMessages=false", channel.defaultPermissions!!.sendMessages)
        val channelLink = apiA.createInviteLink(channel.id)
        apiC.joinRoom(channelLink.code)
        val channelSend = runCatching {
            apiC.sendMessage(channel.id, "member speaking", "cmid-" + UUID.randomUUID())
        }.exceptionOrNull()
        assertTrue("channel member cannot speak", channelSend is ApiException)
        assertEquals(403, (channelSend as ApiException).httpStatus)
        apiA.sendMessage(channel.id, "admin announcement", "cmid-" + UUID.randomUUID())
        assertTrue(apiC.messages(channel.id, 0, 50).messages.any { it.text == "admin announcement" })
        println("LIVE channel -> only admins can post, member reads fine")

        // 8) Join approval: B leaves, rejoin creates a pending request, A approves.
        apiB.leaveRoom(group.id)
        assertTrue(apiB.rooms().none { it.id == group.id })
        apiA.updateRoom(group.id, joinApproval = true)
        val pending = apiB.joinRoom(link.code)
        assertFalse(pending.isJoined)
        assertEquals("pending", pending.status)
        val requests = apiA.joinRequests(group.id)
        val request = requests.first { it.userId == accB.user.id }
        assertTrue(request.isPending)
        apiA.approveJoinRequest(group.id, request.id)
        assertTrue(apiB.rooms().any { it.id == group.id })
        println("LIVE approval -> pending request approved, B is a member again")

        // 9) Kick C, then delete the group (creator only).
        apiA.removeRoomMember(group.id, nameC)
        assertTrue(apiC.rooms().none { it.id == group.id })
        val deleteDenied = runCatching { apiB.deleteRoom(group.id) }.exceptionOrNull()
        assertTrue("non-creator cannot delete", deleteDenied is ApiException)
        apiA.deleteRoom(group.id)
        assertTrue(apiA.rooms().none { it.id == group.id })
        assertTrue(apiB.rooms().none { it.id == group.id })
        println("LIVE lifecycle -> kick + delete room works")

        eventsB.stop()
        println("LIVE group management flow PASSED")
    }
}
