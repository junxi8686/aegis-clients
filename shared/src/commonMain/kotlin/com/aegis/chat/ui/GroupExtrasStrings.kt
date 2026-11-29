// ── SHARED (phase 3 / S3-c) ─────────────────────────────────────────────────
// Extracted from android/app/src/main/java/com/aegis/chat/ui/RoomFilesScreen.kt
// (lines 96–226, 131 lines, 1 top-level declaration: `object GroupExtrasStrings`).
//
// 它是「群扩展功能全部用户可见文案」的中文占位表：124 个 `val`/`fun`，正文只有
// 字符串字面量与 `String`/`Int` 运算，**零** `android.*`、零 Compose、零平台类型。
// 原本和 `RoomFilesScreen`（980 行、群文件/相册/语音页）挤在一个文件里，但真正
// 需要它的是另外三个屏：`PollScreen`、`HighlightsScreen`、`RoomFilesScreen`。
// 抽成独立文件后那三个屏才能搬进 shared（S3-b 的候选扫描把它们都判成「可搬」，
// 漏掉的正是这个同包 object：同包不需要 import，所以「import 级」扫描看不见它）。
//
// 包名不变（`com.aegis.chat.ui`）→ `RoomFilesScreen.kt` 里 40+ 处
// `GroupExtrasStrings.xxx` 一行都不用改。
//
// 注意：这份文案**没有**走 i18n（`shared/i18n/Strings.kt` 里有一处注释记着这件事），
// 本批只是搬家，不翻译、不改字。
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.ui

/**
 * 群扩展功能的全部用户可见文案（中文占位）。
 *
 * 换 i18n 的做法：把每个 `val` 的 `get()` 换成 `stringsNow().<key>`，
 * 带参数的换成 `stringsNow().<key>(参数)`；界面侧只读属性，不用改。
 */
object GroupExtrasStrings {

    /** 群名片长度上限（服务端 `cardName` ≤ 32）。 */
    const val CARD_NAME_MAX: Int = 32

    // -- 通用 ---------------------------------------------------------------
    val commonCancel: String get() = "取消"
    val commonSave: String get() = "保存"
    val commonDelete: String get() = "删除"
    val commonRetry: String get() = "重试"

    // -- 群文件 / 相册 / 语音 ------------------------------------------------
    val filesTitle: String get() = "群文件"
    val filesEntrySubtitle: String get() = "文件、相册和语音都在这里"
    val filesTabFiles: String get() = "文件"
    val filesTabPhotos: String get() = "相册"
    val filesTabVoices: String get() = "语音"
    val filesEmptyFiles: String get() = "还没有群文件"
    val filesEmptyPhotos: String get() = "还没有相册图片"
    val filesEmptyVoices: String get() = "还没有语音消息"
    val filesEmptyHint: String get() = "在聊天里发送文件、图片或语音后，会自动出现在这里"
    val filesLoadFailed: String get() = "群文件加载失败"
    val filesLoadMoreFailed: String get() = "加载失败，点这里重试"
    val filesEnd: String get() = "没有更多了"
    val filesRefresh: String get() = "刷新"
    val filesDownload: String get() = "下载"
    val filesPlay: String get() = "播放语音"
    val filesUntitled: String get() = "未命名文件"
    val filesUnknownUploader: String get() = "未知上传人"
    val filesDeleteTitle: String get() = "删除这个文件？"
    val filesPhotoOpen: String get() = "查看大图"

    fun filesGroupCount(count: Int): String = "$count 个"

    fun filesStats(count: Int, sizeLabel: String): String =
        if (sizeLabel.isBlank()) "共 $count 个" else "共 $count 个 · $sizeLabel"

    fun filesDeleteBody(name: String): String =
        "「$name」会从群文件列表移除，聊天里的这条记录也会一起删除。"

