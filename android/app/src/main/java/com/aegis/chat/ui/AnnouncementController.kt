package com.aegis.chat.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.aegis.chat.data.NoticeHub
import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.net.RoomMember
import com.aegis.chat.net.ApiException

/**
 * 0.1.1 群管理相关的宿主状态：全服公告能否发布、全员/单人禁言、群公告板。
 *
 * 仍沿用本项目的写法 —— 状态在宿主（MainActivity 用 `remember` 持有），
 * 界面只渲染 + 回调；每个 suspend 方法返回 `String?`：
 * null = 成功，非空 = 可以直接 toast 的原因（已经过 [announcementErrorMessage]）。
 */
class AnnouncementController(private val api: AnnouncementApi) {

    /**
     * 控制器用到的文案。
     *
     * 这些方法都是 suspend 的宿主回调（结果直接 toast），不是 Composable，
     * 所以走 `stringsNow()`；用 getter 而不是缓存字段，切换语言后下一次
     * 请求失败时拿到的就是新语言的文案。
     */
    private val strings: Strings get() = stringsNow()

    /** roomId → `GET /rooms` 的 0.1.1 字段（canPost / muteAll / members.muteUntil …）。 */
    var roomsMeta by mutableStateOf<Map<String, RoomMeta>>(emptyMap())
        private set

    /** 当前打开房间的群公告板（null = 这个房间没有/还没取到）。 */
    var notice by mutableStateOf<RoomNotice?>(null)
        private set

    /** 当前打开房间的 id（`notice` 属于它）。 */
    var noticeRoomId by mutableStateOf("")
        private set

    /** 「公告更新了」的横幅内容；点开或关闭后清空。 */
    var noticeBanner by mutableStateOf<RoomNotice?>(null)
        private set

    var noticeBusy by mutableStateOf(false)
        private set

    var memberBusy by mutableStateOf(false)
        private set

    var error by mutableStateOf<String?>(null)
        private set

    /** 全服公告「管理员也能发」开关的最近一次已知值（服主设置页用）。 */
    var adminPost by mutableStateOf(false)
        private set

    /** 服主指定的额外发布人 userId。 */
    var announcementPosters by mutableStateOf<List<String>>(emptyList())
        private set

    /** 已经看到过的公告版本（`updatedAt`），用来判断横幅。 */
    private val acknowledgedNotice = mutableMapOf<String, String?>()

    /**
     * 明确「没有公告板」的房间（私聊 / 老后端）：400/404 之后记下来，
     * 之后不再对它们请求 `GET /rooms/:id/notice`（真机上那份日志里刷了几十条 400）。
     */
    private val noNoticeBoard = mutableSetOf<String>()

    /**
     * 某个房间的 0.1.1 元数据（`canPost` / `muteAll` / 成员禁言到期时间）。
     *
     * **每次读都合并一层实时快照**（[RoomMuteSync]）：`GET /rooms` 只是某个时刻的
     * 权威值，而管理员禁言/解除之后服务端会推 WS `room_mute_updated`。合并在这里
     * 而不是在宿主的 `remember` 里，是因为读 `roomsMeta` 的地方（聊天页输入栏、
     * 群管理面板）都经过这一个入口——状态一变，读它的 Composable 自动重组，
     * 不需要谁再手动刷新，也不需要用户先发一条消息撞 403。
     */
    fun meta(roomId: String?): RoomMeta? =
        RoomMuteSync.overlay(roomId, roomId?.let { roomsMeta[it] })

    /** 公告频道这一项（会话列表置顶那一行）的元数据。 */
    val announcementMeta: RoomMeta? get() = roomsMeta[ANNOUNCEMENT_ROOM_ID]

    fun clearError() {
        error = null
    }

    /**
     * 用公告频道的 `canPost` 反推「管理员也能发」的当前值。
     *
     * 服务端没有 `GET /admin/announcement/settings`，但服主/管理员在公告频道的
     * `canPost` 已经包含这个开关的结果：管理员看到 `canPost == true` 就说明开关
     * 是开着的。服主恒为 true，所以只对管理员生效。
     */
    fun inferAdminPost(canPost: Boolean?, myRole: String) {
        if (canPost != null && myRole == RoomMember.ROLE_ADMIN) adminPost = canPost
    }

