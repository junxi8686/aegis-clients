package com.aegis.chat.e2ee

import com.aegis.chat.crypto.IdentityKeys
import com.aegis.chat.net.MessageDto
import com.aegis.chat.net.MessageEnc
import com.aegis.chat.net.RoomDto
import com.aegis.chat.net.RoomMember
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 私密聊天「密钥自愈」（task-26）的纯 JVM 单测。
 *
 * 覆盖：
 *  1. 缺口扫描**只覆盖 `encryption == "e2ee"` 的房间**，普通聊天永远不产生缺口；
 *  2. 自愈后气泡能替换（同一个 MessageDto 从 `NeedsKeys` 变成可读正文）；
 *  3. 节流：同房间同 epoch 每小时最多 2 次；
 *  4. 非 e2ee 房间不触发任何网络（不拉密钥、不发布、不发 `key_request`）；
 *  5. 新设备（本机从来没有过这个房间的钥匙）不反复重试，只申请一次；
 *  6. 房主不会向别人申请补发；
 *  7. `key_request` 的接收侧：`resendKeyTo` 把当前 epoch 按对方公钥补发后，
 *     对方能同步并解开消息。
 *
 * 假服务器镜像真实后端契约：`GET /rooms/:id/keys` 返回调用者**全部 epoch** 的
 * 包裹密钥（`keysByEpoch`），并支持「设备绑定 → 空视图」。
 */
class KeyHealthSweepTest {

    // -- fake server ----------------------------------------------------------

    private class FakeServer {
        /** nickname -> identity public keyset (base64). */
        val publicKeys = mutableMapOf<String, String>()

        /** roomId -> 服务器侧权威房间（成员在此）。 */
        val rooms = mutableMapOf<String, RoomDto>()

        /** roomId -> epoch -> userId -> wrapped room key. */
        val keys = mutableMapOf<String, MutableMap<Int, MutableMap<String, String>>>()
        val currentEpoch = mutableMapOf<String, Int>()

        /** 设备绑定：这些用户的 GET 拿到的永远是空视图（同账号第三台设备）。 */
        val deviceUnbound = mutableSetOf<String>()

        /** PUT 全部失败（模拟服务器拒绝，用来断言“房主不会申请补发”）。 */
        var failPuts = false

        var roomKeysCalls = 0
        val roomKeysCallsByRoom = mutableMapOf<String, Int>()
        var putCalls = 0

        fun apply(roomId: String, epoch: Int, wrapped: Map<String, String>) {
            val bucket = keys.getOrPut(roomId) { linkedMapOf() }.getOrPut(epoch) { linkedMapOf() }
            bucket.putAll(wrapped)
            currentEpoch[roomId] = maxOf(currentEpoch[roomId] ?: 0, epoch)
        }

        fun apiFor(userId: String): E2eeApi = object : E2eeApi {
            override suspend fun publicKey(nickname: String): String? = publicKeys[nickname]

            override suspend fun roomKeys(roomId: String): RoomKeyBundle {
                roomKeysCalls += 1
                roomKeysCallsByRoom[roomId] = (roomKeysCallsByRoom[roomId] ?: 0) + 1
                val epoch = currentEpoch[roomId] ?: 0
                if (userId in deviceUnbound) {
                    // 设备绑定：席位属于别的设备时不报错，只给空视图。
                    return RoomKeyBundle(epoch = epoch, keys = emptyMap())
                }
                val byEpoch = linkedMapOf<Int, Map<String, String>>()
                keys[roomId]?.forEach { (keyEpoch, bucket) ->
                    val blob = bucket[userId]
                    if (!blob.isNullOrBlank()) byEpoch[keyEpoch] = mapOf(userId to blob)
                }
                val own = keys[roomId]?.get(epoch)?.get(userId)
                return RoomKeyBundle(
                    epoch = epoch,
                    keys = if (own.isNullOrBlank()) emptyMap() else mapOf(userId to own),
                    keysByEpoch = byEpoch,
                )
            }

            override suspend fun putRoomKeys(
                roomId: String,
                epoch: Int,
                wrapped: Map<String, String>,
            ) {
                putCalls += 1
                if (failPuts) throw IllegalStateException("PUT 被服务器拒绝")
                apply(roomId, epoch, wrapped)
            }

            override suspend fun putRoomKeysBatch(
                roomId: String,
                byEpoch: Map<Int, Map<String, String>>,
            ) {
                byEpoch.toSortedMap().forEach { (epoch, wrapped) -> putRoomKeys(roomId, epoch, wrapped) }
            }

            override suspend fun missingKeyMembers(roomId: String): List<String> {
                val epoch = currentEpoch[roomId] ?: 0
                val bucket = keys[roomId]?.get(epoch).orEmpty()
                return rooms[roomId]?.members.orEmpty()
                    .map { it.id }
                    .filter { bucket[it].isNullOrBlank() }
            }

            override suspend fun roomMembers(roomId: String): List<RoomMember> =
                rooms[roomId]?.members.orEmpty()
        }
    }

