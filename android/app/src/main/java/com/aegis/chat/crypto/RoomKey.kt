package com.aegis.chat.crypto

import com.google.crypto.tink.Aead
import com.google.crypto.tink.InsecureSecretKeyAccess
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.TinkProtoKeysetFormat
import com.google.crypto.tink.aead.PredefinedAeadParameters
import java.security.GeneralSecurityException

/**
 * The symmetric key that seals one room's messages for one epoch.
 *
 * It is a Tink AEAD keyset (AES-256-GCM, random 96-bit nonce + 128-bit tag per
 * message) whose serialized bytes are what [KeyExchange] wraps for each member.
 * A key is bound to an [epoch]: membership changes mint a new key with a new
 * epoch, but old keys stay readable (see [EpochManager]).
 *
 * Every text payload is sealed with an *associated data* value. The E2EE layer
 * binds the payload metadata (`v`, `alg`, `epoch`, see [CryptoCodec]) so an
 * attacker cannot relabel a ciphertext as belonging to another epoch, and
 * callers may append their own context (e.g. a room id) via `associatedData`.
 */
class RoomKey private constructor(
    val epoch: Int,
    private val handle: KeysetHandle,
) {

    /** Wire algorithm tag for messages sealed by this key. */
    val alg: String get() = CryptoEngine.ALG_AES256_GCM

    /** Tink key id of the primary key. */
    val keyId: Int get() = handle.keysetInfo.primaryKeyId

    /**
     * Secret keyset bytes — what gets HPKE-wrapped for a member and what
     * [EpochManager.exportKeys] persists. Never ship this unencrypted.
     */
    fun serializedKeysetBytes(): ByteArray {
        CryptoEngine.ensureRegistered()
        return try {
            TinkProtoKeysetFormat.serializeKeyset(handle, InsecureSecretKeyAccess.get())
        } catch (e: GeneralSecurityException) {
            throw CryptoException("failed to serialize the room key", e)
        }
    }

    /** Secret keyset as standard base64. */
    val serializedKeysetBase64: String get() = Base64Codec.encode(serializedKeysetBytes())

    /**
     * Seals [plaintext] as UTF-8 and returns standard base64 ciphertext.
     *
     * @param associatedData authenticated but not stored; must be supplied again
     *   when decrypting. Defaults to empty for standalone use — [EpochManager]
     *   always passes the payload metadata.
     */
    fun encryptText(plaintext: String, associatedData: ByteArray = ByteArray(0)): String =
        Base64Codec.encode(encryptBytes(plaintext.toByteArray(Charsets.UTF_8), associatedData))

    /**
     * Opens base64 ciphertext produced by [encryptText].
     *
     * @throws DecryptionFailedException on a wrong key, tampered ciphertext or
     *   mismatched associated data.
     */
    fun decryptText(ciphertextBase64: String, associatedData: ByteArray = ByteArray(0)): String {
        val plaintext = decryptBytes(Base64Codec.decode(ciphertextBase64), associatedData)
        return String(plaintext, Charsets.UTF_8)
    }

    /** Binary-friendly variant of [encryptText] for future attachments. */
    fun encryptBytes(plaintext: ByteArray, associatedData: ByteArray = ByteArray(0)): ByteArray {
        CryptoEngine.ensureRegistered()
        return try {
            aead.encrypt(plaintext, associatedData)
        } catch (e: GeneralSecurityException) {
            throw CryptoException("failed to encrypt with the room key", e)
        }
    }

    /** Binary-friendly variant of [decryptText]. */
    fun decryptBytes(ciphertext: ByteArray, associatedData: ByteArray = ByteArray(0)): ByteArray {
        CryptoEngine.ensureRegistered()
        return try {
            aead.decrypt(ciphertext, associatedData)
        } catch (e: GeneralSecurityException) {
            throw DecryptionFailedException(
                "failed to decrypt with the room key (wrong key, wrong epoch or tampered payload)",
                e,
            )
        }
    }

    private val aead: Aead by lazy {
        try {
            handle.getPrimitive(Aead::class.java)
        } catch (e: GeneralSecurityException) {
            throw InvalidKeyException("room keyset is not a usable AEAD key", e)
        }
    }

    companion object {

        /** AEAD key size in bits, exposed for documentation/tests. */
        const val KEY_SIZE_BITS: Int = 256

        /** Generates a fresh AES-256-GCM key for [epoch]. */
        fun generate(epoch: Int): RoomKey {
            requireEpoch(epoch)
            CryptoEngine.ensureRegistered()
            val handle = try {
                KeysetHandle.generateNew(PredefinedAeadParameters.AES256_GCM)
            } catch (e: GeneralSecurityException) {
                throw CryptoException("failed to generate the room key", e)
            }
            return RoomKey(epoch, handle)
        }

        /** Restores a room key from its serialized keyset bytes. */
        fun fromSerializedKeysetBytes(epoch: Int, bytes: ByteArray): RoomKey {
            requireEpoch(epoch)
            CryptoEngine.ensureRegistered()
            val handle = try {
                TinkProtoKeysetFormat.parseKeyset(bytes, InsecureSecretKeyAccess.get())
            } catch (e: GeneralSecurityException) {
                throw InvalidKeyException("invalid room key for epoch $epoch", e)
            }
            try {
                handle.getPrimitive(Aead::class.java)
            } catch (e: GeneralSecurityException) {
                throw InvalidKeyException("room key for epoch $epoch is not an AEAD key", e)
            }
            return RoomKey(epoch, handle)
        }

        /** Restores a room key from [serializedKeysetBase64]. */
        fun fromSerializedKeysetBase64(epoch: Int, text: String): RoomKey =
            fromSerializedKeysetBytes(epoch, Base64Codec.decode(text))

        private fun requireEpoch(epoch: Int) {
            // Shared arithmetic (`shared/.../crypto/Epochs.kt`): the rule and its
            // message live there now, so the desktop client can stop re-deriving
            // them from scratch. Same exception, same text.
            Epochs.validate(epoch)
        }
    }
}
