package com.aegis.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.aegis.chat.net.ApiException
import com.aegis.chat.ui.NightMode
import com.aegis.chat.ui.ThemeAccent
import com.aegis.chat.ui.isNightNow
import com.aegis.desktop.call.CallController
import com.aegis.desktop.call.CallDevices
import com.aegis.desktop.call.CallMedia
import com.aegis.desktop.call.CallTurn
import com.aegis.desktop.call.SessionCallTransport
import com.aegis.desktop.e2ee.E2eeAccount
import com.aegis.desktop.e2ee.MessageEncryption
import com.aegis.desktop.net.ApiClient
import com.aegis.desktop.net.EndpointParser
import com.aegis.desktop.net.MessageDto
import com.aegis.desktop.net.RoomDto
import com.aegis.desktop.net.ServerEvent
import com.aegis.desktop.net.ServerInfo
import com.aegis.desktop.net.WsClient
import com.aegis.desktop.store.AppConfig
import com.aegis.desktop.store.ConfigStore
import com.aegis.desktop.store.SavedServer
import com.aegis.desktop.ui.accentFor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/** What the window is showing right now. */
enum class AppScreen { Login, Chat }

/** One message as the UI renders it (plaintext already resolved). */
data class UiMessage(
    val dto: MessageDto,
    val text: String,
    val encryption: MessageEncryption,
    val mine: Boolean,
    val pending: Boolean = false,
    val failed: Boolean = false,
)

/**
 * Single state holder for the window: session, rooms, timeline, E2EE and the
 * WebSocket. Deliberately framework-free (Compose `mutableStateOf` only) so the
 * screens stay dumb and the same holder could later feed a mobile shell.
 */
class AppState(private val scope: CoroutineScope) {

    var config by mutableStateOf(ConfigStore.load())
        private set

    var screen by mutableStateOf(AppScreen.Login)
        private set

    var serverInfo by mutableStateOf<ServerInfo?>(null)
        private set

    /** The server/account this window is logged into, or null on the login screen. */
    var session by mutableStateOf<SavedServer?>(null)
        private set

    var rooms by mutableStateOf<List<RoomDto>>(emptyList())
        private set

    var selectedRoomId by mutableStateOf<String?>(null)
        private set

    var messages by mutableStateOf<Map<String, List<UiMessage>>>(emptyMap())
        private set

    var busy by mutableStateOf(false)
        private set

    var errorMessage by mutableStateOf<String?>(null)
        private set

    var infoMessage by mutableStateOf<String?>(null)
        private set

    var connectionState by mutableStateOf("未连接")
        private set

    var e2ee by mutableStateOf<E2eeAccount?>(null)
        private set

    /** 1:1 call controller for this session (null before login / after logout). */
    var calls by mutableStateOf<CallController?>(null)
        private set

    private var api: ApiClient? = null
    private var ws: WsClient? = null
    private var wsJob: Job? = null
    private val sendLock = Mutex()
    private val seenMessageIds = mutableStateMapOf<String, Boolean>()

    val activeAccent: ThemeAccent
        get() = accentFor(config.accent)

    /** Dark theme for this frame; the system value comes from the caller (composable). */
    fun isDark(systemDark: Boolean): Boolean = when (NightMode.valueOf(config.nightMode)) {
        NightMode.System -> systemDark
        NightMode.Off -> false
        NightMode.Scheduled -> isNightNow()
    }

    val selectedRoom: RoomDto?
        get() = rooms.firstOrNull { it.id == selectedRoomId }

    fun clearBanners() {
        errorMessage = null
        infoMessage = null
    }

    fun reportError(message: String) {
        errorMessage = message
    }

    // -- servers / auth -------------------------------------------------------

    /** `GET /server/info` for the add-server screen; null when unreachable. */
    suspend fun probeServer(rawAddress: String): ServerInfo? {
        val endpoint = EndpointParser.parse(rawAddress) ?: return null
        return runCatching { ApiClient(endpoint.baseUrl).serverInfo() }.getOrNull()
    }

