package com.aegis.chat.net

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** WebSocket frame parsing + user-facing error mapping (Robolectric gives real org.json). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class NetProtocolTest {

    private fun messageJson(id: String, text: String, roomId: String = "r_1") = """
        {"id":"$id","roomId":"$roomId","seq":7,"senderId":"u_1","senderName":"Alice",
         "text":"$text","replyToId":null,"forwardedFrom":null,"pinned":false,
         "editedAt":null,"deletedAt":null,"createdAt":"2026-10-25T12:00:00.000Z","clientMsgId":"cmid"}
    """.trimIndent()

    @Test
    fun parsesMessageEvent() {
        val event = WsClient.parseEvent("""{"t":"message","message":${messageJson("m_1", "hello")}}""")
        assertTrue(event is ServerEvent.Message)
        val message = (event as ServerEvent.Message).message
        assertEquals("m_1", message.id)
        assertEquals("r_1", message.roomId)
        assertEquals(7L, message.seq)
        assertEquals("Alice", message.senderName)
        assertEquals("hello", message.text)
        assertFalse(message.isEdited)
    }

    @Test
    fun parsesEditedEvent() {
        val json = messageJson("m_2", "hello v2")
            .replace("\"editedAt\":null", "\"editedAt\":\"2026-10-25T12:01:00.000Z\"")
        val event = WsClient.parseEvent("""{"t":"edited","message":$json}""")
        assertTrue(event is ServerEvent.Edited)
        assertEquals("hello v2", (event as ServerEvent.Edited).message.text)
        assertTrue(event.message.isEdited)
    }

    @Test
    fun parsesDeletedEventForEveryone() {
        val event = WsClient.parseEvent(
            """{"t":"deleted","messageId":"m_3","roomId":"r_1","scope":"all","senderId":"u_1"}""",
        )
        assertTrue(event is ServerEvent.Deleted)
        val deleted = event as ServerEvent.Deleted
        assertEquals("m_3", deleted.messageId)
        assertEquals("all", deleted.scope)
        assertEquals("u_1", deleted.actorId)
    }

    @Test
    fun parsesDeletedEventForMe() {
        val event = WsClient.parseEvent(
            """{"t":"deleted","messageId":"m_4","roomId":"r_1","scope":"me","userId":"u_2"}""",
        )
        assertEquals("me", (event as ServerEvent.Deleted).scope)
        assertEquals("u_2", event.actorId)
    }

    @Test
    fun parsesPinnedAndUnpinnedEvents() {
        val pinned = WsClient.parseEvent("""{"t":"pinned","message":${messageJson("m_5", "pin me")}}""")
        assertTrue(pinned is ServerEvent.Pinned)
        assertTrue((pinned as ServerEvent.Pinned).pinned)
        assertEquals("m_5", pinned.message.id)

        val unpinned = WsClient.parseEvent("""{"t":"unpinned","message":${messageJson("m_5", "pin me")}}""")
        assertFalse((unpinned as ServerEvent.Pinned).pinned)
    }

    @Test
    fun parsesErrorEvent() {
        val event = WsClient.parseEvent(
            """{"t":"error","code":"FORBIDDEN","message":"只能编辑自己发送的消息"}""",
        )
        assertEquals("FORBIDDEN", (event as ServerEvent.Error).code)
        assertEquals("只能编辑自己发送的消息", event.message)
    }

    @Test
    fun pongAndUnknownFramesAreIgnored() {
        assertNull(WsClient.parseEvent("""{"t":"pong","ts":"2026-10-25T12:00:00.000Z"}"""))
        assertNull(WsClient.parseEvent("""{"t":"something_new"}"""))
    }

    @Test
    fun brokenFrameBecomesErrorEvent() {
        val event = WsClient.parseEvent("not json at all")
        assertEquals("BAD_FRAME", (event as ServerEvent.Error).code)
    }

    @Test
    fun errorCodesMapToActionableMessages() {
        assertEquals("昵称已被占用，换一个昵称试试", ApiException("NICKNAME_TAKEN", "x", 409).userMessage())
        assertEquals("昵称或密码错误", ApiException("AUTH_FAILED", "x", 401).userMessage())
        assertEquals("密码至少 6 位", ApiException("PASSWORD_TOO_SHORT", "x", 400).userMessage())
        assertEquals("服务器已关闭注册，请联系服务器管理员", ApiException("REGISTRATION_CLOSED", "x", 403).userMessage())
        assertEquals("登录状态已失效，请重新登录", ApiException("UNAUTHORIZED", "x", 401).userMessage())
        assertTrue(ApiException("INTERNAL", "", 500).userMessage().contains("500"))
    }
}

/** SharedPreferences-backed server list: fresh install is empty and survives restart. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ServerStoreTest {

    private lateinit var context: Context
    private lateinit var store: ServerStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("chatui_servers", Context.MODE_PRIVATE)
            .edit().clear().commit()
        store = ServerStore(context)
    }

    @Test
    fun freshInstallHasNoServers() {
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun savedSessionSurvivesANewStoreInstance() {
        val account = StoredAccount(id = "u_1", nickname = "alice", token = "tok_1", lastUsed = "刚刚")
        store.saveSession(
            server = null,
            baseUrl = "http://192.168.1.5:8080",
            serverName = "小明的服务器",
            account = account,
        )

        val reloaded = ServerStore(context).list()
        assertEquals(1, reloaded.size)
        val server = reloaded.single()
        assertEquals("http://192.168.1.5:8080", server.baseUrl)
        assertEquals("小明的服务器", server.name)
        assertEquals("u_1", server.activeAccountId)
        assertEquals("tok_1", server.activeAccount?.token)
        assertTrue(server.isLoggedIn)
    }

    @Test
    fun secondAccountOnSameServerBecomesActive() {
        store.saveSession(null, "http://10.0.0.2:8080", "Home", StoredAccount("u_1", "alice", "tok_1", "刚刚"))
        store.saveSession(
            server = store.list().single(),
            baseUrl = "http://10.0.0.2:8080",
            serverName = "Home",
            account = StoredAccount("u_2", "bob", "tok_2", "刚刚"),
        )

        val server = store.list().single()
        assertEquals(2, server.accounts.size)
        assertEquals("u_2", server.activeAccountId)
        assertEquals("bob", server.activeAccount?.nickname)
    }

    @Test
    fun logoutKeepsAccountButClearsToken() {
        store.saveSession(null, "http://10.0.0.9:8080", "Work", StoredAccount("u_7", "carol", "tok_7", "刚刚"))
        val server = store.list().single()
        val cleared = store.clearToken(server.id, "u_7").single()

        assertEquals(1, cleared.accounts.size)
        assertFalse(cleared.accounts.single().isLoggedIn)
        assertFalse(cleared.isLoggedIn)
    }

    @Test
    fun removingServerDeletesIt() {
        store.saveSession(null, "http://10.0.0.3:8080", "A", StoredAccount("u_1", "a", "t1", "刚刚"))
        val id = store.list().single().id
        store.remove(id)
        assertTrue(ServerStore(context).list().isEmpty())
    }

    @Test
    fun corruptPreferencesFallBackToEmpty() {
        context.getSharedPreferences("chatui_servers", Context.MODE_PRIVATE)
            .edit().putString("servers", "{not a json array").commit()
        assertTrue(ServerStore(context).list().isEmpty())
    }
}
