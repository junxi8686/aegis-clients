// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// The 32 `Bitmap` references and the `BitmapFactory` work behind them.
//
// Downsampling is the point of this interface, not a detail: the backend has no
// thumbnails, so a 12 MP chat photo is decoded at 720 px for the bubble
// (`DataSaver.THUMB_MAX_SIDE_PX`) and re-encoded at 1600 px / q82 before upload.
// Doing that with `inSampleSize` (power-of-two) is what keeps a long chat list
// from OOM-ing on a low-RAM device; a naive `decode → scale` would allocate the
// full bitmap first.
//
// Return types are nullable: decoding garbage/empty bytes and encoding with a
// missing codec are both normal outcomes, and `null` is what every existing call
// site already handled (they all had `?: return` / `try { } catch { null }`).
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

import androidx.compose.ui.graphics.ImageBitmap

/** Decode / scale / encode, with the memory rules the app relies on. */
expect object ImageCodec {

    /**
     * Decodes [bytes], downsampled so the longest edge is at most [maxSide] px.
     *
     * [maxSide] `<= 0` means "no limit". Android uses `inJustDecodeBounds` +
     * `inSampleSize` (power-of-two) and then a linear scale to hit [maxSide]
     * exactly; desktop uses `ImageIO` + `Graphics2D` bilinear scaling.
     *
     * `null` when the bytes are not a decodable image (or decoding OOMs, which is
     * caught on purpose — an unreadable picture must not take the screen down).
     */
    fun decodeSampled(bytes: ByteArray, maxSide: Int = 0): ImageBitmap?

    /**
     * Re-encodes [bytes] as JPEG with the longest edge capped at [maxSide] and
     * [quality] (1–100).
     *
     * Transparency is flattened onto white — JPEG has no alpha, and the previous
     * Android implementation did exactly that (`Media.encodeJpeg`), because a
     * transparent PNG avatar would otherwise come out with black corners.
     *
     * `null` when the input cannot be decoded or the encoder fails.
     */
    fun compressToJpeg(bytes: ByteArray, maxSide: Int = 0, quality: Int = 82): ByteArray?
}