    private class Account(
        val userId: String,
        val nickname: String,
        val identity: IdentityKeys,
        val store: MemorySecretStore,
        val e2ee: E2eeAccount,
    )

    private fun register(
        server: FakeServer,
        userId: String,
        nickname: String,
        store: MemorySecretStore = MemorySecretStore(),
    ): Account {
        val identity = IdentityKeys.generate()
        val namespace = E2eeAccount.namespace(BASE_URL, userId)
        E2eeAccount.saveIdentity(store, namespace, identity)
        server.publicKeys[nickname] = identity.publicKeyBase64
        return Account(
            userId = userId,
            nickname = nickname,
            identity = identity,
            store = store,
            e2ee = E2eeAccount(userId, nickname, store, namespace, server.apiFor(userId)),
        )
    }

    /** 重装/换机后同一份身份密钥、没有房间钥匙的设备。 */
    private fun reinstall(server: FakeServer, account: Account): E2eeAccount {
        val store = MemorySecretStore()
        val namespace = E2eeAccount.namespace(BASE_URL, account.userId)
        E2eeAccount.saveIdentity(store, namespace, account.identity)
        return E2eeAccount(account.userId, account.nickname, store, namespace, server.apiFor(account.userId))
    }

    private fun secretRoom(
        roomId: String,
        vararg members: Pair<String, String>,
        creator: String,
    ): RoomDto = RoomDto(
        id = roomId,
        name = "私密-$roomId",
        kind = "dm",
        members = members.map { (id, nickname) -> RoomMember(id, nickname) },
        createdAt = null,
        creatorId = creator,
        role = RoomMember.ROLE_MEMBER,
        encryption = RoomDto.ENCRYPTION_E2EE,
    )

    /** 普通聊天：服务器保管密钥（`encryption == "server"`）。 */
    private fun plainRoom(
        roomId: String,
        vararg members: Pair<String, String>,
        creator: String,
    ): RoomDto = RoomDto(
        id = roomId,
        name = "普通-$roomId",
        kind = "group",
        members = members.map { (id, nickname) -> RoomMember(id, nickname) },
        createdAt = null,
        creatorId = creator,
        role = RoomMember.ROLE_MEMBER,
        encryption = RoomDto.ENCRYPTION_SERVER,
    )

    private fun message(
        roomId: String,
        senderId: String,
        senderName: String,
        wire: String,
        epoch: Int,
        seq: Long,
    ): MessageDto = MessageDto(
        id = "m-$seq",
        roomId = roomId,
        seq = seq,
        senderId = senderId,
        senderName = senderName,
        text = wire,
        replyToId = null,
        forwardedFrom = null,
        pinned = false,
        editedAt = null,
        deletedAt = null,
        createdAt = null,
        clientMsgId = null,
        enc = MessageEnc(1, "AES256_GCM", epoch),
    )

    private class Clock(var now: Long = 1_000_000L) {
        fun advance(ms: Long) {
            now += ms
        }
    }

    // -- 1) 缺口扫描只覆盖 e2ee ------------------------------------------------

    @Test
    fun gapScanOnlyCoversSecretChats() {
        val secret = secretRoom("r1", "u_a" to "alice", "u_b" to "bob", creator = "u_a")
        val plain = plainRoom("r2", "u_a" to "alice", "u_b" to "bob", creator = "u_a")
        val rows = listOf(KeyGapRow(epoch = 2, needsKeys = true, createdAtMillis = 100))

        val gaps = KeyGapScanner.scan(listOf(secret, plain)) { rows }

        assertEquals("只有私密聊天会进缺口清单", listOf("r1"), gaps.map { it.roomId })
        assertNull("普通聊天永远没有缺口", KeyGapScanner.gapOf(plain, rows))
        assertTrue(KeyGapScanner.scan(listOf(plain)) { rows }.isEmpty())
        assertEquals(setOf(2), gaps.single().epochs)
    }

