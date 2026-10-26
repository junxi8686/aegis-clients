package com.aegis.chat.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests for the E2EE core. No Robolectric, no Android `Context`: the
 * whole package is plain Kotlin + Tink, so these run on the JVM unit-test
 * classpath (which is why the engine must never require an Application).
 *
 * Covers: base64 canonicality, identity key generation/serialization round
 * trips, HPKE room-key distribution between two devices, wrong-key/wrong-member
 * rejection, AES-GCM text round trips (incl. unicode), epoch rotation and
 * history, payload codec strictness and metadata tampering.
 */
class CryptoCoreTest {

    // -- base64 ---------------------------------------------------------------

    @Test
    fun base64MatchesJdkImplementationForEveryRemainder() {
        for (size in 0..40) {
            val bytes = ByteArray(size) { index -> (index * 37 + 11).toByte() }
            val encoded = Base64Codec.encode(bytes)
            assertEquals(java.util.Base64.getEncoder().encodeToString(bytes), encoded)
            assertArrayEquals(bytes, Base64Codec.decode(encoded))
        }
    }

    @Test
    fun base64RejectsInvalidInput() {
        assertThrows(MalformedPayloadException::class.java) { Base64Codec.decode("abc") }
        assertThrows(MalformedPayloadException::class.java) { Base64Codec.decode("!!!!") }
        assertThrows(MalformedPayloadException::class.java) { Base64Codec.decode("ab=c") }
        assertThrows(MalformedPayloadException::class.java) { Base64Codec.decode("a===") }
    }

    // -- identity keys --------------------------------------------------------

    @Test
    fun identityExportAndImportRoundTrip() {
        val alice = IdentityKeys.generate()
        val restored = IdentityKeys.fromSerializedKeysetBase64(alice.serializedKeysetBase64)

        assertEquals(alice.publicKeyBase64, restored.publicKeyBase64)
        assertEquals(alice.keyId, restored.keyId)
        assertArrayEquals(alice.publicKeyBytes(), restored.publicKeyBytes())
    }

    @Test
    fun twoGeneratedIdentitiesDiffer() {
        assertNotEquals(IdentityKeys.generate().publicKeyBase64, IdentityKeys.generate().publicKeyBase64)
    }

    @Test
    fun invalidKeyMaterialIsRejected() {
        assertThrows(InvalidKeyException::class.java) {
            IdentityKeys.fromSerializedKeysetBytes(ByteArray(0))
        }
        assertThrows(InvalidKeyException::class.java) {
            IdentityKeys.fromSerializedKeysetBytes(byteArrayOf(1, 2, 3, 4))
        }
        assertThrows(InvalidKeyException::class.java) {
            RoomKey.fromSerializedKeysetBytes(1, byteArrayOf(1, 2, 3))
        }
    }

    @Test
    fun privateKeysetCannotBeUsedAsRecipientPublicKey() {
        val alice = IdentityKeys.generate()
        assertThrows(InvalidKeyException::class.java) {
            KeyExchange.wrapRoomKey(RoomKey.generate(1), alice.serializedKeysetBytes())
        }
    }

    // -- room-key distribution ------------------------------------------------

    @Test
    fun roomKeyWrapsForOneMemberAndUnwrapsWithTheirIdentity() {
        val bob = IdentityKeys.generate()
        val roomKey = RoomKey.generate(epoch = 1)

        val wrapped = KeyExchange.wrapRoomKey(roomKey, bob.publicKeyBytes())
        val bobRoomKey = KeyExchange.unwrapRoomKey(wrapped, bob, epoch = 1)

        val payload = EpochManager.create(roomKey).encryptText("hi bob, 你好")
        assertEquals("hi bob, 你好", EpochManager.create(bobRoomKey).decryptText(payload))
    }

    @Test
    fun wrappedKeyIsBoundToItsEpoch() {
        val bob = IdentityKeys.generate()
        val wrapped = KeyExchange.wrapRoomKey(RoomKey.generate(1), bob.publicKeyBytes())

        assertTrue(wrapped.isNotEmpty())
        // Replaying the same blob under another epoch must fail authentication.
        assertThrows(DecryptionFailedException::class.java) {
            KeyExchange.unwrapRoomKey(wrapped, bob, epoch = 2)
        }
    }

    @Test
    fun wrongMemberCannotUnwrapRoomKey() {
        val bob = IdentityKeys.generate()
        val mallory = IdentityKeys.generate()
        val wrapped = KeyExchange.wrapRoomKey(RoomKey.generate(1), bob.publicKeyBytes())

        assertThrows(DecryptionFailedException::class.java) {
            KeyExchange.unwrapRoomKey(wrapped, mallory, epoch = 1)
        }
    }

