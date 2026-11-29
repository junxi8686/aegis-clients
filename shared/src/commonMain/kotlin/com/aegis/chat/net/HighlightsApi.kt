// ── SHARED (phase 4 / S4-3) ─────────────────────────────────────────────────
// Capability interface: pinned highlights of a room (0.1.10).
// Declarations only — see `RoomsApi.kt` for the rules.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.net

/** 精华消息能力。 */
interface HighlightsApi {

    /** `GET /rooms/:id/highlights`。 */
    suspend fun roomHighlights(roomId: String): HighlightListDto

    /** `POST /rooms/:id/highlights`；`null` = 成功，非空 = 错误文案。 */
    suspend fun addHighlight(roomId: String, messageId: String): String?

    /** `DELETE /rooms/:id/highlights/:messageId`；`null` = 成功。 */
    suspend fun removeHighlight(roomId: String, messageId: String): String?
}
