package com.aegis.chat.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
// 注意：`stickyHeader` 是 `LazyListScope` 的**成员函数**，不需要（也不能）在这里
// import `androidx.compose.foundation.lazy.stickyHeader`——那个顶层符号在当前的
// Compose foundation 里不存在，会直接编译失败。
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aegis.chat.data.Friend
import com.aegis.chat.net.RoomInviteDto
import com.aegis.chat.data.HomeRow
import com.aegis.chat.ui.anim.staggeredEnter
import com.aegis.chat.ui.anim.motionItemModifier
import com.aegis.chat.data.OutboxAlerts
import com.aegis.chat.data.OtherAccount
import com.aegis.chat.data.Post
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.nio.charset.Charset
import java.text.Collator
import java.util.Locale

// ---------------------------------------------------------------------------
// Home tab state and actions, kept in data classes so the shell stays readable.
// ---------------------------------------------------------------------------

data class HomeUiState(
    val serverName: String = "",
    val serverAddress: String = "",
    val rows: List<HomeRow> = emptyList(),
    val otherAccounts: List<OtherAccount> = emptyList(),
    val mutedIds: Set<String> = emptySet(),
    val archivedIds: Set<String> = emptySet(),
    val friends: List<Friend> = emptyList(),
    val posts: List<Post> = emptyList(),
    val isOwner: Boolean = false,
    // 主题只有两种状态：莫奈取色 / 蓝色基线；青绿不再是界面主色。
    val themeLabel: String = "蓝色基线",
    val nightModeLabel: String = NightMode.System.label,
    val backgroundLabel: String = ChatBackground.Default.label,
    val notifications: NotificationPrefs = NotificationPrefs(),
    val nickname: String = "",
    val userId: String = "",
    val bio: String = "",
    /** Locally saved avatar file path for the logged-in account (null = none). */
    val avatarPath: String? = null,
    /** True while `GET /posts` is in flight (empty feed shows a spinner text). */
    val postsLoading: Boolean = false,
    /** Backend reason when the post timeline could not be loaded. */
    val postsError: String? = null,
    val retentionDays: Int = 0,
    /** True while `GET /rooms` is in flight (empty state shows a spinner text). */
    val roomsLoading: Boolean = false,
    /** Backend reason when the room list could not be loaded. */
    val roomsError: String? = null,
    /** One-line E2EE status; blank hides the settings row (screenshots/tests). */
    val e2eeStatus: String = "",
    /** True when this account can actually seal outgoing content on this device. */
    val e2eeEnabled: Boolean = false,
    /** Why nothing can be sealed on this device (null when enabled). */
    val e2eeUnavailableReason: String? = null,
    /** True when the identity key is sealed by the Android Keystore. */
    val e2eeKeystoreBacked: Boolean = true,
    /** Rooms whose key this device holds; 设置 → 端到端加密 lists them for rotation. */
    val e2eeRooms: List<E2eeRoomKeyEntry> = emptyList(),
    /** Sum of unread counters, shown on the 主页 bottom tab (data layer owns it). */
    val unreadTotal: Int = 0,
    /** Pending friend requests, shown as a red badge on the 新的朋友 row. */
    val newFriendRequestCount: Int = 0,
    /** Number of accounts on this user's block list (settings page). */
    val blockedCount: Int = 0,
    /** False while the realtime connection is down → inline retry bar on Home. */
    val connected: Boolean = true,
    /** Real-time background setting (default off; persisted locally by UI). */
    val realtimeBackground: Boolean = false,
    /** Friend ids whose account was deleted (`FriendDto.deleted`); greyed + inert. */
    val deletedFriendIds: Set<String> = emptySet(),
    /** Member ids whose account was deleted (`RoomMember.deleted`). */
    val deletedMemberIds: Set<String> = emptySet(),
    /**
     * 本机账号的注册顺序数字 ID（后端 1.10+）。只有「我的」页资料卡用它；
     * 旧服务器没有这个字段时为 null，整块 ID 行隐藏（不显示占位）。
     */
    val uid: Long? = null,
    /**
     * 通讯录「群审核」的待处理条目（`GET /rooms/invites`）：别人邀请我进群 +
     * 别人申请进我的群。入口徽标用它计数；空列表时徽标不显示。
     */
    val roomInvites: List<RoomInviteDto> = emptyList(),
    /** True while `GET /rooms/invites` is in flight (群审核页显示刷新中)。 */
    val roomInvitesLoading: Boolean = false,
)

data class HomeActions(
    val onTab: (Int) -> Unit = {},
    val onArchive: (HomeRow) -> Unit = {},
    val onOpenRow: (HomeRow) -> Unit = {},
    val onOpenArchive: () -> Unit = {},
    val onAddFriend: () -> Unit = {},
    val onOpenFriend: (Friend) -> Unit = {},
    val onOpenInvite: () -> Unit = {},
    val onOpenDevices: () -> Unit = {},
    val onOpenRetention: () -> Unit = {},
    val onOpenServerSettings: () -> Unit = {},
    val onOpenAbout: () -> Unit = {},
    val onLogout: () -> Unit = {},
    val onEditProfile: () -> Unit = {},
    val onOpenSettingsTab: () -> Unit = {},
    val onOpenAdmin: () -> Unit = {},
    /** Opens the "发布动态" composer (real `POST /posts`). */
    val onPublishPost: () -> Unit = {},
    /** Opens the system photo picker to set the local avatar. */
    val onPickPhoto: () -> Unit = {},
    val onOpenSearch: () -> Unit = {},
    val onOpenNotifications: () -> Unit = {},
    val onOpenChatBackground: () -> Unit = {},
    val onOpenThemeColors: () -> Unit = {},
    val onOpenNightMode: () -> Unit = {},
    val onSwitchOtherAccount: (OtherAccount) -> Unit = {},
    val onScanQr: () -> Unit = {},
    val onCopyServerLink: (String) -> Unit = {},
    val onOpenOtherAccounts: () -> Unit = {},
    val onArchivePost: (String) -> Unit = {},
    val onRestorePost: (String) -> Unit = {},
    val onDeletePost: (String) -> Unit = {},
    /** Re-runs `GET /posts`. */
    val onRefreshPosts: () -> Unit = {},
    /** Re-runs `GET /rooms` (pull-to-refresh button on the home list). */
    val onRefreshRooms: () -> Unit = {},
    /** Opens the "new channel / new DM" dialog. */
    val onNewChat: () -> Unit = {},
    /** Rotates the room key of one room from 设置 → 隐私与安全 → 端到端加密. */
    val onRotateRoomKey: (roomId: String) -> Unit = {},
    /** Opens the "新的朋友" (friend request) screen from the contacts tab. */
    val onOpenFriendRequests: () -> Unit = {},
    /** Opens the "新建群聊" dialog (real `POST /rooms` kind=group). */
    val onCreateGroup: () -> Unit = {},
    /** Opens the "加入群聊/频道" dialog (invite link or code). */
    val onJoinGroup: () -> Unit = {},
    /** Opens the dedicated block-list page from settings. */
    val onOpenBlocklist: () -> Unit = {},
    /** Switches/opens another account on the current server (settings page). */
    val onSwitchAccount: () -> Unit = {},
    /** Leaves the Home shell back to the saved-server list (top bar back arrow). */
    val onBackToServers: () -> Unit = {},
    /** Reconnects the realtime socket from the inline "未连接" bar. */
    val onRetryConnection: () -> Unit = {},
    /** Exports the in-memory diagnostic log via the system file picker. */
    val onExportLogs: () -> Unit = {},
    /** Settings → 账号与安全 → 注销账号 (irreversible; host shows confirmation). */
    val onDeleteAccount: () -> Unit = {},
    /** 设置 → 服务器 → 公告发布人设置（仅服主可见，0.1.1）。 */
    val onOpenAnnouncementSettings: () -> Unit = {},
    // -- 通讯录「群审核」（邀请发生在群里，处理发生在通讯录） ---------------
    /** 打开「群审核」页（新的朋友下面那个入口）。 */
    val onOpenGroupReview: () -> Unit = {},
    /** Re-runs `GET /rooms/invites`（进入通讯录 / 群审核页下拉刷新）。 */
    val onRefreshRoomInvites: () -> Unit = {},
    /** 同意别人邀请我进群（审核制：同意后我才真的进群）。 */
    val onAcceptRoomInvite: (RoomInviteDto) -> Unit = {},
    /** 拒绝别人邀请我进群（不进群，列表里消失）。 */
    val onRejectRoomInvite: (RoomInviteDto) -> Unit = {},
    /** 同意某人的入群申请（`join_request` 条目）：对方进群。 */
    val onApproveGroupJoinRequest: (RoomInviteDto) -> Unit = {},
    /** 拒绝某人的入群申请。 */
    val onRejectGroupJoinRequest: (RoomInviteDto) -> Unit = {},
)

