package com.aegis.desktop.e2ee

import com.aegis.desktop.crypto.CryptoCodec
import com.aegis.desktop.crypto.EpochManager
import com.aegis.desktop.crypto.IdentityKeys
import com.aegis.desktop.crypto.KeyExchange
import com.aegis.desktop.crypto.RoomKey
import com.aegis.desktop.crypto.UnknownEpochException
import com.aegis.desktop.net.ApiClient
import com.aegis.desktop.net.MessageDto
import com.aegis.desktop.net.MessageEnc
import com.aegis.desktop.net.RoomDto
import com.aegis.desktop.net.RoomMember

/** How the E2EE layer resolved one incoming message. */
enum class MessageEncryption {
    /** No `enc` metadata: sent before E2EE was enabled. */
    LegacyPlaintext,

    /** Decrypted successfully with the room key of its epoch. */
    Encrypted,

    /** `enc` present but the epoch key is not loaded yet. */
    NeedsKeys,

    /** Unsupported metadata, or the AEAD tag did not verify. */
    Failed,
}

data class DecryptedMessage(val text: String, val state: MessageEncryption)

/** Ciphertext plus the `{v,alg,epoch}` metadata the server stores verbatim. */
data class EncryptedText(val wire: String, val version: Int, val alg: String, val epoch: Int) {
    fun toEnc(): MessageEnc = MessageEnc(version = version, alg = alg, epoch = epoch)
}

enum class RoomEncryption { Active, Unavailable }

/**
 * Per-account E2EE orchestration — the desktop port of
 * `android/.../e2ee/E2eeAccount.kt`, using the same crypto core and the same
 * server contract (`GET/PUT /rooms/:id/keys`, `GET /users/:nickname/publicKey`).
 *
 * A room key is an AES-256-GCM Tink keyset identified by an epoch. The identity
 * key pair (X25519 HPKE) wraps that keyset per member; the server only stores
 * the opaque blobs. Neither side ever sends a secret key to the server.
 */
