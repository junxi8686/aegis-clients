package com.aegis.chat.crypto

/**
 * Per-room key history: the current epoch plus every older epoch still needed
 * to read history.
 *
 * A room starts with the key for epoch 1. Whenever the member list changes
 * (invite, kick, leave) the room must move to a fresh key so that removed
 * members cannot read new messages: call [rotate] (or [onMembershipChanged]) to
 * mint epoch N+1, then distribute the new key with [KeyExchange] and tell the
 * server about the new epoch. Old keys are kept, so old messages keep
 * decrypting with the epoch they were sealed under.
 *
 * All state is guarded by this instance's monitor — the class is meant to be
 * held by the per-room session/ViewModel, not re-created per message.
 */
class EpochManager private constructor(
    initialKeys: Map<Int, RoomKey>,
    initialEpoch: Int,
) {

    private val keys = LinkedHashMap<Int, RoomKey>(initialKeys)
    private var activeEpoch: Int = initialEpoch

    init {
        if (keys.isEmpty()) throw InvalidKeyException("an epoch manager needs at least one room key")
        if (!keys.containsKey(activeEpoch)) {
            throw InvalidKeyException("no room key for active epoch $activeEpoch")
        }
    }

    /** Epoch new outgoing messages are sealed with. */
    val currentEpoch: Int get() = synchronized(this) { activeEpoch }

    /** Key new outgoing messages are sealed with. */
    val currentKey: RoomKey get() = synchronized(this) { requireKey(activeEpoch) }

    /** Key for [epoch], or null when this manager has never seen that epoch. */
    fun keyFor(epoch: Int): RoomKey? = synchronized(this) { keys[epoch] }

    /** Every epoch this manager can decrypt, ascending. */
    fun knownEpochs(): List<Int> = synchronized(this) { keys.keys.sorted() }

    /**
     * Starts a new epoch with a freshly generated room key and makes it current.
     * The previous key is retained for history. Call on every membership change
     * and distribute the returned key with [KeyExchange].
     */
    fun rotate(): RoomKey = synchronized(this) {
        val nextEpoch = Epochs.next(activeEpoch)
        val next = RoomKey.generate(nextEpoch)
        keys[nextEpoch] = next
        activeEpoch = nextEpoch
        next
    }

    /** Alias of [rotate] that spells out the trigger. */
    fun onMembershipChanged(): RoomKey = rotate()

    /**
     * Registers a key learned out-of-band (e.g. unwrapped from an envelope for
     * an epoch this device joined late). Becomes current if it is the newest.
     */
    fun addKey(roomKey: RoomKey) = synchronized(this) {
        keys[roomKey.epoch] = roomKey
        if (roomKey.epoch > activeEpoch) activeEpoch = roomKey.epoch
    }

    /** Drops a key, e.g. after leaving a room. Returns whether it was known. */
    fun removeKey(epoch: Int): Boolean = synchronized(this) {
        if (epoch == activeEpoch) {
            throw CryptoException("cannot remove the active epoch $epoch; rotate first")
        }
        keys.remove(epoch) != null
    }

    /** Forgets every key held in memory. */
    fun clear() = synchronized(this) { keys.clear() }

    /**
     * Seals [plaintext] under the current epoch and returns the full
     * `{v,alg,epoch,ct}` payload.
     *
     * @param extraAssociatedData optional caller context (e.g. the room id) to
     *   bind into the AEAD tag; must be passed identically to [decryptText].
     */
    fun encryptText(plaintext: String, extraAssociatedData: ByteArray = ByteArray(0)): String =
        synchronized(this) {
            val key = requireKey(activeEpoch)
            val draft = EncryptedPayload(CryptoEngine.VERSION, key.alg, key.epoch, "")
            val associatedData = withExtra(CryptoCodec.associatedData(draft), extraAssociatedData)
            val ciphertext = key.encryptText(plaintext, associatedData)
            CryptoCodec.encode(draft.copy(ciphertextBase64 = ciphertext))
        }

    /**
     * Opens a payload produced by [encryptText].
     *
     * @throws UnknownEpochException when the payload's epoch is not known yet —
     *   fetch its wrapped room key, add it with [addKey] and retry.
     * @throws DecryptionFailedException on tampering, wrong key or mismatched
     *   [extraAssociatedData].
     */
    fun decryptText(payloadText: String, extraAssociatedData: ByteArray = ByteArray(0)): String =
        decryptPayload(CryptoCodec.decode(payloadText), extraAssociatedData)

    /** [decryptText] for an already parsed payload (e.g. from a typed API model). */
    fun decryptPayload(payload: EncryptedPayload, extraAssociatedData: ByteArray = ByteArray(0)): String =
        synchronized(this) {
            val key = keys[payload.epoch] ?: throw UnknownEpochException(payload.epoch)
            if (payload.alg != key.alg) {
                throw CryptoException("unsupported payload algorithm '${payload.alg}' for epoch ${payload.epoch}")
            }
            val associatedData = withExtra(CryptoCodec.associatedData(payload), extraAssociatedData)
            key.decryptText(payload.ciphertextBase64, associatedData)
        }

    /**
     * Exports every key for persistence (`epoch -> secret keyset bytes`).
     * Store the result under Android-Keystore-backed encryption.
     */
    fun exportKeys(): Map<Int, ByteArray> = synchronized(this) {
        keys.mapValues { (_, key) -> key.serializedKeysetBytes() }
    }

    /** [exportKeys] with base64 values, JSON-friendly. */
    fun exportKeysBase64(): Map<Int, String> = synchronized(this) {
        keys.mapValues { (_, key) -> key.serializedKeysetBase64 }
    }

    private fun requireKey(epoch: Int): RoomKey =
        keys[epoch] ?: throw UnknownEpochException(epoch)

    private fun withExtra(base: ByteArray, extra: ByteArray): ByteArray =
        if (extra.isEmpty()) base else base + extra

    companion object {

        /** Creates a manager for a room whose first key is [roomKey]. */
        fun create(roomKey: RoomKey): EpochManager =
            EpochManager(mapOf(roomKey.epoch to roomKey), roomKey.epoch)

        /** Creates a manager from already imported keys. */
        fun fromKeys(roomKeys: Map<Int, RoomKey>, activeEpoch: Int = highestEpoch(roomKeys)): EpochManager =
            EpochManager(roomKeys, activeEpoch)

        /** Restores a manager from [exportKeys] output. */
        fun fromSerializedKeys(
            keys: Map<Int, ByteArray>,
            activeEpoch: Int = highestEpoch(keys),
        ): EpochManager {
            val roomKeys = keys.mapValues { (epoch, bytes) -> RoomKey.fromSerializedKeysetBytes(epoch, bytes) }
            return EpochManager(roomKeys, activeEpoch)
        }

        /** Restores a manager from [exportKeysBase64] output. */
        fun fromSerializedKeysBase64(
            keys: Map<Int, String>,
            activeEpoch: Int = highestEpoch(keys),
        ): EpochManager {
            val roomKeys = keys.mapValues { (epoch, text) -> RoomKey.fromSerializedKeysetBase64(epoch, text) }
            return EpochManager(roomKeys, activeEpoch)
        }

        private fun highestEpoch(keys: Map<Int, *>): Int =
            // Shared arithmetic (`shared/.../crypto/Epochs.kt`).
            Epochs.highest(keys)
    }
}
