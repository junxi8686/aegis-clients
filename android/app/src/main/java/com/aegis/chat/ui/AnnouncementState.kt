package com.aegis.chat.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.aegis.chat.data.Message
import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.net.RoomMember
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 0.1.1 群管理（对标 QQ）+ 全服公告频道 —— 纯逻辑层。
 *
 * 这里只有可单测的判定与格式化：撤回时限、禁言到期文案、成员分组/搜索、
 * 「@所有人」的输入识别、公告频道的可发布判定、以及本地「不再提醒」开关。
 * 任何界面状态都不在这里，保证 JVM 单测不需要 Compose/Robolectric。
 */

// ---------------------------------------------------------------------------
// 全服公告频道
// ---------------------------------------------------------------------------

/** 全服公告频道的固定房间 id（服务器初始化时创建，全部客户端一致）。 */
const val ANNOUNCEMENT_ROOM_ID = "room_announcement"

/** 后端 `kind` 值。 */
const val ANNOUNCEMENT_ROOM_KIND = "announcement"

/** True when this room id/kind is the server-wide announcement channel. */
fun isAnnouncementRoom(roomId: String?, kind: String?): Boolean =
    kind == ANNOUNCEMENT_ROOM_KIND || roomId == ANNOUNCEMENT_ROOM_ID

/**
 * 公告频道顶部那条 tonal 说明（只在房间顶部出现一条，不进聊天流）。
 *
 * 文案已经进 i18n（[Strings.announceInfoText]）；这里保留属性名是为了不惊动
 * 仍在引用它的调用点，值随当前语言变化。
 */
val ANNOUNCEMENT_INFO_TEXT: String get() = stringsNow().announceInfoText

/** 非发布者看到的输入栏整块替换文案。 */
val ANNOUNCEMENT_READ_ONLY_TEXT: String get() = stringsNow().announceReadOnly

/** 服主发送前的二次确认标题/正文。 */
val ANNOUNCEMENT_CONFIRM_TITLE: String get() = stringsNow().announceConfirmTitle
val ANNOUNCEMENT_CONFIRM_TEXT: String get() = stringsNow().announceConfirmText

/**
 * 谁能发全服公告。
 *
 * **服主和公告发布人（`announcementPosters`）都能发**，不是"只有服主"——
 * 界面上那句旧文案（"仅服主可以发布"）说的权限范围是错的，已于 0.1.12 改掉。
 *
 * 服务端是唯一裁判（非发布者 403 `READ_ONLY`）；这里让客户端在收到的
 * `canPost` 缺失时（老后端）也能给出正确的输入栏状态：服主恒可发，
 * 发布人名单里的人可发（名单由服主在 `PUT /admin/announcement/settings` 里维护，
 * 服务端的 `announcementAdminPost` 开关同时决定名单是否生效）。
 */
object AnnouncementPolicy {

    /** 服务端 `canPostAnnouncement` 的第一条：服主恒可发。 */
    fun isOwner(myId: String, creatorId: String, myRole: String): Boolean =
        (creatorId.isNotBlank() && myId == creatorId) || myRole == RoomMember.ROLE_CREATOR

    /** 在服务端下发的 `announcementPosters` 名单里（服主也在名单里）。 */
    fun isPoster(myId: String, posters: List<String>): Boolean =
        myId.isNotBlank() && myId in posters

    /**
     * [serverCanPost] 是 `GET /rooms` 里的 `canPost`（未知传 null）。
     * 未知时按「服主恒可发、名单里的发布人可发、管理员看开关」退化，与服务端一致。
     */
    fun canPost(
        serverCanPost: Boolean?,
        myId: String,
        creatorId: String,
        myRole: String,
        adminPost: Boolean = false,
        posters: List<String> = emptyList(),
        mutedUntilMillis: Long = 0L,
        nowMillis: Long = 0L,
    ): Boolean {
        if (mutedUntilMillis > nowMillis) return false
        if (serverCanPost != null) return serverCanPost
        if (isOwner(myId, creatorId, myRole)) return true
        // 昵称可以重名，这里比的是 userId 列表，和昵称无关。
        if (isPoster(myId, posters)) return true
        return adminPost && myRole == RoomMember.ROLE_ADMIN
    }

