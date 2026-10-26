package com.aegis.chat.e2ee

import com.aegis.chat.crypto.CryptoCodec
import com.aegis.chat.crypto.CryptoEngine
import com.aegis.chat.crypto.CryptoException
import com.aegis.chat.crypto.EpochManager
import com.aegis.chat.crypto.IdentityKeys
import com.aegis.chat.crypto.KeyExchange
import com.aegis.chat.crypto.RoomKey
import com.aegis.chat.net.AttachmentEnc
import com.aegis.chat.net.MessageDto
import com.aegis.chat.net.RoomDto

/** How the E2EE layer resolved one incoming message. */
enum class MessageEncryption {
    /** No `enc` metadata: sent before E2EE was enabled (shown as "未加密（旧消息）"). */
    LegacyPlaintext,
    /** Decrypted successfully with the room key of its epoch. */
    Encrypted,
    /** `enc` present but the epoch key has not been loaded yet (can be retried). */
    NeedsKeys,
    /** Unsupported metadata or the AEAD tag did not verify. */
    Failed,
}

/** Display text plus how it was obtained. */
data class DecryptedMessage(val text: String, val state: MessageEncryption)

/** Ciphertext plus the `{v,alg,epoch}` metadata the server stores verbatim. */
data class EncryptedText(val wire: String, val version: Int, val alg: String, val epoch: Int)

/** One sealed attachment blob plus the metadata needed to open it. */
data class EncryptedAttachment(val ciphertext: ByteArray, val meta: AttachmentEnc)

/** Opened attachment (bytes + metadata) and how it was obtained. */
data class DecryptedAttachment(
    val bytes: ByteArray?,
    val meta: AttachmentEnc?,
    val state: MessageEncryption,
)

/** Whether a room's messages can be encrypted/decrypted on this device right now. */
enum class RoomEncryption { Active, Unavailable }

/**
 * Per-account E2EE orchestration on top of the pure `crypto` core.
 *
 * Responsibilities:
 *  - own the device identity key pair (generated at registration, persisted via
 *    a [SecretStore] — Android Keystore-backed in production);
 *  - create a fresh `RoomKey(epoch=1)` for rooms this account creates, wrap it
 *    per member with HPKE and publish it via `PUT /rooms/:id/keys`;
 *  - load the caller's own wrapped key for a room, keep the epoch history in
 *    [EpochManager] and persist it (the server only exposes the current epoch);
 *  - encrypt outgoing text and decrypt incoming `{v,alg,epoch}` payloads;
 *  - rotate to a new epoch when the membership snapshot changes.
 *
 * Deliberately Android-free: persistence is behind [SecretStore] and networking
 * behind [E2eeApi], so the whole class is plain-JVM unit-testable.
 */
