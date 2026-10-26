package com.aegis.chat.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import android.provider.OpenableColumns
import android.util.LruCache
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

/** Loads a server attachment image (`/uploads/:id`) and decodes it. */
typealias ImageLoader = suspend (attachmentId: String) -> ImageBitmap?

// ---------------------------------------------------------------------------
// Native pickers: Android Photo Picker (no storage permission) + system camera.
// ---------------------------------------------------------------------------

/** Result of a picker / camera round trip. */
sealed class MediaResult {
    data class Picked(val uri: Uri) : MediaResult()
    data object Cancelled : MediaResult()
    data class Failed(val reason: String) : MediaResult()
}

/**
 * Bridges Compose's `rememberLauncherForActivityResult` into plain callbacks, so
 * every screen (avatar, post, chat, scanner) shares the exact same system photo
 * picker and system camera implementation instead of inventing its own.
 */
class MediaController(private val context: Context) {
    internal var launchPick: (() -> Unit)? = null
    internal var launchCapture: ((Uri) -> Unit)? = null
    internal var launchPermission: (() -> Unit)? = null
    internal var launchPickFile: (() -> Unit)? = null

    private var pickCallback: ((MediaResult) -> Unit)? = null
    private var cameraCallback: ((MediaResult) -> Unit)? = null
    private var fileCallback: ((MediaResult) -> Unit)? = null
    private var pendingCapture: (() -> Unit)? = null
    private var captureUri: Uri? = null

    /** Opens the Android photo picker (`PickVisualMedia`, no storage permission). */
    fun pickPhoto(onResult: (MediaResult) -> Unit) {
        pickCallback = onResult
        val launch = launchPick
        if (launch == null) {
            pickCallback = null
            onResult(MediaResult.Failed("当前界面无法打开相册，请重试"))
        } else {
            launch()
        }
    }

    /** Opens the system document picker (`OpenDocument`) to attach any file. */
    fun pickFile(onResult: (MediaResult) -> Unit) {
        fileCallback = onResult
        val launch = launchPickFile
        if (launch == null) {
            fileCallback = null
            onResult(MediaResult.Failed("当前界面无法打开文件选择器，请重试"))
        } else {
            launch()
        }
    }

    internal fun handleFilePicked(uri: Uri?) {
        val callback = fileCallback ?: return
        fileCallback = null
        callback(if (uri == null) MediaResult.Cancelled else MediaResult.Picked(uri))
    }

    /** Opens the system camera via `TakePicture` + FileProvider, asking CAMERA first. */
    fun takePhoto(onResult: (MediaResult) -> Unit) {
        cameraCallback = onResult
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            beginCapture()
        } else if (launchPermission != null) {
            pendingCapture = { beginCapture() }
            launchPermission?.invoke()
        } else {
            cameraCallback = null
            onResult(MediaResult.Failed("没有相机权限，无法拍照"))
        }
    }

    internal fun handlePicked(uri: Uri?) {
        val callback = pickCallback ?: return
        pickCallback = null
        callback(if (uri == null) MediaResult.Cancelled else MediaResult.Picked(uri))
    }

    internal fun handleCapture(success: Boolean) {
        val callback = cameraCallback ?: return
        cameraCallback = null
        val uri = captureUri
        captureUri = null
        when {
            !success -> callback(MediaResult.Cancelled)
            uri == null -> callback(MediaResult.Failed("拍照失败：没有拿到照片文件"))
            else -> callback(MediaResult.Picked(uri))
        }
    }

    internal fun handlePermission(granted: Boolean) {
        val capture = pendingCapture
        pendingCapture = null
        if (granted) {
            capture?.invoke()
        } else {
            val callback = cameraCallback
            cameraCallback = null
            callback?.invoke(MediaResult.Failed("没有授予相机权限。可在系统设置里开启，或改用相册选择。"))
        }
    }

    internal fun onCaptureLaunchFailed(error: Exception) {
        captureUri = null
        val callback = cameraCallback
        cameraCallback = null
        callback?.invoke(MediaResult.Failed("这台设备没有可用的相机应用：${error.javaClass.simpleName}"))
    }

    private fun beginCapture() {
        val uri = createCaptureUri(context)
        if (uri == null) {
            val callback = cameraCallback
            cameraCallback = null
            callback?.invoke(MediaResult.Failed("无法创建临时照片文件，请检查本机存储空间"))
            return
        }
        captureUri = uri
        val launch = launchCapture
        if (launch == null) {
            captureUri = null
            val callback = cameraCallback
            cameraCallback = null
            callback?.invoke(MediaResult.Failed("当前界面无法打开相机，请重试"))
        } else {
            launch(uri)
        }
    }

    private fun createCaptureUri(context: Context): Uri? = try {
        val dir = File(context.cacheDir, "images").apply { mkdirs() }
        val file = File.createTempFile("capture_", ".jpg", dir)
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    } catch (_: Exception) {
        null
    }
}

