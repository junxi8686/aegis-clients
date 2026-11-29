// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// Android actual of `ImageCodec`.
//
// Same two algorithms the app already shipped, moved out of `ui/Media.kt` and
// `data/DataSaver.kt` expression-for-expression:
//
//  - `inJustDecodeBounds` → power-of-two `inSampleSize` → linear scale. Sampling
//    first is the whole point: a 12 MP photo decodes to ~720 px for a bubble
//    without ever allocating the full bitmap (`DataSaver.THUMB_MAX_SIDE_PX`).
//  - JPEG has no alpha, so the encoder flattens onto white before compressing
//    (`Media.encodeJpeg`), otherwise transparent PNG avatars come out black.
//
// One deliberate difference from the old helpers: **nothing is `recycle()`d**.
// `Bitmap.asImageBitmap()` wraps the `Bitmap` (no copy), so recycling after
// wrapping would hand Compose a freed native buffer and crash on first draw. On
// API 26+ pixel data lives on the Java heap, so dropping the reference is enough;
// the old code's explicit recycling only applied to intermediate bitmaps it no
// longer returned.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.ByteArrayOutputStream

actual object ImageCodec {

    actual fun decodeSampled(bytes: ByteArray, maxSide: Int): ImageBitmap? {
        if (bytes.isEmpty()) return null
        return try {
            val bounds = boundsOf(bytes) ?: return null
            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSizeFor(bounds.first, bounds.second, maxSide)
            }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                ?: return null
            scaleDown(decoded, maxSide).asImageBitmap()
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        }
    }

    actual fun compressToJpeg(bytes: ByteArray, maxSide: Int, quality: Int): ByteArray? {
        if (bytes.isEmpty()) return null
        return try {
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            encodeJpeg(scaleDown(decoded, maxSide), quality)
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        }
    }
}

/** `(width, height)` without allocating pixels, or `null` when the bytes are not an image. */
private fun boundsOf(bytes: ByteArray): Pair<Int, Int>? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    return bounds.outWidth to bounds.outHeight
}

/** Largest power of two such that the decoded longest edge stays ≥ [maxSide]. */
private fun sampleSizeFor(width: Int, height: Int, maxSide: Int): Int {
    if (maxSide <= 0) return 1
    var sample = 1
    val longest = maxOf(width, height)
    while (longest / (sample * 2) >= maxSide) sample *= 2
    return sample
}

private fun scaleDown(bitmap: Bitmap, maxSide: Int): Bitmap {
    if (maxSide <= 0) return bitmap
    val longest = maxOf(bitmap.width, bitmap.height)
    if (longest <= maxSide) return bitmap
    val ratio = maxSide.toFloat() / longest
    return Bitmap.createScaledBitmap(
        bitmap,
        (bitmap.width * ratio).toInt().coerceAtLeast(1),
        (bitmap.height * ratio).toInt().coerceAtLeast(1),
        true,
    )
}

private fun encodeJpeg(bitmap: Bitmap, quality: Int): ByteArray? {
    val output = ByteArrayOutputStream()
    val written = if (bitmap.hasAlpha()) {
        val flattened = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        Canvas(flattened).apply {
            drawColor(android.graphics.Color.WHITE)
            drawBitmap(bitmap, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG))
        }
        flattened.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(1, 100), output)
    } else {
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(1, 100), output)
    }
    return if (written) output.toByteArray() else null
}