    // -- 2) 自愈后气泡替换（同一个 DTO 从 NeedsKeys 变成可读） ------------------

    @Test
    fun sweepRepairsMissingEpochAndDecryptsTheSameMessage() = runBlocking {
        val server = FakeServer()
        val alice = register(server, "u_a", "alice")
        val bob = register(server, "u_b", "bob")
        val room = secretRoom("r1", "u_a" to "alice", "u_b" to "bob", creator = "u_a")
        server.rooms["r1"] = room

        assertEquals(RoomEncryption.Active, alice.e2ee.ensureRoom(room))
        assertEquals(RoomEncryption.Active, bob.e2ee.ensureRoom(room))
        val epochOne = alice.e2ee.encryptText("r1", "第一代消息")!!
        assertTrue(alice.e2ee.rotateRoom(room))
        val epochTwo = alice.e2ee.encryptText("r1", "第二代消息")!!
        assertEquals(2, epochTwo.epoch)
        // Bob 还没拿到第二代钥匙：气泡先显示“这台设备没有此私密聊天的密钥”。
        assertFalse(bob.e2ee.hasKey("r1", epochTwo.epoch))
        val dto = message("r1", "u_a", "alice", epochTwo.wire, epochTwo.epoch, 2)
        assertEquals(MessageEncryption.NeedsKeys, bob.e2ee.decryptMessage("r1", dto).state)

        val clock = Clock()
        val requests = mutableListOf<Pair<String, Int>>()
        val sweep = KeyHealthSweep(
            e2ee = bob.e2ee,
            rooms = { listOf(room) },
            throttle = KeyRequestThrottle(clock = { clock.now }),
            requestKey = { _, epoch ->
                requests.add("r1" to epoch)
                true
            },
            clock = { clock.now },
        )
        val report = sweep.run(
            KeySweepReason.Login,
            mapOf("r1" to listOf(KeyGapRow(epoch = epochTwo.epoch, needsKeys = true, createdAtMillis = 2))),
        )

        assertEquals(1, report.repaired)
        assertEquals("补好的房间要交给上层重绘气泡", listOf("r1"), report.repairedRoomIds)
        assertTrue(report.remaining.isEmpty())
        assertTrue("补完钥匙就不用再打扰对方", requests.isEmpty())
        // 同一个 DTO 现在能解开了 —— 上层重绘时气泡直接替换成正文。
        val opened = bob.e2ee.decryptMessage("r1", dto)
        assertEquals(MessageEncryption.Encrypted, opened.state)
        assertEquals("第二代消息", opened.text)
        assertEquals(
            "旧 epoch 的历史消息也能读",
            "第一代消息",
            bob.e2ee.decryptMessage("r1", message("r1", "u_a", "alice", epochOne.wire, 1, 1)).text,
        )
    }

    // -- 3) 节流：同房间同 epoch 每小时最多 2 次 -------------------------------

    @Test
    fun throttleAllowsTwoRequestsPerRoomAndEpochPerHour() {
        val clock = Clock()
        val throttle = KeyRequestThrottle(clock = { clock.now })

        assertTrue(throttle.tryAcquire("r1", 2))
        assertTrue(throttle.tryAcquire("r1", 2))
        assertFalse("第三次要被拦下", throttle.tryAcquire("r1", 2))
        assertEquals(2, throttle.count("r1", 2))
        assertTrue("另一代的额度独立", throttle.tryAcquire("r1", 3))
        assertTrue("另一个房间的额度独立", throttle.tryAcquire("r2", 2))

        clock.advance(KeyRequestThrottle.DEFAULT_WINDOW_MS)
        assertTrue("一小时后额度恢复", throttle.tryAcquire("r1", 2))
    }

