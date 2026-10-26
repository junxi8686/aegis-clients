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
import com.aegis.chat.data.Message
import com.aegis.chat.data.MessageStatus
import com.aegis.chat.data.ReadTracker
import com.aegis.chat.e2ee.DecryptedMessage
import com.aegis.chat.e2ee.E2eeAccount
import com.aegis.chat.e2ee.MessageEncryption
import com.aegis.chat.e2ee.RoomEncryption
import com.aegis.chat.log.AppLog
import com.aegis.chat.net.ApiClient
import com.aegis.chat.net.ApiException
import com.aegis.chat.net.AttachmentEnc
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
import com.aegis.chat.net.RoomMember
import com.aegis.chat.net.RoomPermissions
import com.aegis.chat.net.RoomSearchDto
import com.aegis.chat.net.ServerOwnerDto
import com.aegis.chat.net.ServerEvent
import com.aegis.chat.net.StoredAccount
import com.aegis.chat.net.WsClient
import com.aegis.chat.net.userMessage
import kotlinx.coroutines.Dispatchers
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
 * Live state for one logged-in account on one server: rooms, the open room's
 * message timeline, pinned messages, receipts, presence, mute flags, friends
 * and the WebSocket subscription.
 *
 * Everything is rendered from a local SQLite cache first ([cache]) and then
 * synced incrementally from `lastSeq`; the class owns no Android `Context` and
 * starts no coroutines of its own: the host composable calls the suspend
 * functions from its own scope and collects [listen] in a `LaunchedEffect`.
 */
