package com.aegis.chat.e2ee

import com.aegis.chat.crypto.IdentityKeys
import com.aegis.chat.net.AttachmentEnc
import com.aegis.chat.net.MessageDto
import com.aegis.chat.net.MessageEnc
import com.aegis.chat.net.RoomDto
import com.aegis.chat.net.RoomMember
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests for the E2EE orchestration layer: identity persistence, room
 * key bootstrap/distribution, text sealing/opening between two accounts, epoch
 * rotation + history, key sync fallback for unknown epochs, plaintext fallback
 * when a member has no public key, tamper rejection and restart persistence.
 *
 * Networking is faked with an in-memory server that mirrors the **legacy**
 * (pre-1.9.1) contract: `GET /rooms/:id/keys` only returns the caller's own blob
 * for the *current* epoch (so history must survive locally). The newer contract
 * (keysByEpoch / keys/missing / 多 epoch 补发) is covered by [RoomKeyHistoryTest].
 */
class E2eeAccountTest {

    // -- fake server ----------------------------------------------------------

    private class FakeServer {
        /** nickname -> identity public keyset (base64). */
        val publicKeys = mutableMapOf<String, String>()

        /** roomId -> epoch -> userId -> wrapped room key. */
        val roomKeys = mutableMapOf<String, MutableMap<Int, MutableMap<String, String>>>()
        val currentEpoch = mutableMapOf<String, Int>()

        fun apiFor(userId: String): E2eeApi = object : E2eeApi {
            override suspend fun publicKey(nickname: String): String? = publicKeys[nickname]

            override suspend fun roomKeys(roomId: String): RoomKeyBundle {
                val epoch = currentEpoch[roomId] ?: 0
                val blob = roomKeys[roomId]?.get(epoch)?.get(userId)
                return RoomKeyBundle(
                    epoch = epoch,
                    keys = if (blob != null) mapOf(userId to blob) else emptyMap(),
                )
            }

            override suspend fun putRoomKeys(
                roomId: String,
                epoch: Int,
                wrapped: Map<String, String>,
            ) {
                val bucket = roomKeys.getOrPut(roomId) { linkedMapOf() }
                    .getOrPut(epoch) { linkedMapOf() }
                bucket.putAll(wrapped)
                currentEpoch[roomId] = maxOf(currentEpoch[roomId] ?: 0, epoch)
            }
        }
    }

    private fun register(
        server: FakeServer,
        userId: String,
        nickname: String,
        store: MemorySecretStore = MemorySecretStore(),
    ): E2eeAccount {
        val identity = IdentityKeys.generate()
        val namespace = E2eeAccount.namespace(BASE_URL, userId)
        E2eeAccount.saveIdentity(store, namespace, identity)
        server.publicKeys[nickname] = identity.publicKeyBase64
        return E2eeAccount(userId, nickname, store, namespace, server.apiFor(userId))
    }

    private fun room(id: String, vararg members: Pair<String, String>): RoomDto = RoomDto(
        id = id,
        name = "room-$id",
        kind = "dm",
        members = members.map { (memberId, nickname) -> RoomMember(memberId, nickname) },
        createdAt = null,
    )

    private fun message(
        roomId: String,
        senderId: String,
        senderName: String,
        wireText: String,
        enc: MessageEnc?,
        seq: Long = 1,
    ): MessageDto = MessageDto(
        id = "m-$seq",
        roomId = roomId,
        seq = seq,
        senderId = senderId,
        senderName = senderName,
        text = wireText,
        replyToId = null,
        forwardedFrom = null,
        pinned = false,
        editedAt = null,
        deletedAt = null,
        createdAt = null,
        clientMsgId = null,
        enc = enc,
    )

    private fun encOf(sealed: EncryptedText): MessageEnc =
        MessageEnc(sealed.version, sealed.alg, sealed.epoch)

    // -- identity -------------------------------------------------------------

