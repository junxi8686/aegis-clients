// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// The seven host interfaces, implemented once for Android.
//
// Every implementation here is a **lift of code that already exists in the app**,
// which is the point: S2/S3 replace the call sites (`Toast.makeText`,
// `getSharedPreferences`, `Intent`, `MediaPlayer`, `ConnectivityManager`) with
// `env.xxx`, and behaviour must be indistinguishable.
//
// Wiring (S2, in `MainActivity.onCreate`, before `setContent`):
//
//   AndroidPlatform.install(this)
//   AndroidPlatform.setActivityProvider { this }
//   setContent {
//       ProvideAppEnv(rememberAndroidAppEnv()) { /* root */ }
//   }
//
// Nothing in this file reads `LocalContext` at construction time except the
// factory, so building an `AppEnv` in a test needs only a `Context`.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.MediaPlayer
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import java.io.File

/** Builds the Android `AppEnv`; every piece is `remember`ed, so provider churn is cheap. */
@Composable
fun rememberAndroidAppEnv(): AppEnv {
    val context = LocalContext.current.applicationContext ?: LocalContext.current
    val prefs = remember(context) { AndroidPrefs(context) }
    val notifier = remember(context) { AndroidNotifier(context) }
    val files = remember(context) { AndroidFileStore(context) }
    val audio = remember(context) { AndroidAudioPlayer() }
    val sysSettings = remember(context) { AndroidSysSettings(context) }
    val window = remember(context) { AndroidWindowController() }
    val network = remember(context, prefs) { AndroidNetworkGate(context, prefs) }
    return remember(prefs, notifier, files, audio, sysSettings, window, network) {
        AppEnv(prefs, notifier, files, audio, sysSettings, window, network)
    }
}

// ── Prefs ────────────────────────────────────────────────────────────────────

/** One `SharedPreferences` file per store, cached — same files the app already has. */
class AndroidPrefs(context: Context) : Prefs {

    private val app: Context = context.applicationContext ?: context
    private val stores = HashMap<String, SharedPreferences>()

    private fun prefsOf(name: String): SharedPreferences = synchronized(stores) {
        stores.getOrPut(name) { app.getSharedPreferences(name, Context.MODE_PRIVATE) }
    }

    override fun getString(store: String, key: String): String? =
        prefsOf(store).getString(key, null)

    override fun putString(store: String, key: String, value: String?) {
        prefsOf(store).edit().putString(key, value).apply()
    }

    override fun getBoolean(store: String, key: String, defaultValue: Boolean): Boolean =
        prefsOf(store).getBoolean(key, defaultValue)

    override fun putBoolean(store: String, key: String, value: Boolean) {
        prefsOf(store).edit().putBoolean(key, value).apply()
    }

    override fun getInt(store: String, key: String, defaultValue: Int): Int =
        prefsOf(store).getInt(key, defaultValue)

    override fun putInt(store: String, key: String, value: Int) {
        prefsOf(store).edit().putInt(key, value).apply()
    }

    override fun getLong(store: String, key: String, defaultValue: Long): Long =
        prefsOf(store).getLong(key, defaultValue)

    override fun putLong(store: String, key: String, value: Long) {
        prefsOf(store).edit().putLong(key, value).apply()
    }

    override fun remove(store: String, key: String) {
        prefsOf(store).edit().remove(key).apply()
    }

    override fun clear(store: String) {
        prefsOf(store).edit().clear().apply()
    }
}

// ── Notifier ─────────────────────────────────────────────────────────────────

/** System notifications + `Toast`, exactly what the 28 call sites do today. */
class AndroidNotifier(context: Context) : Notifier {

    private val app: Context = context.applicationContext ?: context

    private val manager: NotificationManager?
        get() = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

    @Suppress("DEPRECATION")
    override fun postNotification(id: Int, title: String, body: String) {
        val notificationManager = manager ?: return
        // Creating an existing channel is a no-op, so this is safe to do per post
        // (avoids ordering problems with `Application.onCreate`).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notificationManager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        runCatching {
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(app, CHANNEL_ID)
            } else {
                Notification.Builder(app)
            }
            builder
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle(title)
                .setContentText(body)
                .setAutoCancel(true)

            val launch = app.packageManager.getLaunchIntentForPackage(app.packageName)
            if (launch != null) {
                builder.setContentIntent(
                    PendingIntent.getActivity(
                        app,
                        0,
                        launch,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
            }
            notificationManager.notify(id, builder.build())
        }
    }

    override fun cancelNotification(id: Int) {
        manager?.cancel(id)
    }

    override fun toast(message: String) {
        Toast.makeText(app, message, Toast.LENGTH_SHORT).show()
    }

    override fun toastLong(message: String) {
        Toast.makeText(app, message, Toast.LENGTH_LONG).show()
    }

    private companion object {
        const val CHANNEL_ID = "aegis_default"
        const val CHANNEL_NAME = "Aegis"
    }
}

// ── FileStore ────────────────────────────────────────────────────────────────

/** `filesDir` / `cacheDir` plus plain `java.io.File` I/O. */
class AndroidFileStore(context: Context) : FileStore {

    private val app: Context = context.applicationContext ?: context

