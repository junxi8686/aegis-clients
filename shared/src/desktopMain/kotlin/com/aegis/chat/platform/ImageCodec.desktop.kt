// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// Desktop actual of `ImageCodec` (ImageIO + Graphics2D).
//
// Behavioural parity with the Android actual, which is what matters — a bubble
// must look the same and a re-encoded upload must be the same size class:
//  - scale so the longest edge is at most `maxSide`, bilinear + quality hints
//    (the AWT equivalent of `Bitmap.createScaledBitmap(..., filter = true)`);
//  - flatten transparency onto white before writing JPEG, for the same reason
//    (`Bitmap.hasAlpha()` branch on Android): a transparent PNG avatar would come
//    out with black corners otherwise;
//  - explicit `compressionQuality` through `ImageWriteParam` — `ImageIO.write()`
//    has no quality argument and defaults to ~0.75, which would make desktop
//    uploads visibly worse than Android's q82.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

actual object ImageCodec {

    actual fun decodeSampled(bytes: ByteArray, maxSide: Int): ImageBitmap? {
        if (bytes.isEmpty()) return null
        return runCatching {
            val source = ImageIO.read(ByteArrayInputStream(bytes))
            if (source == null) null else scale(source, maxSide).toComposeImageBitmap()
        }.getOrNull()
    }

    actual fun compressToJpeg(bytes: ByteArray, maxSide: Int, quality: Int): ByteArray? {
        if (bytes.isEmpty()) return null
        return runCatching {
            val source = ImageIO.read(ByteArrayInputStream(bytes))
            if (source == null) null else writeJpeg(flatten(scale(source, maxSide)), quality)
        }.getOrNull()
    }
}

private fun scale(source: BufferedImage, maxSide: Int): BufferedImage {
    if (maxSide <= 0) return source
    val longest = maxOf(source.width, source.height)
    if (longest <= maxSide) return source
    val ratio = maxSide.toDouble() / longest
    val width = (source.width * ratio).toInt().coerceAtLeast(1)
    val height = (source.height * ratio).toInt().coerceAtLeast(1)
    val target = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
    val graphics = target.createGraphics()
    try {
        graphics.setRenderingHint(
            RenderingHints.KEY_INTERPOLATION,
            RenderingHints.VALUE_INTERPOLATION_BILINEAR,
        )
        graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        graphics.drawImage(source, 0, 0, width, height, null)
    } finally {
        graphics.dispose()
    }
    return target
}

private fun flatten(image: BufferedImage): BufferedImage {
    if (!image.colorModel.hasAlpha()) return image
    val target = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_RGB)
    val graphics = target.createGraphics()
    try {
        graphics.color = Color.WHITE
        graphics.fillRect(0, 0, image.width, image.height)
        graphics.drawImage(image, 0, 0, null)
    } finally {
        graphics.dispose()
    }
    return target
}

private fun writeJpeg(image: BufferedImage, quality: Int): ByteArray? {
    val writers = ImageIO.getImageWritersByFormatName("jpeg")
    if (!writers.hasNext()) return null
    val writer = writers.next()
    val params = writer.defaultWriteParam
    if (params.canWriteCompressed()) {
        params.compressionMode = ImageWriteParam.MODE_EXPLICIT
        params.compressionQuality = quality.coerceIn(1, 100) / 100f
    }
    val buffer = ByteArrayOutputStream()
    val stream = ImageIO.createImageOutputStream(buffer)
    if (stream == null) {
        writer.dispose()
        return null
    }
    try {
        writer.output = stream
        writer.write(null, IIOImage(image, null, null), params)
        stream.flush()
    } finally {
        runCatching { stream.close() }
        writer.dispose()
    }
    return buffer.toByteArray()
}
