package com.aegis.chat.e2ee

import com.aegis.chat.crypto.CryptoCodec
import com.aegis.chat.crypto.CryptoEngine
import com.aegis.chat.crypto.CryptoException
import com.aegis.chat.crypto.EncryptedPayload
import com.aegis.chat.crypto.EpochManager
import com.aegis.chat.crypto.IdentityKeys
import com.aegis.chat.crypto.KeyExchange
import com.aegis.chat.crypto.RoomKey
import com.aegis.chat.net.AttachmentEnc
import com.aegis.chat.net.MessageDto
import com.aegis.chat.net.RoomDto
import com.aegis.chat.net.RoomMember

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
data class EncryptedText(
    val wire: String,
    val version: Int,
    val alg: String,
    val epoch: Int,
    /**
     * 密文本体（payload 的 `ct`，base64）。
     *
     * 服务器 0.1.2 起 e2ee 房间只收信封：`text` 必须为空、密文整段放进
     * `enc`。发送时把 [wire]（`{v,alg,epoch,ct}`）拆开，`ct` 走 `enc.ct`；
     * [wire] 保留给老后端/本地校验用。
     */
    val ciphertext: String = "",
)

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

    /** 服务器最近一次告诉我们的「该房间当前 epoch」（0 = 还不知道）。 */
    private val serverEpochs = mutableMapOf<String, Int>()

    /** 「自动帮别人补发密钥」的本机设置（持久化在 [SecretStore] 里）。 */
    private var autoResendLoaded = false
    private var autoResendCached = true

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

    // -- 身份密钥自举（0.1.12：登录后不再「no-identity」） ---------------------

    /** 本进程内的自举结果缓存：成功发布过就不再重复打网络。 */
    private var bootstrapCache: IdentityBootstrapResult? = null

    /**
     * 确保本机有可用于私密聊天的身份密钥，并尽量把它发布到服务端账号上。
     *
     * 顺序：
     *  1. 已有身份密钥 → 直接用（不重复生成，避免把旧房间彻底解锁不了）；
     *  2. 没有 → 用 [IdentityKeys.generate] 生成并写进 [SecretStore]（Android 上是
     *     Keystore 加密的私有存储），**不需要用户做任何操作**；
     *  3. 读一次 `GET /users/:nickname/publicKey`：和本机公钥一致 → [IdentityState.Published]；
     *  4. 不一致 → 试 `PUT /users/me/publicKey`（服务端 0.1.11 没有这个端点，
     *     会 404）→ 再读一次确认。确认不了就是 [IdentityState.LocalOnly]，
     *     由界面如实告诉用户，不假装成功。
     *
     * 幂等、可并发调用（[lock] 保护生成；网络部分只做一次）。
     */
    suspend fun bootstrapIdentity(force: Boolean = false): IdentityBootstrapResult {
        synchronized(lock) { bootstrapCache }?.let { if (!force) return it }
        val hadIdentity = hasIdentity
        val keys = createIdentityIfMissing()
        val localPublicKey = keys.publicKeyBase64
        val created = !hadIdentity

        // 1) 先看服务端账号上挂的是不是这一把（注册时上传过就不用再发）。
        var published = false
        var publishAttempted = false
        var accepted = false
        var error: String? = null
        val remote = try {
            api.publicKey(myNickname)
        } catch (e: Exception) {
            error = e.message
            null
        }
        if (remote != null && remote == localPublicKey) {
            published = true
        } else if (remote != null || error == null) {
            // 2) 服务端上有别的公钥（或还没公钥）→ 尝试发布本机这一把。
            publishAttempted = true
            accepted = try {
                api.publishPublicKey(localPublicKey)
            } catch (e: Exception) {
                error = e.message
                false
            }
            if (accepted) {
                // 3) 读回确认：服务端真存了才算数（别信一次 200）。
                val after = try {
                    api.publicKey(myNickname)
                } catch (e: Exception) {
                    error = e.message
                    null
                }
                published = after != null && after == localPublicKey
            }
        }

        val state = when {
            published -> IdentityState.Published
            else -> IdentityState.LocalOnly
        }
        val result = IdentityBootstrapResult(
            state = state,
            created = created,
            publishAttempted = publishAttempted,
            serverAcceptedPublish = published,
            error = error,
        )
        synchronized(lock) { bootstrapCache = result }
        return result
    }

    /** 上一次 [bootstrapIdentity] 的结果（没跑过为 null）。 */
    fun lastBootstrapResult(): IdentityBootstrapResult? = synchronized(lock) { bootstrapCache }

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
        return EncryptedText(wire, payload.version, payload.alg, payload.epoch, payload.ciphertextBase64)
    }

    /**
     * Resolves one server message to display text + encryption state.
     *
     * 密文来源有两条，必须都认：
     *  - `enc.ct`   —— 0.1.2 起的信封格式（服务器只存这个，`text` 恒为空）；
     *  - `dto.text` —— 老消息/老客户端把 `{v,alg,epoch,ct}` 整串放在 `text` 里。
     */
    fun decryptMessage(roomId: String, dto: MessageDto): DecryptedMessage {
        val enc = dto.enc ?: return DecryptedMessage(dto.text, MessageEncryption.LegacyPlaintext)
        val wire = enc.ciphertext?.takeIf { it.isNotBlank() } ?: dto.text
        // Attachment-only messages carry no text ciphertext: don't try to open
        // the empty string as a payload (that would show "无法解密此消息").
        if (wire.isBlank()) {
            return DecryptedMessage("", MessageEncryption.Encrypted)
        }
        val payload = try {
            // 信封格式里 `ct` 只有密文本身，这里按同一套 payload 规则还原成 `{v,alg,epoch,ct}`。
            if (enc.ciphertext?.isNotBlank() == true) {
                EncryptedPayload(enc.version, enc.alg, enc.epoch, wire)
            } else {
                CryptoCodec.decode(wire)
            }
        } catch (e: CryptoException) {
            return DecryptedMessage(FAILED_TEXT, MessageEncryption.Failed)
        }
        // The metadata the server relays must match what was sealed into the
        // ciphertext, otherwise a relay could relabel an epoch.
        if (payload.version != enc.version || payload.alg != enc.alg || payload.epoch != enc.epoch) {
            return DecryptedMessage(FAILED_TEXT, MessageEncryption.Failed)
        }
        // 缺钥匙时**不带占位文案**：气泡文案由上层按房间类型决定（私密聊天：单条
        // 占位、可点重试；普通聊天的历史密文：「历史加密消息」）。
        val manager = managerFor(roomId) ?: return DecryptedMessage("", MessageEncryption.NeedsKeys)
        if (manager.keyFor(payload.epoch) == null) {
            return DecryptedMessage("", MessageEncryption.NeedsKeys)
        }
        return try {
            DecryptedMessage(manager.decryptText(payload.encode()), MessageEncryption.Encrypted)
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
     *  2. adopt **every** epoch the server still holds for this account — not just
     *     the current one. Without this, a device that was offline during a
     *     rotation (or reinstalled) shows “加密消息（正在获取密钥）” forever for
     *     history it should be able to read;
     *  3. for a room with no key yet, mint one (creator only) and publish it —
     *     reusing `current + 1` when the server already has epochs, so a creator
     *     that lost its device key never collides with an existing epoch;
     *  4. rotate when the member snapshot changed since the last look;
     *  5. creator: backfill every member the server reports as still missing the
     *     current epoch's wrapped key.
     */
    suspend fun ensureRoom(room: RoomDto): RoomEncryption {
        val keys = identity ?: return RoomEncryption.Unavailable
        var bundle = try {
            api.roomKeys(room.id)
        } catch (e: Exception) {
            null
        }
        // 0.1.12：席位在**别的设备**上时，光 GET 是拿不到钥匙的（服务端返回空视图），
        // 而且下一步 `PUT /rooms/:id/keys` 会被 `bindSecretChatDeviceOrThrow`
        // 直接 403 `E2EE_DEVICE_UNAUTHORIZED`（aegis-server src/server.mjs:2236）。
        // 服务端只在自己判定“旧设备离线”时才自动接管，旧手机还开着就永远轮不到这台。
        // 所以本机**一把钥匙都没有**时显式接管一次（幂等，当前设备已是席位则 no-op）。
        if (bundle != null && bundle.deviceBound == false &&
            managerFor(room.id) == null && loadPersistedManager(room.id) == null
        ) {
            val rebound = try {
                api.rebindRoomKeys(room.id)
            } catch (e: Exception) {
                null
            }
            if (rebound != null) bundle = rebound
        }
        var manager = adoptBundle(room.id, keys, bundle)
        if (manager == null) {
            // 本地持久化的钥匙也要认：离线打开房间时不能因为拿不到 bundle 就显示缺钥匙。
            manager = managerFor(room.id) ?: loadPersistedManager(room.id)?.also { remember(room.id, it) }
        }

        if (manager == null) {
            // Nobody has a key for us yet. Only the room creator can mint the
            // next epoch; everybody else waits for the creator's backfill.
            if (!isCreator(room)) return RoomEncryption.Unavailable
            // 新 epoch 必须**高于服务端已知的每一代**：`epoch` 字段与 `keysByEpoch`
            // 可能不一致（空视图甚至回 0），只看 `bundle.epoch + 1` 会在
            // “席位不在本机 / 曾经被别人轮换过”时撞上已有 epoch，
            // 把对端正在用的那一代覆盖成另一把钥匙（历史立刻全部解不开）。
            val nextEpoch = nextFreeEpoch(bundle)
            manager = bootstrapEpoch(room, nextEpoch) ?: return RoomEncryption.Unavailable
        }

        val members = memberIds(room)
        val previous = synchronized(lock) { memberSnapshot.put(room.id, members) }
        if (previous != null && previous != members && isCreator(room)) {
            rotateRoom(room)
        }
        if (isCreator(room)) backfillMissingKeys(room)
        return if (managerFor(room.id) != null) RoomEncryption.Active else RoomEncryption.Unavailable
    }

    /**
     * Pulls the caller's wrapped keys for **all** epochs and adds the ones missing
     * locally (a new epoch distributed by another member, or history this device
     * never had). Returns true when at least one key was adopted.
     */
    suspend fun syncCurrentEpoch(room: RoomDto): Boolean {
        val keys = identity ?: return false
        val bundle = try {
            api.roomKeys(room.id)
        } catch (e: Exception) {
            return false
        }
        val before = (managerFor(room.id) ?: loadPersistedManager(room.id))?.knownEpochs()?.toSet().orEmpty()
        val manager = adoptBundle(room.id, keys, bundle) ?: return false
        val added = manager.knownEpochs().toSet() - before
        if (added.isNotEmpty()) {
            synchronized(lock) { memberSnapshot.put(room.id, memberIds(room)) }
            if (isCreator(room)) backfillMissingKeys(room)
        }
        return added.isNotEmpty()
    }

    /**
     * Manual “重新同步密钥”: re-fetches every epoch of this room, then (as the
     * creator) backfills members the server still reports as key-less.
     */
    suspend fun resyncRoom(room: RoomDto): RoomEncryption {
        val keys = identity ?: return RoomEncryption.Unavailable
        var bundle = try {
            api.roomKeys(room.id)
        } catch (e: Exception) {
            null
        }
        // 手动「重新同步 / 在本设备修复」：席位在别处时显式接管（服务端 rebind），
        // 否则永远是空视图 —— 这是换设备后「怎么点都领不到钥匙」的真正原因。
        if (bundle != null && bundle.deviceBound == false) {
            val rebound = try {
                api.rebindRoomKeys(room.id)
            } catch (e: Exception) {
                null
            }
            if (rebound != null) bundle = rebound
        }
        adoptBundle(room.id, keys, bundle)
        if (isCreator(room) && managerFor(room.id) == null) {
            // 接管到席位但仍然一把钥匙都解不开（新身份 / 换了设备）→ 房主自建新一代。
            val minted = bootstrapEpoch(room, nextFreeEpoch(bundle, managerFor(room.id)))
            if (minted != null) return RoomEncryption.Active
        }
        if (isCreator(room)) backfillMissingKeys(room)
        return if (managerFor(room.id) != null) RoomEncryption.Active else RoomEncryption.Unavailable
    }

    /**
     * Decrypts one message, retrying once after a key sync when its epoch key was
     * missing. Safe to call from the UI mapping path: it never throws and never
     * loops (at most one extra key fetch).
     */
    suspend fun decryptWithRetry(room: RoomDto, dto: MessageDto): DecryptedMessage {
        val first = decryptMessage(room.id, dto)
        if (first.state != MessageEncryption.NeedsKeys) return first
        if (!syncCurrentEpoch(room)) return first
        return decryptMessage(room.id, dto)
    }

    /**
     * Room creator only: re-wrap the room's current epoch key for every member
     * the server reports as missing it (`GET /rooms/:id/keys/missing`).
     *
     * This is the repair path for “轮换发生时对方不在成员快照里 / 离线 / 换了设备”：
     * each recipient gets the key wrapped with **its own** X25519 public key from
     * `GET /users/:nickname/publicKey`.
     *
     * @return how many members were re-wrapped (0 when nothing was missing or the
     *   backend has no such endpoint).
     */
    suspend fun backfillMissingKeys(room: RoomDto): Int {
        if (!isCreator(room)) return 0
        val keys = identity ?: return 0
        val manager = managerFor(room.id) ?: return 0
        val current = manager.currentKey
        val missing = try {
            api.missingKeyMembers(room.id)
        } catch (e: Exception) {
            return 0
        }.filter { it.isNotBlank() && it != myUserId }
        if (missing.isEmpty()) return 0

        // 客户端的成员快照可能比服务器旧（新增成员），缺人时重新拉一次成员列表。
        var members = room.members
        val known = members.map { it.id }.toSet()
        if (missing.any { it !in known }) {
            try {
                val fresh = api.roomMembers(room.id)
                if (fresh.isNotEmpty()) members = fresh
            } catch (e: Exception) {
                // 拉不到就按现有快照尽力补发。
            }
        }

        val wrapped = linkedMapOf<String, String>()
        for (memberId in missing) {
            val member = members.firstOrNull { it.id == memberId } ?: continue
            val publicKey = publicKeyFor(member.nickname) ?: continue
            val blob = try {
                KeyExchange.wrapRoomKeyBase64(current, publicKey)
            } catch (e: Exception) {
                continue
            }
            wrapped[memberId] = blob
        }
        if (wrapped.isEmpty()) return 0
        return try {
            api.putRoomKeysBatch(room.id, mapOf(current.epoch to wrapped))
            wrapped.size
        } catch (e: Exception) {
            0
        }
    }

    /** Epochs this device can currently read for [roomId] (diagnostics / settings). */
    fun knownEpochs(roomId: String): List<Int> = managerFor(roomId)?.knownEpochs().orEmpty()

    /** Whether a key for [epoch] of [roomId] is loaded right now. */
    fun hasKey(roomId: String, epoch: Int): Boolean = managerFor(roomId)?.keyFor(epoch) != null

    /** 服务器当前 epoch 在本机是否可读（决定要不要提示“重新同步密钥”）。 */
    fun needsKeySync(roomId: String, currentEpoch: Int): Boolean =
        currentEpoch >= 1 && !hasKey(roomId, currentEpoch)

    // -- 密钥自愈 / 补发（KeyHealthSweep 用） ----------------------------------

    /**
     * 服务器最近一次告诉我们的该房间当前 epoch（0 = 还没问过）。
     *
     * 用来给「申请补发」选节流桶：同一代密钥每小时最多申请 2 次。
     */
    fun serverCurrentEpoch(roomId: String): Int = synchronized(lock) { serverEpochs[roomId] ?: 0 }

    /** 房间是不是这个账号创建的（只有房主需要 mint/rotate/补发全成员）。 */
    fun isRoomCreator(room: RoomDto): Boolean = isCreator(room)

    /** 本机磁盘上（持久化 vault）有几个 epoch 的钥匙；0 = 从来没有过。 */
    fun storedEpochCount(roomId: String): Int = synchronized(lock) {
        try {
            loadPersistedManager(roomId)?.knownEpochs()?.size ?: 0
        } catch (e: Exception) {
            0
        }
    }

    /**
     * 本机是不是**从没有过**这个房间的钥匙（= 新设备 / 换了手机）。
     *
     * 私密聊天按设备绑定：这种情况下 `GET /rooms/:id/keys` 返回空视图是设计预期，
     * 所以自愈不该反复重试（见 `KeyHealthSweep`），界面只留一条提示 +「申请补发」。
     */
    fun neverHadKeys(roomId: String): Boolean =
        knownEpochs(roomId).isEmpty() && storedEpochCount(roomId) == 0

    /**
     * 收到对方的 WS `key_request` 后，把本机的 epoch 密钥按**对方的** X25519 公钥
     * 重新包裹一次并发布（服务端只合并 blob，永远解不开）。
     *
     * 与 [backfillMissingKeys] 的区别：那个只有房主能跑、且按服务器给的缺密钥
     * 清单逐个补；这个**任何持钥成员**都能跑，只补一个指定的人。
     *
     * @param epoch 对方要的那一代；0 = 「当前那一代」。本机没有那一代就退回当前代。
     * @return 补发成功的人数（0 = 本机没钥匙 / 拿不到对方公钥 / 请求失败）。
     */
    suspend fun resendKeyTo(
        room: RoomDto,
        requesterId: String,
        requesterNickname: String? = null,
        epoch: Int = 0,
    ): Int {
        if (requesterId.isBlank() || requesterId == myUserId) return 0
        identity ?: return 0
        val manager = managerFor(room.id)
            ?: loadPersistedManager(room.id)?.also { remember(room.id, it) }
            ?: return 0
        val key = if (epoch >= 1) manager.keyFor(epoch) ?: manager.currentKey else manager.currentKey
        val nickname = requesterNickname?.takeIf { it.isNotBlank() }
            ?: room.members.firstOrNull { it.id == requesterId }?.nickname?.takeIf { it.isNotBlank() }
            ?: resolveMemberNickname(room.id, requesterId)
            ?: return 0
        val publicKey = publicKeyFor(nickname) ?: return 0
        val blob = try {
            KeyExchange.wrapRoomKeyBase64(key, publicKey)
        } catch (e: Exception) {
            return 0
        }
        return try {
            api.putRoomKeysBatch(room.id, mapOf(key.epoch to mapOf(requesterId to blob)))
            1
        } catch (e: Exception) {
            0
        }
    }

    /**
     * 「自动帮别人补发密钥」：收到 `key_request` 时是否自动把当前 epoch 补发给对方。
     * 默认开；关掉后仍然可以手动处理（对方那边的「申请补发」不会消失）。
     */
    val autoResendToOthers: Boolean
        get() = synchronized(lock) {
            if (!autoResendLoaded) {
                autoResendLoaded = true
                autoResendCached = loadAutoResend()
            }
            autoResendCached
        }

    /**
     * 写入口。以前是属性上的 `private set`，但那个 setter 会和方法名撞成同一个
     * JVM 签名（`setAutoResendToOthers(Z)V`），所以搬进方法体，属性改成只读。
     */
    fun setAutoResendToOthers(value: Boolean) {
        synchronized(lock) {
            autoResendLoaded = true
            autoResendCached = value
        }
        try {
            secrets.write(autoResendStorageKey(namespace), if (value) "1" else "0")
        } catch (e: Exception) {
            // 存不下来只影响下次启动的默认值，不影响这次会话。
        }
    }

    /**
     * Manual/membership rotation: mint epoch N+1, wrap it for every current
     * member and publish it, then keep the old epochs for history.
     *
     * After publishing we ask the server who still lacks the new epoch and
     * re-wrap for them, so a stale member snapshot cannot leave a member
     * stranded on the old epoch (the classic “轮换后对方全部无法解密”).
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
            api.putRoomKeysBatch(room.id, mapOf(nextEpoch to wrapped))
        } catch (e: Exception) {
            return false
        }
        manager.addKey(nextKey)
        remember(room.id, manager)
        backfillMissingKeys(room)
        return true
    }

    /** Drops in-memory keys for a room (e.g. after leaving it). */
    fun forgetRoom(roomId: String) {
        synchronized(lock) {
            managers.remove(roomId)
            memberSnapshot.remove(roomId)
        }
    }

    /**
     * 关闭私密聊天（本机侧）：把该房间的 epoch 钥匙从内存与磁盘**一起删掉**。
     *
     * 之后这台设备再也解不开这个房间里已有的任何一条密文（钥匙没了），
     * `knownEpochs` / `roomEncryption` 都会回到“没有钥匙”。
     *
     * 服务端 0.1.11 **没有** `DELETE /secret-chats/:nickname` 之类的销毁接口
     * （只有 `DELETE /rooms/:id` 退/删房间），所以「两端同时销毁」这一步客户端
     * 做不到，见 NOTES 里的服务端缺口。
     *
     * @return 删掉的 epoch 数（0 = 本来就没有）。
     */
    fun destroyRoomKeys(roomId: String): Int {
        val existing = managerFor(roomId) ?: loadPersistedManager(roomId)
        val count = existing?.knownEpochs()?.size ?: 0
        synchronized(lock) {
            managers.remove(roomId)
            memberSnapshot.remove(roomId)
            serverEpochs.remove(roomId)
        }
        try {
            secrets.delete(roomKeyStorageKey(namespace, roomId))
        } catch (e: Exception) {
            // 存储里没有 / 删不掉：内存里已经没了，本次进程内仍然解不开。
        }
        return count
    }

    /**
     * 下一个可用的 epoch：`max(服务端 epoch, keysByEpoch 里最大的一代) + 1`。
     *
     * 刚建房间 / 空视图（`epoch:0`、没有 keysByEpoch）时返回 1。
     */
    private fun nextFreeEpoch(bundle: RoomKeyBundle?, local: EpochManager? = null): Int {
        val serverMax = if (bundle == null) {
            0
        } else {
            maxOf(bundle.epoch, bundle.keysByEpoch.keys.maxOrNull() ?: 0)
        }
        val localMax = local?.knownEpochs()?.maxOrNull() ?: 0
        val highest = maxOf(serverMax, localMax)
        return if (highest >= 1) highest + 1 else 1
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

    /** 「自动帮别人补发密钥」的持久化值（默认开）。 */
    private fun loadAutoResend(): Boolean = try {
        when (secrets.read(autoResendStorageKey(namespace))) {
            "0" -> false
            else -> true
        }
    } catch (e: Exception) {
        true
    }

    /** 补发时如果本地成员快照里没有这个人，问一次服务器的成员列表。 */
    private suspend fun resolveMemberNickname(roomId: String, userId: String): String? = try {
        api.roomMembers(roomId)
            .firstOrNull { it.id == userId }
            ?.nickname
            ?.takeIf { it.isNotBlank() }
    } catch (e: Exception) {
        null
    }

    private fun memberIds(room: RoomDto): Set<String> =
        room.members.mapNotNull { it.id.takeIf(String::isNotBlank) }.toSet()

    /**
     * 是否房间创建者。
     *
     * 优先用服务器给的角色/creatorId（1.3.0 起每个房间 DTO 都有）；
     * 老数据/单元测试里两者都缺时退回“成员列表第一个是创建者”的历史约定。
     */
    private fun isCreator(room: RoomDto): Boolean {
        // `creatorId` 是房间的绝对事实；`role` 只是“拿 DTO 的那个人”的角色，
        // 所以只有 creatorId 缺失（老数据/测试 DTO）时才看 role。
        if (room.creatorId.isNotBlank()) return room.creatorId == myUserId
        if (room.role == RoomMember.ROLE_CREATOR) return true
        return room.members.firstOrNull()?.id == myUserId
    }

    /**
     * 把服务器返回的**全部 epoch** 包裹密钥合进本机的 [EpochManager]。
     *
     * 已经有的 epoch 不重复解开；解不开的 blob（比如换设备前包裹给旧设备的）
     * 直接跳过，不影响其他 epoch。返回合并后的 manager（一个都没有时 null）。
     */
    private fun adoptBundle(roomId: String, keys: IdentityKeys, bundle: RoomKeyBundle?): EpochManager? {
        var manager = managerFor(roomId) ?: loadPersistedManager(roomId)
        if (bundle == null) {
            if (manager != null) remember(roomId, manager)
            return manager
        }
        // 服务器当前 epoch：申请补发时用它选节流桶（同房间同 epoch 每小时 2 次）。
        synchronized(lock) {
            serverEpochs[roomId] = maxOf(bundle.epoch, bundle.keysByEpoch.keys.maxOrNull() ?: 0)
        }
        var adopted = 0
        for (epoch in bundle.epochs(myUserId)) {
            if (manager?.keyFor(epoch) != null) continue
            val blob = bundle.ownBlob(myUserId, epoch) ?: continue
            val key = try {
                KeyExchange.unwrapRoomKeyBase64(blob, keys, epoch)
            } catch (e: Exception) {
                null
            } ?: continue
            manager = if (manager == null) {
                EpochManager.create(key)
            } else {
                manager.also { it.addKey(key) }
            }
            adopted += 1
        }
        if (manager != null && (adopted > 0 || managerFor(roomId) == null)) {
            remember(roomId, manager)
        }
        return manager
    }

    /** 造一个新 epoch 的房间密钥，包裹给全体成员并发布（仅创建者路径）。 */
    private suspend fun bootstrapEpoch(room: RoomDto, epoch: Int): EpochManager? {
        val freshKey = try {
            RoomKey.generate(epoch)
        } catch (e: CryptoException) {
            return null
        }
        val wrapped = wrapForMembers(room, freshKey) ?: return null
        try {
            api.putRoomKeysBatch(room.id, mapOf(epoch to wrapped))
        } catch (e: Exception) {
            return null
        }
        val manager = EpochManager.create(freshKey)
        remember(room.id, manager)
        return manager
    }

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

        /**
         * 历史密文（旧的端到端加密消息）在这台设备上解不开时显示的文字。
         *
         * 0.1.x 起普通聊天不再加密，所以「解不开」只可能是历史遗留：静默显示这一行，
         * 不再出现「正在获取密钥」，也不再弹「无法解密」的对话框。
         */
        const val HISTORY_CIPHER_TEXT = "历史加密消息"

        /** 私密聊天在这台设备上没有密钥时**顶部那一条**提示的文字（附「申请补发」按钮）。 */
        const val SECRET_NO_KEY_TEXT = "这台设备没有此私密聊天的密钥"

        /**
         * 私密聊天里**某一条消息**解不开时显示的正文。
         *
         * 换设备登录/服务器还没把密钥发到这台设备时，**每一行都显示它**——整屏
         * 不会空，也不弹对话框；点一下这条消息会重新向服务器领一次密钥（见
         * `ChatSession.retryLockedMessage`）。
         */
        const val SECRET_MESSAGE_LOCKED_TEXT = "这台设备还没拿到这条消息的密钥 · 点一下重试"

        /**
         * 这是不是 **私密聊天**（Telegram 式 Secret Chat）：只有这种房间才做端到端
         * 加密。普通频道/群/私聊一律走 `text` 明文（服务器保管密钥，换设备可直接读）。
         */
        fun isE2eeRoom(room: RoomDto?): Boolean = room?.isE2ee == true

        /**
         * 老后端不下发 `room.encryption` 时的判定：字段为空且本机确实持有该房间的
         * epoch 密钥（或历史上出现过密文）→ 仍按私密聊天处理，避免把历史密文房间
         * 误当普通聊天发出明文。新后端永远带字段，这条只作兜底。
         */
        fun isLegacyE2eeRoom(room: RoomDto?): Boolean =
            room != null && room.encryption.isBlank()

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

        private fun autoResendStorageKey(namespace: String) = "prefs:auto-resend-keys:$namespace"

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
