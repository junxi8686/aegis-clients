// ── SHARED (phase 4 / S4-3) ─────────────────────────────────────────────────
// Capability interface: the group file browser (0.1.10) — list pages, byte
// totals, and deleting one attachment.
// Declarations only — see `RoomsApi.kt` for the rules.
//
// 实现里 `roomFiles(..., limit = RoomFilesWire.PAGE_LIMIT)` 的默认值搬到了这里：
// `RoomFilesWire.PAGE_LIMIT` 是 android 侧常量对象（值 50），注释里抄成了字面量
// `50`，语义与实现原来的默认值一致。
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.net

import com.aegis.chat.data.RoomFilePage
import com.aegis.chat.data.RoomFileStats

/** 群文件能力。 */
interface RoomFilesApi {

    /** `GET /rooms/:id/files?type=&cursor=&limit=`；[cursor] 为 `null` 取第一页。 */
    suspend fun roomFiles(roomId: String, type: String, cursor: String? = null, limit: Int = 50): RoomFilePage

    /** `GET /rooms/:id/files/stats`。 */
    suspend fun roomFileStats(roomId: String): RoomFileStats

    /** `DELETE /rooms/:id/files/:messageId`；`null` = 成功。 */
    suspend fun deleteRoomFile(roomId: String, messageId: String): String?
}