    @Test
    fun identityPersistsForTheSameAccount() {
        val server = FakeServer()
        val store = MemorySecretStore()
        val alice = register(server, "u_a", "alice", store)

        assertTrue(alice.hasIdentity)
        val restored = E2eeAccount(
            "u_a",
            "alice",
            store,
            E2eeAccount.namespace(BASE_URL, "u_a"),
            server.apiFor("u_a"),
        )
        assertTrue(restored.hasIdentity)
        assertEquals(alice.identity!!.publicKeyBase64, restored.identity!!.publicKeyBase64)
    }

    @Test
    fun accountWithoutIdentityCannotEncryptOrDecrypt() {
        val server = FakeServer()
        val ghost = E2eeAccount("u_g", "ghost", MemorySecretStore(), "ns", server.apiFor("u_g"))
        val dm = room("r0", "u_g" to "ghost", "u_a" to "alice")

        assertFalse(ghost.hasIdentity)
        assertEquals(RoomEncryption.Unavailable, runBlocking { ghost.ensureRoom(dm) })
        assertNull(ghost.encryptText("r0", "hello"))
        val validWire = com.aegis.chat.crypto.CryptoCodec.encode(
            com.aegis.chat.crypto.EncryptedPayload(1, "AES256_GCM", 1, "AAAA"),
        )
        val dto = message("r0", "u_a", "alice", validWire, MessageEnc(1, "AES256_GCM", 1))
        assertEquals(MessageEncryption.NeedsKeys, ghost.decryptMessage("r0", dto).state)
    }

    // -- room key bootstrap + distribution ------------------------------------

    @Test
    fun creatorBootstrapsEpochOneForEveryMember() = runBlocking {
        val server = FakeServer()
        val alice = register(server, "u_a", "alice")
        val bob = register(server, "u_b", "bob")
        val dm = room("r1", "u_a" to "alice", "u_b" to "bob")

        assertEquals(RoomEncryption.Active, alice.ensureRoom(dm))
        val published = server.roomKeys["r1"]!![1]!!
        assertTrue("creator wraps its own key", published.containsKey("u_a"))
        assertTrue("creator wraps the peer key", published.containsKey("u_b"))
        assertEquals(1, server.currentEpoch["r1"])

        assertEquals(RoomEncryption.Active, bob.ensureRoom(dm))
        assertTrue(bob.canEncrypt("r1"))
    }

    @Test
    fun textRoundTripsBetweenTwoMembers() = runBlocking {
        val server = FakeServer()
        val alice = register(server, "u_a", "alice")
        val bob = register(server, "u_b", "bob")
        val dm = room("r1", "u_a" to "alice", "u_b" to "bob")
        alice.ensureRoom(dm)
        bob.ensureRoom(dm)

        val sealed = alice.encryptText("r1", "你好 Bob 🔐 café")!!
        assertNotEquals("你好 Bob 🔐 café", sealed.wire)
        assertEquals(1, sealed.epoch)

        val dto = message("r1", "u_a", "alice", sealed.wire, encOf(sealed))
        val opened = bob.decryptMessage("r1", dto)
        assertEquals(MessageEncryption.Encrypted, opened.state)
        assertEquals("你好 Bob 🔐 café", opened.text)
    }

    @Test
    fun legacyMessageWithoutEncMetadataStaysPlaintext() {
        val server = FakeServer()
        val bob = register(server, "u_b", "bob")
        val dto = message("r1", "u_a", "alice", "legacy plain text", null)

        val opened = bob.decryptMessage("r1", dto)
        assertEquals(MessageEncryption.LegacyPlaintext, opened.state)
        assertEquals("legacy plain text", opened.text)
    }

