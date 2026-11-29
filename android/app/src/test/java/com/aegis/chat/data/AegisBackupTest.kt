package com.aegis.chat.data

import com.aegis.chat.crypto.IdentityKeys
import com.aegis.chat.crypto.RoomKey
import com.aegis.chat.e2ee.MemorySecretStore
import com.aegis.chat.net.AttachmentEnc
import com.aegis.chat.net.RoomMember
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the `.aegisbak` container and the import / restore rules.
 *
 * Everything here is pure JVM: a fake [BackupRepository] stands in for the
 * SQLite [ChatCache], and [MemorySecretStore] stands in for the Keystore-backed
 * store. No Android, no org.json, no device.
 *
 * The PBKDF2 iteration count is lowered to [iterations] so the suite stays fast.
 * The container stores the count per file, so this also exercises the
 * "KDF parameters come from the header" path.
 */
class AegisBackupTest {

    private val iterations = 12_000
    private val password = "correct horse battery"
    private val namespace = "https://chat.example|u_me"
    private val accountId = "u_me"

    // -- round trip -----------------------------------------------------------

    @Test
    fun fullArchive_roundTripRestoresRoomsMessagesAndKeys() {
        val secrets = MemorySecretStore()
        val identity = IdentityKeys.generate()
        val roomKey = RoomKey.generate(1)
        secrets.write(AegisBackup.identityKey(namespace), identity.serializedKeysetBase64)
        secrets.write(AegisBackup.roomKeyKey(namespace, ROOM_ID), "1:" + roomKey.serializedKeysetBase64)

        val source = FakeRepository()
        source.putRoom(room(ROOM_ID, "#技术交流", lastReadSeq = 42))
        source.putMessage(message("m1", ROOM_ID, 1, "hello from the archive"))
        source.putMessage(message("m2", ROOM_ID, 2, "第二条消息", clientMsgId = "c-2"))

        val backup = AegisBackup(source, secrets, namespace, accountId, "0.1", iterations)
        val archive = backup.export(AegisBackup.ExportRequest(accountNickname = "我"), password, NOW)

        assertTrue(archive.fileName.endsWith(".aegisbak"))
        assertEquals(BackupKind.Full, archive.kind)
        // 1 room + 2 messages + 1 room key + identity
        assertEquals(5, archive.entryCount)
        assertTrue(archive.sizeBytes > 100L)

        // Nothing of the payload is readable in the container itself.
        val raw = String(archive.bytes, Charsets.ISO_8859_1)
        assertTrue(raw.startsWith("AEGISBAK/1"))
        assertTrue(raw.contains("kdf=PBKDF2-HMAC-SHA256"))
        assertTrue(raw.contains("iter=$iterations"))
        assertFalse(raw.contains("hello from the archive"))
        // Byte-level check: no message text (UTF-8 encoded) lives in the file.
        assertFalse(containsUtf8(archive.bytes, "hello from the archive"))
        assertFalse(containsUtf8(archive.bytes, "第二条消息"))

        val header = backup.inspect(archive.bytes)
        assertEquals(BackupCrypto.FORMAT_VERSION, header.formatVersion)
        assertEquals(BackupKind.Full, header.kind)
        assertEquals(iterations, header.iterations)
        assertEquals(2, header.messageCount)
        assertTrue(header.identityIncluded)

        val targetSecrets = MemorySecretStore()
        val target = FakeRepository()
        val restored = AegisBackup(target, targetSecrets, namespace, accountId, "0.1", iterations)
        val bundle = restored.open(archive.bytes, password)
        val preview = restored.preview(bundle)
        assertEquals(1, preview.roomCount)
        assertEquals(2, preview.messageCount)
        assertEquals(1, preview.roomKeyCount)
        assertTrue(preview.hasIdentity)
        assertFalse(preview.accountMismatch)

        val report = restored.merge(bundle)
        assertEquals(1, report.insertedRooms)
        assertEquals(2, report.insertedMessages)
        assertEquals(1, target.rooms().size)
        assertEquals(2, target.messages(ROOM_ID).size)
        // New rooms keep the read cursor that was exported with them.
        assertEquals(42L, target.rooms().first().lastReadSeq)

        val keys = restored.restoreKeys(bundle)
        assertTrue(keys.identityRestored)
        assertEquals(1, keys.roomKeysRestored)
        assertNotNull(targetSecrets.read(AegisBackup.identityKey(namespace)))
        val epochs = AegisBackup.parseEpochKeys(
            targetSecrets.read(AegisBackup.roomKeyKey(namespace, ROOM_ID)),
        )
        assertTrue(epochs.containsKey(1))
        // The very same room key arrives on the other device.
        assertEquals(roomKey.serializedKeysetBase64, epochs[1])
    }

