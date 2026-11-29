package com.aegis.desktop.e2ee

import com.aegis.desktop.crypto.Base64Codec
import com.aegis.desktop.crypto.EpochManager
import com.aegis.desktop.crypto.IdentityKeys
import com.aegis.desktop.crypto.RoomKey
import com.aegis.desktop.net.AegisJson
import com.aegis.desktop.store.ConfigStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.nio.file.Files
import java.nio.file.Path

/**
 * Per-account E2EE secrets on disk: the device identity keyset and the room-key
 * history.
 *
 * Layout: `~/.config/aegis/e2ee/<namespace>/identity.key` and
 * `.../<namespace>/rooms/<roomId>.json`. Files are chmod 0600. Android keeps the
 * same material behind the Keystore; on the desktop M1 the file is the trust
 * boundary (documented in the README).
 */
object E2eeStore {

    @Serializable
    private data class RoomKeysFile(val epochs: Map<Int, String> = emptyMap())

    private fun namespaceDir(baseUrl: String, accountId: String): Path {
        val dir = ConfigStore.baseDir()
            .resolve("e2ee")
            .resolve(ConfigStore.namespace(baseUrl, accountId))
        if (!Files.exists(dir)) Files.createDirectories(dir)
        return dir
    }

    fun loadIdentity(baseUrl: String, accountId: String): IdentityKeys? {
        val file = namespaceDir(baseUrl, accountId).resolve("identity.key")
        if (!Files.exists(file)) return null
        return runCatching {
            IdentityKeys.fromSerializedKeysetBase64(Files.readString(file).trim())
        }.getOrNull()
    }

    fun saveIdentity(baseUrl: String, accountId: String, identity: IdentityKeys) {
        val file = namespaceDir(baseUrl, accountId).resolve("identity.key")
        Files.writeString(file, identity.serializedKeysetBase64)
        restrict(file)
    }

    fun loadRoomKeys(baseUrl: String, accountId: String, roomId: String): EpochManager? {
        val file = roomFile(baseUrl, accountId, roomId)
        if (!Files.exists(file)) return null
        return runCatching {
            val parsed = AegisJson.decodeFromString(RoomKeysFile.serializer(), Files.readString(file))
            if (parsed.epochs.isEmpty()) null
            else EpochManager.fromSerializedKeysBase64(parsed.epochs)
        }.getOrNull()
    }

    fun saveRoomKeys(baseUrl: String, accountId: String, roomId: String, manager: EpochManager) {
        val file = roomFile(baseUrl, accountId, roomId)
        val parent = file.parent
        if (!Files.exists(parent)) Files.createDirectories(parent)
        val payload = RoomKeysFile(manager.exportKeysBase64())
        Files.writeString(file, AegisJson.encodeToString(payload))
        restrict(file)
    }

    private fun roomFile(baseUrl: String, accountId: String, roomId: String): Path {
        val safe = roomId.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }.joinToString("")
        return namespaceDir(baseUrl, accountId).resolve("rooms").resolve("$safe.json")
    }

    private fun restrict(path: Path) {
        runCatching {
            Files.setPosixFilePermissions(
                path,
                setOf(
                    java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                    java.nio.file.attribute.PosixFilePermission.OWNER_WRITE,
                ),
            )
        }
    }

    /** Decodes a base64 keyset safely (used by tests and the settings screen). */
    fun decodeKeysetBase64(text: String): ByteArray = Base64Codec.decode(text)
}
