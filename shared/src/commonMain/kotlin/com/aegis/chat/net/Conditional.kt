// ── SHARED (phase 4 / S4-3) ─────────────────────────────────────────────────
// Moved here from `android/app/.../chat/net/ApiClient.kt` (byte-for-byte) so the
// capability interfaces ([RoomsApi.roomsIfChanged], [MessagesApi.messagesIfChanged],
// [ServerApi.serverInfoIfChanged]) can name it from `commonMain`.
//
// Android's `ApiClient` is in the same package, so nothing there had to change.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.net

/**
 * 条件请求（`If-None-Match`）的应答。
 *
 * [notModified] 为 true 表示服务端回了 304：正文没有、也不该重新解析，
 * [value] 为 null，调用方继续用上次那份数据（[etag] 也原样留着）。
 */
data class Conditional<T>(
    val value: T?,
    val etag: String?,
    val notModified: Boolean,
)