/** Creates the controller and wires the three system launchers to it. */
@Composable
fun rememberMediaController(): MediaController {
    val context = LocalContext.current
    val controller = remember { MediaController(context) }

    val pickLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri -> controller.handlePicked(uri) }

    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> controller.handleFilePicked(uri) }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { success -> controller.handleCapture(success) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> controller.handlePermission(granted) }

    controller.launchPick = {
        pickLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
        )
    }
    controller.launchPickFile = {
        fileLauncher.launch(arrayOf("*/*"))
    }
    controller.launchCapture = { uri ->
        try {
            cameraLauncher.launch(uri)
        } catch (e: Exception) {
            controller.onCaptureLaunchFailed(e)
        }
    }
    controller.launchPermission = { permissionLauncher.launch(Manifest.permission.CAMERA) }
    return controller
}

// ---------------------------------------------------------------------------
// Reading / re-encoding pictures. All of these run on Dispatchers.IO.
// ---------------------------------------------------------------------------

/** Reads the raw bytes behind a content/file [uri]. */
fun readImageBytes(context: Context, uri: Uri): ByteArray? = try {
    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
} catch (_: Exception) {
    null
}

/** Result of reading a document picked with the system file picker. */
sealed class DocumentRead {
    data class Success(val bytes: ByteArray, val name: String, val mime: String) : DocumentRead()
    data class TooLarge(val name: String, val size: Long) : DocumentRead()
    data class Failed(val reason: String) : DocumentRead()
}

/**
 * Reads a system-picked document (name/MIME from [OpenableColumns]) with a hard
 * size cap so a huge file never gets buffered or base64-uploaded. The backend
 * attachment limit is 10 MB, which is also the default [maxBytes].
 */
fun readPickedDocument(
    context: Context,
    uri: Uri,
    maxBytes: Long = 10L * 1024 * 1024,
): DocumentRead {
    var name = "文件"
    var reportedSize = 0L
    var mime = "application/octet-stream"
    try {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIndex >= 0) {
                    cursor.getString(nameIndex)?.takeIf { it.isNotBlank() }?.let { name = it }
                }
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) reportedSize = cursor.getLong(sizeIndex)
            }
        }
        context.contentResolver.getType(uri)?.takeIf { it.isNotBlank() }?.let { mime = it }
    } catch (_: Exception) {
        // Metadata is best effort; the byte read below still decides.
    }
    if (reportedSize > maxBytes) return DocumentRead.TooLarge(name, reportedSize)
    return try {
        val stream = context.contentResolver.openInputStream(uri)
            ?: return DocumentRead.Failed("读取文件失败：无法打开这个文件")
        stream.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > maxBytes) return DocumentRead.TooLarge(name, total)
                output.write(buffer, 0, read)
            }
            val bytes = output.toByteArray()
            if (bytes.isEmpty()) {
                DocumentRead.Failed("读取文件失败：文件是空的")
            } else {
                DocumentRead.Success(bytes, name, mime)
            }
        }
    } catch (_: Exception) {
        DocumentRead.Failed("读取文件失败，请重新选择")
    }
}

/**
 * Saves decrypted attachment bytes into the app cache (`cache/images/`, already
 * shared by the FileProvider config) and returns the file plus its content URI.
 */