    @Test
    fun memberWithoutPublicKeyMakesRoomUnavailable() = runBlocking {
        val server = FakeServer()
        val alice = register(server, "u_a", "alice")
        register(server, "u_b", "bob")
        server.publicKeys.remove("bob") // account registered before E2EE was deployed
        val dm = room("r1", "u_a" to "alice", "u_b" to "bob")

        assertEquals(RoomEncryption.Unavailable, alice.ensureRoom(dm))
        assertNull("must fall back to plaintext sending", alice.encryptText("r1", "hi"))
        assertTrue(server.roomKeys["r1"].isNullOrEmpty())
    }

    @Test
    fun nonCreatorCannotBootstrapAnEmptyRoom() = runBlocking {
        val server = FakeServer()
        register(server, "u_a", "alice")
        val bob = register(server, "u_b", "bob")
        // alice is the creator (first member) but never opened the room.
        val dm = room("r1", "u_a" to "alice", "u_b" to "bob")

        assertEquals(RoomEncryption.Unavailable, bob.ensureRoom(dm))
        assertTrue(server.roomKeys["r1"].isNullOrEmpty())
    }

    // -- unknown epoch / late join -------------------------------------------

    @Test
    fun lateJoinerSyncsCurrentEpochBeforeDecrypting() = runBlocking {
        val server = FakeServer()
        val alice = register(server, "u_a", "alice")
        val bob = register(server, "u_b", "bob")
        val dm = room("r1", "u_a" to "alice", "u_b" to "bob")
        alice.ensureRoom(dm)
        val sealed = alice.encryptText("r1", "already encrypted")!!
        val dto = message("r1", "u_a", "alice", sealed.wire, encOf(sealed))

        // Bob has not opened the room yet: no key in memory.
        assertEquals(MessageEncryption.NeedsKeys, bob.decryptMessage("r1", dto).state)

        assertTrue("fetching the current epoch must add the key", bob.syncCurrentEpoch(dm))
        assertEquals("already encrypted", bob.decryptMessage("r1", dto).text)
    }

    @Test
    fun unknownEpochFromRotationFetchesAndRetries() = runBlocking {
        val server = FakeServer()
        val alice = register(server, "u_a", "alice")
        val bob = register(server, "u_b", "bob")
        val dm = room("r1", "u_a" to "alice", "u_b" to "bob")
        alice.ensureRoom(dm)
        bob.ensureRoom(dm)
        assertTrue(alice.rotateRoom(dm))

        val sealed = alice.encryptText("r1", "epoch two secret")!!
        assertEquals(2, sealed.epoch)
        val dto = message("r1", "u_a", "alice", sealed.wire, encOf(sealed))

        assertEquals(MessageEncryption.NeedsKeys, bob.decryptMessage("r1", dto).state)
        assertTrue(bob.syncCurrentEpoch(dm))
        assertEquals("epoch two secret", bob.decryptMessage("r1", dto).text)
    }

    // -- rotation / history ---------------------------------------------------

    @Test
    fun rotationKeepsOldEpochReadableForBothMembers() = runBlocking {
        val server = FakeServer()
        val alice = register(server, "u_a", "alice")
        val bob = register(server, "u_b", "bob")
        val dm = room("r1", "u_a" to "alice", "u_b" to "bob")
        alice.ensureRoom(dm)
        bob.ensureRoom(dm)

        val oldSealed = alice.encryptText("r1", "message in epoch 1")!!
        assertEquals(1, oldSealed.epoch)
        assertTrue(alice.rotateRoom(dm))
        val newSealed = alice.encryptText("r1", "message in epoch 2")!!
        assertEquals(2, newSealed.epoch)
        assertTrue(bob.syncCurrentEpoch(dm))

        val oldDto = message("r1", "u_a", "alice", oldSealed.wire, encOf(oldSealed))
        assertEquals("message in epoch 1", alice.decryptMessage("r1", oldDto).text)
        assertEquals("message in epoch 1", bob.decryptMessage("r1", oldDto).text)

        val newDto = message("r1", "u_a", "alice", newSealed.wire, encOf(newSealed), seq = 2)
        assertEquals("message in epoch 2", bob.decryptMessage("r1", newDto).text)
    }

