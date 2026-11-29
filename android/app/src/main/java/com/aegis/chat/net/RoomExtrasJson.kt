// ── ANDROID PLATFORM HALF: 0.1.10 群扩展的解析器（phase 2）───────────────────
// These were the tail of `net/ApiModels.kt`. They stay on the Android side on
// purpose — not because of `org.json` alone, but because they *produce UI-layer
// models*:
//
//   `RoomFileItem` / `RoomFilePage` / `RoomFileStats` / `HighlightItem` /
//   `HighlightKind` / `HighlightExcerpt`  →  `data/RoomExtrasModels.kt`
//
// `RoomExtrasModels.kt` is not shared yet (phase 3 candidate), so moving these
// parsers would move that whole file with them. The two **wire DTOs** of this
// section (`PollDto`, `PollOptionDto`) did move to common — they only carry
// data — and their mapping into `RoomPoll` is `DtoJson.toRoomPoll`.
//
// Nothing here changed semantically; the code is copied verbatim.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.net

import com.aegis.chat.data.HighlightExcerpt
import com.aegis.chat.data.HighlightItem
import com.aegis.chat.data.HighlightKind
import com.aegis.chat.data.RoomFileItem
import com.aegis.chat.data.RoomFilePage
import com.aegis.chat.data.RoomFileStats
import com.aegis.chat.data.parseRoomExtrasMillis
import org.json.JSONObject

// ---------------------------------------------------------------------------
// 0.1.10 群扩展：群文件 / 精华消息
//
// 服务端契约（0.1.10，smoke 2410 项全绿）：
//   GET    /rooms/:id/files?type=file|image|voice&cursor=&limit=50
//          → {items:[{id,messageId,name,size,mime,uploaderId,uploaderName,
//                     uploaderCardName,createdAt,url,type,seq,durationMs}], nextCursor}
//   GET    /rooms/:id/files/stats → {count,bytes,byType,bytesByType,uploaders[],latestAt}
//   DELETE /rooms/:id/files/:messageId → {ok,removed,mode}
//   GET    /rooms/:id/highlights → {items:[{messageId,createdAt,byId,byName,missing,message}],
//                                   count,max,canManage}
//   POST   /rooms/:id/highlights {messageId} / DELETE /rooms/:id/highlights/:messageId
//   PUT    /rooms/:id/members/me/card {cardName}
//
// 这一整段只做一件事：服务端 JSON → 界面模型（`com.aegis.chat.data.*`）。
// 界面层（`data/RoomExtrasModels.kt`）不依赖 org.json，JVM 单测可以直接跑。
// ---------------------------------------------------------------------------

/** `GET /rooms/:id/files?type=` 的取值与分页上限（服务端默认 50）。 */
object RoomFilesWire {
    const val TYPE_FILE = "file"
    const val TYPE_IMAGE = "image"
    const val TYPE_VOICE = "voice"

    /** 服务端一页的条数；客户端不传 `limit` 时服务端也按 50 给。 */
    const val PAGE_LIMIT = 50
}

/**
 * `GET /rooms/:id/files` / `/files/stats` 的解析器。
 *
 * 宽容处理：`items` 缺失（老后端回 `{ok:true}`）当空页；`nextCursor` 为空串/null
 * 当没有下一页；`id` 缺失时退回 `messageId`（两处都缺的条目直接丢弃，界面不摆死行）。
 */
object RoomFileJson {

    /** 一条群文件。服务端字段名见文件头注释。 */
    fun item(json: JSONObject): RoomFileItem {
        val messageId = json.optString("messageId", "")
        val id = json.optString("id", "").ifBlank { messageId }
        return RoomFileItem(
            id = id,
            messageId = messageId.ifBlank { id },
            // 服务端 0.1.10 起同时给 name；没有就用 id 当占位（界面还会再兜一次）。
            name = json.optString("name", ""),
            sizeBytes = json.optLong("size", 0L),
            mime = json.optString("mime", ""),
            uploaderId = json.optString("uploaderId", ""),
            // 群名片优先：同一份文件在不同人眼里都是「谁传的」而不是账号昵称。
            uploaderName = json.optString("uploaderCardName", "")
                .ifBlank { json.optString("uploaderName", "") },
            createdAtMillis = parseRoomExtrasMillis(json.optText("createdAt")),
            // 缩略图/下载要的是上传 id：服务端没单独给就退回文件 id 本身。
            attachmentId = json.optText("attachmentId")?.ifBlank { id } ?: id,
            url = json.optString("url", ""),
        )
    }

