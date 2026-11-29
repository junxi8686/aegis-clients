package com.aegis.desktop.crypto

import com.google.crypto.tink.HybridDecrypt
import com.google.crypto.tink.HybridEncrypt
import com.google.crypto.tink.InsecureSecretKeyAccess
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.TinkProtoKeysetFormat
import com.google.crypto.tink.hybrid.HpkeParameters
import java.security.GeneralSecurityException

/**
 * The device's long-term E2EE identity: an X25519 HPKE key pair stored as a
 * Tink keyset.
 *
 * The pair is used to *wrap room keys* for this device (one HPKE-sealed blob
 * per member, see [KeyExchange]); message bodies are AES-GCM sealed with the
 * room key, so one device pair serves every room.
 *
 * The class never touches Android APIs, and never writes to disk itself:
 * - [serializedKeysetBytes] / [serializedKeysetBase64] is the secret blob the
 *   app has to persist (preferably via `EncryptedSharedPreferences`).
 * - [publicKeyBytes] / [publicKeyBase64] is the public keyset that goes to the
 *   server's device directory so peers can wrap room keys for this device.
 *
 * The public export is itself a Tink keyset (not a bare 32-byte X25519 point),
 * which keeps key IDs/prefixes intact and lets peers call
 * `HybridEncrypt` directly after `TinkProtoKeysetFormat.parseKeysetWithoutSecret`.
 */
class IdentityKeys private constructor(
    private val handle: KeysetHandle,
    private val publicKeysetBytes: ByteArray,
) {

    /** Tink key id of the primary key (stable across serialization). */
    val keyId: Int get() = handle.keysetInfo.primaryKeyId

    /** Public keyset bytes; a defensive copy that is safe to ship to the server. */
    fun publicKeyBytes(): ByteArray = publicKeysetBytes.copyOf()

    /** Public keyset as standard base64 (what the API/JSON layer transports). */
    val publicKeyBase64: String get() = Base64Codec.encode(publicKeysetBytes)

    /**
     * Secret keyset bytes. Persist under OS/Android-Keystore-backed storage;
     * never send this to the server or log it.
     */
    fun serializedKeysetBytes(): ByteArray {
        CryptoEngine.ensureRegistered()
        return try {
            TinkProtoKeysetFormat.serializeKeyset(handle, InsecureSecretKeyAccess.get())
        } catch (e: GeneralSecurityException) {
            throw CryptoException("failed to serialize the identity keyset", e)
        }
    }

    /** Secret keyset as standard base64, for `EncryptedSharedPreferences` style stores. */
    val serializedKeysetBase64: String get() = Base64Codec.encode(serializedKeysetBytes())

    /** Primitive used by [KeyExchange] to open room-key envelopes. */
    internal fun decryptPrimitive(): HybridDecrypt = decrypt

    private val decrypt: HybridDecrypt by lazy {
        try {
            handle.getPrimitive(HybridDecrypt::class.java)
        } catch (e: GeneralSecurityException) {
            throw InvalidKeyException("identity keyset is not a usable hybrid key", e)
        }
    }

    companion object {

        /**
         * Generates a fresh identity on the device.
         *
         * HPKE `DHKEM_X25519_HKDF_SHA256` + `HKDF_SHA256` + `AES_256_GCM` with
         * the `TINK` variant (the keyset id is bound into the ciphertext, so a
         * wrapped key can only be opened by the matching private key).
         */
        fun generate(): IdentityKeys {
            CryptoEngine.ensureRegistered()
            val parameters = HpkeParameters.builder()
                .setKemId(HpkeParameters.KemId.DHKEM_X25519_HKDF_SHA256)
                .setKdfId(HpkeParameters.KdfId.HKDF_SHA256)
                .setAeadId(HpkeParameters.AeadId.AES_256_GCM)
                .setVariant(HpkeParameters.Variant.TINK)
                .build()
            val handle = try {
                KeysetHandle.generateNew(parameters)
            } catch (e: GeneralSecurityException) {
                throw CryptoException("failed to generate the identity key pair", e)
            }
            return fromHandle(handle)
        }

        /** Restores an identity from [serializedKeysetBytes]. */
        fun fromSerializedKeysetBytes(bytes: ByteArray): IdentityKeys {
            CryptoEngine.ensureRegistered()
            val handle = try {
                TinkProtoKeysetFormat.parseKeyset(bytes, InsecureSecretKeyAccess.get())
            } catch (e: GeneralSecurityException) {
                throw InvalidKeyException("invalid identity keyset", e)
            }
            return fromHandle(handle)
        }

        /** Restores an identity from [serializedKeysetBase64]. */
        fun fromSerializedKeysetBase64(text: String): IdentityKeys =
            fromSerializedKeysetBytes(Base64Codec.decode(text))

        private fun fromHandle(handle: KeysetHandle): IdentityKeys {
            // Validates the keyset really is a hybrid key pair that can decrypt;
            // a public-only keyset or an unrelated key type must be rejected here
            // rather than at the first inbound message.
            try {
                handle.getPrimitive(HybridDecrypt::class.java)
            } catch (e: GeneralSecurityException) {
                throw InvalidKeyException("keyset is not a hybrid private key", e)
            }
            val publicBytes = try {
                TinkProtoKeysetFormat.serializeKeysetWithoutSecret(handle.publicKeysetHandle)
            } catch (e: GeneralSecurityException) {
                throw InvalidKeyException("failed to export the identity public key", e)
            }
            return IdentityKeys(handle, publicBytes)
        }
    }
}
