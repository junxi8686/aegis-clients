package com.aegis.chat.net

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * End-to-end check against a real M1 backend, driven through the same
 * [ApiClient] / [WsClient] / [ServerStore] the app uses.
 *
 * The test is opt-in: without `CHATUI_LIVE_BASE_URL` it is skipped, so the
 * normal unit test suite stays hermetic. Point it at a throwaway local server:
 *
 * ```
 * $env:CHATUI_LIVE_BASE_URL="http://127.0.0.1:18080"
 * ```
 *
 * Do NOT point this at a shared/production server: it creates accounts and a
 * room (the first account becomes the owner).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class LiveBackendTest {

    private fun requireBaseUrl(): String {
        val base = System.getenv("CHATUI_LIVE_BASE_URL")
        assumeTrue("CHATUI_LIVE_BASE_URL not set; skipping live backend test", !base.isNullOrBlank())
        return base!!
    }

    private fun nickname(prefix: String): String =
        prefix + "_" + UUID.randomUUID().toString().replace("-", "").take(10)

    @Test
    fun realRegisterLoginRoomsStatsAndErrors() = runBlocking {
        val baseUrl = requireBaseUrl()
        val nickname = nickname("it")
        val password = "secret123"
        val anonymous = ApiClient(baseUrl)

        // 1) GET /server/info — the add-server screen's first request.
        val info = anonymous.serverInfo()
        assertTrue("server name should not be blank", info.name.isNotBlank())
        println("LIVE server/info -> name=${info.name} version=${info.version} retention=${info.retentionDays} registration=${info.registration}")

        // 2) Register — token + public user come back.
        val registered = anonymous.register(nickname, password)
        assertTrue("register should return a token", registered.token.isNotBlank())
        assertEquals(nickname, registered.user.nickname.lowercase())
        println("LIVE register -> user=${registered.user.id}/${registered.user.nickname} token=${registered.token.take(8)}…")

        // 3) The token works on authenticated endpoints (GET /rooms, GET /admin/stats).
        val authed = ApiClient(baseUrl, tokenProvider = { registered.token })
        val rooms = authed.rooms()
        assertTrue("new account has no rooms", rooms.isEmpty())
        val stats = authed.adminStats()
        assertTrue("first registered user is owner", stats.users >= 1)
        println("LIVE rooms=${rooms.size} stats users=${stats.users} rooms=${stats.rooms} messages=${stats.messages}")

        // 4) Login with the same credentials returns a fresh valid token.
        val loggedIn = anonymous.login(nickname, password)
        assertTrue(loggedIn.token.isNotBlank())
        val authedAgain = ApiClient(baseUrl, tokenProvider = { loggedIn.token })
        authedAgain.serverInfo()
        println("LIVE login -> token=${loggedIn.token.take(8)}… rooms=${authedAgain.rooms().size}")

        // 5) Error mapping: wrong password, duplicate nickname, bad token.
        val wrongPassword = runCatching { anonymous.login(nickname, "wrong-password") }.exceptionOrNull()
        assertTrue("wrong password -> ApiException", wrongPassword is ApiException)
        assertEquals("AUTH_FAILED", (wrongPassword as ApiException).code)
        assertEquals(401, wrongPassword.httpStatus)

        val duplicate = runCatching { anonymous.register(nickname, password) }.exceptionOrNull()
        assertTrue("duplicate nickname -> ApiException", duplicate is ApiException)
        assertEquals("NICKNAME_TAKEN", (duplicate as ApiException).code)
        assertEquals(409, duplicate.httpStatus)

        val badToken = runCatching { ApiClient(baseUrl, tokenProvider = { "not-a-real-token" }).rooms() }.exceptionOrNull()
        assertTrue("bad token -> ApiException", badToken is ApiException)
        assertTrue("bad token should be unauthorized", (badToken as ApiException).isUnauthorized)
        println("LIVE errors -> wrongPassword=${wrongPassword.code} duplicate=${duplicate.code} badToken=${badToken.code}")

        // 6) Persist exactly what the login screen persists, then reload it from
        //    a brand-new ServerStore (this is what survives an app restart).
        val store = ServerStore(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        store.saveAll(emptyList())
        val account = StoredAccount(
            id = registered.user.id,
            nickname = registered.user.nickname,
            token = registered.token,
            lastUsed = "刚刚",
        )
        store.saveSession(
            server = null,
            baseUrl = baseUrl,
            serverName = info.name,
            account = account,
        )
        val restored = ServerStore(androidx.test.core.app.ApplicationProvider.getApplicationContext()).list().single()
        assertEquals(baseUrl, restored.baseUrl)
        assertEquals(info.name, restored.name)
        assertEquals(account.nickname, restored.activeAccount?.nickname)
        assertEquals(account.token, restored.activeAccount?.token)
        println("LIVE persisted -> ${restored.baseUrl} name=${restored.name} account=${restored.activeAccount?.nickname} tokenKept=${restored.activeAccount?.token == account.token}")

        // 7) The restored token still authenticates (restart keeps the session).
        ApiClient(restored.baseUrl, tokenProvider = { restored.activeAccount!!.token }).rooms()
        println("LIVE restored token works")
    }

    @Test
    fun realWebSocketBroadcastsNewMessages() = runBlocking {
        val baseUrl = requireBaseUrl()
        val nickname = nickname("ws")
        val password = "secret123"
        val anonymous = ApiClient(baseUrl)
        val registered = anonymous.register(nickname, password)
        val authed = ApiClient(baseUrl, tokenProvider = { registered.token })
        val room = authed.createRoom("it-ws-" + UUID.randomUUID().toString().take(6))
        println("LIVE created room ${room.id}")

        val ws = WsClient(baseUrl) { registered.token }
        val message = withTimeout(20_000) {
            launch {
                // Give the WebSocket handshake a moment, then send over REST.
                delay(1_500)
                authed.sendMessage(room.id, "hello over ws", clientMsgId = "cmid-" + UUID.randomUUID())
            }
            ws.events().first { it is ServerEvent.Message }
        }
        assertTrue(message is ServerEvent.Message)
        val received = (message as ServerEvent.Message).message
        assertEquals(room.id, received.roomId)
        assertEquals("hello over ws", received.text)
        assertEquals(nickname.lowercase(), received.senderName.lowercase())
        println("LIVE ws message -> room=${received.roomId} seq=${received.seq} sender=${received.senderName} text=${received.text}")
    }
}