    @Test
    fun onlyTheCreatorCanRotate() = runBlocking {
        val server = FakeServer()
        val alice = register(server, "u_a", "alice")
        val bob = register(server, "u_b", "bob")
        val dm = room("r1", "u_a" to "alice", "u_b" to "bob")
        alice.ensureRoom(dm)
        bob.ensureRoom(dm)

        assertTrue(alice.rotateRoom(dm))
        assertFalse(bob.rotateRoom(dm))
    }

    @Test
    fun persistedEpochKeysSurviveRestartEvenAfterRotation() = runBlocking {
        val server = FakeServer()
        val bobStore = MemorySecretStore()
        val bob = register(server, "u_b", "bob", bobStore)
        val aliceStore = MemorySecretStore()
        val aliceIdentity = IdentityKeys.generate()
        val aliceNamespace = E2eeAccount.namespace(BASE_URL, "u_a")
        E2eeAccount.saveIdentity(aliceStore, aliceNamespace, aliceIdentity)
        server.publicKeys["alice"] = aliceIdentity.publicKeyBase64
        val alice = E2eeAccount("u_a", "alice", aliceStore, aliceNamespace, server.apiFor("u_a"))
        val dm = room("r1", "u_a" to "alice", "u_b" to "bob")
        alice.ensureRoom(dm)
        bob.ensureRoom(dm)

        val epochOne = alice.encryptText("r1", "history in epoch 1")!!
        assertTrue(alice.rotateRoom(dm))
        val epochTwo = alice.encryptText("r1", "history in epoch 2")!!
        assertTrue(bob.syncCurrentEpoch(dm))

        // "App restart": a brand-new E2eeAccount on a fresh store built from the
        // persisted snapshot. The server now only exposes epoch 2, so epoch 1
        // readability proves local persistence.
        val restarted = E2eeAccount(
            "u_b",
            "bob",
            MemorySecretStore(bobStore.snapshot()),
            E2eeAccount.namespace(BASE_URL, "u_b"),
            server.apiFor("u_b"),
        )
        assertEquals(RoomEncryption.Active, restarted.ensureRoom(dm))
        val first = message("r1", "u_a", "alice", epochOne.wire, encOf(epochOne), seq = 1)
        val second = message("r1", "u_a", "alice", epochTwo.wire, encOf(epochTwo), seq = 2)
        assertEquals("history in epoch 1", restarted.decryptMessage("r1", first).text)
        assertEquals("history in epoch 2", restarted.decryptMessage("r1", second).text)
    }

    @Test
    fun forgettingARoomDropsItsKeys() = runBlocking {
        val server = FakeServer()
        val alice = register(server, "u_a", "alice")
        val bob = register(server, "u_b", "bob")
        val dm = room("r1", "u_a" to "alice", "u_b" to "bob")
        alice.ensureRoom(dm)
        bob.ensureRoom(dm)
        assertTrue(bob.canEncrypt("r1"))

        bob.forgetRoom("r1")

        assertFalse(bob.canEncrypt("r1"))
        val sealed = alice.encryptText("r1", "after forget")!!
        val dto = message("r1", "u_a", "alice", sealed.wire, encOf(sealed))
        assertEquals(MessageEncryption.NeedsKeys, bob.decryptMessage("r1", dto).state)
    }

    // -- tampering ------------------------------------------------------------

    @Test
    fun relabelledEpochMetadataIsRejected() = runBlocking {
        val server = FakeServer()
        val alice = register(server, "u_a", "alice")
        val bob = register(server, "u_b", "bob")
        val dm = room("r1", "u_a" to "alice", "u_b" to "bob")
        alice.ensureRoom(dm)
        bob.ensureRoom(dm)
        val sealed = alice.encryptText("r1", "bound to epoch 1")!!

        // Attacker keeps the ciphertext but claims a different epoch in enc.
        val relabelled = message("r1", "u_a", "alice", sealed.wire, MessageEnc(1, "AES256_GCM", 2))

        assertEquals(MessageEncryption.Failed, bob.decryptMessage("r1", relabelled).state)
        assertEquals(E2eeAccount.FAILED_TEXT, bob.decryptMessage("r1", relabelled).text)
    }

