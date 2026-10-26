package com.aegis.chat.ui

import android.net.Uri
import android.os.Build
import android.widget.Toast
import com.aegis.chat.net.ApiClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Laptop
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Reply
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.aegis.chat.R
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aegis.chat.AppInfo
import com.aegis.chat.data.DeviceItem
import com.aegis.chat.data.Friend
import com.aegis.chat.data.HomeRow
import com.aegis.chat.data.Message
import com.aegis.chat.data.MessageStatus
import com.aegis.chat.data.OtherAccount
import com.aegis.chat.data.Post
import com.aegis.chat.data.ServerEntry
import com.aegis.chat.net.AdminSettings
import com.aegis.chat.net.RoomMember
import com.aegis.chat.net.ServerInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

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
    val themeLabel: String = ThemeAccent.Teal.label,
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
    /** Shows the E2EE explanation dialog from the settings tab. */
    val onOpenE2eeInfo: () -> Unit = {},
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
)

// ---------------------------------------------------------------------------
// Server / auth screens.
// ---------------------------------------------------------------------------

/** The public server shipped with the app: HTTPS with a pinned self-signed cert. */
val OFFICIAL_SERVER_BASE_URL: String = com.aegis.chat.net.TlsPinning.OFFICIAL_BASE_URL
const val OFFICIAL_SERVER_LABEL = "官方服务器 · 广州"
const val OFFICIAL_SERVER_WARNING = "HTTPS · 内置证书锁定（自签证书）"

/**
 * One-tap shortcut for the public server: it only *prefills* the add-server
 * flow, which still validates the address with a real `GET /server/info`.
 */
