// ── SHARED (phase 3 / S3-c) ─────────────────────────────────────────────────
// Replacement for the deleted android `ui/QrCode.kt`.
//
// What was deleted: `generateQrCode()` (zxing → `android.graphics.Bitmap` →
// `asImageBitmap()`) and `rememberQrCode()`. Both are now served by the S1 seam
// `platform/QR.encode(content, size): ImageBitmap?` — the Android actual does the
// same zxing call and the same pixel loop, the desktop actual does the same thing
// without a `Bitmap` in between. Nothing Android-specific is left in the UI layer.
//
// Why a composable instead of inlining `QR.encode(...)?.let { Image(it) }` at
// every call site (8 of them, in 5 files):
//   * `QR.encode` walks size² pixels — calling it straight from composition would
//     re-run that on **every** recomposition. The old `rememberQrCode` memoised
//     with `remember(content, size)`; this keeps exactly that.
//   * the seam returns `ImageBitmap?` (null = the payload does not fit a QR code
//     at EC level M), while `androidx.compose.foundation.Image` wants a non-null
//     bitmap. One branch here beats eight.
//   * call sites stay one-liners with no new imports: same package
//     (`com.aegis.chat.ui`), and this file is the only one that imports the seam.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.ui

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.aegis.chat.platform.QR

/**
 * 画一张二维码：`rememberQrCode` 的跨平台替身。
 *
 * [content] 是二维码要装的字符串（服务器邀请、好友链接、迁移票据……），
 * [size] 是像素预算而不是模块数 —— zxing 选最小的、容得下 [content] 的版本
 * （纠错级别 M），再缩放到 [size] × [size]。
 *
 * **装不下就不画**：内容为空或超过该纠错级别能容纳的长度时 [QR.encode] 返回
 * `null`，这里直接什么都不渲染（不会崩，也不会画一个空白方块假装是码）。
 * 调用方那层 `if (link.isNotBlank())` 的白底 `Surface` 仍在，所以最坏情况是一块
 * 干净的空白板；真要兜底文案，交给宿主按业务加（和「复制邀请链接」按钮同一处）。
 */
@Composable
fun QrImage(
    content: String,
    size: Int = 768,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
) {
    val bitmap = remember(content, size) { QR.encode(content, size) }
    if (bitmap != null) {
        Image(bitmap = bitmap, contentDescription = contentDescription, modifier = modifier)
    }
}