    @Test
    fun tamperedCiphertextIsRejected() = runBlocking {
        val server = FakeServer()
        val alice = register(server, "u_a", "alice")
        val bob = register(server, "u_b", "bob")
        val dm = room("r1", "u_a" to "alice", "u_b" to "bob")
        alice.ensureRoom(dm)
        bob.ensureRoom(dm)
        val sealed = alice.encryptText("r1", "secret")!!
        val payload = com.aegis.chat.crypto.CryptoCodec.decode(sealed.wire)
        val bytes = com.aegis.chat.crypto.Base64Codec.decode(payload.ciphertextBase64)
        bytes[bytes.size / 2] = (bytes[bytes.size / 2].toInt() xor 0x01).toByte()
        val tamperedWire = com.aegis.chat.crypto.CryptoCodec.encode(
            payload.copy(ciphertextBase64 = com.aegis.chat.crypto.Base64Codec.encode(bytes)),
        )
        val dto = message("r1", "u_a", "alice", tamperedWire, encOf(sealed))

        assertEquals(MessageEncryption.Failed, bob.decryptMessage("r1", dto).state)
    }

    // -- attachments ----------------------------------------------------------

    @Test
    fun encryptedAttachmentRoundTripsBetweenMembers() = runBlocking {
        val server = FakeServer()
        val alice = register(server, "u_a", "alice")
        val bob = register(server, "u_b", "bob")
        val dm = room("r1", "u_a" to "alice", "u_b" to "bob")
        alice.ensureRoom(dm)
        bob.ensureRoom(dm)

        val plain = ByteArray(64 * 1024) { index -> (index % 251).toByte() }
        val sealed = alice.encryptAttachment("r1", "会议记录.pdf", "application/pdf", plain)!!
        assertEquals("会议记录.pdf", sealed.meta.name)
        assertEquals("application/pdf", sealed.meta.mime)
        assertEquals(plain.size.toLong(), sealed.meta.size)
        assertEquals(1, sealed.meta.epoch)
        assertFalse("ciphertext must differ from plaintext", sealed.ciphertext.contentEquals(plain))

        val opened = bob.decryptAttachment("r1", sealed.ciphertext, sealed.meta)
        assertEquals(MessageEncryption.Encrypted, opened.state)
        assertArrayEquals(plain, opened.bytes)
    }

    @Test
    fun attachmentFromUnknownEpochNeedsKeysThenSyncs() = runBlocking {
        val server = FakeServer()
        val alice = register(server, "u_a", "alice")
        val bob = register(server, "u_b", "bob")
        val dm = room("r1", "u_a" to "alice", "u_b" to "bob")
        alice.ensureRoom(dm)
        bob.ensureRoom(dm)
        assertTrue(alice.rotateRoom(dm))

        val plain = byteArrayOf(9, 8, 7, 6, 5)
        val sealed = alice.encryptAttachment("r1", "pic.png", "image/png", plain)!!
        assertEquals(2, sealed.meta.epoch)

        // Bob has not fetched epoch 2 yet -> NeedsKeys, not Failed: the UI shows
        // "无法解密附件" only after the key fetch also fails.
        assertEquals(MessageEncryption.NeedsKeys, bob.decryptAttachment("r1", sealed.ciphertext, sealed.meta).state)
        assertTrue(bob.syncCurrentEpoch(dm))
        val opened = bob.decryptAttachment("r1", sealed.ciphertext, sealed.meta)
        assertEquals(MessageEncryption.Encrypted, opened.state)
        assertArrayEquals(plain, opened.bytes)
    }

