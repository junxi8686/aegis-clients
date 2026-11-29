package com.aegis.chat.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.EventBusy
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Message
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.aegis.chat.data.DataSaver
import com.aegis.chat.i18n.LocalStrings
import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.log.AppLog
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------------
// 「服务器管理」= 服务器级的管理（服主 + 服主指定的服务器管理员）。
//
// 它和「群管理员」（`RoomMember.ROLE_ADMIN`，某个群里的 admin）是两套完全独立
// 的身份：
//   * 群管理员只在**自己那个群**里有权限（群公告、禁言、踢人……），服务端按
//     `rooms/:id/...` 判定；
//   * 服务器管理员是**整台服务器**的身份。服务端目前给它的权限只有一项：代表
//     服务器在「全服公告」频道发消息（`announcementPosters` +
//     `announcementAdminPost`，见 aegis-server `canPostAnnouncement`）。
//
// 所以这里的名单不是客户端自造的本地列表：读的是 `GET /rooms` 里公告频道的
// `announcementPosters`，写的是 `PUT /admin/announcement/settings
// {adminPost, posters}` —— 服务端仍然是唯一裁判。
// ---------------------------------------------------------------------------

/**
 * 服务器级管理上下文。
 *
 * 设置页（`ui/SettingsTab.kt`）读它决定「服务器管理」这一组给谁看：服主
 * （[isOwner]）与服务器管理员（[isServerAdmin]）可见，普通成员看不到。
 *
 * 宿主（`MainActivity`）在登录 / 换服务器 / 拿到公告频道元数据后写入；这里只
 * 存状态，不发请求（请求在 [AnnouncementController]）。
 */
object ServerAdminCenter {

    private const val PREFS_NAME = "aegis_server_admin_names"
    private const val KEY_NAMES = "names"

    /** 当前服务器（baseUrl），换服务器时整份上下文作废。 */
    var serverKey: String by mutableStateOf("")
        private set

    /** 本机登录的 userId。 */
    var myUserId: String by mutableStateOf("")
        private set

    /** 服务器 owner 的 userId（`GET /server/info` 的 `ownerId`）。 */
    var ownerId: String by mutableStateOf("")
        private set

    // -- 只读事实：设置页「服务器状态」那一组用 -----------------------------

    var serverVersion: String by mutableStateOf("")
        private set
    var onlineUsers: Int by mutableStateOf(-1)
        private set
    var memberCount: Int by mutableStateOf(-1)
        private set
    var messageCount: Long by mutableStateOf(-1L)
        private set
    var storageBytes: Long by mutableStateOf(-1L)
        private set
    var storageTotalBytes: Long by mutableStateOf(-1L)
        private set
    var retentionDays: Int by mutableStateOf(0)
        private set

    // -- 服务器状态页的运行事实（0.1.11）------------------------------------
    //
    // 和上面那几行同样只读：宿主拿到 `GET /admin/stats` 后推过来。`-1` / `0` 一律表示
    // 「这台服务器没给这个数」，状态页整行不渲染，不写「未知」占位。
    //
    // `cpuPercent` / `memoryPercent` / `uptimeSeconds` / `bandwidth*` 只有服主拿得到
    // （服务端 `/admin/stats` 是 owner only）；服务器管理员看到的是 `/server/info`
    // 的那几项，这部分保持 -1。

    var cpuPercent: Double by mutableStateOf(-1.0)
        private set
    var memoryPercent: Double by mutableStateOf(-1.0)
        private set
    var uptimeSeconds: Long by mutableStateOf(-1L)
        private set
    /** `bandwidth.bytesIn`（进程内累加，重启清零）。 */
    var bandwidthIn: Long by mutableStateOf(-1L)
        private set
    /** `bandwidth.bytesOut`。 */
    var bandwidthOut: Long by mutableStateOf(-1L)
        private set

    /**
     * 宿主注入：重新拉一次 `/admin/stats`（服务器状态页每次打开时调）。
     *
     * 页面本身在设置页里以全屏 Dialog 打开，宿主不知道它开没开，所以用回调而不是让
     * 页面自己持有 [com.aegis.chat.net.ApiClient]。
     */
    var onRefreshStatus: (() -> Unit)? = null

    /** 宿主注入：服主在服务器管理页切低带宽模式（`PUT /admin/settings`）。 */
    var onToggleLowBandwidth: ((Boolean) -> Unit)? = null

    /** 宿主正在保存低带宽开关（开关禁用 + 显示「正在保存…」）。 */
    var lowBandwidthSaving: Boolean by mutableStateOf(false)

    private var prefs: SharedPreferences? = null

    /** userId → 昵称。服务端名单只有 id，昵称在「设为管理员」时记下来。 */
    var names: Map<String, String> by mutableStateOf(emptyMap())
        private set

    private var announcementState by mutableStateOf<AnnouncementController?>(null)

    /** 服主点了「转让服主」：由宿主真正发 `POST /admin/transfer-owner`。 */
    var onTransferOwner: ((String) -> Unit)? = null

