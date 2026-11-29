// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// Server-invite QR codes (`ui/QrCode.kt`), without `android.graphics.Bitmap`.
//
// zxing's `QRCodeWriter` is a plain JVM jar, so both actuals use it — Android
// keeps `com.google.zxing:core` (already a dependency), desktop adds the same
// coordinate. It cannot live in `commonMain`: zxing publishes no multiplatform
// artifact, exactly like Tink (`build.gradle.kts` KDoc on `tinkVersion`).
//
// The whole server descriptor goes into the code (address + name + protocol), so
// one scan replaces typing an IP. That also means the payload can exceed what a
// version-40 code holds at a given error-correction level; `null` is the honest
// answer and the screen then shows "复制邀请链接" instead.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

import androidx.compose.ui.graphics.ImageBitmap

/** QR rendering. */
expect object QR {

    /**
     * Renders [content] as a black-on-white square QR [ImageBitmap] of
     * [size] × [size] px (quiet zone included, margin 1 module).
     *
     * [size] is a pixel budget, not a module count: zxing picks the smallest
     * version that fits [content] at error-correction level M and scales it to
     * [size]. `null` when [content] is empty or too long for a QR code.
     */
    fun encode(content: String, size: Int = 768): ImageBitmap?
}
