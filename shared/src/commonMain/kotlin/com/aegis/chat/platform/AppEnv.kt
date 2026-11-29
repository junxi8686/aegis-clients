// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// The seven things the shared UI needs that only a *host* can hand over.
//
// Why these are plain interfaces + one CompositionLocal instead of ten more
// `expect object`s:
//
//  - The Android side needs a `Context` (SharedPreferences, NotificationManager,
//    MediaPlayer, ConnectivityManager, Window). The desktop side needs none of
//    those; it needs AWT handles. An `expect object` would have to grow a
//    context parameter in its common signature — which common call sites cannot
//    produce — or hide a mutable global inside `androidMain` (the exact thing
//    that makes a UI layer untestable).
//  - Hosts must be able to *substitute* an implementation: Robolectric
//    screenshot tests want a fake `Prefs`/`Notifier`, the desktop preview wants
//    a no-op `AudioPlayer`. A `CompositionLocal` gives that for free and lets a
//    single `CompositionLocalProvider` wire the whole app.
//
// The consequence is deliberate: every call site reads `LocalAppEnv.current`
// (usually via `rememberAppEnv()`), never a global object. When a shared
// composable needs "toast", it asks the environment — it never imports
// `android.widget.Toast`.
//
// The *pure platform facts* (time, uuid, image codec, QR, URI, locale, animation
// scale, app version) stay `expect/actual` in the sibling files: they are total
// functions with no host state.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Everything shared UI needs from its host, in one value.
 *
 * One local (instead of seven) keeps host wiring to a single call in
 * `MainActivity` / desktop `main()`, and lets tests override exactly one field
 * with `env.copy(prefs = fakePrefs)`.
 */
data class AppEnv(
    val prefs: Prefs,
    val notifier: Notifier,
    val files: FileStore,
    val audio: AudioPlayer,
    val sysSettings: SysSettings,
    val window: WindowController,
    val network: NetworkGate,
)

/**
 * `null` (not `error(...)`) on purpose: a missing provider must not crash the
 * screenshot tests that render a screen in isolation. Composables that truly
 * cannot work without the host call [requireAppEnv]; the rest can degrade with
 * [rememberAppEnv] `?: return`.
 */
val LocalAppEnv = staticCompositionLocalOf<AppEnv?> { null }

/** The host environment, or `null` when this subtree runs without a host. */
@Composable
fun rememberAppEnv(): AppEnv? = LocalAppEnv.current

/**
 * The host environment, or an [IllegalStateException] naming the missing wire-up.
 *
 * Use it in code that has no sensible degraded behaviour (saving a draft, an
 * explicit "copy/save" action a user just triggered). Never in `composable`
 * rendering paths — see the KDoc on [LocalAppEnv].
 */
@Composable
fun requireAppEnv(): AppEnv = LocalAppEnv.current
    ?: error("AppEnv not provided: wrap the UI in ProvideAppEnv(AppEnv(...)) { … }")

/** Wires [env] for the subtree. Call once, at the root of each host's `setContent`. */
@Composable
fun ProvideAppEnv(env: AppEnv, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalAppEnv provides env, content = content)
}

// ---------------------------------------------------------------------------
// 1. Prefs — the替身 for the 12 `getSharedPreferences(...)` call sites
// ---------------------------------------------------------------------------

/**
 * Key/value storage, one named [store] per feature (Android: one
 * `SharedPreferences` file each; desktop: one properties file each).
 *
 * `store` is part of the key on purpose: the Android app already has
 * `aegis_language`, `aegis_data_saver`, `aegis_appearance`, … and merging them
 * would silently change the file layout that existing installs read.
 */
interface Prefs {
    fun getString(store: String, key: String): String?
    fun putString(store: String, key: String, value: String?)

    fun getBoolean(store: String, key: String, defaultValue: Boolean = false): Boolean
    fun putBoolean(store: String, key: String, value: Boolean)