    fun setAccent(accent: ThemeAccent) {
        config = config.copy(accent = accent.name)
        ConfigStore.save(config)
    }

    fun setNightMode(mode: NightMode) {
        config = config.copy(nightMode = mode.name)
        ConfigStore.save(config)
    }

    fun forgetServer(baseUrl: String) {
        config = ConfigStore.remove(config, baseUrl)
        ConfigStore.save(config)
    }

    /** Logs in (or registers) and opens the main screen. */
    fun login(rawAddress: String, nickname: String, password: String, register: Boolean) {
        scope.launch {
            busy = true
            errorMessage = null
            try {
                val endpoint = EndpointParser.parse(rawAddress)
                    ?: throw ApiException("BAD_ADDRESS", "服务器地址无效，例如 127.0.0.1:8080")
                val baseUrl = endpoint.baseUrl
                val client = ApiClient(baseUrl)
                val info = runCatching { client.serverInfo() }.getOrNull()
                serverInfo = info
                val deviceName = "Aegis 桌面版 (${System.getProperty("os.name")})"
                val deviceId = desktopDeviceId(baseUrl)
                val auth = if (register) {
                    val identity = com.aegis.desktop.crypto.IdentityKeys.generate()
                    client.register(
                        nickname = nickname.trim(),
                        password = password,
                        inviteCode = null,
                        deviceId = deviceId,
                        deviceName = deviceName,
                        publicKey = identity.publicKeyBase64,
                    ).also {
                        // Keep the freshly generated identity for this account.
                        com.aegis.desktop.e2ee.E2eeStore.saveIdentity(baseUrl, it.user.id, identity)
                    }
                } else {
                    client.login(
                        nickname = nickname.trim(),
                        password = password,
                        deviceId = deviceId,
                        deviceName = deviceName,
                    )
                }
                if (auth.token.isBlank()) throw ApiException("AUTH_FAILED", "服务器没有返回登录令牌")
                val saved = SavedServer(
                    baseUrl = baseUrl,
                    label = info?.name.orEmpty(),
                    nickname = auth.user.nickname,
                    userId = auth.user.id,
                    token = auth.token,
                )
                config = ConfigStore.upsert(config, saved)
                ConfigStore.save(config)
                session = saved
                openSession(saved, register)
            } catch (e: ApiException) {
                errorMessage = e.message ?: "登录失败"
            } catch (e: Exception) {
                errorMessage = e.message ?: "登录失败"
            } finally {
                busy = false
            }
        }
    }

    /**
     * Restores the last session on startup: token persistence is an M1
     * requirement, so a desktop restart lands straight back in the room list.
     */
    fun restoreSavedSession() {
        if (screen == AppScreen.Chat || session != null) return
        val saved = config.servers.firstOrNull { it.baseUrl == config.activeBaseUrl && it.token.isNotBlank() }
            ?: config.servers.firstOrNull { it.token.isNotBlank() }
            ?: return
        resume(saved)
    }

    /** Resumes a saved server without asking for the password again. */
    fun resume(saved: SavedServer) {
        if (saved.token.isBlank()) {
            errorMessage = "该服务器需要重新登录"
            return
        }
        scope.launch {
            busy = true
            try {
                session = saved
                openSession(saved, registerIdentityIfMissing = false)
            } catch (e: Exception) {
                errorMessage = e.message ?: "恢复会话失败"
                session = null
            } finally {
                busy = false
            }
        }
    }

    fun logout() {
        calls?.release()
        calls = null
        wsJob?.cancel()
        ws?.close()
        ws = null
        api = null
        e2ee = null
        session = null
        rooms = emptyList()
        messages = emptyMap()
        selectedRoomId = null
        screen = AppScreen.Login
        connectionState = "未连接"
    }

