// ── SHARED (phase 4 / S4) ────────────────────────────────────────────────────
// Moved from android/app/src/main/java/com/aegis/chat/data/RoomExtrasModels.kt
// (群文件 / 相册 / 语音 · 精华消息 · 群投票 — 400 行的本地视图模型 + 纯逻辑).
// Package unchanged, so none of the `ui/RoomExtras*.kt` call sites moved with it.
//
// Edits, all of them "same output, portable input":
//   - `lowercase(Locale.ROOT)` ×3 → `lowercase()`: `Locale` is JVM-only, and
//     common `lowercase()` is already locale-independent (root) — the three
//     call sites only lowercase ASCII MIME types / extensions;
//   - the three `DateTimeFormatter`s + `System.currentTimeMillis()` at the
//     bottom → `CommonTime` (`formatHhMm` / `format` / `isSameLocalDay`), which
//     is the same `java.time` code under an expect/actual;
//   - `parseRoomExtrasMillis` → `CommonTime.parseIsoInstantMillis`: same
//     `Instant` → `OffsetDateTime` fallback chain, plus a bare local
//     `LocalDateTime` shape it already tolerated elsewhere.
// The file was already "Android-free on purpose" (its header said so): no
// Context, no Compose, no net layer. `formatFileSize` comes from the shared
// `Message.kt`, which is what made this move mechanical.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.data

import com.aegis.chat.platform.CommonTime
import kotlin.math.roundToInt

// ---------------------------------------------------------------------------
// 0.1.x 群扩展（群文件 / 相册 / 语音、精华消息、群投票）——本地视图模型 + 纯逻辑。
//
// 这一层**不依赖 net 层**：宿主把 `ApiClient` / `RoomDto` 的 DTO 映射成这里的模型
// 再交给界面。好处是界面与状态机可以先独立完成、独立单测，接 API 时只多一段映射。
//
// 约定：
//   * 时间统一用 epoch millis（`Long`）；服务端 ISO 字符串用 [parseRoomExtrasMillis] 转。
//   * 所有格式化函数都是纯函数，不读 Context / 不碰 Compose，JVM 单测可直接调。
// ---------------------------------------------------------------------------

/** 群文件页的三个 Tab。`wire` 与 `GET /rooms/:id/files?type=` 的取值一致。 */
enum class RoomFileKind(val wire: String) {
    File("file"),
    Image("image"),
    Voice("voice"),
    ;

    companion object {
        /** MIME 优先、扩展名兜底：判断一个附件属于哪个 Tab。 */
        fun of(mime: String, name: String): RoomFileKind {
            val normalized = mime.trim().lowercase()
            when {
                normalized.startsWith("image/") -> return Image
                normalized.startsWith("audio/") -> return Voice
            }
            val ext = name.substringAfterLast('.', "").trim().lowercase()
            return when (ext) {
                "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif" -> Image
                "amr", "m4a", "aac", "opus", "ogg", "mp3", "wav", "silk", "slk" -> Voice
                else -> File
            }
        }

        /** `?type=` 里的字符串（未知按 `file`）。 */
        fun fromWire(raw: String?): RoomFileKind {
            val needle = raw?.trim()?.lowercase()
            return RoomFileKind.entries.firstOrNull { it.wire == needle } ?: File
        }
    }
}

/**
 * 群文件列表里的一条（聚合自一条带附件的消息）。
 *
 * 字段与服务端 `GET /rooms/:id/files` 一一对应；[attachmentId] 是图片缩略图/下载
 * 真正要的那个 id（`imageLoader(attachmentId)`、`ApiClient.downloadAttachment`）。
 */
data class RoomFileItem(
    val id: String,
    val messageId: String,
    val name: String,
    val sizeBytes: Long = 0L,
    val mime: String = "",
    val uploaderId: String = "",
    val uploaderName: String = "",
    val createdAtMillis: Long = 0L,
    val attachmentId: String = "",
    val url: String = "",
) {
    /** 该条目归属的 Tab（服务端已按 type 筛选，这里只用于图标/交互分支）。 */
    val kind: RoomFileKind get() = RoomFileKind.of(mime, name)

    /** `1.2 MB`；没有大小时给一个占位横杠。 */
    val sizeLabel: String get() = formatFileSize(sizeBytes).ifBlank { "—" }
}

