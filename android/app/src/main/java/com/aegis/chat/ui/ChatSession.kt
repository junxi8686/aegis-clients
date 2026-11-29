package com.aegis.chat.ui

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.aegis.chat.data.CachedMessage
import com.aegis.chat.data.ChatCache
import com.aegis.chat.data.ChatTimeline
import com.aegis.chat.data.DataSaver
import com.aegis.chat.data.DraftStore
import com.aegis.chat.data.Message
import com.aegis.chat.data.MessageCatchUp
import com.aegis.chat.data.MessageStatus
import com.aegis.chat.data.MemoryOutboxStorage
import com.aegis.chat.data.OutboxAlerts
import com.aegis.chat.data.OutboxEntry
import com.aegis.chat.data.OutboxPolicy
import com.aegis.chat.data.OutboxState
import com.aegis.chat.data.OutboxStore
import com.aegis.chat.data.ReadTracker
import com.aegis.chat.data.RealtimeHub
import com.aegis.chat.data.RefreshBackoff
import com.aegis.chat.data.SecretRoomRegistry
import com.aegis.chat.data.SeqCursorStore
import com.aegis.chat.data.SyncProgress
import com.aegis.chat.data.cardOutboxEntry
import com.aegis.chat.data.sendCardEntry
import com.aegis.chat.e2ee.DecryptedMessage
import com.aegis.chat.e2ee.E2eeAccount
import com.aegis.chat.e2ee.IdentityBootstrapResult
import com.aegis.chat.e2ee.IdentityState
import com.aegis.chat.e2ee.KeyGapRow
import com.aegis.chat.e2ee.KeyHealthSweep
import com.aegis.chat.e2ee.KeyRequestThrottle
import com.aegis.chat.e2ee.KeySweepReason
import com.aegis.chat.e2ee.KeySweepReport
import com.aegis.chat.e2ee.MessageEncryption
import com.aegis.chat.e2ee.RoomEncryption
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.log.AppLog
import com.aegis.chat.net.ApiClient
import com.aegis.chat.net.ApiException
import com.aegis.chat.net.AttachmentEnc
import com.aegis.chat.net.DeviceReadDto
import com.aegis.chat.net.DraftDto
import com.aegis.chat.net.FriendDto
import com.aegis.chat.net.FriendRequestDto
import com.aegis.chat.net.InviteLinkDto
import com.aegis.chat.net.JoinPreviewDto
import com.aegis.chat.net.JoinRequestDto
import com.aegis.chat.net.JoinResultDto
import com.aegis.chat.net.MessageDto
import com.aegis.chat.net.MessageEnc
import com.aegis.chat.net.MessagesPage
import com.aegis.chat.net.RoomDto
import com.aegis.chat.net.RoomInviteDto
import com.aegis.chat.net.RoomMember
import com.aegis.chat.net.RoomPermissions
import com.aegis.chat.net.RoomSearchDto
import com.aegis.chat.net.ServerOwnerDto
import com.aegis.chat.net.ServerEvent
import com.aegis.chat.net.StoredAccount
import com.aegis.chat.net.WsClient
import com.aegis.chat.net.userMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

/** A downloaded+decrypted attachment, ready to be saved/opened by the host. */
data class DownloadedAttachment(
    val bytes: ByteArray,
    val name: String,
    val mime: String,
)

/**
 * Why the client is telling the user about encryption *at all*.
 *
 * Encryption is silent in normal use: nothing is printed in the chat header, on
 * the bubbles, on the call screens or in notifications. Only a real failure
 * raises one of these, and the host shows each kind at most once per session.
 */
enum class E2eeProblemKind {
    /** `E2EE_UNAVAILABLE`: an attachment/message could not be sealed. */
    CannotEncrypt,

    /** A payload or attachment could not be opened (key missing or tampered). */
    CannotDecrypt,

    /** The pinned server certificate did not verify (`CERT_PIN_MISMATCH`). */
    Certificate,

    /** This device has no identity key for the account (nothing can be sealed). */
    MissingKey,
}

/**
 * One user-facing encryption problem. [message] is the client's own wording
 * (never rewritten to hide the cause); [retryable] drives the dialog's single
 * secondary action.
 */
data class E2eeProblem(
    val kind: E2eeProblemKind,
    val message: String,
    val retryable: Boolean = false,
)

/**
 * 一条“该写进输入框”的草稿（0.1.5 多设备草稿同步）。
 *
 * 由 [ChatSession.draftSnapshot] 发布：打开会话时从服务端/本机恢复的草稿，
 * 或另一台设备经 WS 推来的草稿。宿主（MainActivity）按 [seq] 判断是不是新的一条，
 * 再按“输入框为空或未改动”决定要不要覆盖用户正在打的字。
 */
data class DraftSnapshot(
    val seq: Long,
    val roomId: String,
    val text: String,
    val updatedAtMillis: Long,
    /** true = 另一台设备推来的；false = 打开会话时恢复的。 */
    val fromOtherDevice: Boolean,
)

/**
 * Live state for one logged-in account on one server: rooms, the open room's
 * message timeline, pinned messages, receipts, presence, mute flags, friends
 * and the WebSocket subscription.
 *
 * Everything is rendered from a local SQLite cache first ([cache]) and then
 * synced incrementally from `lastSeq`; the class owns no Android `Context`.
 * The host composable calls the suspend functions from its own scope and
 * collects [listen] in a `LaunchedEffect`. The only coroutines it starts itself
 * are the outbox pump and the debounced draft upload (0.1.5), both on
 * main-confined internal scopes.
 */
