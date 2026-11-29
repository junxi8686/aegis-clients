package com.aegis.chat.net

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aegis.chat.crypto.IdentityKeys
import com.aegis.chat.e2ee.ApiClientE2eeApi
import com.aegis.chat.e2ee.E2eeAccount
import com.aegis.chat.e2ee.MemorySecretStore
import com.aegis.chat.e2ee.MessageEncryption
import com.aegis.chat.e2ee.RoomEncryption
import com.aegis.chat.ui.ChatSession
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

/**
 * End-to-end E2EE test across **two real accounts** on a real local backend:
 * identity keys uploaded at registration, room key distribution, sealed send,
 * peer decryption, disk contains no plaintext, epoch rotation + history, edit
 * re-sealing, encrypted attachment upload/download and app-restart decryption.
 *
 * Opt-in and skipped by default. Point it at a throwaway local server:
 * ```
 * -PchatuiLiveBaseUrl=http://127.0.0.1:18080 -PchatuiLiveDataDir=<server data dir>
 * ```
 * (`CHATUI_LIVE_BASE_URL` / `CHATUI_LIVE_DATA_DIR` env vars also work.) The data
 * directory enables the "server never stores plaintext" assertions; without it
 * those checks are skipped.
 *
 * Do NOT point this at a shared server: it registers accounts and sends messages.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class LiveE2eeTest {

    private fun liveBaseUrl(): String? =
        System.getenv("CHATUI_LIVE_BASE_URL")?.takeIf { it.isNotBlank() }
            ?: System.getProperty("chatui.live.baseUrl")?.takeIf { it.isNotBlank() }

    private fun liveDataDir(): String? =
        System.getenv("CHATUI_LIVE_DATA_DIR")?.takeIf { it.isNotBlank() }
            ?: System.getProperty("chatui.live.dataDir")?.takeIf { it.isNotBlank() }

    private fun requireBaseUrl(): String {
        val base = liveBaseUrl()
        assumeTrue("CHATUI_LIVE_BASE_URL not set; skipping live E2EE test", !base.isNullOrBlank())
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
    )

    /** Registers a fresh account whose E2EE identity is uploaded with it. */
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
        return Account(account, identity, store, namespace, e2ee)
    }

    @Test
    fun realTwoAccountE2eeFlow() = runBlocking {
        val baseUrl = requireBaseUrl()
        val anonymous = ApiClient(baseUrl)

        // 1) Two fresh accounts, each with an X25519 identity uploaded at register.
        val a = registerAccount(anonymous, baseUrl, "e2eeA")
        val b = registerAccount(anonymous, baseUrl, "e2eeB")
        val apiA = ApiClient(baseUrl, tokenProvider = { a.account.token })
        val apiB = ApiClient(baseUrl, tokenProvider = { b.account.token })
        assertEquals(
            "server must serve the uploaded public key",
            a.identity.publicKeyBase64,
            apiB.userPublicKey(a.account.user.nickname),
        )
        println("LIVE-E2EE registered A=${a.account.user.id} B=${b.account.user.id} publicKeys uploaded")

        // Backend 1.3.0 gates `POST /rooms/dm` behind friendship: verify first.
        LiveTestSupport.becomeFriends(
            apiA,
            apiB,
            a.account.user.nickname,
            b.account.user.nickname,
        )

        // 2) A creates a DM; A bootstraps epoch 1 for both members.
        val dm = apiA.openDirectMessage(b.account.user.nickname)
        assertEquals(2, dm.members.size)
        assertEquals(RoomEncryption.Active, a.e2ee.ensureRoom(dm))
        assertEquals(RoomEncryption.Active, b.e2ee.ensureRoom(dm))
        println("LIVE-E2EE room key distributed -> dm=${dm.id} epoch=${1}")

        // 3) A seals a message; the server only ever sees ciphertext.
        val plaintext = "端到端加密：只有 A/B 能读 🔐"
        val sealed = a.e2ee.encryptText(dm.id, plaintext)!!
        assertNotEquals(plaintext, sealed.wire)
        val sent = apiA.sendMessage(
            dm.id,
            sealed.wire,
            clientMsgId(),
            enc = MessageEnc(sealed.version, sealed.alg, sealed.epoch),
        )
        assertFalse("server text must be ciphertext", sent.text.contains("端到端加密"))
        assertEquals(sealed.wire, sent.text)
        assertNotNull("enc metadata must round-trip", sent.enc)
        println("LIVE-E2EE sent id=${sent.id} epoch=${sent.enc!!.epoch} ciphertextLen=${sent.text.length}")

        // 4) B pulls the ciphertext and decrypts it locally.
        val pulled = apiB.messages(dm.id, 0, 50).messages.first { it.id == sent.id }
        val opened = b.e2ee.decryptMessage(dm.id, pulled)
        assertEquals(MessageEncryption.Encrypted, opened.state)
        assertEquals(plaintext, opened.text)

        // 5) The server data files contain the ciphertext but not the plaintext.
        val dataDir = liveDataDir()
        if (dataDir != null) {
            val messageFile = File(File(dataDir, "messages"), "${dm.id}.json")
            assertTrue("message store file must exist: $messageFile", messageFile.exists())
            val raw = messageFile.readText()
            assertFalse("server data file must not contain the plaintext", raw.contains("端到端加密"))
            // The payload is stored as a JSON string, so its quotes are escaped
            // in the file; the base64 ciphertext body is stored verbatim.
            val ciphertext = com.aegis.chat.crypto.CryptoCodec.decode(sealed.wire).ciphertextBase64
            assertTrue(
                "server data file must contain the ciphertext",
                raw.contains(ciphertext.take(24)),
            )
            println("LIVE-E2EE disk check -> ${messageFile.name} holds ciphertext, no plaintext")
        } else {
            println("LIVE-E2EE disk check skipped (CHATUI_LIVE_DATA_DIR not set)")
        }

        // 6) B replies sealed; A decrypts it from history.
        val replySealed = b.e2ee.encryptText(dm.id, "B 也加密回复")!!
        val reply = apiB.sendMessage(
            dm.id,
            replySealed.wire,
            clientMsgId(),
            enc = MessageEnc(replySealed.version, replySealed.alg, replySealed.epoch),
        )
        val replyForA = apiA.messages(dm.id, 0, 100).messages.first { it.id == reply.id }
        assertEquals("B 也加密回复", a.e2ee.decryptMessage(dm.id, replyForA).text)

        // 7) A (creator) rotates to epoch 2: old messages stay readable, the new
        //    epoch needs a fetch/retry on B's side (UnknownEpoch -> sync -> retry).
        assertTrue(a.e2ee.rotateRoom(dm))
        val epochTwo = a.e2ee.encryptText(dm.id, "epoch 2 新消息")!!
        assertEquals(2, epochTwo.epoch)
        val epochTwoMessage = apiA.sendMessage(
            dm.id,
            epochTwo.wire,
            clientMsgId(),
            enc = MessageEnc(epochTwo.version, epochTwo.alg, epochTwo.epoch),
        )
        val epochTwoForB = apiB.messages(dm.id, 0, 100).messages.first { it.id == epochTwoMessage.id }
        assertEquals(
            "missing epoch key must surface as NeedsKeys (UI shows a retry/placeholder)",
            MessageEncryption.NeedsKeys,
            b.e2ee.decryptMessage(dm.id, epochTwoForB).state,
        )
        assertTrue("fetching the current epoch must add it", b.e2ee.syncCurrentEpoch(dm))
        assertEquals("epoch 2 新消息", b.e2ee.decryptMessage(dm.id, epochTwoForB).text)
        assertEquals(
            "old epoch message stays readable after rotation",
            plaintext,
            b.e2ee.decryptMessage(dm.id, pulled).text,
        )
        println("LIVE-E2EE rotation -> epoch 2 sent, B synced and old epoch still readable")

        // 8) Edit: re-seal the new text and PATCH with the new enc metadata.
        val editedSealed = a.e2ee.encryptText(dm.id, "已编辑的密文")!!
        val edited = apiA.editMessage(
            sent.id,
            editedSealed.wire,
            MessageEnc(editedSealed.version, editedSealed.alg, editedSealed.epoch),
        )
        assertNotNull("edit must set editedAt", edited.editedAt)
        assertEquals("已编辑的密文", b.e2ee.decryptMessage(dm.id, edited).text)
        println("LIVE-E2EE edit -> re-sealed and re-decrypted")

        // 9) Restart simulation: rebuild B from the persisted store snapshot and
        //    decrypt epoch 1 + epoch 2 history (the server only exposes epoch 2).
        val restarted = E2eeAccount(
            myUserId = b.account.user.id,
            myNickname = b.account.user.nickname,
            secrets = MemorySecretStore(b.store.snapshot()),
            namespace = b.namespace,
            api = ApiClientE2eeApi(apiB),
        )
        assertEquals(RoomEncryption.Active, restarted.ensureRoom(dm))
        val history = apiB.messages(dm.id, 0, 200).messages
        val epochOneHistory = history.first { it.id == sent.id }
        assertEquals("已编辑的密文", restarted.decryptMessage(dm.id, epochOneHistory).text)
        val epochTwoHistory = history.first { it.id == epochTwoMessage.id }
        assertEquals("epoch 2 新消息", restarted.decryptMessage(dm.id, epochTwoHistory).text)
        println("LIVE-E2EE restart -> persisted epoch keys decrypt both epochs")

        println("LIVE-E2EE two-account flow PASSED")
    }

    /**
     * Drives the real [ChatSession] (the class the Compose chat screen uses) with
     * E2EE enabled: sealed send, WS receive + decrypt, sealed edit and forward
     * re-encryption into a second room.
     */
    @Test
    fun realChatSessionEncryptsSendEditAndForward() = runBlocking {
        val baseUrl = requireBaseUrl()
        val anonymous = ApiClient(baseUrl)
        val a = registerAccount(anonymous, baseUrl, "sessE2eeA")
        val b = registerAccount(anonymous, baseUrl, "sessE2eeB")
        val apiA = ApiClient(baseUrl, tokenProvider = { a.account.token })
        val apiB = ApiClient(baseUrl, tokenProvider = { b.account.token })
        LiveTestSupport.becomeFriends(
            apiA,
            apiB,
            a.account.user.nickname,
            b.account.user.nickname,
        )
        val dm = apiA.openDirectMessage(b.account.user.nickname)

        val sessionA = ChatSession(
            baseUrl = baseUrl,
            actor = StoredAccount(a.account.user.id, a.account.user.nickname, a.account.token, "刚刚"),
            e2ee = a.e2ee,
        )
        val sessionB = ChatSession(
            baseUrl = baseUrl,
            actor = StoredAccount(b.account.user.id, b.account.user.nickname, b.account.token, "刚刚"),
            e2ee = b.e2ee,
        )
        val listenA = launch { sessionA.listen() }
        val listenB = launch { sessionB.listen() }
        try {
            awaitCondition { sessionA.wsConnected }
            awaitCondition { sessionB.wsConnected }
            assertEquals(null, sessionA.refreshRooms())
            assertEquals(null, sessionB.refreshRooms())
            assertEquals(null, sessionA.openRoom(sessionA.rooms.first { it.id == dm.id }))
            assertEquals(null, sessionB.openRoom(sessionB.rooms.first { it.id == dm.id }))
            assertEquals(RoomEncryption.Active, sessionA.roomEncryption)

            // A sends through the session: server keeps ciphertext, B decrypts in UI.
            assertEquals(null, sessionA.send("会话里的加密消息"))
            val sentOnServer = apiB.messages(dm.id, 0, 50).messages.last()
            assertNotEquals("会话里的加密消息", sentOnServer.text)
            assertNotNull(sentOnServer.enc)
            awaitCondition { sessionB.messages.any { it.text == "会话里的加密消息" } }
            val received = sessionB.messages.first { it.text == "会话里的加密消息" }
            assertTrue("received bubble must show the lock", received.encrypted)
            println("LIVE-E2EE session -> A sent ciphertext, B displayed decrypted (encrypted=${received.encrypted})")

            // B replies through the session; A receives the decrypted text.
            assertEquals(null, sessionB.send("B 的会话加密回复"))
            awaitCondition { sessionA.messages.any { it.text == "B 的会话加密回复" } }
            assertTrue(sessionA.messages.first { it.text == "B 的会话加密回复" }.encrypted)

            // Edit path through the session: re-sealed, peer sees the new text.
            val sentId = sentOnServer.id
            assertEquals(null, sessionA.editMessage(sentId, "会话里的加密消息（已编辑）"))
            val editedOnServer = apiB.messages(dm.id, 0, 50).messages.first { it.id == sentId }
            assertNotEquals("会话里的加密消息（已编辑）", editedOnServer.text)
            assertEquals("会话里的加密消息（已编辑）", b.e2ee.decryptMessage(dm.id, editedOnServer).text)
            println("LIVE-E2EE session edit -> ciphertext patched, peer decrypts new text")

            // Forward into a channel A owns: must be re-encrypted for that room.
            val channel = apiA.createRoom("e2ee-forward-" + UUID.randomUUID().toString().take(6))
            // The session resolves the target room from its own room list.
            assertEquals(null, sessionA.refreshRooms())
            assertEquals(null, sessionA.forwardMessage(sentId, channel.id))
            val forwarded = apiA.messages(channel.id, 0, 50).messages.last { it.forwardedFrom != null }
            assertNotNull("forwarded row must carry enc", forwarded.enc)
            assertNotEquals("会话里的加密消息（已编辑）", forwarded.text)
            assertEquals(
                "转发必须用目标房间 epoch 重新加密，内容保持一致",
                "会话里的加密消息（已编辑）",
                a.e2ee.decryptMessage(channel.id, forwarded).text,
            )
            println("LIVE-E2EE session forward -> re-encrypted for target room epoch=${forwarded.enc!!.epoch}")

            // Legacy plaintext messages are still readable and flagged.
            val legacy = apiB.sendMessage(dm.id, "旧版明文消息", clientMsgId())
            awaitCondition { sessionA.messages.any { it.id == legacy.id } }
            val legacyBubble = sessionA.messages.first { it.id == legacy.id }
            assertEquals("旧版明文消息", legacyBubble.text)
            assertTrue("legacy bubble must be flagged", legacyBubble.notEncrypted)
            println("LIVE-E2EE session legacy -> plaintext readable and flagged 未加密")
        } finally {
            listenA.cancel()
            listenB.cancel()
        }
        println("LIVE-E2EE chat session flow PASSED")
    }

    /**
     * Encrypted attachment flow on the real backend: the bytes are sealed before
     * upload (real write progress), the served file is ciphertext, the peer
     * downloads+decrypts the original bytes, and the server data dir contains the
     * ciphertext but never the plaintext.
     */
    @Test
    fun realEncryptedAttachmentUploadAndDownload() = runBlocking {
        val baseUrl = requireBaseUrl()
        val anonymous = ApiClient(baseUrl)
        val a = registerAccount(anonymous, baseUrl, "attE2eeA")
        val b = registerAccount(anonymous, baseUrl, "attE2eeB")
        val apiA = ApiClient(baseUrl, tokenProvider = { a.account.token })
        val apiB = ApiClient(baseUrl, tokenProvider = { b.account.token })
        LiveTestSupport.becomeFriends(
            apiA,
            apiB,
            a.account.user.nickname,
            b.account.user.nickname,
        )
        val dm = apiA.openDirectMessage(b.account.user.nickname)
        assertEquals(RoomEncryption.Active, a.e2ee.ensureRoom(dm))
        assertEquals(RoomEncryption.Active, b.e2ee.ensureRoom(dm))

        val plain = ByteArray(96 * 1024) { index -> (index % 251).toByte() }
        val fileName = "季度报告.pdf"
        val sealed = a.e2ee.encryptAttachment(dm.id, fileName, "application/pdf", plain)!!
        assertFalse("attachment ciphertext must differ from the plaintext", sealed.ciphertext.contentEquals(plain))

        // Upload the *ciphertext* with the real streaming body + progress callback.
        val progress = mutableListOf<Float>()
        val upload = apiA.upload(
            filename = "enc-attachment.bin",
            mime = "application/octet-stream",
            bytes = sealed.ciphertext,
            onProgress = { fraction -> progress.add(fraction) },
        )
        assertTrue("progress must be reported while writing", progress.size > 1)
        assertEquals(0f, progress.first(), 0f)
        assertEquals(1f, progress.last(), 0f)
        progress.zipWithNext().forEach { (before, after) ->
            assertTrue("progress must not go backwards ($before -> $after)", after >= before)
        }

        val enc = MessageEnc(
            version = sealed.meta.version,
            alg = sealed.meta.alg,
            epoch = sealed.meta.epoch,
            attachment = sealed.meta,
        )
        val sent = apiA.sendMessage(
            dm.id,
            "",
            clientMsgId(),
            kind = "file",
            attachmentId = upload.id,
            enc = enc,
        )
        assertEquals("file", sent.kind)
        assertNotNull("attachment metadata must round-trip", sent.enc?.attachment)
        assertEquals(fileName, sent.enc?.attachment?.name)
        assertEquals(plain.size.toLong(), sent.enc?.attachment?.size)

        val downloaded = apiB.downloadUpload(upload.id)
        assertFalse("the server only serves ciphertext", downloaded.contentEquals(plain))
        val opened = b.e2ee.decryptAttachment(dm.id, downloaded, sent.enc!!.attachment!!)
        assertEquals(MessageEncryption.Encrypted, opened.state)
        assertArrayEquals(plain, opened.bytes)

        // Peer history carries the file message + metadata needed to decrypt it.
        val seen = apiB.messages(dm.id, 0, 50).messages.first { it.id == sent.id }
        assertEquals("file", seen.kind)
        assertEquals(fileName, seen.enc?.attachment?.name)

        // Server data dir: uploads hold the ciphertext, never the plaintext bytes.
        liveDataDir()?.let { dir ->
            val uploads = File(dir, "uploads").listFiles()?.filter { it.isFile }.orEmpty()
            assertTrue(
                "server must store the uploaded ciphertext",
                uploads.any { it.readBytes().contentEquals(sealed.ciphertext) },
            )
            assertFalse(
                "plaintext bytes must not exist on disk",
                uploads.any { it.readBytes().contentEquals(plain) },
            )
            println("LIVE-E2EE attachment disk check -> ${uploads.size} upload file(s), ciphertext only")
        }
        println(
            "LIVE-E2EE attachment -> sealed ${plain.size}B, uploaded ${upload.size}B ciphertext, " +
                "progress ${progress.size} updates, B decrypted ${opened.bytes!!.size}B",
        )
    }

    private suspend fun awaitCondition(timeoutMs: Long = 20_000, condition: () -> Boolean) {
        withTimeout(timeoutMs) {
            while (!condition()) delay(60)
        }
    }
}