    fun attach(context: Context) {
        if (prefs != null) return
        val storedContext = context.applicationContext
        val stored = storedContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = stored
        names = decodeNames(stored.getString(KEY_NAMES, null))
    }

    /** 登录 / 切换服务器时写入。key 变了就清掉上一台服务器的名单。 */
    fun attachServer(serverKey: String, myUserId: String, ownerId: String) {
        val next = serverKey.trim()
        if (this.serverKey != next) {
            this.serverKey = next
            names = emptyMap()
            prefs?.edit()?.remove(KEY_NAMES)?.apply()
        }
        this.myUserId = myUserId
        this.ownerId = ownerId
    }

    /** 宿主新建 / 换掉 `AnnouncementController` 时调（每次进主界面）。 */
    fun attachAnnouncement(controller: AnnouncementController?) {
        if (announcementState === controller) return
        announcementState = controller
    }

    fun detach() {
        serverKey = ""
        myUserId = ""
        ownerId = ""
        serverVersion = ""
        onlineUsers = -1
        memberCount = -1
        messageCount = -1L
        storageBytes = -1L
        storageTotalBytes = -1L
        retentionDays = 0
        cpuPercent = -1.0
        memoryPercent = -1.0
        uptimeSeconds = -1L
        bandwidthIn = -1L
        bandwidthOut = -1L
        announcementState = null
        names = emptyMap()
    }

    /**
     * 「服务器状态」的事实：宿主拿到 `/server/info`、`/admin/stats` 后写入。
     *
     * 0.1.11 起多了运行事实（CPU / 内存 / 运行时长 / 带宽），默认值 `-1` 表示「这台
     * 服务器没给」，老调用方（不带这些参数）行为不变。
     */
    fun pushStatus(
        version: String,
        onlineUsers: Int,
        members: Int,
        messages: Long,
        storage: Long,
        storageTotal: Long,
        retentionDays: Int,
        cpuPercent: Double = -1.0,
        memoryPercent: Double = -1.0,
        uptimeSeconds: Long = -1L,
        bandwidthIn: Long = -1L,
        bandwidthOut: Long = -1L,
    ) {
        if (version.isNotBlank()) serverVersion = version
        this.onlineUsers = onlineUsers
        memberCount = members
        messageCount = messages
        storageBytes = storage
        storageTotalBytes = storageTotal
        this.retentionDays = retentionDays
        this.cpuPercent = cpuPercent
        this.memoryPercent = memoryPercent
        this.uptimeSeconds = uptimeSeconds
        this.bandwidthIn = bandwidthIn
        this.bandwidthOut = bandwidthOut
    }

    /** 服主指定的管理员（服务端 `announcementPosters`，去掉服主自己）。 */
    val adminIds: List<String>
        get() = announcementState?.announcementPosters.orEmpty()
            .filter { it.isNotBlank() && it != ownerId }

    /** 管理员能不能真的发全服公告（服务端 `announcementAdminPost`）。 */
    val adminPostOn: Boolean
        get() = announcementState?.adminPost == true

    val isOwner: Boolean get() = ownerId.isNotBlank() && myUserId == ownerId

    val isServerAdmin: Boolean get() = myUserId.isNotBlank() && adminIds.contains(myUserId)

    /** 设置页「服务器管理」这一组给不给看：服主 + 服务器管理员。 */
    val canManage: Boolean get() = isOwner || isServerAdmin

    /** 名单里那个人的昵称（没缓存就显示 id 前 8 位，绝不编造名字）。 */
    fun nameOf(userId: String): String =
        names[userId]?.takeIf { it.isNotBlank() } ?: userId.take(8)

    fun rememberName(userId: String, nickname: String) {
        if (userId.isBlank() || nickname.isBlank()) return
        val next = names + (userId to nickname)
        names = next
        prefs?.edit()?.putString(KEY_NAMES, encodeNames(next))?.apply()
    }

    private fun forgetName(userId: String) {
        if (!names.containsKey(userId)) return
        val next = names - userId
        names = next
        prefs?.edit()?.putString(KEY_NAMES, encodeNames(next))?.apply()
    }

    /**
     * 设 / 撤一个服务器管理员。
     *
     * 走 `PUT /admin/announcement/settings { adminPost, posters }`：名单非空时
     * 同时把「管理员也能发全服公告」打开（否则名单里的人没有任何权限）。
     * 返回 null = 成功，否则是可以直接显示的原因。
     */
    suspend fun setAdmin(userId: String, nickname: String, admin: Boolean): String? {
        val controller = announcementState ?: return stringsNow().serverAdminNotConnected
        if (userId.isBlank()) return stringsNow().serverAdminPickFirst
        val next = adminIds.toMutableList()
        if (admin) {
            if (!next.contains(userId)) next += userId
            rememberName(userId, nickname)
        } else {
            next -= userId
        }
        val error = controller.saveAnnouncementSettings(adminPost = next.isNotEmpty(), posters = next)
        if (error == null && !admin) forgetName(userId)
        return error
    }

