// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// Android actual of `UriCodec`.
//
// `content://` is the interesting case and it is the reason this is an
// expect/actual at all: a provider URI is a handle, not a path, and
// `Uri.parse(...).path` would return a meaningless fragment
// (`/media/external/images/1234`) that no `File` can open. Returning `null`
// forces the caller through `PickedFile.readBytes` / `FileStore`, which is what
// the app actually needs.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

import android.net.Uri

actual object UriCodec {

    actual fun toLocalPath(uriString: String): String? {
        val raw = uriString.trim()
        if (raw.isEmpty()) return null
        return runCatching {
            val uri = Uri.parse(raw)
            when {
                // Already a bare path ("/data/user/0/…"): keep it verbatim.
                uri.scheme == null -> raw
                uri.scheme.equals("file", ignoreCase = true) -> uri.path ?: raw
                // content://, https://, … — no filesystem path exists.
                else -> null
            }
        }.getOrNull()
    }

    actual fun fromLocalPath(path: String): String? {
        val raw = path.trim()
        if (raw.isEmpty()) return null
        return runCatching { Uri.fromFile(java.io.File(raw)).toString() }.getOrNull()
    }
}
