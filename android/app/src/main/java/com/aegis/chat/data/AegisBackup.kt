package com.aegis.chat.data

import com.aegis.chat.crypto.IdentityKeys
import com.aegis.chat.crypto.RoomKey
import com.aegis.chat.e2ee.SecretStore
import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.net.AttachmentEnc
import com.aegis.chat.net.RoomMember
import com.aegis.chat.net.RoomPermissions
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Backup & restore of *one account's own data* on this device: the offline chat
 * cache ([ChatCache]) plus the E2EE key material behind [SecretStore].
 *
 * Three products, all built on [BackupCrypto] (AES-256-GCM + PBKDF2):
 *  1. **full archive** — chosen conversations + their messages + the keys;
 *  2. **keys-only archive** — identity key + every room key, no message text;
 *  3. **merge** — messages from such an archive are folded into the local cache
 *     without ever overwriting something newer (see [merge]).
 *
 * Design rules that the tests pin down:
 *  - nothing is written in the clear: the payload is a compact binary blob that
 *    only exists inside the AES-GCM container;
 *  - a wrong password raises [BackupPasswordException] and touches nothing;
 *  - re-importing the same archive inserts zero duplicate messages, whether the
 *    duplicate is recognised by `clientMsgId` or by message id;
 *  - an edit that is *newer* locally is never replaced by an older copy.
 *
 * Android-free on purpose (only `data`/`crypto`/`e2ee` interfaces), so the whole
 * export → encrypt → decrypt → merge path runs in plain JVM unit tests.
 */