    // -- 精华消息 ------------------------------------------------------------
    val highlightsTitle: String get() = "精华消息"
    val highlightsEntrySubtitle: String get() = "群主和管理员收藏的重要消息"
    val highlightsEmpty: String get() = "还没有精华消息"
    val highlightsEmptyHint: String get() = "在聊天里长按一条消息 →「设为精华」，就会出现在这里"
    val highlightsEmptyExcerpt: String get() = "（没有文字内容）"
    val highlightsUnknownAuthor: String get() = "未知成员"
    val highlightsRefresh: String get() = "刷新"
    val highlightsRemove: String get() = "移出精华"
    val highlightsRemoveTitle: String get() = "移出精华消息？"
    val highlightsRemoveBody: String get() = "移出后这条消息不再出现在精华列表，聊天记录不受影响。"

    // -- 群名片（我在本群的昵称） --------------------------------------------
    val cardEntryTitle: String get() = "我在本群的昵称"
    val cardEntryNone: String get() = "未设置（使用你的昵称）"
    val cardDialogTitle: String get() = "修改我在本群的昵称"
    val cardHint: String get() = "最多 32 个字符；留空则使用你的昵称。"

    fun cardCounter(length: Int): String = "$length/$CARD_NAME_MAX"

    // -- 群投票：入口与发布页 ------------------------------------------------
    val pollEntry: String get() = "投票"
    val pollCreateTitle: String get() = "发起群投票"
    val pollQuestionLabel: String get() = "投票问题"
    val pollQuestionPlaceholder: String get() = "想让大家投什么？"
    val pollOptionsLabel: String get() = "选项"
    val pollOptionsHint: String get() = "2–10 个选项，至少 2 个"
    val pollAddOption: String get() = "添加选项"
    val pollRemoveOption: String get() = "删除这个选项"
    val pollMultiple: String get() = "多选"
    val pollMultipleSub: String get() = "允许每人选择多个选项"
    val pollAnonymous: String get() = "匿名投票"
    val pollAnonymousSub: String get() = "不显示每个人投了哪一项"
    val pollDuration: String get() = "有效期"
    val pollDuration1h: String get() = "1 小时"
    val pollDuration1d: String get() = "1 天"
    val pollDuration7d: String get() = "7 天"
    val pollDurationNone: String get() = "不限时"
    val pollPublish: String get() = "发布投票"
    val pollPublishing: String get() = "发布中…"

    fun pollOptionPlaceholder(index: Int): String = "选项 $index"

    // -- 群投票：校验提示 ----------------------------------------------------
    val pollErrQuestionEmpty: String get() = "请填写投票问题"
    val pollErrQuestionTooLong: String get() = "问题太长了（最多 180 字）"
    val pollErrTooFewOptions: String get() = "至少需要 2 个选项"
    val pollErrTooManyOptions: String get() = "最多 10 个选项"
    val pollErrOptionTooLong: String get() = "选项太长了（最多 60 字）"
    val pollErrDuplicateOptions: String get() = "选项不能重复"

    // -- 群投票：卡片 --------------------------------------------------------
    val pollChoiceSingle: String get() = "单选"
    val pollChoiceMultiple: String get() = "多选"
    val pollAnonymousTag: String get() = "匿名"
    val pollEnded: String get() = "已结束"
    val pollVotedTag: String get() = "已投"
    val pollNoDeadline: String get() = "不限时"
    val pollVote: String get() = "投票"
    val pollVoteAgain: String get() = "改票"
    val pollCloseAction: String get() = "结束投票"
    val pollCloseTitle: String get() = "结束这个投票？"
    val pollCloseBody: String get() = "结束后不能再投票，已投的票和结果会保留。"
    val pollSelectHint: String get() = "点击选项投票"

    fun pollVotes(count: Int): String = "$count 票"

    fun pollPercent(percent: Int): String = "$percent%"

    fun pollVoters(count: Int): String = "$count 人参与"

    fun pollVoteSelected(count: Int): String = "投票（已选 $count 项）"

    fun pollCreator(name: String): String = "由 $name 发起"

    /** 「剩 2 天」「剩 3 小时」「剩 45 分钟」；已过期 / 不限时由调用方先判。 */
    fun pollRemaining(remainingMillis: Long): String {
        val minutes = (remainingMillis / 60_000L).coerceAtLeast(1L)
        return when {
            minutes < 60L -> "剩 $minutes 分钟"
            minutes < 60L * 24L -> "剩 ${minutes / 60L} 小时"
            else -> "剩 ${minutes / (60L * 24L)} 天"
        }
    }
}