    @Test
    fun tamperedAttachmentMetadataIsRejected() = runBlocking {
        val server = FakeServer()
        val alice = register(server, "u_a", "alice")
        val bob = register(server, "u_b", "bob")
        val dm = room("r1", "u_a" to "alice", "u_b" to "bob")
        alice.ensureRoom(dm)
        bob.ensureRoom(dm)

        val sealed = alice.encryptAttachment("r1", "safe.txt", "text/plain", "hello".toByteArray())!!
        // A relay swaps the file name (metadata is authenticated as AAD).
        val tampered: AttachmentEnc = sealed.meta.copy(name = "evil.exe")

        val opened = bob.decryptAttachment("r1", sealed.ciphertext, tampered)
        assertEquals(MessageEncryption.Failed, opened.state)
        assertNull(opened.bytes)
    }

    @Test
    fun tamperedAttachmentCiphertextIsRejected() = runBlocking {
        val server = FakeServer()
        val alice = register(server, "u_a", "alice")
        val bob = register(server, "u_b", "bob")
        val dm = room("r1", "u_a" to "alice", "u_b" to "bob")
        alice.ensureRoom(dm)
        bob.ensureRoom(dm)

        val sealed = alice.encryptAttachment("r1", "a.bin", "application/octet-stream", ByteArray(100) { 1 })!!
        val tampered = sealed.ciphertext.copyOf()
        tampered[tampered.size / 2] = (tampered[tampered.size / 2].toInt() xor 0x01).toByte()

        assertEquals(MessageEncryption.Failed, bob.decryptAttachment("r1", tampered, sealed.meta).state)
    }

    @Test
    fun attachmentCannotBeEncryptedWithoutRoomKey() {
        val server = FakeServer()
        val ghost = E2eeAccount("u_g", "ghost", MemorySecretStore(), "ns", server.apiFor("u_g"))

        assertNull(ghost.encryptAttachment("r1", "x.bin", "application/octet-stream", byteArrayOf(1, 2, 3)))
        assertEquals(
            MessageEncryption.NeedsKeys,
            ghost.decryptAttachment("r1", byteArrayOf(1, 2, 3), AttachmentEnc(1, "AES256_GCM", 1)).state,
        )
    }

    @Test
    fun attachmentOnlyMessageHasNoTextDecryptionFailure() = runBlocking {
        val server = FakeServer()
        val alice = register(server, "u_a", "alice")
        val bob = register(server, "u_b", "bob")
        val dm = room("r1", "u_a" to "alice", "u_b" to "bob")
        alice.ensureRoom(dm)
        bob.ensureRoom(dm)
        val sealed = alice.encryptAttachment("r1", "a.bin", "application/octet-stream", byteArrayOf(1, 2, 3))!!
        val enc = MessageEnc(
            version = sealed.meta.version,
            alg = sealed.meta.alg,
            epoch = sealed.meta.epoch,
            attachment = sealed.meta,
        )
        val dto = message("r1", "u_a", "alice", "", enc)

        val decrypted = bob.decryptMessage("r1", dto)
        assertEquals(MessageEncryption.Encrypted, decrypted.state)
        assertEquals("", decrypted.text)
    }

    // -- room key vault -------------------------------------------------------

    @Test
    fun roomKeyVaultFormatRoundTrips() {
        val first = com.aegis.chat.crypto.RoomKey.generate(1)
        val second = com.aegis.chat.crypto.RoomKey.generate(2)
        val encoded = RoomKeyVault.encode(
            linkedMapOf(2 to second.serializedKeysetBytes(), 1 to first.serializedKeysetBytes()),
        )
        val decoded = RoomKeyVault.decode(encoded)

        assertEquals(setOf(1, 2), decoded.keys)
        val ciphertext = first.encryptText("vault")
        val restored = com.aegis.chat.crypto.RoomKey.fromSerializedKeysetBytes(1, decoded.getValue(1))
        assertEquals("vault", restored.decryptText(ciphertext))
    }

    private companion object {
        const val BASE_URL = "http://127.0.0.1:18080"
    }
}