    private suspend fun openSession(saved: SavedServer, registerIdentityIfMissing: Boolean) {
        val client = ApiClient(saved.baseUrl, tokenProvider = { session?.token })
        api = client
        val account = E2eeAccount(client, saved.baseUrl, saved.userId)
        if (registerIdentityIfMissing) {
            // A new account gets its identity here; an existing account uses the
            // keyset already on disk (register saved it, login loads it).
            account.createIdentityIfMissing()
        }
        e2ee = account
        serverInfo = serverInfo ?: runCatching { client.serverInfo() }.getOrNull()
        val loaded = client.rooms()
        rooms = loaded
        screen = AppScreen.Chat
        // Prefer the conversation this window had open last time.
        val remembered = loaded.firstOrNull { it.id == config.lastRoomId }
        selectedRoomId = remembered?.id ?: loaded.firstOrNull()?.id
        startWebSocket(saved)
        calls?.release()
        calls = CallController(
            transport = SessionCallTransport(
                myUserId = saved.userId,
                connected = { ws?.isOpen() == true },
                sender = { frame -> ws?.send(frame) == true },
            ),
            scope = scope,
            peerName = { userId ->
                rooms.asSequence()
                    .flatMap { it.members.asSequence() }
                    .firstOrNull { it.id == userId }?.nickname
                    ?: userId
            },
            onNotice = { infoMessage = it },
            turn = CallTurn.fromEnvironment(),
        )
        loaded.firstOrNull()?.let { selectRoom(it.id) }
    }

    private fun startWebSocket(saved: SavedServer) {
        wsJob?.cancel()
        val client = WsClient(saved.baseUrl) { session?.token }
        ws = client
        connectionState = "连接中…"
        wsJob = scope.launch {
            client.events().collectLatest { event ->
                when (event) {
                    is ServerEvent.Connected -> connectionState = if (event.reconnected) "已重连" else "已连接"
                    is ServerEvent.Disconnected -> {
                        connectionState = "连接断开：${event.reason.orEmpty()}"
                        calls?.onSignalingLost()
                    }
                    is ServerEvent.Error -> connectionState = "连接错误：${event.message}"
                    is ServerEvent.Message -> onIncoming(event.message)
                    is ServerEvent.Read -> Unit
                    is ServerEvent.Presence -> Unit
                    is ServerEvent.Members -> Unit
                    is ServerEvent.Deleted -> removeMessage(event.messageId)
                    is ServerEvent.Edited -> onEdited(event.message)
                    is ServerEvent.Call -> calls?.handleServerEvent(event)
                    is ServerEvent.CallUnavailable -> calls?.handleServerEvent(event)
                    is ServerEvent.Pinned, is ServerEvent.RoomDeleted -> Unit
                }
            }
        }
    }

    // -- calls ----------------------------------------------------------------

    /**
     * Starts a 1:1 call with the other member of a DM. The native library load
     * (~1s on first call) runs off the UI thread; a missing camera is handled by
     * the controller as a downgrade to voice.
     */
    fun startCall(room: RoomDto, media: CallMedia) {
        val controller = calls
        if (controller == null) {
            infoMessage = "连接尚未就绪，暂时无法通话"
            return
        }
        val peer = room.otherMember(session?.userId.orEmpty())
        if (peer == null) {
            infoMessage = "只能在私聊中发起 1:1 通话"
            return
        }
        if (!room.isDm) {
            infoMessage = "目前只支持 1:1 私聊通话"
            return
        }
        scope.launch {
            val available = withContext(Dispatchers.IO) { CallDevices.nativeAvailable() }
            if (!available) {
                infoMessage = "当前系统无法加载 WebRTC 原生库，通话不可用"
                return@launch
            }
            controller.startOutgoing(peer.id, peer.nickname, media)
        }
    }

    // -- rooms / messages -----------------------------------------------------

    fun selectRoom(roomId: String) {
        selectedRoomId = roomId
        if (config.lastRoomId != roomId) {
            config = config.copy(lastRoomId = roomId)
            ConfigStore.save(config)
        }
        scope.launch {
            val room = rooms.firstOrNull { it.id == roomId } ?: return@launch
            e2ee?.let { account ->
                runCatching { account.ensureRoom(room) }
            }
            if (messages[roomId].isNullOrEmpty()) {
                runCatching { loadHistory(room) }
                    .onFailure { errorMessage = it.message ?: "加载消息失败" }
            }
            markRead(roomId)
        }
    }