    /**
     * 不能发的时候，输入栏那一行要显示的**原因**（只读态不再是同一句话）。
     *
     * - 被禁言 → [Strings.announceMutedBlocked]；
     * - 在发布人名单里但服务端 `canPost=false`（服主关了"管理员也能发"开关）
     *   → [Strings.announceReadOnlySwitchOff]；
     * - 名单里没有 → [Strings.announceReadOnlyNotPoster]（告诉他去找服主加名单）；
     * - 其它（老后端 / 未知）→ [Strings.announceReadOnly]。
     */
    fun readOnlyReason(
        serverCanPost: Boolean?,
        myId: String,
        creatorId: String,
        myRole: String,
        adminPost: Boolean = false,
        posters: List<String> = emptyList(),
        mutedUntilMillis: Long = 0L,
        nowMillis: Long = 0L,
        strings: Strings = stringsNow(),
    ): String {
        if (mutedUntilMillis > nowMillis) return strings.announceMutedBlocked
        val owner = isOwner(myId, creatorId, myRole)
        val poster = isPoster(myId, posters)
        if (serverCanPost == false) {
            return when {
                owner -> strings.announceReadOnly
                poster -> strings.announceReadOnlySwitchOff
                else -> strings.announceReadOnlyNotPoster
            }
        }
        if (!owner && !poster && !(adminPost && myRole == RoomMember.ROLE_ADMIN)) {
            return strings.announceReadOnlyNotPoster
        }
        return strings.announceReadOnly
    }
}

// ---------------------------------------------------------------------------
// 撤回（2 分钟时限）
// ---------------------------------------------------------------------------

object Recall {

    /** 普通成员撤回自己消息的时限。 */
    const val WINDOW_MS: Long = 2 * 60 * 1000L

    /**
     * 超时后的提示（服务端同时会返回 403 `TOO_LATE`）。
     *
     * 文案在 [Strings.recallTooLate]；保留属性名给 MainActivity / 测试继续读。
     */
    val TOO_LATE_HINT: String get() = stringsNow().recallTooLate

    /**
     * 这条消息现在能不能撤回。
     *
     * - 自己的消息：[windowMillis] 内可撤回；[canDeleteAny]（有 `deleteMessages`
     *   权限或 creator/admin）不限时。
     * - 别人的消息：只有 [canDeleteAny] 才能删（这是「删除」不是「撤回」）。
     */
    fun canRecall(
        message: Message,
        nowMillis: Long,
        canDeleteAny: Boolean = false,
        windowMillis: Long = WINDOW_MS,
    ): Boolean {
        if (canDeleteAny) return true
        if (!message.mine) return false
        // 本地刚发出、还没有服务端时间戳的消息按「刚发出」处理。
        if (message.createdAtMillis <= 0L) return true
        return nowMillis - message.createdAtMillis <= windowMillis
    }

    /** 自己超时的那种情况：菜单里给「删除」，并附一句原因。 */
    fun tooLate(message: Message, nowMillis: Long): Boolean =
        message.mine && message.createdAtMillis > 0L &&
            nowMillis - message.createdAtMillis > WINDOW_MS

    /** 二次确认标题。 */
    fun dialogTitle(
        message: Message,
        canRecallNow: Boolean,
        strings: Strings = stringsNow(),
    ): String = if (message.mine && canRecallNow) {
        strings.recallDialogTitleMine
    } else {
        strings.recallDialogTitleOther
    }

    /** 主操作按钮文案：自己的消息在时限内就是「撤回」。 */
    fun primaryLabel(
        message: Message,
        canRecallNow: Boolean,
        strings: Strings = stringsNow(),
    ): String = if (message.mine && canRecallNow) strings.recallAction else strings.msgDeleteForAll
}

// ---------------------------------------------------------------------------
// 禁言
// ---------------------------------------------------------------------------

/** 单人禁言时长选项；[minutes] = 0 表示解除。 */
data class MuteOption(val minutes: Int, val label: String)

/**
 * 单人禁言的时长选项（1 小时 / 1 天 / 7 天 / 解除）。
 *
 * 标签取自 [Mutes.durationLabel]，不在选项里另写一份时长文案。
 */
fun muteOptions(strings: Strings = stringsNow()): List<MuteOption> = listOf(
    MuteOption(60, Mutes.durationLabel(60L, strings)),
    MuteOption(24 * 60, Mutes.durationLabel(24 * 60L, strings)),
    MuteOption(7 * 24 * 60, Mutes.durationLabel(7 * 24 * 60L, strings)),
    MuteOption(0, strings.muteOptionUnmute),
)

/** 全员禁言时长选项；[minutes] = null 表示永久（直到手动解除）。 */
data class MuteAllOption(val minutes: Int?, val label: String)

/** 全员禁言的时长选项；最后一档是「永久」（`minutes = null`）。 */
fun muteAllOptions(strings: Strings = stringsNow()): List<MuteAllOption> = listOf(
    MuteAllOption(60, Mutes.durationLabel(60L, strings)),
    MuteAllOption(24 * 60, Mutes.durationLabel(24 * 60L, strings)),
    MuteAllOption(7 * 24 * 60, Mutes.durationLabel(7 * 24 * 60L, strings)),
    MuteAllOption(null, strings.muteOptionForever),
)