class ChatSession(
    private val baseUrl: String,
    private val actor: StoredAccount,
    private val api: ApiClient = ApiClient(baseUrl) { actor.token },
    private val ws: WsClient = WsClient(baseUrl) { actor.token },
    /**
     * Client-side E2EE for this account, or null for a plaintext-only session
     * (old backend / no identity on this device). When present, outgoing text is
     * sealed and incoming payloads are opened transparently.
     */
    private val e2ee: E2eeAccount? = null,
    /** Offline cache for this (server, account); null keeps everything in memory. */
    private val cache: ChatCache? = null,
) {
    val myId: String get() = actor.id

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

    /** True when opening the room stopped paging at [MAX_AUTO_PAGES]. */
    var canLoadMoreHistory by mutableStateOf(false)
        private set

    /** Whether the currently open room can be encrypted/decrypted on this device. */
    var roomEncryption by mutableStateOf(RoomEncryption.Unavailable)
        private set

    /** True when this account has an E2EE identity on this device. */
    val e2eeAvailable: Boolean get() = e2ee?.hasIdentity == true

    /** One-line E2EE status for the settings screen (empty when no session). */
    fun e2eeStatusLabel(keystoreBacked: Boolean = true): String =
        e2ee?.encryptionStatusLabel(keystoreBacked) ?: "E2EE 未启用（明文模式）"

    /**
     * Real upload progress (0..1) for pending attachment messages, keyed by the
     * local message id. Fed by [ApiClient.upload]'s write callback on the IO
     * thread — this is actual bytes on the wire, never a timer.
     */
    val uploadProgress = mutableStateMapOf<String, Float>()

    /** True while the `/ws` socket is open (no reconnect pending). */
    var wsConnected by mutableStateOf(false)
        private set

    /** Set by the host: true while the activity is resumed (notification gating). */
    var appForeground: Boolean = true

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
     * 1:1 call signalling frames relayed through this session's WebSocket.
     * Collected by the host's `CallController`; kept separate from chat events
     * so call handling never touches the room timeline.
     */
    val callEvents = MutableSharedFlow<ServerEvent>(extraBufferCapacity = 64)

    private val serverMessages = mutableListOf<Message>()
    private val pendingMessages = mutableListOf<Message>()
    private val pinnedById = linkedMapOf<String, Message>()
    /** Large uploads are serialized (one at a time) to avoid saturating the link. */
    private val uploadMutex = Mutex()
    private var historyCursor = 0L
    /** Incremented on every room switch; stale loads must not touch the list. */
    private var loadGeneration = 0L
    private var lastDisconnectNoticeAt = 0L
    private val readReportedAt = mutableMapOf<String, Long>()
    private var receiptsSupported: Boolean? = null
    private var presenceSupported: Boolean? = null
    private var membersSupported: Boolean? = null

    /**
     * Decoded images by `/uploads` id (small LRU: chat scroll-back should not
     * re-download a picture). Images are always fetched with the account token,
     * decoded off the main thread, and never written to disk.
     */
    private val imageCache = object : LruCache<String, ImageBitmap>(24) {}

    init {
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
    }

    // -- Rooms ----------------------------------------------------------------

    suspend fun refreshRooms(): ApiException? {
        if (roomsLoading) return null
        roomsLoading = true
        roomsError = null
        return try {
            val remote = api.rooms()
            rooms = remote
            cache?.saveRooms(remote)
            syncAllRooms()
            null
        } catch (e: ApiException) {
            roomsError = e.userMessage()
            e
        } finally {
            roomsLoading = false
            roomsLoadedOnce = true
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
            applyMembers(roomId, members)
            null
        } catch (e: ApiException) {
            if (e.isUnsupportedEndpoint) membersSupported = false
            e
        }
    }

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

    private fun applyMembers(roomId: String, members: List<RoomMember>) {
        if (members.isEmpty()) return
        // Member lists carry backend presence; keep the online set in sync.
        val online = members.filter { it.online }.map { it.id }
        val offline = members.filterNot { it.online }.map { it.id }
        if (online.isNotEmpty() || offline.isNotEmpty()) {
            onlineUsers = (onlineUsers + online) - offline.toSet()
        }
        val current = rooms
        val known = current.firstOrNull { it.id == roomId }
        if (known != null) {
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
        val previous = rooms.firstOrNull { it.id == updated.id }
        val members = updated.members.map { member ->
            member.copy(online = previous?.member(member.id)?.online ?: member.online)
        }
        val merged = updated.copy(members = members)
        rooms = if (rooms.any { it.id == merged.id }) {
            rooms.map { if (it.id == merged.id) merged else it }
        } else {
            rooms + merged
        }
        cache?.saveRooms(rooms)
        if (activeRoom?.id == merged.id) activeRoom = merged
        publish()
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
     * Opens a room: cached messages are painted synchronously first, then only
     * the messages after the local `lastSeq` are fetched (`afterSeq`).
     */
    suspend fun openRoom(room: RoomDto): ApiException? {
        val generation = ++loadGeneration
        activeRoom = room
        serverMessages.clear()
        pendingMessages.clear()
        pinnedById.clear()
        historyCursor = 0L
        historyError = null
        canLoadMoreHistory = false
        messages = emptyList()
        pinned = emptyList()
        joinRequests = emptyList()
        activeInviteLink = null
        groupError = null
        clearUnread(room.id)
        // 1) Local cache first: no loading screen for known conversations.
        val cached = cache?.loadMessages(room.id).orEmpty()
        if (cached.isNotEmpty()) {
            serverMessages.addAll(cached.map { it.toUi() })
            historyCursor = cached.maxOf { it.seq }
        }
        // Restore/establish the room key before mapping any ciphertext.
        roomEncryption = try {
            e2ee?.ensureRoom(room) ?: RoomEncryption.Unavailable
        } catch (e: Exception) {
            RoomEncryption.Unavailable
        }
        publish()
        // 2) Incremental sync from the local cursor (0 for a brand-new room).
        val error = loadHistory(auto = true, generation = generation)
        loadPinned(room.id)
        refreshMembers(room.id)
        refreshReceipts(room.id)
        refreshPresence(room.id)
        reportRead(room.id)
        return error
    }

    fun closeRoom() {
        loadGeneration += 1
        historyLoading = false
        activeRoom = null
        serverMessages.clear()
        pendingMessages.clear()
        pinnedById.clear()
        messages = emptyList()
        pinned = emptyList()
        historyCursor = 0L
        historyError = null
        canLoadMoreHistory = false
        roomEncryption = RoomEncryption.Unavailable
    }

    /** Continues paging from the last loaded `seq` (the "load more" button). */
    suspend fun loadMoreHistory(): ApiException? = loadHistory(auto = false)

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
            while (true) {
                val page = api.messages(room.id, afterSeq = historyCursor, limit = PAGE_SIZE)
                // The user may have switched rooms while the call was in flight.
                if (activeRoom?.id != room.id || generation != loadGeneration) return null
                mergePage(page)
                pages += 1
                val full = page.messages.size >= PAGE_SIZE
                if (!full) {
                    canLoadMoreHistory = false
                    break
                }
                if (pages >= MAX_AUTO_PAGES) {
                    canLoadMoreHistory = true
                    break
                }
                if (!auto) {
                    canLoadMoreHistory = true
                    break
                }
            }
            publish()
            reportRead(room.id)
            null
        } catch (e: ApiException) {
            historyError = e.userMessage()
            publish()
            e
        } finally {
            if (generation == loadGeneration) historyLoading = false
        }
    }

    /** Incremental catch-up for every cached room (startup / reconnect / refresh). */
    private suspend fun syncAllRooms() {
        val activeId = activeRoom?.id
        rooms.forEach { room ->
            if (room.id == activeId) return@forEach
            val localSeq = cache?.localLastSeq(room.id) ?: 0L
            try {
                var cursor = localSeq
                var pages = 0
                while (pages < SYNC_MAX_PAGES) {
                    val page = api.messages(room.id, afterSeq = cursor, limit = PAGE_SIZE)
                    if (page.messages.isEmpty()) break
                    val mapped = page.messages.map { it.toUi() }
                    cache?.saveMessages(mapped.filter { it.seq > 0 && it.status == MessageStatus.Sent }.map { it.toCached() })
                    mapped.lastOrNull()?.let { previews = previews + (room.id to it) }
                    cursor = maxOf(cursor, page.lastSeq, mapped.maxOfOrNull { it.seq } ?: cursor)
                    pages += 1
                    refreshUnreadFromCache(room.id)
                    if (page.messages.size < PAGE_SIZE) break
                }
            } catch (_: ApiException) {
                // One offline room must not break the rest of the list refresh.
            }
        }
    }

    private suspend fun mergePage(page: MessagesPage) {
        val incoming = mapDtos(page.messages)
        incoming.forEach { message ->
            message.clientMsgId?.let { key -> pendingMessages.removeAll { it.clientMsgId == key } }
        }
        val merged = ChatTimeline.merge(serverMessages, incoming)
        serverMessages.clear()
        serverMessages.addAll(merged)
        val persistable = incoming.filter { it.seq > 0 && it.status == MessageStatus.Sent }
        cache?.saveMessages(persistable.map { it.toCached() })
        historyCursor = maxOf(historyCursor, page.lastSeq, incoming.maxOfOrNull { it.seq } ?: 0L)
        incoming.lastOrNull()?.let { previews = previews + (it.roomId to it) }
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
            val room = activeRoom
            if (room != null && e2ee?.syncCurrentEpoch(room) == true) {
                mapped = dtos.map { it.toUi() }
            }
        }
        return mapped.map { message ->
            if (message.decryptionPending) {
                message.copy(
                    decryptionPending = false,
                    decryptFailed = true,
                    text = E2eeAccount.FAILED_TEXT,
                )
            } else {
                message
            }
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

    // -- Read receipts / presence ---------------------------------------------

    /** Refreshes other members' read cursors (drives the ✓✓ ticks). */
    suspend fun refreshReceipts(roomId: String? = activeRoom?.id): ApiException? {
        val target = roomId ?: return null
        if (receiptsSupported == false) return null
        return try {
            val list = api.roomReads(target)
            receiptsSupported = true
            readsByRoom = readsByRoom + (target to list.associate { it.userId to it.lastSeq })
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
            api.markRead(target, latestSeq)
            receiptsSupported = true
        } catch (e: ApiException) {
            if (e.isUnsupportedEndpoint) receiptsSupported = false
        }
    }

    // -- Sending (optimistic) -------------------------------------------------

    suspend fun send(text: String, replyToId: String? = null): ApiException? {
        val room = activeRoom ?: return ApiException("NO_ROOM", "当前不在任何房间")
        if (!canSendIn(room)) {
            return ApiException("FORBIDDEN", "当前频道仅管理员可以发言")
        }
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val quoted = replyToId?.let { id -> (serverMessages + pendingMessages).firstOrNull { it.id == id } }
        val clientMsgId = "cmid-" + UUID.randomUUID().toString()
        val encrypted = e2ee?.canEncrypt(room.id) == true
        val local = Message(
            id = LOCAL_ID_PREFIX + clientMsgId,
            text = trimmed,
            time = nowTimeLabel(),
            mine = true,
            senderId = myId,
            roomId = room.id,
            replyToId = replyToId,
            replyToSender = quoted?.displaySender,
            replyToText = quoted?.text,
            status = MessageStatus.Pending,
            clientMsgId = clientMsgId,
            encrypted = encrypted,
            notEncrypted = !encrypted,
            createdAtMillis = System.currentTimeMillis(),
        )
        pendingMessages.add(local)
        publish()
        return transmit(room.id, local)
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
        // Photos/files must be encrypted: never fall back to a plaintext upload.
        if (e2ee?.canEncrypt(room.id) != true) {
            return ApiException(
                "E2EE_UNAVAILABLE",
                "当前会话未启用端到端加密，照片和文件必须加密后才能发送",
            )
        }
        val quoted = replyToId?.let { id -> (serverMessages + pendingMessages).firstOrNull { it.id == id } }
        val clientMsgId = "cmid-" + UUID.randomUUID().toString()
        val local = Message(
            id = LOCAL_ID_PREFIX + clientMsgId,
            text = caption.trim(),
            time = nowTimeLabel(),
            mine = true,
            senderId = myId,
            roomId = room.id,
            replyToId = replyToId,
            replyToSender = quoted?.displaySender,
            replyToText = quoted?.text,
            status = MessageStatus.Pending,
            clientMsgId = clientMsgId,
            kind = kind,
            fileName = fileName,
            fileMime = mime,
            fileSize = bytes.size.toLong(),
            durationMs = durationMs,
            localImageBytes = if (kind == "image") bytes else null,
            localFileBytes = if (kind == "image") null else bytes,
            encrypted = true,
            attachmentUploading = true,
            createdAtMillis = System.currentTimeMillis(),
        )
        pendingMessages.add(local)
        publish()
        return uploadAndTransmit(room.id, local)
    }

    /** Re-sends a failed row with the exact same `clientMsgId` (idempotent). */
    suspend fun retry(localId: String): ApiException? {
        val room = activeRoom ?: return ApiException("NO_ROOM", "当前不在任何房间")
        val index = pendingMessages.indexOfFirst { it.id == localId }
        if (index < 0) return null
        val previous = pendingMessages[index]
        val retried = previous.copy(
            status = MessageStatus.Pending,
            failureReason = null,
            attachmentFailed = false,
        )
        pendingMessages[index] = retried
        publish()
        return if ((retried.kind == "image" || retried.kind == "file" || retried.kind == "voice") &&
            (retried.localImageBytes != null || retried.localFileBytes != null)
        ) {
            uploadAndTransmit(room.id, retried)
        } else {
            transmit(room.id, retried)
        }
    }

    /**
     * Seals the local attachment bytes, uploads the ciphertext with real
     * progress and sends the message with the attachment metadata. Retrying
     * reuses the same local bytes and the same `clientMsgId`.
     */
    private suspend fun uploadAndTransmit(roomId: String, local: Message): ApiException? {
        val bytes = local.localImageBytes ?: local.localFileBytes ?: return null
        val crypto = e2ee
        if (crypto?.canEncrypt(roomId) != true) {
            val error = ApiException("E2EE_UNAVAILABLE", "当前会话没有可用的房间密钥，无法加密附件")
            markFailed(local.id, error)
            return error
        }
        val sealed = crypto.encryptAttachment(
            roomId = roomId,
            name = local.fileName ?: "attachment",
            mime = local.fileMime ?: "application/octet-stream",
            bytes = bytes,
        )
        if (sealed == null) {
            val error = ApiException("E2EE_UNAVAILABLE", "附件加密失败，请重试")
            markFailed(local.id, error)
            return error
        }
        val progressKey = local.id
        uploadProgress[progressKey] = 0f
        return try {
            val upload = uploadMutex.withLock {
                api.upload(
                    filename = "enc-" + UUID.randomUUID().toString().take(8) + ".bin",
                    mime = "application/octet-stream",
                    bytes = sealed.ciphertext,
                    onProgress = { fraction -> uploadProgress[progressKey] = fraction },
                )
            }
            if (local.kind == "image") cachedImageFromBytes(upload.id, bytes)
            transmit(
                roomId = roomId,
                local = local,
                kind = local.kind,
                attachmentId = upload.id,
                attachmentEnc = sealed.meta.copy(durationMs = local.durationMs),
            )
        } catch (e: ApiException) {
            markFailed(local.id, e)
            e
        } finally {
            uploadProgress.remove(progressKey)
        }
    }

    private suspend fun transmit(
        roomId: String,
        local: Message,
        kind: String? = local.kind,
        attachmentId: String? = null,
        attachmentEnc: AttachmentEnc? = null,
    ): ApiException? {
        val clientMsgId = local.clientMsgId ?: return null
        return try {
            // Seal the text right before the HTTP call: send/reply/caption all
            // funnel through here, so plaintext never reaches the server.
            val crypto = e2ee
            val sealed = if (local.text.isNotBlank() && crypto?.canEncrypt(roomId) == true) {
                crypto.encryptText(roomId, local.text)
            } else {
                null
            }
            val enc = when {
                sealed != null -> sealed.toMessageEnc(attachmentEnc)
                attachmentEnc != null -> MessageEnc(
                    version = attachmentEnc.version,
                    alg = attachmentEnc.alg,
                    epoch = attachmentEnc.epoch,
                    attachment = attachmentEnc,
                )
                else -> null
            }
            val dto = api.sendMessage(
                roomId = roomId,
                text = sealed?.wire ?: local.text,
                clientMsgId = clientMsgId,
                replyToId = local.replyToId,
                kind = kind,
                attachmentId = attachmentId,
                enc = enc,
                durationMs = if (kind == "voice") local.durationMs else null,
            )
            val sent = dto.toUi()
            pendingMessages.removeAll { it.clientMsgId == clientMsgId }
            // Only merge into the timeline when that room is still open.
            if (activeRoom?.id == roomId) {
                upsertServerMessage(sent)
                publish()
            }
            previews = previews + (sent.roomId to sent)
            cache?.saveMessage(sent.toCached())
            null
        } catch (e: ApiException) {
            markFailed(local.id, e)
            e
        }
    }

    private fun markFailed(localId: String, error: ApiException) {
        val index = pendingMessages.indexOfFirst { it.id == localId }
        if (index >= 0) {
            pendingMessages[index] = pendingMessages[index].copy(
                status = MessageStatus.Failed,
                failureReason = error.userMessage(),
                attachmentUploading = false,
            )
        }
        publish()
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

    private suspend fun decodeImage(bytes: ByteArray): ImageBitmap? = withContext(Dispatchers.Default) {
        try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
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
        return try {
            val raw = api.downloadUpload(id)
            if (meta == null) return raw // legacy plaintext attachment
            val crypto = e2ee ?: run {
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
                notices.tryEmit("无法解密附件（密钥缺失或内容被篡改）")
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
        val roomId = (serverMessages + pendingMessages).firstOrNull { it.id == messageId }?.roomId
            ?: activeRoom?.id
        val crypto = e2ee
        val sealed = if (plain.isNotBlank() && roomId != null && crypto?.canEncrypt(roomId) == true) {
            crypto.encryptText(roomId, plain)
        } else {
            null
        }
        val dto = api.editMessage(messageId, sealed?.wire ?: plain, sealed?.toMessageEnc())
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
        api.deleteMessage(messageId, if (forEveryone) "all" else "me")
        removeLocal(messageId, forEveryone)
        null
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
        val source = (serverMessages + pendingMessages).firstOrNull { it.id == messageId }
        if (source?.decryptFailed == true) {
            return ApiException("E2EE_UNAVAILABLE", "原消息无法解密，不能转发")
        }
        val targetRoom = rooms.firstOrNull { it.id == targetRoomId }
        val crypto = e2ee
        val sealed = if (source?.encrypted == true && source.text.isNotBlank()) {
            if (targetRoom == null) return ApiException("NOT_FOUND", "目标会话不存在")
            val state = try {
                crypto?.ensureRoom(targetRoom)
            } catch (e: Exception) {
                null
            }
            if (state != RoomEncryption.Active) {
                return ApiException("E2EE_UNAVAILABLE", "目标会话未启用加密，不能转发加密消息")
            }
            crypto?.encryptText(targetRoomId, source.text)
                ?: return ApiException("E2EE_UNAVAILABLE", "目标会话没有可用的房间密钥")
        } else {
            null
        }
        val forwarded = api.forwardMessage(messageId, targetRoomId)
        val settled = if (sealed != null) {
            api.editMessage(forwarded.id, sealed.wire, sealed.toMessageEnc())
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
    suspend fun rotateRoomKey(): ApiException? {
        val room = activeRoom ?: return ApiException("NO_ROOM", "当前不在任何房间")
        val ok = try {
            e2ee?.rotateRoom(room) == true
        } catch (e: Exception) {
            false
        }
        if (!ok) {
            return ApiException("E2EE_UNAVAILABLE", "轮换失败：需要房间创建者身份和已加载的房间密钥")
        }
        roomEncryption = RoomEncryption.Active
        return null
    }

    suspend fun setPinned(messageId: String, pinned: Boolean): ApiException? = try {
        if (pinned) api.pinMessage(messageId) else api.unpinMessage(messageId)
        val existing = (serverMessages + pendingMessages).firstOrNull { it.id == messageId }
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
        pendingMessages.removeAll { it.id == messageId }
        val trimmed = ChatTimeline.remove(serverMessages, messageId)
        serverMessages.clear()
        serverMessages.addAll(trimmed)
        pinnedById.remove(messageId)
        removed?.let { cache?.deleteMessage(it.roomId, messageId) }
        if (forEveryone && removed != null) {
            // The backend keeps no tombstone in the message list, so the
            // "deleted" hint is a local-only row (it disappears after reload).
            val tombstone = Message(
                id = "sys-deleted-$messageId",
                text = if (removed.senderId == myId) "你删除了一条消息" else "一条消息被删除",
                time = "",
                system = true,
                roomId = removed.roomId,
                seq = removed.seq,
            )
            val merged = ChatTimeline.merge(serverMessages, listOf(tombstone))
            serverMessages.clear()
            serverMessages.addAll(merged)
        }
        publish()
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
        ws.events().collect { event -> applyEvent(event) }
    }

    /** Sends one call signalling frame over the live socket; false if not open. */
    fun sendCallFrame(frame: JSONObject): Boolean = ws.send(frame)

    suspend fun applyEvent(event: ServerEvent) {
        AppLog.ws(event.javaClass.simpleName)
        when (event) {
            is ServerEvent.Connected -> {
                wsConnected = true
                if (event.reconnected) {
                    // Catch up silently — no "connected/syncing" toasts.
                    refreshRooms()
                    refreshFriends()
                    catchUp()
                    val room = activeRoom
                    if (room != null) {
                        refreshMembers(room.id)
                        if (canManageRoom(room)) loadJoinRequests()
                    }
                }
            }

            is ServerEvent.Message -> onIncomingMessage(event.message)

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
                val current = readsByRoom[event.roomId].orEmpty()
                if ((current[event.userId] ?: 0L) >= event.lastSeq) return
                readsByRoom = readsByRoom + (event.roomId to (current + (event.userId to event.lastSeq)))
                receiptsSupported = true
                if (activeRoom?.id == event.roomId) publish()
            }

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
                if (event.member.id.isBlank() && event.member.nickname.isBlank()) return
                membersSupported = true
                val room = rooms.firstOrNull { it.id == event.roomId }
                val members = room?.members.orEmpty().filterNot { it.id == event.member.id } + event.member
                applyMembers(event.roomId, members)
            }

            is ServerEvent.MemberLeft -> {
                val room = rooms.firstOrNull { it.id == event.roomId }
                if (room != null) {
                    val members = room.members.filterNot {
                        it.id == event.userId || (event.nickname.isNotBlank() && it.nickname == event.nickname)
                    }
                    applyMembers(event.roomId, members)
                }
                if (event.userId == myId) {
                    rooms = rooms.filterNot { it.id == event.roomId }
                    cache?.saveRooms(rooms)
                    if (activeRoom?.id == event.roomId) closeRoom()
                }
            }

            is ServerEvent.MemberUpdated -> {
                val room = rooms.firstOrNull { it.id == event.roomId }
                if (room != null) {
                    val members = room.members.map {
                        if (it.id == event.userId) it.copy(role = event.role) else it
                    }
                    applyMembers(event.roomId, members)
                }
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
            }

            is ServerEvent.ServerOwnerChanged -> {
                serverOwnerId = event.ownerId
                serverOwnerNickname = event.ownerNickname
            }

            is ServerEvent.Error -> {
                notices.tryEmit("服务器：${event.message.ifBlank { event.code }}")
            }

            is ServerEvent.CallSignal, is ServerEvent.CallUnavailable -> {
                // 1:1 call signalling is handled by CallController via the host.
                callEvents.tryEmit(event)
            }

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
            ui.clientMsgId?.let { key -> pendingMessages.removeAll { it.clientMsgId == key } }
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
                refreshRooms()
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
     * "无法解密此消息" — never an exception to the WebSocket collector.
     */
    private suspend fun resolveDto(dto: MessageDto): Message {
        var ui = dto.toUi()
        if (ui.decryptionPending && dto.roomId == activeRoom?.id) {
            val room = activeRoom
            if (room != null && e2ee?.syncCurrentEpoch(room) == true) {
                ui = dto.toUi()
            }
            if (ui.decryptionPending) {
                ui = ui.copy(
                    decryptionPending = false,
                    decryptFailed = true,
                    text = E2eeAccount.FAILED_TEXT,
                )
            }
        }
        return ui
    }

    private fun onDeleted(event: ServerEvent.Deleted) {
        // `scope=me` is per-user: only drop the row when *this* account hid it.
        val hiddenForMe = event.scope == "me" && event.actorId == myId
        val hiddenForEveryone = event.scope == "all"
        if (!hiddenForMe && !hiddenForEveryone) return
        if (event.roomId.isNotBlank() && event.roomId != activeRoom?.id) {
            previews = previews - event.messageId
            cache?.deleteMessage(event.roomId, event.messageId)
            return
        }
        removeLocal(event.messageId, forEveryone = hiddenForEveryone)
    }

    private suspend fun catchUp() {
        val room = activeRoom ?: return
        val generation = loadGeneration
        if (historyLoading) {
            syncAllRooms()
            return
        }
        historyLoading = true
        try {
            var pages = 0
            while (pages < MAX_AUTO_PAGES) {
                val page = api.messages(room.id, afterSeq = historyCursor, limit = PAGE_SIZE)
                if (activeRoom?.id != room.id || generation != loadGeneration) return
                mergePage(page)
                pages += 1
                if (page.messages.size < PAGE_SIZE) {
                    canLoadMoreHistory = false
                    break
                }
            }
            loadPinned(room.id)
            refreshReceipts(room.id)
            publish()
            reportRead(room.id)
        } catch (_: ApiException) {
            // Silent: reconnection must not spam the user with banners.
        } finally {
            if (generation == loadGeneration) historyLoading = false
        }
        syncAllRooms()
    }

    // -- Internals ------------------------------------------------------------

    private fun upsertServerMessage(message: Message) {
        val merged = ChatTimeline.merge(serverMessages, listOf(message))
        serverMessages.clear()
        serverMessages.addAll(merged)
    }

    private fun publish() {
        val pinnedFirst = ChatTimeline.merge(pinnedById.values.toList(), serverMessages)
        // Defensive: a WS echo may already have persisted a row whose REST
        // response we are still waiting for. Never show it twice.
        val persistedClientIds = serverMessages.mapNotNull { it.clientMsgId }.toSet()
        val stillPending = pendingMessages.filterNot { message ->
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
        messages = ChatTimeline.withReplySnapshots(merged).map { message ->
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
    }

    private fun latestSeq(): Long = maxOf(
        ReadTracker.maxSeq(serverMessages),
        ReadTracker.maxSeq(pendingMessages),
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
        return Message(
            id = id,
            sender = senderName.takeIf { senderId != myId },
            text = when {
                isDeleted -> "消息已删除"
                decrypted.state == MessageEncryption.Failed -> E2eeAccount.FAILED_TEXT
                decrypted.state == MessageEncryption.NeedsKeys -> E2eeAccount.PENDING_TEXT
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
            decryptFailed = decrypted.state == MessageEncryption.Failed,
            decryptionPending = decrypted.state == MessageEncryption.NeedsKeys,
            fileName = attachment?.name?.takeIf { it.isNotBlank() },
            fileMime = attachment?.mime?.takeIf { it.isNotBlank() },
            fileSize = attachment?.size ?: 0L,
            durationMs = if (durationMs > 0) durationMs else (attachment?.durationMs ?: 0L),
            attachmentEnc = attachment,
            createdAtMillis = ReadTracker.epochMillis(createdAt),
        )
    }

    private fun CachedMessage.toUi(): Message = Message(
        id = id,
        sender = senderName.takeIf { senderId != myId },
        text = text,
        time = formatTime(createdAt),
        mine = senderId == myId,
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
        const val PAGE_SIZE = 50
        const val MAX_AUTO_PAGES = 40
        const val SYNC_MAX_PAGES = 3
        const val LOCAL_ID_PREFIX = "local-"
        const val DISCONNECT_NOTICE_INTERVAL_MS = 5_000L
        const val READ_REPORT_THROTTLE_MS = 2_000L

        /** Backend `POST /uploads` cap: attachments above this cannot be sent. */
        const val MAX_ATTACHMENT_BYTES = 10 * 1024 * 1024

        val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
        val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd")
    }
}
