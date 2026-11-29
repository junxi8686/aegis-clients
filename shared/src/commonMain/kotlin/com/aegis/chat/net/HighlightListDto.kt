// ── SHARED (phase 4 / S4-3) ─────────────────────────────────────────────────
// Moved here from `android/app/.../chat/net/RoomExtrasJson.kt` **as the DTO
// only**: the wire parser (`HighlightListDto.fromJson`) needs `org.json`, which
// common code cannot see. The parser stayed on Android as the top-level
// `parseHighlightList(json)` in that same file, and `ApiClient.roomHighlights`
// now calls it. Shape and defaults are unchanged, so no caller moved.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.net

import com.aegis.chat.data.HighlightItem

/** `GET /rooms/:id/highlights` 的一页（`items` + 上限 + 我能不能管理）。 */
data class HighlightListDto(
    val items: List<HighlightItem> = emptyList(),
    val count: Int = items.size,
    /** 服务端上限（超额时加精华会 409/400，界面直接用这条文案）。 */
    val max: Int = 0,
    /** creator/admin → 列表里出现「移出精华」。 */
    val canManage: Boolean = false,
)
