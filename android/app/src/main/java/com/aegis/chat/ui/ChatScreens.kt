package com.aegis.chat.ui

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Poll
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aegis.chat.i18n.LocalStrings
import com.aegis.chat.data.HomeRow
import com.aegis.chat.data.Message
import com.aegis.chat.ui.anim.Motion
import com.aegis.chat.ui.anim.LocalAnimationsEnabled
import com.aegis.chat.ui.anim.motionItemModifier
import com.aegis.chat.data.MessageStatus
import com.aegis.chat.data.PollMath
import com.aegis.chat.data.RoomPoll
import com.aegis.chat.net.RoomDto
import com.aegis.chat.net.RoomMember
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------------
// 聊天页：ChatScreen 主体（消息列表 + 输入区）、输入栏、群投票段落。
// ---------------------------------------------------------------------------

/**
 * 成员/会话名拿不到时的兜底文案。
 *
 * 绝不退回 `id`：compact 成员只有 id（`u_9f3a…`），取首字符就是「u」这种怪字符
 * （用户反馈：群内详情里名字显示成「优」/「u」）。显示名一律
 * `cardName → nickname → 类型名`。
 */
private const val MEMBER_NAME_FALLBACK = "群聊"

/**
 * 会话页顶栏标题的唯一算法（宿主调用，别再各写一份 `when (kind)`）。
 *
 * 顺序：房间名 → 私聊对方的群名片/昵称 → 类型名（私聊 / 群聊 / 频道）。
 * 名字还没下发时显示「群聊」这类类型名，而不是空标题或 id 首字母。
 */
internal fun chatHeaderTitle(room: RoomDto, myId: String?): String {
    val named = room.name.trim()
    if (named.isNotEmpty()) return if (room.isChannel) "# $named" else named
    val peer = if (room.isDm) {
        room.members.firstOrNull { it.id.isNotBlank() && it.id != myId }
            ?.displayName
            ?.trim()
            .orEmpty()
    } else {
        ""
    }
    val fallback = when {
        peer.isNotEmpty() -> peer
        room.isDm -> "私聊"
        room.isChannel -> "频道"
        else -> "群聊"
    }
    return if (room.isChannel) "# $fallback" else fallback
}

// ---------------------------------------------------------------------------
// 聊天时间线：消息 + 群投票（两套数据，一条列表）
// ---------------------------------------------------------------------------

/**
 * 聊天流里的一行：一条消息，或者一张投票卡片。
 *
 * 投票在服务端是**独立资源**（`GET /rooms/:id/polls`，消息流里没有「投票消息」这种
 * 类型），用户要的却是「投票跟着消息一起滚」。所以这里把两套数据合成一条时间线，
 * 用 [key] 给 `LazyColumn` 一个稳定身份：
 *  - 前缀分开（`msg:` / `poll:`），消息 id 和投票 id 撞了也不会串行；
 *  - 宿主每 20 秒重拉一次投票（票数会变），key 不变 → 卡片不会被当成新条目重播
 *    进入动画，也不会把已有条目顶掉重建。
 */
internal sealed interface ChatTimelineRow {
    val key: String

    /** 一条消息。 */
    data class Bubble(val message: Message) : ChatTimelineRow {
        override val key: String get() = "msg:${message.id}"
    }

    /** 一张投票卡片。 */
    data class PollCardRow(val poll: RoomPoll) : ChatTimelineRow {
        override val key: String get() = "poll:${poll.id}"
    }
}

/**
 * 按 `createdAtMillis` 把投票插进消息时间线（时间相符的位置）。
 *
 * - **不改**消息之间的相对次序：消息已经按服务端 `seq` 排好，这里只负责插队；
 * - 每张投票插在「第一条比它新的消息」之前；比所有消息都新的投票自然落在末尾；
 * - `createdAtMillis <= 0`（时间不明，例如老数据 / 本地行）的投票放最前面：
 *   宁可排在顶上，也不要在列表中间随每次刷新跳来跳去；
 * - 消息为空时返回的就是投票本身 → **没有消息也能看到投票**（列表第一屏）。
 */