    /**
     * `GET /rooms` 的 0.1.1 字段；失败时保留旧值，只记一条错误。
     *
     * [silent] = true 时失败不写 [error]：后台兜底轮询（30 秒一次）用这个模式，
     * 断网期间不会把一条过期错误挂在群信息页上。
     */
    suspend fun refreshRooms(silent: Boolean = false): String? = run {
        try {
            roomsMeta = api.roomsMeta()
            // 权威值同时灌进实时快照：这样「进页面时已经被全员禁言」和
            // 「刚被 WS 告知禁言」走的是同一条渲染路径（输入栏那一行文案）。
            RoomMuteSync.seedRest(roomsMeta)
            null
        } catch (e: ApiException) {
            if (e.isUnsupportedEndpoint) return@run null
            if (silent) return@run e.message
            error = announcementErrorMessage(e, strings)
            error
        } catch (e: Exception) {
            if (silent) return@run e.message
            error = strings.announceRoomsSyncFailed(e.message ?: strings.commonUnknownError)
            error
        }
    }

    /**
     * 打开一个房间：拉公告板 + 已读人数，成员进房时顺手上报已读。
     *
     * 公告频道本身没有公告板（服务端 400），**私聊也没有**（服务端对 dm 房间
     * `assertNotDmRoom` → 400 INVALID_PARAMETER），因此这两类都只拉元数据。
     * 不传 [isDm] 时按房间 id 兜底判断（调用方多半拿得到 room.kind）。
     */
    suspend fun openRoom(roomId: String, markRead: Boolean = true, isDm: Boolean = false) {
        noticeRoomId = roomId
        if (roomId.isBlank() || roomId == ANNOUNCEMENT_ROOM_ID || isDm) {
            notice = null
            return
        }
        reloadNotice(roomId, markRead = markRead)
    }

    /**
     * `notice_updated` / `notice_read`（WS，见 `data/NoticeHub.kt`）→ 界面状态。
     *
     * 当前打开的就是这个房间时：`notice_updated` 直接把正文和 `updatedAt` 换上
     * （顺带按「上次看到的版本」判断要不要弹横幅），`notice_read` 只更新已读人数。
     * 其它房间只更新「看过哪一版」，打开时再拉正文——公告正文可能很长，不缓存。
     */
    fun onSignal(signal: NoticeHub.Signal) {
        if (signal.roomId != noticeRoomId) {
            if (!signal.isNoticeRead && signal.updatedAt != null &&
                acknowledgedNotice.containsKey(signal.roomId)
            ) {
                // 别的房间的公告变了：只作废「已确认版本」，下次打开会重新弹横幅。
                acknowledgedNotice.remove(signal.roomId)
            }
            return
        }
        if (signal.isNoticeRead) {
            val current = notice ?: return
            notice = current.copy(
                readByCount = signal.readByCount ?: current.readByCount,
                memberCount = maxOf(signal.memberCount ?: 0, current.memberCount),
            )
            return
        }
        val previous = acknowledgedNotice[signal.roomId]
        val latest = notice ?: RoomNotice(
            text = "",
            updatedAt = null,
            updatedBy = null,
            updatedByName = null,
        )
        val updated = latest.copy(
            text = signal.text ?: latest.text,
            updatedAt = signal.updatedAt ?: latest.updatedAt,
            readByCount = signal.readByCount ?: latest.readByCount,
            memberCount = signal.memberCount ?: latest.memberCount,
        )
        notice = updated
        if (updated.hasText && updated.updatedAt != null &&
            previous != null && previous != updated.updatedAt
        ) {
            noticeBanner = updated
        }
        acknowledgedNotice[signal.roomId] = updated.updatedAt
        error = null
    }

    /** 宿主（MainActivity）在 `LaunchedEffect` 里收集 WS 推来的公告帧。 */
    suspend fun listenSignals() {
        NoticeHub.signals.collect { signal -> onSignal(signal) }
    }

    /** 拉一次群公告板；`updatedAt` 变了就在房间顶部弹横幅。 */
    suspend fun reloadNotice(roomId: String = noticeRoomId, markRead: Boolean = true) {
        if (roomId.isBlank() || roomId == ANNOUNCEMENT_ROOM_ID) return
        // 已经确认过「这个房间没有公告板」（私聊/老后端）：不再每次进房都打一条 400，
        // 日志和流量都省下来。真的有公告板时下面那次请求会把它从黑名单里摘掉。
        if (roomId in noNoticeBoard) return
        noticeBusy = true
        try {
            val latest = api.notice(roomId)
            noNoticeBoard.remove(roomId)
            val previous = acknowledgedNotice[roomId]
            notice = latest
            if (roomId == noticeRoomId && latest.hasText && latest.updatedAt != null &&
                previous != null && previous != latest.updatedAt
            ) {
                noticeBanner = latest
            }
            if (!acknowledgedNotice.containsKey(roomId)) {
                acknowledgedNotice[roomId] = latest.updatedAt
            }
            if (markRead && latest.hasText) {
                val read = api.markNoticeRead(roomId)
                if (read != null && roomId == noticeRoomId) {
                    notice = latest.copy(
                        readByCount = read.readByCount,
                        memberCount = read.memberCount.coerceAtLeast(latest.memberCount),
                    )
                }
            }
            error = null
        } catch (e: ApiException) {
            // 老后端 / DM 没有公告板：安静降级，不打断聊天，并记住不再重试。
            if (e.isUnsupportedEndpoint || e.httpStatus == 400 || e.httpStatus == 404) {
                noNoticeBoard.add(roomId)
                if (roomId == noticeRoomId) notice = null
            } else {
                error = announcementErrorMessage(e, strings)
            }
        } catch (e: Exception) {
            error = strings.noticeLoadFailed(e.message ?: strings.commonUnknownError)
        } finally {
            noticeBusy = false
        }
    }

