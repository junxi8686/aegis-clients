// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// The seven host interfaces, implemented once for the desktop client.
//
// Design differences from the Android side, all deliberate:
//
//  - **Notifier**: there is no `Toast`. The implementations push into
//    `MutableSharedFlow`s that the desktop shell renders as a Compose
//    `SnackbarHost` / in-app banner (already available in Compose Multiplatform, no
//    Swing dialog). `println` keeps a trace for headless runs.
//  - **FileStore**: XDG dirs (`~/.local/share/aegis`, `~/.cache/aegis`), so
//    attachments end up where a Linux user expects them and `~/.config/aegis`
//    stays small enough to back up.
//  - **AudioPlayer**: `javax.sound.sampled.Clip`, which decodes WAV/AIFF/AU. Voice
//    notes are recorded as AAC/Opus, so `play` returning `null` is the *normal*
//    path for them today — the UI then offers "open externally" instead of a
//    silent dead button. (Adding an MP3/Ogg decoder is an S6 decision: it means a
//    native dependency.)
//  - **SysSettings**: only `openUrl` and `areNotificationsEnabled` mean anything;
//    the three Android settings pages are no-ops.
//  - **WindowController**: `setSecureContent` reports `false` (no desktop
//    equivalent for FLAG_SECURE); the title is set on the current frame.
//  - **NetworkGate**: always "unmetered" — an app-level Wi-Fi-only policy makes no
//    sense on a desktop, and pretending otherwise would block media for users on
//    a hotspot.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.awt.Desktop
import java.io.File
import java.net.URI
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip
import javax.sound.sampled.LineEvent

/**
 * Builds the desktop `AppEnv`.
 *
 * [notifier] and [window] are parameters because the host owns them: it keeps a
 * reference to show the toasts and to set the window title once the window exists.
 */
@Composable
fun rememberDesktopAppEnv(
    notifier: DesktopNotifier = remember { DesktopNotifier() },
    window: DesktopWindowController = remember { DesktopWindowController() },
): AppEnv {
    val prefs = remember { DesktopPrefs() }
    val files = remember { DesktopFileStore() }
    val audio = remember { DesktopAudioPlayer() }
    val sysSettings = remember { DesktopSysSettings() }
    val network = remember { DesktopNetworkGate() }
    return remember(prefs, notifier, files, audio, sysSettings, window, network) {
        AppEnv(prefs, notifier, files, audio, sysSettings, window, network)
    }
}

// ── Prefs ────────────────────────────────────────────────────────────────────

/**
 * One properties file per store under `~/.config/aegis/prefs/`.
 *
 * Cached in memory and written atomically (`DesktopStorage.savePrefs`), so a
 * setting change costs one small file write — the same cost class as
 * `SharedPreferences.apply()`.
 */
class DesktopPrefs : Prefs {

    private val cache = HashMap<String, java.util.Properties>()

    private fun properties(store: String): java.util.Properties = cache.getOrPut(store) {
        DesktopStorage.loadPrefs(store)
    }

    private fun mutate(store: String, change: (java.util.Properties) -> Unit) {
        synchronized(cache) {
            val properties = properties(store)
            change(properties)
            DesktopStorage.savePrefs(store, properties)
        }
    }

    override fun getString(store: String, key: String): String? =
        synchronized(cache) { properties(store).getProperty(key) }

    override fun putString(store: String, key: String, value: String?) {
        mutate(store) { if (value == null) it.remove(key) else it.setProperty(key, value) }
    }

    override fun getBoolean(store: String, key: String, defaultValue: Boolean): Boolean =
        synchronized(cache) { properties(store).getProperty(key)?.toBooleanStrictOrNull() } ?: defaultValue

    override fun putBoolean(store: String, key: String, value: Boolean) {
        mutate(store) { it.setProperty(key, value.toString()) }
    }