internal fun mergeChatTimeline(
    messages: List<Message>,
    polls: List<RoomPoll>,
): List<ChatTimelineRow> {
    if (polls.isEmpty()) return messages.map { ChatTimelineRow.Bubble(it) }
    val byTime = polls.sortedBy { it.createdAtMillis }
    val out = ArrayList<ChatTimelineRow>(messages.size + polls.size)
    var next = 0
    for (message in messages) {
        while (next < byTime.size) {
            val poll = byTime[next]
            // 这条消息没有时间（本地行）→ 投票一律排在它前面，别插到待发送的消息之后。
            val pollIsOlder = message.createdAtMillis <= 0L ||
                (poll.createdAtMillis > 0L && poll.createdAtMillis <= message.createdAtMillis)
            if (!pollIsOlder) break
            out += ChatTimelineRow.PollCardRow(poll)
            next++
        }
        out += ChatTimelineRow.Bubble(message)
    }
    // 比所有消息都新的投票：接在末尾（同样是「跟着列表滚」，不再固定在顶部）。
    while (next < byTime.size) {
        out += ChatTimelineRow.PollCardRow(byTime[next])
        next++
    }
    return out
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    title: String,
    isChannel: Boolean,
    typing: Boolean,
    memberCount: Int,
    /**
     * 1:1 私聊（`room.kind == "dm"`）。私聊的标题就是对方昵称，副标题不再写
     * 「2 位成员」这类人数说明（用户反馈：私聊不要写「两个人」）。
     */
    isDirect: Boolean = false,
    onlineCount: Int,
    messages: List<Message>,
    input: String,
    background: Color? = null,
    muted: Boolean = false,
    privateChat: Boolean = false,
    autoDelete: String = "关闭",
    roomId: String = "",
    replyTo: Message? = null,
    onInput: (String) -> Unit,
    onSend: () -> Unit,
    onBack: () -> Unit,
    onInvite: () -> Unit,
    onToggleMute: () -> Unit = {},
    onDeleteMessage: (String, Boolean) -> Unit = { _, _ -> },
    onEditMessage: (String, String) -> Unit = { _, _ -> },
    onPinMessage: (String, Boolean) -> Unit = { _, _ -> },
    onReplyMessage: (Message) -> Unit = {},
    onCancelReply: () -> Unit = {},
    onForwardMessage: (Message, HomeRow) -> Unit = { _, _ -> },
    animatedTyping: Boolean = true,
    forwardRooms: List<HomeRow> = emptyList(),
    /** True while GET /rooms/:id/messages is running. */
    historyLoading: Boolean = false,
    /** Backend reason for a failed history load; shows a retry button. */
    historyError: String? = null,
    /** More `afterSeq` pages exist than the auto-loader fetched. */
    canLoadMoreHistory: Boolean = false,
    onLoadMoreHistory: () -> Unit = {},
    onRetryMessage: (String) -> Unit = {},
    /** Opens the Android photo picker to send an image message. */
    onPickGallery: () -> Unit = {},
    /** Opens the system camera to take a picture and send it. */
    onTakePhoto: () -> Unit = {},
    /** Downloads/decodes attachment images with the account token. */
    loadImage: ImageLoader? = null,
    /** Decrypts+decodes an E2EE attachment image for one message (live chat). */
    loadMessageImage: (suspend (Message) -> ImageBitmap?)? = null,
    /** Real 0..1 upload progress for pending attachment messages, by message id. */
    uploadProgress: Map<String, Float> = emptyMap(),
    /** Downloads+decrypts a file attachment; the host saves/opens it. */
    onOpenFile: ((Message) -> Unit)? = null,
    /** Opens the system file picker to send an arbitrary file. */
    onPickFile: () -> Unit = {},
    /** True when the open room is end-to-end encrypted on this device. */
    encryptedRoom: Boolean = false,
    /** Shown only when the room is encrypted; triggers an epoch rotation. */
    onRotateRoomKey: (() -> Unit)? = null,
    /** Called once when the newest message becomes visible at the list bottom. */
    onReachedBottom: () -> Unit = {},
    /** Invite a member by nickname (channels/groups); null hides the entry. */
    onInviteMember: ((String) -> Unit)? = null,
    inviteBusy: Boolean = false,
    inviteError: String? = null,
    /** Nicknames offered as quick picks inside the invite dialog. */
    inviteCandidates: List<String> = emptyList(),
    /** Bumped by the host after a successful invite, which closes the dialog. */
    inviteSuccessVersion: Int = 0,
    /** Members shown in the "聊天信息" dialog (empty hides that entry). */
    members: List<RoomMember> = emptyList(),
    /** Remove one member (room owner only); null hides the remove buttons. */
    onRemoveMember: ((RoomMember) -> Unit)? = null,
    /** Member ids whose account was deleted; shown grey and not removable. */
    deletedMemberIds: Set<String> = emptySet(),
    memberActionBusy: Boolean = false,
    memberActionError: String? = null,
    /**
     * Local custom background picture for this chat, resolved by the host via
     * `CustomChatBackground.getBackground(context, scopeKey)` (null = theme).
     */
    backgroundImagePath: String? = null,
    /** Scope the picture is stored under (per server/account); global by default. */
    backgroundScopeKey: String = CustomChatBackground.DEFAULT_SCOPE,
    /** Opens the group/channel management page; null hides the entry (DMs). */
    onOpenGroupInfo: (() -> Unit)? = null,
    /** Channel where ordinary members may read but not post. */
    readOnly: Boolean = false,
    /** False when the current role lacks the `pinMessages` permission. */
    canPinMessages: Boolean = true,
    /** 1:1 voice call entry; null hides the button (groups/channels). */
    onVoiceCall: (() -> Unit)? = null,
    /** 1:1 video call entry; null hides the button (groups/channels). */
    onVideoCall: (() -> Unit)? = null,
    /** True while another call is dialing/ringing/active. */
    callBusy: Boolean = false,
    /** Starts voice recording (chat-dev wires MediaRecorder); null hides it. */
    onRecordVoice: (() -> Unit)? = null,
    /** 全服公告频道：不能发布的人输入栏整块换成一行置灰文字（0.1.1）。 */
    announcementReadOnly: Boolean = false,
    /**
     * [announcementReadOnly] 那一行为什么不能发（服主关了开关 / 不在发布人名单 /
     * 被禁言…）。null = 用通用文案。见 `AnnouncementPolicy.readOnlyReason`。
     */
    announcementReadOnlyReason: String? = null,
    /**
     * 这条会话支不支持「回复」。
     *
     * 全服公告频道**不支持回复**（服务端没有引用语义，发了也只有引用壳）：那里
     * 长按菜单里不要出现「回复」，输入栏上方也不要留一个永远空着的引用条，
     * 否则用户点了一个点了没反应的入口。
     */
    canReply: Boolean = true,
    /** 被禁言（全员或个人）时的倒计时；非 null 时输入栏置灰，只显示这一行。 */
    muteCountdown: String? = null,
    /** 允许 @所有人（creator/admin 或有 pinMessages 的成员）。 */
    canMentionAll: Boolean = false,
    /** 有 `deleteMessages` 权限：别人的消息也能删，自己的消息不限 2 分钟。 */
    canDeleteAnyMessage: Boolean = false,
    /**
     * 房间顶部（顶栏之下、消息列表之上）的附加内容，由宿主组合：
     * 全服公告的说明卡、`notice_updated` 之后那条可点开的群公告横幅。
     */
    topBanner: (@Composable () -> Unit)? = null,
    /**
     * 私密聊天（`room.encryption == "e2ee"`）。宿主可以直接传；
     * 不传时按 [SecretChatHub] 里发布的房间集合判定（同一个进程内一致）。
     */
    secretChat: Boolean = false,
    /** 私密聊天：打开「私密聊天信息」（端到端加密说明 + 隐私开关）；null 隐藏入口。 */
    onOpenSecretChatInfo: (() -> Unit)? = null,
    /**
     * 顶栏的返回箭头（task-37）。Expanded 双栏时会话在右侧、左边就是会话列表，
     * 返回没有意义，宿主播成 false；Compact/Medium 保持 true，行为不变。
     */
    showBack: Boolean = true,
    /**
     * 群投票入口（「+」面板里的「投票」格，0.1.10）。宿主只在群/频道里传，
     * 私聊、全服公告频道传 null → 面板里不出现这一格。
     */
    onOpenPollCreate: (() -> Unit)? = null,
    // -- 0.1.10 群投票：并进消息列表的投票卡片 --------------------------------
    // 投票在服务端是独立资源（`GET /rooms/:id/polls`），但**不再是聊天页顶部的一条
    // 固定区域**：宿主把数据传进来，这里按 `createdAtMillis` 把卡片插进消息时间线，
    // 和普通消息一起滚动（用户反馈：固定的投票条把聊天窗口挤小、还挡视线）。
    /**
     * 这个房间的投票（空列表 + 不 loading + 没有 [onCreatePoll] 时整块不出现，
     * 所以私聊不用额外传开关）。
     */
    polls: List<RoomPoll> = emptyList(),
    /** 走动的「现在」，用来判到期 / 倒计时（宿主 `rememberNowMillis`）。 */
    pollsNowMillis: Long = System.currentTimeMillis(),
    /** 禁言 / 只读频道 → false（卡片置灰、不能点）。 */
    canVotePolls: Boolean = true,
    /** creator/admin → true（卡片右下角「结束投票」）。 */
    canClosePolls: Boolean = false,
    /** 正在发起/结束一次投票（全局限流），和 [votingPollIds] 分开：只禁用自己那张。 */
    pollsBusy: Boolean = false,
    /** 正在投票的那几张卡片（按 pollId）。 */
    votingPollIds: Set<String> = emptySet(),
    /** 首次拉取还没成功过 → 列表第一行显示「正在加载」。 */
    pollsLoading: Boolean = false,
    /** 上一次拉取失败的原因（列表不清空，卡片照常显示）。 */
    pollsError: String? = null,
    onRetryPolls: () -> Unit = {},
    /** 空状态里的「发起投票」；null = 没有这个入口（私聊 / 公告频道）。 */
    onCreatePoll: (() -> Unit)? = null,
    onVotePoll: (pollId: String, optionIds: Set<String>) -> Unit = { _, _ -> },
    onClosePoll: (pollId: String) -> Unit = {},
    /**
     * 长按消息 → 「设为精华」（0.1.10 群精华）。null = 菜单里不出现这一行
     * （私聊 / 没有管理权限 / 宿主还没接线）。
     */
    onToggleHighlight: ((Message) -> Unit)? = null,
    /** 当前会话的精华消息 id 集合：命中时菜单显示「移出精华」。 */
    highlightedMessageIds: Set<String> = emptySet(),
    /**
     * 0.1.13 名片：点名片卡片/头像 → 宿主打开这个人的资料页。
     *
     * 同时用作「打招呼」的目标（语义是「打开和这个人的私聊」）：是好友就进会话，
     * 不是好友就落到资料页 / 加好友页——服务端要求私聊双方是好友，这里不自己猜。
     * null（宿主没接线）时卡片照常显示，只是点不动。
     */
    onOpenUserProfile: ((userId: String) -> Unit)? = null,
    /**
     * 0.1.13 名片：把选中的联系人发出去（宿主 → `ChatSession.sendCard`）。
     *
     * null 时选择层保持老行为（复制名片文本），不会假装已经发出去了。
     */
    onSendCard: ((ShareableContact) -> Unit)? = null,
    /** 我自己的 userId：名片选择层据此把「我自己」剔掉。空串 = 不知道（不过滤）。 */
    myUserId: String = "",
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    // 收键盘靠清焦点（IME 自己会跟着收），不需要额外的键盘控制器。
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    // "仅为我删除" rows stay in the host state but are hidden from the list.
    val visible = messages.filterNot { it.deletedForMe }
    val pinned = visible.filter { it.pinned && !it.system }
    // -- 0.1.10 群投票：并进消息列表 -------------------------------------------
    // 投票卡片是列表里的普通一行（`poll:<id>`），跟着消息一起滚。
    // 下面三份派生数据是给「按消息下标滚动」的那套逻辑换算用的：投票行把「消息下
    // 标」和「列表下标」错开了，继续拿 visible 的下标去 scrollToItem 会滚错行。
    val timeline = remember(visible, polls) { mergeChatTimeline(visible, polls) }
    /** 消息 id → 它在时间线里的下标（回复引用跳转 / 搜索跳转 / 跳转高亮都用它）。 */
    val timelineIndexOfMessage = remember(timeline) {
        val index = HashMap<String, Int>(timeline.size)
        timeline.forEachIndexed { i, row ->
            if (row is ChatTimelineRow.Bubble) index[row.message.id] = i
        }
        index
    }
    /**
     * 自动滚底 / 「滚到底」的锚点：最后一条**消息**（一条消息都没有时才退到最后一张
     * 投票）。投票不参与「有新消息 → 滚到底」的判定，理由有两个：
     *  1. 投票每 20 秒被重拉一次（票数会变），跟着它滚 = 列表自己乱跳；
     *  2. 卡片很高，滚到「投票在末尾」的位置会把刚到的消息顶出屏幕
     *     （用户反馈过的“投票把消息挡住”就是这么来的）。
     */
    val messageTailIndex = remember(timeline) {
        val last = timeline.indexOfLast { it is ChatTimelineRow.Bubble }
        if (last >= 0) last else timeline.lastIndex
    }
    /**
     * 投票的「加载中 / 拉取失败 / 还没有投票」三行状态要不要占第一行。
     *
     * 有卡片时只有「失败 + 重试」还会出现（列表不清空）；空列表时它就是第一屏，
     * 消息一条都没有也照样看得到投票 / 发起入口。
     */
    val showPollsStatus = pollsError != null ||
        (polls.isEmpty() && (pollsLoading || onCreatePoll != null))
    /**
     * 列表最前面还有几行「不是时间线内容」的条目。
     *
     * `LazyColumn` 的条目顺序是：`poll-status`（可能）→ 历史错误/加载/空提示（三者至多
     * 一个）→ 时间线（消息 + 投票）→ `history-more`（可能）。所以
     * **列表下标 = timelineLeadItems + 时间线下标**；滚动跳转不做这个换算就会滚错行。
     */
    val historyHeaderItems = if (
        historyError != null || (historyLoading && visible.isEmpty()) || timeline.isEmpty()
    ) {
        1
    } else {
        0
    }
    val timelineLeadItems = (if (showPollsStatus) 1 else 0) + historyHeaderItems
    /** 列表最后一行（可能有「继续加载历史消息」），「滚到底」按钮滚到它。 */
    val listBottomIndex = timelineLeadItems + timeline.lastIndex +
        (if (canLoadMoreHistory) 1 else 0)
    var selected by remember { mutableStateOf<Message?>(null) }
    var editing by remember { mutableStateOf<Message?>(null) }
    var deleting by remember { mutableStateOf<Message?>(null) }
    var forwarding by remember { mutableStateOf<Message?>(null) }
    var highlightedId by remember { mutableStateOf<String?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    // 附件面板：状态放在这里，所以发送消息不会重置它（微信也是发完还开着）。
    var attachOpen by remember { mutableStateOf(false) }
    // 名片选择：面板里点「名片」时弹一个底部选择层。
    var contactPickerOpen by remember { mutableStateOf(false) }
    // 点「+」：开面板 = 先收键盘；再点一次 = 收起面板（按钮同时转 45° 成 ×）。
    val toggleAttachPanel: () -> Unit = {
        val opening = !attachOpen
        attachOpen = opening
        if (opening) focusManager.clearFocus()
    }
    // 「名片」入口的人选：群/频道用真实成员，单聊就是对话方；都没有就不显示这个入口。
    //
    // 注意单聊的兜底：`roomId` 只有在**它本身就是 userId** 时才能当名片目标（服务端只认
    // 用户 id，昵称可以重复）。成员列表还没拉下来时（transient），宁可不显示这个入口，
    // 也不要发一张指向房间 id 的坏名片（服务端会 400）。
    val shareableContacts = remember(members, title, roomId, isChannel) {
        if (members.isNotEmpty()) {
            members.filterNot { it.deleted }
                .map { ShareableContact(id = it.id, nickname = it.nickname, uid = it.uid) }
        } else if (!isChannel && title.isNotBlank() && roomId.startsWith("u_")) {
            // 服务端的用户 id 形如 `u_xxx`（房间 id 形如 `r_xxx`）：只有 `u_` 开头才当人。
            listOf(ShareableContact(id = roomId, nickname = title, uid = null))
        } else {
            emptyList()
        }
    }
    // 换会话（宿主复用同一个 ChatScreen 实例）时收起面板，别把上一个房间的面板带过来。
    LaunchedEffect(roomId) { attachOpen = false }
    var inviteOpen by remember { mutableStateOf(false) }
    var memberInfoOpen by remember { mutableStateOf(false) }
    var inviteName by remember { mutableStateOf("") }
    var viewedImage by remember { mutableStateOf<ImageBitmap?>(null) }

    // -- 私密聊天（Secret Chat）------------------------------------------------
    // 宿主没传 secretChat 时按房间列表判定（SecretChatHub 由 ChatSession 发布）。
    val isSecretChat = secretChat || SecretChatHub.isSecretRoom(roomId)
    // 首次进入的说明条：按 roomId 记在本机，关掉后不再出现。
    var secretIntroSeen by remember(roomId) {
        mutableStateOf(isSecretChat && SecretChatIntro.isSeen(context, roomId))
    }
    var secretKeyBusy by remember { mutableStateOf(false) }
    var secretKeyError by remember { mutableStateOf<String?>(null) }
    var secretStartBusy by remember { mutableStateOf(false) }

    // A successful invite is signalled by the host bumping the version.
    LaunchedEffect(inviteSuccessVersion) {
        if (inviteSuccessVersion > 0) {
            inviteOpen = false
            inviteName = ""
        }
    }

    // Scroll to a message (reply quote tap / pinned banner tap) and flash it.
    val jumpTo: (String) -> Unit = { id ->
        // 列表下标记号走时间线（投票行占了下标，visible 的下标不再等于列表下标）。
        val index = timelineIndexOfMessage[id] ?: -1
        if (index >= 0) {
            scope.launch { listState.animateScrollToItem(timelineLeadItems + index) }
            highlightedId = id
        } else {
            // 不在已加载的列表里 ≠ 被删除：先按 messageId 去缓存/服务端找一次，
            // 找到就交给下面的 MessageJump 效果滚过去；真的没有才明确告知。
            scope.launch {
                val (found, error) = MessageLookup.resolve(roomId, id)
                if (found) {
                    highlightedId = id
                    MessageJump.request(roomId, id)
                } else {
                    Toast.makeText(
                        context,
                        error ?: "这条消息已不在本会话（可能已删除）",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    LaunchedEffect(highlightedId) {
        val id = highlightedId ?: return@LaunchedEffect
        delay(1800)
        if (highlightedId == id) highlightedId = null
    }

    // Always land on the newest message: on first open (local cache first, then
    // incremental history), and whenever new messages arrive while the user is
    // at/near the bottom. If the user manually scrolled up, stay put — except
    // for messages sent from this device, which always pull the list down.
    var didInitialScroll by remember(roomId) { mutableStateOf(false) }
    var lastReportedBottomId by remember(roomId) { mutableStateOf<String?>(null) }
    LaunchedEffect(visible.size, visible.lastOrNull()?.id, roomId) {
        if (visible.isEmpty()) {
            didInitialScroll = false
            lastReportedBottomId = null
            return@LaunchedEffect
        }
        val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
        // 判定与落点都按「最后一条消息」算（不是列表最后一项）：投票卡片排在它后面时，
        // 滚到卡片位置会把刚到的新消息顶出屏幕，所以锚点只认消息。
        val nearBottom = lastVisible >= timelineLeadItems + messageTailIndex - 2
        val atBottom = !listState.canScrollForward
        val mine = visible.lastOrNull()?.mine == true
        if (!didInitialScroll || nearBottom || atBottom || mine) {
            listState.scrollToItem(timelineLeadItems + messageTailIndex)
            didInitialScroll = true
            val newestId = visible.lastOrNull()?.id
            if (newestId != null && newestId != lastReportedBottomId) {
                lastReportedBottomId = newestId
                onReachedBottom()
            }
        }
    }

    // Cross-conversation search hand-off: reveal the message the result pointed
    // at. Declared after the newest-message landing so it wins on first frame,
    // and re-run when a history page arrives (an old hit may not be loaded yet).
    // 同一次跳转只向服务端确认一次，避免列表没变时反复请求。
    val jumpTargetId = MessageJump.peek(roomId)?.messageId
    var resolveAttempted by remember(roomId, jumpTargetId) { mutableStateOf(false) }
    LaunchedEffect(roomId, visible.size, historyLoading) {
        val target = MessageJump.peek(roomId) ?: return@LaunchedEffect
        // 同样走时间线下标：投票行插在中间时，visible 的下标不可用作列表下标。
        val index = timelineIndexOfMessage[target.messageId] ?: -1
        if (index >= 0) {
            MessageJump.clear()
            didInitialScroll = true
            listState.scrollToItem(timelineLeadItems + index)
            highlightedId = target.messageId
        } else if (!historyLoading) {
            // Older page needed: ask the host for one more page (the effect
            // re-runs on visible.size, so it keeps walking back until found).
            if (canLoadMoreHistory) {
                onLoadMoreHistory()
            } else if (!resolveAttempted) {
                // 本地翻到头了：再按 messageId 去缓存 / 服务端确认一次（服务端没有
                // 单条消息接口，会话层会从 seq 0 有上限地翻）。找到就会并进时间线，
                // 这个效果随 visible.size 变化重新跑，然后滚过去。
                resolveAttempted = true
                scope.launch {
                    val (found, error) = MessageLookup.resolve(roomId, target.messageId)
                    if (!found) {
                        MessageJump.clear()
                        Toast.makeText(
                            context,
                            error ?: "这条消息不在服务器历史里（可能已删除）",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        // 私聊标题左侧的对方头像：和通讯录/会话列表同一个数据源
                        // （好友目录 → 远程 avatarUrl → 本地 → 首字母）。频道/群聊
                        // 的标题是人名以外的对象，保持纯文字。
                        if (isDirect) {
                            DirectoryAvatar(
                                nickname = title,
                                initial = title.take(1).ifBlank { "?" },
                                color = MaterialTheme.colorScheme.primary,
                                size = 34.dp,
                                corner = 12.dp,
                                load = loadImage,
                            )
                        }
                        Column {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (typing) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Text(
                                    text = if (isChannel) {
                                        "有人正在输入"
                                    } else {
                                        "对方正在输入"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                TypingDots(animated = animatedTyping)
                            }
                        } else if (!isDirect) {
                            // No lock icon and no "端到端加密" suffix: encryption
                            // state lives in 设置 → 隐私与安全, and only failures
                            // surface a message (see E2eeProblemDialog).
                            // 私聊不写这一行：标题已经是对方昵称，人数（永远是 2）
                            // 对用户没有信息量（用户反馈：私聊标题别写「两个人」）。
                            Text(
                                text = buildString {
                                    if (memberCount > 0) {
                                        append("$memberCount 位成员")
                                    } else {
                                        append("成员信息加载中")
                                    }
                                    // The M1 backend has no presence API, so
                                    // onlineCount is 0 in production builds.
                                    if (onlineCount > 0) append(" · $onlineCount 在线")
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        }
                    }
                },
                navigationIcon = {
                    if (showBack) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    }
                },
                actions = {
                    if (onVoiceCall != null) {
                        IconButton(onClick = onVoiceCall, enabled = !callBusy) {
                            Icon(Icons.Filled.Call, contentDescription = "语音通话")
                        }
                    }
                    if (onVideoCall != null) {
                        IconButton(onClick = onVideoCall, enabled = !callBusy) {
                            Icon(Icons.Filled.Videocam, contentDescription = "视频通话")
                        }
                    }
                    if (isChannel) {
                        IconButton(onClick = onInvite) {
                            Icon(Icons.Filled.PersonAdd, contentDescription = "邀请")
                        }
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "更多")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("搜索消息") },
                                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    searchOpen = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(if (muted) "免打扰：已开启" else "免打扰：已关闭") },
                                leadingIcon = { Icon(Icons.Filled.NotificationsOff, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    onToggleMute()
                                },
                            )
                            if (isChannel && onInviteMember != null) {
                                DropdownMenuItem(
                                    text = { Text("邀请成员") },
                                    leadingIcon = { Icon(Icons.Filled.PersonAdd, contentDescription = null) },
                                    onClick = {
                                        menuOpen = false
                                        inviteName = ""
                                        inviteOpen = true
                                    },
                                )
                            }
                            if (members.isNotEmpty()) {
                                // 人数用宿主算好的 memberCount（compact 列表只有 memberCount，
                                // 没有 members 明细）；成员明细已加载时两者一致。
                                DropdownMenuItem(
                                    text = { Text("聊天信息 · ${maxOf(memberCount, members.size)} 人") },
                                    leadingIcon = { Icon(Icons.Filled.Info, contentDescription = null) },
                                    onClick = {
                                        menuOpen = false
                                        memberInfoOpen = true
                                    },
                                )
                            }
                            if (onOpenGroupInfo != null) {
                                DropdownMenuItem(
                                    text = { Text("群信息 / 成员管理") },
                                    leadingIcon = { Icon(Icons.Filled.AdminPanelSettings, contentDescription = null) },
                                    onClick = {
                                        menuOpen = false
                                        onOpenGroupInfo.invoke()
                                    },
                                )
                            }
                            // -- 私密聊天：两个 ⋮ 入口（暂时下线，见 SECRET_CHAT_VISIBLE）--
                            // 「发起私密聊天」是新建私密聊天的最后一条入口，「私密聊天信息」
                            // 是唯一还能打开加密说明/隐私开关的入口。两者一起藏，菜单里
                            // 仍然有「搜索消息」「免打扰」，不会出现只画了菜单壳、里面空的
                            // 空分组。恢复：`SECRET_CHAT_VISIBLE = true`。
                            if (SECRET_CHAT_VISIBLE) {
                                // 私密聊天信息页（端到端加密那一行 + 隐私开关），由宿主提供。
                                if (onOpenSecretChatInfo != null) {
                                    DropdownMenuItem(
                                        text = { Text("私密聊天信息") },
                                        leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                                        onClick = {
                                            menuOpen = false
                                            onOpenSecretChatInfo.invoke()
                                        },
                                    )
                                }
                                // 好友的单聊里才有「发起私密聊天」：Telegram 式 Secret Chat，
                                // 只有它能端到端加密、绑定设备。入口只在双方是好友时出现。
                                if (!isSecretChat && !isChannel && SecretChatHub.isFriend(title)) {
                                    DropdownMenuItem(
                                        text = { Text("发起私密聊天") },
                                        leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                                        enabled = !secretStartBusy,
                                        onClick = {
                                            menuOpen = false
                                            scope.launch {
                                                secretStartBusy = true
                                                val (created, error) = SecretChatHub.startSecretChat(title)
                                                secretStartBusy = false
                                                Toast.makeText(
                                                    context,
                                                    when {
                                                        error != null ->
                                                            "发起私密聊天失败：${error.message.ifBlank { error.code }}"

                                                        created != null ->
                                                            "私密聊天已创建，在会话列表里（名字旁边有小锁）"

                                                        else -> "私密聊天已创建"
                                                    },
                                                    Toast.LENGTH_LONG,
                                                ).show()
                                            }
                                        },
                                    )
                                }
                            }
                            // Room-key rotation moved to 设置 → 隐私与安全 → 端到端加密,
                            // so the chat header carries no encryption controls/copy.
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
        bottomBar = {
            Column {
                // 被禁言时那一行要**走动**的「现在」：全员禁言带到期时间时显示剩余多久，
                // 到期后这一支自己消失（宿主那边的 muteCountdown 也是同一套判定）。
                val muteBarNow = rememberNowMillis(active = muteCountdown != null)
                when {
                    // 私密聊天下线后：老会话保留可见，但输入栏换成一条中性的只读提示
                    // （能看历史、不能发新消息）。排在最前面，被禁言/只读频道都不影响
                    // 这个判定；这一支不写功能名，不构成新的功能说明。
                    // 恢复：`SECRET_CHAT_VISIBLE = true` → 这一支消失，输入栏原样回来。
                    !SECRET_CHAT_VISIBLE && isSecretChat -> SecretChatRetiredBar()
                    // 全服公告：非发布者没有输入框、没有发送按钮，只有一行置灰文字
                    // （说明为什么发不了：不在发布人名单 / 服主关了开关 / 被禁言）。
                    announcementReadOnly -> AnnouncementReadOnlyBar(reason = announcementReadOnlyReason)
                    // 被禁言：输入栏整块换成一行**说清原因**的提示（error 语义色，不用红底块）。
                    // - 全员禁言 →「已开启全员禁言」（不是我一个人的问题）；
                    // - 只针对自己 →「你被禁言了 / 还有 X」；
                    // - 两者同时成立 → 全员禁言优先。
                    // 文案来源是实时快照（WS `room_mute_updated`），所以管理员一按键
                    // 这里就换，不需要被禁言的人先发一条消息撞 403。
                    muteCountdown != null -> MutedComposerBar(
                        countdown = MuteBarCopy.text(
                            reason = RoomMuteSync.barReason(roomId = roomId, nowMillis = muteBarNow),
                            snapshot = RoomMuteSync.snapshot(roomId),
                            fallback = muteCountdown,
                            nowMillis = muteBarNow,
                            strings = LocalStrings.current,
                        ),
                    )
                    readOnly -> {
                        // Channel "only admins can post": the member sees a clear
                        // read-only banner instead of a composer that would 403.
                        ChannelReadOnlyBanner(role = "member")
                    }
                    else -> {
                        // 不支持回复的会话（全服公告）不显示引用条：那里根本没有
                        // 「回复」入口，出现一条引用只可能是切换会话时带过来的。
                        if (canReply && replyTo != null) {
                            ReplyPreviewBar(replyTo = replyTo, onCancel = onCancelReply)
                        }
                        AnnouncementComposer(
                            input = input,
                            onInput = onInput,
                            onSend = onSend,
                            onAttach = toggleAttachPanel,
                            attachOpen = attachOpen,
                            onToggleAttach = toggleAttachPanel,
                            // 点输入框 = 面板收起（键盘由输入框自己弹出，两者互斥）。
                            onInputFocus = { attachOpen = false },
                            canMentionAll = canMentionAll,
                        )
                        // 微信式附件面板：排在输入栏后面（Column 顺序排版），
                        // 所以展开时输入栏整体上抬、聊天窗口不动，不覆盖消息。
                        AnimatedVisibility(
                            visible = attachOpen,
                            enter = attachPanelEnter(),
                            exit = attachPanelExit(),
                        ) {
                            AttachPanel(
                                actions = buildList {
                                    add(
                                        AttachAction("相册", AttachIcons.gallery) {
                                            attachOpen = false
                                            onPickGallery()
                                        },
                                    )
                                    add(
                                        AttachAction("拍照", AttachIcons.camera) {
                                            attachOpen = false
                                            onTakePhoto()
                                        },
                                    )
                                    add(
                                        AttachAction("文件", AttachIcons.file) {
                                            attachOpen = false
                                            onPickFile()
                                        },
                                    )
                                    val recordVoice = onRecordVoice
                                    if (recordVoice != null) {
                                        add(
                                            AttachAction("语音消息", AttachIcons.voice) {
                                                attachOpen = false
                                                recordVoice.invoke()
                                            },
                                        )
                                    }
                                    if (shareableContacts.isNotEmpty()) {
                                        add(
                                            AttachAction("名片", AttachIcons.contact) {
                                                // 名片要先选人，面板保持打开，选完直接回聊天。
                                                contactPickerOpen = true
                                            },
                                        )
                                    }
                                    // 群投票（0.1.10）：只在群/频道里有入口，文案与图标由
                                    // RoomFilesScreen.kt 的 attachPollAction 提供（同包，不用额外 import）。
                                    val openPoll = onOpenPollCreate
                                    if (openPoll != null) {
                                        add(
                                            attachPollAction {
                                                attachOpen = false
                                                openPoll.invoke()
                                            },
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            // Theme-following background / custom picture + readability scrim.
            ChatBackgroundLayer(
                background = background,
                modifier = Modifier.fillMaxSize(),
                scopeKey = backgroundScopeKey,
                imagePath = backgroundImagePath,
            )
            Column(modifier = Modifier.fillMaxSize()) {
            // 房间顶部附加内容：全服公告说明卡 / 群公告更新横幅（宿主组合）。
            // 常驻说明只允许这一条，聊天流里不再重复。
            topBanner?.invoke()
            // -- 私密聊天：只在这里出现两处说明（暂时下线，见 SECRET_CHAT_VISIBLE）--
            // 1) 首次进入的一条可关闭提示（按 roomId 记已读，关掉就不再出现）；
            // 2) 缺钥匙时的一条提示 + 申请补发（只在真的读不到时出现）。
            // 普通聊天永远不出现这两块：界面上一律不写加密说明。
            // 下线期间两块都不画：第 2 块里的「在本设备新建密钥」也是一条补救入口，
            // 留着它等于在聊天页留了一个还能把私密聊天重新跑起来的按钮。
            if (SECRET_CHAT_VISIBLE && isSecretChat && !secretIntroSeen) {
                SecretChatIntroBar(
                    onDismiss = {
                        SecretChatIntro.markSeen(context, roomId)
                        secretIntroSeen = true
                    },
                )
            }
            if (SECRET_CHAT_VISIBLE && isSecretChat && SecretChatHub.secretKeyMissing) {
                SecretChatKeyMissingBar(
                    busy = secretKeyBusy,
                    error = secretKeyError,
                    onRequest = {
                        if (!secretKeyBusy) {
                            scope.launch {
                                secretKeyBusy = true
                                secretKeyError = null
                                val error = SecretChatHub.requestSecretKeyResend()
                                secretKeyBusy = false
                                secretKeyError = error?.message
                                if (error == null) {
                                    Toast.makeText(
                                        context,
                                        "已经向对方申请补发密钥，拿到后会自动显示",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                        }
                    },
                )
            }
            // 「自动删除消息」已按用户要求下线（本机入口去掉，服务端能力保留）。
            // 这个「私密聊天」状态标签也随功能一起隐藏：它是页头里唯一还写着功能名
            // 的地方，藏掉之后标题/成员数照旧，不会留下空的标题行。
            if (SECRET_CHAT_VISIBLE && privateChat) {
                Text(
                    text = "私密聊天",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
            PinnedBanner(
                pinned = pinned,
                onClick = { pinned.lastOrNull()?.let { jumpTo(it.id) } },
                onUnpin = { pinned.lastOrNull()?.let { onPinMessage(it.id, false) } },
            )
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                state = listState,
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                // 群投票的「加载中 / 失败 / 还没有投票」三种状态：列表第一行。
                // 消息一条都没有时这就是第一屏；有消息时它跟着列表滚上去，
                // 不再像以前那样在顶部固定占着一条（用户反馈的“投票钉在最上面”）。
                if (showPollsStatus) {
                    item(key = "poll-status") {
                        ChatPollsStatusRow(
                            polls = polls,
                            loading = pollsLoading,
                            error = pollsError,
                            onCreate = onCreatePoll,
                            onRetry = onRetryPolls,
                        )
                    }
                }
                if (historyError != null) {
                    item(key = "history-error") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                "加载消息失败：$historyError",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                            TextButton(onClick = onLoadMoreHistory) { Text("重试") }
                        }
                    }
                } else if (historyLoading && visible.isEmpty()) {
                    item(key = "history-loading") { MessageSkeletonList(count = 4) }
                } else if (timeline.isEmpty()) {
                    // 只有「消息和投票都没有」才提示没有消息：只有投票时，
                    // 投票卡片自己就是第一屏，不再叠一句「还没有消息」。
                    item(key = "history-empty") { EmptyHint("还没有消息，发第一条消息吧") }
                }
                // 消息 + 投票走同一条时间线：投票卡片就是列表里的一行，跟着一起滚。
                // key 稳定（`msg:<id>` / `poll:<id>`），宿主每 20 秒重拉投票时
                // 卡片不会被当成新条目重建、也不会和某条消息串行。
                items(timeline, key = { it.key }) { row ->
                    when (row) {
                        is ChatTimelineRow.Bubble -> {
                            val message = row.message
                            // Light Telegram-style motion: new bubbles fade+slide in and
                            // removed (deleted/retracted) bubbles shrink/fade out. All specs
                            // are finite so Robolectric can reach idle.
                            Box(motionItemModifier()) {
                                if (message.system) {
                                    SystemPill(message.text)
                                } else {
                                    MessageBubble(
                                        message = message,
                                        onLongClick = {
                                            if (message.status == MessageStatus.Sent) selected = message
                                        },
                                        // 「@所有人」的消息用 primary 边框高亮（M3 outlined 观感），
                                        // 与搜索跳转的高亮共用同一套视觉。
                                        highlighted = message.id == highlightedId || message.mentionsAll,
                                        onQuoteClick = message.replyToId?.let { replyId -> { jumpTo(replyId) } },
                                        // 发送失败 → 重发队列里的这一条；私密聊天里「读不到」的
                                        // 单条占位 → 重新向服务器领一次密钥（点了再解一次）。
                                        onRetry = when {
                                            message.status == MessageStatus.Failed ->
                                                ({ onRetryMessage(message.id) })
                                            message.decryptFailed -> ({
                                                scope.launch {
                                                    val error = SecretChatHub.retryLockedMessage(message.id)
                                                    if (error != null) {
                                                        Toast.makeText(
                                                            context,
                                                            error.message ?: "还领不到密钥，稍后再试",
                                                            Toast.LENGTH_SHORT,
                                                        ).show()
                                                    }
                                                }
                                            })
                                            else -> null
                                        },
                                        loadImage = loadImage,
                                        loadMessageImage = loadMessageImage,
                                        onImageClick = { viewedImage = it },
                                        onOpenFile = onOpenFile,
                                        uploadProgress = uploadProgress[message.id],
                                        // 0.1.13 名片：点卡片 → 资料页；「打招呼」→ 和这个人开聊。
                                        // 两个回调都指向宿主的同一个入口（好友进会话、陌生人进资料页）。
                                        onCardProfile = onOpenUserProfile,
                                        onCardGreet = onOpenUserProfile,
                                    )
                                }
                            }
                        }
                        is ChatTimelineRow.PollCardRow -> {
                            // 投票卡片：气泡同款进入/移除动画；左右留白对齐气泡栏，
                            // 宽屏下限制在 420dp 内（和以前固定在顶部时的观感一致）。
                            // 点击投票 / 看票数 / 结束态 / 禁用态全在 `PollCard` 里，
                            // 这里只传「能不能投、能不能结束、这张是不是正在提交」。
                            Box(
                                modifier = motionItemModifier()
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp),
                            ) {
                                PollCard(
                                    poll = row.poll,
                                    nowMillis = pollsNowMillis,
                                    modifier = Modifier.widthIn(max = 420.dp),
                                    canVote = canVotePolls,
                                    canClose = canClosePolls,
                                    // 只禁用这一张：发起/结束/别的投票互不影响。
                                    busy = pollsBusy || row.poll.id in votingPollIds,
                                    onVote = { ids -> onVotePoll(row.poll.id, ids) },
                                    onClose = { onClosePoll(row.poll.id) },
                                )
                            }
                        }
                    }
                }
                if (canLoadMoreHistory) {
                    item(key = "history-more") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            TextButton(onClick = onLoadMoreHistory) { Text("继续加载历史消息") }
                        }
                    }
                }
            }
            }
            // 滚到底：只在用户翻看历史时出现（新消息到达不抢视线）。
            // AnimatedVisibility 从下方滑入 + 淡入；系统关动画时是 None，直接出现。
            val atBottom by remember {
                derivedStateOf {
                    val info = listState.layoutInfo
                    val lastIndex = info.visibleItemsInfo.lastOrNull()?.index ?: -1
                    lastIndex >= info.totalItemsCount - 1
                }
            }
            val motionOn = LocalAnimationsEnabled.current
            AnimatedVisibility(
                visible = !atBottom && visible.isNotEmpty(),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 16.dp),
                enter = if (motionOn) {
                    slideInVertically(tween(Motion.Page, easing = Motion.Standard)) { it / 2 } +
                        fadeIn(tween(Motion.Page, easing = Motion.Standard))
                } else {
                    EnterTransition.None
                },
                exit = if (motionOn) {
                    slideOutVertically(tween(Motion.PageOut, easing = Motion.Accelerate)) { it / 2 } +
                        fadeOut(tween(Motion.PageOut, easing = Motion.Accelerate))
                } else {
                    ExitTransition.None
                },
            ) {
                SmallFloatingActionButton(
                    onClick = {
                        // 「滚到底」= 真的滚到列表末尾（比最后一条消息新的投票也在那里）。
                        if (timeline.isNotEmpty()) {
                            scope.launch { listState.animateScrollToItem(listBottomIndex) }
                        }
                    },
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ) {
                    Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "滚到底")
                }
            }
        }
    }

    if (searchOpen) {
        var query by remember { mutableStateOf("") }
        val hits = visible.filter { !it.system && it.text.contains(query, ignoreCase = true) }
        AlertDialog(
            onDismissRequest = { searchOpen = false },
            title = { Text("搜索消息") },
            text = {
                Column {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("输入关键词") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    hits.take(6).forEach { hit ->
                        Text(
                            "${hit.sender ?: "我"}：${hit.text}",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                    if (hits.isEmpty()) {
                        Text(
                            "没有找到",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { searchOpen = false }) { Text("关闭") } },
        )
    }

    // 名片：选一个人 → 发一条结构化名片消息（宿主没接 `onSendCard` 时退回复制文本）。
    // 入口合并进输入栏的「+」面板，不留两套。
    if (contactPickerOpen) {
        ContactCardPickerSheet(
            contacts = shareableContacts,
            onDismiss = { contactPickerOpen = false },
            // 0.1.13：真正发名片（进同一套 outbox）。null = 宿主要么没接线、要么这个
            // 房间不能发（私密聊天），选择层自动退回「复制名片文本」。
            onSend = onSendCard,
            // 剔掉自己：名片发给自己没有意义，服务端也会当成「不是别人」。
            selfId = myUserId.takeIf { it.isNotBlank() },
        )
    }

    viewedImage?.let { FullScreenImageDialog(image = it, onDismiss = { viewedImage = null }) }

    val shown = selected
    if (shown != null) {
        // 私密聊天：菜单里没有「转发」（Telegram Secret Chat 的硬规则），
        // 其余操作与普通会话一致。普通聊天继续用公共的 MessageActionSheet。
        if (isSecretChat) {
            SecretChatActionSheet(
                message = shown,
                onDismiss = { selected = null },
                onCopy = {
                    clipboard.setText(AnnotatedString(shown.text))
                    Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
                    selected = null
                },
                onReply = {
                    onReplyMessage(shown)
                    selected = null
                },
                onEdit = {
                    editing = shown
                    selected = null
                },
                onTogglePin = {
                    onPinMessage(shown.id, !shown.pinned)
                    selected = null
                },
                onDelete = {
                    deleting = shown
                    selected = null
                },
                allowPin = canPinMessages,
            )
        } else {
            // 群精华：把「设为/移出精华」包成无参回调（null = 菜单里不出现这一行）。
            // 用显式类型的局部量，而不是在条件分支里直接写 lambda 字面量——
            // 这样类型是写死的，不依赖从形参反推。
            var highlightToggle: (() -> Unit)? = null
            val toggleSource = onToggleHighlight
            if (toggleSource != null) {
                highlightToggle = {
                    selected = null
                    toggleSource(shown)
                }
            }
            MessageActionSheet(
                message = shown,
                onDismiss = { selected = null },
                onCopy = {
                    clipboard.setText(AnnotatedString(shown.text))
                    Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
                    selected = null
                },
                onReply = {
                    onReplyMessage(shown)
                    selected = null
                },
                onEdit = {
                    editing = shown
                    selected = null
                },
                onTogglePin = {
                    onPinMessage(shown.id, !shown.pinned)
                    selected = null
                },
                onForward = {
                    forwarding = shown
                    selected = null
                },
                onDelete = {
                    deleting = shown
                    selected = null
                },
                allowPin = canPinMessages,
                // 全服公告频道不支持回复：菜单里整行不出现（点不到的按钮不留）。
                allowReply = canReply,
                // 群精华：宿主有权限才传（私聊/普通成员传 null，菜单整行不出现）。
                onToggleHighlight = highlightToggle,
                isHighlighted = shown.id in highlightedMessageIds,
            )
        }
    }

    editing?.let { target ->
        EditMessageDialog(
            original = target,
            onDismiss = { editing = null },
            onSave = { text ->
                onEditMessage(target.id, text)
                editing = null
            },
        )
    }

    deleting?.let { target ->
        // 撤回（自己的消息 2 分钟内）/ 删除（有 deleteMessages 权限的不限时）走同一个
        // 对话框；超时提示与后端 403 `TOO_LATE` 文案一致，真正的判定仍在服务端。
        RecallMessageDialog(
            message = target,
            nowMillis = System.currentTimeMillis(),
            canDeleteAny = canDeleteAnyMessage,
            onRecall = {
                onDeleteMessage(target.id, true)
                deleting = null
            },
            onDeleteForMe = {
                onDeleteMessage(target.id, false)
                deleting = null
            },
            onDeleteForAll = {
                onDeleteMessage(target.id, true)
                deleting = null
            },
            onDismiss = { deleting = null },
        )
    }

    forwarding?.let { target ->
        ForwardMessageSheet(
            message = target,
            roomId = roomId,
            rooms = forwardRooms,
            onDismiss = { forwarding = null },
            onPick = { row ->
                onForwardMessage(target, row)
                forwarding = null
            },
        )
    }

    // -- Invite member (channels / groups only) -------------------------------
    val inviteAction = onInviteMember
    if (inviteOpen && inviteAction != null) {
        AlertDialog(
            onDismissRequest = {
                if (!inviteBusy) {
                    inviteOpen = false
                    inviteName = ""
                }
            },
            icon = { Icon(Icons.Filled.PersonAdd, contentDescription = null) },
            title = { Text("邀请成员") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "输入对方的服务器昵称，或从下面的联系人里选一个。对方需要已经在本服务器注册。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = inviteName,
                        onValueChange = { inviteName = it },
                        label = { Text("昵称") },
                        singleLine = true,
                        enabled = !inviteBusy,
                        isError = inviteError != null,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (inviteCandidates.isNotEmpty()) {
                        Text(
                            "联系人",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            inviteCandidates
                                .map { it.trim() }
                                .filter { it.isNotBlank() }
                                .distinct()
                                .take(12)
                                .chunked(3)
                                .forEach { names ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        names.forEach { name ->
                                            FilterChip(
                                                selected = inviteName == name,
                                                onClick = { inviteName = name },
                                                enabled = !inviteBusy,
                                                label = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                            )
                                        }
                                    }
                                }
                        }
                    }
                    if (inviteBusy) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Md3LoadingIndicator(size = 16.dp)
                            Text("正在邀请…", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    inviteError?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val name = inviteName.trim()
                        if (name.isNotBlank()) inviteAction.invoke(name)
                    },
                    enabled = !inviteBusy && inviteName.isNotBlank(),
                ) { Text("邀请") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        if (!inviteBusy) {
                            inviteOpen = false
                            inviteName = ""
                        }
                    },
                ) { Text("取消") }
            },
        )
    }

    // -- Room members / remove member (owner) --------------------------------
    if (memberInfoOpen) {
        AlertDialog(
            onDismissRequest = { memberInfoOpen = false },
            title = { Text("聊天信息") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    // 私密聊天里固定的那一行（像 Telegram 资料页）：全 App 只有这里和
                    // 首次进入的提示条写加密说明，其他任何地方都不写。
                    // 下线期间整行不画；下面的「成员 · N 人」仍然在，所以这里不会留下
                    // 一个只有加密行、没有内容的空分组。
                    if (SECRET_CHAT_VISIBLE && isSecretChat) {
                        SecretChatInfoLine(modifier = Modifier.padding(bottom = 6.dp))
                    }
                    // 人数优先用宿主给的 memberCount（compact 列表只有它）；下面的行仍读 members。
                    Text(
                        "成员 · ${maxOf(memberCount, members.size)} 人",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    members.forEach { member ->
                        val memberDeleted = member.deleted || member.id in deletedMemberIds
                        val grey = InactiveAccountGrey
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            // 0.1.10 群名片：成员列表显示「我在本群的昵称」，没设置才退回账号昵称
                            // （`RoomMember.displayName` = cardName.ifBlank { nickname }）。
                            // 注意：接口路径与权限判断仍然用 nickname/id，别换成这个显示名。
                            //
                            // 兜底绝不能落到 `member.id`：compact 成员只有 id（形如
                            // `u_9f3a…`），取首字符就成了「u」这种怪字符（用户反馈：
                            // 群内详情里名字显示成「优」/「u」）。拿不到名字时写类型名。
                            val memberLabel = member.displayName.ifBlank { MEMBER_NAME_FALLBACK }
                            // 成员头像：`members[]` 里带 avatarId/avatarUrl（服务端
                            // profileFieldsOf），和通讯录/气泡用同一个 DirectoryAvatar。
                            DirectoryAvatar(
                                userId = member.id,
                                nickname = member.nickname,
                                initial = memberLabel.take(1).ifBlank { "群" },
                                color = if (memberDeleted) grey else MaterialTheme.colorScheme.primary,
                                size = 32.dp,
                                corner = 10.dp,
                                load = loadImage,
                            )
                            Column(Modifier.weight(1f)) {
                                Text(
                                    memberLabel,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = if (memberDeleted) grey else Color.Unspecified,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (memberDeleted) {
                                    Text(
                                        "账户已注销",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = grey,
                                    )
                                }
                            }
                            if (onRemoveMember != null && !memberDeleted) {
                                TextButton(
                                    onClick = { onRemoveMember.invoke(member) },
                                    enabled = !memberActionBusy,
                                ) {
                                    Text("移除", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                    memberActionError?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { memberInfoOpen = false }) { Text("完成") }
            },
        )
    }
}

@Composable
private fun ChatComposer(
    input: String,
    onInput: (String) -> Unit,
    onSend: () -> Unit,
    onAttach: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(onClick = onAttach) {
                Icon(Icons.Filled.AttachFile, contentDescription = "附件")
            }
            OutlinedTextField(
                value = input,
                onValueChange = onInput,
                placeholder = { Text("发消息…") },
                singleLine = true,
                shape = CircleShape,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onSend,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
            ) {
                Icon(
                    Icons.Filled.Send,
                    contentDescription = "发送",
                    tint = MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
    }
}

/**
 * 投票的三行「非卡片」状态：首次加载中 / 拉取失败 + 重试 / 真的还没有投票（含入口）。
 *
 * 它现在是 `ChatScreen` 消息列表的**第一行**（`item(key = "poll-status")`），不再像
 * 0.1.10 那样在聊天页顶部固定占一条：消息一条都没有时它和投票卡片一起构成第一屏；
 * 有消息时它跟着列表一起滚上去。[ChatPollsSection]（老的整段入口）也复用它，
 * 两处文案永远一致。
 *
 * @param loading 宿主正在 `GET /rooms/:id/polls`（列表为空时显示一行「加载中」）。
 * @param error 上一次拉取失败的原因（列表不清空，卡片照常显示在后面）。
 * @param onCreate 「发起投票」入口；null = 没有这个入口（私聊 / 公告频道）。
 */
@Composable
private fun ChatPollsStatusRow(
    polls: List<RoomPoll>,
    loading: Boolean,
    error: String?,
    onCreate: (() -> Unit)?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = LocalStrings.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // 1) 首次加载（还没有任何数据）：一行提示，不画空卡片也不闪。
        if (loading && polls.isEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(vertical = 2.dp),
            ) {
                Md3LoadingIndicator(size = 14.dp)
                Text(
                    text = "正在加载${s.groupPollsTitle}…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // 2) 拉取失败：明确原因 + 重试。已经有卡片时也照常显示卡片（列表不清空）。
        if (error != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "${s.groupPollsTitle}加载失败：$error",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onRetry, enabled = !loading) { Text(s.commonRetry) }
            }
        }
        // 3) 真的没有投票：给一行空状态；有「发起投票」入口时这一行就是入口本身。
        if (polls.isEmpty() && !loading && error == null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    Icons.Filled.Poll,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "这个群还没有投票",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (onCreate != null) {
                    TextButton(onClick = onCreate) { Text("发起投票") }
                }
            }
        }
    }
}

/**
 * 群投票段落：一组投票卡片 + 它的三行状态，**整段**摆在一个地方。
 *
 * 注意：聊天页从 0.1.14 起**不再用它**——投票已经并进消息列表（`ChatScreen(polls =
 * …)` + [mergeChatTimeline]），卡片跟着消息一起滚，不再固定在最上方。这里保留成
 * 独立段落（同一份 [polls]、同一个 [ChatPollsStatusRow]、同一张 `PollCard`）给
 * 「单独一屏看投票」或以后别的宿主用，行为与改动前一致。
 *
 * 展示规则：
 *  - 未结束的排在前面，其余按创建时间新→旧；
 *  - 最多显示 [maxCards] 张（默认 2 张）——一屏上摆太多卡片就没有聊天窗口了；
 *    其余数量在标题后面用小号数字给出。消息流里的那一份不设上限（它随列表滚）。
 *
 * @param nowMillis 走动的「现在」（宿主用 `rememberNowMillis(active = …)`），用来判到期。
 * @param canVote 禁言 / 只读频道 → false（卡片置灰、不能点）。
 * @param canClose creator/admin → true（卡片右下角出现「结束投票」）。
 * @param busyPollIds 正在投票/结束的那几张卡片（按 id），只禁用自己，别拖累别的卡片。
 * @param loading 宿主正在 `GET /rooms/:id/polls`（列表为空时显示一行「加载中」）。
 * @param error 上一次拉取失败的原因（显示一行错误 + 重试；已有卡片时不清空列表）。
 * @param onCreate 「发起投票」入口（群里有、私聊传 null）；列表为空时给一行可点的空状态。
 */
@Composable
fun ChatPollsSection(
    polls: List<RoomPoll>,
    nowMillis: Long,
    modifier: Modifier = Modifier,
    canVote: Boolean = true,
    canClose: Boolean = false,
    busy: Boolean = false,
    busyPollIds: Set<String> = emptySet(),
    maxCards: Int = 2,
    loading: Boolean = false,
    error: String? = null,
    onRetry: () -> Unit = {},
    onCreate: (() -> Unit)? = null,
    onVote: (pollId: String, optionIds: Set<String>) -> Unit = { _, _ -> },
    onClose: (pollId: String) -> Unit = {},
) {
    // 三件事都没有 = 这一整段不占位置（私聊、还没进过群的会话都不会多出一条横线）。
    if (polls.isEmpty() && !loading && error == null && onCreate == null) return
    val ordered = polls.sortedWith(
        compareByDescending<RoomPoll> { !PollMath.isEnded(it, nowMillis) }
            .thenByDescending { it.createdAtMillis },
    )
    val shown = ordered.take(maxCards.coerceAtLeast(1))
    val s = LocalStrings.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (polls.isNotEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    Icons.Filled.Poll,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = s.groupPollsTitle,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // 只显示前几张，剩下的数量在这里给个提示（不另起一屏）。
                if (polls.size > shown.size) {
                    Text(
                        text = "· ${polls.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        ChatPollsStatusRow(
            polls = polls,
            loading = loading,
            error = error,
            onCreate = onCreate,
            onRetry = onRetry,
        )
        shown.forEach { poll ->
            PollCard(
                poll = poll,
                nowMillis = nowMillis,
                modifier = Modifier.widthIn(max = 420.dp),
                canVote = canVote,
                canClose = canClose,
                // 只禁用这一张：发起/结束/其它投票互不影响。
                busy = busy || poll.id in busyPollIds,
                onVote = { ids -> onVote(poll.id, ids) },
                onClose = { onClose(poll.id) },
            )
        }
    }
}