class ChatSession(
    private val baseUrl: String,
    private val actor: StoredAccount,
    private val api: ApiClient = ApiClient(baseUrl, tokenProvider = { actor.token }),
    /**
     * 0.1.10：低带宽模式下连接带 `?coalesce=1`（服务端把 200ms/1s/500ms 窗口内的
     * 同类事件合并成一帧）。服务器开了低带宽模式后即使不带参数也会强制合并，
     * 所以 [com.aegis.chat.net.WsClient.parseEvents] 两种形态都认。
     */
    private val ws: WsClient = WsClient(baseUrl, coalesce = DataSaver.lowBandwidth) { actor.token },
    /**
     * Client-side E2EE for this account, or null for a plaintext-only session
     * (old backend / no identity on this device). When present, outgoing text is
     * sealed and incoming payloads are opened transparently.
     */
    private val e2ee: E2eeAccount? = null,
    /** Offline cache for this (server, account); null keeps everything in memory. */
    private val cache: ChatCache? = null,
    /**
     * 0.1.5 多设备：本机的设备 id（`ServerStore.deviceId()`）。
     *
     * 已读上报带它，服务端按设备记账再折叠成用户级；WS `read` 帧里的 deviceId
     * 也拿它比对，用来区分“本机自己的回执”和“同账号另一台设备读的”。
     */
    private val deviceId: String? = null,
    /**
     * 0.1.5 草稿的本机副本（断网/进程被杀后的回落）；null = 只用服务端。
     * 会话列表不读它，草稿只在输入框里恢复。
     */
    private val draftStore: DraftStore? = null,
) {
    val myId: String get() = actor.id

    // -- 上线补洞（页/跳号/进度只有一处实现：data/MessageCatchUp + SeqGap） -----

    /**
     * 补洞游标的服务器作用域。
     *
     * 有离线缓存时用缓存那一个（与 15 分钟兜底 [com.aegis.chat.data.BackgroundPoller]
     * 的 `server|account|room` 键完全一致，同一条消息不会被两套游标各下一遍）；
     * 没有缓存（预览/测试）时退回规范化后的 [baseUrl]——同一个服务器地址稳定。
     */
    private val cursorScope: String = cache?.serverScope ?: baseUrl.trim().trimEnd('/')

    /** 补洞游标；没有缓存时只在内存里记，不写盘。 */
    private val seqCursorStore: SeqCursorStore =
        cache?.seqCursorStore() ?: SeqCursorStore.inMemory()

    /** 唯一的补洞实现：会话不再自己写「这一页不满/为空就停」的循环。 */
    private val catchUpEngine = MessageCatchUp(api, seqCursorStore, cursorScope, actor.id)

    /** Current nickname (changes after `PATCH /users/me`). */
    var myNickname by mutableStateOf(actor.nickname)
        private set

    // -- Room list ------------------------------------------------------------

    var rooms by mutableStateOf<List<RoomDto>>(emptyList())
        private set
    var roomsLoading by mutableStateOf(false)
        private set
    var roomsError by mutableStateOf<String?>(null)
        private set

    /** False until the first room list is available (cache or `GET /rooms`). */
    var roomsLoadedOnce by mutableStateOf(false)
        private set

    /** Last real message per room, used for the home list preview. */
    var previews by mutableStateOf<Map<String, Message>>(emptyMap())
        private set

    /** Unread counters kept locally (read cursors are persisted). */
    var unread by mutableStateOf<Map<String, Int>>(emptyMap())
        private set

    /** Rooms muted on this device (persisted in the cache). */
    var mutedRoomIds by mutableStateOf<Set<String>>(emptySet())
        private set

    /** Local read cursor per room (persisted, also reported to the server). */
    var lastReadSeq by mutableStateOf<Map<String, Long>>(emptyMap())
        private set

    /** Other members' read cursors per room (for the ✓✓ ticks). */
    var readsByRoom by mutableStateOf<Map<String, Map<String, Long>>>(emptyMap())
        private set

    /**
     * 0.1.5 多设备已读**明细**：roomId → userId → deviceId → 那台设备读到哪。
     *
     * 只用于“这台设备读到哪”的展示与折叠过程，**不参与** ✓✓ / 未读计算：
     * 用户级位置始终看 [readsByRoom]（服务端折叠后的 `lastSeq`）。旧后端不下发明细
     * 时这里为空，界面与行为完全不变。
     */
    var readDevicesByRoom by mutableStateOf<Map<String, Map<String, Map<String, DeviceReadDto>>>>(
        emptyMap(),
    )
        private set

    /**
     * 最近一条要写进输入框的草稿（打开会话时恢复的，或另一台设备经 WS 推来的）。
     *
     * 宿主用 [DraftSnapshot.seq] 判断“新的一条”，并只在输入框为空或用户没改过时
     * 才覆盖；会话列表**从不**读取它，列表预览只显示最后一条消息。
     */
    var draftSnapshot by mutableStateOf<DraftSnapshot?>(null)
        private set

    /** Ids of members currently online (backend presence / WS events). */
    var onlineUsers by mutableStateOf<Set<String>>(emptySet())
        private set

    // -- Open room ------------------------------------------------------------

    var activeRoom by mutableStateOf<RoomDto?>(null)
        private set
    var messages by mutableStateOf<List<Message>>(emptyList())
        private set
    var pinned by mutableStateOf<List<Message>>(emptyList())
        private set
    var historyLoading by mutableStateOf(false)
        private set
    var historyError by mutableStateOf<String?>(null)
        private set

    /**
     * 最近一次**真正加载成功**的会话 id（成功 = 请求回来了，哪怕这一页是空的）。
     *
     * 为什么要它：宿主以前把「`activeRoom` 已经是这个会话」当成「这个会话已经打开了」，
     * 于是第一次点击被丢掉（或失败/被顶掉）以后，再点同一行**什么都不做**，用户
     * 只能先切到别的会话再切回来（真机反馈的「切两次才有」）。有了这个字段，
     * [needsLoad] 能如实回答「这一间还没加载好」，宿主就能把重复点击变成重试。
     */
    var loadedRoomId by mutableStateOf<String?>(null)
        private set

    /** True when opening the room stopped paging at [MAX_AUTO_PAGES]. */
    var canLoadMoreHistory by mutableStateOf(false)
        private set

    /** Whether the currently open room can be encrypted/decrypted on this device. */
    var roomEncryption by mutableStateOf(RoomEncryption.Unavailable)
        private set

    /** True when this account has an E2EE identity on this device. */
    val e2eeAvailable: Boolean get() = e2ee?.hasIdentity == true

    /** True when outgoing text/attachments for a keyed room can be sealed. */
    val encryptionEnabled: Boolean get() = e2ee != null && e2eeAvailable

    /**
     * Why nothing can be sealed on this device, or null when encryption works.
     * Shown in 设置 → 隐私与安全 → 端到端加密, not in the chat itself.
     */
    val encryptionUnavailableReason: String?
        get() = when {
            e2ee == null -> "这个会话以明文模式连接，客户端加密未启用"
            !e2eeAvailable -> "本设备没有此账号的身份密钥（仅能读未加密的旧消息）"
            // 0.1.12：本机有身份密钥但服务端账号上还是旧公钥 → 如实说明，
            // 而不是笼统说“未就绪”（用户分不清是缺密钥还是只差同步）。
            e2ee?.lastBootstrapResult()?.state == IdentityState.LocalOnly ->
                "本机已有身份密钥，但服务端账号上仍是旧公钥（服务端还没有“更新公钥”接口）；" +
                    "由本机创建/接管的私密聊天可以正常收发"
            else -> null
        }

    /** True when this device holds a room key for [roomId] (rotation needs one). */
    fun roomKeyPresent(roomId: String): Boolean = e2ee?.roomEncryption(roomId) == RoomEncryption.Active

    /**
     * True when [roomId] has ever carried end-to-end encrypted content, judged
     * from what the client can observe (never guessed by the UI):
     *  - this device holds at least one epoch key for the room, or
     *  - the loaded timeline / preview / offline cache contains sealed rows
     *    (text `enc` metadata or an encrypted attachment blob).
     *
     * Used by [send]: such a room may not silently fall back to plaintext.
     */
    fun roomHasE2eeHistory(roomId: String): Boolean {
        if (e2ee?.knownEpochs(roomId).orEmpty().isNotEmpty()) return true
        if (previews[roomId]?.encrypted == true) return true
        if (roomId == activeRoom?.id &&
            (serverMessages + pendingRows(roomId)).any { it.encrypted || it.attachmentEnc != null }
        ) {
            return true
        }
        return cache?.loadMessages(roomId)?.any { it.encrypted || it.attachmentEnc != null } == true
    }

    // -- 私密聊天（Telegram 式 Secret Chat，房间 encryption == "e2ee"）----------

    /** `rooms` 里所有私密聊天的 id（会话列表的小锁、聊天页的私密行为都用它）。 */
    private fun secretRoomIdSet(): Set<String> =
        rooms.asSequence().filter { E2eeAccount.isE2eeRoom(it) }.map { it.id }.toSet()

    /**
     * [roomId] 是不是私密聊天。
     *
     * 以服务器下发的 `room.encryption` 为准；房间列表还没拉下来时退回
     * [SecretChatHub] 里上一次发布的结果（同一进程内不会闪回普通聊天的行为）。
     */
    fun isSecretRoom(roomId: String?): Boolean {
        if (roomId.isNullOrBlank()) return false
        rooms.firstOrNull { it.id == roomId }?.let { return E2eeAccount.isE2eeRoom(it) }
        activeRoom?.takeIf { it.id == roomId }?.let { return E2eeAccount.isE2eeRoom(it) }
        return SecretChatHub.isSecretRoom(roomId)
    }

    /** 打开中的房间是不是私密聊天。 */
    val activeRoomIsSecret: Boolean get() = isSecretRoom(activeRoom?.id)

    /**
     * 这条消息必须端到端加密发出吗？
     *
     *  - 私密聊天（`encryption:"e2ee"`）：必须，缺钥匙就拒绝发送；
     *  - 老后端（没有 `encryption` 字段）且本机确实有该房间的密钥/密文历史：仍然加密，
     *    避免把历史加密房间静默降级成明文；
     *  - 其余（普通频道/群/私聊）：**不加密**，直接发 `text`——服务器保管密钥，
     *    换设备登录就能读到全部历史。
     */
    fun roomNeedsEncryption(room: RoomDto?): Boolean {
        if (room == null) return false
        if (E2eeAccount.isE2eeRoom(room)) return true
        if (E2eeAccount.isLegacyE2eeRoom(room)) return roomHasE2eeHistory(room.id)
        return false
    }

    /**
     * 私密聊天在这台设备上缺钥匙（聊天页显示「这台设备没有此私密聊天的密钥」+ 申请补发）。
     * 普通聊天永远是 false。
     *
     * 只看房间级状态：本机手里连一个 epoch 密钥都没有 → 整段历史都读不到，才值得
     * 提示补发。个别历史消息解不开（旧设备留下的）不弹这条，气泡自己显示原因。
     */
    val activeSecretKeyMissing: Boolean
        get() = activeRoomIsSecret && roomEncryption != RoomEncryption.Active

    /** 私密聊天里同一 epoch 的补发申请节流（每小时最多 2 次，与自愈扫描共用额度）。 */
    private val keyRequestThrottle = KeyRequestThrottle()

    /**
     * 私密聊天缺钥匙时的「申请补发」：
     *  1. 先在本地把该房间的**所有** epoch 密钥重新同步一次（最常见的情况是对方补发过）；
     *  2. 仍然缺 → 通过 WebSocket 向对方设备广播 `key_request`（服务端转发、不落库），
     *     对方客户端收到后会用当前 epoch 重新包裹给这台设备；
     *  3. 同房间同 epoch 每小时最多 2 次（[KeyRequestThrottle]，和自动自愈共用额度），
     *     避免把对端刷屏。
     */
    suspend fun requestSecretKeyResend(): ApiException? {
        val room = activeRoom ?: return ApiException("NO_ROOM", "当前不在任何私密聊天")
        if (!isSecretRoom(room.id)) return ApiException("NOT_E2EE", "只有私密聊天需要补发密钥")
        val crypto = e2ee ?: return ApiException("E2EE_UNAVAILABLE", "本会话没有加密身份，无法接收密钥")
        val state = try {
            crypto.resyncRoom(room)
        } catch (e: Exception) {
            RoomEncryption.Unavailable
        }
        if (state == RoomEncryption.Active) {
            roomEncryption = state
            reloadTimelineForKeys()
            // 补发成功 → 这个房间不该再判成“新设备”，让自愈按真实情况重新评估一次。
            requestKeyHealthSweep(KeySweepReason.Manual, force = true)
            return null
        }
        roomEncryption = RoomEncryption.Unavailable
        val bucket = crypto.serverCurrentEpoch(room.id)
        if (!keyRequestThrottle.tryAcquire(room.id, bucket)) {
            return ApiException("TOO_MANY_REQUESTS", "刚刚已经申请过了，请等对方上线后再试")
        }
        val frame = JSONObject()
            .put("t", "key_request")
            .put("roomId", room.id)
            .put("epoch", bucket)
        val sent = runCatching { ws.send(frame) }.getOrDefault(false)
        AppLog.ws("key_request room=${room.id} epoch=$bucket sent=$sent")
        return if (sent) {
            null
        } else {
            ApiException("OFFLINE", "对方不在线：申请已记下，下次连上服务器会自动重试")
        }
    }

    /**
     * 单条「读不到」的消息点一下重试（用户要求：缺密钥只做单条占位，不弹窗）。
     *
     * 顺序：
     *  1. 向服务器重新领这个房间**全部 epoch** 的包裹密钥（`syncCurrentEpoch`）；
     *  2. 拿到了 → 整段重拉并替换占位，返回 null；
     *  3. 没拿到 → 返回一句明确的、非阻塞的原因（不弹对话框，气泡自己显示）。
     *
     * @return null = 现在能读了；否则给界面 toast 用的原因。
     */
    suspend fun retryLockedMessage(messageId: String): ApiException? {
        if (!isSecretRoom(activeRoom?.id)) {
            return ApiException("NOT_E2EE", "只有私密聊天需要领取密钥")
        }
        val room = activeRoom ?: return ApiException("NO_ROOM", "当前不在任何会话")
        val crypto = e2ee ?: return ApiException(
            "E2EE_UNAVAILABLE",
            "这个会话没有加密身份，读不了加密内容",
        )
        val alreadyKnown = (serverMessages + pendingRows()).any { it.id == messageId }
        // 领：服务器可能刚刚把这台设备的包裹密钥补发过来。
        val adopted = runCatching { crypto.syncCurrentEpoch(room) }.getOrDefault(false)
        val active = crypto.roomEncryption(room.id) == RoomEncryption.Active
        if (active) {
            roomEncryption = RoomEncryption.Active
            if (adopted || serverMessages.any { it.isLockedCipherRow() }) reloadTimelineForKeys()
            return null
        }
        roomEncryption = RoomEncryption.Unavailable
        if (!alreadyKnown) return ApiException("NOT_FOUND", "这条消息已经不在这个会话里了")
        return ApiException(
            "E2EE_KEY_PENDING",
            "服务端还没把这台设备的密钥发过来：等对方设备在线后会自动补发，稍后再点一次",
        )
    }

    /**
     * 按 messageId 真正把一条消息取到手（「跳到原消息 / 查看信息」用）。
     *
     * 用户反馈"有时能加载出消息、有时加载不出来"：以前聊天页只在**已经加载的
     * 列表**里 indexOf，找不到就提示"原消息已被删除"——其实只是那一页还没翻到。
     *
     * 这里按顺序找，找到就并进时间线（界面的滚动逻辑只认时间线）：
     *  1. 内存时间线（含待发队列）；
     *  2. 离线缓存（断网也能跳）；
     *  3. 服务端：没有 `GET /messages/:id`，从 seq 0 逐页翻，有上限。
     *
     * @return (true, null) = 现在能滚到它；(false, 文案) = 明确原因，不留空屏。
     */
    suspend fun resolveMessageById(roomId: String, messageId: String): Pair<Boolean, String?> {
        if (roomId.isBlank() || messageId.isBlank()) {
            return false to "这条消息没有可用的定位信息"
        }
        if (activeRoom?.id == roomId &&
            (serverMessages + pendingRows(roomId)).any { it.id == messageId }
        ) {
            return true to null
        }
        // 1) 本地缓存：离线/刚打开房间时最先命中。
        val cached = cache?.loadMessages(roomId)?.firstOrNull { it.id == messageId }
        if (cached != null) {
            mergeResolvedRow(roomId, cached.toUi())
            return true to null
        }
        // 2) 服务端逐页找（服务端没有单条消息接口）。
        var cursor = 0L
        var pages = 0
        try {
            while (pages < MAX_RESOLVE_PAGES) {
                val page = api.messages(roomId, afterSeq = cursor, limit = RESOLVE_PAGE_LIMIT)
                if (page.messages.isEmpty()) break
                val hit = page.messages.firstOrNull { it.id == messageId }
                if (hit != null) {
                    if (activeRoom?.id == roomId) {
                        mergeIncoming(page.messages)
                    } else {
                        cache?.saveMessages(page.messages.map { it.toUi().toCached() })
                    }
                    mergeResolvedRow(roomId, hit.toUi())
                    return true to null
                }
                val newest = page.messages.maxOfOrNull { it.seq } ?: 0L
                val next = maxOf(cursor, page.lastSeq, newest)
                if (next <= cursor) break
                cursor = next
                pages += 1
                if (page.messages.size < RESOLVE_PAGE_LIMIT) break
            }
        } catch (e: ApiException) {
            return false to "加载这条消息失败：${e.userMessage()}"
        }
        return false to "这条消息不在服务器历史里（可能已被删除）"
    }

    /** 把按 id 找到的那一行插进当前时间线（只对打开中的房间），好让界面滚过去。 */
    private fun mergeResolvedRow(roomId: String, row: Message) {
        if (roomId != activeRoom?.id) return
        if ((serverMessages + pendingRows(roomId)).any { it.id == row.id }) return
        if (row.seq <= 0) return
        serverMessages.add(row)
        serverMessages.sortBy { it.seq }
        publish()
    }

    /**
     * 私密聊天建好后立刻把本机的 epoch 密钥发布出去（创建者才需要 bootstrap），
     * 并重新拉一遍时间线，这样会话一进去就是可读的。
     */
    private suspend fun reloadTimelineForKeys() {
        val room = activeRoom ?: return
        if (isSecretRoom(room.id) && serverMessages.any { it.isLockedCipherRow() }) {
            // 本机刚拿到（或补领到）房间密钥：缓存/内存里那些"读不到"的占位必须
            // 从 seq 0 重新拉一遍才能替换成正文。增量游标在这里没用。
            clearTimeline("c555:555")
            messages = emptyList()
            historyCursor = 0L
            publish()
        }
        loadHistory(auto = true)
        pinnedById.clear()
        loadPinned(room.id)
        publish()
    }

    /** 一条气泡是不是"本机没有密钥所以读不到"的占位（拿到钥匙后要重拉）。 */
    private fun Message.isLockedCipherRow(): Boolean =
        decryptionPending ||
            text == E2eeAccount.SECRET_MESSAGE_LOCKED_TEXT ||
            text == E2eeAccount.HISTORY_CIPHER_TEXT

    /** One-line E2EE status for the settings screen (empty when no session). */
    fun e2eeStatusLabel(keystoreBacked: Boolean = true): String =
        e2ee?.encryptionStatusLabel(keystoreBacked) ?: "E2EE 未启用（明文模式）"

    // -- 身份密钥自举（0.1.12） -------------------------------------------------

    /**
     * 本进程是否已经自举过身份密钥（成功发布过就只跑一次）。
     *
     * 0.1.11 的用户日志：`KEY_HEALTH reason=foreground ... skipped=no-identity`，
     * 整份日志里没有任何一次 `GET /rooms/:id/keys` —— 因为 [E2eeAccount.ensureRoom]
     * 第一行就是 `identity ?: return Unavailable`。身份密钥只在**注册**时生成，
     * 登录进来的设备永远是“没有身份”，私密聊天整条链路直接不存在。
     */
    private var identityBootstrapTried = false

    /** 上一次自举的结果（设置页/诊断显示用）。 */
    val identityBootstrap: IdentityBootstrapResult? get() = e2ee?.lastBootstrapResult()

    /** 本机有没有可用于私密聊天的身份密钥（界面据此决定给哪个按钮）。 */
    val hasLocalIdentity: Boolean get() = e2eeAvailable

    /**
     * 确保本机有可用于私密聊天的身份密钥，并自动把已经存在的私密聊天的房间密钥
     * 领回来。**幂等**，宿主/界面任何地方都可以直接调。
     *
     * 触发点：登录成功（`refreshRooms` 第一次成功）、首次进入私密聊天、首次发送前、
     * 以及设置页/私密聊天提示条上的「在本设备新建密钥」按钮。
     *
     * @param reloadActiveRoom 领到钥匙后要不要把打开中的房间整段重拉（默认要）。
     * @return null = 现在可以做端到端加密；否则是一句可展示的原因。
     */
    suspend fun ensureEncryptionReady(reloadActiveRoom: Boolean = true): ApiException? {
        val crypto = e2ee
            ?: return ApiException("E2EE_UNAVAILABLE", "这个会话以明文模式连接，客户端加密未启用")
        val boot = try {
            crypto.bootstrapIdentity()
        } catch (e: Exception) {
            AppLog.exception("identity bootstrap", e)
            return ApiException("E2EE_UNAVAILABLE", "生成身份密钥失败：${e.message ?: "未知错误"}")
        }
        identityBootstrapTried = true
        AppLog.event(
            "E2EE",
            "identity state=${boot.state} created=${boot.created} " +
                "publish=${boot.publishAttempted} accepted=${boot.serverAcceptedPublish}" +
                (boot.error?.let { " err=$it" } ?: ""),
        )
        publishSecretChatState()
        if (!boot.usable) {
            return ApiException("E2EE_UNAVAILABLE", "本设备仍然没有可用的身份密钥")
        }

        // 身份就绪 → 立刻把每个私密聊天的房间密钥领一遍（不等用户点）。
        // 打开中的房间优先，其余房间按顺序补，失败静默。
        val secretRooms = rooms.filter { E2eeAccount.isE2eeRoom(it) }
        val active = activeRoom?.takeIf { E2eeAccount.isE2eeRoom(it) }
        val ordered = listOfNotNull(active) + secretRooms.filter { it.id != active?.id }
        for (room in ordered) {
            val state = try {
                crypto.ensureRoom(room)
            } catch (e: Exception) {
                RoomEncryption.Unavailable
            }
            if (room.id == active?.id) {
                roomEncryption = state
                if (state == RoomEncryption.Active) {
                    if (reloadActiveRoom && serverMessages.any { it.isLockedCipherRow() }) {
                        reloadTimelineForKeys()
                    }
                }
            }
            AppLog.event("E2EE", "room ${room.id} keys=${if (state == RoomEncryption.Active) "ok" else "missing"}")
        }
        publishSecretChatState()
        requestKeyHealthSweep(KeySweepReason.Manual, force = true)
        if (active != null && E2eeAccount.isE2eeRoom(active) &&
            roomEncryption != RoomEncryption.Active
        ) {
            val creator = active.creatorId.isNotBlank() && active.creatorId == myId
            return ApiException(
                "E2EE_UNAVAILABLE",
                if (creator) {
                    "房间密钥还没建起来：再点一次下面的按钮重试"
                } else {
                    "这台设备还没有这个私密聊天的密钥：点「申请补发密钥」让对方设备补一份"
                },
            )
        }
        return null
    }

    /**
     * 静默自举：登录后 / 打开私密聊天时自动跑，不弹任何东西。
     *
     * 本进程只自动跑一次（失败也记下来），避免每次刷新都生成/上传一轮；
     * 用户点按钮走 [ensureEncryptionReady]（force）。
     */
    private fun autoBootstrapIdentity() {
        if (identityBootstrapTried) return
        val crypto = e2ee ?: return
        if (crypto.hasIdentity) {
            // 已有身份：只要把房间密钥领一次就行，不发网络请求去“发布公钥”。
            identityBootstrapTried = true
            return
        }
        identityBootstrapTried = true
        keySweepScope.launch {
            runCatching { ensureEncryptionReady() }
                .onFailure { AppLog.exception("auto identity bootstrap", it) }
        }
    }

    /**
     * 「关闭私密聊天」（本机侧）：删掉这台设备上该房间的全部 epoch 密钥，
     * 之后这个房间的历史密文在这台设备上不可再读。
     *
     * 服务端 0.1.11 没有 `DELETE /secret-chats/:nickname`，所以“两端同时销毁”
     * 这一步做不到——这里如实返回原因，界面照实说明。
     *
     * @return null = 本机密钥已销毁；否则是原因（销毁仍然发生了，原因提示服务端缺口）。
     */
    suspend fun closeSecretChat(roomId: String): ApiException? {
        val removed = e2ee?.destroyRoomKeys(roomId) ?: 0
        if (roomId == activeRoom?.id) {
            roomEncryption = RoomEncryption.Unavailable
            clearTimeline("c698:698")
            messages = emptyList()
            historyCursor = 0L
            cache?.loadMessages(roomId)?.forEach { cache?.deleteMessage(roomId, it.id) }
            publish()
        }
        previews = previews - roomId
        publishSecretChatState()
        AppLog.event("E2EE", "close secret chat room=$roomId droppedEpochs=$removed")
        return if (removed > 0) {
            ApiException(
                "LOCAL_ONLY_DESTROYED",
                "本机密钥已销毁（$removed 代）。服务端还没有销毁私密聊天的接口，对方设备上的密钥仍然存在",
            )
        } else {
            null
        }
    }

    // -- 密钥自愈（KeyHealthSweep，只服务私密聊天） ----------------------------

    /**
     * 后台静默补密钥：登录成功 / WS 重连 / 回到前台各触发一次。
     *
     * null = 这个会话没有加密身份（老后端 / 没登录），整条链路直接不存在。
     * 只有 `encryption == "e2ee"` 的房间会进 [KeyHealthSweep]，普通聊天一律不碰。
     */
    private val keySweep: KeyHealthSweep? = e2ee?.let { crypto ->
        KeyHealthSweep(
            e2ee = crypto,
            rooms = { rooms },
            throttle = keyRequestThrottle,
            requestKey = { room, epoch -> sendKeyRequestFrame(room, epoch) },
        )
    }

    /** 自愈跑在自己的 scope 上：宿主不用改 MainActivity 就能被登录/重连/前台触发。 */
    private val keySweepScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** 登录后第一次拿到房间列表才跑 Login 那一轮（之后靠重连/前台触发）。 */
    private var loginSweepDone = false

    /**
     * 「自动帮别人补发密钥」（收到的 `key_request` 是否自动响应）。
     * 默认开；关掉后对方仍可手动申请，只是这台设备不再自动补发。
     */
    private var autoResendKeysToOthersState by mutableStateOf(true)

    /**
     * 只读视图。写入口是 [setAutoResendKeysToOthers]：属性若保留 `private set`，
     * 它的 setter 会和方法名撞成同一个 JVM 签名（`setAutoResendKeysToOthers(Z)V`）。
     */
    val autoResendKeysToOthers: Boolean get() = autoResendKeysToOthersState

    /** 设置页/诊断入口：手动触发一次自愈（`force` 忽略次数与节流）。 */
    fun requestKeyHealthSweep() {
        requestKeyHealthSweep(KeySweepReason.Manual, force = true)
    }

    /** 开关「自动帮别人补发密钥」：立刻生效并落盘（本机设置，不上传服务器）。 */
    fun setAutoResendKeysToOthers(enabled: Boolean) {
        autoResendKeysToOthersState = enabled
        e2ee?.setAutoResendToOthers(enabled)
        KeyHealthHub.publish(autoResend = enabled, reason = null)
    }

    private fun requestKeyHealthSweep(reason: KeySweepReason, force: Boolean = false) {
        if (keySweep == null) return
        keySweepScope.launch {
            try {
                runKeyHealthSweep(reason, force)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 自愈是静默路径：失败只留日志，绝不弹窗打断用户。
                AppLog.exception("key health sweep", e)
            }
        }
    }

    /**
     * 跑一轮自愈并把补好的房间**原地重绘**（气泡直接换成可读内容，不弹窗）。
     *
     * @param force 用户手动触发：忽略「本进程已试过几次」与「最小间隔」。
     */
    suspend fun runKeyHealthSweep(
        reason: KeySweepReason,
        force: Boolean = false,
    ): KeySweepReport {
        val sweep = keySweep ?: return KeySweepReport(reason, skipped = "no-e2ee")
        val liveRoomId = activeRoom?.takeIf { roomNeedsEncryption(it) }?.id
        val liveRows = if (liveRoomId != null) {
            messages.filter { it.isUndecryptableRow() }.map { it.toGapRow() }
        } else {
            emptyList()
        }
        val roomIds = rooms.filter { roomNeedsEncryption(it) }.map { it.id }
        if (roomIds.isEmpty()) return KeySweepReport(reason, skipped = "no-secret-room")
        val report = withContext(Dispatchers.IO) {
            val rows = LinkedHashMap<String, List<KeyGapRow>>()
            for (roomId in roomIds) {
                val cached = if (liveRoomId == roomId) {
                    emptyList()
                } else {
                    cache?.loadMessages(roomId).orEmpty()
                        .filter { it.isUndecryptableRow() }
                        .map { KeyGapRow(epoch = it.attachmentEnc?.epoch ?: 0, createdAtMillis = it.createdAtMillis) }
                }
                val list = if (liveRoomId == roomId) liveRows.ifEmpty { cached } else cached
                if (list.isNotEmpty()) rows[roomId] = list
            }
            if (rows.isEmpty()) KeySweepReport(reason, skipped = "no-gap") else sweep.run(reason, rows, force)
        }
        AppLog.event(
            "KEY_HEALTH",
            "reason=${reason.wire} scanned=${report.scannedRooms} repaired=${report.repaired} " +
                "still=${report.stillMissing} req=${report.requestsSent} throttled=${report.requestsThrottled}" +
                (report.skipped?.let { " skipped=$it" } ?: ""),
        )
        if (report.repairedRoomIds.isNotEmpty()) repaintRepairedRooms(report.repairedRoomIds)
        return report
    }

    /**
     * 补好密钥以后把气泡换掉：
     *  - 正在看的房间：清掉本地时间线，从服务器重拉一遍（同一批 id 直接覆盖，
     *    解不开的行变成正文，不闪屏、不弹窗）；
     *  - 后台房间：只重写缓存与列表预览，等用户点进去就是可读的。
     */
    private suspend fun repaintRepairedRooms(roomIds: List<String>) {
        for (roomId in roomIds) {
            val room = rooms.firstOrNull { it.id == roomId } ?: continue
            if (activeRoom?.id == roomId) {
                clearTimeline("repaint:831")
                pinnedById.clear()
                historyCursor = 0L
                canLoadMoreHistory = true
                publish()
                loadHistory(auto = true)
                loadPinned(roomId)
                publish()
            } else {
                refetchRoomQuietly(room)
            }
        }
    }

    /** 后台房间重拉（只重写缓存/预览，不动界面）。 */
    private suspend fun refetchRoomQuietly(room: RoomDto) {
        var cursor = 0L
        var pages = 0
        // 后台重拉用同一套页大小（低带宽 30 / 按 RTT 自适应），别再写死 50。
        val limit = pageSize()
        try {
            while (pages < KEY_REPAIR_MAX_PAGES) {
                val page = api.messages(room.id, afterSeq = cursor, limit = limit)
                if (page.messages.isEmpty()) break
                val mapped = mapDtos(page.messages)
                cache?.saveMessages(
                    mapped.filter { it.seq > 0 && it.status == MessageStatus.Sent }.map { it.toCached() },
                )
                mapped.lastOrNull()?.let { latest -> previews = previews + (room.id to latest) }
                cursor = maxOf(cursor, page.lastSeq, mapped.maxOfOrNull { it.seq } ?: cursor)
                pages += 1
                if (page.messages.size < limit) break
            }
        } catch (_: ApiException) {
            // 离线就先放着：下一次重连/回前台还会再跑一轮。
        }
    }

    /** 一条气泡是不是「解不开」（缺口扫描只看这个，不看正文内容）。 */
    private fun Message.isUndecryptableRow(): Boolean =
        decryptionPending ||
            decryptFailed ||
            attachmentFailed ||
            text == E2eeAccount.SECRET_NO_KEY_TEXT ||
            text == E2eeAccount.SECRET_MESSAGE_LOCKED_TEXT ||
            text == E2eeAccount.HISTORY_CIPHER_TEXT

    private fun Message.toGapRow(): KeyGapRow = KeyGapRow(
        epoch = attachmentEnc?.epoch ?: 0,
        needsKeys = decryptionPending,
        createdAtMillis = createdAtMillis,
    )

    private fun CachedMessage.isUndecryptableRow(): Boolean =
        decryptFailed ||
            attachmentFailed ||
            text == E2eeAccount.SECRET_NO_KEY_TEXT ||
            text == E2eeAccount.SECRET_MESSAGE_LOCKED_TEXT ||
            text == E2eeAccount.HISTORY_CIPHER_TEXT

    /** 一条 WS `key_request` 帧（服务端转发、不落库）。 */
    private fun sendKeyRequestFrame(room: RoomDto, epoch: Int): Boolean {
        val frame = JSONObject()
            .put("t", "key_request")
            .put("roomId", room.id)
            .put("epoch", epoch)
        val sent = runCatching { ws.send(frame) }.getOrDefault(false)
        AppLog.ws("key_request room=${room.id} epoch=$epoch sent=$sent")
        return sent
    }

    /**
     * 对方的设备在申请补发：把本机当前 epoch 的密钥按他的公钥重新包裹后发布。
     *
     * 静默执行（不弹窗、不打断），只有「自动帮别人补发密钥」开着才响应；
     * 关掉后对方仍可通过「申请补发」再次来问，只是这台设备不会自动处理。
     */
    private suspend fun onKeyRequest(event: ServerEvent.KeyRequest) {
        if (event.roomId.isBlank() || event.fromUserId.isBlank()) return
        if (event.fromUserId == myId) return
        val room = rooms.firstOrNull { it.id == event.roomId }
            ?: activeRoom?.takeIf { it.id == event.roomId }
            ?: return
        if (!roomNeedsEncryption(room)) return
        val crypto = e2ee ?: return
        if (!autoResendKeysToOthers) {
            AppLog.ws("key_request 已忽略（自动补发已关闭）room=${room.id}")
            return
        }
        val resent = runCatching {
            crypto.resendKeyTo(room, event.fromUserId, event.fromNickname, event.epoch)
        }.getOrDefault(0)
        AppLog.ws(
            "key_request room=${room.id} epoch=${event.epoch} from=${event.fromUserId} resent=$resent",
        )
    }

    /**
     * 对方截了屏：只在「当前正打开这个私密聊天」时提示一句。
     *
     * - 应用内提示（[notices] → 宿主已有的非阻塞提示通道），**不弹窗、不打断**；
     * - 同房间 [SCREEN_CAPTURE_NOTICE_DEDUPE_MS] 内只提示一次，连拍不刷屏；
     * - 服务端只把这一帧推给该房间的另一名成员，这里再按 [myId] 兜一层：
     *   万一本机发出的帧被自己收到，不提示「对方截屏」。
     */
    private fun onScreenCaptured(event: ServerEvent.ScreenCaptured) {
        if (event.roomId.isBlank()) return
        if (event.fromUserId.isNotBlank() && event.fromUserId == myId) return
        if (event.roomId != activeRoom?.id) return
        // 普通聊天没有这个概念：服务端误发时宁可不提示。
        if (!isSecretRoom(event.roomId)) return
        val now = System.currentTimeMillis()
        val previous = screenCaptureNoticeAt[event.roomId] ?: 0L
        if (previous > 0L && now - previous in 0L until SCREEN_CAPTURE_NOTICE_DEDUPE_MS) return
        screenCaptureNoticeAt[event.roomId] = now
        notices.tryEmit(SCREEN_CAPTURED_NOTICE)
    }

    /**
     * 对方把「禁止截屏与录屏」改了：服务端权威值。
     *
     * 两件事，缺一不可：
     *  1. 更新本机房间对象（[RoomDto.screenProtected]）——聊天信息页的开关与文案读它；
     *  2. 经 [SecretChatScreenHub] 发布——宿主的 `SecureWindowEffect` 读
     *     `SecretChatScreenState.effective()`，正在看这个私密聊天就立刻加/清
     *     `FLAG_SECURE`。会话不持有 Activity，不直接碰 WindowManager。
     */
    private fun onScreenProtected(event: ServerEvent.ScreenProtected) {
        if (event.roomId.isBlank()) return
        applyScreenProtection(event.roomId, event.enabled)
    }

    /** 把服务端的一个 `screen_protected` 落到房间列表 / 当前房间 / 进程级 hub。 */
    private fun applyScreenProtection(roomId: String, enabled: Boolean) {
        val known = rooms.firstOrNull { it.id == roomId }
        if (known != null && known.screenProtected != enabled) {
            // CachedRoom 还没有这一列：screenProtected 每次由服务端
            // （room_updated / screen_protected / GET /rooms）带回，不落盘。
            rooms = rooms.map { if (it.id == roomId) it.copy(screenProtected = enabled) else it }
        }
        val active = activeRoom
        if (active != null && active.id == roomId && active.screenProtected != enabled) {
            activeRoom = active.copy(screenProtected = enabled)
        }
        SecretChatScreenHub.publish(roomId, enabled)
        AppLog.ws("screen_protected room=$roomId enabled=$enabled active=${activeRoom?.id == roomId}")
    }

    /**
     * 禁言变更（`room_mute_updated`）：把整间房的禁言快照写进 [RoomMuteSync]。
     *
     * 这一帧就是「禁言不实时」的补丁：以前禁言 UI 只读 `GET /rooms`，所以管理员
     * 禁言之后被禁言的人界面不变，直到他自己发一条消息收到 403 `MUTED`，宿主才
     * 去重拉。现在帧一到，[RoomMuteSync.byRoom] 变化 →
     * `AnnouncementController.meta()` 合并出新的 `muteAll` / `memberMuteUntil` →
     * 聊天页输入栏（`muteCountdown` + 那一行原因）与群管理面板当帧重组。
     *
     * 不需要用户做任何操作，也不发 toast：被禁言是**状态**，不是一次性事件——
     * 界面正确（输入栏换成一行说明）比弹窗更清楚，且不会在重连补帧时刷屏。
     */
    private fun onRoomMuteUpdated(event: ServerEvent.RoomMuteUpdated) {
        if (event.roomId.isBlank()) return
        RoomMuteSync.apply(event)
        AppLog.ws(
            "room_mute_updated room=${event.roomId} muteAll=${event.muteAll} " +
                "muted=${event.mutedUserIds.size} by=${event.byUserId ?: "-"} action=${event.action}",
        )
        // 当前正开着这个房间：让「输入栏禁用态」跟着重组（publish 里读的
        // rooms/activeRoom 没变，但 RoomMuteSync 是 Compose 状态，读它的地方自己重组；
        // 这里补一次是为了让宿主的 `publish()` 订阅者（通知/角标）也走一遍）。
        if (activeRoom?.id == event.roomId) publish()
    }

    /**
     * Real upload progress (0..1) for pending attachment messages, keyed by the
     * local message id. Fed by [ApiClient.upload]'s write callback on the IO
     * thread — this is actual bytes on the wire, never a timer.
     */
    val uploadProgress = mutableStateMapOf<String, Float>()

    /** True while the `/ws` socket is open (no reconnect pending). */
    var wsConnected by mutableStateOf(false)
        private set

    /**
     * Set by the host: true while the activity is resumed (notification gating).
     *
     * 从后台回到前台（false → true）时顺手跑一次私密聊天密钥自愈：用户回到
     * App 的那一刻，是最有可能已经拿到对方补发密钥的时刻。
     */
    var appForeground: Boolean = true
        set(value) {
            val returningToForeground = !field && value
            field = value
            if (returningToForeground) requestKeyHealthSweep(KeySweepReason.Foreground)
        }

    /**
     * Host callback for an incoming message from someone else:
     * (message, room, isCurrentRoom, appForeground, muted, unreadCount).
     * The host applies the user's notification prefs; the session only detects
     * the event and its context.
     */
    var onIncomingNotification: ((Message, RoomDto, Boolean, Boolean, Boolean, Int) -> Unit)? = null

    // -- Friends / verification ----------------------------------------------

    var friends by mutableStateOf<List<FriendDto>>(emptyList())
        private set
    var incomingFriendRequests by mutableStateOf<List<FriendRequestDto>>(emptyList())
        private set
    var outgoingFriendRequests by mutableStateOf<List<FriendRequestDto>>(emptyList())
        private set
    var blockedUsers by mutableStateOf<List<FriendDto>>(emptyList())
        private set

    val pendingFriendRequestCount: Int
        get() = incomingFriendRequests.count { it.isPending }

    /** Server owner from WS `server_owner_changed` (empty until a transfer seen). */
    var serverOwnerId by mutableStateOf("")
        private set
    var serverOwnerNickname by mutableStateOf("")
        private set

    /** Null until known; false = this backend does not implement the feature. */
    var friendsSupported: Boolean? = null
        private set

    // -- Group / channel management ------------------------------------------

    /** Pending join requests for the open room (creator/admin view). */
    var joinRequests by mutableStateOf<List<JoinRequestDto>>(emptyList())
        private set
    var joinRequestsLoading by mutableStateOf(false)
        private set

    /** The open room's invite link (generated on demand). */
    var activeInviteLink by mutableStateOf<InviteLinkDto?>(null)
        private set

    /** True while a group-management REST call is running (info/permissions). */
    var groupBusy by mutableStateOf(false)
        private set
    /** Last backend message for a failed group-management action. */
    var groupError by mutableStateOf<String?>(null)
        private set

    fun clearGroupError() {
        groupError = null
    }

    // -- Roles / effective permissions (backend 1.3.0) ------------------------

    /** My role in [room] (`creator`/`admin`/`member`). */
    fun myRole(room: RoomDto? = activeRoom): String =
        room?.roleOf(myId) ?: RoomMember.ROLE_MEMBER

    /** My effective permission bits in [room] (creator/admin = all true). */
    fun permissionsOf(room: RoomDto? = activeRoom): RoomPermissions =
        room?.permissionsFor(myId) ?: RoomPermissions.none

    /** Creator or admin: may edit info, approve joins and kick members. */
    fun canManageRoom(room: RoomDto? = activeRoom): Boolean {
        if (room == null || !room.isManaged) return false
        return myRole(room) == RoomMember.ROLE_CREATOR || myRole(room) == RoomMember.ROLE_ADMIN
    }

    fun isCreatorOf(room: RoomDto? = activeRoom): Boolean =
        room != null && (room.creatorId == myId || myRole(room) == RoomMember.ROLE_CREATOR)

    /** False for a channel where ordinary members may read but not post. */
    fun canSendIn(room: RoomDto? = activeRoom): Boolean {
        if (room == null) return false
        if (room.isDm || !room.isManaged) return true
        return permissionsOf(room).sendMessages
    }

    fun canPinIn(room: RoomDto? = activeRoom): Boolean = permissionsOf(room).pinMessages

    fun canInviteIn(room: RoomDto? = activeRoom): Boolean = permissionsOf(room).inviteUsers

    fun canKickIn(room: RoomDto? = activeRoom): Boolean = permissionsOf(room).kickUsers

    fun canChangeInfoIn(room: RoomDto? = activeRoom): Boolean = permissionsOf(room).changeInfo

    fun canDeleteMessagesIn(room: RoomDto? = activeRoom): Boolean =
        permissionsOf(room).deleteMessages

    /** Short real errors the host may show as a toast (never "connected/synced"). */
    val notices = MutableSharedFlow<String>(extraBufferCapacity = 32)

    /**
     * Encryption problems worth interrupting the user for (nothing to encrypt
     * with, payload that cannot be opened, pinned certificate rejected).
     * Emitted at most once per [E2eeProblemKind] per session so a broken room
     * cannot queue a dialog per message; the host shows one M3 dialog.
     */
    val e2eeProblems = MutableSharedFlow<E2eeProblem>(extraBufferCapacity = 8)

    private val reportedE2eeKinds = mutableSetOf<E2eeProblemKind>()

    /** Rooms where we already spent the one extra key sync before a send. */
    private val keySyncAttempted = mutableSetOf<String>()

    /** True when this session may surface a problem of [kind] (first time only). */
    private fun firstE2eeReport(kind: E2eeProblemKind): Boolean =
        synchronized(reportedE2eeKinds) { reportedE2eeKinds.add(kind) }

    private fun reportE2ee(kind: E2eeProblemKind, message: String, retryable: Boolean = false) {
        if (!firstE2eeReport(kind)) return
        e2eeProblems.tryEmit(E2eeProblem(kind, message, retryable))
    }

    /** Drops the dedupe memory so the next failure of [kind] can be shown again. */
    fun allowE2eeReport(kind: E2eeProblemKind) {
        synchronized(reportedE2eeKinds) { reportedE2eeKinds.remove(kind) }
    }

    /**
     * 1:1 call signalling frames relayed through this session's WebSocket.
     * Collected by the host's `CallController`; kept separate from chat events
     * so call handling never touches the room timeline.
     */
    val callEvents = MutableSharedFlow<ServerEvent>(extraBufferCapacity = 64)

    private val serverMessages = mutableListOf<Message>()
    private val pinnedById = linkedMapOf<String, Message>()

    /**
     * Persisted outgoing queue: one row per `clientMsgId` (which doubles as the
     * server's idempotency key). Every send goes through it — enqueue → pending
     * bubble → attempt → reconcile by key, or exponential backoff — so a failed
     * request, a killed process or a flaky network can never lose or duplicate
     * what the user typed. Pending bubbles are a pure projection of this queue
     * (see [pendingRows]), never a second copy of the state.
     */
    private val outbox: OutboxStore = cache?.openOutbox() ?: OutboxStore(MemoryOutboxStorage())

    /** Local attachment bytes of queued rows (memory only; never persisted). */
    private val outboxBytes = HashMap<String, ByteArray>()

    /** Main-confined: the pump touches Compose state, so it runs on Main. */
    private val outboxScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var outboxPump: Job? = null
    /** Large uploads are serialized (one at a time) to avoid saturating the link. */
    private val uploadMutex = Mutex()
    private var historyCursor = 0L
    /** Incremented on every room switch; stale loads must not touch the list. */
    private var loadGeneration = 0L
    /**
     * 正在跑的那一次「打开会话」，按房间 id 记。
     *
     * 同一个会话被连点时（重复投放的点击、通知点击 + 手点），第二次**加入**第一次
     * 的结果，而不是再发一份请求——旧实现两个协程互相顶掉 `loadGeneration`，
     * 两次都白跑，界面就停在空列表上。
     */
    private var openInFlight: CompletableDeferred<ApiException?>? = null
    private var openInFlightRoomId: String? = null
    private var lastDisconnectNoticeAt = 0L

    /**
     * 「对方截取了屏幕截图」的提示时刻，按 roomId 记：同房间 30 秒内只提示一次。
     * 连拍截图会连发多帧 `screen_captured`，每帧都弹一条就等于刷屏。
     */
    private val screenCaptureNoticeAt = mutableMapOf<String, Long>()
    private val readReportedAt = mutableMapOf<String, Long>()
    private var receiptsSupported: Boolean? = null
    private var presenceSupported: Boolean? = null
    private var membersSupported: Boolean? = null

    /**
     * roomId → 上一次**成功**拉到成员列表的时刻。
     *
     * 用途：断线/后台期间漏掉的 `member_joined` 没有任何补偿，回来时必须能判断
     * 「这份成员列表已经旧了」并自动补一次（用户以前要手动进群信息页才看得到新成员）。
     */
    private val membersFetchedAt = mutableMapOf<String, Long>()
    /** 同房间还没跑完的成员刷新（去抖，避免一次 WS 风暴打一串 /members）。 */
    private val memberRefreshJobs = mutableMapOf<String, Job>()
    /**
     * 上一次**成功**刷新好友 / 好友申请 / 黑名单列表的时刻。
     *
     * 服务端只在「加好友、通过申请」时推 `friend_request` / `friend_update`；
     * 对方解好友、拉黑这类动作没有帧，所以回到前台时按新鲜度补一次（60 秒节流）。
     */
    private var friendsFetchedAt = 0L
    /** 成员列表的「自动补一次」跑在这里（不占宿主的 composition scope）。 */
    private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // -- 0.1.5 草稿同步（本机 → 服务端 → 同账号其它设备） -------------------

    /** 草稿的网络上传（800ms 防抖）跑在这里；本机保存是同步的，不依赖它。 */
    private val draftScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var draftJob: Job? = null
    /** 最近一次输入（切会话/离开聊天页时由 [flushDraft] 立即补发）。 */
    private var stagedDraftRoomId: String? = null
    private var stagedDraftText: String = ""
    private var stagedDraftAt: Long = 0L
    /** 已经成功写进服务端的文本，避免“没改动也 PUT 一次”。 */
    private val lastPushedDraft = mutableMapOf<String, String>()
    /** null = 还没试过；false = 后端没有草稿接口（旧服务器），之后不再请求。 */
    private var draftSyncSupported: Boolean? = null
    private var draftSeq: Long = 0L

    /**
     * Decoded images by `/uploads` id (small LRU: chat scroll-back should not
     * re-download a picture). Images are always fetched with the account token,
     * decoded off the main thread, and never written to disk.
     */
    private val imageCache = object : LruCache<String, ImageBitmap>(24) {}

    init {
        // 私密聊天的 UI 判定（小锁 / 首次提示条 / 隐藏转发 / 申请补发）都从
        // SecretChatHub 读，这里把本会话挂上去并推一次初始状态。
        SecretChatHub.attach(this)
        // 密钥自愈的设置页状态（「自动帮别人补发密钥」开关）走 KeyHealthHub。
        KeyHealthHub.attach(this)
        // 「跳到原消息 / 查看信息」按 messageId 兜底取消息（内存 → 缓存 → 服务端）。
        MessageLookup.attach(this)
        autoResendKeysToOthersState = e2ee?.autoResendToOthers ?: true
        // Offline-first: paint the cached conversations/messages immediately.
        cache?.let { store ->
            val cachedRooms = store.loadRooms()
            if (cachedRooms.isNotEmpty()) {
                rooms = cachedRooms.map { it.toRoomDto() }
                roomsLoadedOnce = true
                lastReadSeq = cachedRooms.associate { it.id to it.lastReadSeq }
                mutedRoomIds = cachedRooms.filter { it.muted }.map { it.id }.toSet()
                previews = cachedRooms.mapNotNull { room ->
                    store.lastMessage(room.id)?.let { room.id to it.toUi() }
                }.toMap()
                unread = buildMap {
                    cachedRooms.forEach { room ->
                        val count = store.unreadCount(room.id, myId)
                        if (count > 0) put(room.id, count)
                    }
                }
            }
        }
        // Restore everything that was still unsent when the process died, then
        // let the pump continue from the first due entry. Rows that were caught
        // mid-attempt are due again: the server's clientMsgId idempotency turns
        // the repeated POST into the same stored message.
        OutboxAlerts.discardFailed = { clientMsgId -> discard(clientMsgId) }
        syncOutboxAlerts()
        ensureOutboxPump()
        // 缓存的房间列表里可能已经有私密聊天：先把状态推给 UI 层。
        publishSecretChatState()
    }

    // -- Rooms ----------------------------------------------------------------

    /** `/rooms` 连续失败次数（成功一次归零）：自动重试间隔由 [RefreshBackoff] 决定。 */
    private var roomsFailureStreak = 0

    /** 下一次允许自动刷新 `/rooms` 的时刻（epoch ms；0 = 现在就可以）。 */
    private var roomsNextAttemptAtMillis = 0L

    /**
     * 下一次自动刷新 `/rooms` 该等多久（`RefreshBackoff`：5s → 10s → … → 300s）。
     *
     * 从没失败过时是 0；宿主（或任何一个自动刷新循环）按它排期，不要写死 5 秒。
     */
    val roomsRetryDelayMillis: Long
        get() = if (roomsFailureStreak <= 0) 0L else RefreshBackoff.delayMillis(roomsFailureStreak)

    /** 距离下一次允许自动刷新还要等多久（毫秒，0 = 现在就可以）。 */
    fun roomsRetryRemainingMillis(nowMillis: Long = System.currentTimeMillis()): Long =
        (roomsNextAttemptAtMillis - nowMillis).coerceAtLeast(0L)

    /**
     * `GET /rooms`：省流量模式下走 `?compact=1`（只回 `memberCount`、不回 `members`），
     * 并带 `If-None-Match` 走 304。
     *
     * [force] 为 false 表示这是一次**自动**刷新（重连兜底、收到陌生房间的消息）：
     * 上一次失败后还没到 [roomsRetryDelayMillis] 就直接返回，不再按固定节奏重试。
     * 用户动作引起的那几次（新建/加入/退群后）保持 [force] = true，立刻可见。
     */
    suspend fun refreshRooms(force: Boolean = true): ApiException? {
        if (roomsLoading) return null
        if (!force) {
            val wait = roomsRetryRemainingMillis()
            if (wait > 0L) {
                AppLog.event("NET", "/rooms 退避中，还要 ${wait}ms 才重试")
                return null
            }
        }
        roomsLoading = true
        roomsError = null
        return try {
            val compact = DataSaver.compactRoomList()
            val etagKey = roomsEtagKey(compact)
            val page = api.roomsIfChanged(
                etag = DataSaver.validators.etagOf(etagKey),
                compact = compact,
            )
            // 成功一次就把退避清零（服务器/网络恢复了，回到正常节奏）。
            roomsFailureStreak = 0
            roomsNextAttemptAtMillis = 0L
            DataSaver.validators.store(etagKey, page.etag)
            val remote = page.value
            if (remote == null) {
                // 304：列表一字未变。不重新解析、不覆盖内存里的列表（在线状态/本地
                // 未读/成员明细都不该被一份旧快照盖掉），也不必重写缓存。
                // 但断线期间漏掉的消息还得补：`syncAllRooms` 按每个房间自己的游标
                // 增量拉，与列表正文无关，跳过它会让后台会话的预览/未读一直停在旧值。
                AppLog.event("NET", "/rooms 304（compact=$compact）")
                syncAllRooms()
                if (!loginSweepDone) {
                    loginSweepDone = true
                    // 0.1.12：登录后**先**把身份密钥补齐（缺了就自动生成 + 尝试发布），
                    // 否则自愈永远 skipped=no-identity，私密聊天整条链路不存在。
                    autoBootstrapIdentity()
                    requestKeyHealthSweep(KeySweepReason.Login)
                }
                roomsLoadedOnce = true
                return null
            }
            val merged = mergeRemoteRooms(remote, compact)
            rooms = merged
            cache?.saveRooms(merged)
            // 断线期间对端可能改过「禁止截屏与录屏」：让新快照里的字段进 hub。
            publishScreenProtection(merged)
            publishSecretChatState()
            syncAllRooms()
            // 登录成功 / 重启后第一次拿到房间列表：跑一轮静默自愈（只扫私密聊天）。
            if (!loginSweepDone) {
                loginSweepDone = true
                autoBootstrapIdentity()
                requestKeyHealthSweep(KeySweepReason.Login)
            }
            null
        } catch (e: ApiException) {
            roomsFailureStreak += 1
            roomsNextAttemptAtMillis =
                System.currentTimeMillis() + RefreshBackoff.delayMillis(roomsFailureStreak)
            roomsError = e.userMessage()
            e
        } finally {
            roomsLoading = false
            roomsLoadedOnce = true
        }
    }

    /** ETag 的 key：同一台服务器上「精简/完整」两种列表是两个不同的正文。 */
    private fun roomsEtagKey(compact: Boolean): String =
        "rooms:$cursorScope:${if (compact) "compact" else "full"}"

    /**
     * compact 列表没有 `members`：保留内存里已经知道的成员明细，只把服务端给的
     * `memberCount` 记下来。
     *
     * 列表页只显示人数（`RoomDto.memberCount`），进房间时 `refreshMembers` 再拉全量；
     * 否则一次 compact 刷新就会把「群主是谁 / 在线成员」清空，界面退化成 0 人。
     *
     * 完整列表（非 compact）也有一个坑：`GET /rooms` 的 `members[]` 里**没有
     * `online`**（服务端 `toPublicRoom` 只给资料字段），整份替换会把绿点全灭——
     * `presence` 帧只在状态**变化**时来，不会帮我们把「一直在线」的人补回来。
     * 所以这里按 id 保留旧的在线位，其余字段仍以服务端为准。
     */
    private fun mergeRemoteRooms(remote: List<RoomDto>, compact: Boolean): List<RoomDto> {
        val known = rooms.associateBy { it.id }
        return remote.map { room ->
            val previous = known[room.id]
            if (compact && room.members.isEmpty()) {
                return@map room.copy(
                    members = previous?.members.orEmpty(),
                    memberCount = room.memberCount ?: previous?.members?.size,
                )
            }
            if (room.members.isEmpty()) return@map room
            val previousById = previous?.members.orEmpty().associateBy { it.id }
            val members = room.members.map { member ->
                val old = previousById[member.id]
                if (old == null) member else member.copy(online = old.online)
            }
            room.copy(
                members = members,
                memberCount = room.memberCount ?: previous?.members?.size,
            )
        }
    }


    /**
     * `POST /secret-chats/:nickname` — 发起一个 **私密聊天**（Telegram 式 Secret Chat）。
     *
     * 只有好友之间可以发起（服务端也会校验）；房间 `kind:"dm"`、`encryption:"e2ee"`。
     * 建好之后创建者这边立刻 bootstrap 房间密钥（`ensureRoom`），这样两个人一进去
     * 就能收发明文——密文只在两台设备之间解密。
     */
    suspend fun startSecretChat(nickname: String): Pair<RoomDto?, ApiException?> {
        val trimmed = nickname.trim()
        if (trimmed.isEmpty()) return null to ApiException("INVALID_PARAMETER", "请输入对方昵称")
        val friend = friends.firstOrNull { it.nickname.equals(trimmed, ignoreCase = true) }
            ?: return null to ApiException("NOT_FRIEND", "只有好友之间才能发起私密聊天")
        return try {
            val room = api.createSecretChat(friend.nickname)
            // 本机（创建者）把 epoch 密钥包裹给双方并发布；失败就先让房间出现，
            // 聊天页会显示「这台设备没有此私密聊天的密钥」+ 申请补发。
            runCatching { e2ee?.ensureRoom(room) }
            rooms = listOf(room) + rooms.filterNot { it.id == room.id }
            cache?.saveRooms(rooms)
            publishSecretChatState()
            refreshRooms()
            room to null
        } catch (e: ApiException) {
            null to e
        }
    }

    /** `POST /rooms` then reloads the list; returns the created room on success. */
    suspend fun createChannel(name: String): Pair<RoomDto?, ApiException?> {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return null to ApiException("INVALID_PARAMETER", "请输入频道名称")
        return try {
            val room = api.createRoom(trimmed)
            rooms = listOf(room) + rooms.filterNot { it.id == room.id }
            cache?.saveRooms(rooms)
            refreshRooms()
            room to null
        } catch (e: ApiException) {
            null to e
        }
    }

    /** `POST /rooms/dm` by nickname; only allowed between friends (task-15). */
    suspend fun openDirectMessage(nickname: String): Pair<RoomDto?, ApiException?> {        val trimmed = nickname.trim()
        if (trimmed.isEmpty()) return null to ApiException("INVALID_PARAMETER", "请输入对方昵称")
        return try {
            val room = api.openDirectMessage(trimmed)
            if (rooms.none { it.id == room.id }) {
                rooms = rooms + room
                cache?.saveRooms(rooms)
            }
            refreshRooms()
            room to null
        } catch (e: ApiException) {
            null to e
        }
    }

    /** `POST /rooms` — create a group chat with optional approval/permissions. */
    suspend fun createGroup(
        name: String,
        description: String = "",
        joinApproval: Boolean = false,
        defaultPermissions: RoomPermissions? = null,
    ): Pair<RoomDto?, ApiException?> {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return null to ApiException("INVALID_PARAMETER", "请输入群聊名称")
        return try {
            val room = api.createRoom(
                name = trimmed,
                kind = "group",
                description = description,
                defaultPermissions = defaultPermissions,
                joinApproval = joinApproval,
            )
            rooms = listOf(room) + rooms.filterNot { it.id == room.id }
            cache?.saveRooms(rooms)
            refreshRooms()
            room to null
        } catch (e: ApiException) {
            null to e
        }
    }

    // -- Members (invite / remove) -------------------------------------------

    /** True when this account may manage members/info in [room] (creator or admin). */
    fun isRoomAdmin(room: RoomDto?): Boolean = canManageRoom(room)

    /** `GET /rooms/:id/members`; updates the open room and online flags. */
    suspend fun refreshMembers(roomId: String): ApiException? {
        if (membersSupported == false) return null
        return try {
            val members = api.roomMembers(roomId)
            membersSupported = true
            membersFetchedAt[roomId] = System.currentTimeMillis()
            applyMembers(roomId, members)
            null
        } catch (e: ApiException) {
            if (e.isUnsupportedEndpoint) membersSupported = false
            e
        }
    }

    /**
     * 成员列表**自动**补一次（不需要用户下拉）：
     *  - `member_joined` / `member_left` / `member_updated` 帧里没有成员明细时；
     *  - WS 重连 / 回到前台（断线期间漏掉的帧没有任何补偿）。
     *
     * [maxAgeMillis] 内的重复调用会被合并（同房间 400ms 去抖 + 默认 15s 新鲜度），
     * 所以调用方可以放心在每次重连/每次回到前台都调。
     */
    fun refreshMembersSoon(roomId: String, maxAgeMillis: Long = MEMBERS_FRESH_MS) {
        if (roomId.isBlank()) return
        val id = roomId
        if (membersSupported == false) return
        val now = System.currentTimeMillis()
        val last = membersFetchedAt[id] ?: 0L
        if (now - last < maxAgeMillis) return
        val pending = memberRefreshJobs[id]
        if (pending?.isActive == true) return
        memberRefreshJobs[id] = refreshScope.launch {
            delay(MEMBERS_REFRESH_DEBOUNCE_MS)
            memberRefreshJobs.remove(id)
            if (now - (membersFetchedAt[id] ?: 0L) < MEMBERS_REFRESH_DEBOUNCE_MS) return@launch
            refreshMembers(id)
        }
    }

    /**
     * 宿主「回到前台」调用：把断线/后台期间可能漏掉的东西补一遍。
     *
     * 只碰**当前打开**的会话（列表由 [refreshRooms] 自己的循环负责），
     * 而且每个房间有节流，不会因为来回切前后台打一串请求。
     */
    suspend fun onForeground() {
        // 好友 / 申请 / 黑名单：对方的「解好友、拉黑」没有 WS 帧，只能靠这里补。
        if (System.currentTimeMillis() - friendsFetchedAt >= FRIENDS_FRESH_MS) {
            refreshFriends()
        }
        val room = activeRoom ?: return
        refreshMembersSoon(room.id, maxAgeMillis = 0L)
        refreshReceipts(room.id)
        refreshPresence(room.id)
    }

    /** 成员列表是否「可能已经过期」（给群成员页做轮询用）。 */
    fun membersAreStale(roomId: String, maxAgeMillis: Long = MEMBERS_FRESH_MS): Boolean =
        System.currentTimeMillis() - (membersFetchedAt[roomId] ?: 0L) >= maxAgeMillis

    /** `POST /rooms/:id/members` — invite a friend by nickname. */
    suspend fun addMember(nickname: String, roomId: String? = activeRoom?.id): ApiException? {
        val target = roomId ?: return ApiException("NO_ROOM", "当前不在任何房间")
        if (nickname.isBlank()) return ApiException("INVALID_PARAMETER", "请输入昵称")
        return try {
            val updated = api.addRoomMember(target, nickname.trim())
            if (updated != null) {
                applyMembers(target, updated.members)
            } else {
                refreshMembers(target)
            }
            membersSupported = true
            null
        } catch (e: ApiException) {
            e
        }
    }

    /** `DELETE /rooms/:id/members/:nickname` — admin only. */
    suspend fun removeMember(userId: String, roomId: String? = activeRoom?.id): ApiException? {
        val target = roomId ?: return ApiException("NO_ROOM", "当前不在任何房间")
        val room = rooms.firstOrNull { it.id == target }
        val nickname = room?.members?.firstOrNull { it.id == userId }?.nickname
            ?: return ApiException("MEMBER_NOT_FOUND", "这个成员已不在会话中")
        return try {
            val updated = api.removeRoomMember(target, nickname)
            if (updated != null) {
                applyMembers(target, updated.members)
            } else {
                refreshMembers(target)
            }
            membersSupported = true
            null
        } catch (e: ApiException) {
            e
        }
    }

    /**
     * 多选邀请好友进群（`POST /rooms/:id/members` × N）。
     *
     * 0.1.14 起服务端是**审核制**：这一步只发 pending 邀请，对方同意后才进群，所以
     * **不能**把人乐观插进成员列表（以前那样做，用户会以为人已经进群了）。这里只发请求，
     * 然后静默拉一次 `/members`（万一服务端是老的直接加入语义，也能立刻显示出来）。
     *
     * @return 已发出邀请的人数 与 最后一个错误（UI：成功就 toast「已发送邀请，等待对方同意」）。
     */
    suspend fun addMembersToRoom(roomId: String, nicknames: List<String>): Pair<Int, ApiException?> {
        val targets = nicknames
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
        if (targets.isEmpty()) return 0 to null
        if (rooms.none { it.id == roomId }) return 0 to ApiException("NO_ROOM", "当前不在任何房间")

        var sent = 0
        var lastError: ApiException? = null
        for (name in targets) {
            try {
                // 审核制下这里返回 null（只有 pending 邀请）；老服务端/force 会返回房间。
                val updated = api.addRoomMember(roomId, name)
                membersSupported = true
                if (updated != null && updated.members.isNotEmpty()) {
                    replaceMembers(roomId, updated.members)
                }
                sent += 1
            } catch (e: ApiException) {
                lastError = e
            }
        }
        if (sent > 0) {
            // online / uid / 头像只有 /members 才给；审核制下成员不会变，这次刷新也不会多出人。
            refreshMembers(roomId)
        }
        return sent to lastError
    }

    /** 本地直接替换成员列表（乐观插入 / 回滚用；不做在线状态推断，也不怕空列表）。 */
    private fun replaceMembers(roomId: String, members: List<RoomMember>) {
        val current = rooms
        if (current.any { it.id == roomId }) {
            val updated = current.map { if (it.id == roomId) it.copy(members = members) else it }
            rooms = updated
            cache?.saveRooms(updated)
        }
        val active = activeRoom
        if (active?.id == roomId && active.members != members) {
            activeRoom = active.copy(members = members)
        }
        publish()
    }

    // -- 通讯录「群邀请」（`GET /rooms/invites`） ------------------------------

    /** 我收到的群邀请 + 待我审批的入群申请。空列表时通讯录那一块整个不出现。 */
    var roomInvites by mutableStateOf<List<RoomInviteDto>>(emptyList())
        private set
    var roomInvitesLoading by mutableStateOf(false)
        private set
    /** null = 还没问过；false = 这个后端没有 `/rooms/invites`（老服务器）。 */
    var roomInvitesSupported: Boolean? = null
        private set

    /** `GET /rooms/invites` — 进入通讯录 / 点「刷新」时调用。 */
    suspend fun refreshRoomInvites(): ApiException? {
        if (roomInvitesSupported == false) return null
        roomInvitesLoading = true
        return try {
            roomInvites = api.roomInvites()
            roomInvitesSupported = true
            null
        } catch (e: ApiException) {
            if (e.isUnsupportedEndpoint) {
                roomInvitesSupported = false
                roomInvites = emptyList()
            }
            e
        } finally {
            roomInvitesLoading = false
        }
    }

    /**
     * 处理一条**群邀请**（通讯录「群审核 → 收到的邀请」）。
     *
     * 0.1.14 审核制：同意 = **这一步才真的进群**（服务端写成员 + 广播 `member_joined`），
     * 拒绝 = 邀请作废、不进群（`force` 直接拉入的回执则等于退出该群）。
     * 处理完重新拉一次收件箱和会话列表，群成员列表同步刷新。
     */
    suspend fun respondRoomInvite(inviteId: String, accept: Boolean): ApiException? {
        if (inviteId.isBlank()) return ApiException("INVALID_PARAMETER", "缺少邀请 id")
        return try {
            if (accept) api.acceptRoomInvite(inviteId) else api.rejectRoomInvite(inviteId)
            refreshRoomInvites()
            refreshRooms()
            val active = activeRoom
            if (active != null) refreshMembers(active.id)
            null
        } catch (e: ApiException) {
            e
        }
    }

    /** 处理一条**入群申请**（收件箱里的 `join_request` 条目）。 */
    suspend fun respondGroupJoinRequest(invite: RoomInviteDto, approve: Boolean): ApiException? {
        val requestId = invite.requestId
        if (requestId.isNullOrBlank() || invite.roomId.isBlank()) {
            return ApiException("INVALID_PARAMETER", "这条申请缺少 id")
        }
        return try {
            if (approve) {
                api.approveJoinRequest(invite.roomId, requestId)
            } else {
                api.rejectJoinRequest(invite.roomId, requestId)
            }
            refreshRoomInvites()
            refreshRooms()
            if (activeRoom?.id == invite.roomId) refreshMembers(invite.roomId)
            null
        } catch (e: ApiException) {
            e
        }
    }

    private fun applyMembers(roomId: String, members: List<RoomMember>) {
        if (members.isEmpty()) return
        // 0.1.14（R12/R13 客户端侧）：旧服务端的 `members` 快照只有 `{id, nickname}`，
        // 整份覆盖会把 role / cardName / online / 头像一起抹掉。这里按 id 合并，
        // 「帧里没给的字段保留旧值」；服务端把快照字段补全之后就是一次原样替换。
        val merged = mergeMemberSnapshot(roomId, members)
        // Member lists carry backend presence; keep the online set in sync.
        val online = merged.filter { it.online }.map { it.id }
        val offline = merged.filterNot { it.online }.map { it.id }
        if (online.isNotEmpty() || offline.isNotEmpty()) {
            onlineUsers = (onlineUsers + online) - offline.toSet()
        }
        val current = rooms
        val known = current.firstOrNull { it.id == roomId }
        if (known != null) {
            val updated = current.map { if (it.id == roomId) it.copy(members = merged) else it }
            rooms = updated
            cache?.saveRooms(updated)
        }
        val active = activeRoom
        if (active?.id == roomId && active.members != merged) {
            activeRoom = active.copy(members = merged)
        }
        publish()
    }

    /**
     * `members` 快照 / `room_updated` 的成员数组 → 按 id 合并后的成员列表。
     *
     * 三件以前会互相打架的事：
     *  1. **角色**：帧里没有 `role` 键（`WsClient.parseMember` 给的哨兵是空串）时保留
     *     旧值；一个成员都没有旧值时，我自己的角色退回房间上的 `role`（`GET /rooms`
     *     带 viewer 时是权威值），再不行才按 `member`。这一条就是「管理员当场丢入口」
     *     的客户端侧修法（服务端 `publicRoomMembers` 同时也要补，见审计 §3.1）。
     *  2. **群名片**：帧里没给（空串）时保留旧值——否则每次进出群都把名片清掉。
     *  3. **在线状态**：`members` 快照里 `online` 是真的（服务端按连接算）；但
     *     `room_updated` 的 `members[]` **根本没有 online 字段**，所以那条路
     *     [trustOnline] = false，只保留旧值，不把绿点全灭。
     *
     * `deleted` / `uid` / 头像同样是「给了才覆盖」。
     */
    private fun mergeMemberSnapshot(
        roomId: String,
        incoming: List<RoomMember>,
        trustOnline: Boolean = true,
    ): List<RoomMember> {
        val known = rooms.firstOrNull { it.id == roomId }
            ?: activeRoom?.takeIf { it.id == roomId }
        val previous = known?.members.orEmpty().associateBy { it.id }
        val myRoomRole = known?.role.orEmpty()
        return incoming.map { member ->
            val old = previous[member.id]
            // 空串 role = 这份载荷没给角色（见 `WsClient.parseMember` 的哨兵）。
            val roleMissing = member.role.isBlank()
            val role = when {
                !roleMissing -> member.role
                old != null && old.role.isNotBlank() -> old.role
                member.id == myId && myRoomRole.isNotBlank() -> myRoomRole
                else -> RoomMember.ROLE_MEMBER
            }
            member.copy(
                role = role,
                cardName = member.cardName.ifBlank { old?.cardName.orEmpty() },
                online = if (trustOnline && !roleMissing) {
                    member.online
                } else {
                    old?.online ?: member.online
                },
                deleted = member.deleted || old?.deleted == true,
                uid = member.uid ?: old?.uid,
                avatarId = member.avatarId ?: old?.avatarId,
                avatarUrl = member.avatarUrl ?: old?.avatarUrl,
            )
        }
    }

    /** `DELETE /rooms/:id/members/me` — leave a channel/group. */
    suspend fun leaveRoom(roomId: String? = activeRoom?.id): ApiException? {
        val target = roomId ?: return ApiException("NO_ROOM", "当前不在任何房间")
        return try {
            api.leaveRoom(target)
            rooms = rooms.filterNot { it.id == target }
            cache?.saveRooms(rooms)
            if (activeRoom?.id == target) closeRoom()
            null
        } catch (e: ApiException) {
            e
        }
    }

    // -- Group / channel management (backend 1.3.0) --------------------------

    /** `PATCH /rooms/:id` — rename / description / join approval. */
    suspend fun updateRoomInfo(
        name: String? = null,
        description: String? = null,
        joinApproval: Boolean? = null,
    ): ApiException? {
        val room = activeRoom ?: return ApiException("NO_ROOM", "当前不在任何群聊/频道")
        groupBusy = true
        groupError = null
        return try {
            applyRoomUpdated(api.updateRoom(room.id, name = name, description = description, joinApproval = joinApproval))
            null
        } catch (e: ApiException) {
            groupError = e.userMessage()
            e
        } finally {
            groupBusy = false
        }
    }

    /** `PATCH /rooms/:id {defaultPermissions}` — replace the member permission bits. */
    suspend fun updatePermissions(permissions: RoomPermissions): ApiException? {
        val room = activeRoom ?: return ApiException("NO_ROOM", "当前不在任何群聊/频道")
        groupBusy = true
        groupError = null
        return try {
            applyRoomUpdated(api.updateRoom(room.id, defaultPermissions = permissions))
            null
        } catch (e: ApiException) {
            groupError = e.userMessage()
            e
        } finally {
            groupBusy = false
        }
    }

    /** Channel "only admins can post": flips the members' `sendMessages` bit. */
    suspend fun setChannelAdminsOnly(adminsOnly: Boolean): ApiException? {
        val room = activeRoom ?: return ApiException("NO_ROOM", "当前不在任何群聊/频道")
        val current = room.defaultPermissions ?: room.permissionsFor(RoomMember.ROLE_MEMBER)
        return updatePermissions(current.copy(sendMessages = !adminsOnly))
    }

    suspend fun setJoinApproval(required: Boolean): ApiException? = updateRoomInfo(joinApproval = required)

    /** `POST .../promote` — creator only. */
    suspend fun promoteMember(userId: String): ApiException? = changeMemberRole(userId, promote = true)

    /** `POST .../demote` — creator only. */
    suspend fun demoteMember(userId: String): ApiException? = changeMemberRole(userId, promote = false)

    private suspend fun changeMemberRole(userId: String, promote: Boolean): ApiException? {
        val room = activeRoom ?: return ApiException("NO_ROOM", "当前不在任何群聊/频道")
        val nickname = room.member(userId)?.nickname
            ?: return ApiException("MEMBER_NOT_FOUND", "这个成员已不在会话中")
        groupBusy = true
        groupError = null
        return try {
            val updated = if (promote) {
                api.promoteMember(room.id, nickname)
            } else {
                api.demoteMember(room.id, nickname)
            }
            if (updated != null) applyRoomUpdated(updated) else refreshMembers(room.id)
            null
        } catch (e: ApiException) {
            groupError = e.userMessage()
            e
        } finally {
            groupBusy = false
        }
    }

    /** `DELETE /rooms/:id` — creator only. */
    suspend fun deleteActiveRoom(): ApiException? {
        val room = activeRoom ?: return ApiException("NO_ROOM", "当前不在任何群聊/频道")
        groupBusy = true
        groupError = null
        return try {
            api.deleteRoom(room.id)
            removeRoomLocal(room.id)
            null
        } catch (e: ApiException) {
            groupError = e.userMessage()
            e
        } finally {
            groupBusy = false
        }
    }

    /** `POST /rooms/:id/invite-link` — generate or reset the shareable code. */
    suspend fun createInviteLink(reset: Boolean = false): ApiException? {
        val room = activeRoom ?: return ApiException("NO_ROOM", "当前不在任何群聊/频道")
        groupBusy = true
        groupError = null
        return try {
            activeInviteLink = api.createInviteLink(room.id, reset)
            null
        } catch (e: ApiException) {
            groupError = e.userMessage()
            e
        } finally {
            groupBusy = false
        }
    }

    /** `GET /rooms/:id/join-requests` — creator/admin approval queue. */
    suspend fun loadJoinRequests(): ApiException? {
        val room = activeRoom ?: return null
        if (!canManageRoom(room)) return null
        joinRequestsLoading = true
        return try {
            joinRequests = api.joinRequests(room.id)
            null
        } catch (e: ApiException) {
            groupError = e.userMessage()
            e
        } finally {
            joinRequestsLoading = false
        }
    }

    suspend fun approveJoinRequest(requestId: String): ApiException? {
        val room = activeRoom ?: return ApiException("NO_ROOM", "当前不在任何群聊/频道")
        groupBusy = true
        groupError = null
        return try {
            api.approveJoinRequest(room.id, requestId)
            refreshMembers(room.id)
            loadJoinRequests()
            refreshRooms()
            null
        } catch (e: ApiException) {
            groupError = e.userMessage()
            e
        } finally {
            groupBusy = false
        }
    }

    suspend fun rejectJoinRequest(requestId: String): ApiException? {
        val room = activeRoom ?: return ApiException("NO_ROOM", "当前不在任何群聊/频道")
        groupBusy = true
        groupError = null
        return try {
            api.rejectJoinRequest(room.id, requestId)
            loadJoinRequests()
            null
        } catch (e: ApiException) {
            groupError = e.userMessage()
            e
        } finally {
            groupBusy = false
        }
    }

    /** `GET /join/:code` — preview an invite before joining. */
    suspend fun loadJoinPreview(code: String): Pair<JoinPreviewDto?, ApiException?> {
        val trimmed = code.trim()
        if (trimmed.isEmpty()) return null to ApiException("INVALID_PARAMETER", "邀请码为空")
        return try {
            api.joinPreview(trimmed) to null
        } catch (e: ApiException) {
            null to e
        }
    }

    /** `POST /rooms/join` (auto) or `/rooms/join-request` (explicit approval). */
    suspend fun joinByCode(
        code: String,
        message: String? = null,
    ): Pair<JoinResultDto?, ApiException?> {
        val trimmed = code.trim()
        if (trimmed.isEmpty()) return null to ApiException("INVALID_PARAMETER", "邀请码为空")
        return try {
            val result = if (message != null) api.requestJoin(trimmed, message) else api.joinRoom(trimmed)
            if (result.isJoined) refreshRooms()
            result to null
        } catch (e: ApiException) {
            null to e
        }
    }

    /** `GET /rooms/search?q=` — name search for the "加入群聊/频道" dialog. */
    suspend fun searchRooms(query: String): Pair<List<RoomSearchDto>, ApiException?> = try {
        api.searchRooms(query) to null
    } catch (e: ApiException) {
        emptyList<RoomSearchDto>() to e
    }

    /** `POST /rooms/:id/join` (1.8.0) — join/apply by room id from a search hit. */
    suspend fun joinByRoomId(
        roomId: String,
        message: String? = null,
    ): Pair<JoinResultDto?, ApiException?> {
        val trimmed = roomId.trim()
        if (trimmed.isEmpty()) return null to ApiException("INVALID_PARAMETER", "房间 id 为空")
        return try {
            val result = api.joinRoomById(trimmed, message)
            if (result.isJoined) refreshRooms()
            result to null
        } catch (e: ApiException) {
            null to e
        }
    }

    /** `DELETE /users/me {password}` — soft-delete this account (owner must transfer first). */
    suspend fun deleteAccount(password: String): ApiException? = try {
        api.deleteAccount(password)
        null
    } catch (e: ApiException) {
        e
    }

    /** `POST /admin/transfer-owner {nickname}` — owner only. */
    suspend fun transferServerOwner(nickname: String): Pair<ServerOwnerDto?, ApiException?> = try {
        val result = api.transferServerOwner(nickname)
        if (result.ownerId.isNotBlank()) {
            serverOwnerId = result.ownerId
            serverOwnerNickname = result.ownerNickname
        }
        result to null
    } catch (e: ApiException) {
        null to e
    }

    private fun applyRoomUpdated(updated: RoomDto) {
        // The room object does not carry presence; keep the flags we already know.
        val previous = rooms.firstOrNull { it.id == updated.id } ?: activeRoom?.takeIf { it.id == updated.id }
        // `members` 为空有两种可能：这条帧真的没人了，或者这条帧没带成员明细
        // （省流量/低带宽模式、以及只关心名字/权限的推送）。后者绝不能用空列表
        // 覆盖掉已经拉到的成员——否则群成员列表会整块变空、只能手动刷新才回来。
        val incomingMembers = if (updated.members.isEmpty() && previous?.members?.isNotEmpty() == true) {
            previous.members
        } else {
            updated.members
        }
        // 0.1.14：`room_updated` 的成员数组没有 `online`（服务端 `toPublicRoom` 的
        // members[] 不含在线状态），但**有** role/cardName。合并时角色/名片取服务端
        // 新值，在线状态一律保留旧值（和以前那行 `copy(online = …)` 等价，另外把
        // 名片/角色也接住了）。
        val members = mergeMemberSnapshot(updated.id, incomingMembers, trustOnline = false)
        // 角色（我在这个房间是什么身份）：广播版 `room_updated` 的 `role` 是
        // `toPublicRoom(room, null)` → JSON null → 解析成 `member`。以前直接采信，
        // 于是「改个群名/权限」的推送就把管理员降成普通成员、管理入口整块消失（P0）。
        // 现在按「成员数组里我那条 > 直播里的 role > 上一份」的顺序取权威值。
        val myRoleInMembers = members.firstOrNull { it.id == myId }?.role.orEmpty()
        val role = when {
            updated.role != RoomMember.ROLE_MEMBER -> updated.role
            myRoleInMembers.isNotBlank() -> myRoleInMembers
            previous != null && previous.role.isNotBlank() -> previous.role
            else -> updated.role
        }
        val merged = updated.copy(
            role = role,
            members = members,
            memberCount = updated.memberCount ?: previous?.memberCount,
        )
        rooms = if (rooms.any { it.id == merged.id }) {
            rooms.map { if (it.id == merged.id) merged else it }
        } else {
            rooms + merged
        }
        cache?.saveRooms(rooms)
        if (activeRoom?.id == merged.id) activeRoom = merged
        // `room_updated` 里带的 screenProtected 也是权威值（没有单独的 screen_protected
        // 帧的旧后端只靠它），同步进 hub，别让更旧的推送/本机乐观值压着它。
        publishScreenProtection(listOf(merged))
        publish()
    }

    /**
     * 服务端房间对象里的 `screenProtected`（`room_updated` / `GET /rooms`）也是权威值：
     * 同步进 [SecretChatScreenHub]。字段缺失（旧后端 → null）时不动 hub。
     */
    private fun publishScreenProtection(from: List<RoomDto>) {
        from.forEach { room ->
            room.screenProtected?.let { enabled -> SecretChatScreenHub.publish(room.id, enabled) }
        }
    }

    private fun removeRoomLocal(roomId: String) {
        rooms = rooms.filterNot { it.id == roomId }
        cache?.saveRooms(rooms)
        if (activeRoom?.id == roomId) closeRoom()
        if (activeInviteLink?.roomId == roomId) activeInviteLink = null
        joinRequests = emptyList()
    }

    // -- Open one room --------------------------------------------------------

    /**
     * **同步**选中一个会话：右栏立刻切过去，不等草稿、不等网络。
     *
     * 为什么需要它：`openRoom` 是 suspend，宿主只能 `launch` 它；在协程真正跑到
     * 第一行之前，双栏的右栏看到的还是 `activeRoom == null`，于是先画一帧「选一个
     * 会话开始聊天」的空状态、活跃值到了再换成会话——这就是用户看到的
     * 「点好友 → 消息闪一下就没了 / 右边还是空，再点一次才有」。
     *
     * 现在约定：**同一次点击**在事件处理里同步调用 [selectRoom]（右栏一次就位），
     * 之后宿主再 `launch { openRoom(room) }` 只做网络部分。状态仍然只有
     * [activeRoom] 这一个源，不引入任何 `detailVisible` 之类的第二份状态。
     */
    fun selectRoom(room: RoomDto) {
        val current = activeRoom
        if (current?.id == room.id) {
            // 同一个会话被再次选中：**不清空时间线**（清空正是「点一下消息没了、
            // 再点一下才回来」的来源），也不取消正在跑的那次加载。只做两件事：
            //  1) 换成最新的房间对象（列表刷新后 name / members / 权限会变新）；
            //  2) 这一间还没加载成功过的话，把「加载中 / 失败」摆正，等宿主重试。
            //     —— 旧实现这里直接 return，于是「第一次点击被丢弃」以后再也补
            //     不回来（用户只能先切到别的会话，也就是真机上的「切两次才有」）。
            //
            // 列表对象可能是 compact 的（没有 members）：不能用它把已经拉到的
            // 成员明细盖成空，否则一点会话就「群成员列表突然空了」。
            activeRoom = if (room.members.isEmpty() && current.members.isNotEmpty()) {
                room.copy(members = current.members, memberCount = room.memberCount ?: current.memberCount)
            } else {
                room
            }
            if (loadedRoomId != room.id) {
                historyError = null
                historyLoading = serverMessages.isEmpty()
            }
            publish()
            return
        }
        // 切走之前先把上一条草稿写出：此刻 activeRoom 还是旧房间，草稿不会串房间。
        // 不等待网络（本地副本已经在 stageDraft 时落盘），打开房间不被拖慢。
        flushDraftAsync()
        loadGeneration += 1
        activeRoom = room
        // 上一个房间的草稿快照到此为止；openRoom 里 restoreDraft 会按这个房间重新发布。
        draftSnapshot = null
        clearTimeline("select-switch:2156")
        pinnedById.clear()
        historyCursor = 0L
        historyError = null
        canLoadMoreHistory = false
        messages = emptyList()
        pinned = emptyList()
        joinRequests = emptyList()
        activeInviteLink = null
        groupError = null
        // 换会话：上一间的「能不能加密」不能留着当这一间的（首发一帧才不会闪）。
        roomEncryption = RoomEncryption.Unavailable
        clearUnread(room.id)
        // 缓存优先：老会话的正文在这一次同步调用里就画出来（不留空白帧）。
        val cached = cache?.loadMessages(room.id).orEmpty()
        if (cached.isNotEmpty()) {
            serverMessages.addAll(cached.map { it.toUi() })
            historyCursor = cached.maxOf { it.seq }
        }
        // 没有任何缓存时明确进入「加载中」，而不是让聊天页显示「还没有消息」。
        historyLoading = cached.isEmpty()
        publish()
    }

    /**
     * Opens a room: cached messages are painted synchronously first, then only
     * the messages after the local `lastSeq` are fetched (`afterSeq`).
     *
     * 只做网络部分（宿主可以先 [selectRoom] 让右栏就位，再调这里）。
     */
    /**
     * 清空某个会话的聊天记录：服务端删 + 本机缓存/时间线一起清。
     * 返回 null 表示成功，否则是给用户看的错误。
     */
    suspend fun clearHistory(room: RoomDto): ApiException? {
        val error = try {
            api.clearRoomHistory(room.id)
            null
        } catch (e: ApiException) {
            e
        } catch (e: Exception) {
            ApiException("CLEAR_FAILED", e.message ?: "清空聊天记录失败")
        }
        if (error != null) return error
        cache?.clearMessages(room.id)
        if (activeRoom?.id == room.id) {
            clearTimeline("clearHistory")
            pinnedById.clear()
            historyCursor = 0L
            canLoadMoreHistory = false
            loadedRoomId = room.id
            publish()
        }
        previews = previews - room.id
        publish()
        return null
    }

    suspend fun openRoom(room: RoomDto): ApiException? {
        // 旧调用方（通知点击、重试、迁移跳转）：补一次同步选中再走网络部分。
        if (activeRoom?.id != room.id) selectRoom(room)
        return loadSelectedRoom(room)
    }

    /**
     * 这一间是不是**还没**加载成功（或者上一次失败了）。
     *
     * 宿主用它把「点已选中的那一行」从「什么都不做」改成「重试」：
     * 以前 `activeRoom == room` 就直接 return，于是被丢掉的那一次永远补不回来。
     */
    fun needsLoad(roomId: String?): Boolean {
        val id = roomId ?: return false
        return loadedRoomId != id || historyError != null
    }

    /**
     * 用户点「重试」或再点同一个会话：**强制**把当前会话重来一次。
     *
     * 和 [loadSelectedRoom] 的区别只在语义：这里允许在「已经成功过」之后重来
     * （历史可能落后了），并且会先把错误清掉，界面立刻回到「加载中」而不是
     * 停在上一条错误上。
     */
    suspend fun retrySelectedRoom(): ApiException? {
        val room = activeRoom ?: return null
        historyError = null
        if (serverMessages.isEmpty()) historyCursor = 0L
        historyLoading = serverMessages.isEmpty()
        publish()
        AppLog.event("ROOM", "retry open room=${room.id}")
        return loadSelectedRoom(room)
    }

    /**
     * 宿主路径：**已经**用 [selectRoom] 同步选中了这一间，这里只做网络部分。
     *
     * 为什么要分开：`selectRoom` 在事件处理里同步执行，`openSelected` 在协程里
     * 执行。连点两行时两个协程会先后开跑，A 的 open 绝不能把已经选中的 B 抢回来
     * ——所以这里先校验「现在选中的还是不是我」，不是就直接作废。
     *
     * 同一个会话已经有一次打开在跑时，**等它**而不是再发一份：真机上连点/重复投放
     * 的点击以前会互相顶掉（后一次把前一次的 `loadGeneration` 顶掉，两次都白跑）。
     */
    suspend fun loadSelectedRoom(room: RoomDto): ApiException? {
        if (activeRoom?.id != room.id) return null
        val running = openInFlight
        if (running != null && openInFlightRoomId == room.id) {
            AppLog.event("ROOM", "open join room=${room.id}")
            return running.await()
        }
        val request = CompletableDeferred<ApiException?>()
        openInFlight = request
        openInFlightRoomId = room.id
        var result: ApiException? = null
        try {
            result = openSelected(room)
            return result
        } finally {
            if (openInFlightRoomId == room.id) {
                openInFlight = null
                openInFlightRoomId = null
            }
            request.complete(result)
        }
    }

    private suspend fun openSelected(room: RoomDto): ApiException? {
        // 上一个房间的草稿快照到此为止；下面 restoreDraft 会按这个房间重新发布。
        draftSnapshot = null
        // 1) Local cache first: no loading screen for known conversations.
        // `selectRoom` 已经画过一次缓存（宿主先选中再调这里），只有它没画过
        // （旧调用方 / 缓存为空）时才在这里补——否则同一条会进两次列表。
        if (serverMessages.isEmpty()) {
            val cached = cache?.loadMessages(room.id).orEmpty()
            if (cached.isNotEmpty()) {
                serverMessages.addAll(cached.map { it.toUi() })
                historyCursor = cached.maxOf { it.seq }
                historyLoading = false
            }
        }
        // 省流量模式（`GET /rooms?compact=1`）的列表不带成员：先进房间把全量成员
        // 拉回来。E2EE 的 `isCreator` / `memberIds`（房间密钥 bootstrap 与轮换）都
        // 读 `room.members`，没有成员的话私密聊天在这台设备上是"缺钥匙"状态。
        // 只在成员为空时多这一次请求；拉到了后面就不用再拉。
        var membersPrefetched = false
        if (room.members.isEmpty()) {
            membersPrefetched = refreshMembers(room.id) == null
        }
        val opened = if (membersPrefetched) {
            rooms.firstOrNull { it.id == room.id } ?: activeRoom ?: room
        } else {
            room
        }
        // 只有私密聊天（或老版本遗留的加密房间）才需要房间密钥；普通聊天完全不碰
        // E2EE 接口（服务器对这类房间的 /keys 返回 409 NOT_E2EE）。
        roomEncryption = if (roomNeedsEncryption(opened)) {
            try {
                // 0.1.12：进私密聊天时如果本机连身份密钥都没有，先把身份补上
                // （0.1.11 这里直接 `identity ?: return Unavailable`，于是整份用户
                // 日志里一次 `GET /rooms/:id/keys` 都没有）。
                if (e2ee != null && !e2eeAvailable) {
                    runCatching { ensureEncryptionReady(reloadActiveRoom = false) }
                }
                // 「能领就领」：每次进私密聊天都向服务器要一次自己的全部 epoch 包裹
                // 密钥（服务器可能刚刚补发过）。领不到不算错误：历史照常加载，单条
                // 消息自己显示占位。ensureRoom 已经包含一次 key 拉取，只有它没成功时
                // 才额外再拉一轮（比如房主还没回填，但服务器已经给我们补发了）。
                val ensured = e2ee?.ensureRoom(opened) ?: RoomEncryption.Unavailable
                if (ensured == RoomEncryption.Active) {
                    ensured
                } else if (e2ee?.syncCurrentEpoch(opened) == true &&
                    e2ee.roomEncryption(opened.id) == RoomEncryption.Active
                ) {
                    RoomEncryption.Active
                } else {
                    RoomEncryption.Unavailable
                }
            } catch (e: Exception) {
                RoomEncryption.Unavailable
            }
        } else {
            RoomEncryption.Unavailable
        }
        // 缓存里可能躺着上次「读不到」的占位：这次钥匙到手了就整段重拉，
        // 否则换设备后即使服务器已经把密钥发过来，界面还是旧占位。
        if (roomEncryption == RoomEncryption.Active &&
            isSecretRoom(opened.id) &&
            serverMessages.any { it.isLockedCipherRow() }
        ) {
            clearTimeline("e2ee-locked:2316")
            historyCursor = 0L
            messages = emptyList()
        }
        publish()
        // 0.1.5 草稿：优先服务端（同账号跨设备共享），断网回落本机副本。
        // 只发布给宿主写输入框；会话列表预览不读草稿。单独一条协程，不挡历史加载，
        // 房间被切走时 restoreDraft 自己会放弃。
        draftScope.launch { restoreDraft(room.id) }
        // 2) Incremental sync from the local cursor (0 for a brand-new room).
        //
        // **generation 必须在这一次网络调用前才取**：上面 `refreshMembers()` 和
        // `ensureRoom()` 各是一次网络往返（私密聊天要拉 keys，慢的时候几秒），
        // 以前在函数入口就取了快照，于是这期间任何一次点击/关闭都会让下面这次
        // `loadHistory` 在 `generation != loadGeneration` 处**静默作废**——不设
        // 错误、不复位 `historyLoading`，界面停在骨架/空列表，而且再点同一行
        // 还会被去重逻辑吞掉。这才是真机上「第一次点必然空，切两次才有」的根因。
        val generation = loadGeneration
        val error = loadHistory(auto = true, generation = generation)
        // 加载期间用户可能已经点到别的会话：后面的副作用（置顶/成员/已读/回执）
        // 全部是针对「这一间」的，房间变了就立刻收手，否则会把 A 的置顶/已读
        // 写到 B 的界面上（用户看到的「切过去以后数据是上一个会话的」）。
        if (activeRoom?.id != room.id || generation != loadGeneration) return error
        loadPinned(room.id)
        // 成员在上面的预取里已经拉过（compact 列表），别在一个房间里拉两次。
        if (!membersPrefetched) refreshMembers(room.id)
        refreshReceipts(room.id)
        refreshPresence(room.id)
        reportRead(room.id)
        return error
    }

    fun closeRoom() {
        loadGeneration += 1
        historyLoading = false
        activeRoom = null
        loadedRoomId = null
        clearTimeline("closeRoom:2353")
        pinnedById.clear()
        messages = emptyList()
        pinned = emptyList()
        historyCursor = 0L
        historyError = null
        canLoadMoreHistory = false
        roomEncryption = RoomEncryption.Unavailable
    }

    /**
     * 「继续加载历史消息」按钮：用 `beforeSeq` **反向**翻一页（往旧）。
     *
     * 服务端 0.1.13+ 之前只有 `afterSeq`，UI 只能「从最老往前推」，按钮点一次就往后
     * 翻一段、把已经看过的又拉一遍；现在从本机最老一条的 seq 往前取一页，天然不会
     * 重复，也真的能一路翻到房间的第一条。
     */
    suspend fun loadMoreHistory(): ApiException? = loadOlderHistory()

    /**
     * 反向翻页（往旧）一页。
     *
     * 游标就是**本机时间线里最老那一条的 seq**（没有行时用 0 = 服务端「上界不限」，
     * 拿最新一页）。`hasMore` 为 false 或这一页装不满 → 翻到底了。
     */
    private suspend fun loadOlderHistory(
        auto: Boolean = false,
        generation: Long = loadGeneration,
    ): ApiException? {
        val room = activeRoom ?: return null
        if (generation != loadGeneration) return null
        if (historyLoading) return null
        historyLoading = true
        historyError = null
        return try {
            var pages = 0
            while (true) {
                val limit = if (pages == 0) DataSaver.initialHistoryLimit() else pageSize()
                val cursor = oldestLoadedSeq()
                val page = api.messagesBefore(room.id, beforeSeq = cursor, limit = limit)
                // 用户在请求飞行途中换了房间：这一页不再属于当前时间线。
                if (activeRoom?.id != room.id || generation != loadGeneration) return null
                if (page.messages.isNotEmpty() && page.firstSeq <= 0L) {
                    // 老服务端不认 `beforeSeq`（非空页却没有 `firstSeq`）：它回的是「最老的一页」，
                    // 按它往旧翻只会把同一段重复并进来。没有安全的方向就收手，按钮消失。
                    AppLog.event("ROOM", "older history unsupported room=${room.id}")
                    canLoadMoreHistory = false
                    break
                }
                val before = serverMessages.size
                mergePageBackward(page, previousOldest = cursor)
                pages += 1
                val full = page.messages.size >= limit
                // 服务端说「更早的还有」并且这一页真的装满了 → 还能继续翻。
                val more = page.hasMore && full && serverMessages.size > before
                canLoadMoreHistory = more
                if (!more) break
                if (pages >= MAX_AUTO_PAGES) break
                if (!auto) break
            }
            publish()
            if (activeRoom?.id == room.id && generation == loadGeneration) {
                loadedRoomId = room.id
            }
            null
        } catch (e: ApiException) {
            historyError = e.userMessage()
            publish()
            e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            historyError = e.message?.takeIf { it.isNotBlank() } ?: "消息加载失败，请重试"
            publish()
            AppLog.event("ROOM", "older history failed room=${room.id}: ${e.message}")
            null
        } finally {
            if (generation == loadGeneration) historyLoading = false
        }
    }

    /** 本机时间线里最老一条的 seq（0 = 还没有任何行 → 反向第一页取最新的一段）。 */
    private fun oldestLoadedSeq(): Long =
        serverMessages.asSequence().map { it.seq }.filter { it > 0L }.minOrNull() ?: 0L

    private suspend fun loadHistory(
        auto: Boolean,
        generation: Long = loadGeneration,
    ): ApiException? {
        val room = activeRoom ?: return null
        // A newer openRoom() must win: never let a stale page land in the new
        // room's list (the old early-return on `historyLoading` could also leave
        // a freshly opened room blank when a previous load was still running).
        if (generation != loadGeneration) return null
        historyLoading = true
        historyError = null
        return try {
            var pages = 0
            // 本机已经有这一间的行（缓存 / 上一次打开留下的）：先按 `afterSeq` 追平
            // **新**消息（一页页往后，直到装不满或到上限）。
            //
            // 本机一行都没有（新设备 / 刚清过缓存）：**从最新一页开始往旧翻**
            // （`beforeSeq=0` → 尾部）。以前没有 `beforeSeq`，只能「跳到最后一段」
            // 逼近（直接把游标挪到 `lastSeq - 3 页`），新会话首开只显示最近约 150 条，
            // 中间那段永远读不到。现在不需要跳页了：尾部一页页往旧翻，用户点
            // 「继续加载历史消息」也接着这条反向路走。
            // 缓存里的名片行如果是「旧版本写进去的」（kind=card 但没有 cardUser），
            // 只按 afterSeq 追平永远刷不到它们——气泡会渲染成空白，
            // 用户看到的就是「消息没了」。检测到这种行就改走尾部重取，
            // merge 会按 id 用服务端的新行覆盖旧的。
            val needsCardRefresh = serverMessages.any { row ->
                row.kind == "card" && row.cardUser == null && row.seq > 0
            }
            val startFromTail = serverMessages.isEmpty() || needsCardRefresh
            // 老服务端（< 0.1.13+）不认 `beforeSeq`：请求被忽略时回的是「最老的一页」，
            // 而不是尾部。识别到这种情况就**退回到老的跳页策略**（`afterSeq` + 跳一段），
            // 宁可少几页，也不能把「最老的一页」当成「最新一页」画给用户。
            var legacyPaging = false
            var jumpedToTail = false
            while (true) {
                // 首次进房间先按 `DataSaver.initialHistoryLimit()`（低带宽 30 / 正常 50），
                // 之后每页按 `DataSaver.pageSize(lastRtt())`（慢网 30 / 快网 100）。
                val limit = if (pages == 0) DataSaver.initialHistoryLimit() else pageSize()
                val before = serverMessages.size
                if (startFromTail && !legacyPaging) {
                    val cursor = oldestLoadedSeq()
                    val page = api.messagesBefore(room.id, beforeSeq = cursor, limit = limit)
                    // The user may have switched rooms while the call was in flight.
                    if (activeRoom?.id != room.id || generation != loadGeneration) return null
                    // 新服务端：非空页一定带 `firstSeq`（>0）。老服务端忽略了 `beforeSeq`，
                    // 回的是 `afterSeq=0` 那一页（最老的一段）且没有 `firstSeq`。
                    if (cursor == 0L && page.messages.isNotEmpty() && page.firstSeq <= 0L) {
                        legacyPaging = true
                        pages += 1
                        // 跳页目标按**合并前**的游标算（与 0.1.9 的老逻辑一致）。
                        val jumpTo = if (page.lastSeq > historyCursor + limit * 6L) {
                            (page.lastSeq - limit * 3L).coerceAtLeast(0L)
                        } else {
                            null
                        }
                        mergePage(page, pageIsFull = page.messages.size >= limit)
                        if (jumpTo != null && jumpTo > historyCursor) {
                            jumpedToTail = true
                            historyCursor = jumpTo
                            AppLog.event("ROOM", "history legacy jump room=${room.id} after=${historyCursor}")
                        }
                        if (!jumpedToTail && page.messages.size < limit) {
                            canLoadMoreHistory = false
                            break
                        }
                        canLoadMoreHistory = true
                        if (pages >= MAX_AUTO_PAGES || !auto) break
                        continue
                    }
                    mergePageBackward(page, previousOldest = cursor)
                    pages += 1
                    val full = page.messages.size >= limit
                    val more = page.hasMore && full && serverMessages.size > before
                    canLoadMoreHistory = more
                    if (!more) break
                } else {
                    val page = fetchHistoryPage(room.id, historyCursor, limit)
                    if (activeRoom?.id != room.id || generation != loadGeneration) return null
                    if (page == null) {
                        // 304：这一页和内存里已经合并过的那一页一字不差。不重解析、不覆盖
                        // 时间线（也不动 historyCursor），当作"后面没有新东西"收尾。
                        canLoadMoreHistory = false
                        break
                    }
                    mergePage(page, pageIsFull = page.messages.size >= limit)
                    pages += 1
                    if (page.messages.size < limit) {
                        canLoadMoreHistory = false
                        break
                    }
                    canLoadMoreHistory = true
                }
                if (pages >= MAX_AUTO_PAGES) break
                if (!auto) break
            }
            publish()
            // 这一间到此**真的加载成功了**（哪怕这一页是空的）：宿主据此知道
            // 「再点同一行不用重来」，而没走到这一行的会话（被顶掉 / 失败 / 取消）
            // 保持 `loadedRoomId` 不等于它 → 下一次点击会重试而不是被吞掉。
            if (activeRoom?.id == room.id && generation == loadGeneration) {
                loadedRoomId = room.id
            }
            reportRead(room.id)
            null
        } catch (e: ApiException) {
            historyError = e.userMessage()
            if (loadedRoomId == room.id) loadedRoomId = null
            publish()
            e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 解析/本地存储之类的意外：也要让用户看见 + 能重试，而不是一片空白。
            historyError = e.message?.takeIf { it.isNotBlank() } ?: "消息加载失败，请重试"
            if (loadedRoomId == room.id) loadedRoomId = null
            publish()
            AppLog.event("ROOM", "history failed room=${room.id}: ${e.message}")
            null
        } finally {
            if (generation == loadGeneration) historyLoading = false
        }
    }

    /** 一页拉多少条：低带宽模式固定 30，否则按最近一次请求的 RTT 自适应。 */
    private fun pageSize(): Int = DataSaver.pageSize(api.lastRtt())

    /**
     * 拉一页历史，带 `ETag`/`If-None-Match`；**304 时返回 null**（调用方不重解析、
     * 不覆盖内存里的时间线）。
     *
     * 只有内存里已经有这个房间的行（[serverMessages] 非空）才带校验器：打开房间
     * 时时间线是空的，这一页必须真的拿到正文，否则 304 会让界面空白一屏。
     */
    private suspend fun fetchHistoryPage(
        roomId: String,
        afterSeq: Long,
        limit: Int,
    ): MessagesPage? {
        val etagKey = historyEtagKey(roomId, afterSeq, limit)
        val etag = if (serverMessages.isEmpty()) null else DataSaver.validators.etagOf(etagKey)
        val page = api.messagesIfChanged(roomId, afterSeq = afterSeq, limit = limit, etag = etag)
        if (page.notModified) {
            AppLog.event("NET", "history 304 room=$roomId after=$afterSeq limit=$limit")
            // 304 说明这一页和上次一模一样：这次不重新解析、不覆盖时间线。但也把
            // 校验器丢掉——下一次真的需要这一页的正文时（重开房间、本地缓存写失败）
            // 走一次 200 拿全量，别让界面因为"省流量"少几屏。
            DataSaver.validators.store(etagKey, null)
            return null
        }
        DataSaver.validators.store(etagKey, page.etag)
        return page.value
    }

    /** 历史页 ETag 的 key：房间 + 游标 + 页大小（不同游标是不同页，不能共用校验器）。 */
    private fun historyEtagKey(roomId: String, afterSeq: Long, limit: Int): String =
        "messages:$cursorScope:$roomId:$afterSeq:$limit"

    /**
     * Incremental catch-up for every cached room (startup / reconnect / refresh).
     *
     * 同样走 [MessageCatchUp]：后台房间也会遇到「整段 seq 被删除 / 只对别人可见」，
     * 旧循环的 `if (page.messages.isEmpty()) break` 会让这些房间每次刷新都重下同一段。
     * 这里只写缓存与列表预览，不动打开中的时间线。
     */
    private suspend fun syncAllRooms() {
        val activeId = activeRoom?.id
        rooms.forEach { room ->
            if (room.id == activeId) return@forEach
            // 后台房间用「兜底通告的游标」也安全：通告不代表下载，用户真正打开
            // 房间时 openRoom 会从缓存位置把整段历史补回来。
            val since = maxOf(
                catchUpEngine.cursorFor(room.id),
                cache?.localLastSeq(room.id) ?: 0L,
            )
            try {
                catchUpEngine.run(
                    roomId = room.id,
                    sinceSeq = since,
                    onPage = { page, _ ->
                        val mapped = mapBackgroundPage(room, page)
                        cache?.saveMessages(
                            mapped.filter { it.seq > 0 && it.status == MessageStatus.Sent }
                                .map { it.toCached() },
                        )
                        mapped.lastOrNull()?.let { previews = previews + (room.id to it) }
                        refreshUnreadFromCache(room.id)
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: ApiException) {
                // One offline room must not break the rest of the list refresh.
            }
        }
        SyncProgress.clear()
    }

    /**
     * 未打开房间的一页：只做「能解就解」，解不开也不弹窗。
     *
     * 后台房间需要它们自己的 epoch 密钥再映射，否则一条密文占位会被当成预览写进
     * 缓存、并在打开该房间时继续显示。普通聊天没有房间密钥，直接跳过这一段。
     */
    private suspend fun mapBackgroundPage(room: RoomDto, dtos: List<MessageDto>): List<Message> {
        var mapped = dtos.map { it.toUi() }
        if (mapped.any { it.decryptionPending } && roomNeedsEncryption(room) &&
            e2ee?.syncCurrentEpoch(room) == true
        ) {
            mapped = dtos.map { it.toUi() }
        }
        return mapped
    }

    /** 把一页真正拿到手的消息并进当前时间线；返回映射后的行（顺序与页内一致）。 */
    private suspend fun mergeIncoming(dtos: List<MessageDto>): List<Message> {
        val incoming = mapDtos(dtos)
        // A page that already contains our own row is proof of delivery: the
        // queue row can go even when the original POST response was lost.
        incoming.forEach { message -> ackDelivered(message.clientMsgId) }
        val before = serverMessages.size
        val merged = ChatTimeline.merge(serverMessages.toList(), incoming)
        AppLog.event(
            "CHAT",
            "mergeIncoming room=${activeRoom?.id ?: "-"} before=$before incoming=${incoming.size} merged=${merged.size}" +
                " session=${System.identityHashCode(this)} list=${System.identityHashCode(serverMessages)}" +
                " mergedList=${System.identityHashCode(merged)}",
        )
        clearTimeline("mergeIncoming:2658")
        serverMessages.addAll(merged)
        AppLog.event(
            "CHAT",
            "mergeIncoming after-addAll rows=${serverMessages.size}" +
                " list=${System.identityHashCode(serverMessages)} sameMerged=${serverMessages === merged}",
        )
        val persistable = incoming.filter { it.seq > 0 && it.status == MessageStatus.Sent }
        cache?.saveMessages(persistable.map { it.toCached() })
        incoming.lastOrNull()?.let { previews = previews + (it.roomId to it) }
        return incoming
    }

    /**
     * 把**反向**翻来的一页并进时间线（`beforeSeq` 路径）。
     *
     * 和 [mergePage] 的区别：反向页是「比本机现有内容更旧的一段」，所以：
     *  - 不能再用 `page.lastSeq` 当游标去「往前推」（那会把还没读到的中间段跳过）；
     *    抓新消息用的 [historyCursor] 只在**第一次**从尾部拉（`previousOldest == 0`）
     *    时直接推到房间末尾——那时候本机时间线就是从 `firstSeq` 连到 `lastSeq`，
     *    中间没有洞；
     *  - 合并本身还是走 [mergeIncoming]（按 seq 排序、按 id 去重、写缓存），
     *    所以和实时帧/已读位置不会打架。
     */
    private suspend fun mergePageBackward(page: MessagesPage, previousOldest: Long) {
        mergeIncoming(page.messages)
        if (previousOldest == 0L && page.lastSeq > 0L) {
            historyCursor = maxOf(historyCursor, page.lastSeq)
        }
    }

    private suspend fun mergePage(page: MessagesPage, pageIsFull: Boolean) {
        val incoming = mergeIncoming(page.messages)
        val lastRow = incoming.maxOfOrNull { it.seq } ?: 0L
        // 游标 = **本页最后一条**。以前直接用 `page.lastSeq`（房间最新 seq），
        // 第一页装满时游标会一下跳到房间末尾，中间那一大段永远读不到：新设备
        // （本机没有缓存）进一个老群，看到的永远是最老的 50 条，最新的消息怎么
        // 点「继续加载」都不出来。装满的一页说明后面还有，只能前进到 lastRow；
        // 没装满 = 已经到底，这时 `lastSeq` 才可信。
        historyCursor = if (pageIsFull && lastRow > 0L) {
            maxOf(historyCursor, lastRow)
        } else {
            maxOf(historyCursor, page.lastSeq, lastRow)
        }
    }

    /**
     * Maps server messages to UI rows, decrypting E2EE payloads.
     *
     * When a payload's epoch key is still missing (e.g. another member just
     * rotated while we were offline), the current epoch is fetched from the
     * server and the page is mapped once more. Rows that stay undecryptable are
     * shown as "无法解密此消息" instead of crashing.
     */
    private suspend fun mapDtos(dtos: List<MessageDto>): List<Message> {
        var mapped = dtos.map { it.toUi() }
        if (mapped.any { it.decryptionPending }) {
            // Sync the room the page belongs to (not just the open room): the
            // pinned/history fetch can target a room that is not on screen.
            val roomId = dtos.firstOrNull()?.roomId
            val room = rooms.firstOrNull { it.id == roomId } ?: activeRoom
            // 只有私密聊天（或历史加密房间）才值得为这一页同步密钥。
            if (room != null && roomNeedsEncryption(room) && e2ee?.syncCurrentEpoch(room) == true) {
                mapped = dtos.map { it.toUi() }
            }
        }
        // 解不开的消息**不弹任何对话框**：每条自己显示占位文案（私密聊天可点重试），
        // 整屏始终有内容。新设备登录时服务器可能还没把密钥发到这台设备，这不是错误。
        return mapped.map { message -> settleCipherRow(message) }
    }

    /**
     * 解不开的历史密文怎么显示（用户要求：普通聊天里静默，不出现「正在获取密钥」）。
     *
     *  - 普通聊天/群/频道：正文统一成「历史加密消息」，不再挂红色「无法解密」标记；
     *  - 私密聊天：正文「这条消息用另一台设备的密钥加密，在这台设备上读不到」+ 红色标记
     *    （聊天页顶部另有一条「这台设备没有此私密聊天的密钥」+「申请补发」）。
     */
    private fun settleCipherRow(message: Message): Message {
        if (!message.decryptionPending) return message
        return if (isSecretRoom(message.roomId)) {
            message.copy(
                decryptionPending = false,
                decryptFailed = true,
                text = E2eeAccount.SECRET_MESSAGE_LOCKED_TEXT,
            )
        } else {
            message.copy(
                decryptionPending = false,
                decryptFailed = false,
                text = E2eeAccount.HISTORY_CIPHER_TEXT,
            )
        }
    }

    private suspend fun loadPinned(roomId: String) {
        try {
            val list = api.pinnedMessages(roomId)
            pinnedById.clear()
            mapDtos(list).forEach { ui ->
                pinnedById[ui.id] = ui
            }
            publish()
        } catch (e: ApiException) {
            notices.tryEmit("置顶消息加载失败：${e.userMessage()}")
        }
    }

    // -- Drafts (0.1.5, synced across the account's devices) ------------------

    /**
     * 输入框内容变化（每次按键调用）。
     *
     * 本机副本**立即**落盘（进程被杀 / 断网也能恢复）；服务端上传延迟
     * [DRAFT_DEBOUNCE_MS]，切会话或离开聊天页时由 [flushDraft] 立刻补发。
     * 空文本表示清空草稿（发送成功后由 [clearDraft] 处理）。
     */
    fun stageDraft(text: String) {
        val roomId = activeRoom?.id ?: return
        stagedDraftRoomId = roomId
        stagedDraftText = text
        stagedDraftAt = System.currentTimeMillis()
        draftStore?.put(roomId, text, stagedDraftAt)
        draftJob?.cancel()
        draftJob = draftScope.launch {
            delay(DRAFT_DEBOUNCE_MS)
            pushDraft(roomId, text)
        }
    }

    /**
     * 立即把还没上传的草稿写进服务端（返回列表 / 退到后台时调用，宿主可以等它）。
     *
     * 打开新房间走 [flushDraftAsync]：那时 [activeRoom] 还是旧房间，草稿不会串房间。
     */
    suspend fun flushDraft() {
        draftJob?.cancel()
        draftJob = null
        val roomId = stagedDraftRoomId ?: return
        pushDraft(roomId, stagedDraftText)
    }

    /** [flushDraft] 的不等待版本：打开新房间时用，别让网络把切换拖慢。 */
    private fun flushDraftAsync() {
        draftJob?.cancel()
        draftJob = null
        val roomId = stagedDraftRoomId ?: return
        val text = stagedDraftText
        draftScope.launch { pushDraft(roomId, text) }
    }

    /**
     * 宿主离开聊天页时调用（`onDispose`）：不等待网络、不依赖宿主的 scope，
     * 把还没上传的草稿尽快发出去。本地副本在 [stageDraft] 时已经落盘。
     */
    fun requestDraftFlush() {
        flushDraftAsync()
    }

    /**
     * 清掉一个房间的草稿：本机副本 + 服务端（同账号其它设备收到 WS `draft` with null）。
     * 发送成功后调用，避免“上次没发出去的文字”在另一台设备上复活。
     */
    fun clearDraft(roomId: String) {
        draftStore?.clear(roomId)
        if (stagedDraftRoomId == roomId) {
            stagedDraftRoomId = null
            stagedDraftText = ""
        }
        if (draftSnapshot?.roomId == roomId) draftSnapshot = null
        draftJob?.cancel()
        draftJob = null
        draftScope.launch { pushDraft(roomId, "") }
    }

    /**
     * 进入会话时恢复草稿：**优先服务端**（同账号所有设备共享），断网才用本机副本。
     *
     * 两边都有时按 `updatedAt` 取新的；本机更新（离线期间写过、PUT 还没成功）就
     * 顺手补传一次。只在房间仍是当前打开的房间时才发布，避免串房间。
     */
    private suspend fun restoreDraft(roomId: String) {
        val local = draftStore?.get(roomId)
        if (draftSyncSupported == false) {
            // 旧服务器：没有草稿接口，只能回到本机副本。
            local?.let { emitDraft(roomId, it.text, it.updatedAtMillis, fromOtherDevice = false) }
            return
        }
        var remote: DraftDto? = null
        try {
            remote = api.roomDraft(roomId)
            draftSyncSupported = true
        } catch (e: ApiException) {
            if (e.isUnsupportedEndpoint) draftSyncSupported = false
        } catch (_: Exception) {
            // 断网/超时：下面回落本机副本。
        }
        if (activeRoom?.id != roomId) return
        val remoteMillis = ReadTracker.epochMillis(remote?.updatedAt)
        val chosenText: String?
        val chosenAt: Long
        when {
            remote != null && (local == null || remoteMillis >= local.updatedAtMillis) -> {
                chosenText = remote.text
                chosenAt = remoteMillis
            }

            local != null -> {
                chosenText = local.text
                chosenAt = local.updatedAtMillis
            }

            else -> {
                chosenText = null
                chosenAt = 0L
            }
        }
        if (chosenText != null && chosenText.isNotBlank()) {
            draftStore?.put(roomId, chosenText, chosenAt)
            // 服务端那份就是“已同步”的基准，别在打开房间时又 PUT 回去。
            lastPushedDraft[roomId] = chosenText
            emitDraft(roomId, chosenText, chosenAt, fromOtherDevice = false)
        }
        // 本机副本比服务端新（离线写、PUT 失败过）：补传一次。
        // 服务端明确没有草稿（remote == null）时，本机有内容就以本机为准补传。
        val serverAnswered = remote != null || draftSyncSupported == true
        if (local != null && serverAnswered && local.updatedAtMillis > remoteMillis) {
            lastPushedDraft.remove(roomId)
            pushDraft(roomId, local.text)
        }
    }

    /** 另一台设备改了草稿（服务端只推给其它设备）：写本机副本 + 通知宿主更新输入框。 */
    private fun onRemoteDraft(event: ServerEvent.Draft) {
        if (event.roomId.isBlank()) return
        if (event.userId.isNotBlank() && event.userId != myId) return
        val text = event.text.orEmpty()
        val at = ReadTracker.epochMillis(event.updatedAt).takeIf { it > 0L }
            ?: System.currentTimeMillis()
        if (text.isBlank()) {
            draftStore?.clear(event.roomId)
            lastPushedDraft[event.roomId] = ""
        } else {
            draftStore?.put(event.roomId, text, at)
            // 这条是别人写的：记成“已同步”，避免本机再把它 PUT 回去造成来回覆盖。
            lastPushedDraft[event.roomId] = text
        }
        // 只有当前打开的会话才需要宿主立刻改输入框；其它房间等打开时再恢复。
        if (activeRoom?.id == event.roomId) {
            emitDraft(event.roomId, text, at, fromOtherDevice = true)
        }
    }

    private fun emitDraft(
        roomId: String,
        text: String,
        updatedAtMillis: Long,
        fromOtherDevice: Boolean,
    ) {
        draftSeq += 1
        draftSnapshot = DraftSnapshot(
            seq = draftSeq,
            roomId = roomId,
            text = text,
            updatedAtMillis = updatedAtMillis,
            fromOtherDevice = fromOtherDevice,
        )
    }

    /** 真正写服务端；同一房间同一文本不重复 PUT。失败静默（下次输入/切会话会再试）。 */
    private suspend fun pushDraft(roomId: String, text: String) {
        if (roomId.isBlank()) return
        if (draftSyncSupported == false) return
        if (lastPushedDraft[roomId] == text) return
        lastPushedDraft[roomId] = text
        try {
            if (text.isBlank()) {
                api.deleteDraft(roomId)
            } else {
                api.putDraft(roomId, text.take(DraftStore.MAX_TEXT_CHARS))
            }
            draftSyncSupported = true
        } catch (e: ApiException) {
            lastPushedDraft.remove(roomId)
            if (e.isUnsupportedEndpoint) draftSyncSupported = false
        } catch (_: Exception) {
            lastPushedDraft.remove(roomId)
        }
    }

    // -- Read receipts / presence ---------------------------------------------

    /** Refreshes other members' read cursors (drives the ✓✓ ticks). */
    suspend fun refreshReceipts(roomId: String? = activeRoom?.id): ApiException? {
        val target = roomId ?: return null
        if (receiptsSupported == false) return null
        return try {
            val list = api.roomReads(target)
            receiptsSupported = true
            // 用户级折叠值（对端 ✓✓ / 未读只认它）。
            readsByRoom = readsByRoom + (target to list.associate { it.userId to it.lastSeq })
            // 设备明细（0.1.5）：只保留“这一台设备读到哪”，用来展示折叠过程。
            val details = list
                .filter { state -> state.devices.isNotEmpty() }
                .associate { state -> state.userId to state.devices.associateBy { it.deviceId } }
            if (details.isNotEmpty()) {
                readDevicesByRoom = readDevicesByRoom + (target to details)
            }
            if (activeRoom?.id == target) publish()
            null
        } catch (e: ApiException) {
            if (e.isUnsupportedEndpoint) receiptsSupported = false
            e
        }
    }

    /** Refreshes online members of a room (backend presence, 404 degrades silently). */
    suspend fun refreshPresence(roomId: String? = activeRoom?.id): ApiException? {
        val target = roomId ?: return null
        if (presenceSupported == false) return null
        return try {
            val online = api.roomPresence(target)
            presenceSupported = true
            onlineUsers = onlineUsers + online
            if (activeRoom?.id == target) publish()
            null
        } catch (e: ApiException) {
            if (e.isUnsupportedEndpoint) presenceSupported = false
            e
        }
    }

    /**
     * Marks the open room as read up to [latestSeq] and reports it to the server.
     * The local cursor is updated immediately; the network call is throttled so
     * scrolling does not send one request per message.
     *
     * 0.1.5 多设备：上报带本机 [deviceId]，服务端把它记进这台设备的明细，再把
     * 该账号所有设备折叠成用户级 `lastSeq`（对端 ✓✓ 只认折叠值）。本机的
     * [lastReadSeq] 只增不减——另一台设备读得再远也不会让本机回退。
     */
    suspend fun reportRead(roomId: String? = activeRoom?.id, latestSeq: Long = latestSeq()) {
        val target = roomId ?: return
        if (latestSeq <= 0) return
        val known = lastReadSeq[target] ?: 0L
        if (latestSeq <= known) return
        lastReadSeq = lastReadSeq + (target to latestSeq)
        cache?.setLastReadSeq(target, latestSeq)
        clearUnread(target)
        val now = System.currentTimeMillis()
        val lastAt = readReportedAt[target] ?: 0L
        if (now - lastAt < READ_REPORT_THROTTLE_MS) return
        if (receiptsSupported == false) return
        readReportedAt[target] = now
        try {
            val receipt = try {
                api.markRead(target, latestSeq, deviceId)
            } catch (e: ApiException) {
                // 旧登录会话没有记录 deviceId（服务端按 tokenHash 造了一个 id）：
                // 退回“由服务端按当前连接自己的设备记账”，别让已读整条丢掉。
                if (e.httpStatus == 400 && e.code == "INVALID_DEVICE") {
                    api.markRead(target, latestSeq)
                } else {
                    throw e
                }
            }
            receiptsSupported = true
            // 服务端按它自己的连接身份记账：把它回执里的设备位置也记进明细。
            recordDeviceRead(
                roomId = target,
                userId = receipt.userId.ifBlank { myId },
                deviceId = receipt.deviceId ?: deviceId,
                lastSeq = receipt.deviceLastSeq,
                updatedAt = receipt.updatedAt,
            )
        } catch (e: ApiException) {
            if (e.isUnsupportedEndpoint) receiptsSupported = false
        }
    }

    /**
     * 记下“某台设备在某房间读到哪”（0.1.5 多设备）。
     *
     * 只增不减：同一设备重复上报更小的 seq 不会让明细回退。**不碰**
     * [lastReadSeq]（那是本机自己的位置，只有本机滚动/上报才会动）。
     */
    private fun recordDeviceRead(
        roomId: String,
        userId: String,
        deviceId: String?,
        lastSeq: Long,
        updatedAt: String?,
    ) {
        val device = deviceId?.takeIf { it.isNotBlank() } ?: return
        if (userId.isBlank() || roomId.isBlank()) return
        val byUser = readDevicesByRoom[roomId].orEmpty()
        val devices = byUser[userId].orEmpty()
        val previous = devices[device]?.lastReadSeq ?: 0L
        if (lastSeq <= previous) return
        val entry = DeviceReadDto(
            deviceId = device,
            lastReadSeq = lastSeq,
            updatedAt = updatedAt,
        )
        val nextDevices = devices + (device to entry)
        val nextByUser = byUser + (userId to nextDevices)
        readDevicesByRoom = readDevicesByRoom + (roomId to nextByUser)
    }

    /**
     * 某成员（或全房间）各设备的已读位置，按 seq 从远到近排（0.1.5 多设备）。
     *
     * 这是**明细**：✓✓ 与未读仍只看 [readsByRoom] 的折叠值。给“这台设备读到哪”
     * 这类后续展示用（当前没有界面消费它，接口先留着，避免再改一次 ChatSession）。
     */
    fun deviceReads(roomId: String, userId: String? = null): List<DeviceReadDto> {
        val byUser = readDevicesByRoom[roomId] ?: return emptyList()
        val devices = if (userId != null) {
            byUser[userId].orEmpty().values
        } else {
            byUser.values.flatMap { it.values }
        }
        return devices.sortedByDescending { it.lastReadSeq }
    }

    // -- Sending (outbox: enqueue → pending bubble → attempt → backoff) -------

    /**
     * Sends a text message through the outbox.
     *
     * The row is persisted *before* the network call, so the pending bubble is
     * backed by disk: killing the app, losing the network or a server restart
     * only delays delivery. [clientMsgId] is minted here and reused verbatim by
     * every retry, which is what makes the retry idempotent server-side.
     *
     * The E2EE gate runs **only for 私密聊天**（`room.encryption == "e2ee"`）: a room
     * that must be sealed never falls back to plaintext, and the composer keeps the
     * text (the host restores the draft on `E2EE_UNAVAILABLE`). 普通聊天/群/频道
     * 直接发 `text`——服务器保管密钥，换设备也能读，不再有“正在获取密钥”。
     */
    suspend fun send(text: String, replyToId: String? = null): ApiException? {
        val room = activeRoom ?: return ApiException("NO_ROOM", "当前不在任何房间")
        if (!canSendIn(room)) {
            return ApiException("FORBIDDEN", "当前频道仅管理员可以发言")
        }
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val quoted = replyToId?.let { id -> (serverMessages + pendingRows()).firstOrNull { it.id == id } }
        val clientMsgId = "cmid-" + UUID.randomUUID().toString()
        // 只有私密聊天才走加密分支；普通聊天这里直接是 false，一个字节都不进加密层。
        val mustEncrypt = roomNeedsEncryption(room)
        val crypto = e2ee
        // 0.1.12：首次发消息前如果本机没有身份密钥，现场补一个（并尝试发布公钥），
        // 再把房间密钥领一轮。0.1.11 这里只会返回 E2EE_UNAVAILABLE，用户看到的就是
        // 「私密聊天发送失败」，日志里连一次 `/keys` 都没有。
        if (mustEncrypt && crypto != null && !e2eeAvailable) {
            runCatching { ensureEncryptionReady(reloadActiveRoom = true) }
                .onFailure { AppLog.exception("ensure encryption before send", it) }
        }
        // One key sync per room per session before deciding: the peer may have
        // published its keys after this room was opened.
        if (mustEncrypt && crypto != null && e2eeAvailable && keySyncAttempted.add(room.id)) {
            try {
                crypto.syncCurrentEpoch(room)
            } catch (_: Exception) {
                // No keys yet: the branch below refuses the send.
            }
        }
        val encrypted = mustEncrypt && crypto?.canEncrypt(room.id) == true
        // 私密聊天绝不能静默降级成明文：缺钥匙就拒绝发送。
        // **不弹「缺设备密钥」对话框**（换设备/刚建房间时很常见）：返回一条可重试的
        // 错误，消息自己留成失败气泡，拿到密钥后点重试即可。
        if (mustEncrypt && !encrypted) {
            keySyncAttempted.remove(room.id)
            return ApiException(
                "E2EE_UNAVAILABLE",
                if (e2ee == null || !e2eeAvailable) {
                    "本设备还没有这个账号的身份密钥，这条消息没发出去（稍后重试）"
                } else {
                    "这台设备还没有这个私密聊天的密钥，这条消息没发出去（稍后重试）"
                },
            )
        }
        // 私密聊天固定「必须加密」，即使中途丢了房间密钥也不会以明文重发；
        // 普通聊天固定不加密（requireEncryption = false），队列里也不会再改主意。
        val entry = OutboxEntry(
            clientMsgId = clientMsgId,
            roomId = room.id,
            text = trimmed,
            replyToId = replyToId,
            replyToSender = quoted?.displaySender,
            replyToText = quoted?.text,
            requireEncryption = encrypted,
            createdAt = System.currentTimeMillis(),
        )
        // 文字已进发送队列（进程被杀也不会丢）：草稿不再需要，本机与服务端一起清掉。
        clearDraft(room.id)
        return enqueueAndAttempt(entry)
    }

    /**
     * Encrypts and uploads a picture, then sends a `kind=image` message.
     *
     * The bytes never leave the device in plaintext: they are sealed with the
     * room's current epoch key (AES-256-GCM) and uploaded as
     * `application/octet-stream`; the message carries `enc.att{v,alg,epoch}`.
     * The bubble shows the local picture immediately and a real upload progress
     * while the request is being written to the socket.
     */
    suspend fun sendImage(
        bytes: ByteArray,
        filename: String = "chat-image.jpg",
        mime: String = "image/jpeg",
        caption: String = "",
        replyToId: String? = null,
    ): ApiException? = sendAttachment(bytes, filename, mime, "image", caption, replyToId)

    /** Same as [sendImage] but for arbitrary files (`kind=file`, name/size shown). */
    suspend fun sendFile(
        bytes: ByteArray,
        fileName: String,
        mime: String = "application/octet-stream",
        caption: String = "",
        replyToId: String? = null,
    ): ApiException? = sendAttachment(bytes, fileName, mime, "file", caption, replyToId)

    /**
     * Sends a voice message: the recorded AAC bytes are sealed with the room's
     * epoch key, uploaded as ciphertext and referenced by `kind=voice`; the
     * duration rides inside the (server-opaque) attachment metadata so the peer
     * can render the length before downloading.
     */
    suspend fun sendVoice(
        bytes: ByteArray,
        durationMs: Long,
        replyToId: String? = null,
    ): ApiException? = sendAttachment(
        bytes = bytes,
        fileName = "voice-" + System.currentTimeMillis() + ".m4a",
        mime = "audio/mp4",
        kind = "voice",
        caption = "",
        replyToId = replyToId,
        durationMs = durationMs.coerceAtLeast(0L),
    )

    /**
     * 0.1.13 名片：把「选中的人」作为一张结构化名片发出去（`kind = "card"`）。
     *
     * 走的是**同一条 outbox**：断网/杀进程不丢、重试用同一个 `clientMsgId`（服务端幂等）、
     * 失败气泡可以长按删除——和文字/图片消息完全一样的可靠性，不另开一条发送路径。
     *
     * 私密聊天不能发名片：e2ee 房间要求 `text` 为空、内容全在 `enc` 信封里，
     * 而名片是**明文结构化**消息（服务端按 `cardUserId` 解析资料），两边约束打架。
     * 这里直接拒绝并返回原因，宿主照常弹错误，不静默降级成一段文本。
     *
     * @param targetUserId 服务端用户 id（**必须是 id**：昵称可以重复）
     * @param nickname 目标昵称（本地快照 + 名片正文，方便老客户端读懂）
     * @param uid 顺序数字 ID（没给就只写昵称）
     */
    suspend fun sendCard(
        targetUserId: String,
        nickname: String,
        uid: Long? = null,
        avatarId: String? = null,
        avatarUrl: String? = null,
        replyToId: String? = null,
    ): ApiException? {
        val room = activeRoom ?: return ApiException("NO_ROOM", "当前不在任何房间")
        if (!canSendIn(room)) return ApiException("FORBIDDEN", "当前频道仅管理员可以发言")
        if (roomNeedsEncryption(room)) {
            return ApiException("E2EE_UNSUPPORTED", "私密聊天不能发名片")
        }
        if (targetUserId.isBlank()) return ApiException("INVALID_PARAMETER", "名片目标无效")
        // 名片发给自己没有意义（服务端也会当成「不是别人」拒掉）。
        if (targetUserId == myId) return ApiException("INVALID_PARAMETER", "不能把名片发给自己")
        val quoted = replyToId?.let { id ->
            (serverMessages + pendingRows()).firstOrNull { it.id == id }
        }
        val entry = cardOutboxEntry(
            clientMsgId = "cmid-" + UUID.randomUUID().toString(),
            roomId = room.id,
            targetUserId = targetUserId,
            nickname = nickname,
            uid = uid,
            avatarId = avatarId,
            avatarUrl = avatarUrl,
            replyToId = replyToId,
            replyToSender = quoted?.displaySender,
            replyToText = quoted?.text,
        )
        // 名片也是一条要发出去的消息：草稿不再需要（与 send() 一致）。
        clearDraft(room.id)
        return enqueueAndAttempt(entry)
    }

    private suspend fun sendAttachment(
        bytes: ByteArray,
        fileName: String,
        mime: String,
        kind: String,
        caption: String,
        replyToId: String?,
        durationMs: Long = 0L,
    ): ApiException? {
        val room = activeRoom ?: return ApiException("NO_ROOM", "当前不在任何房间")
        if (!canSendIn(room)) {
            return ApiException("FORBIDDEN", "当前频道仅管理员可以发言")
        }
        if (bytes.isEmpty()) return ApiException("INVALID_PARAMETER", "附件内容是空的")
        if (bytes.size > MAX_ATTACHMENT_BYTES) {
            return ApiException(
                "FILE_TOO_LARGE",
                "附件超过 10 MB 上传上限（当前 ${bytes.size / (1024 * 1024)} MB），请换一个更小的文件",
                413,
            )
        }
        // 私密聊天里的照片/文件必须加密上传（绝不明文落盘）；普通聊天照旧明文上传，
        // 服务器保管、换设备也能看。
        val mustEncrypt = roomNeedsEncryption(room)
        if (mustEncrypt && e2ee != null && !e2eeAvailable) {
            runCatching { ensureEncryptionReady(reloadActiveRoom = true) }
                .onFailure { AppLog.exception("ensure encryption before attachment", it) }
        }
        if (mustEncrypt && e2ee?.canEncrypt(room.id) != true) {
            // 队列里还没这个房间的钥匙时先补拉一次（对方可能刚补发）。
            if (e2ee != null && e2eeAvailable && keySyncAttempted.add(room.id)) {
                try {
                    e2ee.syncCurrentEpoch(room)
                } catch (_: Exception) {
                    // 拉不到就按缺钥匙处理。
                }
            }
        }
        if (mustEncrypt && e2ee?.canEncrypt(room.id) != true) {
            keySyncAttempted.remove(room.id)
            // 不弹「缺设备密钥」对话框：返回可重试错误，输入框里留着内容。
            return ApiException(
                "E2EE_UNAVAILABLE",
                "这台设备还没有这个私密聊天的密钥，照片和文件没发出去（稍后重试）",
            )
        }
        val quoted = replyToId?.let { id -> (serverMessages + pendingRows()).firstOrNull { it.id == id } }
        val clientMsgId = "cmid-" + UUID.randomUUID().toString()
        val entry = OutboxEntry(
            clientMsgId = clientMsgId,
            roomId = room.id,
            kind = kind,
            text = caption.trim(),
            fileName = fileName,
            fileMime = mime,
            fileSize = bytes.size.toLong(),
            durationMs = durationMs,
            replyToId = replyToId,
            replyToSender = quoted?.displaySender,
            replyToText = quoted?.text,
            requireEncryption = mustEncrypt,
            createdAt = System.currentTimeMillis(),
        )
        // The bytes stay in memory for the retries of this process only; once
        // the blob is uploaded its id is persisted, so a restart can still send.
        outboxBytes[clientMsgId] = bytes
        return enqueueAndAttempt(entry)
    }

    /** Re-sends a failed row with the exact same `clientMsgId` (idempotent). */
    suspend fun retry(localId: String): ApiException? {
        val clientMsgId = localId.removePrefix(OutboxEntry.LOCAL_ID)
        val entry = outbox.get(clientMsgId) ?: return null
        val reset = outbox.retryNow(clientMsgId) ?: return null
        publish()
        // Attachment bytes only live in this process: a row whose upload never
        // finished after a restart must be re-picked instead of retried blind.
        if (reset.isAttachment && reset.attachmentId == null && outboxBytes[clientMsgId] == null) {
            return failEntry(
                reset,
                ApiException("ATTACHMENT_LOST", "附件没有上传完成，请重新选择后发送"),
                silent = true,
            )
        }
        val claimed = if (entry.state.isFailure) {
            outbox.claimIfHead(clientMsgId, outbox.now())
        } else {
            null
        }
        ensureOutboxPump()
        return claimed?.let { deliverOnce(it, silent = true) }
    }

    /**
     * Writes [entry] to the queue, paints its pending bubble and — when it is
     * its room's head — runs the first attempt inline so the composer still gets
     * an immediate error. A message queued behind an older one waits for the
     * pump, which is what keeps a room's history in `createdAt` order.
     */
    private suspend fun enqueueAndAttempt(entry: OutboxEntry): ApiException? {
        if (!outbox.enqueue(entry)) return null
        syncOutboxAlerts()
        publish()
        // Claim before the pump starts: exactly one consumer owns the attempt.
        val claimed = outbox.claimIfHead(entry.clientMsgId, outbox.now())
        ensureOutboxPump()
        return claimed?.let { deliverOnce(it) }
    }

    /** Removes one failed queued message (long-press a failed bubble → 删除). */
    fun discard(clientMsgId: String) {
        outboxBytes.remove(clientMsgId)
        if (!outbox.remove(clientMsgId)) return
        syncOutboxAlerts()
        publish()
    }

    /**
     * One delivery attempt: upload the (encrypted) blob when needed, seal the
     * text, POST, then either reconcile by `clientMsgId` or record the failure
     * (retryable → backoff, permanent → stop and offer a manual retry).
     */
    private suspend fun deliverOnce(entry: OutboxEntry, silent: Boolean = false): ApiException? {
        var current = entry
        val crypto = e2ee
        // 1) Attachments: the ciphertext blob has to exist before the message.
        if (current.isAttachment && current.attachmentId == null) {
            val bytes = outboxBytes[current.clientMsgId]
            if (bytes == null || bytes.isEmpty()) {
                return failEntry(
                    current,
                    ApiException("ATTACHMENT_LOST", "附件没有上传完成，请重新选择后发送"),
                    silent = silent,
                )
            }
            // 私密聊天的附件必须加密：拿不到房间密钥就失败退出（绝不明文上传）。
            // 普通聊天的附件按明文上传，文件名/MIME 原样保留。
            val sealed = if (current.requireEncryption) {
                // Explicit null check (not `crypto?.x() != true`) so the compiler
                // keeps the non-null smart cast for the sealing call below.
                if (crypto == null || !crypto.canEncrypt(current.roomId)) {
                    return failEntry(current, e2eeUnavailable("当前会话没有可用的房间密钥，无法加密附件"), silent = silent)
                }
                crypto.encryptAttachment(
                    roomId = current.roomId,
                    name = current.fileName ?: "attachment",
                    mime = current.fileMime ?: "application/octet-stream",
                    bytes = bytes,
                ) ?: return failEntry(current, e2eeUnavailable("附件加密失败，请重试"), silent = silent)
            } else {
                null
            }
            val localId = OutboxEntry.LOCAL_ID + current.clientMsgId
            uploadProgress[localId] = 0f
            val upload = try {
                uploadMutex.withLock {
                    api.upload(
                        filename = sealed?.let { "enc-" + UUID.randomUUID().toString().take(8) + ".bin" }
                            ?: (current.fileName ?: "attachment"),
                        mime = if (sealed != null) {
                            "application/octet-stream"
                        } else {
                            current.fileMime ?: "application/octet-stream"
                        },
                        bytes = sealed?.ciphertext ?: bytes,
                        onProgress = { fraction -> uploadProgress[localId] = fraction },
                    )
                }
            } catch (e: ApiException) {
                return failEntry(current, e, silent = silent)
            } finally {
                uploadProgress.remove(localId)
            }
            if (current.kind == "image") cachedImageFromBytes(upload.id, bytes)
            // Persist the upload id: a crash after this point resumes with the
            // stored blob instead of losing the message.
            current = outbox.markUploaded(
                current.clientMsgId,
                upload.id,
                sealed?.meta?.copy(durationMs = current.durationMs),
            ) ?: current
        }
        // 2) 私密聊天绝不明文发出（入队时就固定了 requireEncryption，这里再核一次：
        //    重启/丢钥匙之后也不能降级）。普通聊天 requireEncryption = false，
        //    历史密文不会再把新消息拖回加密路径。
        val canEncrypt = crypto?.canEncrypt(current.roomId) == true
        val mustEncrypt = current.requireEncryption || isSecretRoom(current.roomId)
        if (mustEncrypt && !canEncrypt) {
            return failEntry(current, e2eeUnavailable("这条消息没能加密，已取消发送"), silent = silent)
        }
        // Seal the text right before the HTTP call: send/reply/caption all
        // funnel through here, so a secret chat's plaintext never reaches the server.
        val sealedText = if (current.text.isNotBlank() && mustEncrypt && canEncrypt) {
            crypto?.encryptText(current.roomId, current.text)
        } else {
            null
        }
        val enc = when {
            sealedText != null -> sealedText.toMessageEnc(current.attachmentEnc)
            current.attachmentEnc != null -> MessageEnc(
                version = current.attachmentEnc.version,
                alg = current.attachmentEnc.alg,
                epoch = current.attachmentEnc.epoch,
                attachment = current.attachmentEnc,
            )
            else -> null
        }
        return try {
            val dto = if (current.isCard) {
                // 0.1.13 名片：`kind=card` + `cardUserId` 走另一个接口（比 sendMessage 多
                // 一个 body 字段；接口签名在 shared，跨端不动，所以单独一个方法）。
                api.sendCardEntry(current)
            } else {
                api.sendMessage(
                    roomId = current.roomId,
                    // 信封模式：密文整段在 `enc`（`enc.ct`），`text` 必须为空——服务器
                    // 对 e2ee 房间的非空 text 直接 403 E2EE_REQUIRED。
                    text = if (sealedText != null) "" else current.text,
                    clientMsgId = current.clientMsgId,
                    replyToId = current.replyToId,
                    kind = current.kind,
                    attachmentId = current.attachmentId,
                    enc = enc,
                    durationMs = if (current.kind == "voice") current.durationMs else null,
                )
            }
            onDelivered(current, dto)
            null
        } catch (e: ApiException) {
            failEntry(current, e, silent = silent)
        }
    }

    /**
     * The server accepted the message: drop the queue row and reconcile by
     * `clientMsgId` (the echo that may already have arrived is de-duplicated by
     * [ChatTimeline.merge], and `seq` decides the final position).
     */
    private suspend fun onDelivered(entry: OutboxEntry, dto: MessageDto) {
        val ui = resolveDto(dto)
        outbox.markSent(entry.clientMsgId)
        outboxBytes.remove(entry.clientMsgId)
        previews = previews + (ui.roomId to ui)
        cache?.saveMessage(ui.toCached())
        if (activeRoom?.id == ui.roomId) upsertServerMessage(ui)
        syncOutboxAlerts()
        publish()
    }

    /**
     * Records one failed attempt. Retryable failures stay in the queue with the
     * 10s/30s/2min/10min backoff; a non-retryable 4xx (or a refusal) becomes
     * permanent and only a manual retry moves it again.
     */
    private fun failEntry(
        entry: OutboxEntry,
        error: ApiException,
        silent: Boolean = false,
    ): ApiException? {
        val message = error.userMessage()
        val retryable = OutboxPolicy.isRetryable(error)
        // null = the row is already gone (a WS echo acknowledged it first).
        val updated = outbox.markFailure(entry.clientMsgId, message, retryable) ?: return null
        syncOutboxAlerts()
        publish()
        if (!silent) {
            when (updated.state) {
                OutboxState.Permanent -> if (error.code != "E2EE_UNAVAILABLE") {
                    notices.tryEmit("消息没有发出：$message（可在会话里重试）")
                }

                OutboxState.Failed -> notices.tryEmit("有消息发送失败，打开会话可以重试")
                else -> Unit
            }
        }
        return error
    }

    /**
     * Client-side refusal for a secret chat that cannot seal right now.
     *
     * 不再弹「缺设备密钥」对话框（用户明确要求）：消息自己变成一条失败的待重试气泡，
     * 拿到密钥后点重试即可发出。
     */
    private fun e2eeUnavailable(message: String): ApiException =
        ApiException("E2EE_UNAVAILABLE", message)

    // -- Outbox pump ----------------------------------------------------------

    /**
     * Starts the delivery loop unless it is already running. The loop lives
     * only while the queue has automatic work: it exits when everything is
     * delivered, failed, or waiting for a retry that is not due yet (a later
     * enqueue/reconnect/clock tick restarts it).
     */
    private fun ensureOutboxPump() {
        if (outboxPump?.isActive == true) return
        outboxPump = outboxScope.launch {
            while (isActive) {
                val now = outbox.now()
                val due = outbox.nextDue(now)
                if (due != null) {
                    val claimed = outbox.claim(due.clientMsgId, now)
                    if (claimed != null) {
                        try {
                            deliverOnce(claimed)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // Never leave a row stuck in Sending: its room would
                            // block every later message behind it.
                            failEntry(
                                claimed,
                                ApiException("CLIENT_ERROR", e.message ?: "发送时出现异常"),
                            )
                        }
                    }
                    continue
                }
                val wait = outbox.nextWakeAtMillis(now)
                if (wait < 0L) break
                delay(wait.coerceIn(MIN_PUMP_DELAY_MS, MAX_PUMP_DELAY_MS))
            }
            outboxPump = null
        }
    }

    /**
     * A server row carrying one of our `clientMsgId`s means the message is
     * delivered: the queue row goes away even if the REST response never
     * reaches us (WebSocket echo first, or a second device).
     */
    private fun ackDelivered(clientMsgId: String?) {
        if (clientMsgId.isNullOrBlank()) return
        if (outbox.get(clientMsgId) == null) return
        outbox.markSent(clientMsgId)
        outboxBytes.remove(clientMsgId)
        syncOutboxAlerts()
    }

    /**
     * Pending bubbles are projected from the persisted queue, so what the
     * screen shows and what is really still waiting to be sent cannot drift.
     */
    private fun pendingRows(roomId: String? = null): List<Message> = outbox.all()
        .asSequence()
        .filter { roomId == null || it.roomId == roomId }
        .map { entry ->
            entry.toLocalMessage(
                myId = myId,
                timeLabel = formatTime(Instant.ofEpochMilli(entry.createdAt).toString()),
                localBytes = outboxBytes[entry.clientMsgId],
                uploading = entry.isAttachment && entry.attachmentId == null &&
                    entry.state == OutboxState.Sending,
            )
        }
        .toList()

    private fun syncOutboxAlerts() {
        OutboxAlerts.publish(outbox.failedCounts())
    }

    // -- Attachment images ----------------------------------------------------

    /** Cached image for a message bubble, or null when it still has to load. */
    fun cachedImage(attachmentId: String?): ImageBitmap? =
        attachmentId?.takeIf { it.isNotBlank() }?.let(imageCache::get)

    /**
     * Downloads `GET /uploads/:id` with the account token and decodes it off the
     * main thread. Returns null (and emits a notice) when the picture cannot be
     * loaded, so the bubble can show a retry hint instead of crashing.
     */
    suspend fun loadImage(attachmentId: String): ImageBitmap? {
        if (attachmentId.isBlank()) return null
        imageCache.get(attachmentId)?.let { return it }
        return try {
            val bytes = api.downloadUpload(attachmentId)
            val decoded = decodeImage(bytes)
            if (decoded == null) {
                notices.tryEmit("图片解码失败，可能不是有效的图片")
                null
            } else {
                imageCache.put(attachmentId, decoded)
                decoded
            }
        } catch (e: ApiException) {
            notices.tryEmit("图片加载失败：${e.userMessage()}")
            null
        }
    }

    private suspend fun cachedImageFromBytes(attachmentId: String, bytes: ByteArray) {
        decodeImage(bytes)?.let { imageCache.put(attachmentId, it) }
    }

    /**
     * 解码一张图：先按长边 [DataSaver.THUMB_MAX_SIDE_PX]（720）采样解码
     * （`BitmapFactory.inSampleSize`），弱网/低内存机器上省的是内存而不是像素。
     *
     * 采样解码失败（少见格式/异常数据）时退回整图解码，别把本来能显示的图弄坏。
     */
    private suspend fun decodeImage(bytes: ByteArray): ImageBitmap? = withContext(Dispatchers.Default) {
        try {
            val bitmap = DataSaver.decodeSampled(bytes, DataSaver.THUMB_MAX_SIDE_PX)
                ?: BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            bitmap?.asImageBitmap()
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    // -- Encrypted attachments ------------------------------------------------

    private fun attachmentCacheKey(message: Message): String =
        "${message.attachmentId}:${message.attachmentEnc?.epoch ?: 0}"

    /**
     * Downloads and decrypts the picture of an attachment bubble.
     *
     * The bytes served by `/uploads` are AES-GCM ciphertext when
     * `message.attachmentEnc` is present; a missing epoch key triggers one key
     * refresh and a retry, then the bubble shows "无法解密附件" instead of a
     * broken picture. Legacy (pre-E2EE) plaintext attachments still load as-is.
     */
    suspend fun loadAttachmentImage(message: Message): ImageBitmap? {
        val id = message.attachmentId ?: return null
        if (id.isBlank()) return null
        val cacheKey = attachmentCacheKey(message)
        imageCache.get(cacheKey)?.let { return it }
        val bytes = downloadAttachmentBytes(message) ?: return null
        val decoded = decodeImage(bytes)
        if (decoded == null) {
            notices.tryEmit("图片解密后无法解码，可能不是有效的图片")
            return null
        }
        imageCache.put(cacheKey, decoded)
        return decoded
    }

    /** Plaintext bytes of one attachment (voice playback / file open), null on failure. */
    suspend fun loadAttachmentBytes(message: Message): ByteArray? = downloadAttachmentBytes(message)

    /** Downloads+decrypts a file attachment; the host saves/opens it via FileProvider. */
    suspend fun downloadAttachment(message: Message): DownloadedAttachment? {
        val bytes = downloadAttachmentBytes(message) ?: return null
        val meta = message.attachmentEnc
        val name = (message.fileName ?: meta?.name).orEmpty().ifBlank {
            if (message.isImage) "image-${message.id.takeLast(6)}.jpg" else "attachment-${message.id.takeLast(6)}"
        }
        val mime = (message.fileMime ?: meta?.mime).orEmpty().ifBlank {
            if (message.isImage) "image/jpeg" else "application/octet-stream"
        }
        return DownloadedAttachment(bytes, name, mime)
    }

    /** Raw plaintext bytes of one attachment, or null (with a notice) on failure. */
    private suspend fun downloadAttachmentBytes(message: Message): ByteArray? {
        val id = message.attachmentId ?: return null
        val meta = message.attachmentEnc
        // 解不开的加密附件一律静默失败（气泡显示"无法解密附件"），不弹对话框；
        // 拿到密钥后用户再点一次即可重试。
        return try {
            val raw = api.downloadUpload(id)
            if (meta == null) return raw // legacy plaintext attachment
            val crypto = e2ee ?: run {
                // 附件气泡自己显示「无法解密附件」，不再额外弹对话框。
                notices.tryEmit("无法解密附件：本会话没有加密身份")
                return null
            }
            var opened = crypto.decryptAttachment(message.roomId, raw, meta)
            if (opened.state == MessageEncryption.NeedsKeys) {
                val room = rooms.firstOrNull { it.id == message.roomId }
                if (room != null && crypto.syncCurrentEpoch(room)) {
                    opened = crypto.decryptAttachment(message.roomId, raw, meta)
                }
            }
            val bytes = opened.bytes
            if (opened.state != MessageEncryption.Encrypted || bytes == null) {
                markAttachmentFailed(message)
                notices.tryEmit("无法解密附件（密钥缺失或内容被篡改），稍后可重试")
                null
            } else {
                bytes
            }
        } catch (e: ApiException) {
            notices.tryEmit("附件下载失败：${e.userMessage()}")
            null
        }
    }

    private fun markAttachmentFailed(message: Message) {
        val updated = message.copy(attachmentFailed = true)
        if (updated.roomId == activeRoom?.id) {
            upsertServerMessage(updated)
            cache?.saveMessage(updated.toCached())
            publish()
        }
    }

    // -- Message actions (all real REST calls) --------------------------------

    suspend fun editMessage(messageId: String, text: String): ApiException? = try {
        val plain = text.trim()
        val roomId = (serverMessages + pendingRows()).firstOrNull { it.id == messageId }?.roomId
            ?: activeRoom?.id
        val room = roomId?.let { id -> rooms.firstOrNull { it.id == id } ?: activeRoom?.takeIf { it.id == id } }
        val crypto = e2ee
        // 只有私密聊天（或老加密房间）才重新加密；普通聊天直接 PATCH 明文。
        val mustEncrypt = roomNeedsEncryption(room)
        val sealed = if (plain.isNotBlank() && roomId != null && mustEncrypt &&
            crypto?.canEncrypt(roomId) == true
        ) {
            crypto.encryptText(roomId, plain)
        } else {
            null
        }
        if (mustEncrypt && sealed == null) {
            return ApiException("E2EE_UNAVAILABLE", "这台设备没有此私密聊天的密钥，改不了这条消息")
        }
        // 信封模式：`text` 留空（服务器拒绝任何非空 text），修改后的密文进 `enc.ct`。
        val dto = api.editMessage(
            messageId,
            if (sealed != null) "" else plain,
            sealed?.toMessageEnc(),
        )
        val ui = dto.toUi()
        upsertServerMessage(ui)
        if (ui.pinned) pinnedById[ui.id] = ui
        cache?.saveMessage(ui.toCached())
        publish()
        null
    } catch (e: ApiException) {
        e
    }

    suspend fun deleteMessage(messageId: String, forEveryone: Boolean): ApiException? = try {
        // A row that never reached the server only exists in the queue: dropping
        // it locally is the whole operation (no REST call, no 404).
        if (messageId.startsWith(OutboxEntry.LOCAL_ID)) {
            discard(messageId.removePrefix(OutboxEntry.LOCAL_ID))
            null
        } else {
            api.deleteMessage(messageId, if (forEveryone) "all" else "me")
            removeLocal(messageId, forEveryone)
            null
        }
    } catch (e: ApiException) {
        e
    }

    /**
     * Forwards a message into [targetRoomId].
     *
     * The backend's forward endpoint copies the stored text and *deliberately
     * drops the `enc` metadata* (ciphertext is bound to the source room/epoch).
     * For an encrypted source the client therefore re-seals the decrypted text
     * with the target room's current epoch and patches the forwarded row: the
     * "转发自 X" marker survives while the body is encrypted for the target.
     */
    suspend fun forwardMessage(messageId: String, targetRoomId: String): ApiException? = try {
        val source = (serverMessages + pendingRows()).firstOrNull { it.id == messageId }
        // 私密聊天的消息**不能转发**（Secret Chat 的硬规则，服务端也会拒绝）。
        if (source != null && isSecretRoom(source.roomId)) {
            return ApiException("FORWARD_FORBIDDEN", "私密聊天的消息不能转发")
        }
        if (source?.decryptFailed == true) {
            return ApiException("E2EE_UNAVAILABLE", "原消息无法解密，不能转发")
        }
        if (isSecretRoom(targetRoomId)) {
            return ApiException("FORWARD_FORBIDDEN", "不能转发到私密聊天")
        }
        val targetRoom = rooms.firstOrNull { it.id == targetRoomId }
        val crypto = e2ee
        val sealed = if (source?.encrypted == true && source.text.isNotBlank()) {
            if (targetRoom == null) return ApiException("NOT_FOUND", "目标会话不存在")
            // 普通聊天不再加密：把历史密文转发成明文等于泄露内容，直接拒绝。
            if (!roomNeedsEncryption(targetRoom)) {
                return ApiException("E2EE_UNAVAILABLE", "不能把加密消息转发到普通聊天（会变成明文）")
            }
            val state = try {
                crypto?.ensureRoom(targetRoom)
            } catch (e: Exception) {
                null
            }
            if (state != RoomEncryption.Active) {
                return ApiException("E2EE_UNAVAILABLE", "目标会话没有可用的房间密钥，不能转发加密消息")
            }
            crypto?.encryptText(targetRoomId, source.text)
                ?: return ApiException("E2EE_UNAVAILABLE", "目标会话没有可用的房间密钥")
        } else {
            null
        }
        val forwarded = api.forwardMessage(messageId, targetRoomId)
        val settled = if (sealed != null) {
            // 目标房间是 encrypting 模式时同样走信封：text 空、密文在 enc.ct。
            api.editMessage(forwarded.id, "", sealed.toMessageEnc())
        } else {
            forwarded
        }
        val ui = settled.toUi()
        previews = previews + (ui.roomId to ui)
        cache?.saveMessage(ui.toCached())
        if (ui.roomId == activeRoom?.id) {
            upsertServerMessage(ui)
            publish()
        }
        null
    } catch (e: ApiException) {
        e
    }

    /**
     * Manual key rotation: mints the next epoch, distributes it to every member
     * and keeps old epochs readable (room creator only).
     */
    suspend fun rotateRoomKey(): ApiException? = activeRoom?.let { rotateRoomKey(it) }
        ?: ApiException("NO_ROOM", "当前不在任何房间")

    /**
     * Same rotation for an arbitrary room, used by 设置 → 端到端加密 → 房间密钥
     * (the chat header no longer carries an encryption menu).
     */
    suspend fun rotateRoomKey(room: RoomDto): ApiException? {
        if (e2ee == null || !e2eeAvailable) {
            return ApiException("E2EE_UNAVAILABLE", "本设备没有此账号的身份密钥，无法轮换房间密钥")
        }
        val ok = try {
            e2ee.rotateRoom(room)
        } catch (e: Exception) {
            false
        }
        if (!ok) {
            val error = ApiException("E2EE_UNAVAILABLE", "轮换失败：需要房间创建者身份和已加载的房间密钥")
            reportE2ee(E2eeProblemKind.CannotEncrypt, error.message, retryable = true)
            return error
        }
        if (room.id == activeRoom?.id) roomEncryption = RoomEncryption.Active
        return null
    }

    suspend fun setPinned(messageId: String, pinned: Boolean): ApiException? = try {
        if (pinned) api.pinMessage(messageId) else api.unpinMessage(messageId)
        val existing = (serverMessages + pendingRows()).firstOrNull { it.id == messageId }
        if (existing != null) {
            val updated = existing.copy(pinned = pinned)
            upsertServerMessage(updated)
            cache?.saveMessage(updated.toCached())
            if (pinned) pinnedById[messageId] = updated else pinnedById.remove(messageId)
        }
        publish()
        null
    } catch (e: ApiException) {
        e
    }

    private fun removeLocal(messageId: String, forEveryone: Boolean) {
        val removed = serverMessages.firstOrNull { it.id == messageId }
        // Local (unsent) rows live in the queue, keyed by clientMsgId.
        if (messageId.startsWith(OutboxEntry.LOCAL_ID)) {
            discard(messageId.removePrefix(OutboxEntry.LOCAL_ID))
        }
        // 内存里没有这一条（切进来之前就收过、或刚被分页挤掉）时，**必须**去缓存里找：
        // 以前只按内存里的 `removed` 删缓存，找不到就整个跳过，于是本地缓存里那条
        // 一直留着——关掉再开会话它又回来了（用户反馈的「撤回后重开又出现」）。
        val cachedRow = if (removed == null) {
            activeRoom?.id?.let { roomId ->
                cache?.loadMessages(roomId)?.firstOrNull { it.id == messageId }
            }
        } else {
            null
        }
        val target = removed ?: cachedRow?.toUi()
        val targetRoomId = removed?.roomId ?: cachedRow?.roomId ?: activeRoom?.id
        val trimmed = ChatTimeline.remove(serverMessages, messageId)
        clearTimeline("recall:3924")
        serverMessages.addAll(trimmed)
        // 置顶条也要一起撤：publish() 会把 pinnedById 并回时间线，不清掉的话
        // 被撤回的那条会从「置顶」这条路重新冒出来（用户看到的「撤回后又出现」）。
        pinnedById.remove(messageId)
        if (targetRoomId != null) cache?.deleteMessage(targetRoomId, messageId)
        if (forEveryone && target != null) {
            // 服务端把消息整条过滤掉、**不**返回 tombstone（实测：
            // `DELETE /messages/:id?scope=all` 之后两个客户端都只拿到一条空的
            // `deleted` 帧），所以「撤回了一条消息」这条占位只能本机造。
            // 关键：它必须**落盘**——只放在内存里的话，关掉再开会话就彻底消失，
            // 用户看到的就是「撤回后消息凭空没了 / 重开又有」。
            val tombstone = recallTombstone(target)
            val merged = ChatTimeline.merge(serverMessages.toList(), listOf(tombstone))
            clearTimeline("recall-tombstone:3938")
            serverMessages.addAll(merged)
            if (tombstone.seq > 0) cache?.saveMessage(tombstone.toCached())
        }
        publish()
    }

    /**
     * 被撤回的那条消息的**占位行**：谁撤回的、在什么位置、重启后怎么还原。
     *
     * 为什么占位要带 `kind`：`CachedMessage` 没有 `system` 列（旧库不迁移），
     * 所以占位行靠 `kind = [RECALLED_KIND]` 落盘，读回来时在 `toUi()` 里还原成
     * `system = true` 的居中一行。
     */
    private fun recallTombstone(removed: Message): Message {
        val mine = !removed.senderId.isNullOrBlank() && removed.senderId == myId
        return Message(
            id = RECALL_ROW_PREFIX + removed.id,
            text = if (mine) RECALL_OWN_TEXT else RECALL_PEER_TEXT,
            time = removed.time,
            mine = mine,
            system = true,
            senderId = removed.senderId,
            roomId = removed.roomId,
            seq = removed.seq,
            kind = RECALLED_KIND,
            status = MessageStatus.Sent,
            createdAtMillis = removed.createdAtMillis,
        )
    }

    /**
     * 不在当前会话里发生的撤回：消息本体、缓存、会话列表预览三处都要同步。
     *
     * 以前这里只有一句 `previews - event.messageId`——`previews` 的 key 是
     * **roomId**，拿 messageId 去减一条都减不掉，于是列表预览里那条撤回的消息
     * 一直挂到下次整表刷新（用户反馈的「对方撤回后要刷新才没」）。
     */
    private fun recallInOtherRoom(roomId: String, messageId: String, forEveryone: Boolean) {
        val cached = cache?.loadMessages(roomId)?.firstOrNull { it.id == messageId }
        cache?.deleteMessage(roomId, messageId)
        if (forEveryone && cached != null && cached.seq > 0) {
            // 占位同样落盘：之后点进这个会话也要看到「对方撤回了一条消息」。
            cache?.saveMessage(recallTombstone(cached.toUi()).toCached())
        }
        previews = previews.mapValues { (_, preview) ->
            when {
                preview.id != messageId -> preview
                forEveryone -> recallTombstone(preview)
                else -> preview
            }
        }.filterValues { forEveryone || it.id != messageId }
    }


    // -- Mute (persisted do-not-disturb) --------------------------------------

    fun isMuted(roomId: String): Boolean = roomId in mutedRoomIds

    /** Toggles do-not-disturb for a conversation; returns the new state. */
    fun toggleMute(roomId: String): Boolean {
        val next = roomId !in mutedRoomIds
        mutedRoomIds = if (next) mutedRoomIds + roomId else mutedRoomIds - roomId
        cache?.setMuted(roomId, next)
        return next
    }

    // -- Nickname / friends / blocks ------------------------------------------

    /** `PATCH /users/me`; updates [myNickname] and the stored account separately. */
    suspend fun updateNickname(newNickname: String): Pair<String?, ApiException?> {
        val trimmed = newNickname.trim()
        if (trimmed.isEmpty()) return null to ApiException("INVALID_PARAMETER", "昵称不能为空")
        if (trimmed == myNickname) return trimmed to null
        return try {
            val user = api.patchNickname(trimmed)
            myNickname = user.nickname.ifBlank { trimmed }
            myNickname to null
        } catch (e: ApiException) {
            null to e
        }
    }

    /**
     * Refreshes friends + verification requests + block list. A backend without
     * these endpoints (pre task-15) degrades silently: [friendsSupported] turns
     * false and the contacts screen falls back to room members.
     */
    suspend fun refreshFriends(): ApiException? {
        if (friendsSupported == false) return null
        return try {
            friends = api.friends()
            incomingFriendRequests = api.friendRequests("in")
            outgoingFriendRequests = api.friendRequests("out")
            blockedUsers = api.blocks()
            friendsSupported = true
            friendsFetchedAt = System.currentTimeMillis()
            // 好友列表决定「发起私密聊天」入口是否出现。
            publishSecretChatState()
            null
        } catch (e: ApiException) {
            if (e.isUnsupportedEndpoint) {
                friendsSupported = false
                null
            } else {
                e
            }
        }
    }

    /** `POST /friend-requests` — send a verification request by nickname. */
    suspend fun sendFriendRequest(nickname: String, message: String? = null): Pair<FriendRequestDto?, ApiException?> {
        val trimmed = nickname.trim()
        if (trimmed.isEmpty()) return null to ApiException("INVALID_PARAMETER", "请输入对方昵称")
        return try {
            val request = api.sendFriendRequest(trimmed, message)
            refreshFriends()
            request to null
        } catch (e: ApiException) {
            null to e
        }
    }

    suspend fun acceptFriendRequest(requestId: String): ApiException? = try {
        api.acceptFriendRequest(requestId)
        refreshFriends()
        refreshRooms()
        null
    } catch (e: ApiException) {
        e
    }

    suspend fun rejectFriendRequest(requestId: String): ApiException? = try {
        api.rejectFriendRequest(requestId)
        refreshFriends()
        null
    } catch (e: ApiException) {
        e
    }

    /** True when this account has blocked [nickname] (block list from /blocks). */
    fun isBlocked(nickname: String): Boolean =
        blockedUsers.any { it.nickname.equals(nickname, ignoreCase = true) }

    /** Friend entry for [nickname], or null when you two are not friends. */
    fun friendByNickname(nickname: String): FriendDto? =
        friends.firstOrNull { it.nickname.equals(nickname, ignoreCase = true) }

    /**
     * `PATCH /friends/:nickname` — saves the local remark for a friend and
     * refreshes the friend list so the contacts tab picks it up immediately.
     */
    suspend fun updateFriendRemark(nickname: String, remark: String?): ApiException? = try {
        api.updateFriendRemark(nickname, remark?.trim()?.takeIf { it.isNotBlank() })
        refreshFriends()
        null
    } catch (e: ApiException) {
        e
    }

    suspend fun deleteFriend(nickname: String): ApiException? = try {
        api.deleteFriend(nickname)
        refreshFriends()
        // The contacts tab renders rooms' members too: refresh the list so a
        // removed friend disappears without a manual pull-to-refresh.
        refreshRooms()
        null
    } catch (e: ApiException) {
        e
    }

    suspend fun blockUser(nickname: String): ApiException? = try {
        api.blockUser(nickname)
        refreshFriends()
        refreshRooms()
        null
    } catch (e: ApiException) {
        e
    }

    suspend fun unblockUser(nickname: String): ApiException? = try {
        api.unblockUser(nickname)
        refreshFriends()
        null
    } catch (e: ApiException) {
        e
    }

    // -- Realtime -------------------------------------------------------------

    /** Collects `/ws` for the lifetime of the host's `LaunchedEffect`. */
    suspend fun listen() {
        // 0.1.14：除了 `ServerEvent`（shared 的 sealed 契约，不能加成员），还有一批
        // 「服务端发了、客户端零处理」的帧走旁路总线 `RealtimeHub`。两条流各收各的，
        // 宿主那边（ChatApp）另有一个 collector 收它负责的那几条，互不影响。
        coroutineScope {
            launch { ws.events().collect { event -> applyEvent(event) } }
            launch { RealtimeHub.signals.collect { signal -> onRealtimeSignal(signal) } }
        }
    }

    // -- 旁路实时帧（data/RealtimeHub）里属于「房间/成员」的那几条 ------------

    /**
     * 私密聊天设备席位被别的设备抢走时，被抢的那台设备收到 `secret_seat_moved`。
     *
     * 私密聊天当前在 UI 上整体下线（[SECRET_CHAT_VISIBLE] = false），所以这一帧
     * **只记录状态、不弹提示**：没有入口的功能不该冒一条「密钥被移走了」出来。
     * 功能恢复（把常量改回 true）后，`ChatScreens` 里那条提示条 + [reclaimSecretSeat]
     * 的一键接管就能直接用。
     */
    var secretSeatLostRoomId by mutableStateOf<String?>(null)
        private set

    /**
     * 旁路帧的分流。
     *
     * 只认「房间/成员」这一层：投票、精华、群文件、公告发布人、服务器设置、关停与
     * 紧急公告的状态都在宿主（`MainActivity` 的 `ChatApp`）那边，这里再存一份只会有
     * 两个真相。其余 kind 一律 `Unit`（同一条 SharedFlow 是广播的，宿主也收到一份）。
     */
    private suspend fun onRealtimeSignal(signal: RealtimeHub.Signal) {
        when (signal.kind) {
            RealtimeHub.KIND_MEMBER_CARD_UPDATED -> onMemberCardUpdated(signal)
            RealtimeHub.KIND_ROOM_OWNER_CHANGED -> onRoomOwnerChanged(signal)
            RealtimeHub.KIND_ROOM_INVITE -> onRoomInvited(signal)
            RealtimeHub.KIND_SECRET_SEAT_MOVED -> onSecretSeatMoved(signal)
            RealtimeHub.KIND_HISTORY_CLEARED -> onHistoryCleared(signal)
            else -> Unit
        }
    }

    /**
     * 群名片变更（`member_card_updated`）。
     *
     * 服务端在改完名片后**紧跟一份 `members` 快照**，但旧快照只有 id+nickname
     * （R13：名片一直被抹掉）。所以这里就地改成员表，并且把已经加载出来的气泡/会话
     * 预览上的名字一起改掉——服务端 `toPublicMessage` 的 `senderDisplayName` 是
     * 「发送时刻」算出来的，不重进页面看不到新名片。
     */
    /** 对方清空了聊天记录：本机立刻清掉（服务端已经删了，别等下次刷新）。 */
    private fun onHistoryCleared(signal: RealtimeHub.Signal) {
        val roomId = signal.roomId
        if (roomId.isBlank()) return
        cache?.clearMessages(roomId)
        previews = previews - roomId
        if (activeRoom?.id == roomId) {
            clearTimeline("history_cleared")
            pinnedById.clear()
            historyCursor = 0L
            canLoadMoreHistory = false
            loadedRoomId = roomId
            publish()
        } else {
            publish()
        }
    }

    private fun onMemberCardUpdated(signal: RealtimeHub.Signal) {
        val userId = signal.userId
        if (userId.isBlank() || signal.roomId.isBlank()) return
        val room = rooms.firstOrNull { it.id == signal.roomId }
            ?: activeRoom?.takeIf { it.id == signal.roomId }
            ?: return
        val previous = room.member(userId)
        if (previous != null) {
            val renamed = previous.copy(
                nickname = signal.nickname.ifBlank { previous.nickname },
                // 空串 = 服务端清除了名片（帧里是 null），界面回落昵称。
                cardName = signal.cardName,
            )
            applyMembers(
                signal.roomId,
                room.members.map { if (it.id == userId) renamed else it },
            )
        } else {
            // 成员表里暂时没有这个人（compact 列表没带成员 / 刚进群还没拉过）：
            // 补一次全量成员，名片和角色都能一起到位。
            refreshMembersSoon(signal.roomId, maxAgeMillis = 0L)
        }
        // 名字真的变了才去改气泡（`displayName` = cardName ?: nickname）。
        val label = signal.cardName.ifBlank { signal.nickname.ifBlank { previous?.nickname.orEmpty() } }
        if (label.isNotBlank()) renameLoadedSender(signal.roomId, userId, label)
    }

    /**
     * 群主转让（`room_owner_changed`）。
     *
     * 群随后还有一条 `room_updated` 兜着，但**全服公告频道没有**（服务端只在那条
     * 路由里发这一帧），所以公告频道的群主/角色以前永远停在上一个人身上。
     *
     * 角色必须当场重算：新群主可能是我（管理入口要立刻出现），也可能是我把群主
     * 转给了别人（我要立刻掉出 creator 分支）。权威值仍以紧随其后的 `members`
     * 快照为准，这里只保证中间那几百毫秒不自相矛盾，并顺手补一次成员刷新。
     */
    private fun onRoomOwnerChanged(signal: RealtimeHub.Signal) {
        if (signal.roomId.isBlank() || signal.creatorId.isBlank()) return
        val known = rooms.firstOrNull { it.id == signal.roomId }
            ?: activeRoom?.takeIf { it.id == signal.roomId }
            ?: run {
                // 这个房间还不在列表里（刚被拉进去 / 列表是 compact 的）：补一次。
                refreshScope.launch { refreshRooms(force = false) }
                return
            }
        val previousOwner = signal.previousOwnerId.ifBlank { known.creatorId }
        val updated = known.copy(
            creatorId = signal.creatorId,
            creatorName = signal.creatorName.ifBlank { known.creatorName },
            creatorDeleted = false,
            role = when {
                signal.creatorId == myId -> RoomMember.ROLE_CREATOR
                previousOwner == myId -> RoomMember.ROLE_MEMBER
                else -> known.role
            },
            members = known.members.map { member ->
                when (member.id) {
                    signal.creatorId -> member.copy(role = RoomMember.ROLE_CREATOR)
                    previousOwner -> member.copy(role = RoomMember.ROLE_MEMBER)
                    else -> member
                }
            },
        )
        applyRoomUpdated(updated)
        refreshMembersSoon(signal.roomId, maxAgeMillis = 0L)
    }

    /**
     * 有人邀请我进群（`room_invite`，服务端 `sendToUser`）。
     *
     * 0.1.14 审核制：默认这条只是**待处理邀请**（我还不是成员，`status:"pending"`），
     * 要在通讯录「群审核」里同意才进群；`force` 直接拉入的帧里 `status:"added"`，那时
     * 我已是成员，会话列表会立刻多出这个群。两种情况都把「群审核」收件箱拉新一次，
     * 徽标不用等用户点进那一页才出现。
     */
    private suspend fun onRoomInvited(signal: RealtimeHub.Signal) {
        val who = signal.inviterName.ifBlank { "有人" }
        val room = signal.roomName.ifBlank { "一个群聊" }
        notices.tryEmit("$who 邀请你加入「$room」 · 到通讯录「群审核」里同意或拒绝")
        refreshRoomInvites()
        refreshRooms()
    }

    private fun onSecretSeatMoved(signal: RealtimeHub.Signal) {
        AppLog.ws(
            "secret_seat_moved room=${signal.roomId} from=${signal.fromDeviceId} " +
                "to=${signal.toDeviceId} at=${signal.at.orEmpty()}",
        )
        if (signal.roomId.isBlank()) return
        // 功能下线期间只记录（见 [secretSeatLostRoomId] 的注释）。
        if (!SECRET_CHAT_VISIBLE) return
        if (e2ee == null) return
        secretSeatLostRoomId = signal.roomId
        notices.tryEmit("这个私密聊天的密钥已移到另一台设备，点「重新同步密钥」可在本机重新接管")
    }

    /**
     * 一键重新接管私密聊天席位（`secret_seat_moved` 之后的动作）。
     *
     * `E2eeAccount.resyncRoom` 内部看到 `deviceBound == false` 会先调
     * `POST /rooms/:id/keys/rebind` 把席位抢回本机（服务端推 `secret_seat_moved`
     * 给原来那台设备），再领一遍所有 epoch 的钥匙。
     */
    suspend fun reclaimSecretSeat(): ApiException? {
        val roomId = secretSeatLostRoomId ?: return ApiException("NO_ROOM", "没有待接管的私密聊天")
        val room = activeRoom?.takeIf { it.id == roomId }
            ?: rooms.firstOrNull { it.id == roomId }
            ?: return ApiException("NO_ROOM", "找不到这个私密聊天（可能已经不在会话列表里）")
        val crypto = e2ee ?: return ApiException(
            "E2EE_UNAVAILABLE",
            "本会话没有加密身份，无法接管密钥",
        )
        val error = try {
            crypto.resyncRoom(room)
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ApiException("E2EE_UNAVAILABLE", e.message ?: "重新接管失败，请稍后重试")
        }
        if (error == null) {
            secretSeatLostRoomId = null
            if (activeRoom?.id == roomId) reloadTimelineForKeys()
        }
        return error
    }

    fun dismissSecretSeatNotice() {
        secretSeatLostRoomId = null
    }

    /**
     * 把本机已经加载出来的气泡/预览上的发信人名字改掉（群名片变更时用）。
     *
     * 只改 `sender != null` 的行（`sender` 为 null 的是自己发的或系统行），并且只是
     * 本机展示：下一次从服务端重拉历史时会拿到服务端算好的新名字。
     */
    private fun renameLoadedSender(roomId: String, userId: String, label: String) {
        if (activeRoom?.id == roomId) {
            var changed = false
            for (index in serverMessages.indices) {
                val row = serverMessages[index]
                if (row.senderId == userId && row.sender != null && row.sender != label) {
                    serverMessages[index] = row.copy(sender = label)
                    changed = true
                }
            }
            pinnedById.keys.toList().forEach { id ->
                val row = pinnedById[id] ?: return@forEach
                if (row.senderId == userId && row.sender != null && row.sender != label) {
                    pinnedById[id] = row.copy(sender = label)
                }
            }
            if (changed) publish()
        }
        val preview = previews[roomId]
        if (preview != null && preview.senderId == userId && preview.sender != null &&
            preview.sender != label
        ) {
            previews = previews + (roomId to preview.copy(sender = label))
        }
    }

    /** Sends one call signalling frame over the live socket; false if not open. */
    fun sendCallFrame(frame: JSONObject): Boolean = ws.send(frame)

    suspend fun applyEvent(event: ServerEvent) {
        AppLog.ws(event.javaClass.simpleName)
        when (event) {
            is ServerEvent.Connected -> {
                wsConnected = true
                // A fresh socket is the natural moment to retry whatever the
                // queue is still holding (offline sends become due again).
                ensureOutboxPump()
                if (event.reconnected) {
                    // Catch up silently — no "connected/syncing" toasts.
                    refreshRooms()
                    refreshFriends()
                    catchUp()
                    val room = activeRoom
                    if (room != null) {
                        refreshMembers(room.id)
                        if (canManageRoom(room)) loadJoinRequests()
                        // 断网期间另一台设备可能改过草稿：重连后重新拉一次（静默）。
                        draftScope.launch { restoreDraft(room.id) }
                    }
                    // 重连是「对方刚补发过密钥」最可能的时刻：静默补一轮。
                    requestKeyHealthSweep(KeySweepReason.WsReconnect)
                } else {
                    // 第一次连上（登录/换服务器）：上一份账号的禁言快照不能留到这一次，
                    // 房间列表拉回来之后由 `refreshRooms` 重新灌权威值。
                    RoomMuteSync.clear()
                }
            }

            is ServerEvent.Message -> onIncomingMessage(event.message)

            // 私密聊天对方设备在申请补发密钥：静默回应，不弹窗、不打断。
            is ServerEvent.KeyRequest -> onKeyRequest(event)

            // 私密聊天对方刚截屏：当前就在这个房间时提示一句（30 秒去重，不弹窗）。
            is ServerEvent.ScreenCaptured -> onScreenCaptured(event)

            // 私密聊天对方改了「禁止截屏与录屏」：更新房间状态，正在看就立刻加/清 FLAG_SECURE。
            is ServerEvent.ScreenProtected -> onScreenProtected(event)

            // 禁言变更（全员/单人，含解除）：整间房的禁言快照，收到就刷新输入栏，
            // 不必等自己发一条消息被 403 MUTED 之后才去拉 `GET /rooms`。
            is ServerEvent.RoomMuteUpdated -> onRoomMuteUpdated(event)

            is ServerEvent.Edited -> {
                val ui = resolveDto(event.message)
                if (ui.roomId == activeRoom?.id) {
                    upsertServerMessage(ui)
                    cache?.saveMessage(ui.toCached())
                    if (ui.pinned) pinnedById[ui.id] = ui
                    publish()
                }
                previews = previews + (ui.roomId to ui)
            }

            is ServerEvent.Deleted -> onDeleted(event)

            is ServerEvent.Pinned -> {
                val ui = resolveDto(event.message)
                if (ui.roomId == activeRoom?.id) {
                    upsertServerMessage(ui)
                    cache?.saveMessage(ui.toCached())
                    if (event.pinned) pinnedById[ui.id] = ui else pinnedById.remove(ui.id)
                    publish()
                }
            }

            is ServerEvent.Read -> {
                if (event.roomId.isBlank() || event.userId.isBlank()) return
                // 用户级折叠值：只增不减（对端 ✓✓ / 未读数都只看它，旧后端没有
                // deviceSeq 时 deviceSeq 已回落成 lastSeq）。
                val current = readsByRoom[event.roomId].orEmpty()
                val previous = current[event.userId] ?: 0L
                val folded = maxOf(previous, event.lastSeq)
                if (folded > previous) {
                    readsByRoom = readsByRoom + (event.roomId to (current + (event.userId to folded)))
                    receiptsSupported = true
                    if (activeRoom?.id == event.roomId) publish()
                }
                // 设备明细：只写这一台设备那一条。另一台设备（或本机）读得再远，
                // 都不碰本机的 lastReadSeq——否则本机的已读位置会被往回带。
                recordDeviceRead(
                    roomId = event.roomId,
                    userId = event.userId,
                    deviceId = event.deviceId,
                    lastSeq = if (event.deviceSeq > 0L) event.deviceSeq else event.lastSeq,
                    updatedAt = event.updatedAt,
                )
            }

            // 0.1.5 草稿：另一台设备改了草稿（服务端只推给其它设备）。
            is ServerEvent.Draft -> onRemoteDraft(event)

            is ServerEvent.Presence -> {
                if (event.userId.isBlank()) return
                onlineUsers = if (event.online) {
                    onlineUsers + event.userId
                } else {
                    onlineUsers - event.userId
                }
                presenceSupported = true
                publish()
            }

            is ServerEvent.Members -> {
                membersSupported = true
                applyMembers(event.roomId, event.members)
            }

            is ServerEvent.MemberJoined -> {
                membersSupported = true
                // 服务端（aegis-server `broadcastMemberChange`）只发 `{roomId,userId}`，
                // **没有** member 对象，成员明细在紧跟其后的 `members` 快照帧里。
                // 旧代码在这里 `if (id.isBlank() && nickname.isBlank()) return` 把帧丢掉，
                // 一旦快照帧丢了（重连窗口、低带宽合并）就再也没有东西能把新成员补上。
                val joined = event.member
                if (joined.id.isNotBlank() || joined.nickname.isNotBlank()) {
                    val base = activeRoom?.takeIf { it.id == event.roomId }
                        ?: rooms.firstOrNull { it.id == event.roomId }
                    val members = base?.members.orEmpty()
                        .filterNot { it.id.isNotBlank() && it.id == joined.id } + joined
                    applyMembers(event.roomId, members)
                }
                // 不管帧里有没有明细，都安排一次快照兜底（去抖/节流，不会打风暴）。
                refreshMembersSoon(event.roomId, maxAgeMillis = 0L)
            }

            is ServerEvent.MemberLeft -> {
                val room = activeRoom?.takeIf { it.id == event.roomId }
                    ?: rooms.firstOrNull { it.id == event.roomId }
                if (room != null) {
                    val members = room.members.filterNot {
                        it.id == event.userId || (event.nickname.isNotBlank() && it.nickname == event.nickname)
                    }
                    applyMembers(event.roomId, members)
                }
                refreshMembersSoon(event.roomId, maxAgeMillis = 0L)
                if (event.userId == myId) {
                    rooms = rooms.filterNot { it.id == event.roomId }
                    cache?.saveRooms(rooms)
                    if (activeRoom?.id == event.roomId) closeRoom()
                }
            }

            is ServerEvent.MemberUpdated -> {
                val room = activeRoom?.takeIf { it.id == event.roomId }
                    ?: rooms.firstOrNull { it.id == event.roomId }
                if (room != null) {
                    val members = room.members.map {
                        if (it.id == event.userId) it.copy(role = event.role) else it
                    }
                    applyMembers(event.roomId, members)
                }
                refreshMembersSoon(event.roomId, maxAgeMillis = 0L)
            }

            is ServerEvent.RoomUpdated -> applyRoomUpdated(event.room)

            is ServerEvent.RoomDeleted -> {
                if (rooms.any { it.id == event.roomId } || activeRoom?.id == event.roomId) {
                    removeRoomLocal(event.roomId)
                    notices.tryEmit("这个群聊/频道已被删除")
                }
            }

            is ServerEvent.FriendRequest -> {
                // Realtime badge: insert the request immediately, then reconcile.
                val request = event.request
                if (request.id.isNotBlank()) {
                    incomingFriendRequests = (
                        incomingFriendRequests.filterNot { it.id == request.id } + request
                        ).sortedByDescending { it.createdAt.orEmpty() }
                }
                refreshFriends()
            }

            is ServerEvent.FriendUpdate -> {
                // Accept/reject: friend list + both request lists change at once.
                refreshFriends()
            }

            is ServerEvent.JoinRequestEvent -> {
                val room = activeRoom
                if (room != null && room.id == event.request.roomId && canManageRoom(room)) {
                    joinRequests = (
                        joinRequests.filterNot { it.id == event.request.id } + event.request
                        ).filter { it.isPending }
                }
                // 通讯录「群邀请」里也有一条：在线时立刻可见，不用等用户进页面再刷新。
                refreshRoomInvites()
            }

            is ServerEvent.ServerOwnerChanged -> {
                serverOwnerId = event.ownerId
                serverOwnerNickname = event.ownerNickname
            }

            is ServerEvent.Error -> {
                // 后台协商帧（key_request）老服务端会回 UNKNOWN_FRAME_TYPE：
                // 那是我们自己发的内部帧，不该变成用户面前的一条报错。
                if (event.code == "UNKNOWN_FRAME_TYPE" && event.message.contains("key_request")) {
                    AppLog.ws("key_request 未被服务端支持（服务端需转发该帧）：${event.message}")
                    return
                }
                val text = "服务器：${event.message.ifBlank { event.code }}"
                notices.tryEmit(text)
                if (event.code == "CERT_PIN_MISMATCH") {
                    reportE2ee(E2eeProblemKind.Certificate, text)
                }
            }

            is ServerEvent.CallSignal, is ServerEvent.CallUnavailable -> {
                // 1:1 call signalling is handled by CallController via the host.
                callEvents.tryEmit(event)
            }

            // 0.1.6 换手机迁移：WsClient 解析时已同时投给 `MigrateSignalBus`
            // （迁移页/后台等待接管自己订阅），会话这边只消化掉这一帧——
            // sealed interface 的 when 必须穷尽，迁移状态不属于聊天时间线。
            is ServerEvent.MigrateRequest,
            is ServerEvent.MigrateDone,
            is ServerEvent.MigrateCancelled -> Unit

            is ServerEvent.Disconnected -> {
                wsConnected = false
                // No toast here: the chat list shows an inline "未连接" banner
                // and reconnects silently, like WeChat/Telegram.
            }
        }
    }

    private suspend fun onIncomingMessage(dto: MessageDto) {
        val ui = resolveDto(dto)
        previews = previews + (ui.roomId to ui)
        if (ui.roomId == activeRoom?.id) {
            ackDelivered(ui.clientMsgId)
            upsertServerMessage(ui)
            cache?.saveMessage(ui.toCached())
            publish()
            clearUnread(ui.roomId)
            refreshUnreadFromCache(ui.roomId)
            reportRead(ui.roomId)
        } else {
            cache?.saveMessage(ui.toCached())
            refreshUnreadFromCache(ui.roomId)
            if (ui.senderId != myId && cache == null) bumpUnread(ui.roomId)
            if (rooms.none { it.id == ui.roomId } && !roomsLoading) {
                // A DM created by the other side never announces itself; the
                // first message is the signal to re-pull the room list.
                // 自动刷新：/rooms 刚失败过就按 RefreshBackoff 等，不让
                // 每一条陌生房间的消息都去碰一次正在失败的接口。
                refreshRooms(force = false)
            }
        }
        if (ui.senderId != myId) maybeNotify(ui)
    }

    /** Hands an incoming message to the host's notification pipeline. */
    private fun maybeNotify(message: Message) {
        val room = rooms.firstOrNull { it.id == message.roomId }
            ?: activeRoom?.takeIf { it.id == message.roomId }
            ?: return
        onIncomingNotification?.invoke(
            message,
            room,
            activeRoom?.id == message.roomId,
            appForeground,
            isMuted(message.roomId),
            unread[message.roomId] ?: 1,
        )
    }

    /**
     * Decrypts one event/message. A payload whose epoch key is missing triggers
     * exactly one server key fetch and is then either decrypted or shown as
     * 「历史加密消息」(普通聊天) / 「这台设备没有此私密聊天的密钥」(私密聊天) —
     * never an exception to the WebSocket collector, and never 「正在获取密钥」.
     *
     * [dto]'s own room is resolved, not just the open one: a preview row of a
     * background room must not keep a placeholder that the list then renders.
     */
    private suspend fun resolveDto(dto: MessageDto): Message {
        var ui = dto.toUi()
        if (ui.decryptionPending) {
            val room = rooms.firstOrNull { it.id == dto.roomId }
                ?: activeRoom?.takeIf { it.id == dto.roomId }
            if (room != null && roomNeedsEncryption(room) && e2ee?.syncCurrentEpoch(room) == true) {
                ui = dto.toUi()
            }
            if (ui.decryptionPending) {
                // 普通聊天：静默成「历史加密消息」；私密聊天：单条占位（可点重试）。
                // 两种情况都不弹对话框——换设备后服务器还没下发密钥时这是常态。
                ui = settleCipherRow(ui)
            }
        }
        return ui
    }

    /**
     * "重试" for the cannot-decrypt dialog: re-syncs every known epoch of the
     * open room from the server and re-maps the timeline so rows that were
     * stuck on "无法解密" resolve in place.
     */
    suspend fun resyncRoomKeys(): ApiException? {
        val room = activeRoom ?: return ApiException("NO_ROOM", "当前不在任何房间")
        val crypto = e2ee ?: return ApiException(
            "E2EE_UNAVAILABLE",
            "本会话没有加密身份，无法同步密钥",
        )
        return try {
            roomEncryption = crypto.resyncRoom(room)
            allowE2eeReport(E2eeProblemKind.CannotDecrypt)
            // Re-map the timeline from the server now that the keys are in
            // memory: rows stuck on "无法解密" become readable in place.
            clearTimeline("resync:4658")
            pinnedById.clear()
            historyCursor = 0L
            canLoadMoreHistory = true
            publish()
            // auto = true pages through until the newest message, so the room
            // does not jump back to its oldest page after the re-sync.
            loadHistory(auto = true)
            null
        } catch (e: Exception) {
            ApiException("E2EE_UNAVAILABLE", e.message ?: "同步房间密钥失败，请稍后重试")
        }
    }

    private fun onDeleted(event: ServerEvent.Deleted) {
        if (event.messageId.isBlank()) return
        // `scope=me` is per-user: only drop the row when *this* account hid it.
        // 服务端 scope=all 的帧带的是 `senderId`（没有 `actorId`），WsClient 已经
        // 回落读它；两边都缺（老后端）时按「本机隐藏」处理，宁可少删也不错删。
        val hiddenForMe = event.scope == "me" &&
            (event.actorId.isNullOrBlank() || event.actorId == myId)
        // scope 为空 / 不认识：按「对所有人撤回」处理——服务端过滤掉了这条，
        // 本机留着只会和刷新后的状态不一致。
        val hiddenForEveryone = event.scope == "all" || event.scope.isBlank()
        if (!hiddenForMe && !hiddenForEveryone) return
        if (event.roomId.isNotBlank() && event.roomId != activeRoom?.id) {
            recallInOtherRoom(event.roomId, event.messageId, forEveryone = hiddenForEveryone)
            return
        }
        removeLocal(event.messageId, forEveryone = hiddenForEveryone)
    }

    /**
     * 上线补洞（0.1.6）：断线 / 进程休眠期间漏掉的消息按 **seq 窗口**补齐。
     *
     * 页大小、跳号（整段被删除、只对我隐藏的 seq）、页预算、`正在同步 N 条` 进度和
     * 游标落盘全部由 [MessageCatchUp] + [SeqGap] 负责。这里**不再**用
     * 「这一页不满 / 为空就停」判断结束——那会让一整段不可见 seq 每次重连都重下，
     * 游标永远不前进，最后看起来像「客户端自己卡在离线」。
     *
     * 静默执行：重连不弹横幅、不 toast。
     */
    private suspend fun catchUp() {
        val room = activeRoom
        if (room != null && !historyLoading) catchUpRoom(room)
        syncAllRooms()
        // 断线期间漏掉的成员帧（member_joined / members 快照）没有任何补偿：
        // 重连时按「新鲜度」把当前会话的成员列表自动补一次，不用用户手动刷新。
        room?.let { refreshMembersSoon(it.id, maxAgeMillis = 0L) }
    }

    /** 当前打开的房间：从本机时间线已有的位置补到最新。 */
    private suspend fun catchUpRoom(room: RoomDto) {
        val generation = loadGeneration
        historyLoading = true
        try {
            // 打开中的房间以「本机时间线确实拿到的位置」为准：15 分钟兜底只
            // *通告* 消息、不下载，不能拿它的游标跳过这些行。
            val local = maxOf(historyCursor, cache?.localLastSeq(room.id) ?: 0L)
            val since = if (local > 0L) local else catchUpEngine.cursorFor(room.id)
            val result = catchUpEngine.run(
                roomId = room.id,
                sinceSeq = since,
                onPage = { page, _ ->
                    // 用户切走 / 换了房间：这一页不并进新的时间线（游标仍由引擎推进）。
                    if (activeRoom?.id == room.id && generation == loadGeneration) {
                        mergeIncoming(page)
                    }
                },
            )
            if (activeRoom?.id != room.id || generation != loadGeneration) return
            historyCursor = maxOf(historyCursor, result.cursor, result.lastSeq)
            // 引擎被页预算截断 → 还有更新的消息没拿到，保留「继续加载」入口。
            canLoadMoreHistory = !result.complete
            loadPinned(room.id)
            refreshReceipts(room.id)
            publish()
            reportRead(room.id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: ApiException) {
            // Silent: reconnection must not spam the user with banners.
        } finally {
            // 正常结束时引擎自己 clear；取消 / 异常时这里兜底，别让顶栏一直挂「正在同步」。
            SyncProgress.clear()
            if (generation == loadGeneration) historyLoading = false
        }
    }

    // -- Internals ------------------------------------------------------------

    private fun upsertServerMessage(message: Message) {
        val merged = ChatTimeline.merge(serverMessages.toList(), listOf(message))
        clearTimeline("c4751:4751")
        serverMessages.addAll(merged)
    }

    /**
     * 唯一的时间线清空入口（诊断用）：任何清空都会打一行 `CHAT clear` 日志，
     * 带有位置原因与清空前的行数，方便从 adb 精确定位「消息消失」发生在哪。
     */
    private fun clearTimeline(reason: String) {
        if (serverMessages.isNotEmpty()) {
            AppLog.event("CHAT", "clear $reason room=${activeRoom?.id ?: "-"} rows=${serverMessages.size}")
        }
        serverMessages.clear()
    }

    private fun publish() {
        val pinnedFirst = ChatTimeline.merge(pinnedById.values.toList(), serverMessages)
        // Defensive: a WS echo may already have persisted a row whose REST
        // response we are still waiting for. Never show it twice.
        val persistedClientIds = serverMessages.mapNotNull { it.clientMsgId }.toSet()
        val stillPending = pendingRows(activeRoom?.id).filterNot { message ->
            message.clientMsgId != null && message.clientMsgId in persistedClientIds
        }
        val merged = ChatTimeline.merge(pinnedFirst, stillPending)
            // Invariants the LazyColumn relies on: non-blank, unique ids sorted by
            // seq. Duplicates here used to render as overlapping bubbles.
            .filter { it.id.isNotBlank() }
            .distinctBy { it.id }
        val roomId = activeRoom?.id
        // Soft-deleted (1.6.0) account holders show the tombstone name in history.
        val deletedSenderIds = activeRoom?.members.orEmpty()
            .asSequence()
            .filter { it.deleted }
            .map { it.id }
            .toSet()
        val reads = roomId?.let { readsByRoom[it] }.orEmpty()
        // `ChatTimeline` now lives in `shared`, where the default `strings` follows the
        // OS locale; the app's own language choice wins here.
        messages = ChatTimeline.withReplySnapshots(merged, stringsNow()).map { message ->
            when {
                message.mine -> if (message.status == MessageStatus.Sent && message.seq > 0) {
                    message.copy(readByOthers = ReadTracker.isReadByOthers(reads, myId, message.seq))
                } else {
                    message
                }

                else -> message.copy(
                    senderOnline = message.senderId?.let { it in onlineUsers } == true,
                    // Soft-deleted senders keep their history but show the tombstone.
                    sender = if (message.senderId in deletedSenderIds) "已注销用户" else message.sender,
                )
            }
        }
        pinned = ChatTimeline.pinnedFrom(messages)
        AppLog.event(
            "CHAT",
            "publish room=${roomId ?: "-"} rows=${serverMessages.size} " +
                "visible=${messages.size} loaded=${loadedRoomId ?: "-"}",
        )
        publishSecretChatState()
    }

    /**
     * 把「哪些房间是私密聊天」「哪些昵称是好友」「私密聊天是不是缺钥匙」同步给
     * [SecretChatHub]：聊天页/会话列表/好友资料页都是纯展示组件，从这里读这几项，
     * 这样它们不用改宿主也能按私密聊天渲染。
     */
    private fun publishSecretChatState() {
        val secretIds = secretRoomIdSet()
        SecretChatHub.publish(
            secretRoomIds = secretIds,
            friends = friends.map { it.nickname.trim().lowercase() }.toSet(),
            // 0.1.12：只在**真的没有钥匙**时给一条可操作的提示条（带「在本设备新建密钥」
            // /「申请补发」按钮）。有钥匙时一条都不显示，缺某一条消息仍然只降级成
            // 单条气泡占位（点一下重试）。
            keyMissing = activeSecretKeyMissing,
            // 本设备连身份密钥都没有时，提示条的按钮要换成「在本设备新建密钥」。
            identityMissing = e2ee != null && !e2eeAvailable,
            identityLocalOnly = e2ee?.lastBootstrapResult()?.state == IdentityState.LocalOnly,
        )
        // 私密聊天不进全局搜索索引（SearchIndex 只认 id，不认加密模式）。
        SecretRoomRegistry.publish(secretIds)
        // 设置页里的「自动帮别人补发密钥」开关也读这里（纯展示组件，不接宿主）。
        KeyHealthHub.publish(autoResend = autoResendKeysToOthers, reason = null)
    }

    private fun latestSeq(): Long = maxOf(
        ReadTracker.maxSeq(serverMessages),
        ReadTracker.maxSeq(pendingRows()),
    )

    private fun refreshUnreadFromCache(roomId: String) {
        val store = cache ?: return
        val count = store.unreadCount(roomId, myId)
        unread = if (count > 0) unread + (roomId to count) else unread - roomId
    }

    private fun bumpUnread(roomId: String) {
        unread = unread + (roomId to ((unread[roomId] ?: 0) + 1))
    }

    private fun clearUnread(roomId: String) {
        if (unread.containsKey(roomId)) unread = unread - roomId
    }

    private fun MessageDto.toUi(): Message {
        val decrypted = resolveText(this)
        val attachment = enc?.attachment
        val legacyAttachment = attachmentId != null && attachment == null
        // 这条密文属于私密聊天还是历史遗留的加密房间？决定解不开时显示哪一行字。
        val secret = isSecretRoom(roomId)
        // 私密聊天解不开 = 这条消息是另一台设备加密的；普通聊天的历史密文静默成一行。
        val cipherText = if (secret) {
            E2eeAccount.SECRET_MESSAGE_LOCKED_TEXT
        } else {
            E2eeAccount.HISTORY_CIPHER_TEXT
        }
        // 0.1.10 群名片：气泡上的名字取 `senderDisplayName ?: senderCardName ?: nickname`
        // （见 [MessageDto.senderLabel]）。旧后端两个新字段都是 null，
        // 这里拿到的就是原来的 `senderName`，行为与以前完全一致。
        // 只改展示，不动发送/队列/分页那几段。
        val displayName = senderLabel
        return Message(
            id = id,
            sender = displayName.takeIf { senderId != myId },
            text = when {
                isDeleted -> "消息已删除"
                // 不再出现「正在获取密钥」：解不开就是一条静默的历史密文。
                decrypted.state == MessageEncryption.Failed -> cipherText
                decrypted.state == MessageEncryption.NeedsKeys -> cipherText
                else -> decrypted.text
            },
            time = formatTime(createdAt),
            mine = senderId == myId,
            system = false,
            senderColor = identityColor(senderId),
            senderId = senderId,
            roomId = roomId,
            replyToId = replyToId,
            forwardedFrom = forwardedFrom,
            pinned = pinned,
            edited = isEdited,
            seq = seq,
            clientMsgId = clientMsgId,
            kind = kind,
            attachmentId = attachmentId,
            encrypted = decrypted.state == MessageEncryption.Encrypted || attachment != null,
            notEncrypted = if (legacyAttachment) true else decrypted.state == MessageEncryption.LegacyPlaintext,
            // 普通聊天解不开的历史密文完全静默（不挂红色「无法解密」）；
            // 私密聊天才留标记，配合「申请补发」那一条。
            decryptFailed = secret && decrypted.state == MessageEncryption.Failed,
            decryptionPending = decrypted.state == MessageEncryption.NeedsKeys,
            fileName = attachment?.name?.takeIf { it.isNotBlank() },
            fileMime = attachment?.mime?.takeIf { it.isNotBlank() },
            fileSize = attachment?.size ?: 0L,
            durationMs = if (durationMs > 0) durationMs else (attachment?.durationMs ?: 0L),
            attachmentEnc = attachment,
            createdAtMillis = ReadTracker.epochMillis(createdAt),
            // 0.1.13 名片：不搬这两个字段，卡片就退回纯文本渲染（服务端数据是对的）。
            cardUserId = cardUserId,
            cardUser = cardUser,
        )
    }

    private fun CachedMessage.toUi(): Message = Message(
        id = id,
        sender = senderName.takeIf { senderId != myId },
        text = text,
        time = formatTime(createdAt),
        mine = senderId == myId,
        // 撤回占位：缓存里没有 `system` 列，靠 `kind` 标记落盘，这里还原成居中一行。
        system = kind == RECALLED_KIND,
        senderColor = identityColor(senderId),
        senderId = senderId,
        roomId = roomId,
        replyToId = replyToId,
        replyToSender = replyToSender,
        replyToText = replyToText,
        forwardedFrom = forwardedFrom,
        pinned = pinned,
        edited = edited,
        seq = seq,
        status = status,
        clientMsgId = clientMsgId,
        kind = kind,
        attachmentId = attachmentId,
        encrypted = encrypted,
        notEncrypted = notEncrypted,
        decryptFailed = decryptFailed,
        fileName = fileName,
        fileMime = fileMime,
        fileSize = fileSize,
        durationMs = durationMs,
        attachmentEnc = attachmentEnc,
        attachmentFailed = attachmentFailed,
        createdAtMillis = createdAtMillis,
        // 0.1.13 名片：离线缓存读回来的名片字段也要带上（否则重启后卡片变文本）。
        cardUserId = cardUserId,
        cardUser = cardUser,
    )

    private fun Message.toCached(): CachedMessage = CachedMessage(
        id = id,
        roomId = roomId,
        seq = seq,
        senderId = senderId.orEmpty(),
        senderName = sender ?: myNickname,
        text = text,
        replyToId = replyToId,
        replyToSender = replyToSender,
        replyToText = replyToText,
        forwardedFrom = forwardedFrom,
        pinned = pinned,
        edited = edited,
        createdAt = if (createdAtMillis > 0) Instant.ofEpochMilli(createdAtMillis).toString() else null,
        createdAtMillis = createdAtMillis,
        clientMsgId = clientMsgId,
        kind = kind,
        attachmentId = attachmentId,
        encrypted = encrypted,
        notEncrypted = notEncrypted,
        decryptFailed = decryptFailed,
        status = status,
        fileName = fileName,
        fileMime = fileMime,
        fileSize = fileSize,
        durationMs = voiceDurationMs,
        attachmentEnc = attachmentEnc,
        attachmentFailed = attachmentFailed,
        // 0.1.13 名片：落库时带上（只在缓存里丢，界面立刻退回文本）。
        cardUserId = cardUserId,
        cardUser = cardUser,
    )

    /** Best-effort decryption; documents without `enc` are legacy plaintext. */
    private fun resolveText(dto: MessageDto): DecryptedMessage = try {
        e2ee?.decryptMessage(dto.roomId, dto)
            ?: DecryptedMessage(dto.text, MessageEncryption.LegacyPlaintext)
    } catch (e: Exception) {
        DecryptedMessage(E2eeAccount.FAILED_TEXT, MessageEncryption.Failed)
    }

    private fun com.aegis.chat.e2ee.EncryptedText.toMessageEnc(
        attachment: AttachmentEnc? = null,
    ): MessageEnc = MessageEnc(
        version = version,
        alg = alg,
        epoch = epoch,
        attachment = attachment,
        // 0.1.2 信封：密文本体跟着元数据一起进 `enc`（服务器只透传、不解析）。
        ciphertext = ciphertext.takeIf { it.isNotBlank() },
    )

    private fun formatTime(iso: String?): String {
        if (iso.isNullOrBlank()) return ""
        return try {
            val zone = ZoneId.systemDefault()
            val zoned = Instant.parse(iso).atZone(zone)
            val time = zoned.toLocalTime().format(TIME_FORMAT)
            if (zoned.toLocalDate() == LocalDate.now(zone)) time else zoned.toLocalDate().format(DATE_FORMAT) + " " + time
        } catch (_: Exception) {
            ""
        }
    }

    private fun nowTimeLabel(): String = LocalTime.now().format(TIME_FORMAT)

    private companion object {
        /**
         * 页大小不再是常量：首次进房间 `DataSaver.initialHistoryLimit()`（低带宽 30 /
         * 正常 50），之后每页 `DataSaver.pageSize(api.lastRtt())`（慢网 30 / 快网 100）。
         */
        const val MAX_AUTO_PAGES = 40
        const val LOCAL_ID_PREFIX = "local-"

        /**
         * 成员列表的「新鲜度」：超过这么久没拉到，就认为可能漏了 WS 帧，
         * 重连 / 回到前台 / 打开群成员页时自动补一次（不需要用户手动刷新）。
         */
        const val MEMBERS_FRESH_MS = 15_000L

        /** 同一房间成员刷新的去抖窗口（服务端一次成员变更会连发 2 帧）。 */
        const val MEMBERS_REFRESH_DEBOUNCE_MS = 400L

        /** 好友 / 申请 / 黑名单回到前台时的最小刷新间隔（这些没有 WS 帧）。 */
        const val FRIENDS_FRESH_MS = 60_000L

        /**
         * 撤回占位行的 id 前缀 / 缓存标记 / 文案。
         *
         * 服务端在 `scope=all` 撤回后把消息整条过滤掉，客户端拿不到任何 tombstone，
         * 所以「撤回了一条消息」这条只能是本机造的；`kind` 让它能落进
         * `messages.kind` 列（`CachedMessage.system` 不存在，不为此改库）。
         */
        const val RECALL_ROW_PREFIX = "sys-recalled-"
        const val RECALLED_KIND = "recalled"
        const val RECALL_OWN_TEXT = "你撤回了一条消息"
        const val RECALL_PEER_TEXT = "对方撤回了一条消息"
        const val DISCONNECT_NOTICE_INTERVAL_MS = 5_000L
        const val READ_REPORT_THROTTLE_MS = 2_000L

        /** 同房间「对方截屏」应用内提示的最小间隔（连拍不刷屏）。 */
        const val SCREEN_CAPTURE_NOTICE_DEDUPE_MS = 30_000L

        /** 应用内提示原文：只说对方截了屏，不说「已拦截」。 */
        const val SCREEN_CAPTURED_NOTICE = "对方截取了屏幕截图"

        /** 草稿上传的防抖窗口（切换会话/返回列表会立即 flush，不等它）。 */
        const val DRAFT_DEBOUNCE_MS = 800L

        /** Bounds for the outbox pump's sleep between retry windows. */
        const val MIN_PUMP_DELAY_MS = 100L
        const val MAX_PUMP_DELAY_MS = 60_000L

        /** Backend `POST /uploads` cap: attachments above this cannot be sent. */
        const val MAX_ATTACHMENT_BYTES = 10 * 1024 * 1024

        /** 补好密钥后重拉后台房间的页数上限（私密聊天是 1:1，不需要无限翻）。 */
        const val KEY_REPAIR_MAX_PAGES = 4

        /**
         * 「按 messageId 找一条消息」：服务端没有 `GET /messages/:id`，只能从
         * seq 0 逐页往后翻。200/页 × 25 页 = 5000 条，足够覆盖群聊的常见跳转，
         * 又不至于为了跳一条老消息把整段历史下完。
         */
        const val RESOLVE_PAGE_LIMIT = 200
        const val MAX_RESOLVE_PAGES = 25

        val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
        val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd")
    }
}

/**
 * 「跳到原消息 / 查看信息」的会话侧入口（纯展示组件从这里读）。
 *
 * 和 [SecretChatHub] / [KeyHealthHub] 一样是进程内单例：`ChatScreens` 是纯
 * Composable，拿不到 `ChatSession`；由 [ChatSession] 在构造时挂上来。返回
 * (能否滚到, 失败原因) —— 失败原因会以 toast 出现，绝不留空屏。
 */
object MessageLookup {

    private var session: ChatSession? = null

    fun attach(session: ChatSession) {
        this.session = session
    }

    /** true = 已经并进时间线，可以滚过去；false + 文案 = 明确原因。 */
    suspend fun resolve(roomId: String, messageId: String): Pair<Boolean, String?> {
        val active = session ?: return false to "会话还没准备好，稍后再试"
        return active.resolveMessageById(roomId, messageId)
    }
}
