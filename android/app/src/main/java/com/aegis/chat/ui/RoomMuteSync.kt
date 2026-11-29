package com.aegis.chat.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.net.ServerEvent

/**
 * 一个房间的禁言状态快照。
 *
 * 两个来源，**后到的覆盖先到的**：
 * 1. `GET /rooms`（[RoomMeta] 的 `muteAll` / `muteAllUntil` / `members[].muteUntil`），
 *    进聊天页、重连、发消息被 403 时拉；
 * 2. WS `room_mute_updated`（[ServerEvent.RoomMuteUpdated]），管理员一改就推，整间房一份。
 *
 * 时间都换算成 epoch millis（`null` = 没有到期时间 = 永久）。
 */
data class RoomMuteSnapshot(
    val muteAll: Boolean = false,
    val muteAllUntilMillis: Long? = null,
    /** userId → 单人禁言到期时间；已到期/已解除的人不在里面。 */
    val memberMuteUntil: Map<String, Long> = emptyMap(),
    /** 这条快照是哪来的（排查用，不进界面）。 */
    val source: String = SOURCE_REST,
    val atMillis: Long = 0L,
) {
    /** 这个人现在被单人禁言到什么时候（0 = 没有单人禁言）。 */
    fun muteUntilOf(userId: String): Long = memberMuteUntil[userId] ?: 0L

    companion object {
        const val SOURCE_REST = "rooms"
        const val SOURCE_WS = "ws"
    }
}

/** 输入栏被禁用时**为什么**（决定那一行文案）。 */
enum class MuteReason {
    /** 不是全员禁言（个人禁言或还不知道原因）：沿用宿主算好的那行字。 */
    NONE,

    /** 全员禁言：普通成员都发不了，不是我一个人被处罚。 */
    MUTE_ALL,
}

/**
 * 禁言实时状态的进程内缓存（WS `room_mute_updated`）。
 *
 * 为什么是单例而不是构造参数：禁言状态被三处读——聊天页输入栏（`ChatScreens`）、
 * 群管理面板（`GroupScreens`）、宿主（`MainActivity` 里的 `announcement.meta()`）。
 * 把同一份状态穿三处很容易走偏，而 [byRoom] 是 Compose 状态，读到它的地方会自动重组。
 *
 * 写入点只有两个：
 * - [apply]：[ChatSession] 收到 WS 帧（管理员禁言/解除的那一刻）；
 * - [seedRest]：`AnnouncementController` 拉到 `GET /rooms` 的权威值（进页面/重连/被拒后）。
 */
object RoomMuteSync {

    /** roomId → 最近一次已知的禁言快照。 */
    var byRoom by mutableStateOf<Map<String, RoomMuteSnapshot>>(emptyMap())
        private set

    /** WS 推来的整间房快照：直接覆盖这个房间的旧值（服务端每帧都是完整快照）。 */
    fun apply(event: ServerEvent.RoomMuteUpdated) {
        val roomId = event.roomId
        if (roomId.isBlank()) return
        val memberMutes = LinkedHashMap<String, Long>()
        for ((userId, iso) in event.memberMutes) {
            val until = Mutes.isoToMillis(iso) ?: continue
            memberMutes[userId] = until
        }
        // 老服务端只给 `mutedUserIds`（没有到期时间）：这些人的到期时间沿用上一份，
        // 新出现的人按「没有到期时间」处理——至少别把「有没有被禁言」判断错。
        val previous = byRoom[roomId]
        for (userId in event.mutedUserIds) {
            if (!memberMutes.containsKey(userId)) {
                memberMutes[userId] = previous?.muteUntilOf(userId) ?: Long.MAX_VALUE
            }
        }
        byRoom = byRoom + (
            roomId to RoomMuteSnapshot(
                muteAll = event.muteAll,
                muteAllUntilMillis = Mutes.isoToMillis(event.muteAllUntil),
                memberMuteUntil = memberMutes,
                source = RoomMuteSnapshot.SOURCE_WS,
                atMillis = System.currentTimeMillis(),
            )
            )
    }

