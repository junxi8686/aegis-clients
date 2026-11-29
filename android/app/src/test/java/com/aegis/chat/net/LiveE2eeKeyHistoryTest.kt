package com.aegis.chat.net

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aegis.chat.crypto.IdentityKeys
import com.aegis.chat.e2ee.ApiClientE2eeApi
import com.aegis.chat.e2ee.E2eeAccount
import com.aegis.chat.e2ee.MemorySecretStore
import com.aegis.chat.e2ee.RoomEncryption
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * 真实后端上的“房间密钥历史 / 缺钥匙补发”集成测试（复现用户报的
 * “收到了消息，但显示加密消息（正在获取密钥）/ 无法解密”）。
 *
 * 覆盖：
 *  1. A 建房 → 发消息 → B 解密；
 *  2. B 换设备（本地没有 epoch 钥匙）→ 靠 `GET /rooms/:id/keys` 的 `keysByEpoch`
 *     补回**历史 epoch**，旧消息仍然能解开（修复前这里必然 NeedsKeys/Failed）；
 *  3. A 用**过期的成员快照**轮换到 epoch 2 → rotateRoom 按服务器缺密钥清单自动补发，
 *     B 回来后历史消息与轮换后的新消息都能解开；
 *  4. C 在轮换之后才加入 → `GET /rooms/:id/keys/missing` 报告 C 缺钥匙 → 房主补发 → C 能解；
 *  5. B 在轮换后发消息，A 能解密（不会因为缺钥匙静默退回明文）。
 *
 * 与其它 live 测试一样是 opt-in，指到一个一次性本地服务器：
 * ```
 * -PchatuiLiveBaseUrl=http://127.0.0.1:18080
 * ```
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class LiveE2eeKeyHistoryTest {

    private fun liveBaseUrl(): String? =
        System.getenv("CHATUI_LIVE_BASE_URL")?.takeIf { it.isNotBlank() }
            ?: System.getProperty("chatui.live.baseUrl")?.takeIf { it.isNotBlank() }

    private fun requireBaseUrl(): String {
        val base = liveBaseUrl()
        assumeTrue("CHATUI_LIVE_BASE_URL not set; skipping live room-key history test", !base.isNullOrBlank())
        return base!!
    }

    private fun nickname(prefix: String): String =
        prefix + "_" + UUID.randomUUID().toString().replace("-", "").take(10)

    private fun clientMsgId(): String = "cmid-" + UUID.randomUUID().toString()

    private class Account(
        val account: AuthResult,
        val identity: IdentityKeys,
        val store: MemorySecretStore,
        val namespace: String,
        val e2ee: E2eeAccount,
        val api: ApiClient,
    )

    private suspend fun registerAccount(anonymous: ApiClient, baseUrl: String, prefix: String): Account {
        val identity = IdentityKeys.generate()
        val nickname = nickname(prefix)
        val account = anonymous.register(nickname, "secret123", publicKey = identity.publicKeyBase64)
        val store = MemorySecretStore()
        val namespace = E2eeAccount.namespace(baseUrl, account.user.id)
        E2eeAccount.saveIdentity(store, namespace, identity)
        val api = ApiClient(baseUrl, tokenProvider = { account.token })
        val e2ee = E2eeAccount(
            myUserId = account.user.id,
            myNickname = account.user.nickname,
            secrets = store,
            namespace = namespace,
            api = ApiClientE2eeApi(api),
        )
        return Account(account, identity, store, namespace, e2ee, api)
    }

    @Test
    fun roomKeyHistorySurvivesReinstallAndRotation() = runBlocking {
        val baseUrl = requireBaseUrl()
        val anonymous = ApiClient(baseUrl)
        val a = registerAccount(anonymous, baseUrl, "keyA")
        val b = registerAccount(anonymous, baseUrl, "keyB")
        val c = registerAccount(anonymous, baseUrl, "keyC")
        LiveTestSupport.becomeFriends(a.api, b.api, a.account.user.nickname, b.account.user.nickname)
        LiveTestSupport.becomeFriends(a.api, c.api, a.account.user.nickname, c.account.user.nickname)

        // 1) A 建群并把 B 拉进来；A 作为房主 bootstrap epoch 1。
        val group = a.api.createRoom("e2ee-keys-" + UUID.randomUUID().toString().take(8), kind = "group")
        a.api.addRoomMember(group.id, b.account.user.nickname)
        val roomAb = a.api.rooms().first { it.id == group.id }
        assertEquals("房间成员应为 A/B", 2, roomAb.members.size)
        assertEquals(RoomEncryption.Active, a.e2ee.ensureRoom(roomAb))
        assertEquals(RoomEncryption.Active, b.e2ee.ensureRoom(roomAb))
        assertEquals(listOf(1), b.e2ee.knownEpochs(group.id))

        val epochOneText = "epoch 1 的消息：B 一定能看到"
        val sealedOne = a.e2ee.encryptText(group.id, epochOneText)!!
        assertEquals(1, sealedOne.epoch)
        val sentOne = a.api.sendMessage(
            group.id,
            sealedOne.wire,
            clientMsgId(),
            enc = MessageEnc(sealedOne.version, sealedOne.alg, sealedOne.epoch),
        )
        val pulledOne = b.api.messages(group.id, 0, 100).messages.first { it.id == sentOne.id }
        assertEquals(epochOneText, b.e2ee.decryptMessage(group.id, pulledOne).text)
        println("LIVE-KEYS 1) A→B epoch 1 OK")

        // 2) B 换设备：本地零钥匙，服务端必须把 epoch 1 也交出来（keysByEpoch）。
        val bundleForB = b.api.roomKeys(group.id)
        assertTrue("后端必须返回 keysByEpoch", bundleForB.keysByEpoch.containsKey(1))
        assertEquals("keysByEpoch 只给本人那一份", 1, bundleForB.keysByEpoch.getValue(1).size)
        // 设备缓存被清空（身份密钥还在本机 Keystore，房间钥匙全丢）：
        // 服务端必须把历史 epoch 也交出来，否则旧消息永远显示“正在获取密钥”。
        val freshRoomKeyStore = MemorySecretStore()
        E2eeAccount.saveIdentity(freshRoomKeyStore, b.namespace, b.identity)
        val reinstalled = E2eeAccount(
            myUserId = b.account.user.id,
            myNickname = b.account.user.nickname,
            secrets = freshRoomKeyStore,
            namespace = b.namespace,
            api = ApiClientE2eeApi(b.api),
        )
        assertEquals(RoomEncryption.Active, reinstalled.ensureRoom(roomAb))
        assertEquals("重装后必须能补到历史 epoch", listOf(1), reinstalled.knownEpochs(group.id))
        assertEquals(
            "历史消息在重装后必须能解开（修复前这里是 NEEDS_KEYS/FAILED）",
            epochOneText,
            reinstalled.decryptMessage(group.id, pulledOne).text,
        )
        println("LIVE-KEYS 2) B 换设备后历史 epoch 仍可解 OK")

        // 3) A 用过期的成员快照（只有自己）轮换到 epoch 2：rotateRoom 必须按服务器的
        //    缺密钥清单自动给 B 补发 —— 以前这一代会让 B 永久显示“正在获取密钥”。
        val staleOnlySelf = roomAb.copy(members = roomAb.members.filter { it.id == a.account.user.id })
        assertTrue("房主轮换到 epoch 2", a.e2ee.rotateRoom(staleOnlySelf))
        assertEquals(
            "轮换后缺密钥清单必须为空（已自动补发）",
            emptyList<String>(),
            a.api.missingRoomKeyMembers(group.id).missing,
        )
        val missingForB = try {
            b.api.missingRoomKeyMembers(group.id)
            null
        } catch (e: ApiException) {
            e
        }
        assertEquals("非房主读取缺密钥清单必须 403", 403, missingForB?.httpStatus)

        val epochTwoText = "epoch 2 的消息：轮换后 B 仍能读到"
        val sealedTwo = a.e2ee.encryptText(group.id, epochTwoText)!!
        assertEquals(2, sealedTwo.epoch)
        val sentTwo = a.api.sendMessage(
            group.id,
            sealedTwo.wire,
            clientMsgId(),
            enc = MessageEnc(sealedTwo.version, sealedTwo.alg, sealedTwo.epoch),
        )
        val pulledTwo = b.api.messages(group.id, 0, 100).messages.first { it.id == sentTwo.id }
        assertTrue("B 重新同步拿到 epoch 2", b.e2ee.syncCurrentEpoch(roomAb))
        assertEquals("轮换后的新消息能解开", epochTwoText, b.e2ee.decryptMessage(group.id, pulledTwo).text)
        assertEquals(
            "轮换后历史消息仍能解开",
            epochOneText,
            b.e2ee.decryptMessage(group.id, pulledOne).text,
        )
        println("LIVE-KEYS 3) 过期成员快照轮换 → 自动补发 → 新旧消息都可解 OK")

        // 4) B 在轮换后发消息：必须用 epoch 2 加密，A 能解密。
        val replySealed = b.e2ee.encryptText(group.id, "B 在轮换后回复")!!
        assertEquals(2, replySealed.epoch)
        val reply = b.api.sendMessage(
            group.id,
            replySealed.wire,
            clientMsgId(),
            enc = MessageEnc(replySealed.version, replySealed.alg, replySealed.epoch),
        )
        assertNotEquals("回复必须是密文", "B 在轮换后回复", reply.text)
        val replyForA = a.api.messages(group.id, 0, 100).messages.first { it.id == reply.id }
        assertEquals("B 的回复 A 能解密", "B 在轮换后回复", a.e2ee.decryptMessage(group.id, replyForA).text)
        println("LIVE-KEYS 4) B 轮换后发消息 A 可解 OK")

        // 5) C 在轮换之后才加入：缺密钥清单报告 C → 房主补发 → C 能解密当前 epoch。
        a.api.addRoomMember(group.id, c.account.user.nickname)
        val roomAbc = a.api.rooms().first { it.id == group.id }
        val cView = c.api.rooms().first { it.id == group.id }
        assertEquals("房间成员应为 A/B/C", 3, roomAbc.members.size)
        assertEquals("C 看到的房间 creatorId 必须是 A", a.account.user.id, cView.creatorId)
        assertNotEquals("C 不是房主", c.account.user.id, cView.creatorId)
        assertEquals(
            "C 还没有 epoch 2 的钥匙时 ensureRoom 必须是 Unavailable（不能自封房主开新 epoch）",
            RoomEncryption.Unavailable,
            c.e2ee.ensureRoom(cView),
        )
        assertEquals(
            "缺密钥清单应只包含 C",
            listOf(c.account.user.id),
            a.api.missingRoomKeyMembers(group.id).missing,
        )
        assertEquals("房主补发 1 人", 1, a.e2ee.backfillMissingKeys(roomAbc))
        assertEquals("补发后清单为空", emptyList<String>(), a.api.missingRoomKeyMembers(group.id).missing)
        assertTrue("C 同步到当前 epoch", c.e2ee.syncCurrentEpoch(cView))
        assertEquals(epochTwoText, c.e2ee.decryptMessage(group.id, pulledTwo).text)
        assertTrue("C 能加密（不再是缺钥匙状态）", c.e2ee.canEncrypt(group.id))
        println("LIVE-KEYS 5) 轮换后加入的 C 由房主补发密钥并可解密 OK")

        // 6) B 本机密钥历史完整（epoch 1 + epoch 2），房主同样。
        assertEquals(listOf(1, 2), b.e2ee.knownEpochs(group.id))
        assertTrue(a.e2ee.knownEpochs(group.id).containsAll(listOf(1, 2)))
        println("LIVE-KEYS room-key history + backfill flow PASSED")
    }
}