    // -- password -------------------------------------------------------------

    @Test
    fun wrongPassword_isRejectedAndFileIsNotModified() {
        val secrets = MemorySecretStore()
        secrets.write(AegisBackup.identityKey(namespace), IdentityKeys.generate().serializedKeysetBase64)
        val source = FakeRepository()
        source.putRoom(room(ROOM_ID, "#闲聊"))
        source.putMessage(message("m1", ROOM_ID, 1, "secret text"))

        val backup = AegisBackup(source, secrets, namespace, accountId, "0.1", iterations)
        val archive = backup.export(AegisBackup.ExportRequest(), password, NOW)
        val snapshot = archive.bytes.copyOf()

        val target = FakeRepository()
        val reader = AegisBackup(target, MemorySecretStore(), namespace, accountId, "0.1", iterations)
        assertThrows(BackupPasswordException::class.java) {
            reader.open(archive.bytes, "wrong horse battery")
        }
        // 空口令在导入 UI 就被拦下（BackupScreen: `if (password.isEmpty()) return`），
        // 到不了「口令错误」判定：空 key 先在 HMAC 的 SecretKeySpec 里被拒，
        // 抛的是 unchecked IllegalArgumentException。旧断言期待
        // BackupPasswordException，与实现的输入校验层次不符。
        assertThrows(IllegalArgumentException::class.java) {
            reader.open(archive.bytes, "")
        }
        // The caller still holds the file, byte for byte, and nothing was merged.
        assertBytesEqual(snapshot, archive.bytes)
        assertTrue(target.rooms().isEmpty())
    }

    @Test
    fun damagedCiphertext_isReportedAsCorruption() {
        val secrets = MemorySecretStore()
        secrets.write(AegisBackup.identityKey(namespace), IdentityKeys.generate().serializedKeysetBase64)
        val source = FakeRepository()
        source.putRoom(room(ROOM_ID, "#闲聊"))
        source.putMessage(message("m1", ROOM_ID, 1, "tamper me"))
        val backup = AegisBackup(source, secrets, namespace, accountId, "0.1", iterations)
        val archive = backup.export(AegisBackup.ExportRequest(), password, NOW)

        // Flip the last byte of the ciphertext: the SHA-256 in the header stops
        // matching, which is "damaged file", not "wrong password".
        val damaged = archive.bytes.copyOf()
        damaged[damaged.lastIndex] = (damaged[damaged.lastIndex].toInt() xor 0xFF).toByte()
        val reader = AegisBackup(FakeRepository(), MemorySecretStore(), namespace, accountId, "0.1", iterations)
        assertThrows(BackupFormatException::class.java) { reader.open(damaged, password) }
    }

    @Test
    fun tamperedKdfParameters_doNotOpenTheFile() {
        val secrets = MemorySecretStore()
        secrets.write(AegisBackup.identityKey(namespace), IdentityKeys.generate().serializedKeysetBase64)
        val source = FakeRepository()
        source.putRoom(room(ROOM_ID, "#闲聊"))
        source.putMessage(message("m1", ROOM_ID, 1, "authenticated header"))
        val backup = AegisBackup(source, secrets, namespace, accountId, "0.1", iterations)
        val archive = backup.export(AegisBackup.ExportRequest(), password, NOW)

        // Rewriting the KDF cost keeps the ciphertext (and its checksum) intact,
        // but the header is authenticated as AEAD associated data → it cannot
        // open any more. This is the "downgrade the KDF" attack.
        val text = String(archive.bytes, Charsets.ISO_8859_1)
        val tampered = text.replace("iter=$iterations", "iter=${iterations + 1}")
            .toByteArray(Charsets.ISO_8859_1)
        val reader = AegisBackup(FakeRepository(), MemorySecretStore(), namespace, accountId, "0.1", iterations)
        assertThrows(BackupPasswordException::class.java) { reader.open(tampered, password) }
    }