class AegisBackup(
    private val repository: BackupRepository,
    private val secrets: SecretStore,
    /** E2EE namespace of the signed-in account (`E2eeAccount.namespace(...)`). */
    private val namespace: String,
    /** Current account id, used to detect "this archive is someone else's". */
    private val accountId: String,
    private val appVersion: String,
    val iterations: Int = BackupCrypto.DEFAULT_ITERATIONS,
) {

    // -- Export ---------------------------------------------------------------

    /** Which conversations an export covers. */
    data class ExportRequest(
        val scope: BackupScope = BackupScope.AllSessions,
        val selectedRoomIds: Set<String> = emptySet(),
        /** Raw `GET /users/me/export` summary, when the server implements it. */
        val metadataText: String? = null,
        /** Nickname of the signed-in account, stored in the archive for the preview. */
        val accountNickname: String = "",
        /** Server display name (not the URL: the archive leaves the device). */
        val serverLabel: String = "",
    )

    /** The sealed file plus the numbers the UI reports after a successful export. */
    class Archive(
        val bytes: ByteArray,
        val fileName: String,
        val kind: BackupKind,
        val roomCount: Int,
        val messageCount: Int,
        val roomKeyCount: Int,
        val identityIncluded: Boolean,
        val entryCount: Int,
        val createdAtMillis: Long,
    ) {
        val sizeBytes: Long get() = bytes.size.toLong()
    }

    /**
     * Builds and seals an archive. [password] must satisfy
     * [BackupCrypto.passwordProblem]; the payload never leaves this method.
     */
    fun export(
        request: ExportRequest,
        password: String,
        nowMillis: Long = System.currentTimeMillis(),
        strings: Strings = stringsNow(),
    ): Archive {
        val bundle = collectBundle(request, nowMillis)
        if (bundle.rooms.isEmpty() && bundle.identityKeysetBase64 == null && bundle.roomKeys.isEmpty()) {
            throw BackupFormatException(strings.backupErrNothingToExport)
        }
        return seal(bundle, password, nowMillis)
    }

    /** Keys only — identity keyset + every room-key epoch, no message content. */
    fun exportKeys(
        password: String,
        nowMillis: Long = System.currentTimeMillis(),
        strings: Strings = stringsNow(),
    ): Archive =
        export(ExportRequest(scope = BackupScope.KeysOnly), password, nowMillis, strings)

    private fun collectBundle(request: ExportRequest, nowMillis: Long): BackupBundle {
        val allRooms = repository.rooms()
        val rooms = when (request.scope) {
            BackupScope.AllSessions -> allRooms
            BackupScope.Selected -> allRooms.filter { it.id in request.selectedRoomIds }
            BackupScope.KeysOnly -> emptyList()
        }
        // Key material is part of every archive: without it the messages in it
        // can never be read again, even by their owner.
        val keyRoomIds = when (request.scope) {
            BackupScope.AllSessions -> allRooms.map { it.id }
            BackupScope.Selected -> allRooms.map { it.id }.filter { it in request.selectedRoomIds }
            BackupScope.KeysOnly -> allRooms.map { it.id }
        }
        val roomKeys = LinkedHashMap<String, String>()
        keyRoomIds.forEach { roomId ->
            val stored = secrets.read(roomKeyKey(namespace, roomId))
            if (!stored.isNullOrBlank()) roomKeys[roomId] = stored
        }
        val identity = secrets.read(identityKey(namespace))
        val messages = if (request.scope == BackupScope.KeysOnly) {
            emptyList()
        } else {
            rooms.flatMap { room -> repository.messages(room.id) }.filter { it.seq > 0 }
        }
        return BackupBundle(
            kind = if (request.scope == BackupScope.KeysOnly) BackupKind.Keys else BackupKind.Full,
            appVersion = appVersion,
            accountId = accountId,
            accountNickname = request.accountNickname,
            serverLabel = request.serverLabel,
            createdAtMillis = nowMillis,
            metadataText = request.metadataText,
            identityKeysetBase64 = identity?.takeIf { it.isNotBlank() },
            roomKeys = roomKeys,
            rooms = rooms,
            messages = messages,
        )
    }

    private fun seal(bundle: BackupBundle, password: String, nowMillis: Long): Archive {
        val payload = encodePayload(bundle)
        val header = BackupCrypto.HeaderInput(
            kind = bundle.kind,
            roomCount = bundle.rooms.size,
            messageCount = bundle.messages.size,
            roomKeyCount = bundle.roomKeys.size,
            identityIncluded = bundle.identityKeysetBase64 != null,
            createdAtMillis = nowMillis,
            appVersion = appVersion,
            iterations = iterations,
        )
        val bytes = BackupCrypto.seal(payload, password, header)
        payload.fill(0)
        return Archive(
            bytes = bytes,
            fileName = fileNameFor(bundle.kind, nowMillis),
            kind = bundle.kind,
            roomCount = bundle.rooms.size,
            messageCount = bundle.messages.size,
            roomKeyCount = bundle.roomKeys.size,
            identityIncluded = bundle.identityKeysetBase64 != null,
            entryCount = bundle.rooms.size + bundle.messages.size + bundle.roomKeys.size +
                (if (bundle.identityKeysetBase64 != null) 1 else 0),
            createdAtMillis = nowMillis,
        )
    }

    /** `Aegis-<kind>-20261128-2032.aegisbak` */
    private fun fileNameFor(kind: BackupKind, nowMillis: Long): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(nowMillis))
        return "Aegis-${kind.label}-$stamp.aegisbak"
    }

    // -- Read side ------------------------------------------------------------

    /** Header only — lets the UI show "这是 11-28 的密钥备份" before asking for a password. */
    fun inspect(bytes: ByteArray): BackupCrypto.Header = BackupCrypto.inspect(bytes)

    /**
     * Opens an archive: checksum, password, then payload decoding.
     *
     * @throws BackupPasswordException wrong password — the file is left alone.
     * @throws BackupFormatException damaged / foreign file.
     */
    fun open(bytes: ByteArray, password: String, strings: Strings = stringsNow()): BackupBundle {
        val opened = BackupCrypto.open(bytes, password)
        val bundle = try {
            decodePayload(opened.payload, strings)
        } finally {
            opened.payload.fill(0)
        }
        return bundle.copyWithHeader(opened.header)
    }

    /** What a confirm dialog shows before anything is written. */
    fun preview(bundle: BackupBundle): ImportPreview = importPreviewOf(bundle, accountId)

    // -- Merge ----------------------------------------------------------------

    /**
     * Folds [bundle] into the local cache.
     *
     * Rules (in order):
     *  1. rooms that do not exist locally are inserted; existing rooms keep the
     *     local-only columns (`last_read_seq`, `muted`) — the imported copy only
     *     seeds `last_read_seq` for brand-new rooms;
     *  2. a message whose `clientMsgId` already exists in that conversation is
     *     skipped (the same draft was already delivered and acknowledged);
     *  3. a message whose id already exists is only replaced when the incoming
     *     copy carries an edit the local one does not have — a newer local edit
     *     is never overwritten by an older archive;
     *  4. everything else is inserted; nothing is deleted.
     */
    fun merge(bundle: BackupBundle, strings: Strings = stringsNow()): MergeReport {
        if (bundle.kind == BackupKind.Keys) {
            throw BackupFormatException(strings.backupErrKeysArchiveNeedsRestore)
        }
        val existingRooms = repository.rooms().associateBy { it.id }
        val newRooms = bundle.rooms.filter { it.id.isNotBlank() && existingRooms[it.id] == null }
        if (newRooms.isNotEmpty()) {
            repository.saveRooms(newRooms)
            newRooms.forEach { room ->
                if (room.lastReadSeq > 0) repository.setLastReadSeq(room.id, room.lastReadSeq)
            }
        }
        val knownRoomIds = existingRooms.keys + newRooms.map { it.id }

        // Per-room lookups so the duplicate checks stay O(n) instead of O(n²).
        val localById = HashMap<String, MutableMap<String, CachedMessage>>()
        val localByClientMsgId = HashMap<String, MutableMap<String, CachedMessage>>()
        (knownRoomIds + bundle.messages.map { it.roomId }).distinct().forEach { roomId ->
            val byId = HashMap<String, CachedMessage>()
            val byClient = HashMap<String, CachedMessage>()
            runCatching { repository.messages(roomId) }.getOrDefault(emptyList()).forEach { message ->
                byId[message.id] = message
                message.clientMsgId?.takeIf { it.isNotBlank() }?.let { byClient[it] = message }
            }
            localById[roomId] = byId
            localByClientMsgId[roomId] = byClient
        }

        val toSave = ArrayList<CachedMessage>()
        var inserted = 0
        var updated = 0
        var duplicates = 0
        var keptNewerLocal = 0
        var skippedOrphans = 0

        bundle.messages.forEach { incoming ->
            if (incoming.id.isBlank() || incoming.seq <= 0) return@forEach
            if (incoming.roomId !in knownRoomIds) {
                // The archive carries a message for a conversation it does not
                // contain (hand-edited archive): do not create an orphan row.
                skippedOrphans++
                return@forEach
            }
            val byId = localById.getOrPut(incoming.roomId) { HashMap() }
            val byClient = localByClientMsgId.getOrPut(incoming.roomId) { HashMap() }
            val clientMsgId = incoming.clientMsgId?.takeIf { it.isNotBlank() }
            if (clientMsgId != null && byClient.containsKey(clientMsgId)) {
                duplicates++
                return@forEach
            }
            val local = byId[incoming.id]
            if (local == null) {
                toSave.add(incoming)
                byId[incoming.id] = incoming
                clientMsgId?.let { byClient[it] = incoming }
                inserted++
                return@forEach
            }
            // Same message id: only an edit the local copy is missing wins.
            if (incoming.edited && !local.edited) {
                toSave.add(incoming)
                byId[incoming.id] = incoming
                clientMsgId?.let { byClient[it] = incoming }
                updated++
            } else {
                keptNewerLocal++
            }
        }
        if (toSave.isNotEmpty()) repository.saveMessages(toSave)

        return MergeReport(
            insertedRooms = newRooms.size,
            existingRooms = existingRooms.size,
            insertedMessages = inserted,
            updatedMessages = updated,
            skippedDuplicates = duplicates,
            skippedKeptLocal = keptNewerLocal,
            skippedOrphans = skippedOrphans,
            bundleRooms = bundle.rooms.size,
            bundleMessages = bundle.messages.size,
        )
    }

    // -- Key material ---------------------------------------------------------

    /**
     * Writes the identity keyset and/or the room keys of [bundle] into the local
     * [SecretStore] (Android Keystore-backed in production).
     *
     * Every blob is validated before it is stored, so a corrupt archive cannot
     * replace a working key with garbage. [allowOtherAccount] must be true for
     * an archive written by a different account (the UI asks first).
     *
     * @throws BackupAccountMismatchException when the account differs and
     *   [allowOtherAccount] is false — nothing is written in that case.
     */
    fun restoreKeys(
        bundle: BackupBundle,
        allowOtherAccount: Boolean = false,
        strings: Strings = stringsNow(),
    ): KeyRestoreReport {
        if (bundle.identityKeysetBase64 == null && bundle.roomKeys.isEmpty()) {
            throw BackupFormatException(strings.backupErrNoKeysInArchive)
        }
        if (!allowOtherAccount && bundle.accountId.isNotBlank() && bundle.accountId != accountId) {
            throw BackupAccountMismatchException(bundle.accountId, bundle.accountNickname, strings)
        }

        var identityRestored = false
        bundle.identityKeysetBase64?.let { stored ->
            // Parsing validates that it really is a usable hybrid key pair.
            val parsed = try {
                IdentityKeys.fromSerializedKeysetBase64(stored)
            } catch (e: RuntimeException) {
                throw BackupFormatException(strings.backupErrIdentityUnusable, e)
            }
            secrets.write(identityKey(namespace), parsed.serializedKeysetBase64)
            identityRestored = true
        }

        var roomKeysRestored = 0
        bundle.roomKeys.forEach { (roomId, text) ->
            if (roomId.isBlank()) return@forEach
            val usable = parseEpochKeys(text).filter { (epoch, blob) ->
                runCatching { RoomKey.fromSerializedKeysetBase64(epoch, blob) }.isSuccess
            }
            if (usable.isNotEmpty()) {
                secrets.write(roomKeyKey(namespace, roomId), text)
                roomKeysRestored++
            }
        }

        return KeyRestoreReport(
            identityRestored = identityRestored,
            roomKeysRestored = roomKeysRestored,
            health = keyHealth(),
        )
    }

    /**
     * Per-message verdict: can this device open the *cached* messages?
     *
     * The cache stores decrypted text, so what is checked here is the capability
     * behind each row: a message counts as "可解" when its conversation has at
     * least one usable epoch key, and — for file/voice rows, whose epoch the
     * cache still knows — that exact epoch is present. [KeyHealthReport.note]
     * spells the limitation out for the user-facing report.
     */
    fun keyHealth(): KeyHealthReport {
        val identityUsable = secrets.read(identityKey(namespace))?.let { stored ->
            runCatching { IdentityKeys.fromSerializedKeysetBase64(stored) }.isSuccess
        } == true
        var encrypted = 0
        var decryptable = 0
        val withoutKeys = ArrayList<String>()
        repository.rooms().forEach { room ->
            val messages = runCatching { repository.messages(room.id) }.getOrDefault(emptyList())
                .filter { it.encrypted && !it.notEncrypted }
            if (messages.isEmpty()) return@forEach
            val epochs = usableEpochs(room.id)
            var roomOk = 0
            messages.forEach { message ->
                val requiredEpoch = message.attachmentEnc?.epoch
                val ok = epochs.isNotEmpty() && (requiredEpoch == null || requiredEpoch in epochs)
                if (ok) roomOk++
            }
            encrypted += messages.size
            decryptable += roomOk
            if (roomOk < messages.size) withoutKeys.add(room.name.ifBlank { room.id })
        }
        return KeyHealthReport(
            identityUsable = identityUsable,
            decryptableMessages = decryptable,
            encryptedMessages = encrypted,
            roomsWithoutKeys = withoutKeys,
        )
    }

    /** Epochs of [roomId] whose stored key actually parses on this device. */
    fun usableEpochs(roomId: String): Set<Int> {
        val stored = secrets.read(roomKeyKey(namespace, roomId)) ?: return emptySet()
        return parseEpochKeys(stored).filter { (epoch, blob) ->
            runCatching { RoomKey.fromSerializedKeysetBase64(epoch, blob) }.isSuccess
        }.keys
    }

    /** Rooms the cache knows about — the picker for "指定会话". */
    fun availableRooms(): List<CachedRoom> = repository.rooms()

    // -- Payload codec --------------------------------------------------------

    /**
     * Binary payload (never written to disk in the clear).
     *
     * ```
     * i32 magic 'ABK1' | u8 payloadVersion
     * u8 kind | str appVersion | str accountId | str accountNickname
     * str serverLabel | i64 createdAtMillis | str metadata (nullable)
     * str identityKeysetBase64 (nullable)
     * i32 roomKeyCount | { str roomId, str vault }
     * i32 roomCount    | { room record }
     * i32 messageCount | { message record }
     * ```
     *
     * Strings are `i32 length` (UTF-8 bytes, -1 = null), integers big-endian.
     * Length-prefixed fields keep the codec binary-safe (no escaping rules) and
     * free of `org.json`, which is what makes the round-trip unit-testable.
     */
    private fun encodePayload(bundle: BackupBundle): ByteArray {
        val out = PayloadWriter()
        out.i32(PAYLOAD_MAGIC)
        out.u8(PAYLOAD_VERSION)
        out.u8(bundle.kind.ordinal)
        out.str(bundle.appVersion)
        out.str(bundle.accountId)
        out.str(bundle.accountNickname)
        out.str(bundle.serverLabel)
        out.i64(bundle.createdAtMillis)
        out.str(bundle.metadataText)
        out.str(bundle.identityKeysetBase64)
        out.i32(bundle.roomKeys.size)
        bundle.roomKeys.forEach { (roomId, vault) ->
            out.str(roomId)
            out.str(vault)
        }
        out.i32(bundle.rooms.size)
        bundle.rooms.forEach { room -> writeRoom(out, room) }
        out.i32(bundle.messages.size)
        bundle.messages.forEach { message -> writeMessage(out, message) }
        return out.toByteArray()
    }

    private fun decodePayload(payload: ByteArray, strings: Strings): BackupBundle {
        val input = PayloadReader(payload, strings)
        if (input.i32() != PAYLOAD_MAGIC) throw BackupFormatException(strings.backupPayloadBadMagic)
        val version = input.u8()
        if (version < 1 || version > PAYLOAD_VERSION) {
            throw BackupFormatException(strings.backupPayloadVersionUnsupported(version))
        }
        val kind = BackupKind.entries.getOrNull(input.u8())
            ?: throw BackupFormatException(strings.backupPayloadBadKind)
        val appVersion = input.str().orEmpty()
        val accountId = input.str().orEmpty()
        val accountNickname = input.str().orEmpty()
        val serverLabel = input.str().orEmpty()
        val createdAtMillis = input.i64()
        val metadataText = input.str()
        val identity = input.str()
        val roomKeyCount = input.count()
        val roomKeys = LinkedHashMap<String, String>()
        repeat(roomKeyCount) {
            val roomId = input.str().orEmpty()
            val vault = input.str().orEmpty()
            if (roomId.isNotBlank() && vault.isNotBlank()) roomKeys[roomId] = vault
        }
        val roomCount = input.count()
        val rooms = ArrayList<CachedRoom>(roomCount)
        repeat(roomCount) { rooms.add(readRoom(input)) }
        val messageCount = input.count()
        val messages = ArrayList<CachedMessage>(messageCount)
        repeat(messageCount) { messages.add(readMessage(input, version)) }
        input.expectEnd()
        return BackupBundle(
            kind = kind,
            appVersion = appVersion,
            accountId = accountId,
            accountNickname = accountNickname,
            serverLabel = serverLabel,
            createdAtMillis = createdAtMillis,
            metadataText = metadataText,
            identityKeysetBase64 = identity,
            roomKeys = roomKeys,
            rooms = rooms,
            messages = messages,
        )
    }

    private fun writeRoom(out: PayloadWriter, room: CachedRoom) {
        out.str(room.id)
        out.str(room.name)
        out.str(room.kind)
        out.i32(room.members.size)
        room.members.forEach { member ->
            out.str(member.id)
            out.str(member.nickname)
            out.str(member.role)
            out.bool(member.online)
            out.bool(member.deleted)
        }
        out.str(room.createdAt)
        out.i64(room.lastReadSeq)
        out.bool(room.muted)
        out.i64(room.lastMessageAtMillis)
        out.str(room.description)
        out.str(room.creatorId)
        out.str(room.role)
        out.i32(permissionsBits(room.defaultPermissions))
        out.bool(room.joinApproval)
    }

    private fun readRoom(input: PayloadReader): CachedRoom {
        val id = input.str().orEmpty()
        val name = input.str().orEmpty()
        val kind = input.str().orEmpty()
        val memberCount = input.count()
        val members = ArrayList<RoomMember>(memberCount)
        repeat(memberCount) {
            members.add(
                RoomMember(
                    id = input.str().orEmpty(),
                    nickname = input.str().orEmpty(),
                    role = input.str().orEmpty().ifBlank { RoomMember.ROLE_MEMBER },
                    online = input.bool(),
                    deleted = input.bool(),
                ),
            )
        }
        return CachedRoom(
            id = id,
            name = name,
            kind = kind,
            members = members,
            createdAt = input.str(),
            lastReadSeq = input.i64(),
            muted = input.bool(),
            lastMessageAtMillis = input.i64(),
            description = input.str().orEmpty(),
            creatorId = input.str().orEmpty(),
            role = input.str().orEmpty().ifBlank { RoomMember.ROLE_MEMBER },
            defaultPermissions = permissionsFromBits(input.i32()),
            joinApproval = input.bool(),
        )
    }

    private fun writeMessage(out: PayloadWriter, message: CachedMessage) {
        out.str(message.id)
        out.str(message.roomId)
        out.i64(message.seq)
        out.str(message.senderId)
        out.str(message.senderName)
        out.str(message.text)
        out.str(message.replyToId)
        out.str(message.replyToSender)
        out.str(message.replyToText)
        out.str(message.forwardedFrom)
        out.bool(message.pinned)
        out.bool(message.edited)
        out.str(message.createdAt)
        out.i64(message.createdAtMillis)
        out.str(message.clientMsgId)
        out.str(message.kind)
        out.str(message.attachmentId)
        out.bool(message.encrypted)
        out.bool(message.notEncrypted)
        out.bool(message.decryptFailed)
        out.str(message.status.name)
        out.str(message.fileName)
        out.str(message.fileMime)
        out.i64(message.fileSize)
        val attachment = message.attachmentEnc
        if (attachment == null) {
            out.bool(false)
        } else {
            out.bool(true)
            out.i32(attachment.version)
            out.str(attachment.alg)
            out.i32(attachment.epoch)
            out.str(attachment.name)
            out.i64(attachment.size)
            out.str(attachment.mime)
            out.i64(attachment.durationMs)
        }
        out.bool(message.attachmentFailed)
        out.i64(message.durationMs)
        // v2（0.1.13）：名片。有卡片资料就写 5 项；没有就是 false（一个字节也不多）。
        val card = message.cardUser
        out.bool(card != null)
        if (card != null) {
            out.str(card.id)
            out.str(card.nickname)
            out.i64(card.uid ?: 0L)
            out.str(card.avatarId)
            out.str(card.avatarUrl)
        }
        out.str(message.cardUserId)
    }

    /**
     * 一条消息。[payloadVersion] 用来决定末尾的名片字段读不读：v1 的老备份没有那段，
     * 读它会把后面一条消息的字节当自己的（`expectEnd` 也会炸），所以必须按版本分支。
     */
    private fun readMessage(input: PayloadReader, payloadVersion: Int): CachedMessage {
        val id = input.str().orEmpty()
        val roomId = input.str().orEmpty()
        val seq = input.i64()
        val senderId = input.str().orEmpty()
        val senderName = input.str().orEmpty()
        val text = input.str().orEmpty()
        val replyToId = input.str()
        val replyToSender = input.str()
        val replyToText = input.str()
        val forwardedFrom = input.str()
        val pinned = input.bool()
        val edited = input.bool()
        val createdAt = input.str()
        val createdAtMillis = input.i64()
        val clientMsgId = input.str()
        val kind = input.str()
        val attachmentId = input.str()
        val encrypted = input.bool()
        val notEncrypted = input.bool()
        val decryptFailed = input.bool()
        val statusName = input.str().orEmpty()
        val fileName = input.str()
        val fileMime = input.str()
        val fileSize = input.i64()
        val attachment = if (input.bool()) {
            AttachmentEnc(
                version = input.i32(),
                alg = input.str().orEmpty(),
                epoch = input.i32(),
                name = input.str().orEmpty(),
                size = input.i64(),
                mime = input.str().orEmpty(),
                durationMs = input.i64(),
            )
        } else {
            null
        }
        val attachmentFailed = input.bool()
        val durationMs = input.i64()
        // v2：名片（v1 的包没有这一段，读出来是 null = 按文本渲染，正是我们要的降级）。
        var cardUser: com.aegis.chat.net.CardUserDto? = null
        var cardUserId: String? = null
        if (payloadVersion >= 2) {
            if (input.bool()) {
                cardUser = com.aegis.chat.net.CardUserDto(
                    id = input.str().orEmpty(),
                    nickname = input.str().orEmpty(),
                    uid = input.i64().takeIf { it > 0L },
                    avatarId = input.str(),
                    avatarUrl = input.str(),
                )
            }
            cardUserId = input.str()
        }
        return CachedMessage(
            id = id,
            roomId = roomId,
            seq = seq,
            senderId = senderId,
            senderName = senderName,
            text = text,
            replyToId = replyToId,
            replyToSender = replyToSender,
            replyToText = replyToText,
            forwardedFrom = forwardedFrom,
            pinned = pinned,
            edited = edited,
            createdAt = createdAt,
            createdAtMillis = createdAtMillis,
            clientMsgId = clientMsgId,
            kind = kind,
            attachmentId = attachmentId,
            encrypted = encrypted,
            notEncrypted = notEncrypted,
            decryptFailed = decryptFailed,
            status = runCatching { MessageStatus.valueOf(statusName) }.getOrDefault(MessageStatus.Sent),
            fileName = fileName,
            fileMime = fileMime,
            fileSize = fileSize,
            attachmentEnc = attachment,
            attachmentFailed = attachmentFailed,
            durationMs = durationMs,
            cardUserId = cardUserId,
            cardUser = cardUser,
        )
    }

    private fun permissionsBits(permissions: RoomPermissions?): Int {
        if (permissions == null) return -1
        var bits = 0
        if (permissions.sendMessages) bits = bits or 1
        if (permissions.pinMessages) bits = bits or 2
        if (permissions.inviteUsers) bits = bits or 4
        if (permissions.kickUsers) bits = bits or 8
        if (permissions.changeInfo) bits = bits or 16
        if (permissions.deleteMessages) bits = bits or 32
        return bits
    }

    private fun permissionsFromBits(bits: Int): RoomPermissions? {
        if (bits < 0) return null
        return RoomPermissions(
            sendMessages = bits and 1 != 0,
            pinMessages = bits and 2 != 0,
            inviteUsers = bits and 4 != 0,
            kickUsers = bits and 8 != 0,
            changeInfo = bits and 16 != 0,
            deleteMessages = bits and 32 != 0,
        )
    }

    companion object {
        private const val PAYLOAD_MAGIC = 0x41424B31 // "ABK1"
        /**
         * 2 = 消息记录末尾多了名片字段（`cardUserId` + `cardUser` 快照）。
         *
         * 读侧按版本分支（`version >= 2` 才读那几项），所以 v1 的老备份照样能导入；
         * 写侧永远写最新版本。这就是"一条消息在备份里也不该丢掉它是名片"的代价。
         */
        private const val PAYLOAD_VERSION = 2

        /**
         * SecretStore keys owned by the E2EE layer. These mirror the *private*
         * helpers in `E2eeAccount` (`identity:$namespace`, `rooms:$namespace:$roomId`);
         * they are duplicated here because e2ee/ must not be modified for this
         * feature. A room key written under a different name would simply be
         * ignored by E2eeAccount, so the restore report verifies the result by
         * reading the values back through [keyHealth] instead of trusting the
         * write.
         */
        internal fun identityKey(namespace: String): String = "identity:$namespace"

        internal fun roomKeyKey(namespace: String, roomId: String): String = "rooms:$namespace:$roomId"

        /** `"1:<base64>;2:<base64>"` → epoch → base64 (same shape as RoomKeyVault). */
        internal fun parseEpochKeys(text: String?): Map<Int, String> {
            if (text.isNullOrBlank()) return emptyMap()
            val keys = LinkedHashMap<Int, String>()
            text.split(';').forEach { entry ->
                val separator = entry.indexOf(':')
                if (separator <= 0) return@forEach
                val epoch = entry.substring(0, separator).toIntOrNull() ?: return@forEach
                val blob = entry.substring(separator + 1)
                if (epoch >= 1 && blob.isNotBlank()) keys[epoch] = blob
            }
            return keys
        }
    }
}

