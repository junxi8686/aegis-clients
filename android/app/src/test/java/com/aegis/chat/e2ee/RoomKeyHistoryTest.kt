package com.aegis.chat.e2ee

import com.aegis.chat.crypto.IdentityKeys
import com.aegis.chat.net.MessageDto
import com.aegis.chat.net.MessageEnc
import com.aegis.chat.net.RoomDto
import com.aegis.chat.net.RoomMember
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 复现并锁死“收到了消息，但显示加密消息（正在获取密钥）/ 无法解密”：
 *
 *  - 服务端 1.9.1 起 `GET /rooms/:id/keys` 会返回调用者**全部 epoch** 的包裹密钥
 *    （`keysByEpoch`），所以重装/换机/离线后历史 epoch 也能解开；
 *  - `GET /rooms/:id/keys/missing` 让房主发现谁没拿到当前 epoch，并用自己的
 *    当前 epoch 密钥按每个收件人的 X25519 公钥重新包裹补发；
 *  - 轮换时成员快照不全（对方离线、刚加入）也不会让任何人永久失联。
 *
 * 这里的假服务器镜像真实后端契约（含缺失/批量补发），纯 JVM 运行，不需要 Android。
 */
class RoomKeyHistoryTest {

    private class FakeServer {
        /** nickname -> identity public keyset (base64). */
        val publicKeys = mutableMapOf<String, String>()

        /** roomId -> 权威成员（服务器侧，和客户端拿到的旧 DTO 可能不同）。 */
        val rooms = mutableMapOf<String, RoomDto>()

        /** roomId -> epoch -> userId -> wrapped room key. */
        val keys = mutableMapOf<String, MutableMap<Int, MutableMap<String, String>>>()
        val currentEpoch = mutableMapOf<String, Int>()

        /** 记录所有写请求，用于断言“非房主不会乱补发”。 */
        val puts = mutableListOf<Triple<String, Int, Set<String>>>()

        fun apply(roomId: String, epoch: Int, wrapped: Map<String, String>) {
            val bucket = keys.getOrPut(roomId) { linkedMapOf() }.getOrPut(epoch) { linkedMapOf() }
            bucket.putAll(wrapped)
            currentEpoch[roomId] = maxOf(currentEpoch[roomId] ?: 0, epoch)
            puts.add(Triple(roomId, epoch, wrapped.keys))
        }