    /** 一页：`{items:[…], nextCursor}`。 */
    fun page(json: JSONObject): RoomFilePage {
        val rows = json.optJSONArray("items")?.toJsonObjects()
            ?: json.optJSONObject("data")?.optJSONArray("items")?.toJsonObjects()
            ?: emptyList()
        val items = rows.map { item(it) }.filter { it.id.isNotBlank() }
        val next = json.optText("nextCursor")?.takeIf { it.isNotBlank() }
            ?: json.optText("cursor")?.takeIf { it.isNotBlank() }
        return RoomFilePage(items = items, nextCursor = next, hasMore = next != null)
    }

    /**
     * `GET /rooms/:id/files/stats` → 界面只用「多少个 / 共多大」。
     * `bytes` 缺失时按 `bytesByType` 求和兜底（服务端两个都给，老版本可能只给后者）。
     */
    fun stats(json: JSONObject): RoomFileStats {
        // 非空局部量：`bytesByType` 在 sumOf 的 lambda 里也要能直接用（不做二次判空）。
        val byBytes: JSONObject = json.optJSONObject("bytesByType") ?: JSONObject()
        val summed = byBytes.keys().asSequence().sumOf { key -> byBytes.optLong(key, 0L) }
        return RoomFileStats(
            count = json.optInt("count", 0),
            totalBytes = json.optLong("bytes", summed),
        )
    }
}

/**
 * `GET /rooms/:id/highlights` 的解析器（S4-3 起 `HighlightListDto` 本身在 shared，
 * `org.json` 依赖留在这里，所以是顶层函数而不是 DTO 的 `companion`）。
 */
fun parseHighlightList(json: JSONObject): HighlightListDto {
    val rows = json.optJSONArray("items")?.toJsonObjects().orEmpty()
    val items = rows.mapNotNull(HighlightJson::itemOrNull)
    return HighlightListDto(
        items = items,
        count = json.optInt("count", items.size),
        max = json.optInt("max", 0),
        canManage = json.optBoolean("canManage", false),
    )
}

/**
 * 精华消息的解析器。
 *
 * 一条精华 = 一条消息的**快照**（`message` 可能为 null：原消息被删了，服务端标 `missing`）。
 * 摘要用界面层的 [HighlightExcerpt.of] 折叠空白并截断，这样列表与聊天页的行高一致。
 */
object HighlightJson {

    fun itemOrNull(json: JSONObject): HighlightItem? {
        val messageId = json.optString("messageId", "")
        if (messageId.isBlank()) return null
        val message = json.optJSONObject("message")
        val missing = json.optBoolean("missing", false) || message == null
        return HighlightItem(
            id = messageId,
            messageId = messageId,
            // 原消息没了就给空摘要，界面显示「（没有文字内容）」而不是一行空白。
            excerpt = if (missing) "" else HighlightExcerpt.of(message?.optString("text", "").orEmpty()),
            authorId = json.optString("byId", json.optString("authorId", "")),
            authorName = json.optString("byName", json.optString("authorName", "")),
            createdAtMillis = parseRoomExtrasMillis(json.optText("createdAt")),
            kind = kindOf(message),
        )
    }

    private fun kindOf(message: JSONObject?): HighlightKind = when (message?.optString("kind", "")) {
        "image" -> HighlightKind.Image
        "file" -> HighlightKind.File
        "voice" -> HighlightKind.Voice
        else -> HighlightKind.Text
    }
}