    private suspend fun loadHistory(room: RoomDto) {
        val client = api ?: return
        val page = client.messages(room.id, afterSeq = 0L, limit = 100)
        val account = e2ee
        val decoded = page.messages.map { dto ->
            val result = account?.decryptMessage(room, dto)
            UiMessage(
                dto = dto,
                text = when {
                    result == null -> dto.text
                    result.state == MessageEncryption.Encrypted -> result.text
                    result.state == MessageEncryption.LegacyPlaintext -> dto.text.ifBlank { "（加密附件消息）" }
                    else -> E2eeAccount.failureText(result.state).orEmpty()
                },
                encryption = result?.state ?: MessageEncryption.LegacyPlaintext,
                mine = dto.senderId == session?.userId,
            )
        }
        messages = messages + (room.id to decoded.sortedBy { it.dto.seq })
        decoded.forEach { seenMessageIds[it.dto.id] = true }
    }

    fun sendMessage(roomId: String, text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val client = api ?: return
        val room = rooms.firstOrNull { it.id == roomId } ?: return
        scope.launch {
            sendLock.withLock {
                try {
                    val account = e2ee
                    val encrypted = account?.encryptText(roomId, trimmed)
                    val clientMsgId = UUID.randomUUID().toString()
                    val dto = client.sendMessage(
                        roomId = roomId,
                        text = encrypted?.wire ?: trimmed,
                        clientMsgId = clientMsgId,
                        enc = encrypted?.toEnc(),
                    )
                    onIncoming(dto)
                    markRead(roomId)
                } catch (e: Exception) {
                    errorMessage = e.message ?: "发送失败"
                }
            }
        }
    }

    private suspend fun onIncoming(dto: MessageDto) {
        if (seenMessageIds[dto.id] == true) return
        seenMessageIds[dto.id] = true
        val room = rooms.firstOrNull { it.id == dto.roomId }
        val account = e2ee
        val result = if (room != null && account != null) {
            runCatching { account.decryptMessage(room, dto) }.getOrNull()
        } else {
            null
        }
        val ui = UiMessage(
            dto = dto,
            text = when {
                result == null -> dto.text
                result.state == MessageEncryption.Encrypted -> result.text
                result.state == MessageEncryption.LegacyPlaintext -> dto.text
                else -> E2eeAccount.failureText(result.state).orEmpty()
            },
            encryption = result?.state ?: MessageEncryption.LegacyPlaintext,
            mine = dto.senderId == session?.userId,
        )
        val existing = messages[dto.roomId].orEmpty().filterNot { it.dto.id == dto.id }
        messages = messages + (dto.roomId to (existing + ui).sortedBy { it.dto.seq })
        if (dto.roomId == selectedRoomId) markRead(dto.roomId)
    }

    private fun onEdited(dto: MessageDto) {
        val list = messages[dto.roomId] ?: return
        messages = messages + (dto.roomId to list.map {
            if (it.dto.id == dto.id) it.copy(dto = dto, text = dto.text) else it
        })
    }

    private fun removeMessage(messageId: String) {
        messages = messages.mapValues { (_, list) -> list.filterNot { it.dto.id == messageId } }
    }

    private fun markRead(roomId: String) {
        val last = messages[roomId]?.lastOrNull()?.dto?.seq ?: return
        ws?.sendRead(roomId, last)
        scope.launch { runCatching { api?.markRead(roomId, last) } }
    }

    /** Re-reads the room list (called after the window opens and after a reconnect). */
    fun refreshRooms() {
        scope.launch {
            val client = api ?: return@launch
            runCatching { client.rooms() }
                .onSuccess { rooms = it }
                .onFailure { errorMessage = it.message ?: "刷新会话失败" }
        }
    }

    private fun desktopDeviceId(baseUrl: String): String =
        "desktop-" + ConfigStore.namespace(baseUrl, System.getProperty("user.name").orEmpty()).takeLast(16)
}
