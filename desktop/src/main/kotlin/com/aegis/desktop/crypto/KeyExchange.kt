package com.aegis.desktop.crypto

import com.google.crypto.tink.HybridEncrypt
import com.google.crypto.tink.TinkProtoKeysetFormat
import java.security.GeneralSecurityException

/**
 * Distributes room keys to room members with HPKE.
 *
 * Each member's device has an [IdentityKeys] key pair. The sender seals the
 * serialized [RoomKey] (the secret AES-256-GCM keyset) with the recipient's
 * public key, producing one small opaque blob per member; the server only ever
 * stores/relays those blobs. A member opens its blob with its own private key.
 *
 * The epoch is authenticated as associated data (`chatui-e2ee-hybrid-v1|epoch=N`)
 * so a blob cannot be replayed under a different epoch number.
 */
object KeyExchange {

    private const val WRAP_CONTEXT = "chatui-e2ee-hybrid-v1"

    /** Binds a wrapped-room-key envelope to its epoch. */
    private fun wrapAssociatedData(epoch: Int): ByteArray =
        "$WRAP_CONTEXT|epoch=$epoch".toByteArray(Charsets.UTF_8)

    /**
     * Wraps [roomKey] for the device whose public keyset is [recipientPublicKeyset]
     * (as exported by [IdentityKeys.publicKeyBytes]).
     */
    fun wrapRoomKey(roomKey: RoomKey, recipientPublicKeyset: ByteArray): ByteArray {
        CryptoEngine.ensureRegistered()
        val encrypt = try {
            TinkProtoKeysetFormat.parseKeysetWithoutSecret(recipientPublicKeyset)
                .getPrimitive(HybridEncrypt::class.java)
        } catch (e: GeneralSecurityException) {
            throw InvalidKeyException("invalid recipient public key", e)
        }
        return try {
            encrypt.encrypt(roomKey.serializedKeysetBytes(), wrapAssociatedData(roomKey.epoch))
        } catch (e: GeneralSecurityException) {
            throw CryptoException("failed to wrap the room key", e)
        }
    }

    /**
     * Opens a blob produced by [wrapRoomKey] with this device's identity key.
     *
     * [epoch] must be the epoch the blob was created for (the server stores it
     * next to the blob); a mismatch fails authentication.
     *
     * @throws DecryptionFailedException when the blob was wrapped for another
     *   device or another epoch.
     */
    fun unwrapRoomKey(wrapped: ByteArray, identity: IdentityKeys, epoch: Int): RoomKey {
        CryptoEngine.ensureRegistered()
        val serialized = try {
            identity.decryptPrimitive().decrypt(wrapped, wrapAssociatedData(epoch))
        } catch (e: GeneralSecurityException) {
            throw DecryptionFailedException("failed to unwrap the room key for epoch $epoch", e)
        }
        return RoomKey.fromSerializedKeysetBytes(epoch, serialized)
    }

    /** [wrapRoomKey] for a base64 public key, returning base64 (JSON-friendly). */
    fun wrapRoomKeyBase64(roomKey: RoomKey, recipientPublicKeyBase64: String): String =
        Base64Codec.encode(wrapRoomKey(roomKey, Base64Codec.decode(recipientPublicKeyBase64)))

    /** [unwrapRoomKey] for base64 inputs/outputs. */
    fun unwrapRoomKeyBase64(wrappedBase64: String, identity: IdentityKeys, epoch: Int): RoomKey =
        unwrapRoomKey(Base64Codec.decode(wrappedBase64), identity, epoch)

    /**
     * Wraps one room key for many members, keyed by member/device id, e.g.
     * `mapOf("u_bob" to bob.publicKeyBytes())`. Map iteration order is kept.
     */
    fun wrapForRecipients(roomKey: RoomKey, recipients: Map<String, ByteArray>): Map<String, ByteArray> =
        recipients.mapValues { (_, publicKey) -> wrapRoomKey(roomKey, publicKey) }

    /** [wrapForRecipients] with base64 keys and blobs, ready for the HTTP layer. */
    fun wrapForRecipientsBase64(roomKey: RoomKey, recipients: Map<String, String>): Map<String, String> =
        recipients.mapValues { (_, publicKeyBase64) -> wrapRoomKeyBase64(roomKey, publicKeyBase64) }
}
