package com.aegis.chat.ui

import android.net.Uri
import android.os.Build
import android.widget.Toast
import com.aegis.chat.net.ApiClient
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.aegis.chat.AppInfo
import com.aegis.chat.i18n.LocalStrings
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.data.ServerEntry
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
// 服务器列表与增删、登录/注册、恢复码、关于，以及服务器健康探测。
// ---------------------------------------------------------------------------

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
    /**
     * 0.1.x：三点菜单不再进「服务器设置」（它属于设置页的「服务器管理」，只有服主 /
     * 服务器管理员能看到）。参数留着只为源码兼容，界面不再调用。
     */
    onServerSettings: (ServerEntry) -> Unit = {},
    onAddOfficial: () -> Unit = {},
    /** 三点菜单里的「重命名」：新的服务器显示名。 */
    onRename: (ServerEntry, String) -> Unit = { _, _ -> },
    /** 三点菜单里的「设为默认」：下次冷启动直接进这台。 */
    onSetDefault: (ServerEntry) -> Unit = {},
    /** 已经是默认的那台（菜单里显示为不可点）。 */
    defaultServerId: String? = null,
    // Kept for source compatibility; adding a server is the only scan entry now.
    onScan: () -> Unit = {},
    /** Resolved server avatars (from `/uploads/:avatarId`); empty = initials. */
    serverAvatars: Map<String, androidx.compose.ui.graphics.ImageBitmap> = emptyMap(),
    /** Official server avatar when known. */
    officialAvatar: androidx.compose.ui.graphics.ImageBitmap? = null,
) {
    var serverSearch by remember { mutableStateOf(false) }
    var serverQuery by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<ServerEntry?>(null) }
    var renameText by remember { mutableStateOf("") }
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
                                .fillMaxWidth(),
                        ) { Text("添加服务器") }
                    }
                }
            } else {
                item {
                    InfoCard(
                        icon = Icons.Filled.Wifi,
                        title = "已添加 ${servers.size} 个服务器",
                        text = "每个服务器各自保存账号和登录令牌；点服务器进入，右上角三点可以切换账号、重命名、设为默认或退出服务器。",
                    )
                }
                item { SectionLabel("我的服务器 · ${servers.size}") }
                items(servers, key = { it.id }) { server ->
                    ServerRow(
                        server = server,
                        health = health[server.address],
                        avatar = serverAvatars[server.id],
                        isDefault = defaultServerId == server.id,
                        onOpen = { onOpen(server) },
                        onSwitchAccount = { onSwitchAccount(server) },
                        onLeaveServer = { onLeaveServer(server) },
                        onInvite = { onInvite(server) },
                        onRename = {
                            renameText = server.name
                            renameTarget = server
                        },
                        onSetDefault = { onSetDefault(server) },
                    )
                }
                item {
                    Text(
                        text = "同一个服务器可以有多个账号；换账号、重命名、设为默认、退出服务器都在右上角三点菜单里。",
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

    // 重命名（三点菜单）：只改本机列表里的显示名，不动服务器上的名字。
    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("重命名服务器") },
            text = {
                Column {
                    OutlinedTextField(
                        value = renameText,
                        onValueChange = { renameText = it },
                        placeholder = { Text("例如：公司内网 · 家里") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "只改本机列表里显示的名字，服务器上的名字不变（那要服主在服务器设置里改）。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val name = renameText.trim()
                        if (name.isNotEmpty()) {
                            onRename(target, name)
                            renameTarget = null
                        }
                    },
                    enabled = renameText.isNotBlank(),
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun ServerRow(
    server: ServerEntry,
    health: ServerHealth? = null,
    avatar: androidx.compose.ui.graphics.ImageBitmap? = null,
    isDefault: Boolean = false,
    onOpen: () -> Unit,
    onSwitchAccount: () -> Unit,
    onLeaveServer: () -> Unit,
    onInvite: () -> Unit,
    onRename: () -> Unit = {},
    onSetDefault: () -> Unit = {},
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
                    // 0.1.x：这个菜单只做「列表操作」，不再进服务器设置 ——
                    // 服务器设置 / 公告 / 关停这些东西属于设置页的「服务器管理」，
                    // 只有服主和服务器管理员能看到（用户实测：点三点弹出设置很困扰）。
                    DropdownMenuItem(
                        text = { Text("重命名") },
                        onClick = {
                            menu = false
                            onRename()
                        },
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (isDefault) "已是默认服务器" else "设为默认服务器",
                                color = if (isDefault) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                        },
                        enabled = !isDefault,
                        onClick = {
                            menu = false
                            onSetDefault()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("邀请别人加入") },
                        onClick = {
                            menu = false
                            onInvite()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("退出服务器", color = MaterialTheme.colorScheme.error) },
                        onClick = {
                            menu = false
                            onLeaveServer()
                        },
                    )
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
                    .fillMaxWidth(),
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
            }
            // A working HTTPS connection is not announced any more: only the
            // plaintext warning above (a real problem) is worth the space.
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
internal fun ServerInfoLine(label: String, value: String) {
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

internal fun registrationLabel(registration: String?): String = when (registration) {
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
    // 登录框只收数字 ID：上次记住的昵称不能直接回填（它登不进去），
    // 只有真的是纯数字时才预填，省得用户换服务器后看到一个必然报错的框。
    var nickname by remember(savedNickname) {
        mutableStateOf(if (looksLikeNumericId(savedNickname)) savedNickname.trim() else "")
    }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var inviteCode by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }
    val shownError = error ?: localError
    val registrationClosed = registration == "closed"
    val inviteOnly = registration == "invite"
    val s = LocalStrings.current
    // 登录只收「注册时分配的数字 ID」（服务端 `{identifier, password}`：纯数字按 uid 查）。
    // 昵称不再作为登录标识：昵称能重名、能改，ID 唯一且不能改 —— 服务端仍支持
    // 老的 `{nickname, password}` 请求体，只是本客户端不再走那条路。
    // 注册时这个框仍然是昵称（数字 ID 由服务器按注册顺序分配，不能指定）。
    val loginIdentifierOk = looksLikeNumericId(nickname)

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
                onValueChange = { input ->
                    // 登录：只留数字（最多 18 位，和服务器 uid 上限一致）。
                    // 注册：昵称随便填，只限长度。
                    nickname = if (register) input.take(48) else sanitizeNumericId(input)
                },
                label = {
                    Text(
                        if (register) {
                            "昵称"
                        } else {
                            s.authIdentifierLabel
                        },
                    )
                },
                placeholder = if (register) null else ({ Text(s.authIdentifierHint) }),
                keyboardOptions = if (register) {
                    KeyboardOptions.Default
                } else {
                    KeyboardOptions(keyboardType = KeyboardType.Number)
                },
                supportingText = if (register) {
                    ({ Text(s.authNicknameHint) })
                } else if (nickname.isNotBlank() && !loginIdentifierOk) {
                    ({ Text(s.authIdentifierDigitsOnly) })
                } else {
                    ({ Text(s.authIdentifierNumericHint) })
                },
                isError = !register && nickname.isNotBlank() && !loginIdentifierOk,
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
                        register && checkedNickname.isBlank() -> "请输入昵称"
                        register && password.length < 6 -> "密码至少 6 位"
                        register && password != confirm -> "两次输入的密码不一致"
                        register && inviteOnly && inviteCode.isBlank() -> "这台服务器仅限邀请注册，请填写邀请码"
                        !register && checkedNickname.isBlank() -> s.authIdentifierRequired
                        !register && !looksLikeNumericId(checkedNickname) -> s.authIdentifierDigitsOnly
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
                enabled = !busy && (if (register) nickname.isNotBlank() else loginIdentifierOk) &&
                    password.isNotEmpty(),
                modifier = Modifier
                    .fillMaxWidth(),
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

/**
 * 登录框输入 = 注册顺序分配的数字 ID（服务端 `POST /auth/login {identifier, password}`，
 * 纯数字走 uid 查表）。
 *
 * 判定和加好友页（`AddFriendScreen` 的 numericQuery）保持一致：≤18 位十进制数字。
 * 昵称不可能全是数字（服务器不允许），所以「纯数字」只会是 ID。
 */
private fun looksLikeNumericId(input: String): Boolean {
    val text = input.trim()
    return text.isNotEmpty() && text.length <= 18 && text.all { it in '0'..'9' }
}

/**
 * 登录框的输入过滤器：只留十进制数字，最多 18 位。
 *
 * 用过滤而不是「提交时报错」：手机键盘在部分输入法下仍能打出字母/空格
 * （粘贴也一样），边打边剔掉，框里永远是一个合法 ID。
 */
private fun sanitizeNumericId(input: String): String =
    input.filter { it in '0'..'9' }.take(18)

/**
 * 注册成功后必须看到的「记住你的 ID」提醒（task-40）。
 *
 * 账号唯一的身份凭证就是这个号码：服务器不要手机号/邮箱，也没有找回码，
 * 忘了 ID 就只能重新注册。所以这一张不响应返回键、点遮罩也不关，必须点
 * 「我记住了」（也可以先在弹窗里复制）。只由注册成功的分支触发，登录不弹。
 */
@Composable
fun RememberUidDialog(
    uid: Long,
    onDismiss: () -> Unit,
) {
    val s = LocalStrings.current
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    // 只复制数字本身（不带「ID 」前缀）：粘到登录框里能直接用。
    val copyUid = {
        clipboard.setText(AnnotatedString(uid.toString()))
        Toast.makeText(context, s.profileIdCopied, Toast.LENGTH_SHORT).show()
    }
    AlertDialog(
        // 故意空实现：返回键和点遮罩都不关，必须显式确认。
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
        icon = { Icon(Icons.Filled.Info, contentDescription = null) },
        title = { Text(s.uidRememberTitle) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 大字 + 等宽：一眼看清位数，抄写/核对都不容易看错；点一下也能复制。
                Text(
                    text = "ID $uid",
                    style = MaterialTheme.typography.headlineMedium,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = copyUid)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
                Text(
                    text = s.uidRememberBody,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text(s.uidRememberConfirm) }
        },
        dismissButton = {
            TextButton(onClick = copyUid) {
                Icon(
                    Icons.Filled.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(s.friendCopyId)
            }
        },
    )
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
                    .fillMaxWidth(),
            ) { Text(doneLabel) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(
    onBack: () -> Unit,
    serverVersion: String? = null,
    serverName: String = "",
    /** 0.1.9：本机版本（`BuildConfig.VERSION_NAME`）与版本检查入口。 */
    clientVersion: String = AppInfo.versionName,
    minClientVersion: String? = null,
    rechecking: Boolean = false,
    recheckMessage: String? = null,
    onRecheck: (() -> Unit)? = null,
) {
    val versionStrings = stringsNow()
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
            // 0.1.9：本机版本 vs 这台服务器的版本，加一个手动「重新检查」。
            // 版本不一致的弹窗只弹一次，想再看一眼随时可以点这里。
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(versionStrings.versionSection, style = MaterialTheme.typography.titleSmall)
                    Text(
                        versionStrings.versionAboutLine(
                            clientVersion,
                            serverVersion ?: versionStrings.versionServerUnknown,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (!minClientVersion.isNullOrBlank()) {
                        Text(
                            "服务器要求客户端 ≥ $minClientVersion",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (onRecheck != null) {
                        OutlinedButton(onClick = onRecheck, enabled = !rechecking) {
                            Text(
                                if (rechecking) {
                                    versionStrings.versionRechecking
                                } else {
                                    versionStrings.versionRecheck
                                },
                            )
                        }
                    }
                    recheckMessage?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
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
                    Text("关于作者 · Vxcore", style = MaterialTheme.typography.titleSmall)
                    LicenceLine("GitHub", "github.com/junxi8686")
                    LicenceLine("服务端仓库", "github.com/junxi8686/aegis-server")
                    LicenceLine("客户端仓库", "github.com/junxi8686/aegis-clients")
                    LicenceLine("QQ", "490711920")
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "本项目的服务端与客户端均由本人独立设计、开发与维护，代码与文档版权归作者所有。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
            Text(
                "© 2026 Vxcore · 版权所有   QQ 490711920",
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
