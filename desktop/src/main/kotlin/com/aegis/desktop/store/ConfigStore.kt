package com.aegis.desktop.store

import com.aegis.desktop.net.AegisJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.PosixFilePermission

/** One server the user has added (`地址` + last account that logged into it). */
@Serializable
data class SavedServer(
    val baseUrl: String,
    val label: String = "",
    val nickname: String = "",
    val userId: String = "",
    val token: String = "",
)

/** Whole on-disk app state in `~/.config/aegis/config.json`. */
@Serializable
data class AppConfig(
    val version: Int = 1,
    val servers: List<SavedServer> = emptyList(),
    val activeBaseUrl: String = "",
    val accent: String = "Teal",
    val nightMode: String = "System",
    /** Last conversation this window had open, so a restart lands back on it. */
    val lastRoomId: String = "",
)

/**
 * Small JSON config store in the XDG config dir (`~/.config/aegis/`).
 *
 * The Android client keeps this in SharedPreferences + Keystore; on the desktop
 * the equivalent is one 0600 JSON file. Tokens are per server so switching
 * servers keeps every session.
 */
object ConfigStore {
    private val dir: Path = Paths.get(
        System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() } ?: (System.getProperty("user.home") + "/.config"),
        "aegis",
    )
    private val configFile: Path = dir.resolve("config.json")

    fun baseDir(): Path = dir

    fun load(): AppConfig {
        if (!Files.exists(configFile)) return AppConfig()
        return runCatching {
            AegisJson.decodeFromString(AppConfig.serializer(), Files.readString(configFile))
        }.getOrElse { AppConfig() }
    }

    fun save(config: AppConfig) {
        ensureDir()
        val temp = dir.resolve("config.json.tmp")
        Files.writeString(temp, AegisJson.encodeToString(config))
        runCatching { Files.move(temp, configFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
            .onFailure { Files.writeString(configFile, AegisJson.encodeToString(config)) }
        restrict(configFile)
    }

    /** One server entry by base URL, or null. */
    fun find(config: AppConfig, baseUrl: String): SavedServer? =
        config.servers.firstOrNull { it.baseUrl == baseUrl }

    /** Inserts/replaces a server entry, keeping the list order stable. */
    fun upsert(config: AppConfig, server: SavedServer): AppConfig {
        val existing = config.servers.indexOfFirst { it.baseUrl == server.baseUrl }
        val servers = config.servers.toMutableList()
        if (existing >= 0) servers[existing] = server else servers.add(server)
        return config.copy(servers = servers, activeBaseUrl = server.baseUrl)
    }

    fun remove(config: AppConfig, baseUrl: String): AppConfig {
        val servers = config.servers.filterNot { it.baseUrl == baseUrl }
        val active = if (config.activeBaseUrl == baseUrl) servers.firstOrNull()?.baseUrl.orEmpty() else config.activeBaseUrl
        return config.copy(servers = servers, activeBaseUrl = active)
    }

    /** A stable, filesystem-safe namespace for per-account secrets. */
    fun namespace(baseUrl: String, userId: String): String {
        val raw = "$baseUrl|$userId"
        val safe = raw.map { if (it.isLetterOrDigit() || it == '-' || it == '_' || it == '.') it else '_' }
        val hash = raw.hashCode().toUInt().toString(16)
        return safe.joinToString("").take(48) + "-" + hash
    }

    internal fun ensureDir() {
        if (!Files.exists(dir)) Files.createDirectories(dir)
        restrict(dir)
    }

    private fun restrict(path: Path) {
        runCatching {
            Files.setPosixFilePermissions(
                path,
                if (Files.isDirectory(path)) {
                    setOf(
                        PosixFilePermission.OWNER_READ,
                        PosixFilePermission.OWNER_WRITE,
                        PosixFilePermission.OWNER_EXECUTE,
                    )
                } else {
                    setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)
                },
            )
        }
    }
}