@Composable
fun OfficialServerCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    avatar: androidx.compose.ui.graphics.ImageBitmap? = null,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ImageOrInitialAvatar(
                image = avatar,
                text = "官",
                color = MaterialTheme.colorScheme.primary,
                size = 48.dp,
                corner = 16.dp,
            )
            Column(Modifier.weight(1f)) {
                Text(OFFICIAL_SERVER_LABEL, style = MaterialTheme.typography.titleMedium)
                Text(
                    OFFICIAL_SERVER_BASE_URL,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    OFFICIAL_SERVER_WARNING,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            Icon(Icons.Filled.ChevronRight, contentDescription = null)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServersScreen(
    servers: List<ServerEntry>,
    onAdd: () -> Unit,
    onOpen: (ServerEntry) -> Unit,
    onSwitchAccount: (ServerEntry) -> Unit,
    onLeaveServer: (ServerEntry) -> Unit,
    onInvite: (ServerEntry) -> Unit,
    onServerSettings: (ServerEntry) -> Unit,
    onAddOfficial: () -> Unit = {},
    // Kept for source compatibility; adding a server is the only scan entry now.
    onScan: () -> Unit = {},
    /** Resolved server avatars (from `/uploads/:avatarId`); empty = initials. */
    serverAvatars: Map<String, androidx.compose.ui.graphics.ImageBitmap> = emptyMap(),
    /** Official server avatar when known. */
    officialAvatar: androidx.compose.ui.graphics.ImageBitmap? = null,
) {
    var serverSearch by remember { mutableStateOf(false) }
    var serverQuery by remember { mutableStateOf("") }
    // Real reachability + RTT probe for each saved server, refreshed every 1 s.
    var health by remember { mutableStateOf<Map<String, ServerHealth>>(emptyMap()) }
    var checking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    suspend fun probeAll() {
        if (servers.isEmpty()) return
        // Skip while a previous round is still running (no overlapping pings).
        if (checking) return
        checking = true
        try {
            val previous = health
            val next = coroutineScope {
                servers.map { server ->
                    async { server.address to probeServerHealth(server.address) }
                }.awaitAll()
            }.toMap()
            // Failed probes keep the previous value (no flicker, no toast).
            health = next.mapValues { (address, probed) ->
                val old = previous[address]
                if (!probed.online && old != null && old.online) old else probed
            }
        } finally {
            checking = false
        }
    }

    LaunchedEffect(servers.map { it.address }) {
        if (isRobolectricRuntime()) return@LaunchedEffect
        while (true) {
            probeAll()
            delay(SERVER_HEALTH_REFRESH_MS)
        }
    }

    val refreshNow: () -> Unit = {
        scope.launch { probeAll() }
    }

    Scaffold(
        topBar = {
            AppTopBar(
                title = "聊天",
                subtitle = "自托管 · 匿名",
                actions = {
                    IconButton(onClick = refreshNow, enabled = !checking) {
                        if (checking) {
                            Md3LoadingIndicator(size = 18.dp)
                        } else {
                            Icon(Icons.Filled.Refresh, contentDescription = "刷新服务器")
                        }
                    }
                    IconButton(onClick = { serverSearch = true }) {
                        Icon(Icons.Filled.Search, contentDescription = "搜索服务器")
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onAdd,
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text("添加服务器") },
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "official") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OfficialServerCard(onClick = onAddOfficial, avatar = officialAvatar)
                    Text(
                        "点一下自动填好地址并请求 /server/info 校验，然后注册或登录；也可以手动输入其它地址。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (servers.isEmpty()) {
                // First launch: nothing is stored yet, so there is no demo content.
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 96.dp, start = 16.dp, end = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Avatar("+", MaterialTheme.colorScheme.primary, size = 72.dp, corner = 24.dp)
                        Spacer(Modifier.height(20.dp))
                        Text("还没有服务器，添加一个", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "向服务器管理员要地址，例如 192.168.1.10:8080。\n添加后用自己的昵称注册或登录。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        Spacer(Modifier.height(24.dp))
                        Button(
                            onClick = onAdd,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp),
                        ) { Text("添加服务器") }
                    }
                }
            } else {
                item {
                    InfoCard(
                        icon = Icons.Filled.Wifi,
                        title = "已添加 ${servers.size} 个服务器",
                        text = "每个服务器各自保存账号和登录令牌；点服务器进入，长按菜单里可以切换账号或退出服务器。",
                    )
                }
                item { SectionLabel("我的服务器 · ${servers.size}") }
                items(servers, key = { it.id }) { server ->
                    ServerRow(
                        server = server,
                        health = health[server.address],
                        avatar = serverAvatars[server.id],
                        onOpen = { onOpen(server) },
                        onSwitchAccount = { onSwitchAccount(server) },
                        onLeaveServer = { onLeaveServer(server) },
                        onInvite = { onInvite(server) },
                        onServerSettings = { onServerSettings(server) },
                    )
                }
                item {
                    Text(
                        text = "同一个服务器可以有多个账号；换账号、退出服务器都在右上角菜单里。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
    }

    if (serverSearch) {
        val hits = servers.filter {
            serverQuery.isBlank() ||
                it.name.contains(serverQuery, true) ||
                it.address.contains(serverQuery, true)
        }
        AlertDialog(
            onDismissRequest = { serverSearch = false },
            title = { Text("搜索服务器") },
            text = {
                Column {
                    OutlinedTextField(
                        value = serverQuery,
                        onValueChange = { serverQuery = it },
                        placeholder = { Text("服务器名称或地址") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    hits.forEach { server ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    serverSearch = false
                                    serverQuery = ""
                                    onOpen(server)
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Avatar(server.initial, server.avatarColor, size = 36.dp, corner = 12.dp)
                            Column {
                                Text(server.name, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    server.address,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    if (hits.isEmpty()) {
                        Text(
                            "没有匹配的服务器",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { serverSearch = false }) { Text("关闭") } },
        )
    }
}

@Composable
private fun ServerRow(
    server: ServerEntry,
    health: ServerHealth? = null,
    avatar: androidx.compose.ui.graphics.ImageBitmap? = null,
    onOpen: () -> Unit,
    onSwitchAccount: () -> Unit,
    onLeaveServer: () -> Unit,
    onInvite: () -> Unit,
    onServerSettings: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val account = server.accounts.firstOrNull { it.id == server.activeAccountId }
    val online = health?.online ?: server.online
    val latency = health?.latencyMs ?: -1L
    Surface(
        onClick = onOpen,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ImageOrInitialAvatar(
                image = avatar,
                text = server.initial,
                color = server.avatarColor,
                size = 48.dp,
                corner = 16.dp,
            )
            Column(Modifier.weight(1f)) {
                Text(server.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    "${account?.nickname ?: "未登录"} · ${server.address}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (server.unread > 0) UnreadBadge(server.unread)
            Column(horizontalAlignment = Alignment.End) {
                StatusDot(online)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = when {
                        health == null -> if (server.online) "已登录" else "离线"
                        !online -> "离线"
                        latency >= 0 && latency < 10_000 -> "$latency ms"
                        else -> "在线"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "服务器菜单")
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("切换账号") },
                        onClick = {
                            menu = false
                            onSwitchAccount()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("退出服务器") },
                        onClick = {
                            menu = false
                            onLeaveServer()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("邀请二维码") },
                        onClick = {
                            menu = false
                            onInvite()
                        },
                    )
                    if (server.owner) {
                        DropdownMenuItem(
                            text = { Text("服务器设置") },
                            onClick = {
                                menu = false
                                onServerSettings()
                            },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddServerScreen(
    onBack: () -> Unit,
    onConnect: () -> Unit,
    onScan: () -> Unit,
    host: String = "",
    onHostChange: (String) -> Unit = {},
    busy: Boolean = false,
    error: String? = null,
    onOfficial: () -> Unit = {},
) {
    Scaffold(topBar = { AppTopBar("添加服务器", onBack = onBack) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("官方服务器", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            OfficialServerCard(onClick = onOfficial)
            Text(
                "点卡片会自动填入下面的地址并校验；也可以手动输入自己或朋友搭的服务器。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = onScan, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("扫码添加（拍照 / 相册）")
            }
            HorizontalDivider()
            OutlinedTextField(
                value = host,
                onValueChange = onHostChange,
                label = { Text("服务器地址") },
                placeholder = { Text("192.168.1.10:8080") },
                supportingText = {
                    Text("只填域名或 IP 也可以：默认 http:// 和 8080 端口；HTTPS 请写 https://域名")
                },
                isError = error != null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go,
                ),
                keyboardActions = KeyboardActions(onGo = { if (!busy) onConnect() }),
                modifier = Modifier.fillMaxWidth(),
            )
            if (error != null) {
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Button(
                onClick = onConnect,
                enabled = !busy && host.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
            ) {
                if (busy) {
                    Md3LoadingIndicator(
                        size = 18.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                        trackColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.25f),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("正在连接服务器…")
                } else {
                    Text("连接")
                }
            }
            InfoCard(
                icon = Icons.Filled.Wifi,
                title = "地址由服务器管理员提供",
                text = "客户端会先请求服务器的 /server/info 确认真实服务器名称，再让你注册或登录。明文 HTTP 只在可信网络里使用；公网部署请配置 HTTPS。",
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VerifyServerScreen(
    onBack: () -> Unit,
    onTrust: () -> Unit,
    info: ServerInfo? = null,
    baseUrl: String = "",
) {
    val plainHttp = baseUrl.startsWith("http://")
    val serverName = info?.name?.takeIf { it.isNotBlank() } ?: "尚未获取服务器信息"

    Scaffold(topBar = { AppTopBar("服务器信息", onBack = onBack) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Avatar(
                    text = if (info != null) serverName.take(1) else "?",
                    color = MaterialTheme.colorScheme.primary,
                    size = 56.dp,
                    corner = 20.dp,
                )
                Column {
                    Text(serverName, style = MaterialTheme.typography.titleLarge)
                    Text(
                        baseUrl.ifBlank { "未填写服务器地址" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (info != null) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text("服务器详情", style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.height(8.dp))
                        ServerInfoLine("版本", info.version ?: "未知")
                        ServerInfoLine(
                            "消息保留",
                            if (info.retentionDays == 0) "永久保留" else "${info.retentionDays} 天",
                        )
                        ServerInfoLine("注册方式", registrationLabel(info.registration))
                    }
                }
            }
            if (info == null) {
                InfoCard(
                    icon = Icons.Filled.Info,
                    title = "尚未获取服务器信息",
                    text = "请返回上一步重新连接服务器地址。",
                )
            } else if (plainHttp) {
                InfoCard(
                    icon = Icons.Filled.Warning,
                    title = "当前为明文 HTTP 连接",
                    text = "地址以 http:// 开头：消息和密码在网络上是明文传输，同一网络里的人可能看到。" +
                        "生产环境请让管理员启用 HTTPS。",
                    container = MaterialTheme.colorScheme.errorContainer,
                    content = MaterialTheme.colorScheme.onErrorContainer,
                )
            } else {
                InfoCard(
                    icon = Icons.Filled.Lock,
                    title = "已启用 HTTPS",
                    text = "与服务器的连接是加密的。",
                )
            }
            InfoCard(
                icon = Icons.Filled.Info,
                title = "客户端无法校验证书指纹",
                text = "这个版本的服务器没有证书指纹 / 公钥校验接口，请确认地址来自你信任的管理员，" +
                    "再输入账号密码。",
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onBack, modifier = Modifier.weight(1f)) { Text("取消") }
                Button(onClick = onTrust, enabled = info != null, modifier = Modifier.weight(1f)) {
                    Text("继续注册 / 登录")
                }
            }
        }
    }
}

@Composable
private fun ServerInfoLine(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(text = value, style = MaterialTheme.typography.bodySmall)
    }
}

private fun registrationLabel(registration: String?): String = when (registration) {
    "open" -> "开放注册"
    "invite" -> "仅限邀请"
    "closed" -> "已关闭注册"
    else -> "未知"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuthScreen(
    onBack: () -> Unit,
    onDone: () -> Unit,
    savedNickname: String = "",
    serverName: String = "",
    busy: Boolean = false,
    error: String? = null,
    registration: String = "",
    onAuthenticate: ((nickname: String, password: String, register: Boolean, inviteCode: String?) -> Unit)? = null,
) {
    var register by remember { mutableStateOf(false) }
    var nickname by remember(savedNickname) { mutableStateOf(savedNickname) }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var inviteCode by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }
    val shownError = error ?: localError
    val registrationClosed = registration == "closed"
    val inviteOnly = registration == "invite"

    Scaffold(topBar = { AppTopBar(if (register) "注册" else "登录", onBack = onBack) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(
                        if (serverName.isNotBlank()) "登录到：$serverName" else "登录到自托管服务器",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            TabRow(selectedTabIndex = if (register) 1 else 0) {
                Tab(selected = !register, onClick = { register = false }, text = { Text("登录") })
                Tab(
                    selected = register,
                    onClick = { register = true },
                    enabled = !registrationClosed,
                    text = { Text("注册") },
                )
            }
            if (registrationClosed) {
                Text(
                    "服务器已关闭注册，只能用已有账号登录。需要新账号请联系服务器管理员。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            } else if (inviteOnly) {
                Text(
                    "服务器仅限邀请注册：注册时需要填写管理员给你的邀请码。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedTextField(
                value = nickname,
                onValueChange = { nickname = it },
                label = { Text("昵称") },
                supportingText = if (register) ({ Text("昵称在本服务器内唯一，不区分大小写") }) else null,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("密码") },
                singleLine = true,
                visualTransformation = if (showPassword) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                supportingText = {
                    Text(if (register) "密码至少 6 位" else "客户端只保存登录令牌，不保存密码")
                },
                trailingIcon = {
                    IconButton(onClick = { showPassword = !showPassword }) {
                        Icon(
                            if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = if (showPassword) "隐藏密码" else "显示密码",
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            if (register) {
                OutlinedTextField(
                    value = confirm,
                    onValueChange = { confirm = it },
                    label = { Text("确认密码") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (inviteOnly) {
                    OutlinedTextField(
                        value = inviteCode,
                        onValueChange = { inviteCode = it },
                        label = { Text("邀请码") },
                        supportingText = { Text("由服务器管理员提供") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (shownError != null) {
                Text(
                    text = shownError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Button(
                onClick = {
                    val checkedNickname = nickname.trim()
                    val validation = when {
                        checkedNickname.isBlank() -> "请输入昵称"
                        register && password.length < 6 -> "密码至少 6 位"
                        register && password != confirm -> "两次输入的密码不一致"
                        register && inviteOnly && inviteCode.isBlank() -> "这台服务器仅限邀请注册，请填写邀请码"
                        else -> null
                    }
                    localError = validation
                    if (validation == null) {
                        if (onAuthenticate != null) {
                            onAuthenticate(
                                checkedNickname,
                                password,
                                register,
                                inviteCode.trim().takeIf { it.isNotBlank() },
                            )
                        } else {
                            onDone()
                        }
                    }
                },
                enabled = !busy && nickname.isNotBlank() && password.isNotEmpty(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
            ) {
                if (busy) {
                    Md3LoadingIndicator(
                        size = 18.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                        trackColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.25f),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(if (register) "正在注册…" else "正在登录…")
                } else {
                    Text(if (register) "创建账号" else "登录")
                }
            }
            InfoCard(
                icon = Icons.Filled.Person,
                title = "不需要手机号或邮箱",
                text = "账号由这台服务器管理，密码会以哈希形式存储在服务器上；本机只保存登录令牌。",
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecoveryScreen(
    onBack: () -> Unit,
    onDone: () -> Unit,
    doneLabel: String = "完成，进入服务器",
) {
    Scaffold(topBar = { AppTopBar("找回账号", onBack = onBack) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            InfoCard(
                icon = Icons.Filled.Key,
                title = "这台服务器没有恢复码",
                text = "服务器只提供「昵称 + 密码」登录，没有恢复码或找回密码接口。" +
                    "忘记密码时请联系服务器管理员在本机删除账号后重新注册。",
                container = MaterialTheme.colorScheme.errorContainer,
                content = MaterialTheme.colorScheme.onErrorContainer,
            )
            InfoCard(
                icon = Icons.Filled.Lock,
                title = "登录状态保存在本机",
                text = "登录令牌保存在这台设备上。退出登录或换设备后，需要重新输入密码登录。",
            )
            Button(
                onClick = onDone,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
            ) { Text(doneLabel) }
        }
    }
}

// ---------------------------------------------------------------------------
// Main shell with four tabs.
// ---------------------------------------------------------------------------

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
    Scaffold(
        topBar = {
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
                    subtitle = if (state.userId.isNotBlank()) "匿名 · ${state.userId}" else "已登录",
                    onBack = actions.onBackToServers,
                )
                else -> AppTopBar(
                    title = "设置",
                    subtitle = state.serverName,
                    onBack = actions.onBackToServers,
                )
            }
        },
        floatingActionButton = {
            if (tab == 0) {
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
            // Unread total comes from the data layer; the row sum is a fallback so
            // the badge still shows in previews/tests that only provide rows.
            MainBottomBar(
                selected = tab,
                onSelect = actions.onTab,
                unreadTotal = maxOf(state.unreadTotal, totalUnreadOf(state.rows)),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (versionWarning != null) {
                VersionWarningBanner(text = versionWarning, onDismiss = onDismissVersionWarning)
            }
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
                    )
                    1 -> ContactsTab(
                        state = state,
                        actions = actions,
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
        )
    }
}

/**
 * Telegram-style bottom sheet behind the compose button: new group / new
 * channel / join a group or channel / find a friend.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuickActionsSheet(
    onDismiss: () -> Unit,
    onNewGroup: () -> Unit,
    onNewChannel: () -> Unit,
    onJoinGroup: () -> Unit,
    onFindFriend: () -> Unit,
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
                subtitle = "按昵称发送好友验证",
                onClick = onFindFriend,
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
private fun HomeTab(state: HomeUiState, actions: HomeActions) {
    val visible = remember(state.rows, state.archivedIds) {
        sortHomeRows(state.rows.filter { it.id !in state.archivedIds })
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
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
        items(visible, key = { it.id }) { row ->
            SwipeToArchive(
                row = row,
                muted = row.muted || row.id in state.mutedIds,
                modifier = Modifier.animateItem(),
                onArchive = { actions.onArchive(row) },
                onOpen = { actions.onOpenRow(row) },
            )
        }
        if (visible.isEmpty()) {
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
    modifier: Modifier,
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
        content = { HomeRowItem(row, muted = muted, onClick = onOpen) },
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
private fun HomeRowItem(row: HomeRow, muted: Boolean = false, onClick: () -> Unit) {
    val hasUnread = row.unread > 0
    val isMuted = muted || row.muted
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (row.channel) ChannelIcon(row.announcement, group = row.kind == "group") else Avatar(row.initial, row.color)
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
private fun ContactsTab(state: HomeUiState, actions: HomeActions) {
    var showAllFriends by remember { mutableStateOf(false) }
    var personalQrOpen by remember { mutableStateOf(false) }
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
    val orderedFriends = remember(state.friends) {
        // Newest friendships first (server createdAt), so "最近添加" is real.
        state.friends.sortedByDescending { it.friendSinceMillis }
    }
    val visibleFriends = if (showAllFriends) {
        orderedFriends
    } else {
        orderedFriends.take(RECENT_FRIEND_COUNT)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 96.dp),
    ) {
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
        item {
            InviteCard(
                serverAddress = state.serverAddress,
                onOpenInvite = actions.onOpenInvite,
                onCopyLink = actions.onCopyServerLink,
            )
        }
        item {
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
                    onClick = { personalQrOpen = true },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("我的二维码")
                }
            }
        }
        item { SectionLabel("好友 · ${state.friends.size}") }
        if (state.friends.isEmpty()) {
            item { EmptyHint("还没有好友。点“加好友”按昵称发送验证，通过后对方会出现在这里。") }
        } else {
            items(visibleFriends, key = { it.id }) { friend ->
                FriendRow(
                    friend = friend,
                    deleted = friend.id in state.deletedFriendIds,
                ) { actions.onOpenFriend(friend) }
            }
            if (state.friends.size > RECENT_FRIEND_COUNT) {
                item(key = "friends-more") {
                    TextButton(
                        onClick = { showAllFriends = !showAllFriends },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp),
                    ) {
                        Text(
                            if (showAllFriends) {
                                "收起"
                            } else {
                                "查看全部 ${state.friends.size} 位好友"
                            },
                        )
                    }
                }
            }
        }
        item(key = "blocklist-entry") {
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
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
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
                    Text("黑名单", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "${state.blockedCount} 人 · 管理已拉黑的账号",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(Icons.Filled.ChevronRight, contentDescription = null)
            }
        }
        item {
            Text(
                text = "只显示最近添加的 $RECENT_FRIEND_COUNT 位好友；点好友查看资料，" +
                    "右上角扫码可添加好友。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }

    if (personalQrOpen) {
        val context = LocalContext.current
        val clipboard = LocalClipboardManager.current
        AlertDialog(
            onDismissRequest = { personalQrOpen = false },
            title = { Text("我的二维码") },
            text = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (personalLink.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = Color.White,
                            modifier = Modifier.padding(4.dp),
                        ) {
                            androidx.compose.foundation.Image(
                                bitmap = rememberQrCode(personalLink, 900),
                                contentDescription = "我的二维码，可扫码加好友",
                                modifier = Modifier.size(240.dp),
                            )
                        }
                        Text(
                            "${state.nickname} · ${state.serverName}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            "登录服务器后才会生成个人二维码。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (personalLink.isNotBlank()) {
                            clipboard.setText(AnnotatedString(personalLink))
                            Toast.makeText(context, "我的链接已复制", Toast.LENGTH_SHORT).show()
                        }
                    },
                    enabled = personalLink.isNotBlank(),
                ) { Text("复制链接") }
            },
            dismissButton = {
                TextButton(onClick = { personalQrOpen = false }) { Text("关闭") }
            },
        )
    }
}

private const val RECENT_FRIEND_COUNT = 5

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
                    androidx.compose.foundation.Image(
                        bitmap = rememberQrCode(inviteLink, 512),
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
private fun FriendRow(friend: Friend, deleted: Boolean = false, onClick: () -> Unit) {
    val grey = Color(0xFF9E9E9E)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (deleted) Modifier else Modifier.clickable(onClick = onClick))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Avatar(
            friend.initial,
            if (deleted) grey else friend.color,
            size = 44.dp,
            corner = 14.dp,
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

// ---------------------------------------------------------------------------
// Chat.
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    title: String,
    isChannel: Boolean,
    typing: Boolean,
    memberCount: Int,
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
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    // "仅为我删除" rows stay in the host state but are hidden from the list.
    val visible = messages.filterNot { it.deletedForMe }
    val pinned = visible.filter { it.pinned && !it.system }
    var selected by remember { mutableStateOf<Message?>(null) }
    var editing by remember { mutableStateOf<Message?>(null) }
    var deleting by remember { mutableStateOf<Message?>(null) }
    var forwarding by remember { mutableStateOf<Message?>(null) }
    var highlightedId by remember { mutableStateOf<String?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var attachOpen by remember { mutableStateOf(false) }
    var inviteOpen by remember { mutableStateOf(false) }
    var memberInfoOpen by remember { mutableStateOf(false) }
    var inviteName by remember { mutableStateOf("") }
    var viewedImage by remember { mutableStateOf<ImageBitmap?>(null) }

    // A successful invite is signalled by the host bumping the version.
    LaunchedEffect(inviteSuccessVersion) {
        if (inviteSuccessVersion > 0) {
            inviteOpen = false
            inviteName = ""
        }
    }

    // Scroll to a message (reply quote tap / pinned banner tap) and flash it.
    val jumpTo: (String) -> Unit = { id ->
        val index = visible.indexOfFirst { it.id == id }
        if (index >= 0) {
            scope.launch { listState.animateScrollToItem(index) }
            highlightedId = id
        } else {
            Toast.makeText(context, "原消息已被删除", Toast.LENGTH_SHORT).show()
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
        val nearBottom = lastVisible >= visible.lastIndex - 2
        val atBottom = !listState.canScrollForward
        val mine = visible.lastOrNull()?.mine == true
        if (!didInitialScroll || nearBottom || atBottom || mine) {
            listState.scrollToItem(visible.lastIndex)
            didInitialScroll = true
            val newestId = visible.lastOrNull()?.id
            if (newestId != null && newestId != lastReportedBottomId) {
                lastReportedBottomId = newestId
                onReachedBottom()
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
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
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (encryptedRoom) {
                                    Icon(
                                        Icons.Filled.Lock,
                                        contentDescription = "端到端加密",
                                        modifier = Modifier.size(11.dp),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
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
                                        if (encryptedRoom) append(" · 端到端加密")
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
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
                                DropdownMenuItem(
                                    text = { Text("聊天信息 · ${members.size} 人") },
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
                            if (encryptedRoom && onRotateRoomKey != null) {
                                DropdownMenuItem(
                                    text = { Text("重新生成加密密钥") },
                                    leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                                    onClick = {
                                        menuOpen = false
                                        onRotateRoomKey()
                                    },
                                )
                            }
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
                if (readOnly) {
                    // Channel "only admins can post": the member sees a clear
                    // read-only banner instead of a composer that would 403.
                    ChannelReadOnlyBanner(role = "member")
                } else {
                    if (replyTo != null) {
                        ReplyPreviewBar(replyTo = replyTo, onCancel = onCancelReply)
                    }
                    ChatComposer(input, onInput, onSend, onAttach = { attachOpen = true })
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
            if (privateChat || autoDelete != "关闭") {
                Text(
                    text = buildString {
                        if (privateChat) append("私密聊天")
                        if (privateChat && autoDelete != "关闭") append(" · ")
                        if (autoDelete != "关闭") append("自动删除：").append(autoDelete)
                    },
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
                } else if (visible.isEmpty()) {
                    item(key = "history-empty") { EmptyHint("还没有消息，发第一条消息吧") }
                }
                items(visible, key = { it.id }) { message ->
                    // Light Telegram-style motion: new bubbles fade+slide in and
                    // removed (deleted/retracted) bubbles shrink/fade out. All specs
                    // are finite so Robolectric can reach idle.
                    Box(
                        Modifier.animateItem(
                            fadeInSpec = tween(180),
                            placementSpec = tween(220),
                            fadeOutSpec = tween(150),
                        ),
                    ) {
                        if (message.system) {
                            SystemPill(message.text)
                        } else {
                            MessageBubble(
                                message = message,
                                onLongClick = {
                                    if (message.status == MessageStatus.Sent) selected = message
                                },
                                highlighted = message.id == highlightedId,
                                onQuoteClick = message.replyToId?.let { replyId -> { jumpTo(replyId) } },
                                onRetry = if (message.status == MessageStatus.Failed) {
                                    ({ onRetryMessage(message.id) })
                                } else {
                                    null
                                },
                                loadImage = loadImage,
                                loadMessageImage = loadMessageImage,
                                onImageClick = { viewedImage = it },
                                onOpenFile = onOpenFile,
                                uploadProgress = uploadProgress[message.id],
                            )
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

    if (attachOpen) {
        AlertDialog(
            onDismissRequest = { attachOpen = false },
            icon = { Icon(Icons.Filled.AttachFile, contentDescription = null) },
            title = { Text("发送图片或文件") },
            text = {
                Text(
                    "图片会先在手机上压缩，然后和文件一样用房间密钥加密（AES-256-GCM），" +
                        "再上传到当前服务器（POST /uploads）；服务器与网盘只保存密文。" +
                        "单个附件上限 10 MB。",
                )
            },
            confirmButton = {
                Row {
                    TextButton(
                        onClick = {
                            attachOpen = false
                            onPickGallery()
                        },
                    ) { Text("从相册选择") }
                    TextButton(
                        onClick = {
                            attachOpen = false
                            onPickFile()
                        },
                    ) { Text("选择文件") }
                }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            attachOpen = false
                            onTakePhoto()
                        },
                    ) { Text("拍照") }
                    if (onRecordVoice != null) {
                        TextButton(
                            onClick = {
                                attachOpen = false
                                onRecordVoice.invoke()
                            },
                        ) { Text("语音消息") }
                    }
                    TextButton(onClick = { attachOpen = false }) { Text("取消") }
                }
            },
        )
    }

    viewedImage?.let { FullScreenImageDialog(image = it, onDismiss = { viewedImage = null }) }

    val shown = selected
    if (shown != null) {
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
        )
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
        DeleteMessageDialog(
            message = target,
            onDismiss = { deleting = null },
            onDeleteForMe = {
                onDeleteMessage(target.id, false)
                deleting = null
            },
            onDeleteForEveryone = {
                onDeleteMessage(target.id, true)
                deleting = null
            },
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
                    Text(
                        "成员 · ${members.size} 人",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    members.forEach { member ->
                        val memberDeleted = member.deleted || member.id in deletedMemberIds
                        val grey = Color(0xFF9E9E9E)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Avatar(
                                text = member.nickname.take(1).ifBlank { "?" },
                                color = if (memberDeleted) grey else MaterialTheme.colorScheme.primary,
                                size = 32.dp,
                                corner = 10.dp,
                            )
                            Column(Modifier.weight(1f)) {
                                Text(
                                    member.nickname.ifBlank { member.id },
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

// ---------------------------------------------------------------------------
// Archive / devices / server settings / about / add friend dialog.
// ---------------------------------------------------------------------------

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
                    modifier = Modifier.animateItem(),
                    onUnarchive = { onUnarchive(row) },
                    onOpen = { onOpen(row) },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicesScreen(
    onBack: () -> Unit,
    devices: List<DeviceItem> = emptyList(),
    loading: Boolean = false,
    error: String? = null,
    busy: Boolean = false,
    onRefresh: () -> Unit = {},
    onRevoke: (DeviceItem) -> Unit = {},
    onRevokeOthers: () -> Unit = {},
) {
    var revokeTarget by remember { mutableStateOf<DeviceItem?>(null) }
    var confirmRevokeOthers by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            AppTopBar(
                title = "设备管理",
                subtitle = "登录这个账号的设备",
                onBack = onBack,
                actions = {
                    IconButton(onClick = onRefresh, enabled = !loading) {
                        Icon(Icons.Filled.Refresh, contentDescription = "刷新设备")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item {
                Box(Modifier.padding(16.dp)) {
                    InfoCard(
                        icon = Icons.Filled.Devices,
                        title = "服务器上的真实设备列表",
                        text = "数据来自 GET /devices。撤销后该设备的登录令牌立即失效，" +
                            "它的下一次请求会收到 401；撤销当前设备等于立刻退出登录。",
                    )
                }
            }
            when {
                loading && devices.isEmpty() -> item { SkeletonList(rows = 4) }

                error != null && devices.isEmpty() -> item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "加载设备失败：$error",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        Button(onClick = onRefresh, enabled = !loading) { Text("重试") }
                    }
                }

                else -> {
                    item { SectionLabel("已登录设备 · ${devices.size}") }
                    items(devices, key = { it.id }) { device ->
                        DeviceRow(
                            device = device,
                            onRevoke = if (device.current || !device.revoked) {
                                ({ revokeTarget = device })
                            } else {
                                null
                            },
                        )
                    }
                    if (devices.any { !it.current }) {
                        item {
                            Box(Modifier.padding(16.dp)) {
                                OutlinedButton(
                                    onClick = { confirmRevokeOthers = true },
                                    enabled = !busy,
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text("撤销其它所有设备") }
                            }
                        }
                    }
                    if (error != null) {
                        item {
                            Text(
                                "刷新失败：$error",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                    }
                    item {
                        Text(
                            "同一个账号可以在多台设备上登录；撤销后对方需要重新输入密码。" +
                                "设备名来自登录时客户端上报的机型。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }

    revokeTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { revokeTarget = null },
            title = { Text(if (target.current) "撤销当前设备？" else "撤销这台设备？") },
            text = {
                Text(
                    if (target.current) {
                        "撤销「${target.name}」后，这台设备上的登录令牌立即失效，你会被退出登录并需要重新登录。"
                    } else {
                        "撤销「${target.name}」后，它上面的登录令牌立即失效，下一次请求会返回 401。"
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        revokeTarget = null
                        onRevoke(target)
                    },
                ) { Text("撤销", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { revokeTarget = null }) { Text("取消") } },
        )
    }

    if (confirmRevokeOthers) {
        AlertDialog(
            onDismissRequest = { confirmRevokeOthers = false },
            title = { Text("撤销其它所有设备？") },
            text = { Text("除了当前这台设备，其它设备的登录令牌都会立即失效，需要重新输入密码登录。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmRevokeOthers = false
                        onRevokeOthers()
                    },
                ) { Text("全部撤销", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmRevokeOthers = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun DeviceRow(device: DeviceItem, onRevoke: (() -> Unit)? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(
                    if (device.revoked) {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    } else {
                        MaterialTheme.colorScheme.primaryContainer
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (device.phone) Icons.Filled.PhoneAndroid else Icons.Filled.Laptop,
                contentDescription = null,
                tint = if (device.revoked) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onPrimaryContainer
                },
            )
        }
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(device.name, style = MaterialTheme.typography.titleSmall)
                if (device.current) TagPill("当前设备")
            }
            Text(
                device.detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (onRevoke != null && !device.revoked) {
            TextButton(onClick = onRevoke) {
                Text("撤销", color = MaterialTheme.colorScheme.error)
            }
        } else {
            Text(
                device.role,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Owner-only server configuration, backed by `GET/PUT /admin/settings`:
 * name, member cap, registration mode, invite code and message retention.
 * Saving really updates the running server (and its persisted settings.json).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerSettingsScreen(
    onBack: () -> Unit,
    onInvite: () -> Unit,
    /** Kept for source compatibility; server management is a top-level entry. */
    onOpenAdmin: () -> Unit = {},
    address: String = "",
    isOwner: Boolean = false,
    settings: AdminSettings? = null,
    loading: Boolean = false,
    error: String? = null,
    saving: Boolean = false,
    saveError: String? = null,
    savedMessage: String? = null,
    onRefresh: () -> Unit = {},
    onSave: (name: String, memberCap: String, registration: String, inviteCode: String, retentionDays: String) -> Unit =
        { _, _, _, _, _ -> },
    /** Resolved server avatar (`/uploads/:avatarId`); null = initial letter. */
    serverAvatar: ImageBitmap? = null,
    avatarBusy: Boolean = false,
    avatarError: String? = null,
    /** Owner-only: receives the picked photo; host uploads + PUTs avatarId. */
    onUploadAvatar: ((Uri) -> Unit)? = null,
    /** Server members for the owner-transfer picker (owner row excluded). */
    members: List<RoomMember> = emptyList(),
    /** Owner-only: transfer the server; host POSTs /admin/transfer-owner. */
    onTransferServerOwner: ((String) -> Unit)? = null,
    transferBusy: Boolean = false,
    transferError: String? = null,
) {
    var transferOpen by remember { mutableStateOf(false) }
    var name by remember(settings) { mutableStateOf(settings?.name.orEmpty()) }
    var memberCap by remember(settings) { mutableStateOf((settings?.memberCap ?: 0).toString()) }
    var registration by remember(settings) { mutableStateOf(settings?.registration ?: "open") }
    var inviteCode by remember(settings) { mutableStateOf(settings?.inviteCode.orEmpty()) }
    var retentionDays by remember(settings) { mutableStateOf((settings?.retentionDays ?: 0).toString()) }

    Scaffold(topBar = { AppTopBar("服务器设置", "仅服主可修改", onBack = onBack) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ServerSettingsAvatarCard(
                avatar = serverAvatar,
                isOwner = isOwner,
                busy = avatarBusy,
                error = avatarError,
                onPick = onUploadAvatar,
            )
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.padding(16.dp)) {
                    Text("服务器信息", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(8.dp))
                    ServerInfoLine("服务器地址", address.ifBlank { "—" })
                    ServerInfoLine(
                        "消息保留",
                        if ((settings?.retentionDays ?: 0) == 0) "永久保留" else "${settings?.retentionDays} 天",
                    )
                    ServerInfoLine("注册方式", registrationLabel(settings?.registration))
                    ServerInfoLine("成员上限", if ((settings?.memberCap ?: 0) == 0) "不限" else "${settings?.memberCap}")
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            // Server management lives as a top-level settings entry only; this page
            // does not link back to it (avoids duplicate entries).
            SettingRow(Icons.Filled.QrCode2, "邀请二维码", "服务器信息 → 二维码", onClick = onInvite)
            if (isOwner && onTransferServerOwner != null) {
                SettingRow(
                    Icons.Filled.AdminPanelSettings,
                    "转让服主",
                    "不可撤销 · 转让后你会失去管理权限",
                    danger = true,
                    onClick = { transferOpen = true },
                )
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            when {
                !isOwner -> InfoCard(
                    icon = Icons.Filled.AdminPanelSettings,
                    title = "只有服务器 owner 能修改设置",
                    text = "当前账号不是这台服务器的 owner。可以查看服务器信息，但保存会被服务器以 403 拒绝。",
                    container = MaterialTheme.colorScheme.errorContainer,
                    content = MaterialTheme.colorScheme.onErrorContainer,
                )

                loading && settings == null -> Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Md3LoadingIndicator(size = 28.dp)
                    Text("正在读取服务器设置…", style = MaterialTheme.typography.bodySmall)
                }

                error != null && settings == null -> Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "读取服务器设置失败：$error",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    Button(onClick = onRefresh, enabled = !loading) { Text("重试") }
                }

                else -> {
                    Text(
                        "运行时设置（GET/PUT /admin/settings）",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("服务器名称") },
                        supportingText = { Text("保存后 /server/info 立即返回新名称") },
                        singleLine = true,
                        enabled = !saving,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = memberCap,
                        onValueChange = { memberCap = it.filter(Char::isDigit) },
                        label = { Text("成员上限") },
                        supportingText = { Text("0 = 不限；达到上限后注册返回 403") },
                        singleLine = true,
                        enabled = !saving,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("注册方式", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("open" to "开放", "invite" to "邀请码", "closed" to "关闭").forEach { (value, label) ->
                            FilterChip(
                                selected = registration == value,
                                onClick = { registration = value },
                                enabled = !saving,
                                label = { Text(label) },
                            )
                        }
                    }
                    if (registration == "invite") {
                        OutlinedTextField(
                            value = inviteCode,
                            onValueChange = { inviteCode = it },
                            label = { Text("邀请码") },
                            supportingText = { Text("留空时服务器会自动生成一个") },
                            singleLine = true,
                            enabled = !saving,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    OutlinedTextField(
                        value = retentionDays,
                        onValueChange = { retentionDays = it.filter(Char::isDigit) },
                        label = { Text("消息保留天数") },
                        supportingText = { Text("0 = 永久保留；保存后服务器立即清理过期消息") },
                        singleLine = true,
                        enabled = !saving,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (saveError != null) {
                        Text(
                            "保存失败：$saveError",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    savedMessage?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Button(
                        onClick = { onSave(name, memberCap, registration, inviteCode, retentionDays) },
                        enabled = !saving && name.isNotBlank(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp),
                    ) {
                        if (saving) {
                            Md3LoadingIndicator(
                                size = 18.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                                trackColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.25f),
                            )
                            Spacer(Modifier.width(10.dp))
                            Text("正在保存…")
                        } else {
                            Text("保存服务器设置")
                        }
                    }
                }
            }
            Text(
                text = "这些设置持久化在服务器的 data/settings.json，重启后仍然有效；" +
                    "启动参数显式指定的值优先于本页保存的值。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }

    if (transferOpen && onTransferServerOwner != null) {
        TransferServerOwnerDialog(
            members = members.filterNot { it.role == RoomMember.ROLE_CREATOR },
            busy = transferBusy,
            error = transferError,
            onConfirm = { nickname -> onTransferServerOwner.invoke(nickname) },
            onDismiss = { if (!transferBusy) transferOpen = false },
        )
    }
}

/**
 * Server avatar card: owner can pick a new picture (system Photo Picker, no
 * storage permission); everybody else sees it read-only.
 */
@Composable
private fun ServerSettingsAvatarCard(
    avatar: ImageBitmap?,
    isOwner: Boolean,
    busy: Boolean,
    error: String?,
    onPick: ((Uri) -> Unit)?,
) {
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) onPick?.invoke(uri)
    }
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ImageOrInitialAvatar(
                    image = avatar,
                    text = "服",
                    color = MaterialTheme.colorScheme.primary,
                    size = 56.dp,
                    corner = 18.dp,
                )
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("服务器头像", style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (isOwner && onPick != null) {
                            "会显示在服务器列表里；点击右侧按钮从系统相册选择"
                        } else {
                            "由服务器 owner 设置"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (isOwner && onPick != null) {
                    if (busy) {
                        Md3LoadingIndicator(size = 26.dp)
                    } else {
                        OutlinedButton(
                            onClick = {
                                picker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            },
                        ) { Text("更换头像") }
                    }
                }
            }
            error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(onBack: () -> Unit, serverVersion: String? = null, serverName: String = "") {
    Scaffold(topBar = { AppTopBar("关于与隐私", onBack = onBack) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(16.dp))
            Avatar("聊", MaterialTheme.colorScheme.primary, size = 72.dp, corner = 22.dp)
            Spacer(Modifier.height(12.dp))
            Text("聊天", style = MaterialTheme.typography.headlineSmall)
            Text(
                "版本 ${AppInfo.versionName} · 自托管客户端",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!serverVersion.isNullOrBlank() || serverName.isNotBlank()) {
                Text(
                    buildString {
                        append("服务器：")
                        append(serverName.ifBlank { "当前服务器" })
                        if (!serverVersion.isNullOrBlank()) append(" · v$serverVersion")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(24.dp))
            InfoCard(
                icon = Icons.Filled.Info,
                title = "这一版能做什么",
                text = "添加自托管服务器并真实注册 / 登录；频道、群聊、私聊收发文字与图片；" +
                    "扫码添加服务器、扫好友码发起私聊；发布 / 归档 / 删除服务器动态；" +
                    "管理登录设备并撤销；服主可在客户端修改服务器设置。",
            )
            Spacer(Modifier.height(12.dp))
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("隐私说明", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "1. 账号、消息、图片、动态都保存在你自己添加的服务器上，App 没有自建云端，" +
                            "不做数据统计或广告追踪。\n" +
                            "2. 本机只保存登录令牌、服务器地址、头像图片和个人简介；不保存密码。\n" +
                            "3. 图片先在本机压缩再上传，服务器按原样存储；对话框里的图片通过带登录令牌的" +
                            "请求下载，不会把附件地址暴露给其它应用。\n" +
                            "4. 客户端支持明文 HTTP 和 HTTPS；使用 http:// 地址时，同一网络中的其他人" +
                            "可能看到传输内容，公网部署请让管理员启用 HTTPS。\n" +
                            "5. 退出登录会删除本机的令牌，服务器上的账号和数据仍保留在服务器。" +
                            "撤销设备会让那台设备的令牌立即失效。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("开源许可", style = MaterialTheme.typography.titleSmall)
                    LicenceLine("Kotlin & Kotlin Coroutines", "Apache-2.0")
                    LicenceLine("AndroidX / Jetpack Compose", "Apache-2.0")
                    LicenceLine("Material 3 components", "Apache-2.0")
                    LicenceLine("OkHttp", "Apache-2.0")
                    LicenceLine("ZXing core（二维码生成 / 识别）", "Apache-2.0")
                    LicenceLine("Google Tink（客户端加密）", "Apache-2.0")
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "以上组件均以 Apache License 2.0 授权，可在其各自仓库获取完整许可文本；" +
                            "本 App 自身源码同样以 Apache-2.0 发布。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
            Text(
                "© 2026 ChatUI",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun LicenceLine(name: String, licence: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Text(
            licence,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---------------------------------------------------------------------------
// Home list ordering / unread helpers (pure, unit-testable).
// ---------------------------------------------------------------------------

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


// ---------------------------------------------------------------------------
// Saved-server health probe (reachability + RTT for the server list).
// ---------------------------------------------------------------------------

/** How often the saved-server list re-checks online state / latency. */
private const val SERVER_HEALTH_REFRESH_MS = 1_000L

internal data class ServerHealth(val online: Boolean, val latencyMs: Long)

/** Robolectric/JVM screenshot tests must not open real sockets. */
private fun isRobolectricRuntime(): Boolean =
    Build.FINGERPRINT.contains("robolectric", ignoreCase = true) ||
        Build.PRODUCT.contains("robolectric", ignoreCase = true) ||
        Build.MODEL.contains("robolectric", ignoreCase = true)

/**
 * One `GET /server/info` round trip: online flag + RTT in milliseconds (or -1
 * when the server did not answer). Uses the app client so HTTPS pinning applies.
 */
private suspend fun probeServerHealth(address: String): ServerHealth = withContext(Dispatchers.IO) {
    if (address.isBlank()) return@withContext ServerHealth(online = false, latencyMs = -1L)
    val started = System.nanoTime()
    try {
        // Round-trip only: a short timeout keeps a dead server from stalling the
        // 1-second refresh loop.
        withTimeout(2_500L) { ApiClient(address).serverInfo() }
        ServerHealth(
            online = true,
            latencyMs = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(0L),
        )
    } catch (_: TimeoutCancellationException) {
        ServerHealth(online = false, latencyMs = -1L)
    } catch (_: Exception) {
        ServerHealth(online = false, latencyMs = -1L)
    }
}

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