object Mutes {

    /**
     * 时长 → 文案（"12 分钟" / "3 小时" / "2 天"）。
     *
     * 参数化，不在这里拼整句；调用方拿到的就是一个可以直接嵌进句子的片段。
     */
    fun durationLabel(minutes: Long, strings: Strings = stringsNow()): String = when {
        minutes <= 0L -> strings.muteDurationUnderMinute
        minutes < 60L -> strings.muteDurationMinutes(minutes)
        minutes < 24L * 60L -> strings.muteDurationHours(minutes / 60L)
        else -> strings.muteDurationDays(minutes / (24L * 60L))
    }

    /** ISO 时间 → epoch millis；解析不了返回 null（旧后端/空值）。 */
    fun isoToMillis(iso: String?): Long? {
        if (iso.isNullOrBlank()) return null
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
        )
        for (pattern in patterns) {
            val format = SimpleDateFormat(pattern, Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val parsed = try {
                format.parse(iso)
            } catch (_: Exception) {
                null
            }
            if (parsed != null) return parsed.time
        }
        return null
    }

    fun millisToIso(millis: Long): String {
        val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return format.format(Date(millis))
    }

    /** now + [minutes]，给 `muteAllUntil` 用。 */
    fun untilFromMinutes(minutes: Int, nowMillis: Long): String? =
        if (minutes <= 0) null else millisToIso(nowMillis + minutes * 60_000L)

    /**
     * 输入栏上方那一行倒计时：「你被禁言，还有 12 分钟」。
     * 到期（或没有禁言）返回 null，调用方就正常显示输入栏。
     */
    fun countdownText(
        untilMillis: Long,
        nowMillis: Long,
        strings: Strings = stringsNow(),
    ): String? {
        if (untilMillis <= nowMillis) return null
        // 全员永久禁言用 Long.MAX_VALUE 表示：没有到期时间，只能说「等管理员解除」。
        if (untilMillis >= Long.MAX_VALUE / 2) return strings.muteCountdownPermanent
        val minutes = ((untilMillis - nowMillis) + 59_999L) / 60_000L
        return strings.muteCountdownRemaining(durationLabel(minutes, strings))
    }

    /** 全员禁言开关下面的说明：「剩余 12 分钟」/「永久禁言，需手动解除」。 */
    fun muteAllCaption(
        untilMillis: Long?,
        nowMillis: Long,
        strings: Strings = stringsNow(),
    ): String = when {
        untilMillis == null -> strings.muteAllPermanentCaption
        untilMillis <= nowMillis -> strings.muteAllExpired
        else -> strings.muteAllRemaining(
            durationLabel(((untilMillis - nowMillis) + 59_999L) / 60_000L, strings),
        )
    }

    /**
     * 我在这间房里是否被禁言；返回到期时间（0 = 没被禁言）。
     *
     * 全员禁言对 creator/admin 无效（服务端同样豁免），个人禁言优先。
     */
    fun myMuteUntil(
        myId: String,
        myRole: String,
        personalUntilMillis: Long?,
        muteAll: Boolean,
        muteAllUntilMillis: Long?,
        nowMillis: Long,
    ): Long {
        val manager = myRole == RoomMember.ROLE_CREATOR || myRole == RoomMember.ROLE_ADMIN
        val personal = personalUntilMillis ?: 0L
        if (personal > nowMillis) return personal
        if (!muteAll || manager) return 0L
        // `muteAll` 且没有到期时间 = 永久禁言。
        return muteAllUntilMillis?.takeIf { it > nowMillis } ?: Long.MAX_VALUE
    }
}

// ---------------------------------------------------------------------------
// 成员搜索 + 按角色分组（群管理面板）
// ---------------------------------------------------------------------------

data class MemberSection(
    val role: String,
    val title: String,
    val members: List<RoomMember>,
)

object MemberDirectory {

    /** 本地过滤的防抖时长。 */
    const val SEARCH_DEBOUNCE_MS: Long = 200L

    fun sectionTitle(role: String, strings: Strings = stringsNow()): String = when (role) {
        RoomMember.ROLE_CREATOR -> strings.groupOwner
        RoomMember.ROLE_ADMIN -> strings.groupAdmin
        else -> strings.groupMember
    }