/**
 * One row of 设置 → 隐私与安全 → 端到端加密 → 房间密钥: the rooms this device can
 * rotate. [hasKey] is false for members whose key was not distributed to this
 * device yet, so rotating them is impossible (and hidden) until it arrives.
 */
data class E2eeRoomKeyEntry(
    val roomId: String,
    val title: String,
    val hasKey: Boolean,
    /** Only the room creator may mint a new epoch. */
    val canRotate: Boolean,
)

/**
 * Expanded（≥840dp）双栏时左边那一栏：主页会话列表，紧挨着右侧正在看/待选的会话。
 *
 * 和桌面端同一套尺寸：宽 [AdaptiveWidth.ListPaneWidth]（320dp）、背景
 * `surfaceContainerLow`、行内 16dp 内边距；选中行用 `secondaryContainer`
 * 标出来（[selectedRowId]）。这一栏自带一个很轻的表头（标题 + 刷新），
 * 因为顶栏属于右边那一栏的会话页。
 *
 * 只组合已有的 [HomeTab]，不复制任何行的样式，所以列表在单栏/双栏下永远一样。
 */
@Composable
fun ConversationListPane(
    state: HomeUiState,
    actions: HomeActions,
    selectedRowId: String? = null,
    modifier: Modifier = Modifier,
    /** 宿主提供的图片加载器；null 时会话行只显示首字母（不报错）。 */
    loadImage: ImageLoader? = null,
) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = AdaptiveWidth.Gutter,
                        end = 4.dp,
                        top = 4.dp,
                        bottom = 4.dp,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "会话",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = actions.onRefreshRooms) {
                    Icon(Icons.Filled.Refresh, contentDescription = "刷新会话")
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            HomeTab(
                state = state,
                actions = actions,
                modifier = Modifier.weight(1f),
                selectedRowId = selectedRowId,
                loadImage = loadImage,
            )
        }
    }
}

/**
 * Expanded（≥840dp）双栏右侧的「还没有选中会话」占位。
 *
 * 宽屏反馈：屏幕够宽时**始终**双栏——左边是会话列表，右边有会话就显示会话，
 * 没有就显示这块占位，不再退回手机的单栏布局（以前没有选中会话时整页都是
 * 单栏的会话列表，平板横屏下右边空着一大片很难看，也没法“先看列表再点开”）。
 *
 * 只放一句说明 +（可选）一个新建入口：宽屏下会话列表的浮动按钮在左栏顶部，
 * 这里再给一个入口，用户不必先选中一个会话才能建新的。
 */