/** 一页群文件（服务端分页 50）。 */
data class RoomFilePage(
    val items: List<RoomFileItem> = emptyList(),
    val nextCursor: String? = null,
    val hasMore: Boolean = false,
)

/** `GET /rooms/:id/files/stats` 的结果，显示在群文件页标题下方（可选）。 */
data class RoomFileStats(
    val count: Int = 0,
    val totalBytes: Long = 0L,
)

/** 同一上传人的一段文件（列表按「上传人分组、时间倒序」）。 */
data class RoomFileGroup(
    val uploaderId: String,
    val uploaderName: String,
    val items: List<RoomFileItem>,
) {
    val count: Int get() = items.size
    val totalBytes: Long get() = items.sumOf { it.sizeBytes }
}

/**
 * 群文件列表的排版单元：`LazyColumn` 只认这一层，所以分组表头、单行、九宫格行
 * 都能直接 `items(rows, key = { it.key })`，不用嵌套 lazy 布局。
 */
sealed interface RoomFileRow {
    /** `LazyColumn` 的稳定 key。 */
    val key: String

    data class Header(
        val uploaderId: String,
        val uploaderName: String,
        val count: Int,
    ) : RoomFileRow {
        override val key: String get() = "room-file-header-$uploaderId"
    }

    data class Entry(val item: RoomFileItem) : RoomFileRow {
        override val key: String get() = "room-file-${item.id}"
    }

    /** 相册 Tab 的一行（1–3 张缩略图）。 */
    data class PhotoStrip(val items: List<RoomFileItem>) : RoomFileRow {
        override val key: String get() = "room-photo-${items.firstOrNull()?.id.orEmpty()}"
    }
}

object RoomFilesGrouping {

    /** 没有上传人 id 也没有昵称时的桶 key。 */
    private const val UNKNOWN_KEY = "\u0000unknown"

    /**
     * 时间倒序 + 按上传人分组：分组顺序 = 各人最新一条的时间顺序，组内仍是时间倒序。
     *
     * [unknownUploader] 是「上传人未知」的显示文案，由界面从 `GroupExtrasStrings` 传进来
     * （这一层不持有任何用户可见文案）。
     */
    fun group(
        items: List<RoomFileItem>,
        unknownUploader: String = "",
    ): List<RoomFileGroup> {
        val sorted = items.sortedByDescending { it.createdAtMillis }
        val buckets = LinkedHashMap<String, MutableList<RoomFileItem>>()
        val names = HashMap<String, String>()
        sorted.forEach { item ->
            val key = item.uploaderId.ifBlank {
                item.uploaderName.ifBlank { UNKNOWN_KEY }
            }
            buckets.getOrPut(key) { mutableListOf() }.add(item)
            if (!names.containsKey(key)) {
                names[key] = item.uploaderName.ifBlank { unknownUploader }
            }
        }
        return buckets.map { (key, bucket) ->
            RoomFileGroup(
                uploaderId = if (key == UNKNOWN_KEY) "" else key,
                uploaderName = names[key].orEmpty(),
                items = bucket,
            )
        }
    }
}

object RoomFilesLayout {

    /** 相册 Tab 一行几张。 */
    const val PHOTO_COLUMNS = 3

    /**
     * 把分好组的文件摊平成 `LazyColumn` 的行序列。
     * [grid] = true（相册 Tab）时每 3 张一行，否则一条一行。
     */
    fun rows(groups: List<RoomFileGroup>, grid: Boolean): List<RoomFileRow> {
        val out = ArrayList<RoomFileRow>()
        groups.forEach { group ->
            out += RoomFileRow.Header(group.uploaderId, group.uploaderName, group.count)
            if (grid) {
                group.items.chunked(PHOTO_COLUMNS).forEach { out += RoomFileRow.PhotoStrip(it) }
            } else {
                group.items.forEach { out += RoomFileRow.Entry(it) }
            }
        }
        return out
    }
}

// ---------------------------------------------------------------------------
// 精华消息
// ---------------------------------------------------------------------------

/** 精华消息的原始消息类型（只影响行首小图标）。 */
enum class HighlightKind { Text, Image, File, Voice }