    /**
     * `GET /rooms` 的权威值批量灌进来（进页面、重连、被 403 MUTED 之后）。
     *
     * 只覆盖这份列表里出现的房间，其它房间保留 WS 推来的值；同一个房间以最近一次
     * 写入为准（REST 拉到的是那一刻的权威值，比缓存里的旧帧更新）。
     */
    fun seedRest(roomsMeta: Map<String, RoomMeta>) {
        if (roomsMeta.isEmpty()) return
        val next = byRoom.toMutableMap()
        val now = System.currentTimeMillis()
        for ((roomId, meta) in roomsMeta) {
            if (roomId.isBlank()) continue
            next[roomId] = RoomMuteSnapshot(
                muteAll = meta.muteAll,
                muteAllUntilMillis = meta.muteAllUntil,
                memberMuteUntil = meta.memberMuteUntil,
                source = RoomMuteSnapshot.SOURCE_REST,
                atMillis = now,
            )
        }
        byRoom = next
    }

    /** 退出登录 / 换服务器时清掉，避免拿上一个账号的禁言态渲染。 */
    fun clear() {
        byRoom = emptyMap()
    }

    fun snapshot(roomId: String?): RoomMuteSnapshot? = roomId?.let { byRoom[it] }

    /** 全员禁言现在是否真的生效（到期即视为解除，与服务端读时判定一致）。 */
    fun muteAllActive(roomId: String?, nowMillis: Long): Boolean {
        val live = snapshot(roomId) ?: return false
        if (!live.muteAll) return false
        val until = live.muteAllUntilMillis ?: return true
        return until > nowMillis
    }

    /**
     * 输入栏那一行为什么被禁用：只区分「全员禁言」和「不是全员」。
     *
     * 调用点（聊天页输入栏）已经知道"我发不了"，缺的只是**这是不是所有人的事**；
     * 不知道自己的 userId 也能判对——全员禁言一开，房间里的普通成员都发不了。
     * 不是全员禁言时返回 [MuteReason.NONE]，调用方沿用宿主算好的个人禁言文案
     * （「你被禁言了，还有 12 分钟」），那条路径与服务端无关，不会被实时帧改写。
     *
     * @param nowMillis 调用方走动的「现在」（`rememberNowMillis`），用来判到期。
     */
    fun barReason(roomId: String?, nowMillis: Long): MuteReason =
        if (muteAllActive(roomId, nowMillis)) MuteReason.MUTE_ALL else MuteReason.NONE

    /**
     * 把实时快照盖到 `GET /rooms` 的 [RoomMeta] 上。
     *
     * [AnnouncementController.meta] 每次读都走这里，所以「管理员刚禁言」在 Compose 里
     * 就是一次普通的状态读取——聊天页的 `muteCountdown`、群管理面板的全员禁言开关、
     * 成员行的禁言状态都会跟着重组，不需要用户发消息触发。
     */
    fun overlay(roomId: String?, base: RoomMeta?): RoomMeta? {
        val live = snapshot(roomId) ?: return base
        if (base == null) {
            return RoomMeta(
                roomId = roomId.orEmpty(),
                muteAll = live.muteAll,
                muteAllUntil = live.muteAllUntilMillis,
                memberMuteUntil = live.memberMuteUntil,
            )
        }
        return base.copy(
            muteAll = live.muteAll,
            muteAllUntil = live.muteAllUntilMillis,
            memberMuteUntil = live.memberMuteUntil,
        )
    }
}

/**
 * 被禁言时输入栏那一行的文案。
 *
 * 用户要求的三条口径：
 * - 全员禁言 →「已开启全员禁言」（有到期时间再补「还有 12 分钟」）；
 * - 只针对自己的禁言 →「你被禁言了」+ 到期时间（永久就说明要管理员解除）；
 * - 两者同时成立 → **全员禁言优先**。
 */
object MuteBarCopy {

    /**
     * @param fallback 宿主已经算好的那行字（`muteCountdown`）。实时快照还没到、
     *   不是全员禁言、或者旧服务端不发 `room_mute_updated` 时，行为与以前完全一样。
     */
    fun text(
        reason: MuteReason,
        snapshot: RoomMuteSnapshot?,
        fallback: String,
        nowMillis: Long,
        strings: Strings = stringsNow(),
    ): String = when (reason) {
        MuteReason.MUTE_ALL -> {
            val until = snapshot?.muteAllUntilMillis
            if (until != null && until > nowMillis) {
                strings.muteAllComposerRemaining(
                    Mutes.durationLabel(((until - nowMillis) + 59_999L) / 60_000L, strings),
                )
            } else {
                strings.muteAllComposer
            }
        }

        // 个人禁言：宿主那行字已经区分了「还有 X」和「需管理员解除」，直接用。
        MuteReason.NONE -> fallback
    }
}