/** Which conversations an archive covers. */
enum class BackupScope {
    AllSessions,
    Selected,
    KeysOnly,
    ;

    val label: String get() = when (this) {
        AllSessions -> stringsNow().backupScopeAllLabel
        Selected -> stringsNow().backupScopeSelectedLabel
        KeysOnly -> stringsNow().backupScopeKeysOnlyLabel
    }

    val hint: String get() = when (this) {
        AllSessions -> stringsNow().backupScopeAllHint
        Selected -> stringsNow().backupScopeSelectedHint
        KeysOnly -> stringsNow().backupScopeKeysOnlyHint
    }
}

/** One archive held in memory, with the header it came from. */
class BackupBundle(
    val kind: BackupKind,
    val appVersion: String,
    val accountId: String,
    val accountNickname: String,
    val serverLabel: String,
    val createdAtMillis: Long,
    val metadataText: String?,
    val identityKeysetBase64: String?,
    /** roomId → `"epoch:base64"` vault string (exactly what SecretStore holds). */
    val roomKeys: Map<String, String>,
    val rooms: List<CachedRoom>,
    val messages: List<CachedMessage>,
    val header: BackupCrypto.Header? = null,
) {
    /** Attaches the container header (used by the read path only). */
    fun copyWithHeader(value: BackupCrypto.Header): BackupBundle = BackupBundle(
        kind = kind,
        appVersion = appVersion,
        accountId = accountId,
        accountNickname = accountNickname,
        serverLabel = serverLabel,
        createdAtMillis = createdAtMillis,
        metadataText = metadataText,
        identityKeysetBase64 = identityKeysetBase64,
        roomKeys = roomKeys,
        rooms = rooms,
        messages = messages,
        header = value,
    )
}