    /** 管理员改公告（`PUT /rooms/:id/notice`）。空字符串 = 清除公告。 */
    suspend fun saveNotice(roomId: String, text: String): String? {
        if (roomId.isBlank()) return strings.groupRoomNotReady
        noticeBusy = true
        return try {
            val saved = api.putNotice(roomId, text.trim())
            notice = saved
            noticeRoomId = roomId
            acknowledgedNotice[roomId] = saved.updatedAt
            noticeBanner = null
            error = null
            null
        } catch (e: ApiException) {
            error = announcementErrorMessage(e, strings)
            error
        } catch (e: Exception) {
            error = strings.noticeSaveFailed(e.message ?: strings.commonUnknownError)
            error
        } finally {
            noticeBusy = false
        }
    }

    /** 点开横幅后清掉它（不再挡着聊天）。 */
    fun acknowledgeNoticeBanner() {
        noticeBanner?.let { banner -> acknowledgedNotice[noticeRoomId] = banner.updatedAt }
        noticeBanner = null
    }

    fun dismissNoticeBanner() {
        noticeBanner = null
    }

    // -- 禁言 ----------------------------------------------------------------

    /** 全员禁言开关；[untilMinutes] = null 表示永久。 */
    suspend fun setMuteAll(roomId: String, enabled: Boolean, untilMinutes: Int?): String? {
        if (roomId.isBlank()) return strings.groupRoomNotReady
        memberBusy = true
        return try {
            val until = if (enabled && untilMinutes != null) {
                Mutes.untilFromMinutes(untilMinutes, System.currentTimeMillis())
            } else {
                null
            }
            api.setMuteAll(roomId, enabled, until)
            val patched = (roomsMeta[roomId] ?: RoomMeta(roomId = roomId)).copy(
                muteAll = enabled,
                muteAllUntil = Mutes.isoToMillis(until),
            )
            roomsMeta = roomsMeta + (roomId to patched)
            // 乐观值也写进实时快照：万一 WS 帧还没到（弱网/旧服务端），
            // 输入栏那一行文案已经按新状态渲染，不会先闪一下旧状态。
            RoomMuteSync.seedRest(mapOf(roomId to patched))
            error = null
            null
        } catch (e: ApiException) {
            error = announcementErrorMessage(e, strings)
            error
        } catch (e: Exception) {
            error = strings.muteAllSaveFailed(e.message ?: strings.commonUnknownError)
            error
        } finally {
            memberBusy = false
        }
    }

    /** 单人禁言；[minutes] = 0 解除。返回新的到期时间（null = 已解除）。 */
    suspend fun muteMember(roomId: String, userId: String, minutes: Int): Pair<String?, Long?> {
        if (roomId.isBlank() || userId.isBlank()) return strings.groupMemberNotReady to null
        memberBusy = true
        return try {
            val result = api.muteMember(roomId, userId, minutes)
            val current = roomsMeta[roomId]
            val untilMap = (current?.memberMuteUntil ?: emptyMap()).toMutableMap()
            if (result.muted && result.muteUntil != null) {
                untilMap[userId] = result.muteUntil
            } else {
                untilMap.remove(userId)
            }
            val patched = (current ?: RoomMeta(roomId = roomId)).copy(memberMuteUntil = untilMap)
            roomsMeta = roomsMeta + (roomId to patched)
            // 同上：管理员自己这一侧先落实时快照，等 WS 帧到达再被覆盖成权威值。
            RoomMuteSync.seedRest(mapOf(roomId to patched))
            error = null
            null to result.muteUntil
        } catch (e: ApiException) {
            error = announcementErrorMessage(e, strings)
            error to null
        } catch (e: Exception) {
            error = strings.muteFailed(e.message ?: strings.commonUnknownError)
            error to null
        } finally {
            memberBusy = false
        }
    }

    // -- 群主转让 / 全服公告发布人 -------------------------------------------