    fun getInt(store: String, key: String, defaultValue: Int = 0): Int
    fun putInt(store: String, key: String, value: Int)

    fun getLong(store: String, key: String, defaultValue: Long = 0L): Long
    fun putLong(store: String, key: String, value: Long)

    /** Drops one key. Used by "reset this setting". */
    fun remove(store: String, key: String)

    /** Drops the whole [store] (logout / 清空本地数据). */
    fun clear(store: String)
}

// ---------------------------------------------------------------------------
// 2. Notifier — 28 Toast call sites + the encrypted-message notification
// ---------------------------------------------------------------------------

/**
 * User-visible feedback: a system notification (background message, missed call)
 * or a transient message (the 28 `Toast.makeText` call sites).
 *
 * The two are one interface because they are one decision — "tell the user
 * something happened" — and because the desktop host has no `Toast`: it routes
 * [toast] into a Compose `SnackbarHost` it already owns.
 */
interface Notifier {
    /** Posts (or updates) a notification with [id]. [id] `0` = the app's default one. */
    fun postNotification(id: Int, title: String, body: String)

    /** Cancels the notification posted with [id]; no-op when it is not showing. */
    fun cancelNotification(id: Int)

    /** Short transient message (`Toast.LENGTH_SHORT`, ~2 s). */
    fun toast(message: String)

    /** Long transient message (`Toast.LENGTH_LONG`, ~3.5 s). */
    fun toastLong(message: String)
}

// ---------------------------------------------------------------------------
// 3. FileStore — media cache, avatars, voice notes, backups, logs
// ---------------------------------------------------------------------------

/** One directory entry, so call sites never see `java.io.File` / `NSFileManager`. */
data class FileEntry(
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val isDirectory: Boolean = false,
)

/**
 * Application-private storage plus the one "hand this to the user" operation.
 *
 * Paths are opaque strings: Android hands back `/data/user/0/…`, desktop
 * `~/.local/share/aegis/…`. Nothing in common code may parse them — the two
 * platforms differ on purpose and the only consumer that must understand them is
 * the host that produced them.
 */
interface FileStore {
    /** Private, backed-up storage (Android `filesDir`; desktop `$XDG_DATA_HOME/aegis`). */
    val appDir: String

    /** Evictable storage (Android `cacheDir`; desktop `$XDG_CACHE_HOME/aegis`). */
    val cacheDir: String

    /** Whole file, or `null` when it is missing / unreadable. */
    fun readBytes(path: String): ByteArray?

    /** Creates parent directories as needed. `false` on I/O failure. */
    fun writeBytes(path: String, bytes: ByteArray): Boolean

    /** Appends (the `AppLog` file). `false` on I/O failure. */
    fun appendBytes(path: String, bytes: ByteArray): Boolean

    fun exists(path: String): Boolean

    /** `-1` when the file does not exist. */
    fun sizeOf(path: String): Long

    fun delete(path: String): Boolean

    /** Direct children, files and directories, unsorted. Empty when [dir] is missing. */
    fun list(dir: String): List<FileEntry>

    /**
     * Copies [bytes] somewhere the user can reach outside the app (Android:
     * `getExternalFilesDir`/public export dir; desktop: `~/Downloads` when it
     * exists, else the cache dir). Returns the resulting path, or `null` on
     * failure.
     */
    fun exportToUserVisible(bytes: ByteArray, fileName: String, mimeType: String): String?
}

// ---------------------------------------------------------------------------
// 4. AudioPlayer — the 3 `MediaPlayer` uses in MessageActions
// ---------------------------------------------------------------------------

/**
 * One-shot audio playback for voice notes (and notification sounds).
 *
 * Android is `android.media.MediaPlayer`; desktop is `javax.sound.sampled.Clip`,
 * which only decodes WAV/AIFF/AU — [play] returning `null` is the honest answer
 * for an unsupported file, and the UI then offers "open externally" instead of
 * pretending to play.
 */