/** What the confirm dialog shows before a merge writes anything. */
data class ImportPreview(
    val kind: BackupKind,
    val roomCount: Int,
    val messageCount: Int,
    val roomKeyCount: Int,
    val hasIdentity: Boolean,
    val accountId: String,
    val accountNickname: String,
    val exportedAtMillis: Long,
    val appVersion: String,
    /** True when the archive came from another account (merge still allowed). */
    val accountMismatch: Boolean,
    val metadataText: String? = null,
)

/**
 * Preview of [bundle] for [currentAccountId].
 *
 * Free function (not only a method) so the UI can preview an already-opened
 * archive without re-deriving the key or holding an [AegisBackup] instance.
 */
fun importPreviewOf(bundle: BackupBundle, currentAccountId: String): ImportPreview = ImportPreview(
    kind = bundle.kind,
    roomCount = bundle.rooms.size,
    messageCount = bundle.messages.size,
    roomKeyCount = bundle.roomKeys.size,
    hasIdentity = bundle.identityKeysetBase64 != null,
    accountId = bundle.accountId,
    accountNickname = bundle.accountNickname,
    exportedAtMillis = bundle.createdAtMillis,
    appVersion = bundle.appVersion,
    accountMismatch = bundle.accountId.isNotBlank() && bundle.accountId != currentAccountId,
    metadataText = bundle.metadataText,
)