/** 一条精华消息（服务端 `room.highlights` 的一条）。 */
data class HighlightItem(
    val id: String,
    val messageId: String,
    val excerpt: String = "",
    val authorId: String = "",
    val authorName: String = "",
    val createdAtMillis: Long = 0L,
    val kind: HighlightKind = HighlightKind.Text,
)

object HighlightExcerpt {

    /** 列表里摘要的最大长度。 */
    const val MAX_LENGTH: Int = 120

    /** 折叠换行/多余空格后截断（保留原消息开头，够长就加省略号）。 */
    fun of(text: String, maxLength: Int = MAX_LENGTH): String {
        val collapsed = text.replace(Regex("\\s+"), " ").trim()
        if (collapsed.length <= maxLength) return collapsed
        val cut = maxLength.coerceAtLeast(1)
        return collapsed.take(cut - 1).trimEnd() + "…"
    }
}

// ---------------------------------------------------------------------------
// 群投票
// ---------------------------------------------------------------------------

data class PollOption(
    val id: String,
    val text: String,
    val votes: Int = 0,
)

/**
 * 一个群投票（服务端 `room.polls` 的一条）。
 *
 * [myOptionIds] = 我投了哪些选项（没投就是空集）；[closed] 只表示「被提前结束」，
 * 到期算不算结束统一走 [PollMath.isEnded]（服务端读时判定，客户端也按时间判）。
 */
data class RoomPoll(
    val id: String,
    val question: String,
    val options: List<PollOption> = emptyList(),
    val multiple: Boolean = false,
    val anonymous: Boolean = false,
    val creatorId: String = "",
    val creatorName: String = "",
    val createdAtMillis: Long = 0L,
    val endsAtMillis: Long? = null,
    val closed: Boolean = false,
    val myOptionIds: Set<String> = emptySet(),
    val voterCount: Int = 0,
) {
    /** 全部选项票数之和（多选时 = 总票数，不等于投票人数）。 */
    val optionVotes: Int get() = options.sumOf { it.votes }

    val hasVoted: Boolean get() = myOptionIds.isNotEmpty()

    fun isMine(optionId: String): Boolean = optionId in myOptionIds
}

object PollMath {

    /** 是否已经结束：管理员提前结束，或到了截止时间。 */
    fun isEnded(poll: RoomPoll, nowMillis: Long): Boolean {
        if (poll.closed) return true
        val end = poll.endsAtMillis ?: return false
        return nowMillis >= end
    }

    /** 还能不能投票（[canSend] 给只读频道/禁言留一个口子）。 */
    fun canVote(poll: RoomPoll, nowMillis: Long, canSend: Boolean = true): Boolean =
        canSend && !isEnded(poll, nowMillis)

    /** 「结束投票」按钮：只有创建者/管理员，且还没被结束过。 */
    fun canClose(poll: RoomPoll, isManager: Boolean): Boolean = isManager && !poll.closed

    fun totalVotes(poll: RoomPoll): Int = poll.options.sumOf { it.votes }

    /** 百分比（0–100，四舍五入）；总票数为 0 时全部按 0 显示。 */
    /**
     * 服务端口径：百分比 = 该选项票数 / **投票人数**（voterCount）。
     *
     * 多选时各选项之和会超过 100%，这是服务端 `options[].percent` 的算法，
     * 客户端必须一致，否则同一次投票两端显示的百分比不一样。
     * 分母为 0（还没人投）时返回 0；上限不夹到 100，避免多选被削平。
     */
    fun percent(votes: Int, voterCount: Int): Int {
        if (voterCount <= 0) return 0
        val ratio = votes.toFloat() / voterCount.toFloat() * 100f
        return ratio.roundToInt().coerceAtLeast(0)
    }

    /** 进度条用的 0f–1f。 */
    fun fraction(votes: Int, voterCount: Int): Float = percent(votes, voterCount) / 100f

    /** 距离截止还有多少毫秒；null = 不限时。已经过期返回 0。 */
    fun remainingMillis(poll: RoomPoll, nowMillis: Long): Long? {
        val end = poll.endsAtMillis ?: return null
        return (end - nowMillis).coerceAtLeast(0L)
    }
}