    @Test
    fun sweepStopsAskingOnceThrottled() = runBlocking {
        val server = FakeServer()
        val alice = register(server, "u_a", "alice")
        val bob = register(server, "u_b", "bob")
        val room = secretRoom("r1", "u_a" to "alice", "u_b" to "bob", creator = "u_a")
        server.rooms["r1"] = room
        // Bob 有第 1 代钥匙（所以不是“新设备”），但缓存里还有第 5 代的密文：
        // 这一代服务器永远补不出来 —— 用来验证“还缺就申请，但只申请 2 次”。
        assertEquals(RoomEncryption.Active, alice.e2ee.ensureRoom(room))
        assertEquals(RoomEncryption.Active, bob.e2ee.ensureRoom(room))
        assertFalse(bob.e2ee.neverHadKeys("r1"))

        val clock = Clock()
        var sent = 0
        val sweep = KeyHealthSweep(
            e2ee = bob.e2ee,
            rooms = { listOf(room) },
            throttle = KeyRequestThrottle(clock = { clock.now }),
            requestKey = { _, _ ->
                sent += 1
                true
            },
            clock = { clock.now },
        )
        val rows = mapOf("r1" to listOf(KeyGapRow(epoch = 5)))

        assertEquals(1, sweep.run(KeySweepReason.Login, rows).requestsSent)
        // force = 用户又点了一次：重试允许，但节流仍然只放 2 次。
        assertEquals(1, sweep.run(KeySweepReason.Manual, rows, force = true).requestsSent)
        val third = sweep.run(KeySweepReason.Manual, rows, force = true)
        assertEquals(0, third.requestsSent)
        assertEquals(1, third.requestsThrottled)
        assertEquals(2, sent)
    }

    // -- 4) 非 e2ee 房间不触发任何东西 -----------------------------------------

    @Test
    fun plaintextRoomsNeverTriggerTheSweep() = runBlocking {
        val server = FakeServer()
        val bob = register(server, "u_b", "bob")
        val plain = plainRoom("r2", "u_a" to "alice", "u_b" to "bob", creator = "u_a")
        server.rooms["r2"] = plain
        var requests = 0
        val sweep = KeyHealthSweep(
            e2ee = bob.e2ee,
            rooms = { listOf(plain) },
            throttle = KeyRequestThrottle(clock = { 0L }),
            requestKey = { _, _ ->
                requests += 1
                true
            },
            clock = { 0L },
        )

        val report = sweep.run(KeySweepReason.Login, mapOf("r2" to listOf(KeyGapRow(epoch = 1))))

        assertEquals("没有私密聊天就整轮跳过", "no-secret-room", report.skipped)
        assertEquals(0, report.scannedRooms)
        assertEquals(0, report.repaired)
        assertEquals(0, requests)
        assertNull("普通聊天不碰 GET /keys", server.roomKeysCallsByRoom["r2"])
        assertEquals(0, server.roomKeysCalls)
        assertEquals(0, server.putCalls)
    }

    // -- 5) 新设备：不反复重试，只自动申请一次 ---------------------------------

    @Test
    fun newDeviceAsksOnceThenStopsRetrying() = runBlocking {
        val server = FakeServer()
        val alice = register(server, "u_a", "alice")
        val bob = register(server, "u_b", "bob")
        val room = secretRoom("r1", "u_a" to "alice", "u_b" to "bob", creator = "u_a")
        server.rooms["r1"] = room
        // 服务器上这一代只有 alice 的包裹密钥（bob 这台设备按设计拿不到）。
        server.apply("r1", 1, linkedMapOf("u_a" to "blob-a"))
        server.deviceUnbound += "u_b"
        val clock = Clock()
        var sent = 0
        val sweep = KeyHealthSweep(
            e2ee = bob.e2ee,
            rooms = { listOf(room) },
            throttle = KeyRequestThrottle(clock = { clock.now }),
            requestKey = { _, _ ->
                sent += 1
                true
            },
            clock = { clock.now },
        )
        val rows = mapOf("r1" to listOf(KeyGapRow(epoch = 1, needsKeys = true)))

        val first = sweep.run(KeySweepReason.Login, rows)
        assertEquals(0, first.repaired)
        assertEquals(1, first.requestsSent)
        assertEquals(KeyGapKind.DeviceLocked, first.remaining.single().kind)
        val callsAfterFirst = server.roomKeysCalls

        clock.advance(1_000)
        val second = sweep.run(KeySweepReason.WsReconnect, rows)
        assertEquals(0, second.repaired)
        assertEquals("新设备不再自动申请", 0, second.requestsSent)
        assertEquals(1, second.stillMissing)
        assertEquals(KeyGapKind.DeviceLocked, second.remaining.single().kind)
        assertEquals("新设备连密钥都不再重复拉", callsAfterFirst, server.roomKeysCalls)

        // 用户手动点「申请补发」才允许再试（force）。
        val manual = sweep.run(KeySweepReason.Manual, rows, force = true)
        assertEquals(1, manual.stillMissing)
        assertTrue("手动那一次会再拉一次密钥", server.roomKeysCalls > callsAfterFirst)
        assertEquals(1, sent)
    }