class E2eeAccount(
    private val api: ApiClient,
    private val baseUrl: String,
    val selfUserId: String,
) {
    private val lock = Any()
    private val managers = LinkedHashMap<String, EpochManager>()
    private var identity: IdentityKeys? = E2eeStore.loadIdentity(baseUrl, selfUserId)

    /** This device's identity, or null when the account never registered one. */
    fun identityOrNull(): IdentityKeys? = synchronized(lock) { identity }

    /** Generates + persists the identity if this device has none. */
    fun createIdentityIfMissing(): IdentityKeys = synchronized(lock) {
        identity ?: IdentityKeys.generate().also {
            E2eeStore.saveIdentity(baseUrl, selfUserId, it)
            identity = it
        }
    }

    /** One-line status for the settings screen. */
    fun encryptionStatusLabel(): String = when {
        identity == null -> "未启用：本设备还没有身份密钥"
        else -> "已启用：X25519 HPKE 包裹房间密钥 + AES-256-GCM 消息加密"
    }

    fun knownEpochs(roomId: String): List<Int> = managerFor(roomId)?.knownEpochs().orEmpty()

    fun hasKey(roomId: String, epoch: Int): Boolean = managerFor(roomId)?.keyFor(epoch) != null

    fun roomEncryption(roomId: String): RoomEncryption =
        if (managerFor(roomId) != null) RoomEncryption.Active else RoomEncryption.Unavailable

    fun canEncrypt(roomId: String): Boolean = managerFor(roomId) != null

    /** Seals [plaintext] for the current epoch of [roomId], or null without a key. */
    fun encryptText(roomId: String, plaintext: String): EncryptedText? {
        val manager = managerFor(roomId) ?: return null
        val wire = manager.encryptText(plaintext)
        val payload = CryptoCodec.decode(wire)
        return EncryptedText(wire, payload.version, payload.alg, payload.epoch)
    }

    /**
     * Resolves one server message to display text plus encryption state.
     * Fetches the room key once when the payload's epoch is still unknown.
     */
    suspend fun decryptMessage(room: RoomDto, dto: MessageDto): DecryptedMessage {
        // No `enc` metadata: the message predates E2EE, show it as plaintext.
        if (dto.enc == null) return DecryptedMessage(dto.text, MessageEncryption.LegacyPlaintext)
        if (dto.text.isBlank()) return DecryptedMessage("", MessageEncryption.LegacyPlaintext)
        val payload = runCatching { CryptoCodec.decode(dto.text) }.getOrNull()
            ?: return DecryptedMessage("", MessageEncryption.Failed)
        val first = runCatching { decryptPayload(room.id, dto.text) }
        first.getOrNull()?.let { return DecryptedMessage(it, MessageEncryption.Encrypted) }
        val failure = first.exceptionOrNull()
        if (failure is UnknownEpochException || managerFor(room.id) == null) {
            // History from before this device joined: pull the wrapped keys once.
            ensureRoom(room)
            val retry = runCatching { decryptPayload(room.id, dto.text) }
            retry.getOrNull()?.let { return DecryptedMessage(it, MessageEncryption.Encrypted) }
            val retryFailure = retry.exceptionOrNull()
            return DecryptedMessage(
                "",
                if (retryFailure is UnknownEpochException) MessageEncryption.NeedsKeys else MessageEncryption.Failed,
            )
        }
        return DecryptedMessage(
            "",
            if (failure is UnknownEpochException) MessageEncryption.NeedsKeys else MessageEncryption.Failed,
        )
    }

    private fun decryptPayload(roomId: String, wire: String): String {
        val manager = managerFor(roomId) ?: throw UnknownEpochException(CryptoCodec.decode(wire).epoch)
        return manager.decryptText(wire)
    }

    /**
     * Loads this account's wrapped room keys and keeps the epoch history.
     *
     * A member who has no envelope yet waits for the creator's backfill; the
     * creator mints the next epoch and publishes it for every member.
     */
    suspend fun ensureRoom(room: RoomDto): RoomEncryption {
        // Without a local identity there is nothing to unwrap envelopes with:
        // the account was created on another device (its keyset is not here).
        val me = identity ?: return RoomEncryption.Unavailable
        loadPersisted(room.id)?.let { return RoomEncryption.Active }

        val bundle = runCatching { api.roomKeys(room.id) }.getOrNull()
        var manager: EpochManager? = null
        if (bundle != null) {
            for (epoch in bundle.epochsFor(selfUserId)) {
                val blob = bundle.ownBlob(selfUserId, epoch) ?: continue
                val key = runCatching { KeyExchange.unwrapRoomKeyBase64(blob, me, epoch) }.getOrNull() ?: continue
                manager = (manager ?: EpochManager.fromKeys(mapOf(key.epoch to key), key.epoch)).also { it.addKey(key) }
            }
        }
        manager?.let {
            remember(room.id, it)
            persist(room.id, it)
            return RoomEncryption.Active
        }

        // No envelope for us. Only the room creator can mint a new epoch.
        if (!isCreator(room)) return RoomEncryption.Unavailable
        val nextEpoch = ((bundle?.epoch ?: 0).coerceAtLeast(0)) + 1
        val minted = runCatching { mintAndPublish(room, nextEpoch) }.getOrNull() ?: return RoomEncryption.Unavailable
        val fresh = EpochManager.fromKeys(mapOf(minted.epoch to minted), minted.epoch)
        remember(room.id, fresh)
        persist(room.id, fresh)
        return RoomEncryption.Active
    }

    /** Mints [epoch]'s key, wraps it for every member with a public key, publishes it. */
    private suspend fun mintAndPublish(room: RoomDto, epoch: Int): RoomKey {
        val key = RoomKey.generate(epoch)
        val wrapped = linkedMapOf<String, String>()
        val members: List<RoomMember> = runCatching { api.roomMembers(room.id) }.getOrDefault(room.members)
        for (member in members) {
            val nickname = member.nickname.takeIf { it.isNotBlank() } ?: continue
            val publicKey = runCatching { api.userPublicKey(nickname) }.getOrNull() ?: continue
            if (publicKey.isBlank()) continue
            runCatching { KeyExchange.wrapRoomKeyBase64(key, publicKey) }
                .onSuccess { wrapped[member.id] = it }
        }
        if (wrapped.isEmpty()) throw IllegalStateException("no member has an E2EE public key yet")
        api.putRoomKeys(room.id, epoch, wrapped)
        return key
    }

    fun forgetRoom(roomId: String) {
        synchronized(lock) { managers.remove(roomId) }
    }

    // -- internals ------------------------------------------------------------

    private fun managerFor(roomId: String): EpochManager? = synchronized(lock) {
        managers[roomId] ?: loadPersisted(roomId)?.also { managers[roomId] = it }
    }

    private fun loadPersisted(roomId: String): EpochManager? =
        E2eeStore.loadRoomKeys(baseUrl, selfUserId, roomId)

    private fun remember(roomId: String, manager: EpochManager) {
        synchronized(lock) { managers[roomId] = manager }
    }

    private fun persist(roomId: String, manager: EpochManager) {
        runCatching { E2eeStore.saveRoomKeys(baseUrl, selfUserId, roomId, manager) }
    }

    private fun isCreator(room: RoomDto): Boolean =
        room.creatorId == selfUserId || room.viewerRole == RoomMember.ROLE_CREATOR

    companion object {
        /** Shown when ciphertext/metadata cannot be authenticated. */
        const val TEXT_BROKEN = "无法解密此消息"

        /** Shown while the epoch key is still being fetched. */
        const val TEXT_NEEDS_KEYS = "等待房间密钥…"

        /** Label for a successful decrypt failure fallback in the timeline. */
        fun failureText(state: MessageEncryption): String? = when (state) {
            MessageEncryption.Failed -> TEXT_BROKEN
            MessageEncryption.NeedsKeys -> TEXT_NEEDS_KEYS
            else -> null
        }
    }
}