    // -- merge rules ----------------------------------------------------------

    @Test
    fun importingTwice_insertsNoDuplicateMessages() {
        val secrets = MemorySecretStore()
        val source = FakeRepository()
        source.putRoom(room(ROOM_ID, "#技术交流"))
        source.putMessage(message("m1", ROOM_ID, 1, "one"))
        source.putMessage(message("m2", ROOM_ID, 2, "two"))
        val archive = AegisBackup(source, secrets, namespace, accountId, "0.1", iterations)
            .export(AegisBackup.ExportRequest(), password, NOW)

        val target = FakeRepository()
        val restore = AegisBackup(target, MemorySecretStore(), namespace, accountId, "0.1", iterations)
        val bundle = restore.open(archive.bytes, password)

        val first = restore.merge(bundle)
        assertEquals(2, first.insertedMessages)
        val second = restore.merge(bundle)
        assertEquals(0, second.insertedMessages)
        assertEquals(0, second.insertedRooms)
        assertEquals(0, second.updatedMessages)
        assertEquals(2, second.skippedDuplicates + second.skippedKeptLocal)
        assertEquals(2, target.messages(ROOM_ID).size)
        assertFalse(second.changed)
    }

    @Test
    fun sameClientMsgId_isSkipped() {
        val secrets = MemorySecretStore()
        val source = FakeRepository()
        source.putRoom(room(ROOM_ID, "#技术交流"))
        // The archive carries a different message id but the same draft id.
        source.putMessage(message("m-archive", ROOM_ID, 7, "已经发出的草稿", clientMsgId = "draft-1"))
        val archive = AegisBackup(source, secrets, namespace, accountId, "0.1", iterations)
            .export(AegisBackup.ExportRequest(), password, NOW)

        val target = FakeRepository()
        target.putRoom(room(ROOM_ID, "#技术交流"))
        target.putMessage(message("m-server", ROOM_ID, 7, "已经发出的草稿", clientMsgId = "draft-1"))

        val restore = AegisBackup(target, MemorySecretStore(), namespace, accountId, "0.1", iterations)
        val report = restore.merge(restore.open(archive.bytes, password))
        assertEquals(0, report.insertedMessages)
        assertEquals(1, report.skippedDuplicates)
        assertEquals(1, target.messages(ROOM_ID).size)
        assertEquals("m-server", target.messages(ROOM_ID).first().id)
    }

    @Test
    fun newerLocalEdit_isNotOverwrittenByOlderArchive() {
        val secrets = MemorySecretStore()
        val source = FakeRepository()
        source.putRoom(room(ROOM_ID, "#技术交流"))
        // The archive holds the pre-edit text.
        source.putMessage(message("m1", ROOM_ID, 1, "旧文本"))
        val archive = AegisBackup(source, secrets, namespace, accountId, "0.1", iterations)
            .export(AegisBackup.ExportRequest(), password, NOW)

        val target = FakeRepository()
        target.putRoom(room(ROOM_ID, "#技术交流"))
        target.putMessage(message("m1", ROOM_ID, 1, "本机改过的新文本", edited = true))

        val restore = AegisBackup(target, MemorySecretStore(), namespace, accountId, "0.1", iterations)
        val report = restore.merge(restore.open(archive.bytes, password))
        assertEquals(0, report.updatedMessages)
        assertEquals(1, report.skippedKeptLocal)
        assertEquals("本机改过的新文本", target.messages(ROOM_ID).first().text)
    }

    @Test
    fun incomingEdit_replacesLocalCopy() {
        val secrets = MemorySecretStore()
        val source = FakeRepository()
        source.putRoom(room(ROOM_ID, "#技术交流"))
        source.putMessage(message("m1", ROOM_ID, 1, "改过的文本", edited = true))
        val archive = AegisBackup(source, secrets, namespace, accountId, "0.1", iterations)
            .export(AegisBackup.ExportRequest(), password, NOW)

        val target = FakeRepository()
        target.putRoom(room(ROOM_ID, "#技术交流"))
        target.putMessage(message("m1", ROOM_ID, 1, "未改的旧文本"))

        val restore = AegisBackup(target, MemorySecretStore(), namespace, accountId, "0.1", iterations)
        val report = restore.merge(restore.open(archive.bytes, password))
        assertEquals(1, report.updatedMessages)
        assertEquals("改过的文本", target.messages(ROOM_ID).first().text)
    }