class E2eeAccount(
    val myUserId: String,
    val myNickname: String,
    private val secrets: SecretStore,
    private val namespace: String,
    private val api: E2eeApi,
) {

    private val lock = Any()
    private val managers = mutableMapOf<String, EpochManager>()
    private val memberSnapshot = mutableMapOf<String, Set<String>>()
    private val publicKeyCache = mutableMapOf<String, String>()
    private var identityLoaded = false
    private var cachedIdentity: IdentityKeys? = null

    /** This device's identity, or null when it never registered one. */
    val identity: IdentityKeys?
        get() = synchronized(lock) {
            if (!identityLoaded) {
                identityLoaded = true
                cachedIdentity = loadIdentity()
            }
            cachedIdentity
        }

    val hasIdentity: Boolean get() = identity != null

    /** Generates and persists the identity if this device has none. */
    fun createIdentityIfMissing(): IdentityKeys {
        synchronized(lock) {
            cachedIdentity?.let { return it }
            if (!identityLoaded) {
                identityLoaded = true
                cachedIdentity = loadIdentity()
            }
            cachedIdentity?.let { return it }
            val generated = IdentityKeys.generate()
            secrets.write(identityKey(namespace), generated.serializedKeysetBase64)
            cachedIdentity = generated
            return generated
        }
    }

    /** One-line status for the settings screen. */
    fun encryptionStatusLabel(keystoreBacked: Boolean = true): String = when {
        !hasIdentity ->
            "未启用：本设备没有此账号的身份密钥（仅能读未加密旧消息）"
        keystoreBacked ->
            "E2EE 已开启 · X25519 HPKE + AES-256-GCM（私钥由 Android Keystore 加密）"
        else ->
            "E2EE 已开启 · X25519 HPKE + AES-256-GCM（私钥仅应用私有存储）"
    }

    /** Whether [roomId] currently has a room key on this device. */
    fun roomEncryption(roomId: String): RoomEncryption =
        if (managerFor(roomId) != null) RoomEncryption.Active else RoomEncryption.Unavailable

    /** True when outgoing text for [roomId] can be sealed. */
    fun canEncrypt(roomId: String): Boolean = managerFor(roomId) != null

    /**
     * Seals [plaintext] with the room's current epoch key.
     * Returns null when this room is not (yet) E2EE-capable on this device, in
     * which case the caller must fall back to plaintext (legacy) sending.
     */
    fun encryptText(roomId: String, plaintext: String): EncryptedText? {
        val manager = managerFor(roomId) ?: return null
        val wire = try {
            manager.encryptText(plaintext)
        } catch (e: CryptoException) {
            return null
        }
        val payload = try {
            CryptoCodec.decode(wire)
        } catch (e: CryptoException) {
            return null
        }
        return EncryptedText(wire, payload.version, payload.alg, payload.epoch)
    }

    /** Resolves one server message to display text + encryption state. */
    fun decryptMessage(roomId: String, dto: MessageDto): DecryptedMessage {
        val enc = dto.enc ?: return DecryptedMessage(dto.text, MessageEncryption.LegacyPlaintext)
        // Attachment-only messages carry no text ciphertext: don't try to open
        // the empty string as a payload (that would show "无法解密此消息").
        if (dto.text.isBlank()) {
            return DecryptedMessage("", MessageEncryption.Encrypted)
        }
        val payload = try {
            CryptoCodec.decode(dto.text)
        } catch (e: CryptoException) {
            return DecryptedMessage(FAILED_TEXT, MessageEncryption.Failed)
        }
        // The metadata the server relays must match what was sealed into the
        // ciphertext, otherwise a relay could relabel an epoch.
        if (payload.version != enc.version || payload.alg != enc.alg || payload.epoch != enc.epoch) {
            return DecryptedMessage(FAILED_TEXT, MessageEncryption.Failed)
        }
        val manager = managerFor(roomId) ?: return DecryptedMessage(PENDING_TEXT, MessageEncryption.NeedsKeys)
        if (manager.keyFor(payload.epoch) == null) {
            return DecryptedMessage(PENDING_TEXT, MessageEncryption.NeedsKeys)
        }
        return try {
            DecryptedMessage(manager.decryptText(dto.text), MessageEncryption.Encrypted)
        } catch (e: CryptoException) {
            DecryptedMessage(FAILED_TEXT, MessageEncryption.Failed)
        }
    }

    /**
     * Seals attachment bytes with the room's *current* epoch key.
     *
     * The file name/MIME/size are authenticated as AEAD associated data (and
     * relayed in the message's `enc.att` metadata), so a relay cannot swap a
     * file's name/size/epoch without breaking decryption. Returns null when the
     * room has no key on this device — callers must refuse to send plaintext
     * photos/files.
     */
    fun encryptAttachment(roomId: String, name: String, mime: String, bytes: ByteArray): EncryptedAttachment? {
        if (bytes.isEmpty()) return null
        val manager = managerFor(roomId) ?: return null
        val key = manager.currentKey
        val meta = AttachmentEnc(
            version = CryptoEngine.VERSION,
            alg = key.alg,
            epoch = key.epoch,
            name = name,
            size = bytes.size.toLong(),
            mime = mime,
        )
        val ciphertext = try {
            key.encryptBytes(bytes, attachmentAad(meta))
        } catch (e: CryptoException) {
            return null
        }
        return EncryptedAttachment(ciphertext, meta)
    }

    /**
     * Opens a downloaded attachment blob for [meta]. Returns
     * [MessageEncryption.NeedsKeys] when this device has no key for the epoch
     * yet (call [syncCurrentEpoch] and retry), [MessageEncryption.Failed] when
     * the metadata/ciphertext was tampered with.
     */
    fun decryptAttachment(roomId: String, ciphertext: ByteArray, meta: AttachmentEnc): DecryptedAttachment {
        val manager = managerFor(roomId) ?: return DecryptedAttachment(null, meta, MessageEncryption.NeedsKeys)
        val key = manager.keyFor(meta.epoch)
            ?: return DecryptedAttachment(null, meta, MessageEncryption.NeedsKeys)
        if (meta.version != CryptoEngine.VERSION || meta.alg != key.alg) {
            return DecryptedAttachment(null, meta, MessageEncryption.Failed)
        }
        return try {
            val plain = key.decryptBytes(ciphertext, attachmentAad(meta))
            DecryptedAttachment(plain, meta, MessageEncryption.Encrypted)
        } catch (e: CryptoException) {
            DecryptedAttachment(null, meta, MessageEncryption.Failed)
        }
    }

    /** AAD binding an attachment blob to its epoch and (cleartext) metadata. */
    private fun attachmentAad(meta: AttachmentEnc): ByteArray =
        ("chatui-e2ee-attachment-v1" +
            "|v=" + meta.version +
            "|alg=" + meta.alg +
            "|epoch=" + meta.epoch +
            "|name=" + meta.name +
            "|size=" + meta.size +
            "|mime=" + meta.mime).toByteArray(Charsets.UTF_8)

    /**
     * Prepares a room for E2EE:
     *  1. restore locally persisted epoch keys;
     *  2. adopt the server's current epoch if this device has a wrapped key;
     *  3. for a brand-new room created by this account, mint epoch 1, wrap it for
     *     every member and publish it;
     *  4. rotate when the member snapshot changed since the last look.
     */
    suspend fun ensureRoom(room: RoomDto): RoomEncryption {
        val keys = identity ?: return RoomEncryption.Unavailable
        var manager = managerFor(room.id) ?: loadPersistedManager(room.id)?.also { remember(room.id, it) }

        val bundle = try {
            api.roomKeys(room.id)
        } catch (e: Exception) {
            null
        }
        if (bundle != null && bundle.epoch >= 1 && manager?.keyFor(bundle.epoch) == null) {
            val ownBlob = bundle.keys[myUserId]
            if (ownBlob != null) {
                val key = try {
                    KeyExchange.unwrapRoomKeyBase64(ownBlob, keys, bundle.epoch)
                } catch (e: Exception) {
                    null
                }
                if (key != null) {
                    manager = if (manager == null) {
                        EpochManager.create(key)
                    } else {
                        manager.also { it.addKey(key) }
                    }
                    remember(room.id, manager)
                }
            }
        }

        if (manager == null) {
            // Nobody published keys yet. Only the room creator can bootstrap.
            if (!isCreator(room)) return RoomEncryption.Unavailable
            val freshKey = try {
                RoomKey.generate(1)
            } catch (e: CryptoException) {
                return RoomEncryption.Unavailable
            }
            val wrapped = wrapForMembers(room, freshKey) ?: return RoomEncryption.Unavailable
            try {
                api.putRoomKeys(room.id, 1, wrapped)
            } catch (e: Exception) {
                return RoomEncryption.Unavailable
            }
            manager = EpochManager.create(freshKey)
            remember(room.id, manager)
        }

        val members = memberIds(room)
        val previous = synchronized(lock) { memberSnapshot.put(room.id, members) }
        if (manager != null && previous != null && previous != members && isCreator(room)) {
            rotateRoom(room)
        }
        return if (managerFor(room.id) != null) RoomEncryption.Active else RoomEncryption.Unavailable
    }

    /**
     * Pulls the server's current epoch and adds its key when missing (new epoch
     * distributed by another member). Returns true when a new key was adopted.
     */
    suspend fun syncCurrentEpoch(room: RoomDto): Boolean {
        val keys = identity ?: return false
        val bundle = try {
            api.roomKeys(room.id)
        } catch (e: Exception) {
            return false
        }
        if (bundle.epoch < 1) return false
        var manager = managerFor(room.id) ?: loadPersistedManager(room.id)
        if (manager != null && manager.keyFor(bundle.epoch) != null) {
            remember(room.id, manager)
            return false
        }
        val ownBlob = bundle.keys[myUserId] ?: return false
        val key = try {
            KeyExchange.unwrapRoomKeyBase64(ownBlob, keys, bundle.epoch)
        } catch (e: Exception) {
            return false
        }
        manager = if (manager == null) {
            EpochManager.create(key)
        } else {
            manager.also { it.addKey(key) }
        }
        remember(room.id, manager)
        synchronized(lock) { memberSnapshot.put(room.id, memberIds(room)) }
        return true
    }

    /**
     * Manual/membership rotation: mint epoch N+1, wrap it for every current
     * member and publish it, then keep the old epochs for history.
     */
    suspend fun rotateRoom(room: RoomDto): Boolean {
        identity ?: return false
        val manager = managerFor(room.id) ?: return false
        if (!isCreator(room)) return false
        val nextEpoch = manager.currentEpoch + 1
        val nextKey = try {
            RoomKey.generate(nextEpoch)
        } catch (e: CryptoException) {
            return false
        }
        val wrapped = wrapForMembers(room, nextKey) ?: return false
        try {
            api.putRoomKeys(room.id, nextEpoch, wrapped)
        } catch (e: Exception) {
            return false
        }
        manager.addKey(nextKey)
        remember(room.id, manager)
        return true
    }

    /** Drops in-memory keys for a room (e.g. after leaving it). */
    fun forgetRoom(roomId: String) {
        synchronized(lock) {
            managers.remove(roomId)
            memberSnapshot.remove(roomId)
        }
    }

    // -- internals ------------------------------------------------------------

    private fun managerFor(roomId: String): EpochManager? = synchronized(lock) { managers[roomId] }

    private fun remember(roomId: String, manager: EpochManager) {
        synchronized(lock) { managers[roomId] = manager }
        persist(roomId, manager)
    }

    /** Best effort: a failed disk write only costs history decryptability. */
    private fun persist(roomId: String, manager: EpochManager) {
        try {
            val encoded = RoomKeyVault.encode(manager.exportKeys())
            secrets.write(roomKeyStorageKey(namespace, roomId), encoded)
        } catch (e: Exception) {
            // Nothing else to do: the in-memory manager still works this session.
        }
    }

    private fun loadPersistedManager(roomId: String): EpochManager? {
        val stored = secrets.read(roomKeyStorageKey(namespace, roomId)) ?: return null
        val keys = RoomKeyVault.decode(stored)
        if (keys.isEmpty()) return null
        return try {
            EpochManager.fromSerializedKeys(keys)
        } catch (e: Exception) {
            null
        }
    }

    private fun loadIdentity(): IdentityKeys? {
        val stored = secrets.read(identityKey(namespace)) ?: return null
        return try {
            IdentityKeys.fromSerializedKeysetBase64(stored)
        } catch (e: Exception) {
            null
        }
    }

    private fun memberIds(room: RoomDto): Set<String> =
        room.members.mapNotNull { it.id.takeIf(String::isNotBlank) }.toSet()

    private fun isCreator(room: RoomDto): Boolean =
        room.members.firstOrNull()?.id == myUserId

    /** One HPKE-wrapped room key per member; null if any member has no public key. */
    private suspend fun wrapForMembers(room: RoomDto, key: RoomKey): Map<String, String>? {
        val keys = identity ?: return null
        val wrapped = linkedMapOf<String, String>()
        for (member in room.members) {
            if (member.id.isBlank()) continue
            val publicKey = if (member.id == myUserId) {
                keys.publicKeyBase64
            } else {
                publicKeyFor(member.nickname) ?: return null
            }
            val blob = try {
                KeyExchange.wrapRoomKeyBase64(key, publicKey)
            } catch (e: Exception) {
                return null
            }
            wrapped[member.id] = blob
        }
        return wrapped.ifEmpty { null }
    }

    private suspend fun publicKeyFor(nickname: String): String? {
        synchronized(lock) { publicKeyCache[nickname] }?.let { return it }
        val fetched = try {
            api.publicKey(nickname)
        } catch (e: Exception) {
            null
        } ?: return null
        synchronized(lock) { publicKeyCache[nickname] = fetched }
        return fetched
    }

    companion object {
        /** Shown when ciphertext/metadata cannot be authenticated. */
        const val FAILED_TEXT = "无法解密此消息"

        /** Shown while the epoch key is still being fetched. */
        const val PENDING_TEXT = "加密消息（正在获取密钥）"

        /** Stable storage namespace: one identity per (server base URL, account). */
        fun namespace(baseUrl: String, accountId: String): String =
            baseUrl.trim().trimEnd('/') + "|" + accountId

        /** Loads a previously persisted identity (null when never registered here). */
        fun loadIdentity(secrets: SecretStore, namespace: String): IdentityKeys? {
            val stored = secrets.read(identityKey(namespace)) ?: return null
            return try {
                IdentityKeys.fromSerializedKeysetBase64(stored)
            } catch (e: Exception) {
                null
            }
        }

        /** Persists the identity created during registration. */
        fun saveIdentity(secrets: SecretStore, namespace: String, identity: IdentityKeys) {
            secrets.write(identityKey(namespace), identity.serializedKeysetBase64)
        }

        private fun identityKey(namespace: String) = "identity:$namespace"

        private fun roomKeyStorageKey(namespace: String, roomId: String) =
            "rooms:$namespace:$roomId"

        /**
         * Account deletion: drop this device's E2EE identity for [namespace].
         * Room-key blobs become unreachable without the identity, so the
         * conversation history can no longer be decrypted on this device.
         */
        fun clearStoredIdentity(secrets: SecretStore, namespace: String) {
            runCatching { secrets.delete(identityKey(namespace)) }
        }
    }
}