        fun apiFor(userId: String): E2eeApi = object : E2eeApi {
            override suspend fun publicKey(nickname: String): String? = publicKeys[nickname]

            override suspend fun roomKeys(roomId: String): RoomKeyBundle {
                val epoch = currentEpoch[roomId] ?: 0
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

            override suspend fun putRoomKeys(roomId: String, epoch: Int, wrapped: Map<String, String>) {
                apply(roomId, epoch, wrapped)
            }

            override suspend fun putRoomKeysBatch(
                roomId: String,
                byEpoch: Map<Int, Map<String, String>>,
            ) {
                byEpoch.toSortedMap().forEach { (epoch, wrapped) -> apply(roomId, epoch, wrapped) }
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
            e2ee = E2eeAccount(userId, nickname, store, namespace, server.apiFor(userId)),
        )
    }

    private fun room(
        roomId: String,
        vararg members: Pair<String, String>,
        creatorId: String? = null,
    ): RoomDto =
        RoomDto(
            id = roomId,
            name = "room-$roomId",
            kind = "group",
            members = members.map { (id, nickname) -> RoomMember(id, nickname) },
            createdAt = null,
            creatorId = creatorId ?: members.first().first,
            role = RoomMember.ROLE_MEMBER,
        )

    private fun message(roomId: String, senderId: String, senderName: String, wire: String, epoch: Int, seq: Long): MessageDto =
        MessageDto(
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

    // -- 1) 建房间 → 发消息 → 对方解密 --------------------------------------

    @Test
    fun creatorBootstrapsAndPeerDecrypts() = runBlocking {
        val server = FakeServer()
        val a = register(server, "u_a", "alice")
        val b = register(server, "u_b", "bob")
        val room = room("r1", "u_a" to "alice", "u_b" to "bob")
        server.rooms["r1"] = room

        assertEquals(RoomEncryption.Active, a.e2ee.ensureRoom(room))
        assertEquals(RoomEncryption.Active, b.e2ee.ensureRoom(room))
        assertEquals(listOf(1), a.e2ee.knownEpochs("r1"))

        val sealed = a.e2ee.encryptText("r1", "第一条加密消息")!!
        assertEquals(1, sealed.epoch)
        val dto = message("r1", "u_a", "alice", sealed.wire, sealed.epoch, 1)
        val opened = b.e2ee.decryptMessage("r1", dto)
        assertEquals(MessageEncryption.Encrypted, opened.state)
        assertEquals("第一条加密消息", opened.text)
    }

    // -- 2) 重装/换机后历史 epoch 仍可解（服务端返回 keysByEpoch） ----------

    @Test
    fun freshDeviceAdoptsEveryEpochSoHistoryDecrypts() = runBlocking {
        val server = FakeServer()
        val a = register(server, "u_a", "alice")
        val b = register(server, "u_b", "bob")
        val room = room("r1", "u_a" to "alice", "u_b" to "bob")
        server.rooms["r1"] = room
        a.e2ee.ensureRoom(room)
        b.e2ee.ensureRoom(room)

        val epochOne = a.e2ee.encryptText("r1", "epoch 1 历史")!!
        assertTrue(a.e2ee.rotateRoom(room))
        val epochTwo = a.e2ee.encryptText("r1", "epoch 2 新消息")!!
        assertEquals(2, epochTwo.epoch)

        // B 的设备缓存被清空：身份密钥还在（本机 Keystore），但房间钥匙一个都没有，
        // 只能靠服务端的 keysByEpoch 把历史 epoch 补回来。
        val freshRoomKeyStore = MemorySecretStore()
        E2eeAccount.saveIdentity(freshRoomKeyStore, E2eeAccount.namespace(BASE_URL, "u_b"), b.identity)
        val reinstalled = E2eeAccount(
            "u_b",
            "bob",
            freshRoomKeyStore,
            E2eeAccount.namespace(BASE_URL, "u_b"),
            server.apiFor("u_b"),
        )
        assertEquals(RoomEncryption.Active, reinstalled.ensureRoom(room))
        assertEquals("两台设备的 epoch 都要拿到", listOf(1, 2), reinstalled.knownEpochs("r1"))
        assertEquals(
            "旧 epoch 的历史消息在重装后仍能解开（不再显示“正在获取密钥”）",
            "epoch 1 历史",
            reinstalled.decryptMessage("r1", message("r1", "u_a", "alice", epochOne.wire, epochOne.epoch, 1)).text,
        )
        assertEquals(
            "新 epoch 也能解开",
            "epoch 2 新消息",
            reinstalled.decryptMessage("r1", message("r1", "u_a", "alice", epochTwo.wire, epochTwo.epoch, 2)).text,
        )
    }

    // -- 3) 轮换时成员快照不全：按缺密钥清单自动补齐，离线成员回来即可读 ----

    @Test
    fun rotationWithStaleMemberSnapshotAutoHealsForOfflineMembers() = runBlocking {
        val server = FakeServer()
        val a = register(server, "u_a", "alice")
        val b = register(server, "u_b", "bob")
        val c = register(server, "u_c", "carol")
        val room = room("r1", "u_a" to "alice", "u_b" to "bob", "u_c" to "carol")
        server.rooms["r1"] = room
        a.e2ee.ensureRoom(room)
        b.e2ee.ensureRoom(room)

        val epochOne = a.e2ee.encryptText("r1", "轮换前的消息")!!

        // B 离线期间 A 拉 C 进来并轮换：A 手上的成员快照是旧的（只有自己），
        // 这一代 epoch 2 最初只包裹了 A —— 以前所有人都会永久失联。
        val staleRoom = room("r1", "u_a" to "alice")
        assertTrue(a.e2ee.rotateRoom(staleRoom))
        assertEquals(2, server.currentEpoch["r1"])
        assertFalse(
            "轮换后必须立刻按服务器成员快照给 B 补发 epoch 2",
            server.keys["r1"]!![2]!!["u_b"].isNullOrBlank(),
        )
        assertFalse(
            "轮换后必须立刻按服务器成员快照给 C 补发 epoch 2",
            server.keys["r1"]!![2]!!["u_c"].isNullOrBlank(),
        )
        assertEquals("自动补发后清单应为空", emptyList<String>(), server.apiFor("u_a").missingKeyMembers("r1"))

        val epochTwo = a.e2ee.encryptText("r1", "轮换后的新消息")!!
        val epochTwoDto = message("r1", "u_a", "alice", epochTwo.wire, epochTwo.epoch, 2)
        assertTrue("B 重新同步后拿到 epoch 2", b.e2ee.syncCurrentEpoch(room))
        assertEquals("轮换后的新消息能解开", "轮换后的新消息", b.e2ee.decryptMessage("r1", epochTwoDto).text)
        assertEquals(
            "历史 epoch 在轮换后仍能解开",
            "轮换前的消息",
            b.e2ee.decryptMessage("r1", message("r1", "u_a", "alice", epochOne.wire, epochOne.epoch, 1)).text,
        )

        // B 在轮换后回消息：必须用 epoch 2 加密，A 能解开。
        val reply = b.e2ee.encryptText("r1", "B 在轮换后回复")!!
        assertEquals(2, reply.epoch)
        val replyDto = message("r1", "u_b", "bob", reply.wire, reply.epoch, 3)
        assertEquals("B 的回复 A 能解密", "B 在轮换后回复", a.e2ee.decryptMessage("r1", replyDto).text)
        assertNotEquals("回复必须是密文", "B 在轮换后回复", reply.wire)
    }

    // -- 4) 轮换之后才加入的成员：missing 清单发现 + 房主补发 ----------------

    @Test
    fun memberWhoJoinedAfterRotationGetsTheCurrentEpoch() = runBlocking {
        val server = FakeServer()
        val a = register(server, "u_a", "alice")
        val b = register(server, "u_b", "bob")
        val c = register(server, "u_c", "carol")
        val twoMembers = room("r1", "u_a" to "alice", "u_b" to "bob")
        server.rooms["r1"] = twoMembers
        a.e2ee.ensureRoom(twoMembers)
        b.e2ee.ensureRoom(twoMembers)
        assertTrue(a.e2ee.rotateRoom(twoMembers))
        assertEquals(2, server.currentEpoch["r1"])

        // C 刚被拉进房间：服务器成员列表有 C，但 epoch 2 没有给 C 的包裹密钥。
        val threeMembers = room("r1", "u_a" to "alice", "u_b" to "bob", "u_c" to "carol")
        server.rooms["r1"] = threeMembers
        assertEquals(RoomEncryption.Unavailable, c.e2ee.ensureRoom(threeMembers))
        assertEquals("C 本机还没有任何 epoch", emptyList<Int>(), c.e2ee.knownEpochs("r1"))

        val missing = server.apiFor("u_a").missingKeyMembers("r1")
        assertEquals("服务器报告 C 缺当前 epoch 的钥匙", listOf("u_c"), missing)
        assertEquals("房主补发 1 人", 1, a.e2ee.backfillMissingKeys(threeMembers))

        // C 现在能拿到 epoch 2，也能解密轮换后的消息。
        assertTrue(c.e2ee.syncCurrentEpoch(threeMembers))
        val sealed = a.e2ee.encryptText("r1", "欢迎 C 加入")!!
        assertEquals(2, sealed.epoch)
        assertEquals(
            "新成员能解密当前 epoch 的消息",
            "欢迎 C 加入",
            c.e2ee.decryptMessage("r1", message("r1", "u_a", "alice", sealed.wire, sealed.epoch, 1)).text,
        )
        // 补发之后 missing 清单清空。
        assertEquals(emptyList<String>(), server.apiFor("u_a").missingKeyMembers("r1"))
    }

    // -- 5) 非房主不会（也不能）替别人补发 ----------------------------------

    @Test
    fun nonCreatorNeverBackfills() = runBlocking {
        val server = FakeServer()
        val a = register(server, "u_a", "alice")
        val b = register(server, "u_b", "bob")
        val room = room("r1", "u_a" to "alice", "u_b" to "bob")
        server.rooms["r1"] = room
        a.e2ee.ensureRoom(room)
        b.e2ee.ensureRoom(room)
        val putsBefore = server.puts.size

        assertEquals("非房主补发数为 0", 0, b.e2ee.backfillMissingKeys(room))
        assertEquals("非房主没有发出任何 key 写入", putsBefore, server.puts.size)
    }

    // -- 6) 房主丢了本机钥匙：开新 epoch（+1），不能回到 1 撞号 -------------

    @Test
    fun creatorWithoutLocalKeysOpensTheNextEpochInsteadOfReusingEpochOne() = runBlocking {
        val server = FakeServer()
        val a = register(server, "u_a", "alice")
        val b = register(server, "u_b", "bob")
        val room = room("r1", "u_a" to "alice", "u_b" to "bob")
        server.rooms["r1"] = room
        a.e2ee.ensureRoom(room)
        b.e2ee.ensureRoom(room)
        assertTrue(a.e2ee.rotateRoom(room))
        assertEquals(2, server.currentEpoch["r1"])

        // A 重装：新身份（服务器上公钥也换成新的），旧 epoch 的 blob 解不开。
        val newA = register(server, "u_a", "alice")
        assertEquals(RoomEncryption.Active, newA.e2ee.ensureRoom(room))
        assertEquals("新 epoch 必须是 3，不能复用 1/2", 3, server.currentEpoch["r1"])
        assertEquals(listOf(3), newA.e2ee.knownEpochs("r1"))

        // B 同步到 epoch 3 后能读 A 的新消息，旧 epoch 的历史也还在本机。
        assertTrue(b.e2ee.syncCurrentEpoch(room))
        assertEquals(listOf(1, 2, 3), b.e2ee.knownEpochs("r1"))
        val sealed = newA.e2ee.encryptText("r1", "重装后的 A 发消息")!!
        assertEquals(3, sealed.epoch)
        assertEquals(
            "B 能解密 A 重装后的消息",
            "重装后的 A 发消息",
            b.e2ee.decryptMessage("r1", message("r1", "u_a", "alice", sealed.wire, sealed.epoch, 1)).text,
        )
    }

    // -- 7) decryptWithRetry：UI 收到 NeedsKeys 后自动补一次 ------------------

    @Test
    fun decryptWithRetryFetchesMissingEpochOnce() = runBlocking {
        val server = FakeServer()
        val a = register(server, "u_a", "alice")
        val b = register(server, "u_b", "bob")
        val room = room("r1", "u_a" to "alice", "u_b" to "bob")
        server.rooms["r1"] = room
        a.e2ee.ensureRoom(room)
        b.e2ee.ensureRoom(room)
        assertTrue(a.e2ee.rotateRoom(room))
        val sealed = a.e2ee.encryptText("r1", "轮换后第一条")!!
        val dto = message("r1", "u_a", "alice", sealed.wire, sealed.epoch, 1)

        assertEquals(
            "纯 decryptMessage 仍如实报告缺钥匙（不假装解密成功）",
            MessageEncryption.NeedsKeys,
            b.e2ee.decryptMessage("r1", dto).state,
        )
        val retried = b.e2ee.decryptWithRetry(room, dto)
        assertEquals(MessageEncryption.Encrypted, retried.state)
        assertEquals("轮换后第一条", retried.text)
    }

    companion object {
        private const val BASE_URL = "http://127.0.0.1:1"
    }
}