/** Result of folding an archive into the local cache. */
data class MergeReport(
    val insertedRooms: Int,
    val existingRooms: Int,
    val insertedMessages: Int,
    val updatedMessages: Int,
    val skippedDuplicates: Int,
    val skippedKeptLocal: Int,
    val skippedOrphans: Int,
    val bundleRooms: Int,
    val bundleMessages: Int,
) {
    val changed: Boolean get() = insertedRooms > 0 || insertedMessages > 0 || updatedMessages > 0
}

/** How much of the cached history this device can open right now. */
data class KeyHealthReport(
    val identityUsable: Boolean,
    val decryptableMessages: Int,
    val encryptedMessages: Int,
    val roomsWithoutKeys: List<String>,
) {
    val ratioLabel: String
        get() = stringsNow().keyHealthRatio(decryptableMessages, encryptedMessages)

    /**
     * The cache keeps *decrypted* text, so this is a capability report (per
     * message: does its conversation's key exist here), not a re-decryption.
     */
    val note: String
        get() = if (encryptedMessages == 0) {
            stringsNow().keyHealthNoteNoEncrypted
        } else {
            stringsNow().keyHealthNoteMethod
        }
}

/** Result of "恢复密钥". */
data class KeyRestoreReport(
    val identityRestored: Boolean,
    val roomKeysRestored: Int,
    val health: KeyHealthReport,
)

