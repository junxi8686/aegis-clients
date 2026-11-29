package com.aegis.chat.e2ee

import com.aegis.chat.net.RoomDto

/**
 * 私密聊天的**密钥自愈**：登录 / WS 重连 / 回到前台各跑一次，只处理
 * `encryption == "e2ee"` 的房间，**后台静默**补密钥，补完交给上层替换气泡。
 *
 * 为什么只有私密聊天需要它：0.1.x 起普通聊天/群/频道的密钥由服务器保管
 * （`RoomDto.encryption == "server"`），换设备登录就能读全部历史，不存在
 * 「正在获取密钥 / 无法解密」；端到端加密只剩「私密聊天」这一种。
 *
 * 三条硬规则（对应用户的要求）：
 *  1. **不弹窗、不打断**：整轮都在后台跑，失败只留日志与一条静默的气泡文案；
 *  2. **新设备不反复重试**：服务器按设备绑定密钥，第三台设备本来就拿不到
 *     （`GET /rooms/:id/keys` 返回空视图，设计预期）。这种房间本机**从来没
 *     有过**任何 epoch 密钥，判定为 [KeyGapKind.DeviceLocked]，本进程只试一次，
 *     之后只显示「这台设备没有此私密聊天的密钥」+「申请补发」，不再自动重试；
 *  3. **节流**：主动申请补发（WS `key_request`）按「同一房间同一代密钥」限流，
 *     默认一小时最多 2 次（[KeyRequestThrottle]），避免把对端刷屏。
 *
 * 纯 JVM：不依赖 Android，也不碰 `ChatCache`（缺口由调用方以
 * `Map<roomId, List<KeyGapRow>>` 传入，见 `ChatSession.buildKeyGapRows`）。
 */