@Composable
fun ConversationEmptyPane(
    modifier: Modifier = Modifier,
    onNewChat: (() -> Unit)? = null,
) {
    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(AdaptiveWidth.Gutter * 2),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.ChatBubbleOutline,
                    contentDescription = null,
                    modifier = Modifier.size(32.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(
                "选一个会话开始聊天",
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "左边的会话会显示在这一栏；也可以新建群聊或找一个人聊。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            if (onNewChat != null) {
                Spacer(Modifier.height(20.dp))
                Button(onClick = onNewChat) { Text("新建会话") }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 宽屏「二级页」宿主（平板 / 折叠屏 / 桌面窗口）
// ---------------------------------------------------------------------------

/**
 * 宽屏下的右栏二级页宿主。
 *
 * 用户反馈（平板横屏）：点「服务器状态」「服务器管理」这类二级页会**整屏跳走**，
 * 左边的导航 rail、会话列表全被盖掉；而宽屏上内容又被限成 840dp 居中，屏幕两侧
 * 各留一大片空白。修法分两半：
 *
 *  - 左栏导航永远在：rail 由 `MainActivity` 的自适应外壳画在内容区**之外**，
 *    二级页只要不开全屏 Dialog，rail 就不可能被盖住；
 *  - 二级页画在右栏内容区：`HomeScreen` 在 Medium / Expanded（有 rail 的宽度类）
 *    时把一个 [SecondaryPageHost] 放进 CompositionLocal，设置页里的二级页
 *    （服务器状态 / 服务器管理 / 服务器管理员名单 / 关停公告 / 紧急公告）用
 *    [LocalSecondaryPage] 把自己交给右栏，而不是弹全屏 Dialog。
 *
 * 层级语义和普通页面栈一样：[open] 换掉整个右栏（一级 → 二级），[push] 再压一层
 * （二级 → 三级，例如 服务器管理 → 管理员名单），[pop] 回到上一层，空了就回到
 * 当前 tab 的一级页。窄屏（Compact，手机）没有右栏，读到的 [LocalSecondaryPage]
 * 是 null，调用方照旧走全屏 Dialog —— 手机上的整屏行为一点不变。
 */
class SecondaryPageHost {
    /** 右栏的页面栈：最后一个（栈顶）就是右栏正在画的那一页。 */
    private val stack = mutableStateListOf<SecondaryEntry>()

    /** 右栏现在是不是被二级页占着（真 = 一级页先不画）。 */
    val isOpen: Boolean get() = stack.isNotEmpty()

    /** 已经压了几层（测试 / 日志用）。 */
    val depth: Int get() = stack.size

    /** 栈顶那一页；null = 没有二级页，右栏退回一级页。 */
    val current: (@Composable () -> Unit)? get() = stack.lastOrNull()?.content

    /** 换掉整个右栏：一级页 → 二级页。 */
    fun open(key: String, content: @Composable () -> Unit) {
        stack.clear()
        stack.add(SecondaryEntry(key, content))
    }

    /**
     * 在栈顶再压一层。同一个 key 已经在栈顶时不重复压（重组时不会叠出好几层）。
     */
    fun push(key: String, content: @Composable () -> Unit) {
        if (stack.lastOrNull()?.key == key) return
        stack.add(SecondaryEntry(key, content))
    }

    /** 返回上一层；返回 true 表示这次返回被二级页吃掉了。 */
    fun pop(): Boolean {
        if (stack.isEmpty()) return false
        stack.removeAt(stack.lastIndex)
        return true
    }

    /** 关掉所有二级页（换 tab、窗口变窄时用）。 */
    fun close() {
        if (stack.isNotEmpty()) stack.clear()
    }

    /** 一页二级页：key 只用来判重，content 是真正画进右栏的内容。 */
    private class SecondaryEntry(
        val key: String,
        val content: @Composable () -> Unit,
    )
}

/**
 * 右栏二级页宿主槽位。
 *
 * `null` = 当前没有右栏（手机窄屏、@Preview、截图测试）→ 调用方维持原来的全屏
 * Dialog；非 null = 有右栏，二级页交给它，左栏导航保持可见。
 */
val LocalSecondaryPage = staticCompositionLocalOf<SecondaryPageHost?> { null }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    tab: Int,
    state: HomeUiState,
    actions: HomeActions,
    loadImage: ImageLoader? = null,
    /** Dismissible compatibility banner ("server too old" / "app too old"). */
    versionWarning: String? = null,
    onDismissVersionWarning: () -> Unit = {},
) {
    var quickActionsOpen by remember { mutableStateOf(false) }
    // 列表头像：一次拉全量好友（`GET /friends`，60 秒缓存 + 5 秒节流），
    // 到达后通讯录 / 会话行自动换成真头像——宿主不用再逐行接线。
    val avatarContext = LocalContext.current
    LaunchedEffect(state.friends.size) {
        UserDirectory.refreshAvatars(avatarContext)
    }
    // 宽屏形态由外层自适应外壳（MainActivity 的 AdaptiveScope）提供；没有外壳时
    // （截图测试、@Preview）读到的是 Compact，也就是原来的手机布局。
    val widthClass = LocalWidthClass.current
    // 有左栏 rail 的宽度类（Medium / Expanded）才算「宽屏」：这时左栏导航由外壳画在
    // 内容区之外，二级页可以安全地塞进右栏。Compact（手机）没有右栏，维持原来的
    // 整屏二级页（全屏 Dialog）。
    val wide = widthClass != WidthClass.Compact
    // 宽屏二级页栈：设置里的「服务器状态 / 服务器管理 …」画在这里，而不是弹全屏 Dialog。
    val secondary = remember { SecondaryPageHost() }
    // 换 tab（或窗口变窄）→ 右栏回到本 tab 的一级页，不会留着上一个 tab 的二级页。
    LaunchedEffect(tab, wide) { secondary.close() }
    // 宽屏右栏正被二级页占着。
    val detailOpen = wide && secondary.isOpen
    // 宽屏下返回键先退二级页：服务器状态 → 设置列表，而不是直接离开设置 tab。
    if (detailOpen) {
        BackHandler { secondary.pop() }
    }
    Scaffold(
        // 宽屏不再把整页限成 840dp 居中：用户反馈「左右都铺不满、右边一大片空白」。
        // 内容区就是 rail 右边那一整块，页面用 fillMaxWidth() 自己铺满它。
        modifier = Modifier.fillMaxSize(),
        topBar = {
            // 右栏是二级页时不再画这一层 tab 顶栏：二级页自带标题栏 + 返回箭头，
            // 两层顶栏叠着会出现两个返回箭头（一个是「回服务器列表」，一个是「回上一层」）。
            // 顶栏整个不画时 Scaffold 会把状态栏内边距补进 content 的 padding，
            // 再配合下面的 consumeWindowInsets，页内顶栏不会二次顶出一条空白。
            if (!detailOpen) {
                when (tab) {
                    0 -> AppTopBar(
                        title = "聊天",
                        subtitle = state.serverName.ifBlank { "自托管 · 匿名" },
                        onBack = actions.onBackToServers,
                        actions = {
                            // Single scan entry on Home: top-right scanner.
                            IconButton(onClick = actions.onScanQr) {
                                Icon(Icons.Filled.QrCodeScanner, contentDescription = "扫码")
                            }
                            IconButton(onClick = actions.onRefreshRooms) {
                                Icon(Icons.Filled.Refresh, contentDescription = "刷新会话")
                            }
                            IconButton(onClick = actions.onOpenSearch) {
                                Icon(Icons.Filled.Search, contentDescription = "搜索")
                            }
                        },
                    )
                    1 -> AppTopBar(
                        title = "通讯录",
                        subtitle = "同服务器成员 · ${state.friends.size} 人",
                        onBack = actions.onBackToServers,
                        actions = {
                            IconButton(onClick = actions.onScanQr) {
                                Icon(Icons.Filled.QrCodeScanner, contentDescription = "扫好友二维码")
                            }
                        },
                    )
                    2 -> AppTopBar(
                        title = "个人资料",
                        // 内部随机主键不再出现在标题栏：数字 ID 只在下面的资料卡里显示一次。
                        subtitle = state.serverName.ifBlank { "已登录" },
                        onBack = actions.onBackToServers,
                    )
                    else -> AppTopBar(
                        title = "设置",
                        subtitle = state.serverName,
                        onBack = actions.onBackToServers,
                    )
                }
            }
        },
        floatingActionButton = {
            // 二级页占着右栏时不画浮动按钮（它属于一级页的会话列表）。
            if (tab == 0 && !detailOpen) {
                // Telegram-style compose button: opens the quick-actions sheet.
                FloatingActionButton(
                    onClick = { quickActionsOpen = true },
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ) {
                    Icon(Icons.Filled.Add, contentDescription = "新建")
                }
            }
        },
        bottomBar = {
            // Compact（手机竖屏）才有底部导航条；Medium/Expanded 换成左侧
            // MainNavigationRail（由 MainActivity 的自适应外壳画），两者不会同时出现。
            if (widthClass == WidthClass.Compact) {
                // Unread total comes from the data layer; the row sum is a fallback so
                // the badge still shows in previews/tests that only provide rows.
                MainBottomBar(
                    selected = tab,
                    onSelect = actions.onTab,
                    unreadTotal = maxOf(state.unreadTotal, totalUnreadOf(state.rows)),
                )
            }
        },
    ) { padding ->
        CompositionLocalProvider(LocalSecondaryPage provides if (wide) secondary else null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                if (versionWarning != null) {
                    VersionWarningBanner(text = versionWarning, onDismiss = onDismissVersionWarning)
                }
                // 宽屏右栏里现在画哪一页：二级页栈顶（服务器状态 / 服务器管理 …），
                // 或者本 tab 的一级页。二级页**替换**右栏内容，而不是盖住整个窗口，
                // 所以左边的 rail / 会话列表都还在。
                val detail = if (detailOpen) secondary.current else null
                if (detail != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .weight(1f)
                            // 二级页自带 Scaffold + 顶栏，而外层 Scaffold 已经把状态栏 /
                            // 导航栏的内边距加进 [padding] 了。这里把它们标记成「已消费」，
                            // 否则页内 TopAppBar 会再顶出一整条状态栏高度的空白。
                            .consumeWindowInsets(padding),
                    ) {
                        detail()
                    }
                } else {
                    AnimatedContent(
                        targetState = tab,
                        transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
                        label = "tab",
                        modifier = Modifier
                            .fillMaxSize()
                            .weight(1f),
                    ) { current ->
                        when (current) {
                            0 -> HomeTab(
                                state = state,
                                actions = actions,
                                loadImage = loadImage,
                            )
                            1 -> ContactsTab(
                                state = state,
                                actions = actions,
                                loadImage = loadImage,
                            )
                            2 -> MeTab(
                                state = state,
                                actions = actions,
                                loadImage = loadImage,
                            )
                            else -> SettingsTab(
                                state = state,
                                actions = actions,
                            )
                        }
                    }
                }
            }
        }
    }

    if (quickActionsOpen) {
        QuickActionsSheet(
            onDismiss = { quickActionsOpen = false },
            onNewGroup = {
                quickActionsOpen = false
                actions.onCreateGroup()
            },
            onNewChannel = {
                quickActionsOpen = false
                actions.onNewChat()
            },
            onJoinGroup = {
                quickActionsOpen = false
                actions.onJoinGroup()
            },
            onFindFriend = {
                quickActionsOpen = false
                actions.onAddFriend()
            },
            // 「找好友」下面那一条：进通讯录挑人聊（#3）。
            onOpenContacts = {
                quickActionsOpen = false
                actions.onTab(1)
            },
        )
    }

    // 服务器关停 / 紧急公告的弹窗宿主**不在这里**：它现在挂在应用根
    // （`MainActivity.ChatApp` 的 Surface 里，见 `ServerLifecycleHost()`），
    // 这样用户在聊天页、设置页、通讯录里都能被弹出。挂在这一屏的副作用里时，
    // 只有「主页」被组合才弹——用户看到的「在主页不弹、点进通讯录才突然弹」。
}