fun saveChatAttachment(context: Context, bytes: ByteArray, name: String): Pair<File, Uri>? = try {
    val dir = File(context.cacheDir, "images").apply { mkdirs() }
    val safeName = name
        .replace(Regex("[^A-Za-z0-9._\\-\\u4e00-\\u9fff]"), "_")
        .take(80)
        .ifBlank { "attachment" }
    val file = File(dir, "${System.currentTimeMillis()}-$safeName")
    file.writeBytes(bytes)
    file to FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
} catch (_: Exception) {
    null
}

/** Opens a saved attachment with the system viewer (FileProvider, no file:// URI). */
fun openChatAttachment(context: Context, uri: Uri, mime: String) {
    try {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime.ifBlank { "application/octet-stream" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (_: Exception) {
        Toast.makeText(context, "没有可以打开这种文件的应用", Toast.LENGTH_SHORT).show()
    }
}

/**
 * Reads [uri], downscales the longest edge to [maxDimension] and re-encodes it
 * as JPEG [quality]. This is what makes uploading a 12 MP camera photo possible
 * (and keeps well below the backend's 10 MB attachment cap).
 */
fun compressImage(
    context: Context,
    uri: Uri,
    maxDimension: Int = 1600,
    quality: Int = 82,
): ByteArray? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    try {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
    } catch (_: Exception) {
        return null
    }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sampleSize = 1
    val longest = maxOf(bounds.outWidth, bounds.outHeight)
    while (longest / (sampleSize * 2) >= maxDimension) sampleSize *= 2

    val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    val decoded = try {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOptions)
        }
    } catch (_: Exception) {
        null
    } ?: return null

    val scaled = scaleDown(decoded, maxDimension)
    return encodeJpeg(scaled, quality).also { if (scaled !== decoded) decoded.recycle() }
}

/** Square centre crop for avatars (also re-encoded as JPEG, saved locally). */
fun squareAvatarJpeg(context: Context, uri: Uri, size: Int = 512, quality: Int = 88): ByteArray? {
    val source = try {
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
    } catch (_: Exception) {
        null
    } ?: return null
    val edge = minOf(source.width, source.height)
    if (edge <= 0) {
        source.recycle()
        return null
    }
    val left = (source.width - edge) / 2
    val top = (source.height - edge) / 2
    val square = Bitmap.createBitmap(source, left, top, edge, edge)
    val scaled = if (edge > size) {
        Bitmap.createScaledBitmap(square, size, size, true)
    } else {
        square
    }
    val result = encodeJpeg(scaled, quality)
    if (scaled !== square) scaled.recycle()
    if (square !== source) square.recycle()
    source.recycle()
    return result
}

private fun scaleDown(bitmap: Bitmap, maxDimension: Int): Bitmap {
    val longest = maxOf(bitmap.width, bitmap.height)
    if (longest <= maxDimension) return bitmap
    val ratio = maxDimension.toFloat() / longest
    return Bitmap.createScaledBitmap(
        bitmap,
        (bitmap.width * ratio).toInt().coerceAtLeast(1),
        (bitmap.height * ratio).toInt().coerceAtLeast(1),
        true,
    )
}

private fun encodeJpeg(bitmap: Bitmap, quality: Int): ByteArray? {
    return try {
        val output = ByteArrayOutputStream()
        // JPEG has no alpha: flatten onto white instead of turning transparency black.
        if (bitmap.hasAlpha()) {
            val flattened = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
            Canvas(flattened).apply {
                drawColor(android.graphics.Color.WHITE)
                drawBitmap(bitmap, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG))
            }
            bitmap.recycle()
            val ok = flattened.compress(Bitmap.CompressFormat.JPEG, quality, output)
            flattened.recycle()
            if (!ok) null else output.toByteArray()
        } else {
            val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output)
            if (!ok) null else output.toByteArray()
        }
    } catch (_: Exception) {
        null
    }
}

/** Decodes image bytes (used for a picked picture's local preview). */
fun decodeImageBitmap(bytes: ByteArray): ImageBitmap? = try {
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
} catch (_: OutOfMemoryError) {
    null
}