    override fun getInt(store: String, key: String, defaultValue: Int): Int =
        synchronized(cache) { properties(store).getProperty(key)?.toIntOrNull() } ?: defaultValue

    override fun putInt(store: String, key: String, value: Int) {
        mutate(store) { it.setProperty(key, value.toString()) }
    }

    override fun getLong(store: String, key: String, defaultValue: Long): Long =
        synchronized(cache) { properties(store).getProperty(key)?.toLongOrNull() } ?: defaultValue

    override fun putLong(store: String, key: String, value: Long) {
        mutate(store) { it.setProperty(key, value.toString()) }
    }

    override fun remove(store: String, key: String) {
        mutate(store) { it.remove(key) }
    }

    override fun clear(store: String) {
        mutate(store) { it.clear() }
    }
}

// ── Notifier ─────────────────────────────────────────────────────────────────

/**
 * In-app feedback channels for the desktop shell.
 *
 * [banners] carries `postNotification` (a background message / missed call),
 * [toasts] carries the transient messages the Android client shows as `Toast`.
 * Both are hot flows with `DROP_OLDEST`, so a UI that is not collecting yet (startup,
 * window minimised) can never block a caller.
 */
class DesktopNotifier : Notifier {

    data class Banner(val id: Int, val title: String, val body: String)