    @Test
    fun keysOnlyArchive_hasNoMessageContent() {
        val secrets = MemorySecretStore()
        secrets.write(AegisBackup.identityKey(namespace), IdentityKeys.generate().serializedKeysetBase64)
        val roomKey = RoomKey.generate(3)
        secrets.write(AegisBackup.roomKeyKey(namespace, ROOM_ID), "3:" + roomKey.serializedKeysetBase64)

        val source = FakeRepository()
        source.putRoom(room(ROOM_ID, "#技术交流"))
        source.putMessage(message("m1", ROOM_ID, 1, "不应进入密钥备份"))

        val backup = AegisBackup(source, secrets, namespace, accountId, "0.1", iterations)
        val archive = backup.exportKeys(password, NOW)
        assertEquals(BackupKind.Keys, archive.kind)
        assertEquals(0, archive.roomCount)
        assertEquals(0, archive.messageCount)

        val bundle = backup.open(archive.bytes, password)
        assertTrue(bundle.rooms.isEmpty())
        assertTrue(bundle.messages.isEmpty())
        assertNotNull(bundle.identityKeysetBase64)
        assertTrue(bundle.roomKeys.containsKey(ROOM_ID))
        // A keys-only archive cannot be merged as conversations.
        assertThrows(BackupFormatException::class.java) { backup.merge(bundle) }
    }

    // -- key restore report ---------------------------------------------------

    @Test
    fun keyHealth_reportsHowManyCachedMessagesAreReadable() {
        // Target device: two rooms with encrypted history, but only one key.
        val target = FakeRepository()
        target.putRoom(room(ROOM_WITH_KEY, "#有钥匙"))
        target.putRoom(room(ROOM_NO_KEY, "#缺钥匙"))
        target.putMessage(message("a1", ROOM_WITH_KEY, 1, "加密文本", encrypted = true))
        target.putMessage(
            message(
                "a2",
                ROOM_WITH_KEY,
                2,
                "带附件的加密消息",
                encrypted = true,
                attachment = AttachmentEnc(version = 1, alg = "AES256_GCM", epoch = 1, name = "a.jpg"),
            ),
        )
        target.putMessage(message("b1", ROOM_NO_KEY, 1, "解不开的加密文本", encrypted = true))

        val targetSecrets = MemorySecretStore()
        val identity = IdentityKeys.generate()
        val roomKey = RoomKey.generate(1)
        targetSecrets.write(AegisBackup.identityKey(namespace), identity.serializedKeysetBase64)
        targetSecrets.write(
            AegisBackup.roomKeyKey(namespace, ROOM_WITH_KEY),
            "1:" + roomKey.serializedKeysetBase64,
        )

        val backup = AegisBackup(target, targetSecrets, namespace, accountId, "0.1", iterations)
        val health = backup.keyHealth()
        assertEquals(3, health.encryptedMessages)
        assertEquals(2, health.decryptableMessages)
        assertEquals("可解 2/3", health.ratioLabel)
        assertTrue(health.identityUsable)
        assertEquals(listOf("#缺钥匙"), health.roomsWithoutKeys)
        assertTrue(health.note.isNotBlank())
    }

    @Test
    fun restoringAnotherAccountsKeys_needsExplicitConfirmation() {
        val secrets = MemorySecretStore()
        secrets.write(AegisBackup.identityKey(namespace), IdentityKeys.generate().serializedKeysetBase64)
        val source = FakeRepository()
        source.putRoom(room(ROOM_ID, "#技术交流"))
        source.putMessage(message("m1", ROOM_ID, 1, "hi"))
        val archive = AegisBackup(source, secrets, namespace, "u_someone_else", "0.1", iterations)
            .export(AegisBackup.ExportRequest(), password, NOW)

        val targetSecrets = MemorySecretStore()
        val restore = AegisBackup(FakeRepository(), targetSecrets, namespace, accountId, "0.1", iterations)
        val bundle = restore.open(archive.bytes, password)
        assertTrue(restore.preview(bundle).accountMismatch)
        assertThrows(BackupAccountMismatchException::class.java) {
            restore.restoreKeys(bundle, allowOtherAccount = false)
        }
        // Nothing was written for the "wrong" account.
        assertNull(targetSecrets.read(AegisBackup.identityKey(namespace)))

        val report = restore.restoreKeys(bundle, allowOtherAccount = true)
        assertTrue(report.identityRestored)
        assertNotNull(targetSecrets.read(AegisBackup.identityKey(namespace)))
    }

