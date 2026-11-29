// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// Desktop actual of `rememberFilePicker()` — AWT choosers.
//
// Two details that are not obvious:
//  - the dialogs run on `Dispatchers.Swing`, not `Dispatchers.IO`: AWT is not
//    thread-safe and Compose Desktop's own event loop *is* the EDT, so showing a
//    modal chooser from a worker thread deadlocks or paints nothing;
//  - `GraphicsEnvironment.isHeadless()` is checked first, so the desktop unit
//    tests (no display) get `null` instead of an AWTError.
//
// The returned `savedTo` string is a real absolute path here (Android returns a
// `content://` document URI — see the common KDoc).
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import java.awt.GraphicsEnvironment
import java.io.File
import java.nio.file.Files
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

@Composable
actual fun rememberFilePicker(): FilePicker = remember { DesktopFilePicker() }

private class DesktopFilePicker : FilePicker {

    override suspend fun pickImage(): PickedFile? =
        withContext(Dispatchers.Swing) { choose(imagesOnly = true) }

    override suspend fun pickFile(mimeTypes: List<String>): PickedFile? =
        withContext(Dispatchers.Swing) { choose(imagesOnly = false) }

    override suspend fun saveFile(
        suggestedName: String,
        mimeType: String,
        bytes: ByteArray,
    ): String? = withContext(Dispatchers.Swing) { save(suggestedName, bytes) }

    private fun choose(imagesOnly: Boolean): PickedFile? {
        if (GraphicsEnvironment.isHeadless()) return null
        val chooser = JFileChooser().apply {
            fileSelectionMode = JFileChooser.FILES_ONLY
            isMultiSelectionEnabled = false
            if (imagesOnly) {
                fileFilter = FileNameExtensionFilter(
                    "Images",
                    "png", "jpg", "jpeg", "webp", "gif", "bmp",
                )
            }
        }
        if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) return null
        val file = chooser.selectedFile ?: return null
        if (!file.isFile) return null
        return PickedFile(
            name = file.name,
            mimeType = runCatching { Files.probeContentType(file.toPath()) }.getOrNull(),
            sizeBytes = file.length(),
            localPath = file.absolutePath,
            readBytes = { runCatching { file.readBytes() }.getOrNull() },
        )
    }

    private fun save(suggestedName: String, bytes: ByteArray): String? {
        if (GraphicsEnvironment.isHeadless()) return null
        val chooser = JFileChooser().apply { selectedFile = File(suggestedName) }
        if (chooser.showSaveDialog(null) != JFileChooser.APPROVE_OPTION) return null
        val target = chooser.selectedFile ?: return null
        return runCatching {
            target.parentFile?.mkdirs()
            target.writeBytes(bytes)
            target.absolutePath
        }.getOrNull()
    }
}