    override val appDir: String = app.filesDir.absolutePath
    override val cacheDir: String = app.cacheDir.absolutePath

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
     * App-specific external storage (`Android/data/<pkg>/files/exports`), which
     * file managers and `adb pull` can reach without any storage permission.
     * Falls back to the cache dir when external storage is not mounted.
     */
    override fun exportToUserVisible(bytes: ByteArray, fileName: String, mimeType: String): String? =
        runCatching {
            val base = app.getExternalFilesDir(null)?.let { File(it, "exports") }
                ?: File(cacheDir, "exports")
            base.mkdirs()
            val target = File(base, fileName)
            target.writeBytes(bytes)
            target.absolutePath
        }.getOrNull()
}

// ── AudioPlayer ──────────────────────────────────────────────────────────────

/** `MediaPlayer`, one instance per playback — the same three lines `MessageActions` used. */
class AndroidAudioPlayer : AudioPlayer {

    override fun play(path: String, onFinished: () -> Unit): AudioPlayer.Playback? =
        runCatching<AudioPlayer.Playback> {
            val player = MediaPlayer()
            player.setDataSource(path)
            player.prepare()
            player.setOnCompletionListener { onFinished() }
            player.start()
            AndroidPlayback(player)
        }.getOrNull()
}

private class AndroidPlayback(private val player: MediaPlayer) : AudioPlayer.Playback {

    override val durationMillis: Long
        get() = runCatching { player.duration.toLong() }.getOrDefault(0L)

    override val positionMillis: Long
        get() = runCatching { player.currentPosition.toLong() }.getOrDefault(0L)

    override fun pause() {
        runCatching { player.pause() }
    }

    override fun resume() {
        runCatching { player.start() }
    }

    override fun seekTo(positionMillis: Long) {
        runCatching { player.seekTo(positionMillis.coerceAtLeast(0L).toInt()) }
    }

    override fun stop() {
        runCatching { player.setOnCompletionListener(null) }
        runCatching { if (player.isPlaying) player.stop() }
        runCatching { player.release() }
    }
}

// ── SysSettings ──────────────────────────────────────────────────────────────

/** The 18 `Intent`s of `SettingsTab` / `NotificationGuide`, each one best effort. */
class AndroidSysSettings(context: Context) : SysSettings {

    private val app: Context = context.applicationContext ?: context

    override fun openBatteryOptimizationSettings() {
        // Prefer the per-app dialog; ROMs that refuse it fall back to the list.
        val direct = runCatching {
            start(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:${app.packageName}"),
                ),
            )
        }.isSuccess
        if (!direct) {
            runCatching { start(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }
    }

    override fun openAppDetails() {
        runCatching {
            start(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${app.packageName}"),
                ),
            )
        }
    }

    override fun openNotificationSettings() {
        runCatching {
            start(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, app.packageName),
            )
        }
    }

    override fun openUrl(url: String) {
        if (url.isBlank()) return
        runCatching { start(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    override fun areNotificationsEnabled(): Boolean = runCatching {
        (app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
            ?.areNotificationsEnabled() ?: true
    }.getOrDefault(true)

    /** Settings intents come from a non-Activity context, so they need the new-task flag. */
    private fun start(intent: Intent) {
        app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

// ── WindowController ─────────────────────────────────────────────────────────

/** FLAG_SECURE / title / system-bar polarity on whatever Activity is current. */
class AndroidWindowController : WindowController {

    override fun setSecureContent(enabled: Boolean): Boolean {
        val window = AndroidPlatform.activityOrNull()?.window ?: return false
        if (enabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        return true
    }

    override fun setWindowTitle(title: String) {
        AndroidPlatform.activityOrNull()?.title = title
    }

    @Suppress("DEPRECATION")
    override fun setLightStatusBarIcons(light: Boolean) {
        val window = AndroidPlatform.activityOrNull()?.window ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val controller = window.insetsController ?: return
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
            controller.setSystemBarsAppearance(if (light) mask else 0, mask)
        } else {
            val view = window.decorView
            val flag = android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            view.systemUiVisibility = if (light) view.systemUiVisibility or flag
            else view.systemUiVisibility and flag.inv()
        }
    }
}

// ── NetworkGate ──────────────────────────────────────────────────────────────

/**
 * `ConnectivityManager` + the existing `aegis_data_saver/wifiOnlyMedia` preference,
 * so 设置 → 仅 Wi-Fi 下载媒体 keeps deciding exactly what it decided before.
 */
class AndroidNetworkGate(context: Context, private val prefs: Prefs) : NetworkGate {

    private val app: Context = context.applicationContext ?: context

    private fun capabilities(): NetworkCapabilities? = runCatching {
        val manager = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return null
        val network = manager.activeNetwork ?: return null
        manager.getNetworkCapabilities(network)
    }.getOrNull()

    override val isOnWifi: Boolean
        get() = capabilities()?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true

    override val isMetered: Boolean
        get() = capabilities()?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) != true

    override fun shouldLoadMedia(sizeBytes: Long): Boolean {
        // Same semantics as `DataSaver.mediaAutoDownloadAllowed`: the preference
        // (default on) only restricts *metered* networks.
        val wifiOnly = prefs.getBoolean(STORE, KEY_WIFI_ONLY, true)
        if (!wifiOnly) return true
        return isOnWifi
    }

    private companion object {
        const val STORE = "aegis_data_saver"
        const val KEY_WIFI_ONLY = "wifiOnlyMedia"
    }
}