    @Test
    fun base64KeyExchangeCoversAllMembers() {
        val roomKey = RoomKey.generate(1)
        val payload = EpochManager.create(roomKey).encryptText("group hello")
        val bob = IdentityKeys.generate()
        val carol = IdentityKeys.generate()

        val blobs = KeyExchange.wrapForRecipientsBase64(
            roomKey,
            mapOf("bob" to bob.publicKeyBase64, "carol" to carol.publicKeyBase64),
        )

        assertEquals(setOf("bob", "carol"), blobs.keys)
        for ((member, identity) in mapOf("bob" to bob, "carol" to carol)) {
            val opened = KeyExchange.unwrapRoomKeyBase64(blobs.getValue(member), identity, epoch = 1)
            assertEquals("group hello", EpochManager.create(opened).decryptText(payload))
        }
    }

    // -- room keys and text sealing ------------------------------------------

    @Test
    fun roomKeySerializationRoundTrips() {
        val key = RoomKey.generate(2)
        val associatedData = "room-ctx".toByteArray(Charsets.UTF_8)
        val ciphertext = key.encryptText("persist me", associatedData)

        val restored = RoomKey.fromSerializedKeysetBase64(2, key.serializedKeysetBase64)

        assertEquals("persist me", restored.decryptText(ciphertext, associatedData))
        assertEquals(key.keyId, restored.keyId)
    }

    @Test
    fun roomKeysRejectInvalidEpoch() {
        assertThrows(CryptoException::class.java) { RoomKey.generate(0) }
        assertThrows(CryptoException::class.java) { RoomKey.fromSerializedKeysetBytes(-1, ByteArray(1)) }
    }

    @Test
    fun wrongRoomKeyCannotDecrypt() {
        val keyA = RoomKey.generate(1)
        val keyB = RoomKey.generate(1)
        val ciphertext = keyA.encryptText("secret")

        assertThrows(DecryptionFailedException::class.java) { keyB.decryptText(ciphertext) }
    }

    @Test
    fun tamperedCiphertextIsRejected() {
        val key = RoomKey.generate(1)
        val raw = Base64Codec.decode(key.encryptText("secret"))
        raw[raw.size / 2] = (raw[raw.size / 2].toInt() xor 0x01).toByte()

        assertThrows(DecryptionFailedException::class.java) {
            key.decryptText(Base64Codec.encode(raw))
        }
    }

    @Test
    fun mismatchedAssociatedDataIsRejected() {
        val key = RoomKey.generate(1)
        val ciphertext = key.encryptText("secret", "room-a".toByteArray(Charsets.UTF_8))

        assertThrows(DecryptionFailedException::class.java) {
            key.decryptText(ciphertext, "room-b".toByteArray(Charsets.UTF_8))
        }
    }

    // -- epochs ---------------------------------------------------------------

    @Test
    fun epochRotationKeepsOldMessagesReadable() {
        val manager = EpochManager.create(RoomKey.generate(1))
        val oldPayload = manager.encryptText("first epoch")

        manager.rotate()

        assertEquals(2, manager.currentEpoch)
        assertEquals(listOf(1, 2), manager.knownEpochs())
        assertEquals("first epoch", manager.decryptText(oldPayload))

        val newPayload = manager.encryptText("second epoch")
        assertEquals(2, CryptoCodec.decode(newPayload).epoch)
        assertEquals("second epoch", manager.decryptText(newPayload))
        assertNotEquals(oldPayload, newPayload)
    }

    @Test
    fun oldEpochKeyCannotOpenNewEpochCiphertext() {
        val epochOneKey = RoomKey.generate(1)
        val epochTwoManager = EpochManager.create(RoomKey.generate(2))
        val payload = epochTwoManager.encryptText("new secret")

        // A device that only knows epoch 1 cannot even pick a key...
        assertThrows(UnknownEpochException::class.java) {
            EpochManager.create(epochOneKey).decryptText(payload)
        }
        // ...and the raw epoch-1 key cannot silently open it either.
        val decoded = CryptoCodec.decode(payload)
        val epochOneAssociatedData = CryptoCodec.associatedData(1, epochOneKey.alg, 1)
        assertThrows(DecryptionFailedException::class.java) {
            epochOneKey.decryptText(decoded.ciphertextBase64, epochOneAssociatedData)
        }
    }

    @Test
    fun tamperedPayloadMetadataIsRejected() {
        val manager = EpochManager.create(RoomKey.generate(1))
        val payload = manager.encryptText("bound to epoch 1")
        manager.rotate() // epoch 2 exists, so only the AEAD binding can reject the relabel

        val tampered = CryptoCodec.encode(CryptoCodec.decode(payload).copy(epoch = 2))

        assertThrows(DecryptionFailedException::class.java) { manager.decryptText(tampered) }
    }

