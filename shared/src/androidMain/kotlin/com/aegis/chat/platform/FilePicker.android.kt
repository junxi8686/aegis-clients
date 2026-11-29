// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// Android actual of `rememberFilePicker()`.
//
// The 19 `rememberLauncherForActivityResult` call sites of the app collapse into
// three launchers registered once here:
//
//   photo picker  → PickVisualMedia (no storage permission, no READ_MEDIA_* dialog)
//   document      → OpenDocument     (backup .aegis, migration bundle, any file)
//   save-as       → CreateDocument   (export backup / avatar to user-visible place)
//
// Why `suspend` + `suspendCancellableCoroutine` instead of passing the old
// callbacks through: the launcher result arrives on the main thread in a
// *different* stack than the caller's; a continuation is the one object that can
// carry the result back without the caller keeping a mutable callback field per
// screen (which is what `MediaController` had to do, and it leaks the callback if
// the screen dies mid-pick). Cancellation (screen left the composition) resumes
// with `null`.
//
// One request at a time, mirroring the platform: a second call while a dialog is
// open returns `null` rather than queueing.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

@Composable
actual fun rememberFilePicker(): FilePicker {
    val context = LocalContext.current
    // `applicationContext`: the picker only ever needs the ContentResolver, and
    // holding an Activity here would survive a configuration change.
    val picker = remember(context) { AndroidFilePicker(context.applicationContext ?: context) }

    val imageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri -> picker.deliverImage(uri) }

    val documentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> picker.deliverDocument(uri) }

    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*"),
    ) { uri -> picker.deliverSave(uri) }

    DisposableEffect(picker, imageLauncher, documentLauncher, saveLauncher) {
        picker.launchImage = {
            imageLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
            )
        }
        picker.launchDocument = { mimeTypes ->
            documentLauncher.launch(mimeTypes.toTypedArray().ifEmpty { arrayOf("*/*") })
        }
        picker.launchSave = { suggestedName -> saveLauncher.launch(suggestedName) }
        onDispose {
            picker.launchImage = null
            picker.launchDocument = null
            picker.launchSave = null
            picker.cancelPending()
        }
    }

    return picker
}

/**
 * Bridges the three launchers into [FilePicker].
 *
 * Launchers can only be created from a composable, so they are injected through
 * [launchImage]/[launchDocument]/[launchSave] from the [DisposableEffect] above;
 * the `deliver*` methods are the launcher callbacks.
 */
private class AndroidFilePicker(private val context: Context) : FilePicker {

    var launchImage: (() -> Unit)? = null
    var launchDocument: ((List<String>) -> Unit)? = null
    var launchSave: ((String) -> Unit)? = null

    private var pendingImage: CancellableContinuation<PickedFile?>? = null
    private var pendingFile: CancellableContinuation<PickedFile?>? = null
    private var pendingSave: CancellableContinuation<String?>? = null
    private var pendingSaveBytes: ByteArray? = null

    override suspend fun pickImage(): PickedFile? = suspendCancellableCoroutine { cont ->
        val launch = launchImage
        if (launch == null) {
            cont.resume(null)
            return@suspendCancellableCoroutine
        }
        pendingImage?.takeIf { it.isActive }?.resume(null)
        pendingImage = cont
        cont.invokeOnCancellation { pendingImage = null }
        launch()
    }

    override suspend fun pickFile(mimeTypes: List<String>): PickedFile? =
        suspendCancellableCoroutine { cont ->
            val launch = launchDocument
            if (launch == null) {
                cont.resume(null)
                return@suspendCancellableCoroutine
            }
            pendingFile?.takeIf { it.isActive }?.resume(null)
            pendingFile = cont
            cont.invokeOnCancellation { pendingFile = null }
            launch(mimeTypes)
        }

    override suspend fun saveFile(
        suggestedName: String,
        mimeType: String,
        bytes: ByteArray,
    ): String? = suspendCancellableCoroutine { cont ->
        val launch = launchSave
        if (launch == null) {
            cont.resume(null)
            return@suspendCancellableCoroutine
        }
        pendingSave?.takeIf { it.isActive }?.resume(null)
        pendingSave = cont
        pendingSaveBytes = bytes
        cont.invokeOnCancellation {
            pendingSave = null
            pendingSaveBytes = null
        }
        launch(suggestedName)
    }

    // -- launcher callbacks ---------------------------------------------------

    fun deliverImage(uri: Uri?) {
        val cont = pendingImage ?: return
        pendingImage = null
        cont.resume(uri?.let { readPicked(it) })
    }

    fun deliverDocument(uri: Uri?) {
        val cont = pendingFile ?: return
        pendingFile = null
        cont.resume(uri?.let { readPicked(it) })
    }

    fun deliverSave(uri: Uri?) {
        val cont = pendingSave ?: return
        pendingSave = null
        val bytes = pendingSaveBytes
        pendingSaveBytes = null
        if (uri == null || bytes == null) {
            cont.resume(null)
            return
        }
        val result = runCatching {
            // `false` when the stream cannot be opened — nothing was written, so
            // reporting the document URI would be a lie.
            val opened = context.contentResolver.openOutputStream(uri)?.use { stream ->
                stream.write(bytes)
                stream.flush()
                true
            } ?: false
            if (opened) uri.toString() else null
        }.getOrNull()
        cont.resume(result)
    }

    /** Resumes every pending request with `null`; called when the picker leaves the composition. */
    fun cancelPending() {
        pendingImage?.takeIf { it.isActive }?.resume(null)
        pendingFile?.takeIf { it.isActive }?.resume(null)
        pendingSave?.takeIf { it.isActive }?.resume(null)
        pendingImage = null
        pendingFile = null
        pendingSave = null
        pendingSaveBytes = null
    }

    // -- helpers --------------------------------------------------------------

    private fun readPicked(uri: Uri): PickedFile {
        val resolver = context.contentResolver
        val isFile = uri.scheme?.equals("file", ignoreCase = true) == true
        return PickedFile(
            name = displayName(resolver, uri),
            mimeType = runCatching { resolver.getType(uri) }.getOrNull(),
            sizeBytes = sizeOf(resolver, uri),
            localPath = if (isFile) uri.path else null,
            readBytes = {
                runCatching {
                    resolver.openInputStream(uri)?.use { it.readBytes() }
                }.getOrNull()
            },
        )
    }

    private fun displayName(resolver: ContentResolver, uri: Uri): String {
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (index >= 0) {
                            cursor.getString(index)?.takeIf { it.isNotBlank() }?.let {
                                return it
                            }
                        }
                    }
                }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "file"
    }

    /** `-1` when the provider does not expose a size (some cloud providers do not). */
    private fun sizeOf(resolver: ContentResolver, uri: Uri): Long {
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (index >= 0 && !cursor.isNull(index)) return cursor.getLong(index)
                }
            }
        }
        return -1L
    }
}