class KeyHealthSweep(
    /** 本账号的 E2EE 层；null = 这个会话没有加密身份，整轮直接跳过。 */
    private val e2ee: E2eeAccount?,
    /** 当前房间列表（每次跑的时候现取，房间可能在两轮之间变化）。 */
    private val rooms: () -> List<RoomDto>,
    /** 「申请补发」的节流桶，和手动「申请补发」共用（同一房间同一代共享额度）。 */
    private val throttle: KeyRequestThrottle = KeyRequestThrottle(),
    /** 真的把 WS `key_request` 发出去；null = 只做本地自愈，不打扰对端。 */
    private val requestKey: ((room: RoomDto, epoch: Int) -> Boolean)? = null,
    private val clock: () -> Long = { System.currentTimeMillis() },
    /** 可自愈的房间，本进程最多自动尝试几次（真正解不开的密文不该无限重试）。 */
    private val maxAutoAttempts: Int = MAX_AUTO_ATTEMPTS,
    /** 两次自动尝试之间的最小间隔（重连风暴时不做无用功）。 */
    private val minRetryIntervalMs: Long = MIN_RETRY_INTERVAL_MS,
) {

    private val lock = Any()
    private val attempts = mutableMapOf<String, Int>()
    private val lastAttemptAt = mutableMapOf<String, Long>()
    private val deviceLocked = mutableSetOf<String>()
    private val autoRequested = mutableSetOf<String>()
    private var running = false

    /** 本进程里判定为「新设备」的私密聊天（诊断用，UI 不再重试它们）。 */
    val lockedRoomIds: Set<String>
        get() = synchronized(lock) { deviceLocked.toSet() }

    /** 一次补密钥尝试都没做过的房间（诊断用）。 */
    fun attemptsFor(roomId: String): Int = synchronized(lock) { attempts[roomId] ?: 0 }

    /** 切账号/退出登录时丢掉节流之外的一次性状态（节流桶由调用方决定留不留）。 */
    fun reset() {
        synchronized(lock) {
            attempts.clear()
            lastAttemptAt.clear()
            deviceLocked.clear()
            autoRequested.clear()
        }
    }

    /**
     * 跑一轮：扫（只扫私密聊天）→ 静默修（`ensureRoom` + `syncCurrentEpoch` +
     * `backfillMissingKeys`）→ 还缺就（非房主、未被节流）申请补发。
     *
     * @param rows 每个房间「解不开的行」的最小描述；调用方先把缓存读出来传进来，
     *   这样这一层不依赖 `ChatCache`，也能纯 JVM 单测。
     * @param force 用户手动触发（设置页/「申请补发」）：忽略次数与间隔限制。
     */
    suspend fun run(
        reason: KeySweepReason,
        rows: Map<String, List<KeyGapRow>>,
        force: Boolean = false,
    ): KeySweepReport {
        val crypto = e2ee ?: return KeySweepReport(reason, skipped = "no-e2ee")
        if (!crypto.hasIdentity) return KeySweepReport(reason, skipped = "no-identity")
        synchronized(lock) {
            if (running) return KeySweepReport(reason, skipped = "busy")
            running = true
        }
        try {
            val secretRooms = rooms().filter { KeyGapScanner.isSecretRoom(it) }
            if (secretRooms.isEmpty()) return KeySweepReport(reason, skipped = "no-secret-room")
            var scanned = 0
            var repaired = 0
            var stillMissing = 0
            var sent = 0
            var throttled = 0
            val repairedRoomIds = mutableListOf<String>()
            val remaining = mutableListOf<KeyGap>()

            for (room in secretRooms) {
                val roomRows = rows[room.id].orEmpty()
                if (roomRows.isEmpty()) {
                    // 已经没有缺口：忘掉这个房间的失败计数，下次真的坏了还能再试。
                    forget(room.id)
                    continue
                }
                scanned += 1
                val gap = KeyGapScanner.gapOf(room, roomRows) ?: continue
                val now = clock()
                val locked = isLocked(crypto, room.id)
                val tried = attemptsForLocked(room.id)
                if (!force) {
                    // 新设备：本进程只尝试一次；可自愈的房间：次数与间隔都要过。
                    val blocked = if (locked) {
                        tried >= 1
                    } else {
                        tried >= maxAutoAttempts ||
                            (tried > 0 && now - lastAttemptAtLocked(room.id) < minRetryIntervalMs)
                    }
                    if (blocked) {
                        stillMissing += 1
                        if (locked) deviceLockedLocked(room.id)
                        remaining += gap.copy(
                            kind = if (locked) KeyGapKind.DeviceLocked else gap.kind,
                        )
                        continue
                    }
                }
                markAttempt(room.id, now)

                // 1) 静默自愈：本地持久化的钥匙先认，再从服务器拉全部 epoch，
                //    房主顺手把缺密钥的成员补发一遍。
                runCatching { crypto.ensureRoom(room) }
                runCatching { crypto.syncCurrentEpoch(room) }
                runCatching { crypto.backfillMissingKeys(room) }

                val active = crypto.roomEncryption(room.id) == RoomEncryption.Active
                val stillMissingEpochs = gap.knownEpochs.filterNot { crypto.hasKey(room.id, it) }
                if (active && stillMissingEpochs.isEmpty()) {
                    repaired += 1
                    repairedRoomIds += room.id
                    forget(room.id)
                    continue
                }

                stillMissing += 1
                val nowLocked = isLocked(crypto, room.id)
                if (nowLocked) deviceLockedLocked(room.id)
                remaining += gap.copy(kind = if (nowLocked) KeyGapKind.DeviceLocked else gap.kind)

                // 2) 主动申请补发：非房主才需要（房主自己就能 mint / backfill），
                //    新设备只自动申请一次，其余按「同房间同 epoch 每小时 2 次」节流。
                if (requestKey == null) continue
                if (crypto.isRoomCreator(room)) continue
                if (nowLocked && room.id in autoRequestedLocked()) continue
                val bucket = gap.knownEpochs.firstOrNull() ?: crypto.serverCurrentEpoch(room.id)
                if (!throttle.tryAcquire(room.id, bucket)) {
                    throttled += 1
                    continue
                }
                val ok = runCatching { requestKey?.invoke(room, bucket) ?: false }.getOrDefault(false)
                if (ok) {
                    sent += 1
                    synchronized(lock) { autoRequested.add(room.id) }
                }
            }

            return KeySweepReport(
                reason = reason,
                scannedRooms = scanned,
                gaps = scanned,
                repaired = repaired,
                stillMissing = stillMissing,
                requestsSent = sent,
                requestsThrottled = throttled,
                repairedRoomIds = repairedRoomIds,
                remaining = remaining,
            )
        } finally {
            synchronized(lock) { running = false }
        }
    }

    // -- internals -----------------------------------------------------------

    /**
     * 本机是不是「从没有过这个私密聊天的钥匙」= 服务器按设备绑定，不会再给。
     *
     * 判定只看本机事实（内存 + 持久化 vault 都没有任何 epoch），不去猜服务器：
     *  - 有持久化钥匙 → 原设备重装/重登录，可以靠 `ensureRoom` 自愈；
     *  - 一个都没有 → 新设备，服务器返回空视图是设计预期。
     */
    private fun isLocked(crypto: E2eeAccount, roomId: String): Boolean = crypto.neverHadKeys(roomId)

    private fun forget(roomId: String) {
        synchronized(lock) {
            attempts.remove(roomId)
            lastAttemptAt.remove(roomId)
            deviceLocked.remove(roomId)
            autoRequested.remove(roomId)
        }
    }

    private fun attemptsForLocked(roomId: String): Int = synchronized(lock) { attempts[roomId] ?: 0 }

    private fun lastAttemptAtLocked(roomId: String): Long =
        synchronized(lock) { lastAttemptAt[roomId] ?: 0L }

    private fun markAttempt(roomId: String, now: Long) {
        synchronized(lock) {
            attempts[roomId] = (attempts[roomId] ?: 0) + 1
            lastAttemptAt[roomId] = now
        }
    }

    private fun deviceLockedLocked(roomId: String) {
        synchronized(lock) { deviceLocked.add(roomId) }
    }

    private fun autoRequestedLocked(): Set<String> = synchronized(lock) { autoRequested.toSet() }

    companion object {
        /** 可自愈的房间本进程最多自动尝试几次。 */
        const val MAX_AUTO_ATTEMPTS = 2

        /** 两次自动尝试的最小间隔：重连/回前台连着来时不重复打网络。 */
        const val MIN_RETRY_INTERVAL_MS = 60_000L
    }
}

