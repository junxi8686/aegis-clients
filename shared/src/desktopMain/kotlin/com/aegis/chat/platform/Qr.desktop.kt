// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// Desktop actual of `QR` — same zxing matrix, painted into an AWT image.
//
// Parity with the Android actual: identical hints (`MARGIN = 1`, UTF-8) and the
// identical pixel budget, so a server invite scanned on desktop and on Android
// produces the same module grid (different raster size only).
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.awt.image.BufferedImage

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
            val image = BufferedImage(px, px, BufferedImage.TYPE_INT_RGB)
            for (y in 0 until px) {
                for (x in 0 until px) {
                    image.setRGB(x, y, if (matrix.get(x, y)) BLACK else WHITE)
                }
            }
            image.toComposeImageBitmap()
        }.getOrNull()
    }
}
