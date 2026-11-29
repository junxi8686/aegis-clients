// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// Desktop actual of `UriCodec`.
//
// `java.net.URI` instead of `android.net.Uri`: `file:` → path via
// `java.io.File(URI)`, a bare path passes through, everything else (`http:`,
// `jar:`, …) is not a path. No `content://` exists here, which is why the desktop
// side is the simple one.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

import java.io.File
import java.net.URI

actual object UriCodec {

    actual fun toLocalPath(uriString: String): String? {
        val raw = uriString.trim()
        if (raw.isEmpty()) return null
        return runCatching {
            val uri = URI(raw)
            when {
                uri.scheme == null -> raw
                uri.scheme.equals("file", ignoreCase = true) -> File(uri).absolutePath
                else -> null
            }
        }.getOrNull()
    }

    actual fun fromLocalPath(path: String): String? {
        val raw = path.trim()
        if (raw.isEmpty()) return null
        return runCatching { File(raw).toURI().toString() }.getOrNull()
    }
}