/** Parses a saved avatar file off the main thread. */
suspend fun loadLocalBitmap(path: String): ImageBitmap? = withContext(Dispatchers.IO) {
    try {
        BitmapFactory.decodeFile(path)?.asImageBitmap()
    } catch (_: OutOfMemoryError) {
        null
    }
}

// ---------------------------------------------------------------------------
// Image composables shared by chat bubbles, posts and profile pages.
// ---------------------------------------------------------------------------

/** Small cache so a locally saved avatar is decoded once per process. */
private object AvatarBitmapCache {
    val cache = object : LruCache<String, ImageBitmap>(12) {}
}

/**
 * Avatar that shows the locally saved picture when there is one, and the
 * initial-letter avatar otherwise.
 */
@Composable
fun UserAvatar(
    path: String?,
    text: String,
    color: Color,
    size: Dp = 48.dp,
    corner: Dp = 16.dp,
    onClick: (() -> Unit)? = null,
) {
    val image by produceState<ImageBitmap?>(
        initialValue = path?.let { AvatarBitmapCache.cache.get(it) },
        path,
    ) {
        val current = path
        if (current.isNullOrBlank()) {
            value = null
            return@produceState
        }
        AvatarBitmapCache.cache.get(current)?.let {
            value = it
            return@produceState
        }
        val loaded = loadLocalBitmap(current)
        if (loaded != null) AvatarBitmapCache.cache.put(current, loaded)
        value = loaded
    }
    val modifier = Modifier
        .size(size)
        .clip(RoundedCornerShape(corner))
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
    val shown = image
    if (shown != null) {
        Image(
            bitmap = shown,
            contentDescription = "头像",
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
    } else {
        Box(modifier.background(color), contentAlignment = Alignment.Center) {
            Text(
                text = text,
                color = Color.White,
                style = MaterialTheme.typography.titleLarge,
            )
        }
    }
}

/**
 * One attachment image inside a bubble/post. Downloads through [load] (the live
 * chat session) with the account token, shows a spinner while loading and an
 * explicit retry row when it failed. Tapping opens the full-screen viewer.
 */
@Composable
fun RemoteImage(
    attachmentId: String,
    load: ImageLoader?,
    onOpen: (ImageBitmap) -> Unit,
    modifier: Modifier = Modifier,
    maxHeight: Dp = 260.dp,
) {
    var attempt by remember(attachmentId) { mutableIntStateOf(0) }
    var failed by remember(attachmentId, attempt) { mutableStateOf(false) }
    val image by produceState<ImageBitmap?>(initialValue = null, attachmentId, attempt) {
        if (load == null) {
            value = null
            failed = true
            return@produceState
        }
        failed = false
        val loaded = load(attachmentId)
        value = loaded
        failed = loaded == null
    }

    val shown = image
    when {
        shown != null -> Image(
            bitmap = shown,
            contentDescription = "图片",
            contentScale = ContentScale.Crop,
            modifier = modifier
                .widthIn(max = 240.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable { onOpen(shown) },
        )

        failed -> Row(
            modifier = modifier
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable { attempt += 1 }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                Icons.Filled.BrokenImage,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "图片加载失败，点此重试",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        else -> Box(
            modifier = modifier
                .size(width = 180.dp, height = 120.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        }
    }
}

/** Full-screen picture viewer (chat image / post image tap). */
@Composable
fun FullScreenImageDialog(image: ImageBitmap, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                bitmap = image,
                contentDescription = "查看大图",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(8.dp),
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(16.dp)
                    .background(Color.Black.copy(alpha = 0.4f), RoundedCornerShape(50)),
            ) {
                Icon(Icons.Filled.Close, contentDescription = "关闭", tint = Color.White)
            }
        }
    }
}

/** Shows the result of a picker round trip as a short toast (cancelled is silent). */
fun reportMediaFailure(context: Context, result: MediaResult) {
    if (result is MediaResult.Failed) {
        Toast.makeText(context, result.reason, Toast.LENGTH_LONG).show()
    }
}

/** Human-readable file name for an uploaded picture. */
fun imageFileName(prefix: String = "image"): String =
    "$prefix-${System.currentTimeMillis()}.jpg"