/**
 * Telegram-style bottom sheet behind the compose button: new group / new
 * channel / join a group or channel / find a friend / open a 1:1 chat.
 *
 * 「进入私聊」不是「找好友」的替代：找好友是**发验证**，进私聊是**去通讯录挑一个
 * 已经是好友的人说话**（#3）。所以它跳到通讯录 tab，并关掉这张面板。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuickActionsSheet(
    onDismiss: () -> Unit,
    onNewGroup: () -> Unit,
    onNewChannel: () -> Unit,
    onJoinGroup: () -> Unit,
    onFindFriend: () -> Unit,
    onOpenContacts: () -> Unit = {},
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
        ) {
            Text(
                "新建",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            QuickActionRow(
                icon = Icons.Filled.Groups,
                title = "新建群聊",
                subtitle = "创建一个多人群聊",
                onClick = onNewGroup,
            )
            QuickActionRow(
                icon = Icons.Filled.Group,
                title = "新建频道",
                subtitle = "创建广播频道",
                onClick = onNewChannel,
            )
            QuickActionRow(
                icon = Icons.Filled.GroupAdd,
                title = "加入群聊 / 频道",
                subtitle = "输入邀请码，或按名称搜索",
                onClick = onJoinGroup,
            )
            QuickActionRow(
                icon = Icons.Filled.PersonAdd,
                title = "找好友",
                subtitle = "按昵称或数字 ID 发送好友验证",
                onClick = onFindFriend,
            )
            // 「找好友」下面是「进入私聊」：去通讯录挑一个已经是好友的人说话。
            QuickActionRow(
                icon = Icons.AutoMirrored.Filled.Chat,
                title = "进入私聊",
                subtitle = "打开通讯录，选一个好友开始聊天",
                onClick = onOpenContacts,
            )
        }
    }
}

@Composable
private fun QuickActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HomeTab(
    state: HomeUiState,
    actions: HomeActions,
    modifier: Modifier = Modifier,
    /** Expanded 双栏时选中的会话（左侧列表高亮这一行）；null = 不高亮。 */
    selectedRowId: String? = null,
    /** 宿主提供的图片加载器（头像 / 预览图）。 */
    loadImage: ImageLoader? = null,
) {
    // 全服公告频道固定在第一条：单独一行、不参与「最新在前」排序，也不挂
    // SwipeToArchive（不能滑动删除/归档，服务端同样不允许退出或删除这个房间）。
    val announcementRow = remember(state.rows) {
        state.rows.firstOrNull { it.announcement }
    }
    val visible = remember(state.rows, state.archivedIds) {
        sortHomeRows(state.rows.filter { it.id !in state.archivedIds && !it.announcement })
    }
    // 首屏进场：前 10 行错开 40ms 淡入 + 上滑 8dp；420ms 之后新建的行不再播，
    // 所以滚动回来不会重播（Motion.StaggerMaxItems 封顶，长列表不拖慢首屏）。
    var staggerFirstFrame by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        delay(420)
        staggerFirstFrame = false
    }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        // Inline connection bar (no toast): only visible while disconnected.
        if (!state.connected) {
            item(key = "connection-banner") {
                Surface(
                    onClick = actions.onRetryConnection,
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            Icons.Filled.WifiOff,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            "未连接，点击重试",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "重试",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
        announcementRow?.let { row ->
            item(key = "announcement-pinned") {
                HomeRowItem(
                    row = row,
                    muted = row.muted || row.id in state.mutedIds,
                    selected = row.id == selectedRowId,
                    loadImage = loadImage,
                    onClick = { actions.onOpenRow(row) },
                )
            }
        }
        if (state.otherAccounts.isNotEmpty()) {
            item(key = "other-accounts") {
                OtherAccountsRow(
                    accounts = state.otherAccounts,
                    onClick = actions.onOpenOtherAccounts,
                )
            }
        }
        if (state.archivedIds.isNotEmpty()) {
            item(key = "archive-entry") {
                ArchivedEntryRow(count = state.archivedIds.size, onClick = actions.onOpenArchive)
            }
        }
        itemsIndexed(visible, key = { _, row -> row.id }) { index, row ->
            SwipeToArchive(
                row = row,
                muted = row.muted || row.id in state.mutedIds,
                selected = row.id == selectedRowId,
                loadImage = loadImage,
                // 列表动效统一走 Motion token（出现淡入 / 移动 / 移除淡出）；
                // 首屏再叠一层逐项错开进场，系统关闭动画时两者都直接跳过。
                modifier = motionItemModifier().then(
                    if (staggerFirstFrame) Modifier.staggeredEnter(index) else Modifier,
                ),
                onArchive = { actions.onArchive(row) },
                onOpen = { actions.onOpenRow(row) },
            )
        }
        // 只有全服公告、没有任何普通会话时也不显示「还没有频道」。
        if (visible.isEmpty() && announcementRow == null) {
            if (state.roomsLoading) {
                item { SkeletonList(rows = 5) }
            } else if (state.roomsError != null) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            "加载会话失败：${state.roomsError}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        Button(onClick = actions.onRefreshRooms) { Text("重试") }
                    }
                }
            } else {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 48.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ChannelIcon(announcement = false)
                        Text("还没有频道，创建一个", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "频道和私聊都由这台服务器管理，创建后会出现在这里。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        Button(onClick = actions.onNewChat) { Text("新建频道或私聊") }
                    }
                }
            }
        }
    }
}

/**
 * One clearly-marked row in the chat list, like QQ's linked-account
 * conversation. Deliberately uses the tertiary container so it stands out
 * from normal chats instead of floating over them.
 */
@Composable
private fun OtherAccountsRow(accounts: List<OtherAccount>, onClick: () -> Unit) {
    val totalUnread = accounts.sumOf { it.unread }
    val firstUnread = accounts.firstOrNull { it.unread > 0 }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.tertiary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.AccountCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onTertiary,
                )
            }
            Column(Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("其他账号", style = MaterialTheme.typography.titleSmall)
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.tertiary,
                    ) {
                        Text(
                            "已登录 ${accounts.size} 个",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                Text(
                    if (totalUnread > 0 && firstUnread != null) {
                        "${firstUnread.serverName} · ${firstUnread.nickname} 有 ${firstUnread.unread} 条新消息"
                    } else {
                        "其他账号有新消息时会显示在这里"
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (totalUnread > 0) UnreadBadge(totalUnread)
            Icon(Icons.Filled.ChevronRight, contentDescription = null)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeToArchive(
    row: HomeRow,
    muted: Boolean = false,
    /** Expanded 双栏时这一行就是右侧正在看的会话。 */
    selected: Boolean = false,
    modifier: Modifier,
    loadImage: ImageLoader? = null,
    onArchive: () -> Unit,
    onOpen: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onArchive()
                true
            } else {
                false
            }
        },
    )
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        enableDismissFromEndToStart = true,
        modifier = modifier,
        backgroundContent = {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.secondaryContainer)
                    .padding(horizontal = 24.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.Archive,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "归档",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        },
        content = {
            HomeRowItem(
                row = row,
                muted = muted,
                selected = selected,
                loadImage = loadImage,
                onClick = onOpen,
            )
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeToUnarchive(
    row: HomeRow,
    modifier: Modifier,
    onUnarchive: () -> Unit,
    onOpen: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.StartToEnd) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onUnarchive()
                true
            } else {
                false
            }
        },
    )
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = true,
        enableDismissFromEndToStart = false,
        modifier = modifier,
        backgroundContent = {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.Archive,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "取消归档",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        },
        content = { HomeRowItem(row, onClick = onOpen) },
    )
}

