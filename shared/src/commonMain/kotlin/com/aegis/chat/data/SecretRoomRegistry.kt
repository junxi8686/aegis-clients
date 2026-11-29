// ── SHARED (phase 4 / S4) ────────────────────────────────────────────────────
// Moved verbatim from android/app/src/main/java/com/aegis/chat/data/ — package
// unchanged, so not one call site moved with it.
//
// The one edit: `@Volatile private var ids: Set<String>` → `MutableStateFlow`.
// `@Volatile` is `kotlin.jvm.Volatile`, which commonMain cannot see (the module
// compiles metadata for every target, not just the two JVM ones). A StateFlow's
// `value` swap is the same "publish an immutable Set" contract — reads stay
// atomic, writes stay visible to the other thread — and it is the idiom the
// rest of this package already uses (`AppVisibility`, `SyncProgress`,
// `LinkStatusStore`). Public API is byte-for-byte the same.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.data

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * 「哪些房间是私密聊天」的进程内注册表（`RoomDto.encryption == "e2ee"`）。
 *
 * 为什么需要它：私密聊天（Telegram 式 Secret Chat）的消息**不进全局搜索索引**
 * （`SearchIndex`），而索引层只认 `ChatCache`，缓存里的房间行没有加密模式字段。
 * 所以由拥有房间列表的一方（`ChatSession`）把 id 发布到这里，索引同步时跳过这些房间。
 *
 * 只放 id，不放任何消息内容；进程退出即失效（下次登录会重新发布）。
 */
object SecretRoomRegistry {

    private val ids = MutableStateFlow<Set<String>>(emptySet())

    /** 由 `ChatSession` 在房间列表变化时调用（只在内容真的变化时写入）。 */
    fun publish(roomIds: Set<String>) {
        if (ids.value != roomIds) ids.value = roomIds
    }

    /** 这个房间是私密聊天（不索引、不参与全局搜索）。 */
    fun isSecret(roomId: String?): Boolean =
        !roomId.isNullOrBlank() && roomId in ids.value

    /** 当前已知的私密聊天 id（测试/诊断用）。 */
    fun snapshot(): Set<String> = ids.value

    /** 退出登录/切账号时清空。 */
    fun clear() {
        ids.value = emptySet()
    }
}