    private val _banners = MutableSharedFlow<Banner>(
        replay = 0,
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val banners: SharedFlow<Banner> = _banners.asSharedFlow()

    private val _toasts = MutableSharedFlow<String>(
        replay = 0,
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val toasts: SharedFlow<String> = _toasts.asSharedFlow()

    override fun postNotification(id: Int, title: String, body: String) {
        println("[aegis:$id] $title — $body")
        _banners.tryEmit(Banner(id, title, body))
    }

    override fun cancelNotification(id: Int) {
        // Nothing to cancel: the desktop shell dismisses the banner by id when it
        // renders it. Kept for interface symmetry with Android.
    }

    override fun toast(message: String) {
        _toasts.tryEmit(message)
    }

    override fun toastLong(message: String) {
        _toasts.tryEmit(message)
    }
}

// ── FileStore ────────────────────────────────────────────────────────────────

/** XDG data/cache dirs + `java.io.File`. */
class DesktopFileStore : FileStore {

    override val appDir: String = DesktopStorage.dataDir.toString()
    override val cacheDir: String = DesktopStorage.cacheDir.toString()

    override fun readBytes(path: String): ByteArray? = runCatching {
        val file = File(path)
        if (file.isFile) file.readBytes() else null
    }.getOrNull()

    override fun writeBytes(path: String, bytes: ByteArray): Boolean = runCatching {
        val file = File(path)
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
        true
    }.getOrDefault(false)

    override fun appendBytes(path: String, bytes: ByteArray): Boolean = runCatching {
        val file = File(path)
        file.parentFile?.mkdirs()
        file.appendBytes(bytes)
        true
    }.getOrDefault(false)

    override fun exists(path: String): Boolean = File(path).exists()

    override fun sizeOf(path: String): Long {
        val file = File(path)
        return if (file.isFile) file.length() else -1L
    }

    override fun delete(path: String): Boolean = runCatching { File(path).delete() }.getOrDefault(false)

    override fun list(dir: String): List<FileEntry> =
        File(dir).listFiles()?.map { child ->
            FileEntry(
                name = child.name,
                path = child.absolutePath,
                sizeBytes = if (child.isFile) child.length() else -1L,
                isDirectory = child.isDirectory,
            )
        } ?: emptyList()

    /**
     * `~/Downloads` when it exists (the idiom every Linux user checks first),
     * else `<cache>/exports`. Never the config dir — a backup must not be
     * mistaken for a setting.
     */
    override fun exportToUserVisible(bytes: ByteArray, fileName: String, mimeType: String): String? =
        runCatching {
            val home = System.getProperty("user.home").orEmpty()
            val downloads = File(home, "Downloads")
            val base = if (downloads.isDirectory) downloads else File(cacheDir, "exports")
            base.mkdirs()
            val target = File(base, fileName)
            target.writeBytes(bytes)
            target.absolutePath
        }.getOrNull()
}

// ── AudioPlayer ──────────────────────────────────────────────────────────────

/** `javax.sound.sampled.Clip`; `null` for formats the JDK cannot decode (see the header). */
class DesktopAudioPlayer : AudioPlayer {

    override fun play(path: String, onFinished: () -> Unit): AudioPlayer.Playback? {
        val file = File(path)
        if (!file.isFile) return null
        return runCatching<AudioPlayer.Playback?> {
            val stream = AudioSystem.getAudioInputStream(file)
            val clip = AudioSystem.getClip()
            try {
                clip.open(stream)
            } finally {
                runCatching { stream.close() }
            }
            val playback = ClipPlayback(clip)
            clip.addLineListener { event ->
                // STOP fires for pause as well; only report a real end-of-media.
                if (event.type == LineEvent.Type.STOP && playback.isAtEnd()) onFinished()
            }
            clip.start()
            playback
        }.getOrNull()
    }
}

private class ClipPlayback(private val clip: Clip) : AudioPlayer.Playback {

    fun isAtEnd(): Boolean = runCatching {
        clip.frameLength > 0 && clip.framePosition >= clip.frameLength
    }.getOrDefault(false)

    override val durationMillis: Long
        get() = runCatching { clip.microsecondLength / 1_000L }.getOrDefault(0L)

    override val positionMillis: Long
        get() = runCatching { clip.microsecondPosition / 1_000L }.getOrDefault(0L)

    override fun pause() {
        runCatching { clip.stop() }
    }

    override fun resume() {
        runCatching { clip.start() }
    }

    override fun seekTo(positionMillis: Long) {
        runCatching { clip.microsecondPosition = positionMillis.coerceAtLeast(0L) * 1_000L }
    }

    override fun stop() {
        runCatching { clip.stop() }
        runCatching { clip.close() }
    }
}

// ── SysSettings ──────────────────────────────────────────────────────────────

/** Only two of the five operations mean anything on a desktop; the rest are honest no-ops. */
class DesktopSysSettings : SysSettings {

    override fun openBatteryOptimizationSettings() {
        // No per-app battery policy on a desktop OS.
    }

    override fun openAppDetails() {
        // No app-details settings page; the shell's 关于 dialog is the equivalent.
    }

    override fun openNotificationSettings() {
        // Notifications are in-app banners (see DesktopNotifier).
    }

    override fun openUrl(url: String) {
        if (url.isBlank()) return
        runCatching {
            if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI(url))
        }
    }

    override fun areNotificationsEnabled(): Boolean = true
}

// ── WindowController ─────────────────────────────────────────────────────────

/**
 * Window title + a truthful "cannot protect this window".
 *
 * [frame] is assigned by the desktop host once its window exists
 * (`window.frame = composeWindow`); keeping it typed as `java.awt.Frame` avoids
 * depending on Compose's window class from shared code.
 */
class DesktopWindowController : WindowController {

    @Volatile
    var frame: java.awt.Frame? = null

    /** No screenshot protection API for a JVM window, so the UI must not claim one. */
    override fun setSecureContent(enabled: Boolean): Boolean = false

    override fun setWindowTitle(title: String) {
        frame?.title = title
    }

    override fun setLightStatusBarIcons(light: Boolean) {
        // No system bars on a desktop window.
    }
}

// ── NetworkGate ──────────────────────────────────────────────────────────────

/** Unmetered by definition: the app's Wi-Fi-only policy is a mobile concern. */
class DesktopNetworkGate : NetworkGate {
    override val isOnWifi: Boolean = true
    override val isMetered: Boolean = false
    override fun shouldLoadMedia(sizeBytes: Long): Boolean = true
}