/** Everything [AegisBackup] needs from the offline cache (implemented by [ChatCache]). */
interface BackupRepository {
    fun rooms(): List<CachedRoom>
    fun messages(roomId: String): List<CachedMessage>
    fun saveRooms(rooms: List<CachedRoom>)
    fun saveMessages(messages: List<CachedMessage>)
    fun setLastReadSeq(roomId: String, seq: Long)
}

/**
 * [BackupRepository] on top of the real offline cache.
 *
 * `ChatCache.saveRooms` is an *authoritative replace* (it deletes rooms that are
 * missing from the list), so it is always handed the full current list plus the
 * imported rooms — never a single row.
 */
class ChatCacheBackupRepository(private val cache: ChatCache) : BackupRepository {

    override fun rooms(): List<CachedRoom> = cache.loadRooms()

    override fun messages(roomId: String): List<CachedMessage> = cache.loadMessages(roomId)

    override fun saveRooms(rooms: List<CachedRoom>) {
        val merged = LinkedHashMap<String, CachedRoom>()
        cache.loadRooms().forEach { merged[it.id] = it }
        rooms.forEach { merged.putIfAbsent(it.id, it) }
        cache.saveRooms(merged.values.map { it.toRoomDto() })
    }

    override fun saveMessages(messages: List<CachedMessage>) = cache.saveMessages(messages)

