// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// XDG paths for the desktop host, in one place.
//
// Two things need them and they must agree:
//  - `DesktopPrefs` (the `Prefs` host interface) — one properties file per store;
//  - `LanguagePlatform` (an expect/actual) — the same `aegis_language` store the
//    Android client uses, so the shared `Lang` resolution reads one name on both
//    platforms.
//
// Deliberately the same directory tree `desktop/.../store/ConfigStore.kt` already
// owns `~/.config/aegis/config.json` in — the app's on-disk shape is
//   ~/.config/aegis/config.json          (servers, accent, night mode)
//   ~/.config/aegis/prefs/<store>.properties   (what SharedPreferences is on Android)
//   ~/.local/share/aegis/…               (attachments, avatars, backups)
//   ~/.cache/aegis/…                     (thumbnails, decoded originals)
// so a user who backs up `~/.config/aegis` keeps their settings.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.util.Properties

internal object DesktopStorage {

    private val home: String = System.getProperty("user.home").orEmpty()

    private fun xdg(envVar: String, fallback: String): Path {
        val base = System.getenv(envVar)?.takeIf { it.isNotBlank() } ?: "$home/$fallback"
        return Paths.get(base, "aegis")
    }

    /** `~/.config/aegis` · preferences (small, human-editable, worth backing up). */
    val configDir: Path get() = xdg("XDG_CONFIG_HOME", ".config")

    /** `~/.local/share/aegis` · attachments, avatars, exported backups. */
    val dataDir: Path get() = xdg("XDG_DATA_HOME", ".local/share")

    /** `~/.cache/aegis` · evictable decoded media. */
    val cacheDir: Path get() = xdg("XDG_CACHE_HOME", ".cache")

    fun prefsDir(): Path = configDir.resolve("prefs")

    /** Store names come from call sites (`aegis_language`, …) and are not trusted as filenames. */
    fun prefsFile(store: String): Path = prefsDir().resolve(sanitize(store) + ".properties")

    fun sanitize(store: String): String = buildString(store.length) {
        for (ch in store) {
            append(if (ch.isLetterOrDigit() || ch == '_' || ch == '-' || ch == '.') ch else '_')
        }
    }.ifBlank { "default" }

    fun loadPrefs(store: String): Properties {
        val properties = Properties()
        val file = prefsFile(store)
        if (!Files.isRegularFile(file)) return properties
        runCatching { Files.newBufferedReader(file).use { properties.load(it) } }
        return properties
    }

    /**
     * Writes atomically (temp + move): a half-written properties file would lose
     * every preference in that store, and this runs on ordinary setting changes.
     */
    fun savePrefs(store: String, properties: Properties) {
        runCatching {
            Files.createDirectories(prefsDir())
            val target = prefsFile(store)
            val temp = prefsDir().resolve(sanitize(store) + ".properties.tmp")
            Files.newBufferedWriter(temp).use { properties.store(it, null) }
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