    private fun decodeNames(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val root = org.json.JSONObject(raw)
            val map = mutableMapOf<String, String>()
            root.keys().forEach { key ->
                val value = root.optString(key)
                if (key.isNotBlank() && value.isNotBlank()) map[key] = value
            }
            map
        }.getOrDefault(emptyMap())
    }

    private fun encodeNames(map: Map<String, String>): String {
        val root = org.json.JSONObject()
        map.forEach { (key, value) -> root.put(key, value) }
        return root.toString()
    }
}

/** 「服务器管理」页里能打开的子页面（全屏 Dialog / 对话框，不新增 `Screen` 路由）。 */
private enum class ManagePage { None, Admins, Transfer, Invite }

/**
 * 设置页最上面那一组「服务器」（0.1.11 结构）：**只有两行入口**。
 *
 * 用户 0.1.11 后的反馈是「服务器相关的项在设置页、服务器状态、服务器管理里各有一份」。
 * 现在收敛成两级：
 *
 * ```
 * 设置 → 服务器 ─┬→ 服务器状态  ServerStatusScreen   （只读事实）
 *                └→ 服务器管理  ServerManagementScreen（能改的东西）
 * ```
 *
 * 同一个设置项只在这两页里出现一次（去重清单见 `/tmp/NOTES-fix-settings.md`）。
 * 普通成员（既不是服主也不是服务器管理员）由调用方整组不渲染 ——
 * 见 `ServerAdminCenter.canManage`。
 */
