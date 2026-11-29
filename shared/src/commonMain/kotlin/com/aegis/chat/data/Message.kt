// ── SHARED (phase 2) ─────────────────────────────────────────────────────────
// Moved here from android/app/src/main/java/com/aegis/chat/data/DemoData.kt
// (`data class Message` + the two label formatters that only it uses).
//
// Why it can live in common:
//   - `senderColor` is `androidx.compose.ui.graphics.Color`, and Compose
//     Multiplatform exposes the *same* package for common code — `shared`'s
//     commonMain already depends on `compose.foundation` (which brings
//     `ui-graphics`), so the import is unchanged;
//   - the only two JVM-isms were `String.format("%.1f …")` and
//     `"%d:%02d".format(…)`. They are re-implemented with integer arithmetic
//     below, byte-identical output for every value the app can produce
//     (`1.2 MB`, `0:07`), because common Kotlin has no `String.format`;
//   - `attachmentEnc` still points at `com.aegis.chat.net.AttachmentEnc`, which
//     moved to common in the same step (phase 2a).
//
// Everything else — field order, defaults, the `hasReply` / `isImage` / … derived
// properties, the "我" fallback — is untouched. `DemoData.kt` keeps the sample
// rows (`Account`, `Friend`, …) that the screenshot tests seed.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.data

import androidx.compose.ui.graphics.Color

/**
 * One chat message.
 *
 * The Telegram-style extras all have defaults so the existing call sites keep
 * working. They are plain copies of the quoted message (instead of a nested
 * object) so that a reply quote still renders after the original is removed.
 */
data class Message(
    val id: String,
    val sender: String? = null,
    val text: String,
    val time: String,
    val mine: Boolean = false,
    val system: Boolean = false,
    val senderColor: Color? = null,
    /** Server id of the sender (null for local-only rows). */
    val senderId: String? = null,
    /** Room this message belongs to (empty for local-only rows). */
    val roomId: String = "",
    // Reply quote: id + sender + text snapshot of the referenced message.
    val replyToId: String? = null,
    val replyToSender: String? = null,
    val replyToText: String? = null,
    // "转发自 X" marker.
    val forwardedFrom: String? = null,
    val pinned: Boolean = false,
    val edited: Boolean = false,
    /** "仅为我删除": kept in state, hidden from the list (local-only delete). */
    val deletedForMe: Boolean = false,
    /** Per-room ordering key returned by the backend (0 for local-only rows). */
    val seq: Long = 0,
    /** Delivery state for messages sent from this device. */
    val status: MessageStatus = MessageStatus.Sent,
    /** Idempotency key reused verbatim when retrying a failed send. */
    val clientMsgId: String? = null,
    /** Backend reason shown under a [MessageStatus.Failed] bubble. */
    val failureReason: String? = null,
    /** `image` for attachment messages, null for plain text. */
    val kind: String? = null,
    /** Server `/uploads` id; null for plain text rows. */
    val attachmentId: String? = null,
    /**
     * Local bytes of an image that is still uploading/sending, so the bubble
     * can show the picture immediately (never sent to the server as such).
     */
    val localImageBytes: ByteArray? = null,
    /** True when this row was decrypted from an E2EE payload (shows a lock). */
    val encrypted: Boolean = false,
    /** True for messages that predate E2EE (no `enc` metadata -> "未加密（旧消息）"). */
    val notEncrypted: Boolean = false,
    /** True when the payload could not be authenticated/decrypted. */
    val decryptFailed: Boolean = false,
    /** True while the epoch key for this message is still being fetched. */
    val decryptionPending: Boolean = false,
    /** Original file name for `kind=file` or an encrypted image caption bubble. */
    val fileName: String? = null,
    val fileMime: String? = null,
    /** Plaintext size in bytes (0 when unknown, e.g. legacy plaintext attachments). */
    val fileSize: Long = 0L,
    /** Local bytes of a file that is still uploading (never sent as such). */
    val localFileBytes: ByteArray? = null,
    /** Epoch metadata of the encrypted attachment blob; null = legacy plaintext. */
    val attachmentEnc: com.aegis.chat.net.AttachmentEnc? = null,
    /** True when the attachment blob could not be decrypted (wrong/missing epoch key). */
    val attachmentFailed: Boolean = false,
    /** True while the encrypted attachment is still uploading. */
    val attachmentUploading: Boolean = false,
    /** Voice-message length in ms (0 for text/image/file rows). */
    val durationMs: Long = 0L,
    /**
     * True when another room member's read cursor already covers this message
     * (backend READ receipts). Own messages show ✓ for submitted, ✓✓ for read.
     */
    val readByOthers: Boolean = false,
    /** True when another member who sent this row is currently online (presence). */
    val senderOnline: Boolean = false,
    /** Server timestamp in epoch millis (0 for local-only rows), for list ordering. */
    val createdAtMillis: Long = 0,
    /**
     * 0.1.1「@所有人」：这条消息带了 `mentionsAll`。气泡据此高亮，
     * 让人一眼看出它@了整个房间（服务端限频 3 次/小时）。
     */
    val mentionsAll: Boolean = false,
    /**
     * 0.1.13 名片消息：指向的那个人（`kind = "card"`）。
     *
     * 和 [com.aegis.chat.net.MessageDto.cardUserId] 同一个值；服务端原样存，
     * **人走了它也还在**，所以卡片降级时还能知道"这是谁的名片，只是他走了"。
     */
    val cardUserId: String? = null,
    /**
     * 0.1.13 名片里那张卡的资料（昵称 / 数字 ID / 头像）。
     *
     * null = 不是名片、老消息、或名片上的人已经注销 → 气泡按 [text] 渲染。
     */
    val cardUser: com.aegis.chat.net.CardUserDto? = null,
) {
    val hasReply: Boolean get() = replyToId != null

    /** 0.1.13：这条能不能画成名片卡（有目标资料才算）。 */
    val isCard: Boolean get() = kind == "card" && cardUser != null

    /** True when the bubble should render an image instead of text. */
    val isImage: Boolean get() = kind == "image" && (attachmentId != null || localImageBytes != null)

    /** True when the bubble should render a file row instead of text. */
    val isFile: Boolean get() = kind == "file" && (attachmentId != null || localFileBytes != null)

    /** True when the bubble should render a voice row (play button + duration). */
    val isVoice: Boolean get() = kind == "voice" && (attachmentId != null || localFileBytes != null)

    /** "0:07" style voice length for the bubble; falls back to the meta duration. */
    val voiceDurationMs: Long get() = if (durationMs > 0) durationMs else (attachmentEnc?.durationMs ?: 0L)

    /** One-line summary used by the pinned banner and reply quote. */
    val summary: String
        get() = when {
            isVoice -> "[语音] ${formatVoiceDuration(voiceDurationMs)}"
            isImage -> if (text.isBlank()) "[图片]" else "[图片] ${text.replace('\n', ' ')}"
            isFile -> "[文件] ${fileName ?: text.ifBlank { "附件" }}"
            // 0.1.13 名片：引用/置顶条显示「[名片] 昵称」，不是一串换行文本。
            isCard -> "[名片] ${(cardUser?.nickname ?: text).replace('\n', ' ')}"
            else -> text.replace('\n', ' ')
        }.let { if (it.length > 42) it.take(42) + "…" else it }

    /** "1.2 MB" style size label for file bubbles. */
    val fileSizeLabel: String get() = formatFileSize(fileSize)

    /** Display name of the sender: "我" for my own messages. */
    val displaySender: String get() = sender ?: "我"
}