    /** `POST /rooms/:id/transfer-owner`；成功后由宿主刷新 room 列表。 */
    suspend fun transferOwner(roomId: String, userId: String): String? {
        if (roomId.isBlank() || userId.isBlank()) return strings.groupMemberNotReady
        memberBusy = true
        return try {
            api.transferOwner(roomId, userId)
            error = null
            null
        } catch (e: ApiException) {
            error = announcementErrorMessage(e, strings)
            error
        } catch (e: Exception) {
            error = strings.groupTransferFailed(e.message ?: strings.commonUnknownError)
            error
        } finally {
            memberBusy = false
        }
    }

    /**
     * `PUT /admin/announcement/settings { adminPost, posters }` —— 一次改两件事：
     * 「管理员能不能发全服公告」和「谁能发」（服主指定的服务器管理员名单）。
     *
     * `posters` 是**额外**指定的 userId（服主恒在名单里，服务端会自己补上）。
     * 设置页「设置服务器管理员」用的就是它：名单 = 服务器管理员。
     * 返回 null = 成功，否则是可以直接显示的原因。
     */
    suspend fun saveAnnouncementSettings(adminPost: Boolean, posters: List<String>): String? {
        memberBusy = true
        return try {
            api.updateAnnouncementSettings(adminPost, posters)
            this.adminPost = adminPost
            // 先按提交值更新，`refreshRooms()` 再用服务端的真值覆盖（含服主自己）。
            this.announcementPosters = posters.distinct()
            refreshRooms()
            error = null
            null
        } catch (e: ApiException) {
            error = announcementErrorMessage(e, strings)
            error
        } catch (e: Exception) {
            error = strings.announcePostersSaveFailed(e.message ?: strings.commonUnknownError)
            error
        } finally {
            memberBusy = false
        }
    }

    /** `PUT /admin/announcement/settings` —— 服主决定管理员能不能发全服公告。 */
    suspend fun saveAnnouncementAdminPost(adminPost: Boolean): String? {
        memberBusy = true
        return try {
            api.updateAnnouncementSettings(adminPost, announcementPosters.takeIf { it.isNotEmpty() })
            this.adminPost = adminPost
            refreshRooms()
            error = null
            null
        } catch (e: ApiException) {
            error = announcementErrorMessage(e, strings)
            error
        } catch (e: Exception) {
            error = strings.announcePostersSaveFailed(e.message ?: strings.commonUnknownError)
            error
        } finally {
            memberBusy = false
        }
    }

    // -- WS `announcement_settings` / `server_settings`（旁路帧）----------------
    //
    // 服务端改完这两个开关会 `broadcastToAll({t:'announcement_settings', roomId,
    // adminPost, posters})`，`/admin/settings` 的 `server_settings` 里也带一份
    // `announcementAdminPost`。以前没人接：别人的设置页、公告频道输入栏要等 30 秒
    // 的 `/rooms` 兜底（而且只在群/频道会话里跑）才看到新值。
    //
    // 这里只改**本机已知的两件事**：开关值、发布人名单，然后按服务端
    // `canPostAnnouncement` 的同一条公式重算公告频道的 `canPost`
    // （服主恒可发；其余人 = 开关打开 && 在名单里）。不猜其它房间。

    /**
     * 落地一帧 `announcement_settings`。
     *
     * [myUserId] 用来算「我还能不能发」——服务端公式需要它，而控制器本身不持有账号。
     */
    fun applyAnnouncementSettings(
        roomId: String,
        adminPost: Boolean,
        posters: List<String>,
        myUserId: String? = null,
    ) {
        this.adminPost = adminPost
        this.announcementPosters = posters.distinct()
        applyAnnouncementMeta(roomId.ifBlank { ANNOUNCEMENT_ROOM_ID }, myUserId)
    }

    /** 落地 `server_settings.announcementAdminPost`（名单不变，只翻开关）。 */
    fun applyAnnouncementAdminPost(adminPost: Boolean, myUserId: String? = null) {
        this.adminPost = adminPost
        applyAnnouncementMeta(ANNOUNCEMENT_ROOM_ID, myUserId)
    }

    /**
     * 把「开关 + 名单」写进公告频道的 `roomsMeta`（读它的输入栏/设置页立刻重组）。
     *
     * `role` / `creatorId` 是 `GET /rooms` 给的，这里不动；只补
     * `announcementPosters` 与按服务端公式重算的 `canPost`。
     */
    private fun applyAnnouncementMeta(roomId: String, myUserId: String?) {
        val meta = roomsMeta[roomId] ?: return
        val isOwner = meta.role == RoomMember.ROLE_CREATOR ||
            (myUserId != null && meta.creatorId.isNotBlank() && meta.creatorId == myUserId)
        val inPosters = myUserId != null && myUserId in announcementPosters
        roomsMeta = roomsMeta + (
            roomId to meta.copy(
                announcementPosters = announcementPosters,
                canPost = isOwner || (adminPost && inPosters),
            )
            )
    }
}