/** 发布页的有效期选项（`hours` = null 表示不限时，服务端不下发 `durationHours`）。 */
enum class PollDuration(val hours: Int?) {
    OneHour(1),
    OneDay(24),
    SevenDays(168),
    Unlimited(null),
}

/** 发布页的校验结果（null = 可以发布）。 */
enum class PollDraftError {
    QuestionEmpty,
    QuestionTooLong,
    TooFewOptions,
    TooManyOptions,
    OptionTooLong,
    DuplicateOptions,
}

/** 发布页的草稿（Compose 状态只存这一个对象，改一行就 copy 一次）。 */
data class PollDraft(
    val question: String = "",
    val options: List<String> = listOf("", ""),
    val multiple: Boolean = false,
    val anonymous: Boolean = false,
    val duration: PollDuration = PollDuration.OneDay,
) {
    /** 去掉空行、修剪两端之后的选项（真正发出去的就是它）。 */
    val cleanedOptions: List<String>
        get() = options.map { it.trim() }.filter { it.isNotEmpty() }

    val validation: PollDraftError?
        get() = PollDraftRules.validate(question, options)

    val canPublish: Boolean get() = validation == null
}

object PollDraftRules {

    const val MIN_OPTIONS: Int = 2
    const val MAX_OPTIONS: Int = 10
    const val MAX_QUESTION_LENGTH: Int = 180
    const val MAX_OPTION_LENGTH: Int = 60

    /** 按「问题 → 选项个数 → 单项长度 → 重复」的顺序校验，返回第一个问题。 */
    fun validate(question: String, options: List<String>): PollDraftError? {
        val trimmedQuestion = question.trim()
        if (trimmedQuestion.isEmpty()) return PollDraftError.QuestionEmpty
        if (trimmedQuestion.length > MAX_QUESTION_LENGTH) return PollDraftError.QuestionTooLong
        val cleaned = options.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleaned.size < MIN_OPTIONS) return PollDraftError.TooFewOptions
        if (cleaned.size > MAX_OPTIONS) return PollDraftError.TooManyOptions
        if (cleaned.any { it.length > MAX_OPTION_LENGTH }) return PollDraftError.OptionTooLong
        if (cleaned.distinct().size != cleaned.size) return PollDraftError.DuplicateOptions
        return null
    }

    /** 还能再加一行输入框（满 10 个就不再显示「添加选项」）。 */
    fun canAddOption(options: List<String>): Boolean = options.size < MAX_OPTIONS

    /** 至少留 2 行输入框，删不到 1 个。 */
    fun canRemoveOption(options: List<String>): Boolean = options.size > MIN_OPTIONS
}

// ---------------------------------------------------------------------------
// 通用格式化
// ---------------------------------------------------------------------------

/**
 * 群文件 / 精华消息里的时间：今天只给 `HH:mm`，今年给 `MM-dd HH:mm`，更早给完整日期。
 * 解析失败或 0 返回一个横杠，界面不用再包 try/catch。
 *
 * Phase 4/S4: the three `DateTimeFormatter`s moved to `CommonTime` (the
 * expected/actual object this module already uses for every timestamp), so the
 * patterns, the zone and the "today / same year / older" branch are unchanged;
 * `nowMillis` still defaults to the wall clock.
 */
fun formatRoomExtrasTime(millis: Long, nowMillis: Long = CommonTime.currentTimeMillis()): String {
    if (millis <= 0L) return "—"
    return when {
        CommonTime.isSameLocalDay(millis, nowMillis) -> CommonTime.formatHhMm(millis)
        CommonTime.format(millis, "yyyy") == CommonTime.format(nowMillis, "yyyy") ->
            CommonTime.format(millis, "MM-dd HH:mm")
        else -> CommonTime.format(millis, "yyyy-MM-dd HH:mm")
    }
}

/**
 * 服务端 ISO 时间（`2026-01-02T03:04:05.678Z` 或带 `+08:00`）→ epoch millis。
 * 解析不出来返回 0（界面按「未知时间」显示横杠）。
 */
fun parseRoomExtrasMillis(raw: String?): Long = CommonTime.parseIsoInstantMillis(raw) ?: 0L
