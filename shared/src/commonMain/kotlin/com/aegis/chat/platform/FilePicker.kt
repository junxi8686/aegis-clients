// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// The 19 `rememberLauncherForActivityResult` call sites (photo picker, document
// picker, "save backup"), reduced to three operations with no UI types in the
// signature.
//
// Contract:
//  - **no `Uri`, no `Activity`, no `Intent`** in common code — a picked thing is
//    bytes plus a display name plus (when the platform has one) a real path;
//  - `suspend` instead of callbacks: every existing call site already runs inside
//    a coroutine (`LaunchedEffect` / `rememberCoroutineScope`), and a suspended
//    pick reads like the `await` the screens actually want. Cancellation resumes
//    with `null`, it does not throw;
//  - the picker is *remembered*, because Android can only register an
//    `ActivityResultLauncher` from a composable (before `RESUMED`). Desktop needs
//    no registration, which is why the desktop actual is a `remember { }`.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

import androidx.compose.runtime.Composable

/**
 * A file the user chose.
 *
 * [readBytes] is a function, not a `ByteArray`, on purpose: an Android `content://`
 * URI dies with the process and can be megabytes; reading it lazily at the point
 * of use is the only shape that works on both platforms.
 */
data class PickedFile(
    /** Name shown to the user (`IMG_0042.jpg`); never a full path. */
    val name: String,

    /** MIME type when the platform reports one, else `null`. */
    val mimeType: String?,

    /** Size in bytes, `-1` when unknown. */
    val sizeBytes: Long,

    /**
     * Real filesystem path, when the platform has one and the document is not
     * behind a `content://` provider. `null` is normal on Android and callers must
     * fall back to [readBytes].
     */
    val localPath: String?,

    /** Reads the whole file; `null` when it disappeared or is unreadable. */
    val readBytes: () -> ByteArray?,
)

/**
 * The three file operations the app performs.
 *
 * Implementations are stateful (one pending request at a time, like the platform
 * pickers themselves); a second concurrent call returns `null` instead of
 * queueing — the UI disables the button anyway.
 */
interface FilePicker {

    /**
     * Opens the system photo picker.
     *
     * Android: `ActivityResultContracts.PickVisualMedia` (no storage permission,
     * no READ_MEDIA_* prompt). Desktop: `JFileChooser` filtered to images.
     */
    suspend fun pickImage(): PickedFile?

    /**
     * Opens the system document picker for any of [mimeTypes] (all file types when
     * the list is empty).
     *
     * Android: `OpenDocument`; desktop: `JFileChooser` with all files allowed.
     */
    suspend fun pickFile(mimeTypes: List<String> = emptyList()): PickedFile?

    /**
     * Offers "save as" for [bytes] under [suggestedName].
     *
     * Returns where it was written — an absolute path on desktop, the
     * `content://` document URI on Android (SAF documents have no path) — or
     * `null` when the user cancelled / the write failed.
     *
     * Android: `CreateDocument`; desktop: `JFileChooser` save dialog writing
     * straight to the chosen file.
     */
    suspend fun saveFile(suggestedName: String, mimeType: String, bytes: ByteArray): String?
}

/**
 * The host's picker.
 *
 * Must be called from a composable that stays in the composition while the picker
 * is open (an `ActivityResultLauncher` cannot be registered later than `RESUMED`,
 * and the pending continuation is resumed by that same launcher).
 */
@Composable
expect fun rememberFilePicker(): FilePicker
