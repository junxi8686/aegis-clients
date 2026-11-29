package com.aegis.chat.data

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.json.JSONObject

/**
 * 群公告板的实时信号（`notice_updated` / `notice_read`）。
 *
 * 为什么单独开一条总线，而不是往 `shared` 的 `ServerEvent` 里加两个子类型：
 * `ServerEvent` 是 shared 模块的 sealed interface，桌面端对它做了**穷尽 when**
 * （没有 else 分支）；往里面加子类型等于顺手改掉桌面端的编译期契约。这里只
 * 在 Android 侧用一条旁路（和 `MigrateSignalBus` 同样的做法）把帧转给
 * `AnnouncementController`，shared 一个字都不用动。
 *
 * 服务端（`aegis-server` `PUT /rooms/:id/notice`、`POST /rooms/:id/notice/read`）
 * 已经会 `broadcastRoom` 这两帧，所以公告文本/已读人数可以真正实时更新，不用再靠
 * 轮询。
 */
object NoticeHub {

    /** 一帧公告信号。[kind] 是服务端的 `t` 字段原值。 */
    data class Signal(
        val kind: String,
        val roomId: String,
        /** `notice_updated` 才带：公告正文（可能为空 = 已清除）。 */
        val text: String? = null,
        val updatedAt: String? = null,
        /** `notice_read` 才带：是谁读的。 */
        val userId: String? = null,
        val readByCount: Int? = null,
        val memberCount: Int? = null,
    ) {
        val isNoticeRead: Boolean get() = kind == KIND_READ
    }

    const val KIND_UPDATED = "notice_updated"
    const val KIND_READ = "notice_read"

    /** 只保留最新的一帧就够（公告是「最终状态」语义，不要求逐条回放）。 */
    private val _signals = MutableSharedFlow<Signal>(replay = 0, extraBufferCapacity = 8)

    val signals: SharedFlow<Signal> = _signals.asSharedFlow()

    fun publish(signal: Signal) {
        _signals.tryEmit(signal)
    }

    /**
     * 从一帧原始 WS 文本里取出公告信号；不是公告帧就返回 null。
     *
     * [WsClient][com.aegis.chat.net.WsClient] 在 `onMessage` 里先做一次**廉价**
     * 的关键字判断（`contains("notice_")`），命中才进来解析，所以普通消息帧
     * 不会多付一次 `JSONObject` 解析。
     */
    fun parse(text: String): Signal? {
        val json = try {
            JSONObject(text)
        } catch (_: Exception) {
            return null
        }
        val kind = json.optString("t").ifBlank { json.optString("type") }
        if (kind != KIND_UPDATED && kind != KIND_READ) return null
        val roomId = json.optString("roomId", json.optString("room", ""))
        if (roomId.isBlank()) return null
        val notice = json.optJSONObject("notice")
        // `notice_read` 把计数摊在帧顶层；`notice_updated` 把整块 notice 放在
        // `notice` 里（服务端 `publicNotice` 带 readByCount/memberCount），两种都认。
        fun count(name: String): Int? = when {
            json.has(name) -> json.optInt(name, 0)
            notice != null && notice.has(name) -> notice.optInt(name, 0)
            else -> null
        }
        return Signal(
            kind = kind,
            roomId = roomId,
            text = notice?.optString("text"),
            updatedAt = notice?.optString("updatedAt")?.takeIf { it.isNotBlank() },
            userId = json.optString("userId").takeIf { it.isNotBlank() },
            readByCount = count("readByCount"),
            memberCount = count("memberCount"),
        )
    }
}