    /**
     * 群主 → 管理员 → 成员 三段，段内保持服务端顺序；
     * [query] 非空时只保留昵称包含它的成员，空段直接不出现。
     */
    fun group(
        members: List<RoomMember>,
        query: String = "",
        myId: String = "",
        strings: Strings = stringsNow(),
    ): List<MemberSection> {
        val needle = query.trim()
        val me = strings.memberMe
        val filtered = if (needle.isEmpty()) {
            members
        } else {
            members.filter {
                it.nickname.contains(needle, ignoreCase = true) ||
                    (it.id == myId && me.contains(needle))
            }
        }
        val order = listOf(
            RoomMember.ROLE_CREATOR,
            RoomMember.ROLE_ADMIN,
            RoomMember.ROLE_MEMBER,
        )
        return order.mapNotNull { role ->
            val bucket = filtered.filter { it.role == role }
            if (bucket.isEmpty()) null else MemberSection(role, sectionTitle(role, strings), bucket)
        }
    }

    /** 搜索框这段文字是否已经停止输入（由界面用 [rememberDebouncedText] 提供）。 */
    fun filterHint(
        query: String,
        resultCount: Int,
        strings: Strings = stringsNow(),
    ): String? = when {
        query.isBlank() -> null
        resultCount == 0 -> strings.memberNoMatch
        else -> strings.memberFoundCount(resultCount)
    }
}

/**
 * 200ms 防抖的文本状态：输入停下 [MemberDirectory.SEARCH_DEBOUNCE_MS] 之后
 * 才把值交给列表过滤，避免每敲一个字都重组整个成员列表。
 */
@Composable
fun rememberDebouncedText(value: String, delayMillis: Long = MemberDirectory.SEARCH_DEBOUNCE_MS): String {
    var debounced by remember { mutableStateOf(value) }
    LaunchedEffect(value) {
        if (value == debounced) return@LaunchedEffect
        delay(delayMillis)
        debounced = value
    }
    return debounced
}

// ---------------------------------------------------------------------------
// @所有人
// ---------------------------------------------------------------------------

object MentionAll {

    /**
     * 协议层的规范标记：早期客户端写进消息正文的就是它，读旧消息时仍要认出来。
     *
     * **不要**用它拼界面文案——插入输入框的是 [token]（当前语言的那一份）。
     */
    const val TOKEN = "@所有人"

    /** 当前语言下的 @所有人 标记（不带 `@`）。 */
    fun token(strings: Strings = stringsNow()): String = strings.mentionAllToken

    /** 谁能 @所有人：creator/admin 或有 `pinMessages` 权限（服务端同规则）。 */
    fun allowed(role: String, canPinMessages: Boolean): Boolean =
        role == RoomMember.ROLE_CREATOR || role == RoomMember.ROLE_ADMIN || canPinMessages

    /**
     * 刚打出 `@`（在开头或空白之后、后面还没内容）时弹出「所有人」。
     * 编辑正文时不会反复弹。
     */
    fun shouldOffer(input: String, allowed: Boolean): Boolean {
        if (!allowed || input.isEmpty()) return false
        val index = input.lastIndexOf('@')
        if (index < 0 || index != input.length - 1) return false
        return index == 0 || input[index - 1].isWhitespace()
    }

    /** 把末尾那个 `@` 换成「@所有人 」（用当前语言的标记）。 */
    fun insert(input: String, token: String = stringsNow().mentionAllToken): String =
        if (input.endsWith("@")) input.dropLast(1) + "@" + token + " " else input + "@" + token + " "

    /** 这条消息是否要带 `mentionsAll: true`（认当前语言与旧版中文标记）。 */
    fun carriesMentionAll(text: String, strings: Strings = stringsNow()): Boolean =
        text.contains(TOKEN) || text.contains(strings.mentionAllToken)
}

/**
 * 限频（服务端每人每小时 3 次）超限时的提示。
 *
 * 文案在 [Strings.mentionTooMany]；保留属性名给 MainActivity / 测试继续读。
 */
val TOO_MANY_MENTIONS_HINT: String get() = stringsNow().mentionTooMany

// ---------------------------------------------------------------------------
// 本地开关：服主发送前的「不再提醒」
// ---------------------------------------------------------------------------

/**
 * 「发到全服公告」二次确认的本地开关。
 *
 * 只存在这台设备上，按 (server, account) 作用域隔离：换账号或换服务器不会
 * 继承别人「不再提醒」的选择（避免误发全服）。
 */
object AnnouncementPrefs {

    private const val FILE = "aegis_announcement_prefs"
    private const val KEY_SKIP_POST_CONFIRM = "skipPostConfirm"

    fun skipPostConfirm(context: Context, scopeKey: String): Boolean =
        prefs(context).getBoolean("$KEY_SKIP_POST_CONFIRM:$scopeKey", false)

    fun setSkipPostConfirm(context: Context, scopeKey: String, skip: Boolean) {
        prefs(context).edit().putBoolean("$KEY_SKIP_POST_CONFIRM:$scopeKey", skip).apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