@Composable
private fun HomeRowItem(
    row: HomeRow,
    muted: Boolean = false,
    /** Expanded 双栏时右侧正在看的会话：用 secondaryContainer 标出来。 */
    selected: Boolean = false,
    /** 宿主提供的图片加载器（私聊对方的头像）。 */
    loadImage: ImageLoader? = null,
    onClick: () -> Unit,
) {
    val hasUnread = row.unread > 0
    val isMuted = muted || row.muted
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (selected) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.background
                },
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (row.channel) {
            ChannelIcon(row.announcement, group = row.kind == "group")
        } else {
            // 私聊行：对方头像（远程 → 本地 → 首字母）。会话行只有对方昵称，
            // 没有对方 userId，所以按昵称查一次头像目录（好友目录里昵称是键）。
            DirectoryAvatar(
                nickname = row.title,
                initial = row.initial,
                color = row.color,
                size = 48.dp,
                corner = 16.dp,
                load = loadImage,
            )
        }
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = row.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (hasUnread) FontWeight.Bold else FontWeight.Normal,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                // 私密聊天：名字后面一个小锁（16dp）。列表里唯一能看出「这是私密聊天」
                // 的标记，不写任何文字说明。
                if (SecretChatHub.isSecretRoom(row.id)) {
                    Icon(
                        Icons.Filled.Lock,
                        contentDescription = "私密聊天",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (row.announcement) TagPill("公告")
                // DM rows show the other side's presence as a small dot.
                if (!row.channel && row.kind == "dm") {
                    PresenceDot(online = row.online)
                }
                if (isMuted) {
                    // Muted is still a real unread conversation: keep the badge
                    // but say clearly that notifications are off (WeChat logic).
                    Icon(
                        Icons.Filled.NotificationsOff,
                        contentDescription = "免打扰",
                        modifier = Modifier.size(13.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "免打扰",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                text = row.preview,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (hasUnread) FontWeight.SemiBold else FontWeight.Normal,
                color = if (hasUnread) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = row.time,
                style = MaterialTheme.typography.labelSmall,
                color = if (hasUnread) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            if (hasUnread) {
                Spacer(Modifier.height(4.dp))
                UnreadBadge(row.unread)
            }
            // Red dot = this conversation still holds messages the outbox could
            // not deliver (failed/permanent). Independent of the unread badge:
            // a failed send may exist with zero unread rows.
            val failed = OutboxAlerts.failedRooms[row.id] ?: 0
            if (failed > 0) {
                Spacer(Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.error)
                        .semantics { contentDescription = "$failed 条消息发送失败" },
                )
            }
        }
    }
}

@Composable
private fun ArchivedEntryRow(count: Int, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Archive, contentDescription = null)
        }
        Text("已归档", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Text(
            "$count",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Icon(Icons.Filled.ChevronRight, contentDescription = null)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ContactsTab(
    state: HomeUiState,
    actions: HomeActions,
    /** 宿主提供的图片加载器（好友头像）。 */
    loadImage: ImageLoader? = null,
) {
    // 二维码合并成一个入口（#5）：服务器码 + 我的码在同一个弹窗里左右并排。
    var qrOpen by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val personalLink = remember(state.serverAddress, state.nickname, state.userId) {
        if (state.serverAddress.isBlank() || state.nickname.isBlank()) {
            ""
        } else {
            val encodedServer = java.net.URLEncoder.encode(state.serverAddress, "UTF-8")
            val encodedName = java.net.URLEncoder.encode(state.nickname, "UTF-8")
            val encodedId = java.net.URLEncoder.encode(state.userId, "UTF-8")
            "chatui://user?server=$encodedServer&name=$encodedName&id=$encodedId"
        }
    }
    // A–Z 分组（#2）：昵称首字母分组；中文取拼音首字母（GBK 码表分段），
    // 认不出来的（表情、符号、其它文字）统一进「#」。空分组不产生 section。
    val sections = remember(state.friends) { contactSections(state.friends) }

    // ---- 好友搜索：昵称/备注本地过滤 + 纯数字按 ID 精确查（200ms 防抖）---------
    val searchContext = LocalContext.current
    val searchScope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    val debouncedQuery = rememberDebouncedValue(query)
    val trimmedQuery = debouncedQuery.trim()
    val searching = trimmedQuery.isNotEmpty()

    // 本地命中：昵称或备注包含关键词；搜索时不再受分组/截断影响。
    val localMatches = remember(state.friends, trimmedQuery) {
        if (trimmedQuery.isEmpty()) {
            emptyList()
        } else {
            state.friends.filter { friend ->
                friend.name.contains(trimmedQuery, ignoreCase = true) ||
                    friend.remark.contains(trimmedQuery, ignoreCase = true)
            }
        }
    }

    // 远程候选：纯数字走 /users/by-uid/:uid（精确，一条），
    // 其余是**列表**（服务器命中 + 通讯录里同名的好友）——昵称不唯一，不猜。
    var candidates by remember { mutableStateOf<List<UserHit>>(emptyList()) }
    var remoteBusy by remember { mutableStateOf(false) }
    LaunchedEffect(trimmedQuery) {
        candidates = emptyList()
        if (trimmedQuery.isEmpty()) {
            remoteBusy = false
            return@LaunchedEffect
        }
        remoteBusy = true
        val result = UserDirectory.search(searchContext, trimmedQuery)
        // 输入已经变了就不回填，避免快速输入时旧结果盖住新结果。
        if (trimmedQuery == query.trim()) candidates = result
        remoteBusy = false
    }

    // 「加好友」= 现有好友申请流程（POST /friend-requests）：有 uid 就按 uid 发。
    var addBusy by remember { mutableStateOf(false) }
    val sendFriendRequest: (UserHit) -> Unit = { hit ->
        if (!addBusy) {
            addBusy = true
            searchScope.launch {
                val failure = UserDirectory.addFriend(searchContext, hit)
                addBusy = false
                Toast.makeText(
                    searchContext,
                    failure ?: "好友申请已发送，等对方通过",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    // 进入通讯录就拉一次「群审核」的待处理数，入口上的徽标才是实时的（`GET /rooms/invites`）。
    // 用 rememberUpdatedState 拿最新的回调，不然冷启动那次会捕获到 session == null 的旧 lambda。
    val refreshInvites by rememberUpdatedState(actions.onRefreshRoomInvites)
    LaunchedEffect(Unit) { refreshInvites() }
    // 邀请只发生在群聊里（群聊右上角「邀请别人加入群聊」），通讯录这边只有「群审核」入口。
    val fixedItemsBeforeSections = CONTACTS_FIXED_ITEMS + 1

    // 分组标题在列表里的下标：前面固定几项（搜索框 / 新的朋友 / 群审核 / 黑名单 /
    // 加好友+二维码 / 「好友 · N」标题），之后每个分组占「1 个标题 + 组内人数」。
    // 照着这个算术滚，不用在 composition 里回写状态。
    val sectionHeaderIndex = remember(sections, fixedItemsBeforeSections) {
        val map = HashMap<String, Int>(sections.size * 2)
        var index = fixedItemsBeforeSections
        sections.forEach { section ->
            map[section.letter] = index
            index += 1 + section.friends.size
        }
        map
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(end = 26.dp, bottom = 96.dp),
        ) {
            item(key = "contacts-search") {
                ContactsSearchField(
                    query = query,
                    onQueryChange = { query = it },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            if (searching) {
                if (localMatches.isNotEmpty()) {
                    item(key = "contacts-search-local") { SectionLabel("好友 · ${localMatches.size}") }
                    items(localMatches, key = { "contacts-hit-${it.id}" }) { friend ->
                        FriendRow(
                            friend = friend,
                            deleted = friend.id in state.deletedFriendIds,
                            loadImage = loadImage,
                        ) { actions.onOpenFriend(friend) }
                    }
                }
                if (candidates.isNotEmpty()) {
                    item(key = "contacts-search-remote") { SectionLabel("账号 · ${candidates.size}") }
                    if (candidates.size > 1) {
                        // 同名的人不止一个：写清「昵称不唯一」，并把 ID 摆在每张卡上。
                        item(key = "contacts-search-multi") {
                            Text(
                                text = "昵称可以重复 · 核对 ID 后选一个",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                            )
                        }
                    }
                    items(candidates, key = { "contacts-candidate-${it.id}" }) { hit ->
                        val alreadyFriend = state.friends.any { it.id == hit.id || it.name == hit.nickname }
                        Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                            UserHitCard(
                                hit = hit,
                                busy = addBusy,
                                addEnabled = !alreadyFriend && !hit.deleted,
                                addLabel = when {
                                    alreadyFriend -> "已是好友"
                                    hit.deleted -> "已注销"
                                    else -> "加好友"
                                },
                                onAdd = { sendFriendRequest(hit) },
                                load = loadImage,
                            )
                        }
                    }
                }
                when {
                    remoteBusy -> item(key = "contacts-search-busy") {
                        Text(
                            text = "正在查找…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                    }
                    localMatches.isEmpty() && candidates.isEmpty() -> item(key = "contacts-search-empty") {
                        UserSearchEmptyHint()
                    }
                }
                return@LazyColumn
            }
            item(key = "new-friends") {
                // Friend requests: red badge shows the pending count.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = actions.onOpenFriendRequests)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.PersonAdd,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text("新的朋友", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (state.newFriendRequestCount > 0) {
                                "${state.newFriendRequestCount} 条好友申请待处理"
                            } else {
                                "好友申请 / 验证消息"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (state.newFriendRequestCount > 0) {
                        UnreadBadge(state.newFriendRequestCount)
                    }
                    Icon(Icons.Filled.ChevronRight, contentDescription = null)
                }
            }
            item(key = "group-review") {
                // 「群审核」紧跟在「新的朋友」下面（#9 用户要求）：别人邀请我进群、别人申请进我的群，
                // 都在这里集中同意 / 拒绝；邀请本身只在群聊里发。
                val pending = state.roomInvites.size
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = actions.onOpenGroupReview)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.secondaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.GroupAdd,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text("群审核", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (pending > 0) {
                                "$pending 条待处理 · 邀请入群 / 入群申请"
                            } else {
                                "别人邀请你进群、有人申请进你的群，都在这里处理"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (pending > 0) {
                        UnreadBadge(pending)
                    }
                    Icon(Icons.Filled.ChevronRight, contentDescription = null)
                }
            }
            item(key = "blocklist-entry") {
                // 黑名单排在「新的朋友」「群审核」之后（#4）：几块都是「账号关系」，放一起才找得到。
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = actions.onOpenBlocklist)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.Block,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text("黑名单", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "${state.blockedCount} 人 · 管理已拉黑的账号",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(Icons.Filled.ChevronRight, contentDescription = null)
                }
            }
            item(key = "contacts-actions") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(onClick = actions.onAddFriend, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("加好友")
                    }
                    OutlinedButton(
                        onClick = { qrOpen = true },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("二维码")
                    }
                }
            }
            item(key = "friends-label") { SectionLabel("好友 · ${state.friends.size}") }
            if (state.friends.isEmpty()) {
                item(key = "friends-empty") {
                    EmptyHint("还没有好友。点“加好友”，按昵称或数字 ID 发送验证，通过后对方会出现在这里。")
                }
            } else {
                sections.forEach { section ->
                    stickyHeader(key = "contacts-letter-${section.letter}") { LetterHeader(section.letter) }
                    items(section.friends, key = { "friend-${it.id}" }) { friend ->
                        FriendRow(
                            friend = friend,
                            deleted = friend.id in state.deletedFriendIds,
                            loadImage = loadImage,
                        ) { actions.onOpenFriend(friend) }
                    }
                }
            }
            item(key = "contacts-footer") {
                Text(
                    text = "点好友看资料；右上角扫码可加好友；右侧字母可跳转。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }

        // 右侧字母索引条：只在有多个分组且不在搜索态时出现。
        if (!searching && sections.size > 1) {
            LetterIndexBar(
                letters = sections.map { it.letter },
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 2.dp),
                onPick = { letter ->
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    sectionHeaderIndex[letter]?.let { index ->
                        scope.launch { listState.animateScrollToItem(index.coerceAtLeast(0)) }
                    }
                },
            )
        }
    }

    if (qrOpen) {
        // 一个入口，两张码（#5）：左边服务器码（对方扫码加这台服务器，登录后进入通讯录），
        // 右边我的码（加我）。点服务器码仍然可以走宿主那张放大邀请页。
        ScannedQrPairDialog(
            serverInviteLink = if (state.serverAddress.isBlank()) {
                ""
            } else {
                "chatui://join?server=" + Uri.encode(state.serverAddress)
            },
            personalLink = personalLink,
            serverName = state.serverName,
            nickname = state.nickname,
            onOpenServerInvite = {
                qrOpen = false
                actions.onOpenInvite()
            },
            onDismiss = { qrOpen = false },
        )
    }

}

/**
 * [ContactsTab] 列表里分组标题之前的固定项数（搜索框 / 新的朋友 / 群审核 / 黑名单 /
 * 加好友+二维码），之后才是「好友 · N」标题，见 `fixedItemsBeforeSections`。
 */
private const val CONTACTS_FIXED_ITEMS = 5

// ---------------------------------------------------------------------------
// 通讯录「群审核」：邀请发生在群里，处理发生在通讯录
// ---------------------------------------------------------------------------

/**
 * 「群审核」的一行：别人邀请我进群（invite）或有人申请进我的群（join_request）。
 *
 * 审核制（0.1.14）：邀请只是 pending，**同意之后我才进群**，拒绝就不进群；
 * 入群申请同理（同意后对方立刻进群）。两种处理完这一条都会从列表里消失。
 */
@Composable
private fun GroupInviteRow(
    invite: RoomInviteDto,
    busy: Boolean,
    onAccept: () -> Unit,
    onReject: () -> Unit,
) {
    val isRequest = invite.isJoinRequest
    val who = (if (isRequest) invite.userName else invite.inviterName).trim().ifBlank { "有人" }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (isRequest) Icons.Filled.Group else Icons.Filled.Groups,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = if (isRequest) {
                    "$who 申请加入「${invite.roomTitle}」"
                } else {
                    "$who 邀请你加入「${invite.roomTitle}」"
                },
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (isRequest) {
                    "同意后对方进群 · 拒绝则看不到群里的消息"
                } else {
                    "同意后才会进群 · 拒绝就不进群"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TextButton(onClick = onReject, enabled = !busy) { Text("拒绝") }
        Button(
            onClick = onAccept,
            enabled = !busy,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
        ) { Text("同意") }
    }
}

/**
 * 通讯录「群审核」页（微信/QQ 那种：**发邀请在群里，处理邀请在通讯录**）。
 *
 * 两个 Tab：
 * - 「收到的邀请」= 别人邀请我进群（`type=invite`）。审核制下我还**没进群**，
 *   点同意才进群，拒绝就不进群；
 * - 「入群申请」= 别人申请进我有权限管理的群（`type=join_request`），同意后对方进群。
 *
 * 处理成功由宿主重新拉一次 `GET /rooms/invites`，这一条自然从列表里消失——页面
 * 只负责渲染与回调，不自己维护「已处理」集合（免得跟服务端不同步）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupReviewScreen(
    invites: List<RoomInviteDto>,
    loading: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onAcceptInvite: (RoomInviteDto) -> Unit,
    onRejectInvite: (RoomInviteDto) -> Unit,
    onApproveRequest: (RoomInviteDto) -> Unit,
    onRejectRequest: (RoomInviteDto) -> Unit,
) {
    val received = remember(invites) { invites.filter { !it.isJoinRequest } }
    val requests = remember(invites) { invites.filter { it.isJoinRequest } }
    var tab by remember { mutableStateOf(0) }
    val rows = if (tab == 0) received else requests
    Scaffold(
        topBar = {
            AppTopBar(
                title = "群审核",
                subtitle = if (invites.isEmpty()) {
                    "没有待处理的邀请或申请"
                } else {
                    "待处理 ${invites.size} 条"
                },
                onBack = onBack,
                actions = {
                    IconButton(onClick = onRefresh, enabled = !loading) {
                        Icon(Icons.Filled.Refresh, contentDescription = "刷新")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            SecondaryTabRow(selectedTabIndex = tab) {
                Tab(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    text = { Text("收到的邀请（${received.size}）") },
                )
                Tab(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    text = { Text("入群申请（${requests.size}）") },
                )
            }
            if (loading && invites.isEmpty()) {
                LinearProgressishHint("正在加载…")
            } else if (rows.isEmpty()) {
                EmptyHint(
                    if (tab == 0) {
                        "还没有人邀请你进群。别人在群聊里点「邀请别人加入群聊」选中你之后，会出现在这里。"
                    } else {
                        "还没有人申请进你的群。开启「加入需要审批」的群，别人申请时会出现在这里。"
                    },
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    items(rows, key = { "review-${it.id}" }) { invite ->
                        GroupInviteRow(
                            invite = invite,
                            busy = loading,
                            onAccept = {
                                if (invite.isJoinRequest) {
                                    onApproveRequest(invite)
                                } else {
                                    onAcceptInvite(invite)
                                }
                            },
                            onReject = {
                                if (invite.isJoinRequest) {
                                    onRejectRequest(invite)
                                } else {
                                    onRejectInvite(invite)
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

/** 极简的「加载中」占位（不引进度条组件，避免和列表高度打架）。 */
@Composable
private fun LinearProgressishHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
    )
}

/** 一个 A–Z 分组：字母 + 组内好友（组内按拼音/字母序）。 */
private data class ContactSection(val letter: String, val friends: List<Friend>)

/**
 * 把好友按首字母分组（#2 通讯录 A–Z）。
 *
 * - 拉丁字母 → 大写首字母（A–Z）；
 * - 中文 → 拼音首字母，用 GBK 码表分段算（GBK 编码按拼音排序，不需要第三方拼音库）；
 * - 数字 / 其它文字 / 表情 → 「#」；
 * - 组内用 [Collator] 排（中文按拼音、英文按字母，和系统语言无关地稳定）；
 * - 字母顺序 A→Z，`#` 放最后；**空分组不会出现**（groupBy 天然只产出有内容的分组）。
 */
private fun contactSections(friends: List<Friend>): List<ContactSection> {
    if (friends.isEmpty()) return emptyList()
    val collator = Collator.getInstance(Locale.CHINA).apply { strength = Collator.PRIMARY }
    val comparator = Comparator<Friend> { left, right ->
        val byName = collator.compare(left.name, right.name)
        if (byName != 0) byName else left.name.compareTo(right.name)
    }
    val letters = friends.mapTo(LinkedHashSet()) { initialLetterOf(it.name) }
        .sortedWith(
            compareBy<String> { it == CONTACTS_OTHER_LETTER }.thenBy { it },
        )
    return letters.map { letter ->
        ContactSection(
            letter = letter,
            friends = friends.filter { initialLetterOf(it.name) == letter }.sortedWith(comparator),
        )
    }
}

/** 「#」分组：认不出首字母的都归这里，永远排在最后。 */
private const val CONTACTS_OTHER_LETTER = "#"

/** 昵称的首个分组字母：A–Z 大写、中文取拼音首字母、其余归「#」。 */
private fun initialLetterOf(name: String): String {
    val first = name.trim().firstOrNull() ?: return CONTACTS_OTHER_LETTER
    if (first in 'a'..'z') return first.uppercaseChar().toString()
    if (first in 'A'..'Z') return first.toString()
    val code = first.code
    if (code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF) {
        return pinyinInitialOf(first) ?: CONTACTS_OTHER_LETTER
    }
    return CONTACTS_OTHER_LETTER
}

/**
 * 汉字的拼音首字母（GB2312/GBK 一级汉字按拼音排列，用码位分段即可）。
 *
 * 表里的区间是 GBK 双字节码拼成的整数（0xB0A1 = 45217 = 「啊」）。认不出（生僻字、
 * 二级汉字落在表外）就返回 null，交给「#」兜底 —— 宁可归到「#」，也不猜错字母。
 */
private fun pinyinInitialOf(char: Char): String? {
    val charset = gbkCharset ?: return null
    val bytes = runCatching { char.toString().toByteArray(charset) }.getOrNull() ?: return null
    if (bytes.size != 2) return null
    val code = ((bytes[0].toInt() and 0xFF) shl 8) or (bytes[1].toInt() and 0xFF)
    for (index in PINYIN_UPPER_BOUNDS.indices) {
        if (code <= PINYIN_UPPER_BOUNDS[index]) {
            return if (code >= PINYIN_LOWER_BOUNDS[index]) {
                PINYIN_INITIALS[index].toString()
            } else {
                null
            }
        }
    }
    return null
}

/** GBK 编码表；拿不到（极端裁剪的运行时）就全部落到「#」。 */
private val gbkCharset: Charset? = runCatching { Charset.forName("GBK") }.getOrNull()

// 拼音首字母与 GBK 码位的对应（没有 I / U / V）。
private const val PINYIN_INITIALS = "ABCDEFGHJKLMNOPQRSTWXYZ"
private val PINYIN_LOWER_BOUNDS = intArrayOf(
    45217, 45253, 45761, 46318, 46826, 47010, 47297, 47614, 48119, 49062, 49324,
    49896, 50371, 50614, 50622, 50906, 51387, 51446, 52218, 52698, 52980, 53689, 54481,
)
private val PINYIN_UPPER_BOUNDS = intArrayOf(
    45252, 45760, 46317, 46825, 47009, 47296, 47613, 48118, 49061, 49323, 49895,
    50370, 50613, 50621, 50905, 51386, 51445, 52217, 52697, 52979, 53640, 54480, 55289,
)

/**
 * 右侧 A–Z 索引条：每个字母一行，点一下跳到那个分组。
 *
 * 27 行在 360dp 宽、600dp 高的手机上也放得下（10sp、行内 1dp 间距）。字母多的
 * 时候用 [heightIn] 收一下，不让它顶出屏幕。
 */
@Composable
private fun LetterIndexBar(
    letters: List<String>,
    modifier: Modifier = Modifier,
    onPick: (String) -> Unit,
) {
    Surface(
        modifier = modifier.heightIn(max = 520.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.9f),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 3.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            letters.forEach { letter ->
                Text(
                    text = letter,
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onPick(letter) }
                        .padding(horizontal = 3.dp, vertical = 1.dp),
                )
            }
        }
    }
}

/**
 * 服务器二维码 + 我的二维码，一个弹窗左右并排（#5）。
 *
 * 左边是服务器邀请码（对方扫了加服务器，登录后进通讯录），右边是个人码（加我）。
 * 两张码下面各有一行说明和「复制链接」，不看图标也知道哪张是哪个。
 */
@Composable
private fun ScannedQrPairDialog(
    serverInviteLink: String,
    personalLink: String,
    serverName: String,
    nickname: String,
    onOpenServerInvite: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("二维码") },
        text = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                QrPairColumn(
                    title = "服务器二维码",
                    caption = "通讯录页面 · 扫码添加这台服务器",
                    detail = serverName,
                    content = serverInviteLink,
                    contentDescription = "服务器二维码，点击放大",
                    onTapQr = onOpenServerInvite,
                    onCopy = {
                        clipboard.setText(AnnotatedString(serverInviteLink))
                        Toast.makeText(context, "服务器链接已复制", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.weight(1f),
                )
                QrPairColumn(
                    title = "我的二维码",
                    caption = "加我 · 扫码后可直接发好友申请",
                    detail = nickname,
                    content = personalLink,
                    contentDescription = "我的二维码，可扫码加好友",
                    onTapQr = null,
                    onCopy = {
                        clipboard.setText(AnnotatedString(personalLink))
                        Toast.makeText(context, "我的链接已复制", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}

@Composable
private fun QrPairColumn(
    title: String,
    caption: String,
    detail: String,
    content: String,
    contentDescription: String,
    onTapQr: (() -> Unit)?,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title, style = MaterialTheme.typography.labelLarge)
        if (content.isBlank()) {
            Box(
                modifier = Modifier
                    .size(120.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "登录后生成",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            val qr: @Composable () -> Unit = {
                QrImage(
                    content = content,
                    size = 640,
                    contentDescription = contentDescription,
                    modifier = Modifier.size(120.dp),
                )
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color.White,
                modifier = Modifier.padding(3.dp),
            ) {
                if (onTapQr != null) {
                    Box(Modifier.clickable(onClick = onTapQr)) { qr() }
                } else {
                    qr()
                }
            }
        }
        Text(
            text = detail.ifBlank { caption },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Text(
            text = caption,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        TextButton(onClick = onCopy, enabled = content.isNotBlank()) { Text("复制链接") }
    }
}

@Composable
private fun LetterHeader(letter: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = letter,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun InviteCard(
    serverAddress: String,
    onOpenInvite: () -> Unit,
    onCopyLink: (String) -> Unit,
) {
    val inviteLink = remember(serverAddress) {
        if (serverAddress.isBlank()) "" else "chatui://join?server=" + Uri.encode(serverAddress)
    }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (inviteLink.isNotBlank()) {
                Surface(
                    onClick = onOpenInvite,
                    shape = RoundedCornerShape(12.dp),
                    color = Color.White,
                    modifier = Modifier.padding(6.dp),
                ) {
                    QrImage(
                        content = inviteLink,
                        size = 512,
                        contentDescription = "服务器二维码，点击放大",
                        modifier = Modifier.size(84.dp),
                    )
                }
            } else {
                Avatar("+", MaterialTheme.colorScheme.surfaceContainerHigh, size = 84.dp, corner = 12.dp)
            }
            Column(Modifier.weight(1f)) {
                Text("邀请加入服务器", style = MaterialTheme.typography.titleSmall)
                Text(
                    if (inviteLink.isNotBlank()) {
                        "点二维码放大；对方扫码添加这台服务器。"
                    } else {
                        "添加并登录服务器后，这里会生成这台服务器的邀请二维码。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = { if (inviteLink.isNotBlank()) onCopyLink(inviteLink) },
                    enabled = inviteLink.isNotBlank(),
                    modifier = Modifier.padding(top = 4.dp),
                ) {
                    Icon(
                        Icons.Filled.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("复制服务器链接")
                }
            }
        }
    }
}

@Composable
private fun FriendRow(
    friend: Friend,
    deleted: Boolean = false,
    loadImage: ImageLoader? = null,
    onClick: () -> Unit,
) {
    val grey = InactiveAccountGrey
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (deleted) Modifier else Modifier.clickable(onClick = onClick))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 头像：服务器头像（`GET /friends` 带回的 avatarId/avatarUrl）→ 本地 → 首字母。
        DirectoryAvatar(
            userId = friend.id,
            nickname = friend.name,
            initial = friend.initial,
            color = if (deleted) grey else friend.color,
            size = 44.dp,
            corner = 14.dp,
            load = loadImage,
        )
        Column(Modifier.weight(1f)) {
            Text(
                friend.remark.ifBlank { friend.name },
                style = MaterialTheme.typography.titleSmall,
                color = if (deleted) grey else Color.Unspecified,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (deleted) {
                    "账户已注销 · 无法发消息"
                } else if (friend.remark.isNotBlank() && friend.remark != friend.name) {
                    "昵称：${friend.name} · ${friend.status}"
                } else {
                    friend.status
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (deleted) grey else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!deleted) {
            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = "发消息",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchiveScreen(
    rows: List<HomeRow>,
    onBack: () -> Unit,
    onOpen: (HomeRow) -> Unit,
    onUnarchive: (HomeRow) -> Unit,
) {
    Scaffold(
        topBar = { AppTopBar("已归档", "左滑归档 · 右滑取消归档", onBack = onBack) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(vertical = 8.dp),
        ) {
            if (rows.isEmpty()) {
                item { EmptyHint("还没有归档的聊天。在主页按住聊天往左滑即可归档。") }
            }
            items(rows, key = { it.id }) { row ->
                SwipeToUnarchive(
                    row = row,
                    modifier = motionItemModifier(),
                    onUnarchive = { onUnarchive(row) },
                    onOpen = { onOpen(row) },
                )
            }
        }
    }
}

/** Sum of the per-conversation unread counters (muted chats still count). */
internal fun totalUnreadOf(rows: List<HomeRow>): Int = rows.sumOf { it.unread }

/**
 * Unread conversations first, then by recency. The data layer provides a
 * sortable `lastMessageAtMillis`; the display-time string is parsed as a
 * fallback so screenshots/previews without timestamps keep a stable order.
 */
internal fun sortHomeRows(rows: List<HomeRow>): List<HomeRow> {
    if (rows.size <= 1) return rows
    return rows.withIndex()
        .sortedWith(
            compareByDescending<IndexedValue<HomeRow>> { it.value.unread > 0 }
                .thenByDescending { rowSortKey(it.value) }
                .thenBy { it.index },
        )
        .map { it.value }
}

/** Recency key used by [sortHomeRows] (higher = newer). */
internal fun rowSortKey(row: HomeRow): Long =
    row.lastMessageAtMillis.takeIf { it > 0 } ?: rowRecencyRank(row.time)

private val TODAY_TIME = Regex("^\\d{1,2}:\\d{2}$")

private val DAY_TIME = Regex("^\\d{1,2}-\\d{2} \\d{1,2}:\\d{2}$")

/**
 * Maps a formatted `HH:mm` (today) or `MM-dd HH:mm` (older) label onto a
 * comparable number. Unknown labels (e.g. "昨天") fall back to 0 and keep their
 * original relative order through the stable sort.
 */
internal fun rowRecencyRank(label: String): Long {
    val text = label.trim()
    if (TODAY_TIME.matches(text)) {
        val (hour, minute) = text.split(':').map { it.toIntOrNull() ?: 0 }
        return TODAY_BASE + hour * 60L + minute
    }
    if (DAY_TIME.matches(text)) {
        val parts = text.split(' ', '-')
        val month = parts.getOrNull(0)?.toIntOrNull() ?: 0
        val day = parts.getOrNull(1)?.toIntOrNull() ?: 0
        val timeParts = (parts.getOrNull(2) ?: "").split(':')
        val hour = timeParts.getOrNull(0)?.toIntOrNull() ?: 0
        val minute = timeParts.getOrNull(1)?.toIntOrNull() ?: 0
        return (month * 100L + day) * 10_000L + hour * 60L + minute
    }
    return 0L
}

/** Today labels always beat older date labels in [rowRecencyRank]. */
private const val TODAY_BASE = 1_000_000_000L

/**
 * Dismissible, non-blocking compatibility banner shown above the tabs when the
 * server or the client version is too old for a feature. The host computes the
 * message (server version / min client version checks).
 */
@Composable
private fun VersionWarningBanner(text: String, onDismiss: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                Icons.Filled.Warning,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = "关闭版本提示",
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