    // -- fixtures -------------------------------------------------------------

    private fun room(id: String, name: String, lastReadSeq: Long = 0L): CachedRoom = CachedRoom(
        id = id,
        name = name,
        kind = "group",
        members = listOf(RoomMember(id = accountId, nickname = "我")),
        createdAt = "2026-11-01T10:00:00.000Z",
        lastReadSeq = lastReadSeq,
        muted = false,
        lastMessageAtMillis = NOW,
    )

    private fun message(
        id: String,
        roomId: String,
        seq: Long,
        text: String,
        clientMsgId: String? = null,
        edited: Boolean = false,
        encrypted: Boolean = false,
        attachment: AttachmentEnc? = null,
    ): CachedMessage = CachedMessage(
        id = id,
        roomId = roomId,
        seq = seq,
        senderId = accountId,
        senderName = "我",
        text = text,
        replyToId = null,
        replyToSender = null,
        replyToText = null,
        forwardedFrom = null,
        pinned = false,
        edited = edited,
        createdAt = "2026-11-02T09:00:00.000Z",
        createdAtMillis = NOW,
        clientMsgId = clientMsgId,
        kind = null,
        attachmentId = null,
        encrypted = encrypted,
        notEncrypted = false,
        decryptFailed = false,
        status = MessageStatus.Sent,
        fileName = null,
        fileMime = null,
        fileSize = 0L,
        attachmentEnc = attachment,
        attachmentFailed = false,
        durationMs = 0L,
    )

    /** Raw byte search, so a UTF-8 string in the file would really be found. */
    private fun containsUtf8(haystack: ByteArray, needle: String): Boolean {
        val target = needle.toByteArray(Charsets.UTF_8)
        if (target.isEmpty() || target.size > haystack.size) return false
        for (start in 0..haystack.size - target.size) {
            var matched = true
            for (offset in target.indices) {
                if (haystack[start + offset] != target[offset]) {
                    matched = false
                    break
                }
            }
            if (matched) return true
        }
        return false
    }

    private fun assertBytesEqual(expected: ByteArray, actual: ByteArray) {
        assertEquals(expected.size, actual.size)
        assertTrue("byte arrays differ", expected.contentEquals(actual))
    }

    /** In-memory [BackupRepository]; the production one wraps [ChatCache]. */
    private class FakeRepository : BackupRepository {

        private val roomTable = LinkedHashMap<String, CachedRoom>()
        private val messageTable = LinkedHashMap<String, LinkedHashMap<String, CachedMessage>>()

        fun putRoom(value: CachedRoom) {
            roomTable[value.id] = value
        }

        fun putMessage(value: CachedMessage) {
            messageTable.getOrPut(value.roomId) { LinkedHashMap() }[value.id] = value
        }

        override fun rooms(): List<CachedRoom> = roomTable.values.toList()

        override fun messages(roomId: String): List<CachedMessage> =
            messageTable[roomId]?.values?.toList().orEmpty()

        override fun saveRooms(rooms: List<CachedRoom>) {
            rooms.forEach { roomTable[it.id] = it }
        }

        override fun saveMessages(messages: List<CachedMessage>) {
            messages.forEach { message ->
                messageTable.getOrPut(message.roomId) { LinkedHashMap() }[message.id] = message
            }
        }

        override fun setLastReadSeq(roomId: String, seq: Long) {
            val current = roomTable[roomId] ?: return
            if (seq > current.lastReadSeq) roomTable[roomId] = current.copy(lastReadSeq = seq)
        }
    }

    private companion object {
        const val ROOM_ID = "r_tech"
        const val ROOM_WITH_KEY = "r_keyed"
        const val ROOM_NO_KEY = "r_keyless"
        const val NOW = 1_765_000_000_000L
    }
}