@Composable
fun ServerSectionRows(
    serverName: String,
    serverAddress: String,
    isOwner: Boolean,
    retentionDays: Int = 0,
    connected: Boolean = true,
    onOpenServerSettings: () -> Unit = {},
    onOpenAnnouncementSettings: () -> Unit = {},
    onOpenAdmin: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val s = LocalStrings.current
    var statusOpen by remember { mutableStateOf(false) }
    var manageOpen by remember { mutableStateOf(false) }
    // 宽屏（Medium / Expanded）有左栏 rail：二级页交给右栏槽位，不弹全屏 Dialog。
    // 窄屏（Compact，手机）读到的就是 null → 保持原来的整屏 Dialog，行为不变。
    val secondary = LocalSecondaryPage.current
    // 这些值随后续重组更新：右栏那一页每次重组读到的都是最新值，
    // 而不是点开那一刻的快照（状态页里的服务器名 / 保留天数会变）。
    val serverNameNow = rememberUpdatedState(serverName)
    val serverAddressNow = rememberUpdatedState(serverAddress)
    val isOwnerNow = rememberUpdatedState(isOwner)
    val retentionNow = rememberUpdatedState(retentionDays)
    val connectedNow = rememberUpdatedState(connected)
    val onOpenAdminNow = rememberUpdatedState(onOpenAdmin)
    val onOpenServerSettingsNow = rememberUpdatedState(onOpenServerSettings)
    val onOpenAnnouncementNow = rememberUpdatedState(onOpenAnnouncementSettings)

    Column(modifier = modifier) {
        SettingRow(
            icon = Icons.Filled.Dns,
            title = s.serverStatusSection,
            subtitle = s.serverStatusSectionSub,
            onClick = {
                if (secondary != null) {
                    // 宽屏：服务器状态画在右栏，左栏导航一直在；返回 = 回到设置列表。
                    secondary.open("server-status") {
                        ServerStatusScreen(
                            serverName = serverNameNow.value,
                            serverAddress = serverAddressNow.value,
                            retentionDays = retentionNow.value,
                            connected = connectedNow.value,
                            isOwner = isOwnerNow.value,
                            onOpenRuntimePanel = {
                                secondary.close()
                                onOpenAdminNow.value()
                            },
                            onBack = { secondary.pop() },
                        )
                    }
                } else {
                    statusOpen = true
                }
            },
        )
        SettingRow(
            icon = Icons.Filled.AdminPanelSettings,
            title = s.serverManageSection,
            subtitle = s.serverManageSectionSub,
            onClick = {
                if (secondary != null) {
                    secondary.open("server-manage") {
                        ServerManagementScreen(
                            serverAddress = serverAddressNow.value,
                            isOwner = isOwnerNow.value,
                            // 这两条会跳到 App 级路由（服务器设置 / 公告设置）：先收起
                            // 右栏，回来时落在设置列表上，不会留一张对不上的旧二级页。
                            onOpenServerSettings = {
                                secondary.close()
                                onOpenServerSettingsNow.value()
                            },
                            onOpenAnnouncementSettings = {
                                secondary.close()
                                onOpenAnnouncementNow.value()
                            },
                            onBack = { secondary.pop() },
                        )
                    }
                } else {
                    manageOpen = true
                }
            },
        )
    }

    if (statusOpen) {
        FullScreenPage(onClose = { statusOpen = false }) {
            ServerStatusScreen(
                serverName = serverName,
                serverAddress = serverAddress,
                retentionDays = retentionDays,
                connected = connected,
                isOwner = isOwner,
                // 运行面板是服主自己的实时看板（CPU / 内存 / 会话明细），从状态页进去，
                // 不再单独占一条设置入口。
                onOpenRuntimePanel = {
                    statusOpen = false
                    onOpenAdmin()
                },
                onBack = { statusOpen = false },
            )
        }
    }
    if (manageOpen) {
        FullScreenPage(onClose = { manageOpen = false }) {
            ServerManagementScreen(
                serverAddress = serverAddress,
                isOwner = isOwner,
                onOpenServerSettings = onOpenServerSettings,
                onOpenAnnouncementSettings = onOpenAnnouncementSettings,
                onBack = { manageOpen = false },
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 服务器状态（第一级页：只读事实 · 服主与服务器管理员可进）
// ---------------------------------------------------------------------------

/** 健康度三档：只用来选文案和颜色，不参与任何写操作。 */
private enum class ServerHealthLevel { Good, Warn, Bad }

/** 只读状态行：右侧不画 chevron（它点不动），值放在副标题。 */
@Composable
private fun StatusFactRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    value: String?,
) {
    if (value == null) return
    SettingRow(icon = icon, title = title, subtitle = value, onClick = {}, trailing = {})
}

/** 字节 → 人看的单位（和服务端统计页 `ui/AdminScreen.kt` 的写法一致）。 */
private fun statusSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format("%.1f KB", bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> String.format("%.1f MB", bytes / (1024.0 * 1024))
    else -> String.format("%.1f GB", bytes / (1024.0 * 1024 * 1024))
}

/** 运行时长 → 「3 天 4 小时 5 分钟」（文案复用运行面板那几条，不新增语言包）。 */
private fun statusUptime(seconds: Long, s: Strings): String {
    if (seconds <= 0) return s.adminJustStarted
    val days = seconds / 86_400
    val hours = (seconds % 86_400) / 3_600
    val minutes = (seconds % 3_600) / 60
    return buildString {
        if (days > 0) append(s.adminUptimeDays(days.toInt())).append(' ')
        if (hours > 0) append(s.adminUptimeHours(hours.toInt())).append(' ')
        append(s.adminUptimeMinutes(minutes.toInt()))
    }.trim()
}

/**
 * 设置 → 服务器 → **服务器状态**（用户 0.1.11 要求「可点进去的独立页面」）。
 *
 * 只放事实，一行不落的都在这里：服务器名称、地址（IP）、版本、在线人数、成员数、
 * 消息数、存储占用、聊天保留天数、带宽、低带宽模式状态、关停计划、运行状态
 * （运行时长 + 健康度）。
 *
 * 数据来源（全部只读，宿主推给 [ServerAdminCenter]）：
 *  - `GET /server/info`：名称 / 版本 / 保留天数 / 低带宽 / 生命周期 → 所有人；
 *  - `GET /admin/stats`：在线 / 成员 / 消息 / 存储 / 运行时长 / CPU / 内存 / 带宽
 *    → **只有服主**拿得到（服务端 `requireOwner`）。
 *
 * 拿不到的值整行不渲染，不写「未知」占位：服务器管理员看到的是 `/server/info` 的那几项。
 * 任何能改的东西都不在这一页（它们全在 [ServerManagementScreen]）。
 */

@Composable
fun ServerStatusScreen(
    serverName: String,
    serverAddress: String,
    retentionDays: Int = 0,
    connected: Boolean = true,
    isOwner: Boolean = false,
    onOpenRuntimePanel: () -> Unit = {},
    onBack: () -> Unit,
) {
    val s = LocalStrings.current

    // 每次打开都刷一次：统计只有服主拿得到，管理员的 /admin/lifecycle 会 403，
    // 所以生命周期只给服主拉。
    LaunchedEffect(Unit) {
        ServerAdminCenter.onRefreshStatus?.invoke()
        if (isOwner) ServerLifecycleCenter.refreshAdmin()
    }

    val lifecycle = ServerLifecycleCenter.lifecycle
    val version = ServerAdminCenter.serverVersion.ifBlank { AppLog.serverVersion }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            AppTopBar(
                title = s.serverStatusSection,
                subtitle = serverName.ifBlank { serverAddress },
                onBack = onBack,
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
        ) {
            InfoCard(
                icon = Icons.Filled.Groups,
                title = s.serverStatusSection,
                text = s.serverStatusPageIntro,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )

            // -- 基本信息 ----------------------------------------------------
            SectionLabel(s.serverStatusGroupInfo)
            StatusFactRow(Icons.Filled.Groups, s.serverStatusName, serverName.ifBlank { null })
            StatusFactRow(Icons.Filled.Public, s.serverStatusAddress, serverAddress.ifBlank { null })
            StatusFactRow(Icons.Filled.Info, s.serverStatusVersion, version.ifBlank { null })

            // -- 使用情况 ----------------------------------------------------
            SectionLabel(s.serverStatusGroupUsage)
            StatusFactRow(
                Icons.Filled.Wifi,
                s.serverStatusOnline,
                ServerAdminCenter.onlineUsers.takeIf { it >= 0 }?.toString(),
            )
            StatusFactRow(
                Icons.Filled.Person,
                s.serverStatusMembers,
                ServerAdminCenter.memberCount.takeIf { it >= 0 }?.toString(),
            )
            StatusFactRow(
                Icons.Filled.Message,
                s.serverStatusMessages,
                ServerAdminCenter.messageCount.takeIf { it >= 0 }?.toString(),
            )
            val storage = ServerAdminCenter.storageBytes
            val storageTotal = ServerAdminCenter.storageTotalBytes
            val storageText = when {
                storage < 0 -> null
                storageTotal > 0 -> "${statusSize(storage)} / ${statusSize(storageTotal)}"
                else -> statusSize(storage)
            }
            StatusFactRow(Icons.Filled.Storage, s.serverStatusStorage, storageText)
            val retention = if (ServerAdminCenter.retentionDays > 0) {
                ServerAdminCenter.retentionDays
            } else {
                retentionDays
            }
            StatusFactRow(
                Icons.Filled.Timer,
                s.serverStatusRetention,
                if (retention <= 0) s.serverStatusRetentionForever else s.adminUptimeDays(retention),
            )
            // 带宽是服务端进程内的累加值（重启清零），所以文案写「本次运行累计」。
            val bandwidth = if (ServerAdminCenter.bandwidthIn > 0 || ServerAdminCenter.bandwidthOut > 0) {
                s.serverStatusBandwidthValue(
                    statusSize(ServerAdminCenter.bandwidthIn),
                    statusSize(ServerAdminCenter.bandwidthOut),
                )
            } else {
                null
            }
            StatusFactRow(Icons.Filled.SwapVert, s.serverStatusBandwidth, bandwidth)

            // -- 运行与策略 --------------------------------------------------
            SectionLabel(s.serverStatusGroupState)
            StatusFactRow(
                Icons.Filled.AccessTime,
                s.serverStatusUptime,
                ServerAdminCenter.uptimeSeconds.takeIf { it > 0 }?.let { statusUptime(it, s) },
            )
            // 健康度：把「连接 / 关停 / CPU / 内存 / 存储」合成一句结论，明细写在副标题。
            val cpu = ServerAdminCenter.cpuPercent
            val mem = ServerAdminCenter.memoryPercent
            val storageRatio = if (storage > 0 && storageTotal > 0) {
                storage.toDouble() / storageTotal
            } else {
                0.0
            }
            val health = when {
                lifecycle?.isClosed == true -> ServerHealthLevel.Bad
                lifecycle?.blocksWrites == true -> ServerHealthLevel.Warn
                !connected -> ServerHealthLevel.Warn
                cpu >= 85 || mem >= 90 || storageRatio >= 0.95 -> ServerHealthLevel.Bad
                cpu >= 65 || mem >= 75 || storageRatio >= 0.85 -> ServerHealthLevel.Warn
                else -> ServerHealthLevel.Good
            }
            val healthLabel = when (health) {
                ServerHealthLevel.Good -> s.serverStatusHealthGood
                ServerHealthLevel.Warn -> s.serverStatusHealthWarn
                ServerHealthLevel.Bad -> s.serverStatusHealthBad
            }
            val healthDetail = if (cpu >= 0 && mem >= 0) {
                s.serverStatusHealthDetail(cpu.toInt(), mem.toInt())
            } else {
                null
            }
            SettingRow(
                icon = Icons.Filled.HealthAndSafety,
                title = s.serverStatusHealth,
                subtitle = healthDetail?.let { "$healthLabel · $it" } ?: healthLabel,
                onClick = {},
                trailing = {},
            )

            // 低带宽模式：这一页只显示状态（右侧写「只读」），开关在服务器管理页，
            // 同一个设置项不会有两个可点的地方。
            SettingRow(
                icon = Icons.Filled.BatterySaver,
                title = s.serverStatusLowBandwidth,
                subtitle = if (DataSaver.lowBandwidth) {
                    s.serverStatusLowBandwidthOn
                } else {
                    s.serverStatusLowBandwidthOff
                },
                onClick = {},
                trailing = {
                    Text(
                        s.serverStatusReadOnly,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
            )
            // 关停计划：只显示状态，排期 / 取消在服务器管理 → 停服公告。
            val shutdownText = when {
                lifecycle == null -> s.lifecycleRunning
                lifecycle.isClosed -> s.lifecycleClosed
                else -> lifecycle.timelineLabel()
            }
            StatusFactRow(Icons.Filled.EventBusy, s.serverStatusShutdown, shutdownText)

            // 服主的实时运行面板（CPU / 内存 / 会话明细）挂在这一页最下面。
            if (isOwner) {
                SettingRow(
                    icon = Icons.Filled.Memory,
                    title = s.serverStatusRuntimePanel,
                    subtitle = s.serverStatusRuntimeSub,
                    onClick = onOpenRuntimePanel,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 服务器管理（第一级页：所有能改的东西 · 服主与服务器管理员可进）
// ---------------------------------------------------------------------------

/**
 * 设置 → 服务器 → **服务器管理**（另一个独立页面）。
 *
 * 用户列出的操作全部从这一页进，且只在这里出现一次：
 * 全服公告 / 停服公告 / 紧急公告 / 公告发布人设置 / 转让服主 / 设为服务器管理员 /
 * 邀请入驻服务器 / 低带宽模式开关 / 其余服务器级设置（名称、成员上限、注册方式、
 * 邀请码、保留天数、头像 → [ServerSettingsScreen]）。
 *
 * 权限：转让服主、公告发布人、设为服务器管理员、低带宽开关、服务器设置这些服务端
 * 写接口都是 `requireOwner`，所以只有服主看得到；服务器管理员只剩「发全服公告（服主
 * 允许时）」和「邀请入驻」，页面顶部那张卡说明这一点。
 */
@Composable
fun ServerManagementScreen(
    serverAddress: String,
    isOwner: Boolean,
    onOpenServerSettings: () -> Unit = {},
    onOpenAnnouncementSettings: () -> Unit = {},
    onBack: () -> Unit,
) {
    val s = LocalStrings.current
    var page by remember { mutableStateOf(ManagePage.None) }
    // 宽屏右栏槽位：这一页本身就在右栏里（由 ServerSectionRows 塞进来），
    // 它下面的三级页（服务器管理员名单）继续压在同一个右栏里，
    // 这样返回是「名单 → 服务器管理」，左栏导航全程可见，不会整屏弹 Dialog。
    val secondary = LocalSecondaryPage.current
    val lowBandwidthOn = DataSaver.lowBandwidth
    val saving = ServerAdminCenter.lowBandwidthSaving

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            AppTopBar(
                title = s.serverManageSection,
                subtitle = s.serverManageSectionSub,
                onBack = onBack,
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
        ) {
            InfoCard(
                icon = Icons.Filled.AdminPanelSettings,
                title = s.serverManageSection,
                text = if (isOwner) s.serverManagePageIntro else s.serverManageAdminScope,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )

            // -- 公告 --------------------------------------------------------
            SectionLabel(s.serverManageGroupAnnounce)
            SettingRow(
                icon = Icons.Filled.Campaign,
                title = s.serverManageAnnounce,
                subtitle = if (isOwner || ServerAdminCenter.adminPostOn) {
                    s.serverManageAnnounceSub
                } else {
                    s.serverManageAnnounceBlocked
                },
                onClick = { ServerLifecycleCenter.onOpenAnnouncement?.invoke() },
            )
            if (isOwner) {
                // 停服公告 / 紧急公告：各一行入口 + 全屏表单（ui/ServerLifecycleScreen.kt）。
                ServerLifecycleEntryRow()
                UrgentNoticeEntryRow()
                SettingRow(
                    icon = Icons.Filled.Campaign,
                    title = s.announcePostersTitle,
                    subtitle = if (ServerAdminCenter.adminPostOn) {
                        s.announceAdminCanPost
                    } else {
                        s.announceReadOnly
                    },
                    onClick = onOpenAnnouncementSettings,
                )
            }

            // -- 成员与权限 --------------------------------------------------
            SectionLabel(s.serverManageGroupMembers)
            if (isOwner) {
                // 服务器管理员 ≠ 群管理员：页面说明与名单在 ui/ServerAdminScreen.kt。
                SettingRow(
                    icon = Icons.Filled.AdminPanelSettings,
                    title = s.serverManageAdmins,
                    subtitle = s.serverManageAdminsSub,
                    onClick = {
                        if (secondary != null) {
                            // 宽屏：名单压在右栏里（服务器管理 → 名单），返回回上一层。
                            secondary.push("server-admins") {
                                ServerAdminScreen(onBack = { secondary.pop() })
                            }
                        } else {
                            page = ManagePage.Admins
                        }
                    },
                )
                SettingRow(
                    icon = Icons.Filled.SwapHoriz,
                    title = s.serverManageTransfer,
                    subtitle = s.serverManageTransferSub,
                    danger = true,
                    onClick = { page = ManagePage.Transfer },
                )
            }
            SettingRow(
                icon = Icons.Filled.GroupAdd,
                title = s.serverManageInvite,
                subtitle = s.serverManageInviteSub,
                onClick = { page = ManagePage.Invite },
            )

            // -- 服务器设置 --------------------------------------------------
            if (isOwner) {
                SectionLabel(s.serverManageGroupConfig)
                // 低带宽开关：全 App 唯一一处。服务器状态页只显示状态（只读）。
                SettingRow(
                    icon = Icons.Filled.BatterySaver,
                    title = s.serverManageLowBandwidth,
                    subtitle = if (lowBandwidthOn) {
                        s.serverStatusLowBandwidthOn
                    } else {
                        s.serverStatusLowBandwidthOff
                    },
                    onClick = {
                        if (!saving) ServerAdminCenter.onToggleLowBandwidth?.invoke(!lowBandwidthOn)
                    },
                    trailing = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (saving) {
                                Text(
                                    s.adminSaving,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = lowBandwidthOn,
                                onCheckedChange = { checked ->
                                    if (!saving) ServerAdminCenter.onToggleLowBandwidth?.invoke(checked)
                                },
                                enabled = !saving,
                            )
                        }
                    },
                )
                Text(
                    s.serverManageLowBandwidthSub,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                // 其余服务器级设置（名称 / 成员上限 / 注册方式 / 邀请码 / 保留 / 头像）
                // 在 ui/MiscScreens.kt 的 ServerSettingsScreen，入口只有这一条。
                SettingRow(
                    icon = Icons.Filled.Tune,
                    title = s.serverManageSettings,
                    subtitle = s.serverManageSettingsSub,
                    onClick = onOpenServerSettings,
                )
            }
        }
    }

    when (page) {
        ManagePage.None -> Unit
        ManagePage.Admins -> FullScreenPage(onClose = { page = ManagePage.None }) {
            ServerAdminScreen(onBack = { page = ManagePage.None })
        }
        ManagePage.Transfer -> TransferOwnerDialog(onDismiss = { page = ManagePage.None })
        ManagePage.Invite -> ServerInviteDialog(
            serverAddress = serverAddress,
            onDismiss = { page = ManagePage.None },
        )
    }
}

/** 全屏页容器：和 `ServerLifecycleScreen` 用同一套（撑满窗口，返回键即关闭）。 */
@Composable
private fun FullScreenPage(onClose: () -> Unit, content: @Composable () -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            content()
        }
    }
}
/**
 * 设置 → 服务器管理 → 设置服务器管理员。
 *
 * 页面只做三件事：说明「服务器管理员 ≠ 群管理员」、按 **昵称或 ID** 找人、
 * 把找到的人加进 / 移出服务端的 `announcementPosters` 名单。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerAdminScreen(onBack: () -> Unit) {
    val s = LocalStrings.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var lookup by remember { mutableStateOf<UserLookup?>(null) }
    var busyId by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }

    val debounced = rememberDebouncedValue(query)
    LaunchedEffect(debounced) {
        val q = debounced.trim()
        if (q.isEmpty()) {
            lookup = null
            return@LaunchedEffect
        }
        searching = true
        lookup = UserDirectory.exact(context, q, s)
        searching = false
    }

    val admins = ServerAdminCenter.adminIds

    Scaffold(
        topBar = {
            AppTopBar(
                title = s.serverAdminTitle,
                subtitle = s.serverManageAdminsSub,
                onBack = onBack,
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            InfoCard(
                icon = Icons.Filled.AdminPanelSettings,
                title = s.serverAdminTitle,
                text = s.serverAdminExplain,
            )

            message?.let { text ->
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
            }

            // -- 搜索：昵称或 ID 都能查 ------------------------------------
            Text(s.serverAdminSearchTitle, style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(s.serverAdminSearchHint) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (searching) {
                Text(
                    s.serverAdminSearching,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val hit = lookup?.first
            if (hit != null) {
                val already = admins.contains(hit.id)
                UserHitCard(
                    hit = hit,
                    busy = busyId == hit.id,
                    addLabel = if (already) s.serverAdminRevoke else s.serverAdminGrant,
                    onAdd = {
                        if (busyId.isNotBlank()) return@UserHitCard
                        busyId = hit.id
                        scope.launch {
                            val error = ServerAdminCenter.setAdmin(hit.id, hit.nickname, !already)
                            busyId = ""
                            message = error ?: if (already) {
                                s.serverAdminRevoked(hit.nickname)
                            } else {
                                s.serverAdminGranted(hit.nickname)
                            }
                        }
                    },
                )
                if (hit.id == ServerAdminCenter.ownerId) {
                    Text(
                        s.serverAdminIsOwner,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (lookup != null && !searching) {
                Text(
                    s.serverAdminNotFound,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(4.dp))
            Text(s.serverAdminListTitle, style = MaterialTheme.typography.titleSmall)
            if (admins.isEmpty()) {
                Text(
                    s.serverAdminEmpty,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                admins.forEach { id ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (busyId.isNotBlank()) return@clickable
                                busyId = id
                                scope.launch {
                                    val error = ServerAdminCenter.setAdmin(id, "", false)
                                    busyId = ""
                                    message = error ?: s.serverAdminRevoked(ServerAdminCenter.nameOf(id))
                                }
                            }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Avatar(
                            text = ServerAdminCenter.nameOf(id).take(1),
                            color = MaterialTheme.colorScheme.primary,
                            size = 40.dp,
                            corner = 12.dp,
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                ServerAdminCenter.nameOf(id),
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                if (id == ServerAdminCenter.myUserId) s.serverAdminMe else s.serverManageAdmins,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(
                            onClick = {
                                if (busyId.isNotBlank()) return@TextButton
                                busyId = id
                                scope.launch {
                                    val error = ServerAdminCenter.setAdmin(id, "", false)
                                    busyId = ""
                                    message = error ?: s.serverAdminRevoked(ServerAdminCenter.nameOf(id))
                                }
                            },
                            enabled = busyId != id,
                        ) {
                            Icon(
                                Icons.Filled.PersonRemove,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(s.serverAdminRevoke)
                        }
                    }
                }
            }

            InfoCard(
                icon = Icons.Filled.Campaign,
                title = s.serverAdminPowerTitle,
                text = if (ServerAdminCenter.adminPostOn) {
                    s.serverAdminPowerOn
                } else {
                    s.serverAdminPowerOff
                },
            )
        }
    }
}

/**
 * 转让服主：**搜索昵称或 ID** 的选择器（替换原来只能在成员列表里点的选择器）。
 *
 * 真正的 `POST /admin/transfer-owner` 由宿主发（它要顺手清掉 `isOwner`、统计
 * 缓存并 toast），这里只负责选人 + 二次确认。
 */
@Composable
fun TransferOwnerDialog(onDismiss: () -> Unit) {
    val s: Strings = LocalStrings.current
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var lookup by remember { mutableStateOf<UserLookup?>(null) }
    var searching by remember { mutableStateOf(false) }

    val debounced = rememberDebouncedValue(query)
    LaunchedEffect(debounced) {
        val q = debounced.trim()
        if (q.isEmpty()) {
            lookup = null
            return@LaunchedEffect
        }
        searching = true
        lookup = UserDirectory.exact(context, q, s)
        searching = false
    }

    val hit = lookup?.first
    val canTransfer = hit != null &&
        hit.id.isNotBlank() &&
        hit.id != ServerAdminCenter.myUserId &&
        hit.id != ServerAdminCenter.ownerId

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.serverManageTransfer) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(s.serverTransferExplain, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(s.serverTransferHint) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                when {
                    searching -> Text(s.serverAdminSearching, style = MaterialTheme.typography.bodySmall)
                    hit != null -> {
                        UserHitCard(hit = hit)
                        Text(
                            if (canTransfer) s.serverTransferWarn else s.serverTransferSelf,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (canTransfer) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    lookup != null -> Text(
                        s.serverAdminNotFound,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val target = hit ?: return@TextButton
                    if (!canTransfer) return@TextButton
                    ServerAdminCenter.onTransferOwner?.invoke(target.nickname)
                    onDismiss()
                },
                enabled = canTransfer,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text(s.serverTransferConfirm) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(s.commonCancel) }
        },
    )
}

/**
 * 邀请别人加入服务器：按 **ID 或昵称** 搜人，然后把服务器地址发给他。
 *
 * 服务端没有「直接把人塞进服务器」的接口（注册方式 open/invite/closed 由服主在
 * 服务器设置里定），所以这里的邀请 = 加好友 + 把 `chatui://join?server=…`
 * 链接发给对方：对方点开就填好了地址，注册或登录即可。
 */
@Composable
fun ServerInviteDialog(
    serverAddress: String,
    onDismiss: () -> Unit,
) {
    val s: Strings = LocalStrings.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var lookup by remember { mutableStateOf<UserLookup?>(null) }
    var searching by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    val debounced = rememberDebouncedValue(query)
    val trimmedAddress = serverAddress.trim()
    val inviteLink = remember(trimmedAddress) {
        if (trimmedAddress.isBlank()) "" else "chatui://join?server=" + android.net.Uri.encode(trimmedAddress)
    }

    LaunchedEffect(debounced) {
        val q = debounced.trim()
        if (q.isEmpty()) {
            lookup = null
            return@LaunchedEffect
        }
        searching = true
        lookup = UserDirectory.exact(context, q, s)
        searching = false
    }

    val hit = lookup?.first

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.serverManageInvite) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    s.serverInviteExplain,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(s.serverAdminSearchHint) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (searching) {
                    Text(s.serverAdminSearching, style = MaterialTheme.typography.bodySmall)
                }
                hit?.let { target ->
                    UserHitCard(
                        hit = target,
                        busy = busy,
                        addLabel = s.serverInviteSend,
                        onAdd = {
                            if (busy) return@UserHitCard
                            busy = true
                            scope.launch {
                                val error = UserDirectory.addFriend(context, target.nickname, s)
                                busy = false
                                message = error ?: s.serverInviteSent
                            }
                        },
                    )
                }
                if (lookup != null && hit == null && !searching) {
                    Text(
                        s.serverAdminNotFound,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                message?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (inviteLink.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(s.serverInviteLinkTitle, style = MaterialTheme.typography.labelLarge)
                            Text(
                                inviteLink,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (inviteLink.isBlank()) return@TextButton
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    clipboard?.setPrimaryClip(ClipData.newPlainText(inviteLink, inviteLink))
                    message = s.serverInviteCopied
                },
                enabled = inviteLink.isNotBlank(),
            ) { Text(s.serverInviteCopy) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(s.commonClose) }
        },
    )
}