    @Test
    fun unsupportedAlgorithmMetadataIsRejected() {
        val manager = EpochManager.create(RoomKey.generate(1))
        val payload = manager.encryptText("x")
        val tampered = CryptoCodec.encode(CryptoCodec.decode(payload).copy(alg = "AES128_GCM"))

        assertThrows(CryptoException::class.java) { manager.decryptText(tampered) }
    }

    @Test
    fun joiningLateCanAdoptANewerEpoch() {
        val manager = EpochManager.create(RoomKey.generate(1))
        manager.addKey(RoomKey.generate(3))

        assertEquals(3, manager.currentEpoch)
        assertEquals(3, CryptoCodec.decode(manager.encryptText("now on epoch 3")).epoch)
    }

    @Test
    fun keysSurviveExportAndRestore() {
        val manager = EpochManager.create(RoomKey.generate(1))
        val oldPayload = manager.encryptText("old")
        manager.rotate()
        val newPayload = manager.encryptText("new")

        val restored = EpochManager.fromSerializedKeysBase64(manager.exportKeysBase64())

        assertEquals(manager.currentEpoch, restored.currentEpoch)
        assertEquals("old", restored.decryptText(oldPayload))
        assertEquals("new", restored.decryptText(newPayload))
    }

    @Test
    fun extraAssociatedDataMustMatch() {
        val manager = EpochManager.create(RoomKey.generate(1))
        val payload = manager.encryptText("room bound", "room-42".toByteArray(Charsets.UTF_8))

        assertEquals("room bound", manager.decryptText(payload, "room-42".toByteArray(Charsets.UTF_8)))
        assertThrows(DecryptionFailedException::class.java) {
            manager.decryptText(payload, "room-43".toByteArray(Charsets.UTF_8))
        }
    }

    // -- payload codec --------------------------------------------------------

    @Test
    fun payloadCodecRoundTrips() {
        val payload = EncryptedPayload(CryptoEngine.VERSION, CryptoEngine.ALG_AES256_GCM, 7, "aGVsbG8=")
        val text = CryptoCodec.encode(payload)

        assertEquals("""{"v":1,"alg":"AES256_GCM","epoch":7,"ct":"aGVsbG8="}""", text)
        assertEquals(payload, CryptoCodec.decode(text))
    }

    @Test
    fun payloadCodecRejectsMalformedInput() {
        // Only genuinely invalid payloads belong in this list. Unknown *extra*
        // fields are tolerated by design for forward compatibility (they are
        // covered by payloadCodecToleratesUnknownFutureFieldsAndWhitespace), so
        // a payload like {"...","x":{}} must NOT be asserted as malformed here.
        val malformed = listOf(
            "",
            "not a payload",
            "[]",
            "{}",
            "{v:1,\"alg\":\"AES256_GCM\",\"epoch\":1,\"ct\":\"AAAA\"}",
            """{"v":1,"alg":"AES256_GCM","epoch":1}""",
            """{"v":1,"alg":"","epoch":1,"ct":"AAAA"}""",
            """{"v":1,"alg":"AES256_GCM","epoch":"one","ct":"AAAA"}""",
            """{"v":1,"alg":"AES256_GCM","epoch":-1,"ct":"AAAA"}""",
            """{"v":99,"alg":"AES256_GCM","epoch":1,"ct":"AAAA"}""",
            """{"v":1,"alg":"AES256_GCM","epoch":1,"ct":"AAAAA"}""",
            """{"v":1,"alg":"AES256_GCM","epoch":1,"ct":"%%%"}""",
            """{"v":1,"alg":"bad tag","epoch":1,"ct":"AAAA"}""",
            """{"v":1,"alg":"AES256_GCM","epoch":1,"ct":"AAAA","ct":"BBBB"}""",
            """{"v":1,"alg":"AES256_GCM","epoch":1,"ct":"AAAA"}trailing""",
            "{\"v\":1,\"alg\":\"AES256_GCM\",\"epoch\":1,\"ct\":\"AAAA\"",
        )
        malformed.forEach { text ->
            assertThrows("expected rejection for: $text", MalformedPayloadException::class.java) {
                CryptoCodec.decode(text)
            }
        }
    }

    @Test
    fun payloadCodecToleratesUnknownFutureFieldsAndWhitespace() {
        val text = """{ "v" : 1 , "alg" : "AES256_GCM" , "epoch" : 1 , "ct" : "AAAA" , "x" : 2 }"""
        assertEquals(1, CryptoCodec.decode(text).epoch)
    }

    // -- text round trips -----------------------------------------------------

    @Test
    fun unicodeAndEmptyTextRoundTrip() {
        val manager = EpochManager.create(RoomKey.generate(1))
        val text = "你好，世界！🔐 café — مرحبا"

        assertEquals(text, manager.decryptText(manager.encryptText(text)))
        assertEquals("", manager.decryptText(manager.encryptText("")))
    }
}
