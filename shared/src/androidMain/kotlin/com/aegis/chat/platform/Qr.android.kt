// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// Android actual of `QR`.
//
// The body of `ui/QrCode.kt` with the Compose wrapper removed: zxing builds the
// module matrix, we paint it into an `ARGB_8888` bitmap and hand Compose an
// `ImageBitmap`. Same hints as before — `MARGIN = 1` (a code that fills the frame
// scans reliably on a phone camera) and UTF-8.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

actual object QR {

    private const val BLACK = 0xFF000000.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()

    actual fun encode(content: String, size: Int): ImageBitmap? {
        if (content.isBlank()) return null
        val px = size.coerceIn(64, 4096)
        return runCatching {
            val matrix = QRCodeWriter().encode(
                content,
                BarcodeFormat.QR_CODE,
                px,
                px,
                mapOf(
                    EncodeHintType.MARGIN to 1,
                    EncodeHintType.CHARACTER_SET to "UTF-8",
                ),
            )
            val pixels = IntArray(px * px)
            for (y in 0 until px) {
                val rowOffset = y * px
                for (x in 0 until px) {
                    pixels[rowOffset + x] = if (matrix.get(x, y)) BLACK else WHITE
                }
            }
            val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
            bitmap.setPixels(pixels, 0, px, 0, 0, px, px)
            bitmap.asImageBitmap()
        }.getOrNull()
    }
}