/**
 * Human-readable byte size (e.g. `1.2 MB`); shared by file bubbles/preview.
 *
 * Same output as the Android original's `String.format("%.1f KB", …)`, computed
 * with integers: common Kotlin has no `String.format`, and round-tripping
 * through `Double` would drag in locale-dependent formatting anyway.
 */
fun formatFileSize(bytes: Long): String = when {
    bytes <= 0L -> ""
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "${scaledDecimal(bytes, 1024L, 1)} KB"
    bytes < 1024L * 1024L * 1024L -> "${scaledDecimal(bytes, 1024L * 1024L, 1)} MB"
    else -> "${scaledDecimal(bytes, 1024L * 1024L * 1024L, 2)} GB"
}

/**
 * `numerator / denominator` with [decimals] fractional digits, rounded half-up.
 *
 * Splits the division so `numerator * 10^decimals` never overflows, which the
 * GB branch would otherwise do for a `Long.MAX_VALUE` blob.
 */
private fun scaledDecimal(numerator: Long, denominator: Long, decimals: Int): String {
    val whole = numerator / denominator
    val remainder = numerator % denominator
    var scale = 1L
    repeat(decimals) { scale *= 10L }
    // remainder < denominator (≤ 2^30) and scale ≤ 100, so this cannot overflow.
    val fraction = (remainder * scale + denominator / 2L) / denominator
    return if (fraction >= scale) {
        "${whole + 1L}.${"0".repeat(decimals)}"
    } else {
        "$whole.${fraction.toString().padStart(decimals, '0')}"
    }
}

/** "0:07" / "1:23" voice-message length label. */
fun formatVoiceDuration(durationMs: Long): String {
    val totalSeconds = ((durationMs + 500) / 1000).coerceAtLeast(0)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "$minutes:${seconds.toString().padStart(2, '0')}"
}
