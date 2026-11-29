package com.aegis.chat.net

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Friend deletion + blocking flow against a real local backend:
 * friend request → accept → block (blocked peer can no longer post and gets the
 * backend's `BLOCKED` message) → unblock → delete friend (both directions).
 *
 * Opt-in and skipped by default; use a throwaway local server:
 * `-PchatuiLiveBaseUrl=http://127.0.0.1:18080` (or `CHATUI_LIVE_BASE_URL`).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class LiveFriendBlockTest {

    private fun liveBaseUrl(): String? =
        System.getenv("CHATUI_LIVE_BASE_URL")?.takeIf { it.isNotBlank() }
            ?: System.getProperty("chatui.live.baseUrl")?.takeIf { it.isNotBlank() }

    private fun requireBaseUrl(): String {
        val base = liveBaseUrl()
        assumeTrue("CHATUI_LIVE_BASE_URL not set; skipping live friend test", !base.isNullOrBlank())
        return base!!
    }

    private fun nickname(prefix: String): String =
        prefix + "_" + UUID.randomUUID().toString().replace("-", "").take(10)

    private fun clientMsgId(): String = "cmid-" + UUID.randomUUID().toString()

    @Test
    fun realFriendBlockDeleteFlow() = runBlocking {
        val baseUrl = requireBaseUrl()
        val anonymous = ApiClient(baseUrl)
        val password = "secret123"
        val accountA = anonymous.register(nickname("friendA"), password)
        val accountB = anonymous.register(nickname("friendB"), password)
        val apiA = ApiClient(baseUrl, tokenProvider = { accountA.token })
        val apiB = ApiClient(baseUrl, tokenProvider = { accountB.token })
        val nickA = accountA.user.nickname
        val nickB = accountB.user.nickname
        println("LIVE-FRIEND registered A=$nickA B=$nickB")

        // 1) Friend verification: A asks, B accepts.
        val request = apiA.sendFriendRequest(nickB, "你好，加个好友")
        val incoming = apiB.friendRequests("in").first { it.isPending && it.id == request.id }
        apiB.acceptFriendRequest(incoming.id)
        assertTrue("A sees B as a friend", apiA.friends().any { it.nickname.equals(nickB, true) })
        assertTrue("B sees A as a friend", apiB.friends().any { it.nickname.equals(nickA, true) })
        println("LIVE-FRIEND verification -> accepted, both friends")

        // 2) A DM exists so B can attempt to post after being blocked.
        val dm = apiA.openDirectMessage(nickB)

        // 3) A blocks B: the block list reflects it and B's send is refused with
        //    the backend's own message (what the UI toasts).
        apiA.blockUser(nickB)
        assertTrue("A's block list contains B", apiA.blocks().any { it.nickname.equals(nickB, true) })
        val blocked = runCatching {
            apiB.sendMessage(dm.id, "还能发消息吗", clientMsgId())
        }.exceptionOrNull()
        assertTrue("blocked sender gets an ApiException", blocked is ApiException)
        assertEquals("BLOCKED", (blocked as ApiException).code)
        assertTrue("backend message must be shown to the user", blocked.message.orEmpty().isNotBlank())
        println("LIVE-FRIEND block -> B send refused: ${blocked.code} / ${blocked.message}")

        // 4) Unblock restores messaging.
        apiA.unblockUser(nickB)
        assertTrue("block list cleared", apiA.blocks().none { it.nickname.equals(nickB, true) })
        val allowed = apiB.sendMessage(dm.id, "解除了，可以发了", clientMsgId())
        assertEquals("解除了，可以发了", allowed.text)
        println("LIVE-FRIEND unblock -> B can send again")

        // 5) Delete friend removes the friendship in both directions.
        apiA.deleteFriend(nickB)
        assertFalse("A no longer has B", apiA.friends().any { it.nickname.equals(nickB, true) })
        assertFalse("B no longer has A", apiB.friends().any { it.nickname.equals(nickA, true) })
        println("LIVE-FRIEND delete -> friendship removed both sides")
    }
}