    override fun setLastReadSeq(roomId: String, seq: Long) = cache.setLastReadSeq(roomId, seq)
}

// ---------------------------------------------------------------------------
// Length-prefixed payload writer / reader.
// ---------------------------------------------------------------------------

private class PayloadWriter {
    private val out = java.io.ByteArrayOutputStream(64 * 1024)

    fun u8(value: Int) {
        out.write(value and 0xFF)
    }

    fun bool(value: Boolean) = u8(if (value) 1 else 0)

    fun i32(value: Int) {
        out.write((value ushr 24) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    fun i64(value: Long) {
        for (shift in 56 downTo 0 step 8) out.write(((value ushr shift) and 0xFFL).toInt())
    }

    fun str(value: String?) {
        if (value == null) {
            i32(-1)
            return
        }
        val bytes = value.toByteArray(Charsets.UTF_8)
        i32(bytes.size)
        out.write(bytes)
    }

    fun toByteArray(): ByteArray = out.toByteArray()
}

private class PayloadReader(
    private val data: ByteArray,
    private val strings: Strings = stringsNow(),
) {
    private var position = 0

    fun u8(): Int {
        if (position >= data.size) throw BackupFormatException(strings.backupPayloadTruncated)
        return data[position++].toInt() and 0xFF
    }

    fun bool(): Boolean = u8() != 0

    fun i32(): Int {
        var value = 0
        repeat(4) { value = (value shl 8) or u8() }
        return value
    }

    fun i64(): Long {
        var value = 0L
        repeat(8) { value = (value shl 8) or u8().toLong() }
        return value
    }

    /** Record count; bounded so a crafted archive cannot make us allocate 2 GB. */
    fun count(): Int {
        val value = i32()
        if (value < 0 || value > MAX_RECORDS) {
            throw BackupFormatException(strings.backupPayloadBadCount(value))
        }
        return value
    }

    fun str(): String? {
        val length = i32()
        if (length == -1) return null
        if (length < 0 || length > MAX_STRING_BYTES) {
            throw BackupFormatException(strings.backupPayloadBadStringLength(length))
        }
        if (position + length > data.size) throw BackupFormatException(strings.backupPayloadTruncated)
        val text = String(data, position, length, Charsets.UTF_8)
        position += length
        return text
    }

    fun expectEnd() {
        if (position != data.size) {
            throw BackupFormatException(strings.backupPayloadTrailingBytes(data.size - position))
        }
    }

    private companion object {
        const val MAX_RECORDS = 500_000
        const val MAX_STRING_BYTES = 8 * 1024 * 1024
    }
}