/** 触发一轮密钥健康扫描的时机（只影响日志与「新设备」是否再试一次）。 */
enum class KeySweepReason(val wire: String) {
    /** 登录成功 / 重启后第一次拿到房间列表。 */
    Login("login"),

    /** WebSocket 重连成功。 */
    WsReconnect("ws_reconnect"),

    /** App 从后台回到前台。 */
    Foreground("foreground"),

    /** 打开某个私密聊天。 */
    RoomOpen("room_open"),

    /** 用户手动触发（设置页「申请补发」/ 诊断）。 */
    Manual("manual"),
}

/**
 * 缓存里一条解不开的消息的**最小**描述：只有密钥元数据，没有正文、没有发送人。
 *
 * [needsKeys] 区分两种缺口：还没等到密钥（可自愈）vs 拿到了也解不开（被篡改/
 * 密钥在另一台设备上，重试也不会有结果）。
 */
data class KeyGapRow(
    /** 这条密文属于哪一代密钥；0 = 元数据里读不到（纯文本密文不带 epoch）。 */
    val epoch: Int = 0,
    val needsKeys: Boolean = true,
    val createdAtMillis: Long = 0L,
)

/** 缺口性质：决定要不要继续自动重试。 */
enum class KeyGapKind {
    /** 本机曾经有过这个房间的钥匙（重装/重登录）：可以靠同步自愈。 */
    Recoverable,

    /** 本设备从没有过这个私密聊天的钥匙（新设备）：服务器不会给，别反复重试。 */
    DeviceLocked,
}

/** 一个私密聊天在缓存里缺钥匙的聚合（只有 `encryption == "e2ee"` 的房间会有）。 */
data class KeyGap(
    val roomId: String,
    val roomName: String,
    /** 缺的 epoch（0 不算；空集 = 元数据里没有 epoch，只知道解不开）。 */
    val epochs: Set<Int> = emptySet(),
    val messageCount: Int = 0,
    val firstAtMillis: Long = 0L,
    val kind: KeyGapKind = KeyGapKind.Recoverable,
    /** 还没等到密钥的行数。 */
    val needsKeysRows: Int = 0,
    /** 拿到密钥也解不开的行数（被篡改 / 密钥在另一台设备）。 */
    val failedRows: Int = 0,
) {
    /** 真正知道的 epoch（升序，0 已剔除）。 */
    val knownEpochs: List<Int> get() = epochs.filter { it >= 1 }.sorted()
}

/** 一轮扫描的结果（给日志、单测与诊断页看，不是用户文案）。 */
data class KeySweepReport(
    val reason: KeySweepReason,
    /** 有缺口的私密聊天数（普通聊天永远不进这个数）。 */
    val scannedRooms: Int = 0,
    /** 与 [scannedRooms] 同值，保留语义化的名字。 */
    val gaps: Int = 0,
    /** 这一轮补好的房间数。 */
    val repaired: Int = 0,
    /** 这一轮补完仍然缺的房间数。 */
    val stillMissing: Int = 0,
    /** 成功发出的 `key_request` 条数。 */
    val requestsSent: Int = 0,
    /** 被节流拦下的申请条数。 */
    val requestsThrottled: Int = 0,
    /** 补好密钥的房间 id：上层据此重拉时间线，把气泡原地换成可读内容。 */
    val repairedRoomIds: List<String> = emptyList(),
    /** 仍然缺钥匙的房间（按 [KeyGap.kind] 区分可自愈 / 新设备）。 */
    val remaining: List<KeyGap> = emptyList(),
    /** 整轮什么也没做时给出原因（null = 正常跑完）。 */
    val skipped: String? = null,
) {
    /** 这一轮有没有真的改变什么。 */
    val didSomething: Boolean get() = repaired > 0 || requestsSent > 0
}

