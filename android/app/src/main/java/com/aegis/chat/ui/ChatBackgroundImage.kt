package com.aegis.chat.ui

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/**
 * Locally stored custom chat background pictures.
 *
 * Pictures are downscaled and re-encoded to JPEG, written to app-private storage
 * and referenced from SharedPreferences, so the background survives restarts
 * without any storage permission. The API is already keyed by a *scope*
 * (`getBackground(scopeKey)`, default [DEFAULT_SCOPE]) so the data layer can
 * later pass `serverId/accountId`; the current UI (which cannot reach
 * MainActivity) uses the single global scope for the whole install.
 */
object CustomChatBackground {

    const val DEFAULT_SCOPE = "global"

    private const val PREFS_NAME = "chatui_chat_background"
    private const val KEY_MAP = "backgrounds"

    private var appContext: Context? = null
    private var prefs: android.content.SharedPreferences? = null
    private val paths = mutableMapOf<String, String>()

    /** Bumped on every change so Compose readers recompose. */
    var revision by mutableStateOf(0)
        private set

    /** Binds the store to an application context; safe to call from composition. */
    fun attach(context: Context) {
        val app = context.applicationContext
        if (appContext === app) return
        appContext = app
        prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        loadFromPrefs()
    }

    /** Path of the background picture for [scopeKey], or null when none exists. */
    fun getBackground(context: Context, scopeKey: String = DEFAULT_SCOPE): String? {
        attach(context)
        val path = paths[scopeKey] ?: return null
        if (!File(path).exists()) {
            paths.remove(scopeKey)
            persist()
            revision += 1
            return null
        }
        return path
    }

    /**
     * Compose-observable variant: reading [revision] subscribes the caller, so a
     * background change repaints the chat page immediately.
     */
    fun backgroundPath(scopeKey: String = DEFAULT_SCOPE): String? {
        val ignored = revision
        return paths[scopeKey]?.takeIf { File(it).exists() }
    }

    /**
     * Picks the picture behind [uri], downscales it and stores it for [scopeKey].
     * Returns the saved path, or null when the image could not be read.
     */
    suspend fun setBackground(
        context: Context,
        uri: Uri,
        scopeKey: String = DEFAULT_SCOPE,
    ): String? {
        attach(context)
        val bytes = withContext(Dispatchers.IO) {
            compressImage(context, uri, maxDimension = 1600, quality = 86)
        } ?: return null
        return storeBytes(context, bytes, scopeKey)
    }

    /** Stores raw (already compressed) picture bytes; used by tests too. */
    suspend fun storeBytes(
        context: Context,
        bytes: ByteArray,
        scopeKey: String = DEFAULT_SCOPE,
    ): String? {
        attach(context)
        if (bytes.isEmpty()) return null
        val file = withContext(Dispatchers.IO) {
            try {
                val dir = File(context.applicationContext.filesDir, "chat_backgrounds").apply { mkdirs() }
                val safe = scopeKey.replace(Regex("[^A-Za-z0-9._-]"), "_")
                val target = File(dir, "background_$safe.jpg")
                target.writeBytes(bytes)
                target
            } catch (_: Exception) {
                null
            }
        } ?: return null
        paths[scopeKey] = file.absolutePath
        persist()
        revision += 1
        return file.absolutePath
    }

    /** Removes the custom picture for [scopeKey] (the theme default comes back). */
    fun clearBackground(context: Context, scopeKey: String = DEFAULT_SCOPE) {
        attach(context)
        paths.remove(scopeKey)?.let { path ->
            try {
                File(path).delete()
            } catch (_: Exception) {
                // Best effort: a leftover file is harmless and gets overwritten.
            }
        }
        persist()
        revision += 1
    }

    /** True when a custom picture is configured for [scopeKey]. */
    fun hasCustomBackground(scopeKey: String = DEFAULT_SCOPE): Boolean {
        val ignored = revision
        return paths[scopeKey]?.let { File(it).exists() } == true
    }

    /**
     * Stable scope key for a server account, e.g. `s_ab12:u_34cd`.
     * MainActivity can pass this straight to the chat background APIs/screens.
     */
    fun scopeKeyFor(serverId: String?, accountId: String?): String {
        if (serverId.isNullOrBlank() && accountId.isNullOrBlank()) return DEFAULT_SCOPE
        return "${serverId.orEmpty()}:${accountId.orEmpty()}"
    }

    private fun loadFromPrefs() {
        paths.clear()
        val raw = prefs?.getString(KEY_MAP, null) ?: return
        try {
            val json = JSONObject(raw)
            json.keys().forEach { key ->
                val value = json.optString(key, "")
                if (value.isNotBlank()) paths[key] = value
            }
        } catch (_: JSONException) {
            // Corrupt map: start clean instead of crashing the app.
        }
    }

    private fun persist() {
        val json = JSONObject()
        paths.forEach { (key, value) -> json.put(key, value) }
        prefs?.edit()?.putString(KEY_MAP, json.toString())?.apply()
    }
}

/**
 * Full-size chat background layer:
 *  - custom picture (centre-cropped) with a 40 % white scrim in light mode,
 *  - the per-chat colour override when the user picked one,
 *  - otherwise the Material 3 theme background (so it follows the accent).
 */
@Composable
fun ChatBackgroundLayer(
    background: Color?,
    modifier: Modifier = Modifier,
    scopeKey: String = CustomChatBackground.DEFAULT_SCOPE,
    /** Explicit picture path from the host (takes precedence over the store). */
    imagePath: String? = null,
) {
    val context = LocalContext.current
    LaunchedEffect(context, scopeKey) { CustomChatBackground.attach(context) }
    val path = imagePath ?: CustomChatBackground.backgroundPath(scopeKey)
    val picture by produceState<ImageBitmap?>(initialValue = null, path) {
        value = if (path.isNullOrBlank()) null else loadLocalBitmap(path)
    }
    val lightTheme = MaterialTheme.colorScheme.background.luminance() > 0.5f
    Box(modifier.fillMaxSize()) {
        val shown = picture
        if (shown != null) {
            Image(
                bitmap = shown,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            // 40 % white scrim keeps bubbles readable on busy photos; dark mode
            // gets a dark scrim instead so light-on-dark text stays legible.
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        if (lightTheme) Color.White.copy(alpha = 0.40f) else Color.Black.copy(alpha = 0.45f),
                    ),
            )
        } else if (background != null && background != Color.Unspecified) {
            Box(Modifier.fillMaxSize().background(background))
        } else {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        }
    }
}
