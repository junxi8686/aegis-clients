// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// URI ↔ filesystem path, without `android.net.Uri`.
//
// Two call sites today (`Screens.kt` share/export path, `MigrateScreen`'s export
// URI) but the shape matters more than the count: Android's share/export flows
// speak `content://`, the desktop speaks `file:`, and native code (ffmpeg-ish
// attachment writes, the log exporter) needs a real path. Common code must be able
// to ask "can this be a path, and which one?" without knowing either scheme
// implementation.
//
// Deliberate asymmetry, documented so nobody treats it as a bug: a `content://`
// URI has **no** path in the general case (it is a provider handle), so
// [toLocalPath] returns `null` rather than a guess. Callers then use
// `FileStore`/`readBytes` with the URI itself.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

/** URI string ↔ absolute path conversions. */
expect object UriCodec {

    /**
     * A filesystem path for [uriString], or `null` when there is none.
     *
     * - `file:///data/...` → `/data/...`
     * - a bare path (`/data/...`, `/home/me/x.png`) → returned unchanged
     * - `content://…` (Android) / any other non-`file` scheme → `null`
     */
    fun toLocalPath(uriString: String): String?

    /**
     * The `file:` URI for an absolute [path] — what an `Intent.ACTION_SEND` /
     * a clipboard payload needs. `null` for blank input.
     *
     * Android produces `file:///…`, desktop `file:/…` (single slash). Both are
     * valid `file:` URIs; nothing should compare these strings across platforms.
     */
    fun fromLocalPath(path: String): String?
}