/** 把缓存里的「解不开的行」聚合成按房间的缺口清单。 */
object KeyGapScanner {

    /** `encryption == "e2ee"` 才是私密聊天；普通聊天由服务器保管密钥，没有缺口。 */
    fun isSecretRoom(room: RoomDto?): Boolean = room?.isE2ee == true

    /**
     * 只扫私密聊天。
     *
     * 传入的 [rowsFor] 已经只包含「解不开的行」时，返回的就是全部缺口；
     * 传入整个房间的行也不会出错（[gapOf] 只按传入的行计数）。
     */
    fun scan(rooms: List<RoomDto>, rowsFor: (String) -> List<KeyGapRow>): List<KeyGap> =
        rooms.asSequence()
            .filter { isSecretRoom(it) }
            .mapNotNull { room -> gapOf(room, rowsFor(room.id)) }
            .toList()

    /** 一个房间的缺口；不是私密聊天或没有解不开的行时返回 null。 */
    fun gapOf(room: RoomDto, rows: List<KeyGapRow>): KeyGap? {
        if (rows.isEmpty() || !isSecretRoom(room)) return null
        val epochs = linkedSetOf<Int>()
        var needsKeys = 0
        var failed = 0
        var first = 0L
        rows.forEach { row ->
            if (row.epoch >= 1) epochs.add(row.epoch)
            if (row.needsKeys) needsKeys += 1 else failed += 1
            if (row.createdAtMillis > 0 && (first == 0L || row.createdAtMillis < first)) {
                first = row.createdAtMillis
            }
        }
        return KeyGap(
            roomId = room.id,
            roomName = room.name,
            epochs = epochs,
            messageCount = rows.size,
            firstAtMillis = first,
            needsKeysRows = needsKeys,
            failedRows = failed,
        )
    }
}

/**
 * 「申请补发」的节流：同房间同 epoch 每小时最多 [maxPerWindow] 次。
 *
 * 手动「申请补发」和自动扫描共用同一个实例，所以两条路径加起来也不会超过上限
 * （用户连点两下之后，本轮自动申请会被拦下，反之亦然）。
 */
class KeyRequestThrottle(
    private val windowMs: Long = DEFAULT_WINDOW_MS,
    private val maxPerWindow: Int = DEFAULT_MAX_PER_WINDOW,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {

    private val stamps = mutableMapOf<String, MutableList<Long>>()

    fun bucketKey(roomId: String, epoch: Int): String = "$roomId#${if (epoch >= 1) epoch else 0}"

    /** 现在再发一次申请还在额度内吗？（不消耗额度） */
    fun allows(roomId: String, epoch: Int = 0): Boolean =
        synchronized(stamps) { recent(roomId, epoch).size < maxPerWindow }

    /** 记录一次申请；被节流时返回 false **且不消耗额度**。 */
    fun tryAcquire(roomId: String, epoch: Int = 0): Boolean = synchronized(stamps) {
        val list = recent(roomId, epoch)
        if (list.size >= maxPerWindow) return@synchronized false
        list.add(clock())
        true
    }

    /** 当前窗口内已经用掉的额度（测试/诊断用）。 */
    fun count(roomId: String, epoch: Int = 0): Int =
        synchronized(stamps) { recent(roomId, epoch).size }

    fun reset() {
        synchronized(stamps) { stamps.clear() }
    }

    private fun recent(roomId: String, epoch: Int): MutableList<Long> {
        val now = clock()
        val list = stamps.getOrPut(bucketKey(roomId, epoch)) { mutableListOf() }
        list.removeAll { now - it >= windowMs }
        return list
    }

    companion object {
        /** 节流窗口：一小时。 */
        const val DEFAULT_WINDOW_MS = 60L * 60L * 1000L

        /** 同房间同 epoch 一个窗口内最多申请几次。 */
        const val DEFAULT_MAX_PER_WINDOW = 2
    }
}