    // -- 6) 房主不会向别人申请补发 --------------------------------------------

    @Test
    fun creatorNeverAsksForKeys() = runBlocking {
        val server = FakeServer()
        server.failPuts = true
        val alice = register(server, "u_a", "alice")
        register(server, "u_b", "bob")
        val room = secretRoom("r1", "u_a" to "alice", "u_b" to "bob", creator = "u_a")
        server.rooms["r1"] = room
        var requests = 0
        val sweep = KeyHealthSweep(
            e2ee = alice.e2ee,
            rooms = { listOf(room) },
            throttle = KeyRequestThrottle(clock = { 0L }),
            requestKey = { _, _ ->
                requests += 1
                true
            },
            clock = { 0L },
        )

        val report = sweep.run(KeySweepReason.Login, mapOf("r1" to listOf(KeyGapRow(epoch = 1))))

        assertEquals(0, requests)
        assertEquals(0, report.requestsSent)
        assertEquals(1, report.stillMissing)
        assertTrue(alice.e2ee.isRoomCreator(room))
    }

    // -- 7) 收到 key_request 后自动补发，对方能同步并解开 ----------------------

    @Test
    fun resendKeyToRequesterLetsTheNewDeviceDecrypt() = runBlocking {
        val server = FakeServer()
        val alice = register(server, "u_a", "alice")
        val bob = register(server, "u_b", "bob")
        val room = secretRoom("r1", "u_a" to "alice", "u_b" to "bob", creator = "u_a")
        server.rooms["r1"] = room
        assertEquals(RoomEncryption.Active, alice.e2ee.ensureRoom(room))
        val sealed = alice.e2ee.encryptText("r1", "补发之后能读")!!

        // Bob 重装：身份密钥还在，房间钥匙一个都没有（服务器这一代也已经没有他的 blob）。
        server.keys["r1"]?.get(1)?.remove("u_b")
        val bobNew = reinstall(server, bob)
        assertTrue(bobNew.neverHadKeys("r1"))
        val dto = message("r1", "u_a", "alice", sealed.wire, sealed.epoch, 1)
        assertEquals(MessageEncryption.NeedsKeys, bobNew.decryptMessage("r1", dto).state)

        // 对方请求补发 → 持钥的一方（alice）按 bob 的公钥重新包裹并发布。
        assertEquals(1, alice.e2ee.resendKeyTo(room, "u_b", "bob"))

        assertTrue("补发后对方的同步能拿到钥匙", bobNew.syncCurrentEpoch(room))
        val opened = bobNew.decryptMessage("r1", dto)
        assertEquals(MessageEncryption.Encrypted, opened.state)
        assertEquals("补发之后能读", opened.text)
    }

    // -- 8) 「自动帮别人补发密钥」本机开关，默认开且能落盘 --------------------

    @Test
    fun autoResendSettingDefaultsOnAndPersists() {
        val server = FakeServer()
        val store = MemorySecretStore()
        val account = register(server, "u_a", "alice", store)
        assertTrue(account.e2ee.autoResendToOthers)

        account.e2ee.setAutoResendToOthers(false)
        val reopened = E2eeAccount(
            "u_a",
            "alice",
            store,
            E2eeAccount.namespace(BASE_URL, "u_a"),
            server.apiFor("u_a"),
        )
        assertFalse("关掉后重启仍然是关的", reopened.autoResendToOthers)
    }

    private companion object {
        const val BASE_URL = "http://127.0.0.1:1"
    }
}