interface AudioPlayer {
    /**
     * Starts [path] and returns a handle for pause/seek/stop.
     *
     * [onFinished] is invoked once when playback reaches the end (never after an
     * explicit [Playback.stop]). Returns `null` when the file cannot be played.
     */
    fun play(path: String, onFinished: () -> Unit = {}): Playback?

    /** A playing (or paused) sound. Call [stop] to release the underlying decoder. */
    interface Playback {
        val durationMillis: Long
        val positionMillis: Long
        fun pause()
        fun resume()
        fun seekTo(positionMillis: Long)

        /** Stops and releases. Safe to call twice. */
        fun stop()
    }
}

// ---------------------------------------------------------------------------
// 5. SysSettings — the 18 system `Intent`s in SettingsTab / NotificationGuide
// ---------------------------------------------------------------------------

/**
 * The OS surfaces an app is allowed to open, plus the two notification
 * questions the settings screen asks.
 *
 * Every method is best-effort: a device/OEM without that settings page must not
 * crash the app, so implementations swallow `ActivityNotFoundException` and leave
 * the promise at "we tried".
 */
interface SysSettings {
    /** Android: `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`; desktop: no-op. */
    fun openBatteryOptimizationSettings()

    /** Android: `ACTION_APPLICATION_DETAILS_SETTINGS`; desktop: no-op. */
    fun openAppDetails()

    /** Android: `ACTION_APP_NOTIFICATION_SETTINGS`; desktop: no-op. */
    fun openNotificationSettings()

    /** Opens an `https:`/`mailto:` link in the system handler. */
    fun openUrl(url: String)

    /** `NotificationManagerCompat.areNotificationsEnabled()`; desktop: `true`. */
    fun areNotificationsEnabled(): Boolean
}

// ---------------------------------------------------------------------------
// 6. WindowController — FLAG_SECURE + the host window
// ---------------------------------------------------------------------------

/**
 * The few window-level operations shared code performs.
 *
 * `FLAG_SECURE` is the important one: 私密聊天 must block screenshots *and* the
 * recents thumbnail, which is a window flag, not a Compose property. On desktop
 * there is no equivalent, so [setSecureContent] reports `false` and the UI says
 * so instead of pretending the window is protected.
 */
interface WindowController {
    /**
     * Turns screenshot/recents protection on or off.
     *
     * Returns `false` when the platform cannot do it (desktop) or when no window
     * is attached yet — callers must not show a "protected" badge on `false`.
     */
    fun setSecureContent(enabled: Boolean): Boolean

    /** Window / activity title. Desktop: the `ComposeWindow.title`. */
    fun setWindowTitle(title: String)

    /**
     * System-bar icon polarity: `true` = light icons on a dark surface.
     *
     * Android 通过 `WindowInsetsController`；desktop 无系统栏，no-op。
     */
    fun setLightStatusBarIcons(light: Boolean)
}

// ---------------------------------------------------------------------------
// 7. NetworkGate — DataSaver's "is this download allowed right now"
// ---------------------------------------------------------------------------

/**
 * The network facts behind 低带宽 / 仅 Wi-Fi 下载.
 *
 * `shouldLoadMedia` is the one decision call sites make, and it keeps the
 * existing semantics: media auto-downloads on Wi-Fi, waits for a tap on a metered
 * link unless the user turned 仅 Wi-Fi 关掉.
 */
interface NetworkGate {
    val isOnWifi: Boolean

    /** `true` for cellular / tethering / anything the OS bills by volume. */
    val isMetered: Boolean

    /**
     * Whether [sizeBytes] may be fetched without asking.
     *
     * Android reads the existing `aegis_data_saver/wifiOnlyMedia` preference
     * (default on). Desktop always says yes — a desktop network is never billed
     * by the app's own policy.
     */
    fun shouldLoadMedia(sizeBytes: Long): Boolean
}
