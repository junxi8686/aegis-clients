package com.aegis.chat

import android.Manifest
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.aegis.chat.crypto.IdentityKeys
import com.aegis.chat.call.CallController
import com.aegis.chat.call.CallMedia
import com.aegis.chat.call.CallPermissions
import com.aegis.chat.call.CallPhase
import com.aegis.chat.call.CallPipPolicy
import com.aegis.chat.call.SessionCallTransport
import com.aegis.chat.call.WebRtcEngine
import com.aegis.chat.data.Account
import com.aegis.chat.data.AegisBackup
import com.aegis.chat.data.AegisBackupCodec
import com.aegis.chat.data.ArchiveStore
import com.aegis.chat.data.BackAction
import com.aegis.chat.data.BackgroundSync
import com.aegis.chat.data.ChatCache
import com.aegis.chat.data.ChatCacheBackupRepository
import com.aegis.chat.data.DataSaver
import com.aegis.chat.data.DeviceItem
import com.aegis.chat.data.HighlightExcerpt
import com.aegis.chat.data.HighlightItem
import com.aegis.chat.data.HighlightKind
import com.aegis.chat.data.RoomFileItem
import com.aegis.chat.data.RoomFilePage
import com.aegis.chat.data.RoomFileStats
import com.aegis.chat.data.RoomPoll
import com.aegis.chat.data.RealtimeHub
import com.aegis.chat.data.DraftStore
import com.aegis.chat.data.Friend
import com.aegis.chat.data.GuidePrompts
import com.aegis.chat.data.HomeRow
import com.aegis.chat.data.LinkStatusStore
import com.aegis.chat.data.Message
import com.aegis.chat.data.MigrateClient
import com.aegis.chat.data.MigrateImportReport
import com.aegis.chat.data.NavigationPolicy
import com.aegis.chat.data.NetworkMonitor
import com.aegis.chat.data.NotificationPlanner
import com.aegis.chat.data.NotificationSettings
import com.aegis.chat.data.OfflineHub
import com.aegis.chat.data.OtherAccount
import com.aegis.chat.data.Post
import com.aegis.chat.data.PrefsDraftStorage
import com.aegis.chat.data.ReadTracker
import com.aegis.chat.data.ReconnectSignal
import com.aegis.chat.data.RequestCoalescer
import com.aegis.chat.data.ServerEntry
import com.aegis.chat.data.VoiceRecorder
import com.aegis.chat.data.AppVisibility
import com.aegis.chat.data.formatFileSize
import com.aegis.chat.data.parseRoomExtrasMillis
import com.aegis.chat.log.AppLog
import com.aegis.chat.net.VersionCompat
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.e2ee.ApiClientE2eeApi
import com.aegis.chat.e2ee.E2eeAccount
import com.aegis.chat.e2ee.KeystoreSecretStore
import com.aegis.chat.e2ee.RoomEncryption
import com.aegis.chat.net.AdminSettings
import com.aegis.chat.net.AdminStats
import com.aegis.chat.net.ApiClient
import com.aegis.chat.net.ApiException
import com.aegis.chat.net.AuthResult
import com.aegis.chat.net.DeviceDto
import com.aegis.chat.net.EndpointParser
import com.aegis.chat.net.FriendDto
import com.aegis.chat.net.FriendRequestDto
import com.aegis.chat.net.InviteLinkDto
import com.aegis.chat.net.JoinPreviewDto
import com.aegis.chat.net.JoinRequestDto
import com.aegis.chat.net.LoginPolicy
import com.aegis.chat.net.MigrateTargetDto
import com.aegis.chat.net.PostDto
import com.aegis.chat.net.ProfileStore
import com.aegis.chat.net.RoomDto
import com.aegis.chat.net.RoomInviteDto
import com.aegis.chat.net.RoomMember
import com.aegis.chat.net.RoomPermissions
import com.aegis.chat.net.memberCountOrSize
import com.aegis.chat.net.ScanPayload
import com.aegis.chat.net.ScanPayloadParser
import com.aegis.chat.net.ServerInfo
import com.aegis.chat.net.ServerStore
import com.aegis.chat.net.StoredAccount
import com.aegis.chat.net.StoredServer
import com.aegis.chat.net.TlsPinning
import com.aegis.chat.net.UserProfileDto
import com.aegis.chat.net.userMessage
import com.aegis.chat.notify.ChatNotificationManager
// 平台缝（phase 3 / S2）：安装宿主 context + 把 `AppEnv` provide 到 Compose 根节点。
import com.aegis.chat.platform.AndroidPlatform
import com.aegis.chat.platform.ProvideAppEnv
import com.aegis.chat.platform.rememberAndroidAppEnv
import com.aegis.chat.service.ConnectionService
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import com.aegis.chat.ui.AnnouncementApi
import com.aegis.chat.ui.AnnouncementController
import com.aegis.chat.ui.AnnouncementInfoCard
import com.aegis.chat.ui.AnnouncementPostConfirmDialog
import com.aegis.chat.ui.AnnouncementPostersDialog
import com.aegis.chat.ui.AnnouncementPolicy
import com.aegis.chat.ui.AnnouncementPrefs
import com.aegis.chat.ui.NoticeBanner
import com.aegis.chat.ui.NoticeFullDialog
import com.aegis.chat.ui.MentionAll
import com.aegis.chat.ui.Mutes
import com.aegis.chat.ui.TOO_MANY_MENTIONS_HINT
import com.aegis.chat.ui.Recall
import com.aegis.chat.ui.announcementErrorMessage
import com.aegis.chat.ui.isAnnouncementRoom
import com.aegis.chat.ui.ANNOUNCEMENT_ROOM_ID
import com.aegis.chat.ui.ANNOUNCEMENT_ROOM_KIND
import com.aegis.chat.ui.rememberNowMillis
import com.aegis.chat.ui.AboutScreen
import com.aegis.chat.ui.AdaptiveScope
import com.aegis.chat.ui.AdaptiveWidth
import com.aegis.chat.ui.ConversationEmptyPane
import com.aegis.chat.ui.OfflineDialogHost
import com.aegis.chat.ui.ConversationListPane
import com.aegis.chat.ui.chatHeaderTitle
import com.aegis.chat.ui.MainNavigationRail
import com.aegis.chat.ui.WidthClass
import com.aegis.chat.ui.totalUnreadOf
import com.aegis.chat.ui.AccountChooserDialog
import com.aegis.chat.ui.AddFriendScreen
import com.aegis.chat.ui.AddServerScreen
import com.aegis.chat.ui.AdminScreen
import com.aegis.chat.ui.AdminStatsView
import com.aegis.chat.ui.ArchiveScreen
import com.aegis.chat.ui.AuthScreen
import com.aegis.chat.ui.BackupController
import com.aegis.chat.ui.BackupHost
import com.aegis.chat.ui.BackupScreen
import com.aegis.chat.ui.MigrateScreen
import com.aegis.chat.ui.DeleteAccountDialog
import com.aegis.chat.ui.E2eeProblem
import com.aegis.chat.ui.E2eeProblemDialog
import com.aegis.chat.ui.E2eeProblemKind
import com.aegis.chat.ui.E2eeRoomKeyEntry
import com.aegis.chat.ui.E2EE_UI_VISIBLE
import com.aegis.chat.ui.e2eeProblemFor
import com.aegis.chat.ui.KeepAliveEffects
import com.aegis.chat.ui.NotificationGuideSheet
import com.aegis.chat.ui.VersionBlockedDialog
import com.aegis.chat.ui.VersionServerAheadDialog
import com.aegis.chat.ui.VersionServerBehindDialog
import com.aegis.chat.ui.VoicePlayback
import com.aegis.chat.ui.VoiceRecordDialog
import com.aegis.chat.ui.RealtimeBackgroundPrefs
import com.aegis.chat.ui.BlocklistScreen
import com.aegis.chat.ui.ChatBackground
import com.aegis.chat.ui.ChatBackgroundScreen
import com.aegis.chat.ui.ChatScreen
import com.aegis.chat.ui.ChatSession
import com.aegis.chat.ui.ChatUiTheme
import com.aegis.chat.ui.ConnectionStatusBar
import com.aegis.chat.ui.CallOverlayScreen
import com.aegis.chat.ui.CustomChatBackground
import com.aegis.chat.ui.DevicesScreen
import com.aegis.chat.ui.DocumentRead
import com.aegis.chat.ui.AddFriendDraft
import com.aegis.chat.ui.EditProfileScreen
import com.aegis.chat.ui.CreateGroupDialog
import com.aegis.chat.ui.FriendProfileScreen
import com.aegis.chat.ui.FriendLocalPrefs
import com.aegis.chat.ui.FriendSettingsScreen
import com.aegis.chat.ui.FriendVerificationScreen
import com.aegis.chat.ui.GroupInviteFriendsDialog
import com.aegis.chat.ui.GroupReviewScreen
import com.aegis.chat.ui.GroupInfoScreen
import com.aegis.chat.ui.HomeActions
import com.aegis.chat.ui.HomeScreen
import com.aegis.chat.ui.HomeUiState

import com.aegis.chat.ui.ImageLoader
import com.aegis.chat.ui.InfoDialog
import com.aegis.chat.ui.JoinGroupDialog
import com.aegis.chat.ui.LeaveServerDialog
import com.aegis.chat.ui.LocalOwnAvatar
import com.aegis.chat.ui.MediaResult
import com.aegis.chat.ui.NewChatDialog
import com.aegis.chat.ui.NightMode
import com.aegis.chat.ui.NightModeDialog
import com.aegis.chat.ui.NotificationPrefs
import com.aegis.chat.ui.NotificationPrefsStore
import com.aegis.chat.ui.NotificationsScreen
import com.aegis.chat.ui.OFFICIAL_SERVER_BASE_URL
import com.aegis.chat.ui.OtherAccountsScreen
import com.aegis.chat.ui.PostComposerSheet
import com.aegis.chat.ui.QrDecoder
import com.aegis.chat.ui.RememberUidDialog
import com.aegis.chat.ui.ScanResultUi
import com.aegis.chat.ui.ScanScreen
import com.aegis.chat.ui.HighlightsScreen
import com.aegis.chat.ui.MessageJump
import com.aegis.chat.ui.PollCreateScreen
import com.aegis.chat.ui.RoomFilesScreen
import com.aegis.chat.ui.SearchScreen
import com.aegis.chat.ui.ScreenCaptureWatcher
import com.aegis.chat.ui.SecretChatInfoScreen
import com.aegis.chat.ui.SecretChatPrivacy
import com.aegis.chat.ui.SecretKeyAutoResendRow
import com.aegis.chat.ui.SecureWindowEffect
import com.aegis.chat.ui.ServerAvatar
import com.aegis.chat.ui.rememberHostActivity
import com.aegis.chat.ui.rememberSecretChatScreenState
import com.aegis.chat.ui.ServerAdminCenter
import com.aegis.chat.ui.ServerInviteDialog
import com.aegis.chat.ui.ServerLifecycleCenter
import com.aegis.chat.ui.ServerLifecycleHost
import com.aegis.chat.ui.ServerInviteSheet
import com.aegis.chat.ui.ServerSettingsScreen
import com.aegis.chat.ui.ServersScreen
import com.aegis.chat.ui.ShareProfileSheet
import com.aegis.chat.ui.DynamicColorPrefs
import com.aegis.chat.ui.ThemeAccent
import com.aegis.chat.ui.ThemeColorsScreen
import com.aegis.chat.ui.anim.LocalAnimationsEnabled
import com.aegis.chat.ui.anim.Motion
import com.aegis.chat.ui.VerifyServerScreen
import com.aegis.chat.ui.compressImage
import com.aegis.chat.ui.decodeImageBitmap
import com.aegis.chat.ui.identityColor
import com.aegis.chat.ui.imageFileName
import com.aegis.chat.ui.isNightNow
import com.aegis.chat.ui.openChatAttachment
import com.aegis.chat.ui.readImageBytes
import com.aegis.chat.ui.readPickedDocument
import com.aegis.chat.ui.rememberMediaController
import com.aegis.chat.ui.reportMediaFailure
import com.aegis.chat.ui.saveChatAttachment
import com.aegis.chat.ui.squareAvatarJpeg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class Screen {
    Servers,
    AddServer,
    VerifyServer,
    Auth,
    Home,
    Chat,
    Devices,
    Archive,
    ServerSettings,
    About,
    EditProfile,
    Search,
    Notifications,
    ChatBackground,
    ThemeColors,
    Admin,
    AddFriend,
    OtherAccounts,
    FriendProfile,
    FriendSettings,
    FriendRequests,
    Blacklist,
    GroupInfo,
    /** 私密聊天（e2ee）的信息页：端到端加密说明 + 隐私（禁止截屏/录屏）开关。 */
    SecretChatInfo,
    Scan,
    Backup,
    /** 0.1.6 换手机迁移向导（ui/MigrateScreen.kt）：和上面的服务器迁移是两件事。 */
    DeviceMigrate,

    /** 0.1.10 群文件 / 相册 / 语音（`ui/RoomFilesScreen.kt`）。 */
    RoomFiles,

    /** 0.1.10 精华消息（`ui/HighlightsScreen.kt`）。 */
    Highlights,

    /** 0.1.10 发起群投票（`ui/PollScreen.kt` 的 `PollCreateScreen`）。 */
    PollCreate,

    /** 0.1.14 通讯录「群审核」：别人邀请我进群 / 别人申请进我的群。 */
    GroupReview,
}

/** Used to decide whether a navigation transition slides forward or back. */
private fun depth(screen: Screen): Int = when (screen) {
    Screen.Servers -> 0
    Screen.AddServer, Screen.Home -> 1
    else -> 2
}

/** Backend attachment cap is 10 MB; keep a margin for the base64 envelope. */
private const val MAX_UPLOAD_BYTES = 8 * 1024 * 1024

/**
 * 掉线轻提示的去抖窗口：重连循环抖动时 30 秒内只提示一次。
 *
 * 连接状态**不进系统通知**（用户要求），只在界面里用 Snackbar 提示一次，
 * 见 [ChatApp] 里那段 link 状态提示。顶层的 private const：ChatApp 是顶层
 * composable，读不到 MainActivity 的私有成员。
 */
private const val LINK_NOTICE_DEBOUNCE_MS = 30_000L

/**
 * 服务器关停 / 紧急公告的前台轮询间隔。
 *
 * 服务端 `/server/info` 带内容哈希 ETag，没变化时回 304（`ServerLifecycleCenter`
 * 直接跳过解析），所以 15 秒一次的代价很小。但它是**唯一**能让「服主刚发的紧急
 * 公告」在用户任何一个页面上自动弹出的通道：WS 里没有 `notice_updated` 事件，
 * 以前只在连上/重连时拉一次，用户不重启就永远看不到。
 */
private const val LIFECYCLE_POLL_MS = 15_000L

/**
 * 群公告板的兜底回看间隔（只有群/频道会跑）。
 *
 * 主通道是 WS 的 `notice_updated` / `notice_read`（见 `data/NoticeHub.kt`），
 * 这条 20 秒的轮询只负责「推送在断线窗口里漏掉了」的那种情况。以前是 180 秒
 * 而且**私聊也照打**（服务端对 DM 直接 400），日志里全是 `GET /notice` 报错。
 */
private const val NOTICE_POLL_MS = 20_000L

/**
 * 聊天页里「服务端单独挂着的资源」（群投票列表 / 票数、群精华）的自动重拉间隔。
 *
 * 注意：投票从 0.1.14 起**画在消息列表里**了（跟着消息一起滚），但它仍然是独立
 * 资源、靠这里轮询，不是消息流的一部分。
 *
 * 服务端有 `poll_updated` 这类 WS 帧，但把它们加进 `ServerEvent` 会动到 shared
 * 模块的 sealed 契约（桌面端有穷尽 when），这一轮用固定轮询兜住：页面开着时
 * 20 秒一次，离开就随 effect 停掉。
 */
private const val CHAT_EXTRAS_POLL_MS = 20_000L

/**
 * 前台兜底同步 `/rooms` 的间隔。
 *
 * WS 是主通道；这一条只负责「断线窗口里漏掉的帧」——会话列表的预览/未读/时间、
 * 房间名与权限、禁言状态。`/rooms` 带 ETag，没变化时是 304（不解析、不覆盖），
 * 所以 30 秒一次的代价很小。后台不跑（`AppVisibility.isForeground` 拦掉）。
 */
private const val BACKGROUND_SYNC_MS = 30_000L

/** 「设置 → 服务器状态」页的自动刷新间隔（开着设置页时生效，只对服主发请求）。 */
private const val STATUS_PAGE_POLL_MS = 15_000L

/** 底部/侧栏「设置」是 HomeScreen 的第几个 tab（和 `homeActions.onTab` 的口径一致）。 */
private const val SETTINGS_TAB = 3

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // ── 平台缝安装（phase 3 / S2）──────────────────────────────────────────
        // 全进程最早的一处，必须早于任何 shared 读平台事实的调用：
        //  - `AnimScale.animationsEnabled()` 在 `AndroidPlatform.appContextOrNull()`
        //    为空时 fail-open 返回 `true` → 关了动画的用户会重新看到动效
        //    （S3-a 为此在 `ui/anim/SystemAnimations.kt` 留了一段兼容分支，已随本次接线删除）；
        //  - `AndroidWindowController`（FLAG_SECURE / 窗口标题 / 系统栏极性）只在
        //    拿到当前 Activity 时才有窗口可操作。
        // 放在 `AppLog` / `enableEdgeToEdge` / `setContent` 之前，所以之后任何一次
        // seam 读取（包括崩溃处理器里构造通知）拿到的都是真值。
        AndroidPlatform.install(this)
        // provider 而不是直接存 Activity 引用：重建（旋转、语言切换）时新实例的
        // onCreate 会重新注册，旧实例在 onDestroy 里只清掉属于自己的那一个。
        // 直接存引用会把整棵 View 树泄漏到进程结束。
        AndroidPlatform.setActivityProvider { this }
        // First thing after the runtime is up: a fatal error (the 1:1 call media
        // path used to die this way) is appended to the exported log + persisted
        // to disk before the default handler kills the process.
        AppLog.installCrashHandler(applicationContext)
        AppLog.call("app onCreate incomingCall=${intent?.action.orEmpty()}")
        enableEdgeToEdge()
        intent?.getStringExtra(ChatNotificationManager.EXTRA_ROOM_ID)?.let { roomId ->
            if (roomId.isNotBlank()) pendingRoomId.value = roomId
        }
        setContent {
            // 整个 Compose 树的根只提供一次宿主环境（S2）：`ChatUiTheme` 及其下
            // 所有界面（含以后从 shared 搬来的 UI）读 `LocalAppEnv` 就拿到
            // Prefs / Notifier / FileStore / AudioPlayer / SysSettings /
            // WindowController / NetworkGate。
            // `rememberAndroidAppEnv()` 只用 applicationContext 构造；要窗口的操作
            // （FLAG_SECURE、标题）在调用时经 `AndroidPlatform.activityOrNull()`
            // 取当前 Activity，所以这里不需要 `LocalContext.current as Activity`。
            ProvideAppEnv(rememberAndroidAppEnv()) {
                ChatApp()
            }
        }
    }

    override fun onDestroy() {
        // 只清理仍指向本实例的 provider：重建时新实例已经注册过自己的闭包，
        // 无条件置空会把刚接好的窗口控制断掉。
        if (AndroidPlatform.activityOrNull() === this) {
            AndroidPlatform.setActivityProvider(null)
        }
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(ChatNotificationManager.EXTRA_ROOM_ID)?.let { roomId ->
            if (roomId.isNotBlank()) pendingRoomId.value = roomId
        }
    }

    /** The user pressed Home during a call: shrink into the system PiP window. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (CallPipPolicy.canEnter(Build.VERSION.SDK_INT, pipInCall) && !isInPictureInPictureMode) {
            runCatching { enterPictureInPictureMode(buildPipParams()) }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        // The call screen is a pure function of CallController state, so it keeps
        // rendering (video surface + controls) while in PiP. Nothing to rebind.
    }

    /** Called from Compose whenever the call starts/ends to keep auto-enter in sync. */
    fun refreshPictureInPictureParams() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setPictureInPictureParams(buildPipParams())
            }
        }
    }

    private fun buildPipParams(): PictureInPictureParams {
        val (width, height) = CallPipPolicy.aspectRatio(pipVideo)
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(width, height))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(pipInCall)
        }
        return builder.build()
    }

    companion object {
        /** Deep link target of a tapped message notification (survives recreation). */
        val pendingRoomId = MutableStateFlow<String?>(null)

        /** Mirrors the Compose call state for the Activity-level PiP hooks. */
        @Volatile
        var pipInCall: Boolean = false

        @Volatile
        var pipVideo: Boolean = false
    }
}

@Composable
private fun ChatApp() {
    val context = LocalContext.current
    // Load the bundled certificate before any ApiClient/WsClient is created:
    // the official server is HTTPS with certificate pinning.
    TlsPinning.configure(context.applicationContext)
    // Network callback + foreground flag for the keep-alive socket and poller.
    KeepAliveEffects()
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    // One-shot Material 3 snackbar host pinned to the bottom of the app surface;
    // used for non-blocking notices such as "签名没能保存到服务器".
    val snackbarHostState = remember { SnackbarHostState() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val media = rememberMediaController()
    // The only local state: removed on uninstall, empty on a fresh install.
    val store = remember { ServerStore(context.applicationContext) }
    // Shared switch file for "实时后台"; read by BackgroundSync (FGS/WorkManager).
    RealtimeBackgroundPrefs.attach(context.applicationContext)
    // 0.1.9 省流量：仅 Wi-Fi 下载媒体（本机偏好）在启动时读一次；低带宽模式由
    // 服务器 /server/info 决定，登录/刷新时写入。
    DataSaver.attach(context.applicationContext)
    val profiles = remember { ProfileStore(context.applicationContext) }
    // E2EE secret storage: Android-Keystore-sealed SharedPreferences (falls back
    // to app-private plain storage when the Keystore is unavailable).
    val e2eeSecrets = remember { KeystoreSecretStore(context.applicationContext) }

    var storedServers by remember { mutableStateOf(store.list()) }
    var screen by remember { mutableStateOf(Screen.Servers) }
    // Real back stack: Home -> Server settings -> Server management -> Room
    // back goes one level at a time instead of jumping to the first screen.
    val backStack = remember { mutableStateListOf<Screen>() }

    var tab by remember { mutableStateOf(0) }
    var overlay by remember { mutableStateOf<String?>(null) }
    var infoTitle by remember { mutableStateOf<String?>(null) }
    var infoText by remember { mutableStateOf("") }
    // One encryption problem at a time; kinds already shown stay suppressed for
    // this session so a broken room cannot queue a dialog per message.
    var e2eeProblem by remember { mutableStateOf<E2eeProblem?>(null) }
    // One-shot 保活/自启动 guide (task-19); opened automatically after the first
    // login on this install, and from 设置 → 保活与自启动 afterwards.
    var guideOpen by remember { mutableStateOf(false) }
    val seenE2eeProblems = remember { mutableSetOf<E2eeProblemKind>() }
    var chatTitle by remember { mutableStateOf("") }
    var input by remember { mutableStateOf("") }
    // 0.1.5 草稿：用户在这个会话里动过输入框没有。另一台设备推来的草稿只在
    // 输入框为空、或用户还没改过时才覆盖，绝不冲掉正在打的字。
    var draftDirty by remember { mutableStateOf(false) }
    var replyTo by remember { mutableStateOf<Message?>(null) }
    var backProgress by remember { mutableStateOf(0f) }

    // Voice messages: recording lives here (MediaRecorder), the bubble plays
    // through VoicePlayback.loader with the session's E2EE decryptor.
    val voiceRecorder = remember { VoiceRecorder(context.applicationContext) }
    var voiceRecordOpen by remember { mutableStateOf(false) }
    var voiceElapsed by remember { mutableStateOf(0L) }
    var voiceBusy by remember { mutableStateOf(false) }
    var voiceRecordError by remember { mutableStateOf<String?>(null) }
    var pendingVoice by remember { mutableStateOf<VoiceRecorder.Recording?>(null) }

    // "New channel / new DM" dialog, driven by real REST calls.
    var newChatOpen by remember { mutableStateOf(false) }
    var newChatDm by remember { mutableStateOf(false) }
    var newChatName by remember { mutableStateOf("") }
    var newChatBusy by remember { mutableStateOf(false) }
    var newChatError by remember { mutableStateOf<String?>(null) }

    // Friend verification (real backend task-15): requests + friends + blocks.
    var addFriendBusy by remember { mutableStateOf(false) }
    var addFriendError by remember { mutableStateOf<String?>(null) }
    var addFriendNotice by remember { mutableStateOf<String?>(null) }
    var friendListBusy by remember { mutableStateOf(false) }
    var friendListError by remember { mutableStateOf<String?>(null) }
    // Friend detail → settings (remark / local toggles / block / delete).
    var friendSettingsBusy by remember { mutableStateOf(false) }
    var friendSettingsError by remember { mutableStateOf<String?>(null) }
    var friendRemarkSavedVersion by remember { mutableStateOf(0) }
    var inviteMemberBusy by remember { mutableStateOf(false) }
    var inviteMemberError by remember { mutableStateOf<String?>(null) }
    var inviteSuccessVersion by remember { mutableStateOf(0) }
    // 群聊右上角「邀请别人加入群聊」弹窗（0.1.14 审核制：只发 pending 邀请）。
    var groupInviteBusy by remember { mutableStateOf(false) }
    var groupInviteError by remember { mutableStateOf<String?>(null) }

    // Group / channel management (backend 1.3.0).
    var createGroupOpen by remember { mutableStateOf(false) }
    var createGroupBusy by remember { mutableStateOf(false) }
    var createGroupError by remember { mutableStateOf<String?>(null) }
    var joinGroupOpen by remember { mutableStateOf(false) }
    var joinGroupBusy by remember { mutableStateOf(false) }
    var joinGroupError by remember { mutableStateOf<String?>(null) }
    var joinGroupNotice by remember { mutableStateOf<String?>(null) }
    var joinGroupPreview by remember { mutableStateOf<JoinPreviewDto?>(null) }
    var joinGroupInitialCode by remember { mutableStateOf("") }
    var joinSearchResults by remember { mutableStateOf<List<com.aegis.chat.net.RoomSearchDto>>(emptyList()) }
    var joinSearchBusy by remember { mutableStateOf(false) }
    var joinSearchError by remember { mutableStateOf<String?>(null) }
    // Admin dashboard: host-controlled 1 s auto refresh (owner only).
    var adminAutoRefresh by remember { mutableStateOf(true) }

    // Account deletion (backend 1.6.0) + owner transfer dialogs.
    var deleteAccountOpen by remember { mutableStateOf(false) }
    var deleteAccountPassword by remember { mutableStateOf("") }
    var deleteAccountConfirmText by remember { mutableStateOf("") }
    var deleteAccountBusy by remember { mutableStateOf(false) }
    var deleteAccountError by remember { mutableStateOf<String?>(null) }
    var transferOwnerBusy by remember { mutableStateOf(false) }
    var transferOwnerError by remember { mutableStateOf<String?>(null) }

    // Appearance settings (local only, no server involved).
    // 主题色选择已取消：界面固定用「莫奈取色（默认开，Android 12+）→ 蓝色基线」，
    // accent 只留给旧的调用签名，不再参与取色。
    var accent by remember { mutableStateOf(ThemeAccent.Teal) }
    DynamicColorPrefs.attach(context)
    // Compose-observable persisted switch — no `remember` copy, so the whole app
    // re-themes the moment it is flipped (and survives restarts).
    val monet = DynamicColorPrefs.enabled
    var nightMode by remember { mutableStateOf(NightMode.System) }
    var chatBackground by remember { mutableStateOf(ChatBackground.Default) }
    // Notification switches live in the shared, persisted store (ui-dev owns the
    // screen); the notifier reads the same object through a pure settings model.
    NotificationPrefsStore.attach(context)
    val notificationPrefs = NotificationPrefsStore.current
    var otherNotify by remember { mutableStateOf(true) }
    var bio by remember { mutableStateOf("") }
    var avatarPath by remember { mutableStateOf<String?>(null) }
    // 服务端头像（PATCH /users/me 的返回值）：别人看到的就是这一张，本地文件只是兜底。
    var avatarId by remember { mutableStateOf<String?>(null) }
    var avatarUrl by remember { mutableStateOf<String?>(null) }

    // Active session (mirrored from ServerStore, never from demo data).
    var activeServerId by remember { mutableStateOf<String?>(null) }
    var activeAccountId by remember { mutableStateOf<String?>(null) }
    // 归档集合：以前只存在内存里，关掉 App 就丢 → 归档过的会话会重新冒出来。
    // 现在按 (server, account) 分桶持久化到 SharedPreferences。
    val archiveStore = remember(activeServerId, activeAccountId) {
        ArchiveStore(context, "${activeServerId ?: "-"}:${activeAccountId ?: "-"}")
    }
    val archivedIds = remember(archiveStore) {
        mutableStateListOf<String>().apply { addAll(archiveStore.load()) }
    }
    var nickname by remember { mutableStateOf("") }
    var userId by remember { mutableStateOf("") }
    var serverName by remember { mutableStateOf("") }
    var serverAddress by remember { mutableStateOf("") }
    var serverRegistration by remember { mutableStateOf("") }
    var serverRetentionDays by remember { mutableStateOf(0) }
    var isOwner by remember { mutableStateOf(false) }

    // Server/client compatibility (backend /server/info 1.7+).
    var serverApiVersion by remember { mutableStateOf<String?>(null) }
    var serverMinClientVersion by remember { mutableStateOf<String?>(null) }
    var serverFeatures by remember { mutableStateOf<Set<String>>(emptySet()) }
    var versionWarningDismissed by remember { mutableStateOf(false) }
    // 0.1.9 版本不一致提示（task-46）：服务器版本/建议版本 + 当前该弹哪个框。
    var serverVersion by remember { mutableStateOf<String?>(null) }
    var serverRecommendedVersion by remember { mutableStateOf<String?>(null) }
    var versionPrompt by remember { mutableStateOf<VersionCompat.Assessment?>(null) }
    // 「同 (serverId, serverVersion, clientVersion) 只弹一次」的去重表（本次进程内）。
    val versionPromptSeen = remember { mutableSetOf<String>() }
    // 设置 → 关于 →「重新检查」的状态。
    var versionRechecking by remember { mutableStateOf(false) }
    var versionRecheckMessage by remember { mutableStateOf<String?>(null) }

    // Add-server / auth flow state.
    var addHost by remember { mutableStateOf("") }
    var addBusy by remember { mutableStateOf(false) }
    var addError by remember { mutableStateOf<String?>(null) }
    var pendingBaseUrl by remember { mutableStateOf("") }
    var pendingServerInfo by remember { mutableStateOf<ServerInfo?>(null) }
    var authNickname by remember { mutableStateOf("") }
    var authServerName by remember { mutableStateOf("") }
    var authBusy by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }
    // 注册成功后必须让用户记住这个数字 ID。非 null 就显示不可关闭的提醒
    // （只在注册成功那一次赋值，登录、冷启动恢复都不会设置它）。
    var rememberUid by remember { mutableStateOf<Long?>(null) }

    // Dialogs / screens that need a concrete server id.
    var accountChooserServerId by remember { mutableStateOf<String?>(null) }
    var leaveTargetId by remember { mutableStateOf<String?>(null) }
    var inviteServerId by remember { mutableStateOf<String?>(null) }
    var settingsServerId by remember { mutableStateOf<String?>(null) }
    var selectedFriend by remember { mutableStateOf<Friend?>(null) }
    var shareFriend by remember { mutableStateOf<Friend?>(null) }

    // Real post timeline ("动态") from GET /posts.
    var posts by remember { mutableStateOf<List<Post>>(emptyList()) }
    var postsLoading by remember { mutableStateOf(false) }
    var postsError by remember { mutableStateOf<String?>(null) }
    var postComposerOpen by remember { mutableStateOf(false) }
    var postText by remember { mutableStateOf("") }
    var postImageBytes by remember { mutableStateOf<ByteArray?>(null) }
    var postImageBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var postBusy by remember { mutableStateOf(false) }
    var postError by remember { mutableStateOf<String?>(null) }

    // Real devices from GET /devices.
    var devices by remember { mutableStateOf<List<DeviceDto>>(emptyList()) }
    var devicesLoading by remember { mutableStateOf(false) }
    var devicesError by remember { mutableStateOf<String?>(null) }
    var deviceBusy by remember { mutableStateOf(false) }

    // Owner-only server settings from GET/PUT /admin/settings.
    var adminSettings by remember { mutableStateOf<AdminSettings?>(null) }
    var adminSettingsLoading by remember { mutableStateOf(false) }
    var adminSettingsError by remember { mutableStateOf<String?>(null) }
    var adminSettingsSaving by remember { mutableStateOf(false) }
    var adminSettingsSaveError by remember { mutableStateOf<String?>(null) }
    var adminSettingsSavedMessage by remember { mutableStateOf<String?>(null) }

    // Real QR scanner state (camera preview lives inside ScanScreen).
    var scanBusy by remember { mutableStateOf(false) }
    var scanError by remember { mutableStateOf<String?>(null) }
    var scanResult by remember { mutableStateOf<ScanResultUi?>(null) }

    // Owner dashboard, fetched from /admin/stats.
    var adminStats by remember { mutableStateOf<AdminStatsView?>(null) }
    var adminLoading by remember { mutableStateOf(false) }
    var adminError by remember { mutableStateOf<String?>(null) }
    /** Last successful poll (epoch millis); the admin page shows "刚刚更新". */
    var adminLastUpdatedMillis by remember { mutableStateOf(0L) }
    /** Guards overlapping /admin/stats requests between the 1 s poll and manual refresh. */
    var adminFetchInFlight by remember { mutableStateOf(false) }

    val activeStored = storedServers.firstOrNull { it.id == activeServerId }
    val activeAccount = activeStored?.account(activeAccountId)
    // 恢复密钥后要重建 E2eeAccount / ChatSession：它们把身份密钥与房间密钥缓存在
    // 内存里，写完 SecretStore 后必须换一个实例才会重新读取（见 ui/BackupScreen.kt）。
    var e2eeReloadTick by remember { mutableStateOf(0) }

    // One live session per (server, token). It owns the room list, the open
    // room's timeline and the WebSocket; logging out or switching accounts
    // (new token) tears it down along with the socket.
    val liveServer = activeStored
    val liveAccount = activeAccount
    // Client-side E2EE for the logged-in (server, account): owns the device
    // identity and the room keys. Null when that account never registered one.
    val liveE2ee: E2eeAccount? = if (
        liveServer != null && liveAccount != null && liveAccount.isLoggedIn
    ) {
        remember(liveServer.id, liveAccount.token, e2eeReloadTick) {
            E2eeAccount(
                myUserId = liveAccount.id,
                myNickname = liveAccount.nickname,
                secrets = e2eeSecrets,
                namespace = E2eeAccount.namespace(liveServer.baseUrl, liveAccount.id),
                api = ApiClientE2eeApi(ApiClient(liveServer.baseUrl, tokenProvider = { liveAccount.token })),
            )
        }
    } else {
        null
    }
    // Offline cache (SQLite) for this exact server+account pair: the room list
    // and message history render instantly on restart before any network call.
    val chatCache: ChatCache? = if (
        liveServer != null && liveAccount != null && liveAccount.isLoggedIn
    ) {
        remember(liveServer.id, liveAccount.id) {
            ChatCache(context.applicationContext, liveServer.id, liveAccount.id)
        }
    } else {
        null
    }
    // 0.1.5 草稿的本机副本（断网兜底）：跟离线缓存同一对 (server, account)。
    // 服务端可达时以服务端草稿为准；这里只在断网/离线时兜底，进程被杀也不丢。
    val draftStore: DraftStore? = if (
        liveServer != null && liveAccount != null && liveAccount.isLoggedIn
    ) {
        remember(liveServer.id, liveAccount.id) {
            DraftStore(
                PrefsDraftStorage(
                    context.applicationContext,
                    "${liveServer.id}:${liveAccount.id}",
                ),
            )
        }
    } else {
        null
    }
    val session: ChatSession? = if (
        liveServer != null && liveAccount != null && liveAccount.isLoggedIn
    ) {
        remember(liveServer.id, liveAccount.token, e2eeReloadTick) {
            ChatSession(
                baseUrl = liveServer.baseUrl,
                actor = liveAccount,
                e2ee = liveE2ee,
                cache = chatCache,
                // 0.1.5 多设备：已读按设备上报、WS read 帧按 deviceId 区分本机/另一台。
                deviceId = store.deviceId(),
                draftStore = draftStore,
            )
        }
    } else {
        null
    }
    // The same account used for posts / devices / admin settings, kept separate
    // from the chat session so those screens do not depend on an open room.
    val accountApi: ApiClient? = if (
        liveServer != null && liveAccount != null && liveAccount.isLoggedIn
    ) {
        remember(liveServer.id, liveAccount.token) {
            ApiClient(liveServer.baseUrl, tokenProvider = { liveAccount.token })
        }
    } else {
        null
    }
    // 设置 → 数据 → 备份与导出（ui/BackupScreen.kt）：把当前账号的缓存、密钥仓库和
    // 服务端导出接口包成一个 controller，设置页那一行通过 BackupHost 触发导航。
    val backupController: BackupController? = if (
        liveServer != null && liveAccount != null && liveAccount.isLoggedIn && chatCache != null
    ) {
        // 先落成非空局部量，remember 的 key 与 lambda 就不用依赖智能转换。
        val backupServer = liveServer
        val backupAccount = liveAccount
        val backupCache = chatCache
        remember(backupServer.id, backupAccount.token, backupCache) {
            val backup = AegisBackup(
                repository = ChatCacheBackupRepository(backupCache),
                secrets = e2eeSecrets,
                namespace = E2eeAccount.namespace(backupServer.baseUrl, backupAccount.id),
                accountId = backupAccount.id,
                appVersion = AppInfo.versionName,
            )
            BackupController(
                accountId = backupAccount.id,
                accountLabel = backupAccount.nickname,
                loadRooms = { backup.availableRooms() },
                export = { request, password ->
                    // 服务端元数据摘要（GET /users/me/export）尽力而为：后端没实现这条
                    // 路由时直接跳过，导出照常进行（只少一段账号/好友/房间摘要）。
                    val metadata = runCatching {
                        accountApi?.myExport()?.summaryForBackup()
                    }.getOrNull()
                    backup.export(request.copy(metadataText = metadata), password)
                },
                openArchive = { bytes, password -> backup.open(bytes, password) },
                merge = { bundle -> backup.merge(bundle) },
                restoreKeys = { bundle, allowOtherAccount ->
                    backup.restoreKeys(bundle, allowOtherAccount)
                },
                onKeysRestored = { e2eeReloadTick += 1 },
            )
        }
    } else {
        null
    }
    // 我的 → 设备管理 → 「迁移到新手机」（0.1.6，ui/MigrateScreen.kt）：
    // 内容搬运完全复用上面那份 AegisBackup（`.aegisbak` + 口令），迁移页只驱动
    // 「打包 / 分块上传 / 下载 / 解包导入」，**不另写一套加解密**。
    val migrateClient: MigrateClient? = if (
        liveServer != null && liveAccount != null && liveAccount.isLoggedIn &&
        chatCache != null && accountApi != null
    ) {
        // 落成非空局部量，remember 的 key 与 lambda 就不用依赖智能转换。
        val migrateServer = liveServer
        val migrateAccount = liveAccount
        val migrateApi = accountApi
        val migrateCache = chatCache
        remember(migrateServer.id, migrateAccount.token, migrateCache) {
            val migrateBackup = AegisBackup(
                repository = ChatCacheBackupRepository(migrateCache),
                secrets = e2eeSecrets,
                namespace = E2eeAccount.namespace(migrateServer.baseUrl, migrateAccount.id),
                accountId = migrateAccount.id,
                appVersion = AppInfo.versionName,
            )
            MigrateClient(
                api = migrateApi,
                // 打包/解包收进 AegisBackupCodec（shared 的 BackupCodec 实现）：
                // 内容仍然是同一份 `.aegisbak` + AegisBackup，一行加解密都没搬家。
                codec = AegisBackupCodec(
                    backup = migrateBackup,
                    accountNickname = migrateAccount.nickname,
                    serverLabel = migrateServer.name.ifBlank { migrateServer.baseUrl },
                    exportMetadata = {
                        runCatching { migrateApi.myExport().summaryForBackup() }.getOrNull()
                    },
                    onKeysRestored = { e2eeReloadTick += 1 },
                ),
                scratchDir = File(context.cacheDir, "migrate"),
            )
        }
    } else {
        null
    }
    // -- 0.1.1 群管理（对标 QQ）+ 全服公告频道 -------------------------------
    // 全服公告能否发布、全员/单人禁言、群公告板都走这一份宿主状态；
    // 它自己带一层极薄的 REST 封装（见 ui/AnnouncementApi.kt），
    // 因为 ApiClient/ApiModels 由另一路同时改，这里保持零耦合。
    val announcement: AnnouncementController? = if (
        liveServer != null && liveAccount != null && liveAccount.isLoggedIn
    ) {
        remember(liveServer.id, liveAccount.token) {
            AnnouncementController(
                AnnouncementApi(liveServer.baseUrl, tokenProvider = { liveAccount.token }),
            )
        }
    } else {
        null
    }
    // 会话列表一拿到就同步一次 `canPost` / `muteAll` / 成员禁言到期时间。
    LaunchedEffect(announcement, session?.roomsLoadedOnce) {
        if (announcement != null && session?.roomsLoadedOnce == true) {
            announcement.refreshRooms()
            // 服务端没有 GET 设置接口：用公告频道的 canPost 反推「管理员也能发」。
            val announcementRoom = session?.rooms?.firstOrNull {
                isAnnouncementRoom(it.id, it.kind)
            }
            announcement.inferAdminPost(
                canPost = announcement.announcementMeta?.canPost,
                myRole = announcementRoom?.role.orEmpty(),
            )
        }
    }
    // 群公告板实时更新：WS 的 `notice_updated` / `notice_read` 由 `NoticeHub`
    // （data/NoticeHub.kt）接出来，这里交给控制器落地。没有这条通道时，别人的
    // 公告/已读人数只能靠 3 分钟一次的回看才会变——用户看到的就是「必须重进」。
    LaunchedEffect(announcement) {
        val controller = announcement ?: return@LaunchedEffect
        controller.listenSignals()
    }
    // 设置页「服务器状态 / 服务器管理」的权限口径（服主 · 服务器管理员 · 普通成员）：
    // 把当前服务器 + 本机身份 + 公告频道的发布人名单交给 ServerAdminCenter，
    // 设置页只读它决定整块渲不渲染（普通成员两整块都不出现）。
    LaunchedEffect(activeServerId, userId, session?.serverOwnerId, announcement) {
        ServerAdminCenter.attach(context)
        ServerAdminCenter.attachServer(
            serverKey = activeStored?.baseUrl ?: activeServerId.orEmpty(),
            myUserId = userId,
            ownerId = session?.serverOwnerId.orEmpty(),
        )
        ServerAdminCenter.attachAnnouncement(announcement)
    }
    // 「服务器状态」页的只读事实（版本 / 在线 / 成员 / 消息 / 存储 / 保留 / 运行时长 /
    // CPU / 内存 / 带宽）。普通成员和服务器管理员拿不到 /admin/stats（服务端 owner
    // only），对应行整行隐藏，不显示「未知」。
    LaunchedEffect(serverVersion, adminStats, serverRetentionDays) {
        ServerAdminCenter.pushStatus(
            version = serverVersion.orEmpty(),
            onlineUsers = adminStats?.onlineUsers ?: -1,
            members = adminStats?.users ?: -1,
            messages = adminStats?.messages?.toLong() ?: -1L,
            storage = adminStats?.storageBytes ?: -1L,
            storageTotal = adminStats?.storageTotalBytes ?: 0L,
            retentionDays = serverRetentionDays,
            cpuPercent = adminStats?.cpuPercent ?: -1.0,
            memoryPercent = adminStats?.memoryPercent ?: -1.0,
            uptimeSeconds = adminStats?.uptimeSeconds ?: -1L,
            bandwidthIn = adminStats?.bandwidthIn ?: -1L,
            bandwidthOut = adminStats?.bandwidthOut ?: -1L,
        )
    }
    // 服主发全服公告前的二次确认（「不再提醒」存在本机）。
    var announcementConfirmText by remember { mutableStateOf<String?>(null) }
    var announcementConfirmSkip by remember { mutableStateOf(false) }
    // 设置 → 公告发布人设置（仅服主）。
    var announcementPostersOpen by remember { mutableStateOf(false) }

    // Voice bubbles get their decrypted bytes from the active ChatSession.
    //
    // 省流量：语音**没有**自动下载/自动播放路径，只有点播放按钮才会走到这里。
    // 这道门保证「没登记过的语音不下」——点播放时气泡先 `DataSaver.requestMedia`
    // 登记（见 `ui/MessageActions.kt` 的 `VoiceMessageRow.start()`），以后哪怕加了
    // 自动播放也绕不过这个判断。
    DisposableEffect(session) {
        VoicePlayback.loader = session?.let { s ->
            { message: Message ->
                val attachmentId = message.attachmentId
                if (attachmentId != null && !DataSaver.shouldLoadMedia(context, attachmentId)) {
                    null
                } else {
                    s.loadAttachmentBytes(message)
                }
            }
        }
        onDispose { VoicePlayback.loader = null }
    }
    DisposableEffect(Unit) {
        onDispose { voiceRecorder.cancel() }
    }

    // 0.1.9 省流量：200ms 内的同类请求只发一次（滚动分页、重复刷新都走它）。
    val roomsCoalescer = remember { RequestCoalescer() }

    /**
     * 头像/内联图统一从这里加载。
     *
     * 0.1.9：「仅 Wi-Fi 下载媒体」开着且现在是蜂窝网络时，这里返回 null（气泡/头像
     * 画占位），用户点一下（`DataSaver.requestMedia`）之后才真的下载。省流量模式
     * 的其余部分（分页/compact/合并）在请求层，不在这里。
     */
    val imageLoader: ImageLoader? = if (session == null) {
        null
    } else {
        { attachmentId: String ->
            if (DataSaver.shouldLoadMedia(context, attachmentId)) {
                session.loadImage(attachmentId)
            } else {
                null
            }
        }
    }

    // -- 1:1 voice/video calls ------------------------------------------------
    // The call signalling frames travel over the same chat WebSocket as the
    // room messages; CallController owns the pure state machine + WebRTC engine.
    val callTransport = remember(session) {
        session?.let { s ->
            SessionCallTransport(
                myUserId = s.myId,
                connected = { s.wsConnected },
                sender = { frame -> s.sendCallFrame(frame) },
                events = s.callEvents,
            )
        }
    }
    val callController = remember(callTransport) {
        callTransport?.let { transport ->
            CallController(
                context = context.applicationContext,
                transport = transport,
                scope = scope,
                peerName = { peerId ->
                    session?.friends?.firstOrNull { it.id == peerId }?.nickname
                        ?: session?.rooms.orEmpty()
                            .asSequence()
                            .flatMap { it.members.asSequence() }
                            .firstOrNull { it.id == peerId }?.nickname
                        ?: peerId
                },
                onNotice = { message ->
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                },
                // Optional TURN relay, configured at build time (STUN-only when empty).
                turn = if (BuildConfig.TURN_URL.isBlank()) {
                    null
                } else {
                    WebRtcEngine.TurnConfig(
                        url = BuildConfig.TURN_URL,
                        username = BuildConfig.TURN_USERNAME,
                        password = BuildConfig.TURN_PASSWORD,
                    )
                },
            )
        }
    }
    LaunchedEffect(callController) { callController?.start() }
    DisposableEffect(callController) {
        onDispose { callController?.release() }
    }
    // Picture-in-picture: keep the Activity-level flags in sync with the call and
    // enable Android 12+ auto-enter (Home during a call shrinks to a window).
    LaunchedEffect(callController?.state?.isVisible, callController?.state?.media) {
        MainActivity.pipInCall = callController?.state?.isVisible == true
        MainActivity.pipVideo = callController?.state?.media == CallMedia.Video
        (context as? MainActivity)?.refreshPictureInPictureParams()
    }
    // MVP: no media reconnection. If the signalling socket drops mid-call, end
    // the call with a clear reason instead of leaving a dead audio session.
    LaunchedEffect(session?.wsConnected) {
        val connected = session?.wsConnected ?: return@LaunchedEffect
        if (!connected) callController?.onSignalingLost()
    }

    val servers: List<ServerEntry> = storedServers.map { it.toUiEntry(owner = it.id == activeServerId && isOwner) }
    val otherAccounts: List<OtherAccount> = storedServers.flatMap { server ->
        val color = paletteColor(server.id)
        server.accounts
            .filter { it.isLoggedIn }
            .filterNot { server.id == activeServerId && it.id == activeAccountId }
            .map { account ->
                OtherAccount(
                    serverId = server.id,
                    accountId = account.id,
                    serverName = server.name.ifBlank { server.baseUrl },
                    nickname = account.nickname,
                    unread = 0,
                    color = color,
                    initial = account.nickname.take(1).ifBlank { "?" },
                )
            }
    }
    // Contacts = real friends from `GET /friends` (task-15 contract). When the
    // backend does not implement friends yet, fall back to room members so the
    // screen keeps working against an older server.
    val contacts: List<Friend> = remember(
        session?.friends,
        session?.friendsSupported,
        session?.rooms,
        session?.onlineUsers,
        userId,
    ) {
        val s = session
        if (s == null) {
            emptyList()
        } else if (s.friendsSupported == false) {
            val seen = linkedMapOf<String, Friend>()
            s.rooms.forEach { room ->
                room.members.forEach { member ->
                    if (member.id.isNotBlank() && member.id != userId && member.id !in seen) {
                        val display = member.nickname.ifBlank { member.id }
                        seen[member.id] = Friend(
                            id = member.id,
                            name = display,
                            status = "同服务器成员",
                            color = identityColor(member.id),
                            initial = display.take(1).ifBlank { "?" },
                        )
                    }
                }
            }
            seen.values.toList()
        } else {
            s.friends.map { dto ->
                // Name stays the real nickname (used for DM/block/delete calls);
                // the remark is a display alias saved on the server.
                Friend(
                    id = dto.id,
                    name = dto.nickname,
                    status = if (dto.id in s.onlineUsers) "好友 · 在线" else "好友",
                    color = identityColor(dto.id),
                    initial = (dto.remark?.takeIf { it.isNotBlank() } ?: dto.nickname)
                        .take(1)
                        .ifBlank { "?" },
                    remark = dto.remark.orEmpty(),
                    friendSinceMillis = ReadTracker.epochMillis(dto.createdAt),
                    deleted = dto.deleted,
                )
            }
        }
    }

    val dark = when (nightMode) {
        NightMode.System -> isSystemInDarkTheme()
        NightMode.Off -> false
        NightMode.Scheduled -> isNightNow()
    }
    val chatBackgroundColor = when {
        chatBackground == ChatBackground.Default -> null
        dark -> chatBackground.dark
        else -> chatBackground.light
    }
    // Per-account custom background picture (falls back to the theme colour).
    CustomChatBackground.attach(context)
    val chatBackgroundScope = CustomChatBackground.scopeKeyFor(activeServerId, activeAccountId)
    val chatBackgroundImage = CustomChatBackground.backgroundPath(chatBackgroundScope)
    // Per-friend local switches (private chat / auto-delete) shared with the
    // friend settings screen and the chat page.
    FriendLocalPrefs.attach(context)

    fun persist(next: List<StoredServer>) {
        storedServers = store.saveAll(next)
    }

    fun toast(text: String) {
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    }

    /** Non-blocking notice at the bottom of the app (replaces blocking dialogs). */
    fun snack(text: String) {
        scope.launch { snackbarHostState.showSnackbar(text) }
    }

    /**
     * 服务器关停期间的写操作闸门：所有发送/加好友/发动态/建群入口先过这里，
     * 被拦住时给一句「服务器已停止服务」并返回 true（读历史不受影响）。
     */
    fun blockedByLifecycle(): Boolean {
        val reason = ServerLifecycleCenter.writeBlockedReason() ?: return false
        toast(reason)
        return true
    }

    // -- Encryption problems ------------------------------------------------
    // Encryption is silent while it works. The only interactive surface is this
    // single M3 dialog: one problem at a time, at most once per kind per
    // session, with a retry action where retrying can actually help.
    fun showE2eeProblem(problem: E2eeProblem) {
        // 加密相关 UI 暂时全部隐藏（E2EE_UI_VISIBLE = false，见 ui/SecretChatUi.kt）：
        // 这是最后一处「自己冒出来的加密弹窗」，连它的重试按钮一起藏。
        // 失败不会变静默——reportChatError 会退回普通 toast。
        if (!E2EE_UI_VISIBLE) return
        if (e2eeProblem != null) return // never stack two crypto dialogs
        if (!seenE2eeProblems.add(problem.kind)) return
        e2eeProblem = problem
    }

    /** Routes a failed call: encryption failures use the dialog, the rest toast. */
    fun reportChatError(error: ApiException?, prefix: String) {
        if (error == null) return
        // 加密 UI 关闭时不做「加密问题」归类，任何失败都按普通错误 toast 出来。
        val problem = if (E2EE_UI_VISIBLE) e2eeProblemFor(error) else null
        if (problem != null) showE2eeProblem(problem) else toast("$prefix：${error.userMessage()}")
    }

    // Snapshot of the persisted notification switches in the pure planner model.
    fun currentNotificationSettings(): NotificationSettings {
        val prefs = NotificationPrefsStore.current
        return NotificationSettings(
            enabled = prefs.anyMessageEnabled,
            privateChats = prefs.privateChats,
            channels = prefs.channels,
            groups = prefs.groups,
            sound = prefs.sound,
            vibrate = prefs.vibrate,
            preview = true,
        )
    }

    // Android 13+ notification permission; asked right after login.
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (!granted) toast("通知权限未开启，可在系统设置里允许“聊天”发送通知")
    }

    // "帮助与反馈 → 导出日志": writes the redacted ring buffer to a .txt file.
    val exportLogsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(AppLog.exportText(context).toByteArray(Charsets.UTF_8))
                    } ?: error("无法写入文件")
                }
            }.onSuccess {
                toast("日志已导出（不含消息内容与密钥）")
            }.onFailure {
                toast("日志导出失败：${it.message ?: "未知错误"}")
            }
        }
    }

    // -- Call permissions -----------------------------------------------------
    // Required: microphone (+camera for video). Optional: Bluetooth routing on
    // Android 12+, notifications on Android 13+. Decided before any WebRTC start.
    var pendingCallPermission by remember { mutableStateOf<PendingCallPermission?>(null) }

    fun grantedCallPermissions(): Set<String> = CallPermissions
        .requestPermissions(CallMedia.Video, Build.VERSION.SDK_INT)
        .filter { permission ->
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        }
        .toSet()

    val callPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        val pending = pendingCallPermission ?: return@rememberLauncherForActivityResult
        pendingCallPermission = null
        val granted = grantedCallPermissions() + result.filterValues { it }.keys
        AppLog.call(
            "permission result requested=${result.keys.size} granted=${granted.size} " +
                "pending=${pending.javaClass.simpleName}",
        )
        when (pending) {
            is PendingCallPermission.Outgoing -> {
                val check = CallPermissions.checkStart(
                    granted = granted,
                    media = pending.media,
                    sdkInt = Build.VERSION.SDK_INT,
                    signalingConnected = callTransport?.isConnected == true,
                )
                if (check.canStart) {
                    // Anything thrown while building media must end up as a
                    // toast + ended call, never as a process crash.
                    runCatching {
                        callController?.startOutgoing(pending.peerId, pending.peerName, pending.media)
                    }.onFailure { error ->
                        AppLog.throwable("CALL.startOutgoing", error)
                        toast("通话启动失败：${error.message ?: "未知错误"}")
                    }
                } else {
                    AppLog.call("outgoing blocked by permission check: ${check.message}")
                    toast(check.message.ifBlank { "无法发起通话" })
                }
            }

            is PendingCallPermission.Accept -> {
                val cameraGranted = CallPermissions.CAMERA in granted
                // 没有相机权限时仍然接听视频通话：答案是 recvonly，对方画面照收，
                // 只是不推本地视频。降级原因由 CallController（i18n 文案）提示，
                // 这里不再写死中文。
                runCatching {
                    callController?.acceptIncoming(
                        withVideo = pending.media != CallMedia.Video || cameraGranted,
                    )
                }.onFailure { error ->
                    AppLog.throwable("CALL.acceptIncoming", error)
                    toast("接听失败：${error.message ?: "未知错误"}")
                }
            }
        }
    }

    fun startCall(peerId: String, peerDisplayName: String, media: CallMedia) {
        val controller = callController
        if (controller == null) {
            toast("请先登录服务器再发起通话")
            return
        }
        if (controller.state.isOngoing) {
            toast("当前已有通话进行中")
            return
        }
        val check = CallPermissions.checkStart(
            granted = grantedCallPermissions(),
            media = media,
            sdkInt = Build.VERSION.SDK_INT,
            signalingConnected = callTransport?.isConnected == true,
        )
        if (check.canStart) {
            runCatching { controller.startOutgoing(peerId, peerDisplayName, media) }
                .onFailure { error ->
                    AppLog.throwable("CALL.startOutgoing", error)
                    toast("通话启动失败：${error.message ?: "未知错误"}")
                }
        } else if (check.missing.isNotEmpty()) {
            pendingCallPermission = PendingCallPermission.Outgoing(peerId, peerDisplayName, media)
            callPermissionLauncher.launch(
                CallPermissions.requestPermissions(media, Build.VERSION.SDK_INT).toTypedArray(),
            )
        } else {
            toast(check.message.ifBlank { "暂时无法发起通话" })
        }
    }

    fun acceptIncomingCall() {
        val controller = callController ?: return
        val media = controller.state.media
        val check = CallPermissions.checkStart(
            granted = grantedCallPermissions(),
            media = media,
            sdkInt = Build.VERSION.SDK_INT,
            signalingConnected = callTransport?.isConnected == true,
        )
        if (check.canStart) {
            runCatching { controller.acceptIncoming(withVideo = media == CallMedia.Video) }
                .onFailure { error ->
                    AppLog.throwable("CALL.acceptIncoming", error)
                    toast("接听失败：${error.message ?: "未知错误"}")
                }
        } else if (check.missing.isNotEmpty()) {
            pendingCallPermission = PendingCallPermission.Accept(media)
            callPermissionLauncher.launch(
                CallPermissions.requestPermissions(media, Build.VERSION.SDK_INT).toTypedArray(),
            )
        } else {
            toast(check.message.ifBlank { "暂时无法接听通话" })
        }
    }

    // -- Voice messages (record AAC -> E2EE upload -> kind=voice) --------------
    fun beginVoiceRecording() {
        val s = session ?: return
        val room = s.activeRoom ?: return
        if (!s.canSendIn(room)) {
            toast("当前频道仅管理员可以发言")
            return
        }
        if (voiceRecorder.isRecording) return
        if (!voiceRecorder.start()) {
            toast("录音启动失败，请检查麦克风是否被占用或权限是否开启")
            return
        }
        pendingVoice = null
        voiceRecordError = null
        voiceElapsed = 0L
        voiceBusy = false
        voiceRecordOpen = true
    }

    fun sendPendingVoice() {
        if (blockedByLifecycle()) return
        val recording = pendingVoice ?: return
        val s = session ?: return
        if (voiceBusy) return
        voiceBusy = true
        voiceRecordError = null
        scope.launch {
            val error = s.sendVoice(recording.bytes, recording.durationMs)
            voiceBusy = false
            if (error == null) {
                pendingVoice = null
                voiceRecordOpen = false
                voiceElapsed = 0L
                // 加密 UI 关闭时不说「已加密发送」：这条 toast 是用户最容易撞见
                // 的加密文案之一（历史上就踩过），改成中性的发送成功提示。
                toast(if (E2EE_UI_VISIBLE) "语音消息已加密发送" else "语音消息已发送")
            } else {
                voiceRecordError = error.userMessage()
                voiceRecordOpen = true
            }
        }
    }

    fun confirmVoiceAction() {
        if (voiceRecorder.isRecording) {
            val recording = voiceRecorder.stop()
            if (recording == null || recording.bytes.isEmpty()) {
                voiceRecordOpen = false
                toast("录音失败，请重试")
                return
            }
            pendingVoice = recording
            voiceElapsed = recording.durationMs
            sendPendingVoice()
        } else {
            // Retry after an upload failure.
            sendPendingVoice()
        }
    }

    fun cancelVoiceRecording() {
        if (voiceRecorder.isRecording) voiceRecorder.cancel()
        pendingVoice = null
        voiceRecordOpen = false
        voiceBusy = false
        voiceRecordError = null
        voiceElapsed = 0L
    }

    val voicePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) beginVoiceRecording() else toast("需要麦克风权限才能录制语音消息")
    }

    fun requestVoiceRecording() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            beginVoiceRecording()
        } else {
            voicePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun showInfo(title: String, text: String) {
        infoTitle = title
        infoText = text
    }

    fun navigateTo(target: Screen) {
        if (target == screen) return
        AppLog.event("NAV", "${screen.name} -> ${target.name}")
        backStack.add(screen)
        screen = target
    }

    fun goHome() {
        backStack.clear()
        screen = Screen.Home
        tab = 0
    }

    fun navigateBack() {
        if (backStack.isNotEmpty()) {
            screen = backStack.removeAt(backStack.lastIndex)
        } else if (screen != Screen.Servers) {
            screen = Screen.Servers
        }
    }

    fun leaveScanIfOpen(): Boolean {
        if (screen != Screen.Scan) return false
        navigateBack()
        return true
    }

    // -----------------------------------------------------------------------
    // 0.1.10 群扩展（群文件 / 精华消息 / 群投票 / 群名片）：宿主状态与网络调用
    //
    // 投票和精华都是**独立资源**（服务端挂在 room 上），不进消息流，所以状态放在
    // 宿主的 ChatApp 作用域里：进群拉一次、写操作成功后重拉，失败只 toast 不阻塞。
    // 群文件的分页状态在 RoomFilesScreen 自己身上（它按 Tab 各存一份），宿主只给
    // `loadPage` 一个 lambda 和可选的 `/files/stats`。
    // -----------------------------------------------------------------------
    var myCardNameOverride by remember { mutableStateOf<String?>(null) }
    var roomFileStats by remember { mutableStateOf<RoomFileStats?>(null) }
    var roomHighlights by remember { mutableStateOf<List<HighlightItem>>(emptyList()) }
    var highlightsLoading by remember { mutableStateOf(false) }
    var highlightsError by remember { mutableStateOf<String?>(null) }
    var roomPolls by remember { mutableStateOf<List<RoomPoll>>(emptyList()) }
    var pollBusy by remember { mutableStateOf(false) }
    var pollError by remember { mutableStateOf<String?>(null) }
    /**
     * 已经成功拉到过投票的房间 id（空列表也算「拉到了」）。
     *
     * 界面用它区分「首次加载中」和「拉到了、确实没有投票」：`pollLoadedFor != room.id`
     * 时显示一行「正在加载」，拉到之后哪怕列表是空的也直接显示空状态——20 秒兜底重拉
     * 不会让空状态/卡片闪一下（不需要另外一个 loading 布尔）。
     */
    var pollLoadedFor by remember { mutableStateOf<String?>(null) }

    /** 正在投票的那几张卡片（按 pollId），只禁用自己，不影响别的投票。 */
    var votingPollIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    /**
     * 精华消息的「刚被别人加进去、还没拉到摘要」的 messageId（`highlight_added` 帧）。
     *
     * 帧里只有 `{roomId, messageId, byId, byName, createdAt}`，**没有**消息正文/摘要，
     * 所以本地拼不出一条完整的精华行（拼出来是一行空摘要，用户会以为坏了）。
     * 这里只把 id 记下来：聊天页的「设为精华 / 移出精华」菜单判断立刻正确，
     * 精华页一打开就用一次 `/highlights` 把真行取回来（[highlightsStale]）。
     */
    var pendingHighlightIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    /** 精华列表「已知过期」（收到过 `highlight_added`，但还没重新拉过列表）。 */
    var highlightsStale by remember { mutableStateOf(false) }

    /**
     * 已经被 `file_removed` 删掉的群文件条目（`messageId` / `attachmentId` 都收）。
     *
     * 群文件页把它传进去，三个 Tab 里对应的行立刻消失——不用等退出去再进来。
     * 换群时清空（见下面那个 `LaunchedEffect(extrasRoomId)`）。
     */
    var removedFileKeys by remember { mutableStateOf<Set<String>>(emptySet()) }

    // 换群/换会话：上一间的投票、精华、文件统计都不能留着当这一间的。
    val extrasRoomId = session?.activeRoom?.id
    LaunchedEffect(extrasRoomId) {
        myCardNameOverride = null
        roomFileStats = null
        roomHighlights = emptyList()
        highlightsError = null
        pendingHighlightIds = emptySet()
        highlightsStale = false
        removedFileKeys = emptySet()
        roomPolls = emptyList()
        pollError = null
        pollLoadedFor = null
        votingPollIds = emptySet()
    }

    /** `GET /rooms/:id/files/stats`：只是群文件页标题副行，失败就当没有（不打扰用户）。 */
    fun loadRoomFileStats(roomId: String) {
        val api = accountApi ?: return
        scope.launch {
            roomFileStats = try {
                api.roomFileStats(roomId)
            } catch (e: ApiException) {
                null
            }
        }
    }

    /** `GET /rooms/:id/highlights`：精华列表 + 我能不能管理（`canManage`）。 */
    fun reloadHighlights(roomId: String) {
        val api = accountApi ?: return
        scope.launch {
            highlightsLoading = true
            highlightsError = null
            try {
                roomHighlights = api.roomHighlights(roomId).items
                // 拉到权威列表了：`highlight_added` 攒下的 pending / 脏标记都作废。
                pendingHighlightIds = emptySet()
                highlightsStale = false
            } catch (e: ApiException) {
                highlightsError = e.userMessage()
            } finally {
                highlightsLoading = false
            }
        }
    }

    /**
     * `GET /rooms/:id/polls`：投票是独立资源，消息流里没有「投票消息」。
     *
     * 失败**不清空**已有列表（以前是 `emptyList()`）：群里的投票不是「加载失败就
     * 当没有」，20 秒兜底重拉失败一次不能让卡片凭空消失。失败原因进 [pollError]，
     * 由 `ChatScreen` 消息列表的第一行（`ChatPollsStatusRow`）显示「加载失败 + 重试」。
     */
    fun reloadPolls(roomId: String) {
        val api = accountApi ?: return
        scope.launch {
            try {
                roomPolls = api.roomPolls(roomId)
                pollError = null
                pollLoadedFor = roomId
            } catch (e: ApiException) {
                pollError = e.userMessage()
            }
        }
    }

    /**
     * 把「我选了 [optionIds]」先画到卡片上（乐观更新），服务端回来后再校正。
     *
     * 只改这一张：票数按「新增 +1 / 取消 -1」逐项算，投票人数按「从没投过 ↔ 投过」
     * 增减，其余字段（question/endsAt/closed…）原样带过去。
     */
    fun optimisticVote(poll: RoomPoll, optionIds: Set<String>): RoomPoll {
        val before = poll.myOptionIds
        if (before == optionIds) return poll
        val added = optionIds - before
        val removed = before - optionIds
        return poll.copy(
            options = poll.options.map { option ->
                val delta = (if (option.id in added) 1 else 0) -
                    (if (option.id in removed) 1 else 0)
                if (delta == 0) option else option.copy(votes = (option.votes + delta).coerceAtLeast(0))
            },
            myOptionIds = optionIds,
            voterCount = when {
                before.isEmpty() && optionIds.isNotEmpty() -> poll.voterCount + 1
                before.isNotEmpty() && optionIds.isEmpty() -> (poll.voterCount - 1).coerceAtLeast(0)
                else -> poll.voterCount
            },
        )
    }

    /** `POST /rooms/:id/polls`：成功就回聊天页（刚发的投票按创建时间出现在消息列表里）。 */
    fun createRoomPoll(
        roomId: String,
        question: String,
        options: List<String>,
        multiple: Boolean,
        anonymous: Boolean,
        durationHours: Int?,
    ) {
        val api = accountApi ?: return
        if (pollBusy) return
        scope.launch {
            pollBusy = true
            pollError = null
            val error = api.createPoll(roomId, question, options, multiple, anonymous, durationHours)
            pollBusy = false
            if (error != null) {
                pollError = error
                return@launch
            }
            toast(stringsNow().pollPublishedToast)
            reloadPolls(roomId)
            navigateBack()
        }
    }

    /**
     * 投票 / 改票：`optionIds` 是这次选中的全部选项（多选时可能多项）。
     *
     * 1. 先乐观更新这一张卡片（点完票数立刻变，不用等网络）；
     * 2. 成功后 `reloadPolls` 用服务端返回校正（票数、人数、我投了哪些）；
     * 3. 失败就把这一张退回原样再 toast，别的卡片/别的投票不受影响。
     */
    fun voteRoomPoll(roomId: String, pollId: String, optionIds: Set<String>) {
        val api = accountApi ?: return
        if (optionIds.isEmpty() || pollId in votingPollIds) return
        val previous = roomPolls.firstOrNull { it.id == pollId }
        if (previous != null) {
            roomPolls = roomPolls.map { poll ->
                if (poll.id == pollId) optimisticVote(poll, optionIds) else poll
            }
        }
        votingPollIds = votingPollIds + pollId
        scope.launch {
            val error = api.votePoll(roomId, pollId, optionIds.toList())
            votingPollIds = votingPollIds - pollId
            if (error != null) {
                if (previous != null) {
                    roomPolls = roomPolls.map { poll ->
                        if (poll.id == pollId) previous else poll
                    }
                }
                toast(error)
            } else {
                reloadPolls(roomId)
            }
        }
    }

    /**
     * 提前结束投票（creator/admin）。和投票一样只禁用「这一张」卡片
     * （`votingPollIds`），结束一张不会把别的投票一起灰掉。
     */
    fun closeRoomPoll(roomId: String, pollId: String) {
        val api = accountApi ?: return
        if (pollId in votingPollIds) return
        votingPollIds = votingPollIds + pollId
        scope.launch {
            val error = api.closePoll(roomId, pollId)
            votingPollIds = votingPollIds - pollId
            if (error != null) {
                toast(error)
            } else {
                toast(stringsNow().pollClosedToast)
                reloadPolls(roomId)
            }
        }
    }

    /** 设为精华 / 移出精华（长按消息菜单、精华列表的删除按钮共用）。 */
    fun setHighlight(roomId: String, messageId: String, add: Boolean) {
        val api = accountApi ?: return
        scope.launch {
            val error = if (add) {
                api.addHighlight(roomId, messageId)
            } else {
                api.removeHighlight(roomId, messageId)
            }
            if (error != null) {
                toast(error)
            } else {
                val s = stringsNow()
                toast(if (add) s.msgHighlightedToast else s.msgUnhighlightedToast)
                reloadHighlights(roomId)
            }
        }
    }

    /** `PUT /rooms/:id/members/me/card`：成功后先用本地值显示，下次进群以服务端为准。 */
    fun saveMyGroupCardName(roomId: String, cardName: String) {
        val api = accountApi ?: return
        scope.launch {
            val error = api.saveMyCardName(roomId, cardName)
            if (error != null) {
                toast(error)
            } else {
                myCardNameOverride = cardName.trim()
                toast(stringsNow().groupCardNameSavedToast)
            }
        }
    }

    /** `DELETE /rooms/:id/files/:messageId`：删完重拉统计；列表本地自行移除那一行。 */
    fun deleteRoomFileMessage(roomId: String, item: RoomFileItem) {
        val api = accountApi ?: return
        scope.launch {
            val error = api.deleteRoomFile(roomId, item.messageId.ifBlank { item.id })
            if (error != null) {
                toast(error)
            } else {
                loadRoomFileStats(roomId)
            }
        }
    }

    // -----------------------------------------------------------------------
    // 旁路实时帧（`data/RealtimeHub`）：宿主这一侧负责落地的那几条
    //
    // 服务端早就发了、客户端以前一个字都没接的帧（审计 §3 的 A01–A15）。它们不能
    // 进 shared 的 `ServerEvent`（桌面端有穷尽 when），所以走 `WsClient` 里那条和
    // `NoticeHub` 一样的旁路；房间/成员层（名片、群主、邀请、私密聊天席位）在
    // `ChatSession` 里落地，这里只管宿主自己持有的状态：
    // 投票、精华、群文件、公告发布人、服务器设置、关停与紧急公告。
    // -----------------------------------------------------------------------

    /**
     * 精华消息（`highlight_added` / `highlight_removed`）。
     *
     * 0.1.13+ 起服务端把**整行的展示要素**放进帧里（`excerpt` / `senderName` /
     * `createdAt` / `kind`），所以：
     *  - **移出**：直接从本地列表删掉（幂等，不需要网络）；
     *  - **加入**：直接用帧里的要素**零请求插入**一行（新→旧排序），聊天页的
     *    「设为精华 / 移出精华」也立刻正确；
     *  - **老服务端**（帧里没有 `excerpt`）：退回原行为——记 pending id + 标脏，
     *    打开精华页时再补一次 `/highlights`。
     * 正在看精华页且列表已知过期时，才补一次权威列表（兜底，不是主路径）。
     */
    fun applyHighlightSignal(signal: RealtimeHub.Signal) {
        val roomId = signal.roomId
        if (roomId.isBlank() || signal.messageId.isBlank()) return
        // 别的房间：换群时这份状态会整体清空，进去时自然会重新拉。
        if (roomId != extrasRoomId) return
        if (signal.kind == RealtimeHub.KIND_HIGHLIGHT_REMOVED) {
            roomHighlights = roomHighlights.filterNot { it.messageId == signal.messageId }
            pendingHighlightIds = pendingHighlightIds - signal.messageId
        } else {
            pendingHighlightIds = pendingHighlightIds + signal.messageId
            if (signal.excerpt.isNotBlank() || signal.senderName.isNotBlank()) {
                // 新服务端：帧里给全了，直接插一行（不需要任何请求）。
                val item = HighlightItem(
                    id = signal.messageId,
                    messageId = signal.messageId,
                    excerpt = HighlightExcerpt.of(signal.excerpt),
                    // 与 `/highlights` 列表同一套字段：author = **操作者**（设精华的人），
                    // 老服务端没给 byName 时才退回原消息发送者，别把行留成「未知」。
                    authorId = signal.actorId.ifBlank { signal.senderId },
                    authorName = signal.actorName.ifBlank { signal.senderName },
                    createdAtMillis = parseRoomExtrasMillis(signal.createdAt),
                    kind = when (signal.messageKind) {
                        "image" -> HighlightKind.Image
                        "file" -> HighlightKind.File
                        "voice" -> HighlightKind.Voice
                        else -> HighlightKind.Text
                    },
                )
                if (roomHighlights.none { it.messageId == item.messageId }) {
                    // 服务端按 createdAt 倒序给列表：本地插入保持同一个顺序。
                    val merged = (roomHighlights + item).sortedByDescending { it.createdAtMillis }
                    roomHighlights = merged
                }
                // 这一行已经是从帧里拼出来的，不用再标脏重拉。
                highlightsStale = false
            } else {
                // 老服务端：帧里只有 messageId，本地拼不出摘要 → 打开精华页时再拉。
                highlightsStale = true
            }
        }
        // 只有「本地拼不出这一行」（老服务端）时才补一次请求；新服务端走零请求路径。
        if (screen == Screen.Highlights && highlightsStale) reloadHighlights(roomId)
    }

    /**
     * 群投票（`poll_created` / `poll_updated` / `poll_closed`）：按 id 就地增/改。
     *
     * 0.1.13+ 起服务端**按收件人逐个生成帧**（帧里带 `viewerId`）：
     *  - `viewerId == 我` → 帧里的 `myOptionIds` / 「我投了哪几项」就是我的视角，
     *    直接以帧为准（同账号另一台设备改票，本机立刻跟上，不用等 20 秒轮询）；
     *  - 没有 `viewerId`（老服务端，旁观者视角，`mine` 恒空）→ 保留本地的
     *    `myOptionIds`，否则会把刚打的勾抹掉。
     * 票数 / 人数 / 截止时间 / 是否关闭在所有情况下都以帧为准。
     */
    fun applyPollSignal(signal: RealtimeHub.Signal) {
        val poll = signal.poll ?: return
        val roomId = signal.roomId
        if (roomId.isBlank() || poll.id.isBlank()) return
        if (roomId != extrasRoomId) return
        pollError = null
        // 帧到了就等于「这个房间的投票列表已经有一份权威内容」，别再画加载态。
        pollLoadedFor = roomId
        val previous = roomPolls.firstOrNull { it.id == poll.id }
        // 只有「这一帧是为我算的」时，帧里的 myOptionIds 才是可信的我的票。
        val myView = signal.viewerId.isNotBlank() && signal.viewerId == userId
        val merged = when {
            // 新服务端（我的视角）：整张投票直接用，含我自己的勾选。
            myView -> poll
            previous == null || signal.kind == RealtimeHub.KIND_POLL_CREATED -> poll
            // 老服务端（旁观者视角）：保留本地的「我投了谁」。
            else -> poll.copy(myOptionIds = previous.myOptionIds)
        }
        roomPolls = if (previous == null) {
            listOf(merged) + roomPolls
        } else {
            roomPolls.map { if (it.id == merged.id) merged else it }
        }
    }

    /**
     * 群文件被删（`file_removed`）：把 `messageId` / `attachmentId` 记下来，
     * 群文件页三个 Tab 里对应的行立刻消失（页面关着时下次进来自然也不会有它）。
     */
    fun applyFileRemovedSignal(signal: RealtimeHub.Signal) {
        val roomId = signal.roomId
        if (roomId.isBlank()) return
        if (roomId != extrasRoomId) return
        val keys = setOfNotNull(
            signal.messageId.takeIf { it.isNotBlank() },
            signal.attachmentId.takeIf { it.isNotBlank() },
        )
        if (keys.isNotEmpty()) removedFileKeys = removedFileKeys + keys
        // 标题副行的「N 个 · X MB」只有接口给得到：正在看群文件页就顺手补一次。
        if (screen == Screen.RoomFiles) loadRoomFileStats(roomId)
    }

    /**
     * 服务器设置（`server_settings`，服主 `PUT /admin/settings` 后 `broadcastToAll`）。
     *
     * 落四件事：服务器名 / 注册方式 / 消息保留天数（设置页与登录页都读它们）、
     * 低带宽开关（`DataSaver` → 会话列表 compact、分页 30、WS 合并）、以及同一帧里
     * 顺带下发的关停状态与紧急公告。服主自己的设置页就地补一份，不用退出重进。
     */
    fun applyServerSettingsSignal(signal: RealtimeHub.Signal) {
        val settings = signal.settings ?: return
        settings.name?.takeIf { it.isNotBlank() }?.let { serverName = it }
        settings.registration?.let { serverRegistration = it }
        settings.retentionDays?.let { serverRetentionDays = it }
        settings.lowBandwidth?.let { DataSaver.setLowBandwidth(it) }
        val current = adminSettings
        if (current != null) {
            adminSettings = current.copy(
                name = settings.name?.takeIf { it.isNotBlank() } ?: current.name,
                memberCap = settings.memberCap ?: current.memberCap,
                registration = settings.registration ?: current.registration,
                retentionDays = settings.retentionDays ?: current.retentionDays,
                lowBandwidth = settings.lowBandwidth ?: current.lowBandwidth,
            )
        }
        // `publicSettings()` 顺带带着这两块（与专用帧同值，落地幂等）。
        settings.lifecycle?.let { ServerLifecycleCenter.applyRealtime(lifecycle = it) }
        settings.urgentNotice?.let { ServerLifecycleCenter.applyRealtime(notice = it) }
        settings.announcementAdminPost?.let { on ->
            announcement?.applyAnnouncementAdminPost(on, userId)
        }
    }

    /** 一条旁路帧的落地入口（宿主那条 `LaunchedEffect` 里逐条调）。 */
    fun applyRealtimeSignal(signal: RealtimeHub.Signal) {
        when (signal.kind) {
            RealtimeHub.KIND_HIGHLIGHT_ADDED,
            RealtimeHub.KIND_HIGHLIGHT_REMOVED -> applyHighlightSignal(signal)

            RealtimeHub.KIND_POLL_CREATED,
            RealtimeHub.KIND_POLL_UPDATED,
            RealtimeHub.KIND_POLL_CLOSED -> applyPollSignal(signal)

            RealtimeHub.KIND_FILE_REMOVED -> applyFileRemovedSignal(signal)

            RealtimeHub.KIND_ANNOUNCEMENT_SETTINGS -> {
                val controller = announcement
                if (controller != null) {
                    controller.applyAnnouncementSettings(
                        roomId = signal.roomId.ifBlank { ANNOUNCEMENT_ROOM_ID },
                        // 只改了名单时帧里没有 `adminPost`：保持当前开关，别把它关掉。
                        adminPost = signal.adminPost ?: controller.adminPost,
                        posters = signal.posters,
                        myUserId = userId,
                    )
                }
            }

            RealtimeHub.KIND_SERVER_SETTINGS -> applyServerSettingsSignal(signal)

            // 关停 / 紧急公告：宿主（`ServerLifecycleCenter`）挂在应用根，状态一变
            // 弹窗就重画，不用等下一次 15 秒 `/server/info`。
            RealtimeHub.KIND_SERVER_LIFECYCLE ->
                ServerLifecycleCenter.applyRealtime(lifecycle = signal.lifecycle)

            RealtimeHub.KIND_URGENT_NOTICE ->
                ServerLifecycleCenter.applyRealtime(notice = signal.urgentNotice)

            RealtimeHub.KIND_URGENT_NOTICE_REMOVED ->
                ServerLifecycleCenter.applyUrgentNoticeRemoved(signal.urgentNoticeId)

            // 房间/成员层：由 ChatSession 订阅同一条总线落地（不要在这里再做一遍）。
            else -> Unit
        }
    }

    /** 群文件行 / 语音行的下载：`GET /uploads/:id` → 存缓存目录 → 交给系统打开。 */
    fun downloadRoomFile(item: RoomFileItem) {
        val api = accountApi ?: return
        if (item.attachmentId.isBlank()) return
        // 省流量：群文件/相册/语音列表里的下载同样是「点了才下」——先登记这一条，
        // 蜂窝网络（仅 Wi-Fi 下载媒体）下这次才放行。缩略图走 `imageLoader`，已带门。
        DataSaver.requestMedia(item.attachmentId)
        scope.launch {
            toast("正在下载「${item.name.ifBlank { item.id }}」…")
            try {
                val bytes = api.downloadUpload(item.attachmentId)
                val saved = withContext(Dispatchers.IO) {
                    saveChatAttachment(context, bytes, item.name.ifBlank { item.id })
                }
                if (saved == null) {
                    toast("保存文件失败，请重试")
                    return@launch
                }
                openChatAttachment(context, saved.second, item.mime)
            } catch (e: ApiException) {
                toast(e.userMessage())
            }
        }
    }

    /**
     * 从精华/群文件页回到聊天页：栈里有聊天页就退回去，没有就直接切过去。
     *
     * 精华里点一条消息时先 `MessageJump.request(...)` 再走这里，聊天页自己的
     * 交接逻辑会滚到那条消息（和全局搜索跳转同一条路径）。
     */
    fun backToChatScreen() {
        var guard = 0
        while (screen != Screen.Chat && guard < 8) {
            if (backStack.isEmpty()) break
            screen = backStack.removeAt(backStack.lastIndex)
            guard++
        }
    }

    fun displayName(server: StoredServer): String =
        server.name.ifBlank { server.baseUrl }

    /** Drops the local token and sends the user back to the server list. */
    fun handleSessionExpired(server: StoredServer, account: StoredAccount) {
        persist(store.clearToken(server.id, account.id))
        activeServerId = null
        activeAccountId = null
        isOwner = false
        adminStats = null
        adminSettings = null
        posts = emptyList()
        devices = emptyList()
        avatarPath = null
        avatarId = null
        avatarUrl = null
        bio = ""
        authNickname = account.nickname
        authServerName = displayName(server)
        pendingBaseUrl = server.baseUrl
        pendingServerInfo = null
        authError = null
        backStack.clear()
        screen = Screen.Servers
        tab = 0
        // 换账号/失效后不要把上个服务器的关停状态带过去。
        ServerLifecycleCenter.detach()
        // 重连循环停下 + 应用根的下线弹窗（用户要求：不要再无限转「正在重连」）。
        OfflineHub.authRevoked(reason = "登录状态已失效，需要重新登录")
        toast("登录状态已失效，请重新输入密码登录")
    }

    /**
     * 版本不一致时排一个弹窗（按 serverId + 两个版本号去重，只弹一次）。
     *
     * 三种情况各有各的框，见 `ui/VersionMismatchDialog.kt`：客户端太旧是阻断式的，
     * 服务器新/旧都是非阻断的。`/server/info` 与登录响应都可能触发，所以去重是全局的。
     */
    fun promptVersionMismatch(info: ServerInfo, serverId: String? = activeServerId) {
        val assessment = VersionCompat.assess(AppInfo.versionName, info)
        if (!assessment.isMismatch) return
        val key = VersionCompat.promptKey(
            serverId = serverId,
            serverVersion = assessment.serverVersion,
            clientVersion = assessment.clientVersion,
        )
        if (!versionPromptSeen.add(key)) return
        versionPrompt = assessment
    }

    /**
     * 把一次 `/server/info`（或登录响应）里的版本信息写进界面状态。
     *
     * 0.1.9：同时做两件事——把低带宽模式告诉 `DataSaver`（会话列表/分页/WS 都按它走），
     * 以及在版本不一致时弹一次提示。`report` 为 false 时只记录不弹（后台刷新）。
     */
    fun applyServerVersionInfo(
        info: ServerInfo,
        serverId: String? = activeServerId,
        report: Boolean = true,
        /**
         * 登录/注册响应里没有 `lowBandwidth`（服务端只在 `/server/info` 与 `/rooms` 给），
         * 那种情况传 false，别把已经拿到的服务器状态覆盖成「普通模式」。
         */
        applyBandwidth: Boolean = true,
    ) {
        serverVersion = info.serverVersion ?: info.version
        serverApiVersion = info.apiVersion
        serverMinClientVersion = info.minClientVersion
        serverRecommendedVersion = info.recommendedClientVersion
        // shared 的 `ServerInfo.features` 是 `List<String>`（线上就是 JSON 数组）；
        // 这里的 `serverFeatures` 仍是 Set（多处 `contains` 查询），平台侧转一次。
        serverFeatures = info.features.toSet()
        if (applyBandwidth) DataSaver.setLowBandwidth(info.lowBandwidth)
        AppLog.serverVersion = info.version.orEmpty()
        if (report) promptVersionMismatch(info, serverId)
    }

    /**
     * 登录/注册响应本身带版本字段（0.1.9+）时先用它判断，省掉一次 `/server/info`；
     * 老服务器没有这些字段 → 交给随后的 [refreshActiveServer]。
     */
    fun noteAuthVersionInfo(result: AuthResult, baseUrl: String, serverId: String?) {
        if (!result.hasVersionInfo) return
        applyServerVersionInfo(
            ServerInfo(
                name = "",
                version = result.serverVersion,
                retentionDays = 0,
                registration = "",
                apiVersion = result.apiVersion,
                minClientVersion = result.minClientVersion,
                features = result.features,
                serverVersion = result.serverVersion,
                recommendedClientVersion = result.recommendedClientVersion,
                minClientApiVersion = result.minClientApiVersion,
            ),
            serverId = serverId,
            applyBandwidth = false,
        )
        AppLog.event(
            "VERSION",
            "auth response client=${AppInfo.versionName} server=${result.serverVersion} " +
                "warnings=${result.warnings.joinToString(",") { it.code }} base=$baseUrl",
        )
    }

    /**
     * 写接口 426 `CLIENT_UPGRADE_REQUIRED`：弹升级框，而不是普通 toast。
     *
     * 服务器头/体里带 `minClientVersion`；本地还没记录过就退化成一句说明，
     * 至少让「为什么保存不了」有答案。
     */
    fun handleUpgradeRequired(error: ApiException) {
        val required = serverMinClientVersion ?: serverRecommendedVersion
        AppLog.event("VERSION", "426 CLIENT_UPGRADE_REQUIRED required=$required code=${error.code}")
        if (!required.isNullOrBlank()) {
            versionPrompt = VersionCompat.assess(
                clientVersion = AppInfo.versionName,
                serverVersion = serverVersion,
                minClientVersion = required,
                apiVersion = serverApiVersion,
                recommendedClientVersion = serverRecommendedVersion,
                features = serverFeatures,
            )
            return
        }
        showInfo(
            stringsNow().versionBlockedTitle,
            stringsNow().versionUpdateHint(AppInfo.versionName, error.message.ifBlank { "?" }),
        )
    }

    /** 设置 → 关于 →「重新检查」：重新拉一次 /server/info 并刷新版本状态。 */
    fun recheckServerVersion() {
        val server = activeStored
        val account = activeAccount
        if (server == null || account == null || versionRechecking) return
        versionRechecking = true
        versionRecheckMessage = null
        scope.launch {
            try {
                val info = ApiClient(server.baseUrl, tokenProvider = { account.token }).serverInfo()
                applyServerVersionInfo(info, serverId = server.id, report = false)
                serverName = info.name.ifBlank { server.name }
                versionRecheckMessage = stringsNow().versionRecheckOk(
                    info.serverVersion ?: info.version ?: stringsNow().versionServerUnknown,
                )
            } catch (e: ApiException) {
                versionRecheckMessage = e.userMessage()
            } catch (e: Exception) {
                versionRecheckMessage = "检查失败：${e.message ?: "未知错误"}"
            } finally {
                versionRechecking = false
            }
        }
    }

    /** 服主切换低带宽模式（`PUT /admin/settings {lowBandwidth}`）。 */
    fun setLowBandwidth(enabled: Boolean) {
        val api = accountApi ?: return
        if (adminSettingsSaving) return
        adminSettingsSaving = true
        adminSettingsSaveError = null
        adminSettingsSavedMessage = null
        scope.launch {
            try {
                val updated = api.updateAdminSettings(lowBandwidth = enabled)
                adminSettings = updated
                DataSaver.setLowBandwidth(updated.lowBandwidth)
                adminSettingsSavedMessage = if (updated.lowBandwidth) {
                    "已开启低带宽模式（服务器立即生效）"
                } else {
                    "已关闭低带宽模式（恢复普通模式）"
                }
                toast(adminSettingsSavedMessage.orEmpty())
            } catch (e: ApiException) {
                if (e.httpStatus == 426 || e.code == "CLIENT_UPGRADE_REQUIRED") {
                    handleUpgradeRequired(e)
                } else {
                    adminSettingsSaveError = e.userMessage()
                }
            } catch (e: Exception) {
                adminSettingsSaveError = "保存失败：${e.message ?: "未知错误"}"
            } finally {
                adminSettingsSaving = false
            }
        }
    }

    fun reportApiError(prefix: String, error: ApiException) {
        val server = activeStored
        val account = activeAccount
        if (error.isUnauthorized && server != null && account != null) {
            handleSessionExpired(server, account)
        } else if (error.httpStatus == 426 || error.code == "CLIENT_UPGRADE_REQUIRED") {
            // 0.1.9：服务器认为这个客户端太旧，写接口被拒——弹升级框，不是普通 toast。
            handleUpgradeRequired(error)
        } else {
            toast("$prefix：${error.userMessage()}")
        }
    }

    fun loadProfile(server: StoredServer, account: StoredAccount) {
        val profile = profiles.get(server.id, account.id)
        avatarPath = profile.avatarPath
        avatarId = profile.avatarId
        avatarUrl = profile.avatarUrl
        bio = profile.bio
    }

    /** Refreshes server info / validates the token / checks owner rights. */
    fun refreshActiveServer(server: StoredServer, account: StoredAccount) {
        scope.launch {
            val api = ApiClient(server.baseUrl, tokenProvider = { account.token })
            try {
                val info = api.serverInfo()
                serverName = info.name.ifBlank { server.name }
                serverAddress = server.baseUrl
                serverRegistration = info.registration
                serverRetentionDays = info.retentionDays
                applyServerVersionInfo(info, serverId = server.id)
                AppLog.serverLabel = info.name.ifBlank { server.baseUrl }
                if (info.name.isNotBlank() && info.name != server.name) {
                    persist(store.rename(server.id, info.name))
                }
            } catch (e: ApiException) {
                if (screen == Screen.Home) toast(e.userMessage())
            } catch (e: Exception) {
                if (screen == Screen.Home) toast("无法连接服务器：${e.message ?: "未知错误"}")
            }
            if (!account.isLoggedIn) return@launch
            try {
                // 0.1.9 省流量：低带宽模式用 compact 列表（不带成员），并走 ETag，
                // 304 时不重新解析；同一服务器的并发刷新由 coalescer 合成一次。
                val compactRooms = DataSaver.compactRoomList()
                val etagKey = "rooms:${server.id}:${if (compactRooms) "compact" else "full"}"
                val page = roomsCoalescer.run(etagKey) {
                    api.roomsIfChanged(
                        etag = DataSaver.validators.etagOf(etagKey),
                        compact = compactRooms,
                    )
                }
                DataSaver.validators.store(etagKey, page.etag)
                // 服务端 0.1.10 把 lowBandwidth 放在每个房间项上（数组响应没法加顶层
                // 字段）：顺手同步一次，服主中途切换不用等下次登录。
                page.value?.firstOrNull()?.lowBandwidth?.let { DataSaver.setLowBandwidth(it) }
            } catch (e: ApiException) {
                if (e.isUnauthorized) {
                    handleSessionExpired(server, account)
                    return@launch
                }
            }
            try {
                adminStats = api.adminStats().toView()
                adminError = null
                isOwner = true
            } catch (e: ApiException) {
                isOwner = false
                if (e.isUnauthorized) handleSessionExpired(server, account)
            }
        }
    }

    /** Enters Home for an already authenticated (or locally remembered) account. */
    fun enterServer(server: StoredServer, account: StoredAccount) {
        AppLog.event("AUTH", "enter server=${displayName(server)} account=${account.nickname}")
        store.setLastActiveServerId(server.id)
        activeServerId = server.id
        activeAccountId = account.id
        nickname = account.nickname
        userId = account.id
        serverName = displayName(server)
        serverAddress = server.baseUrl
        serverRegistration = ""
        serverRetentionDays = 0
        isOwner = false
        adminStats = null
        adminError = null
        adminSettings = null
        adminSettingsError = null
        posts = emptyList()
        postsError = null
        devices = emptyList()
        devicesError = null
        loadProfile(server, account)
        goHome()
        // 服务器关停 / 紧急公告：注入这台服务器的 API，进主界面后立刻刷一次
        // `/server/info`，弹窗宿主（HomeScreen 里的 ServerLifecycleHost）据此排队弹。
        ServerLifecycleCenter.attach(
            server.baseUrl,
            ApiClient(server.baseUrl, tokenProvider = { account.token }),
        )
        scope.launch { ServerLifecycleCenter.refresh() }
        refreshActiveServer(server, account)
    }

    /**
     * Token-based "免密登录" must be VALIDATED before entering Home:
     * GET /server/info (reachability) + GET /rooms (auth). 401 clears the local
     * token; a transport failure keeps the user on the server list with an
     * actionable message instead of silently opening a broken Home.
     */
    fun enterServerValidated(server: StoredServer, account: StoredAccount) {
        scope.launch {
            val api = ApiClient(server.baseUrl, tokenProvider = { account.token })
            val info = try {
                api.serverInfo()
            } catch (e: ApiException) {
                if (e.isTransport || e.httpStatus >= 500) {
                    AppLog.networkFailed("GET", "/server/info", 0, e.code)
                    showInfo(
                        "无法连接服务器",
                        "暂时连不上「${displayName(server)}」：${e.userMessage()}。\n\n" +
                            "请检查网络或服务器地址后重试；你的本机账号不会被清除。",
                    )
                } else {
                    toast(e.userMessage())
                }
                return@launch
            }
            try {
                api.rooms()
            } catch (e: ApiException) {
                if (e.isUnauthorized) {
                    persist(store.clearToken(server.id, account.id))
                    toast("登录状态已失效，请输入密码重新登录")
                    return@launch
                }
                if (e.isTransport || e.httpStatus >= 500) {
                    showInfo(
                        "无法完成登录校验",
                        "服务器可达，但校验登录态失败：${e.userMessage()}。请检查网络后重试。",
                    )
                    return@launch
                }
            }
            applyServerVersionInfo(info, serverId = server.id)
            AppLog.serverLabel = info.name.ifBlank { server.baseUrl }
            val hasIdentity = runCatching {
                E2eeAccount.loadIdentity(
                    e2eeSecrets,
                    E2eeAccount.namespace(server.baseUrl, account.id),
                ) != null
            }.getOrDefault(true)
            enterServer(server, account)
            AppLog.event("AUTH", "token validated -> Home (${account.nickname})")
            if (!hasIdentity) {
                showE2eeProblem(
                    E2eeProblem(
                        kind = E2eeProblemKind.MissingKey,
                        message = "本设备没有该账号的身份密钥，历史密文可能无法解密。" +
                            "如需恢复加密聊天，请重新登录或注册以生成新的密钥；" +
                            "服务器上的账号与消息不受影响。",
                    ),
                )
            }
        }
    }

    /** Opens a stored server: straight into Home when the token is present. */
    fun openServer(server: StoredServer, account: StoredAccount) {
        persist(store.setActiveAccount(server.id, account.id))
        store.setLastActiveServerId(server.id)
        val updated = store.find(server.id) ?: server
        val updatedAccount = updated.account(account.id) ?: account
        if (LoginPolicy.modeFor(updatedAccount) == LoginPolicy.Mode.DirectToken) {
            // Never logged out: the saved token must be validated before Home.
            enterServerValidated(updated, updatedAccount)
        } else {
            authNickname = updatedAccount.nickname
            authServerName = displayName(updated)
            pendingBaseUrl = updated.baseUrl
            pendingServerInfo = null
            serverRegistration = ""
            authError = "这个账号已退出登录，请输入密码重新登录"
            navigateTo(Screen.Auth)
        }
    }

    /** Step 1 of adding a server: normalise the address and fetch /server/info. */
    fun connectToServer(rawAddress: String? = null) {
        if (rawAddress != null) addHost = rawAddress
        val target = (rawAddress ?: addHost).trim()
        val normalized = EndpointParser.normalize(target)
        if (normalized == null) {
            addError = "地址格式不对：请输入 192.168.1.10、host:port 或 http(s)://host"
            return
        }
        if (storedServers.any { it.baseUrl == normalized }) {
            addError = "这个服务器已经添加过了，返回列表点它登录即可"
            return
        }
        addBusy = true
        addError = null
        scope.launch {
            try {
                val info = ApiClient(normalized).serverInfo()
                pendingBaseUrl = normalized
                pendingServerInfo = info
                serverRegistration = info.registration
                serverRetentionDays = info.retentionDays
                authNickname = ""
                authServerName = info.name.ifBlank { normalized }
                authError = null
                navigateTo(Screen.VerifyServer)
            } catch (e: ApiException) {
                addError = e.userMessage()
            } catch (e: Exception) {
                addError = "无法连接服务器：${e.message ?: "未知错误"}"
            } finally {
                addBusy = false
            }
        }
    }

    /** Prefills the official server and runs the same real /server/info check. */
    fun addOfficialServer() {
        addHost = OFFICIAL_SERVER_BASE_URL
        addError = null
        addBusy = false
        pendingBaseUrl = ""
        pendingServerInfo = null
        if (screen != Screen.AddServer) navigateTo(Screen.AddServer)
        connectToServer(OFFICIAL_SERVER_BASE_URL)
    }

    /** Prefills from a scanned link, then validates it like a manual address. */
    fun goAddServerWithPrefill(address: String) {
        addHost = address
        addError = null
        addBusy = false
        pendingBaseUrl = ""
        pendingServerInfo = null
        leaveScanIfOpen()
        if (screen != Screen.AddServer) navigateTo(Screen.AddServer)
        connectToServer(address)
    }

    /** Step 2: real register/login against the backend, then persist the token. */
    fun authenticate(rawNickname: String, password: String, register: Boolean, inviteCode: String?) {
        val baseUrl = pendingBaseUrl.ifBlank { serverAddress }
        if (baseUrl.isBlank()) {
            authError = "没有待连接的服务器地址，请重新添加服务器"
            return
        }
        authBusy = true
        authError = null
        val deviceId = store.deviceId()
        val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android 设备" }
        scope.launch {
            // Registration creates the device identity *before* calling the
            // server, so the account is born with its E2EE public key on record.
            val newIdentity = if (register) {
                try {
                    IdentityKeys.generate()
                } catch (e: Exception) {
                    authBusy = false
                    authError = if (E2EE_UI_VISIBLE) {
                        "无法生成端到端加密身份密钥：${e.message ?: "未知错误"}"
                    } else {
                        // 不提加密：这一步现在只是「生成设备密钥」，失败原因照实说。
                        "无法生成设备密钥：${e.message ?: "未知错误"}"
                    }
                    return@launch
                }
            } else {
                null
            }
            try {
                val api = ApiClient(baseUrl)
                val result = if (register) {
                    api.register(
                        nickname = rawNickname,
                        password = password,
                        invite = inviteCode,
                        deviceId = deviceId,
                        deviceName = deviceName,
                        publicKey = newIdentity?.publicKeyBase64,
                    )
                } else {
                    // 登录框现在填「昵称或数字 ID」：先按新字段
                    // {identifier, password} 发（服务端 1.12+ 两样都认）。
                    // 老服务器只认 {nickname, password}，第一次失败就回落旧
                    // 字段重试一次；传输层失败（断网/超时）不重试，避免一次
                    // 网络抖动被放大成两次超时。
                    try {
                        api.login(
                            nickname = rawNickname,
                            password = password,
                            deviceId = deviceId,
                            deviceName = deviceName,
                            identifier = rawNickname,
                        )
                    } catch (e: ApiException) {
                        if (e.isTransport || e.httpStatus == 429) throw e
                        AppLog.event("AUTH", "identifier login failed (${e.code}), retrying with nickname")
                        api.login(rawNickname, password, deviceId, deviceName)
                    }
                }
                if (result.token.isBlank()) {
                    throw ApiException("BAD_RESPONSE", "服务器没有返回登录令牌")
                }
                // 注册成功：把注册顺序数字 ID 记下来，进入首页后弹一次
                // 「记住你的 ID」（不可点遮罩/返回关闭）。登录和冷启动恢复
                // 都不设置它。旧服务器注册响应里没有 uid → 不弹。
                if (register) rememberUid = result.user.uid
                // 0.1.9：登录/注册响应自己带版本字段，先用它判断版本是否一致
                // （老服务器没有 → 随后的 refreshActiveServer 会补上）。
                val resolvedNickname = result.user.nickname.ifBlank { rawNickname }
                val account = StoredAccount(
                    id = result.user.id.ifBlank { resolvedNickname },
                    nickname = resolvedNickname,
                    token = result.token,
                    lastUsed = "刚刚",
                )
                // Persist the private keyset under this (server, account); login
                // on this device reuses it, so history stays decryptable.
                val identityNamespace = E2eeAccount.namespace(baseUrl, account.id)
                newIdentity?.let { E2eeAccount.saveIdentity(e2eeSecrets, identityNamespace, it) }
                val hasIdentity = E2eeAccount.loadIdentity(e2eeSecrets, identityNamespace) != null
                val existing = store.findByBaseUrl(baseUrl)
                val info = pendingServerInfo
                val next = store.saveSession(
                    server = existing,
                    baseUrl = baseUrl,
                    serverName = info?.name?.ifBlank { existing?.name ?: serverAddress } ?: existing?.name ?: serverName,
                    account = account,
                )
                persist(next)
                val saved = next.firstOrNull { it.baseUrl == baseUrl }
                if (saved == null) {
                    authError = "保存服务器信息失败，请重试"
                    return@launch
                }
                pendingServerInfo = null
                pendingBaseUrl = ""
                authError = null
                enterServer(saved, saved.account(account.id) ?: account)
                noteAuthVersionInfo(result, baseUrl = baseUrl, serverId = saved.id)
                if (info != null) serverRetentionDays = info.retentionDays
                // No encryption line in the success toast. A missing identity
                // key is the only case worth a dialog (it stops new content
                // from being sealed), and it is raised once, not per login.
                toast(if (register) "注册成功，已登录 $resolvedNickname" else "登录成功：$resolvedNickname")
                if (!hasIdentity) {
                    showE2eeProblem(
                        E2eeProblem(
                            kind = E2eeProblemKind.MissingKey,
                            message = "本设备没有该账号的身份密钥，新消息将无法加密。" +
                                "重新登录或注册一次即可生成新的密钥（服务器上的账号与消息不受影响）。",
                        ),
                    )
                }
            } catch (e: ApiException) {
                authError = e.userMessage()
            } catch (e: Exception) {
                authError = "登录失败：${e.message ?: "未知错误"}"
            } finally {
                authBusy = false
            }
        }
    }

    fun logout() {
        val server = activeStored
        val account = activeAccount
        if (server == null || account == null) {
            backStack.clear()
            screen = Screen.Servers
            tab = 0
            return
        }
        // Explicit logout: invalidate the server session as well (best effort),
        // then clear the local token so the next login must ask for a password.
        val api = accountApi
        val deviceId = store.deviceId()
        if (api != null) {
            scope.launch { runCatching { api.revokeDevice(deviceId) } }
        }
        persist(store.clearToken(server.id, account.id))
        store.setLastActiveServerId(null)
        activeServerId = null
        activeAccountId = null
        nickname = ""
        userId = ""
        serverName = ""
        serverAddress = ""
        serverRegistration = ""
        serverRetentionDays = 0
        isOwner = false
        adminStats = null
        adminSettings = null
        posts = emptyList()
        devices = emptyList()
        avatarPath = null
        avatarId = null
        avatarUrl = null
        bio = ""
        // 退出登录后这条提醒不再有意义（新账号还没注册）。
        rememberUid = null
        backStack.clear()
        screen = Screen.Servers
        tab = 0
        toast("已退出登录，重新打开服务器需要输入密码")
    }

    fun fetchAdminStats(silent: Boolean = false) {
        val server = activeStored ?: return
        val account = activeAccount ?: return
        if (!account.isLoggedIn) return
        // 1 s polling: skip the tick while the previous request is in flight.
        if (adminFetchInFlight) return
        adminFetchInFlight = true
        if (!silent || adminStats == null) {
            adminLoading = true
            adminError = null
        }
        scope.launch {
            try {
                adminStats = ApiClient(server.baseUrl, tokenProvider = { account.token }).adminStats().toView()
                adminError = null
                adminLastUpdatedMillis = System.currentTimeMillis()
                isOwner = true
            } catch (e: ApiException) {
                if (e.isUnauthorized) {
                    handleSessionExpired(server, account)
                } else {
                    isOwner = false
                    // A silent poll failure keeps the previous snapshot on screen
                    // instead of replacing it with a toast/error banner.
                    if (!silent) adminError = e.userMessage()
                }
            } catch (e: Exception) {
                if (!silent) adminError = "获取统计数据失败：${e.message ?: "未知错误"}"
            } finally {
                adminFetchInFlight = false
                adminLoading = false
            }
        }
    }

    // 设置 → 服务器 → 服务器状态 / 服务器管理 两个页面的操作接线（0.1.11）。
    //
    // 两页都在设置页里以全屏 Dialog 打开（ui/ServerAdminScreen.kt），宿主不知道它们
    // 开没开，也不该为此在 HomeActions 里再加字段，所以用 ServerAdminCenter 的两个
    // 回调注入：状态页要重新拉一次 /admin/stats，管理页的低带宽开关走 PUT
    // /admin/settings（和「服务器设置」页里的那个是同一个写接口，App 里只有一处入口）。
    SideEffect {
        ServerAdminCenter.onRefreshStatus = { fetchAdminStats(silent = true) }
        ServerAdminCenter.onToggleLowBandwidth = { enabled -> setLowBandwidth(enabled) }
        ServerAdminCenter.lowBandwidthSaving = adminSettingsSaving
    }

    /**
     * `GET /admin/stats?light=1`：**只**刷新设置页那三个数字（在线 / 成员 / 消息数）。
     *
     * 为什么单独一条：设置页的 15 秒轮询以前走完整版 `/admin/stats`——那个接口要采样
     * CPU、算内存占用、遍历 `data/uploads` 求存储字节、拼在线用户名单，每 15 秒做一遍
     * 纯属浪费（而且这些数字在设置页上基本不变）。轻量版只回三个内存里的计数。
     *
     * 合并而不是替换：完整版快照（Admin 页的 1 秒轮询/手动刷新）里的 CPU、存储、
     * 带宽这些字段不能被轻量版的 0 覆盖掉——只把三个数字拍进去。
     */
    fun fetchAdminStatsLight() {
        val server = activeStored ?: return
        val account = activeAccount ?: return
        if (!account.isLoggedIn) return
        if (adminFetchInFlight) return
        adminFetchInFlight = true
        scope.launch {
            try {
                val light = ApiClient(server.baseUrl, tokenProvider = { account.token })
                    .adminStatsLight()
                    .toView()
                val previous = adminStats
                adminStats = if (previous == null) {
                    light
                } else {
                    previous.copy(
                        users = light.users,
                        onlineUsers = light.onlineUsers,
                        messages = light.messages,
                        uptimeSeconds = light.uptimeSeconds.takeIf { it > 0L }
                            ?: previous.uptimeSeconds,
                    )
                }
                isOwner = true
            } catch (e: ApiException) {
                if (e.isUnauthorized) {
                    handleSessionExpired(server, account)
                } else if (e.httpStatus == 403) {
                    // 真正的「不是服主」才改 isOwner；网络抖动/超时不能把管理入口收掉。
                    isOwner = false
                }
            } catch (_: Exception) {
                // 轻量轮询是「锦上添花」：失败什么都不做，下一次 15 秒后再试。
            } finally {
                adminFetchInFlight = false
            }
        }
    }

    // 「设置 → 服务器 → 服务器状态」：页面上那些数字（在线人数 / 消息数 / 存储 /
    // 运行时长）以前只在**打开那一刻**拉一次，之后再也不会变（`ServerStatusScreen`
    // 的 `LaunchedEffect(Unit)` 只跑一次），用户要退出重进才看到新值。
    // 这里补一条：停在设置页（含它上面的全屏 Dialog）且是服主时，每 15 秒静默刷一次。
    // `/admin/stats` 只有服主拿得到（服务端 requireOwner），非服主这个循环不跑。
    // 0.1.13+：这一条改用 `?light=1`（只回三个数字），完整版留给 Admin 页的 1 秒轮询。
    LaunchedEffect(screen, tab, isOwner, activeServerId) {
        val onSettings = screen == Screen.ServerSettings || (screen == Screen.Home && tab == SETTINGS_TAB)
        if (!onSettings || !isOwner) return@LaunchedEffect
        while (true) {
            delay(STATUS_PAGE_POLL_MS)
            if (AppVisibility.isForeground) fetchAdminStatsLight()
        }
    }

    // Owner-only Admin page: poll /admin/stats every second while it is visible.
    LaunchedEffect(screen, adminAutoRefresh) {
        if (screen != Screen.Admin) return@LaunchedEffect
        if (!adminAutoRefresh) return@LaunchedEffect
        while (isActive && screen == Screen.Admin && adminAutoRefresh) {
            delay(1_000L)
            if (screen != Screen.Admin || !adminAutoRefresh) break
            if (isOwner) fetchAdminStats(silent = true)
        }
    }

    // -- Posts ("动态") --------------------------------------------------------

    fun loadPosts() {
        val api = accountApi ?: return
        if (postsLoading) return
        postsLoading = true
        postsError = null
        scope.launch {
            try {
                posts = api.posts().map { it.toUiPost() }
            } catch (e: ApiException) {
                postsError = e.userMessage()
                if (e.isUnauthorized) {
                    val server = activeStored
                    val account = activeAccount
                    if (server != null && account != null) handleSessionExpired(server, account)
                }
            } catch (e: Exception) {
                postsError = "加载动态失败：${e.message ?: "未知错误"}"
            } finally {
                postsLoading = false
            }
        }
    }

    fun openPostComposer() {
        if (accountApi == null) {
            toast("请先登录服务器再发布动态")
            return
        }
        postText = ""
        postImageBytes = null
        postImageBitmap = null
        postError = null
        postBusy = false
        postComposerOpen = true
    }

    fun applyPostImage(result: MediaResult) {
        when (result) {
            is MediaResult.Picked -> scope.launch {
                val bytes = withContext(Dispatchers.IO) { compressImage(context, result.uri) }
                if (bytes == null) {
                    postError = "读取图片失败，请重新选择或拍照"
                    return@launch
                }
                if (bytes.size > MAX_UPLOAD_BYTES) {
                    postError = "图片压缩后仍然太大，请换一张"
                    return@launch
                }
                postImageBytes = bytes
                postImageBitmap = withContext(Dispatchers.Default) { decodeImageBitmap(bytes) }
                postError = null
            }

            is MediaResult.Failed -> postError = result.reason
            MediaResult.Cancelled -> Unit
        }
    }

    fun publishPost() {
        if (blockedByLifecycle()) return
        val api = accountApi
        if (api == null) {
            postError = "请先登录服务器"
            return
        }
        if (postBusy) return
        val text = postText.trim()
        val bytes = postImageBytes
        if (text.isEmpty() && bytes == null) {
            postError = "请输入文字或选择一张图片"
            return
        }
        postBusy = true
        postError = null
        scope.launch {
            try {
                val attachmentId = if (bytes != null) {
                    api.upload(imageFileName("post"), "image/jpeg", bytes).id
                } else {
                    null
                }
                api.createPost(text, attachmentId)
                postComposerOpen = false
                postText = ""
                postImageBytes = null
                postImageBitmap = null
                toast("动态已发布")
                loadPosts()
            } catch (e: ApiException) {
                postError = e.userMessage()
                if (e.isUnauthorized) {
                    val server = activeStored
                    val account = activeAccount
                    if (server != null && account != null) handleSessionExpired(server, account)
                }
            } catch (e: Exception) {
                postError = "发布失败：${e.message ?: "未知错误"}"
            } finally {
                postBusy = false
            }
        }
    }

    fun setPostArchived(postId: String, archived: Boolean) {
        val api = accountApi ?: return
        scope.launch {
            try {
                api.updatePost(postId, archived = archived)
                toast(if (archived) "已归档" else "已恢复到动态列表")
                loadPosts()
            } catch (e: ApiException) {
                reportApiError(if (archived) "归档失败" else "恢复失败", e)
            } catch (e: Exception) {
                toast("操作失败：${e.message ?: "未知错误"}")
            }
        }
    }

    fun deletePost(postId: String) {
        val api = accountApi ?: return
        scope.launch {
            try {
                api.deletePost(postId)
                toast("动态已删除")
                loadPosts()
            } catch (e: ApiException) {
                reportApiError("删除失败", e)
            } catch (e: Exception) {
                toast("删除失败：${e.message ?: "未知错误"}")
            }
        }
    }

    // -- Devices --------------------------------------------------------------

    fun loadDevices() {
        val api = accountApi ?: return
        devicesLoading = true
        devicesError = null
        scope.launch {
            try {
                devices = api.devices()
            } catch (e: ApiException) {
                devicesError = e.userMessage()
                if (e.isUnauthorized) {
                    val server = activeStored
                    val account = activeAccount
                    if (server != null && account != null) handleSessionExpired(server, account)
                }
            } catch (e: Exception) {
                devicesError = "加载设备失败：${e.message ?: "未知错误"}"
            } finally {
                devicesLoading = false
            }
        }
    }

    fun revokeDevice(device: DeviceDto) {
        val api = accountApi ?: return
        val server = activeStored
        val account = activeAccount
        deviceBusy = true
        scope.launch {
            try {
                api.revokeDevice(device.id)
                if (device.current && server != null && account != null) {
                    handleSessionExpired(server, account)
                } else {
                    toast("已撤销「${device.name}」的登录")
                    loadDevices()
                }
            } catch (e: ApiException) {
                reportApiError("撤销设备失败", e)
            } catch (e: Exception) {
                toast("撤销设备失败：${e.message ?: "未知错误"}")
            } finally {
                deviceBusy = false
            }
        }
    }

    fun revokeOtherDevices() {
        val api = accountApi ?: return
        deviceBusy = true
        scope.launch {
            try {
                api.revokeOtherDevices()
                toast("已撤销其它所有设备")
                loadDevices()
            } catch (e: ApiException) {
                reportApiError("撤销其它设备失败", e)
            } catch (e: Exception) {
                toast("撤销其它设备失败：${e.message ?: "未知错误"}")
            } finally {
                deviceBusy = false
            }
        }
    }

    // -- Server settings (owner) ----------------------------------------------

    fun loadAdminSettings() {
        val api = accountApi ?: return
        adminSettingsLoading = true
        adminSettingsError = null
        scope.launch {
            try {
                val settings = api.adminSettings()
                adminSettings = settings
                isOwner = true
                if (settings.name.isNotBlank()) serverName = settings.name
                serverRegistration = settings.registration
                serverRetentionDays = settings.retentionDays
            } catch (e: ApiException) {
                adminSettingsError = e.userMessage()
                if (e.isUnauthorized) {
                    val server = activeStored
                    val account = activeAccount
                    if (server != null && account != null) handleSessionExpired(server, account)
                }
            } catch (e: Exception) {
                adminSettingsError = "读取服务器设置失败：${e.message ?: "未知错误"}"
            } finally {
                adminSettingsLoading = false
            }
        }
    }

    fun saveAdminSettings(
        name: String,
        memberCap: String,
        registration: String,
        inviteCode: String,
        retentionDays: String,
    ) {
        val api = accountApi ?: return
        val cap = memberCap.toIntOrNull()
        val retention = retentionDays.toIntOrNull()
        adminSettingsSaveError = null
        adminSettingsSavedMessage = null
        if (name.isBlank()) {
            adminSettingsSaveError = "服务器名称不能为空"
            return
        }
        if (cap == null || cap < 0) {
            adminSettingsSaveError = "成员上限必须是非负整数（0 = 不限）"
            return
        }
        if (retention == null || retention < 0) {
            adminSettingsSaveError = "消息保留天数必须是非负整数（0 = 永久保留）"
            return
        }
        if (adminSettingsSaving) return
        adminSettingsSaving = true
        val server = activeStored
        scope.launch {
            try {
                val updated = api.updateAdminSettings(
                    name = name.trim(),
                    memberCap = cap,
                    registration = registration,
                    inviteCode = inviteCode.trim(),
                    retentionDays = retention,
                )
                adminSettings = updated
                serverName = updated.name
                serverRegistration = updated.registration
                serverRetentionDays = updated.retentionDays
                adminSettingsSavedMessage = "已保存（服务器已生效）"
                toast("服务器设置已保存")
                if (server != null) persist(store.rename(server.id, updated.name))
            } catch (e: ApiException) {
                adminSettingsSaveError = e.userMessage()
                if (e.isUnauthorized) {
                    val account = activeAccount
                    if (server != null && account != null) handleSessionExpired(server, account)
                }
            } catch (e: Exception) {
                adminSettingsSaveError = "保存失败：${e.message ?: "未知错误"}"
            } finally {
                adminSettingsSaving = false
            }
        }
    }

    fun openServerSettings(serverId: String?) {
        settingsServerId = serverId ?: activeServerId
        adminSettingsSaveError = null
        adminSettingsSavedMessage = null
        navigateTo(Screen.ServerSettings)
        if (settingsServerId == activeServerId) loadAdminSettings()
    }

    // -- Room navigation ------------------------------------------------------

    /** Opens a real server room: loads history + pinned messages, then Chat. */
    fun openRoomObject(room: RoomDto) {
        // 已经在看这一间、而且**上一次确实加载成功了**：不要再走一遍 openRoom。
        // 它会先清空消息列表再重新拉，碰上没有本机缓存的房间（全服公告就是这样）
        // 就只剩标题栏、消息全空 —— 这就是用户看到的「点一下消息消失、再点又冒出来」。
        //
        // 判据从「activeRoom 是不是它」换成 `needsLoad()`：已经选中但**没加载成功**
        // （第一次被顶掉 / 失败 / 正在重试）时，重复点击必须变成重试，而不是什么
        // 都不做 —— 后者正是「第一次点空，再点还是空，必须先点别的会话」的根因。
        val current = session
        if (screen == Screen.Chat && current != null && current.activeRoom?.id == room.id &&
            !current.needsLoad(room.id)
        ) {
            return
        }
        chatTitle = if (room.kind == "dm") room.name else "# ${room.name}"
        replyTo = null
        input = ""
        // 新会话：草稿还没恢复，用户也还没动过输入框（selectRoom/openRoom 会先
        // flush 旧房间的草稿，此时 activeRoom 还是旧房间）。
        draftDirty = false
        // **同步**选中：右栏在这一次事件处理里就切到会话，不会先画一帧空状态再换
        // 内容（用户看到的「点好友 → 消息闪一下就没了」）。状态仍然只有
        // `session.activeRoom` 一份，没有第二个 detailVisible。
        session?.selectRoom(room)
        navigateTo(Screen.Chat)
        scope.launch {
            // 只做网络部分：如果用户在这之前又点了别的会话，这次打开会被
            // loadSelectedRoom 直接作废（不会把选中的房间抢回来）。
            val error = session?.loadSelectedRoom(room)
            if (error != null) toast("加载消息失败：${error.userMessage()}")
        }
    }

    /**
     * 取消当前会话选中：右侧整块面板（标题栏 + 消息 + 输入栏）一起消失，回到
     * 「未选中会话」状态——Expanded 宽屏下右栏变成空状态占位，其它宽度回到会话列表。
     *
     * 这是「点已选中的会话 = 取消选中」的唯一出口，避免出现「消息没了但标题还在」
     * 的中间态（用户反馈的全服公告/别人私聊点了第二次只剩标题栏）。
     */
    fun closeChatSelection() {
        session?.closeRoom()
        chatTitle = ""
        input = ""
        replyTo = null
        draftDirty = false
        backStack.clear()
        screen = Screen.Home
        tab = 0
    }

    fun openRow(row: HomeRow) {
        val room = session?.rooms?.firstOrNull { it.id == row.id }
        if (room == null) {
            // 公告频道是占位行（房间还没下发）：拉一次列表，**拉完直接把房间打开**。
            // 以前只 toast「正在加载…」就返回，用户必须再点一次才有内容
            // ——这就是「再点公告右侧还是空，再点一次才有」。
            if (row.announcement) {
                toast("正在加载全服公告…")
                val s = session
                if (s != null) {
                    scope.launch {
                        s.refreshRooms()
                        val fresh = s.rooms.firstOrNull { isAnnouncementRoom(it.id, it.kind) }
                        if (fresh != null) {
                            openRoomObject(fresh)
                        } else {
                            toast("还没加载到全服公告，稍后再试")
                        }
                    }
                }
                return
            }
            toast("这个会话已不存在，请点右上角刷新会话列表")
            return
        }
        // 点当前已选中的会话：能把这一间**重试**一次，或者什么都不做。
        //
        // 以前这里是「再点一次 = 取消选中」，而取消选中会把右栏清空——于是任何
        // 一次重复投放的点击（快速双击、列表重组后指针事件重放、宽屏点列表又点
        // 同一行）都会变成「消息闪一下就没了，再点一次才回来」。同一次点击必须
        // 只产生一个确定结果：打开 / 保持打开。「取消选中」只由返回键显式触发
        // （宽屏双栏里注册的 BackHandler，见 AdaptiveScope 里的下边几行）。
        //
        // 另外：选中了**不等于**加载好了。上一次打开被顶掉/失败时 `needsLoad()`
        // 为真，这里必须补一次重试——否则用户点同一行永远没反应，只能先点别的
        // 会话再点回来（真机反馈的「切两次才有」）。
        val currentRoomId = session?.activeRoom?.id
        if (currentRoomId == room.id) {
            if (screen != Screen.Chat) navigateTo(Screen.Chat)
            val s = session
            if (s != null && s.needsLoad(room.id)) {
                scope.launch {
                    val error = s.retrySelectedRoom()
                    if (error != null) toast("加载消息失败：${error.userMessage()}")
                }
            }
            return
        }
        openRoomObject(room)
    }

    // -- Server lifecycle: 关停弹窗的两个跳转 ---------------------------------

    /** 关停弹窗「查看公告」：直接打开全服公告频道（还没加载到 room 就提示）。 */
    fun openAnnouncementRoom() {
        val room = session?.rooms?.firstOrNull { isAnnouncementRoom(it.id, it.kind) }
        if (room == null) {
            toast("还没加载到全服公告，稍后再试")
            return
        }
        openRoomObject(room)
    }

    /**
     * 关停弹窗「迁移到新服务器」：把地址/名称/指纹预填进「我的服务器」列表，
     * 然后跳到登录页用新服务器账号登录（不搬密钥与聊天记录）。
     */
    fun migrateToNewServer(target: MigrateTargetDto) {
        val normalized = EndpointParser.normalize(target.url)
        if (normalized == null) {
            toast("迁移地址不可用：${target.url}")
            return
        }
        if (store.findByBaseUrl(normalized) == null) {
            persist(
                store.upsert(
                    StoredServer(
                        id = store.newServerId(),
                        baseUrl = normalized,
                        name = target.name.ifBlank { normalized },
                        fingerprint = target.fingerprint?.takeIf { it.isNotBlank() },
                    ),
                ),
            )
        }
        addHost = normalized
        pendingBaseUrl = normalized
        pendingServerInfo = null
        serverRegistration = ""
        authNickname = ""
        authServerName = target.name.ifBlank { normalized }
        authError = null
        if (store.findByBaseUrl(normalized)?.isLoggedIn == false) {
            toast("已把「${target.name.ifBlank { normalized }}」加进服务器列表，用新账号登录即可")
        }
        navigateTo(Screen.Auth)
    }

    // 弹窗里的两个动作由 ServerLifecycleCenter 回调（宿主在 HomeScreen 里）。
    // 用 session 当 key：换服务器/重连后回调拿到的是最新的 session。
    LaunchedEffect(session) {
        ServerLifecycleCenter.onOpenAnnouncement = { openAnnouncementRoom() }
        ServerLifecycleCenter.onMigrateTo = { target -> migrateToNewServer(target) }
    }

    // 在线时服主改了关停计划 / 发了紧急公告：WS 连上（含重连）就补拉一次
    // `/server/info`，弹窗宿主按 id / 关停计划去重后决定弹不弹。
    LaunchedEffect(session?.wsConnected) {
        if (session?.wsConnected == true) ServerLifecycleCenter.refresh()
    }

    // -- Media: avatar / chat image / post image / scanner --------------------

    fun applyAvatar(result: MediaResult) {
        val server = activeStored
        val account = activeAccount
        if (server == null || account == null) {
            reportMediaFailure(context, result)
            if (result is MediaResult.Picked) toast("请先登录服务器再设置头像")
            return
        }
        when (result) {
            is MediaResult.Picked -> scope.launch {
                val jpeg = withContext(Dispatchers.IO) { squareAvatarJpeg(context, result.uri) }
                if (jpeg == null) {
                    toast("读取图片失败，请重新选择")
                    return@launch
                }
                // 1) 本地先落盘：断网/上传失败时至少自己看得到（离线兜底）。
                val file = profiles.avatarFile(server.id, account.id)
                val saved = withContext(Dispatchers.IO) {
                    runCatching { file.writeBytes(jpeg) }.isSuccess
                }
                if (saved) {
                    profiles.setAvatar(server.id, account.id, file.absolutePath)
                    avatarPath = file.absolutePath
                } else {
                    // 存储写不进去也要继续走网络：头像能不能给别人看取决于服务端。
                    toast("本机保存头像失败，存储空间可能已满")
                }
                val api = accountApi
                if (api == null) {
                    toast("头像已保存在本机，登录后才能同步给别人看")
                    return@launch
                }
                try {
                    // 2) 先上传成附件，3) 再把自己的 avatarId 指过去（服务端派生 avatarUrl）。
                    val upload = api.upload(
                        filename = imageFileName("avatar"),
                        mime = "image/jpeg",
                        bytes = jpeg,
                    )
                    val attachmentId = upload.id.takeIf { it.isNotBlank() }
                        ?: throw ApiException("BAD_RESPONSE", "服务器没有返回附件 ID")
                    val updated = api.updateMyProfile(avatarId = attachmentId)
                    val remoteId = updated.avatarId?.takeIf { it.isNotBlank() } ?: attachmentId
                    // 服务端没派生 URL 时退回上传响应里的地址；两者都没有也能靠 id 取图。
                    val remoteUrl = updated.avatarUrl?.takeIf { it.isNotBlank() }
                        ?: upload.url.takeIf { it.isNotBlank() }
                    avatarId = remoteId
                    avatarUrl = remoteUrl
                    profiles.setServerAvatar(server.id, account.id, remoteId, remoteUrl)
                    toast("头像已更新")
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: ApiException) {
                    if (e.isUnauthorized) {
                        handleSessionExpired(server, account)
                    } else if (e.isTransport) {
                        toast("网络连不上服务器，头像已保存在本机；联网后请重新设置一次")
                    } else {
                        toast("服务器拒绝了这次头像更新：${e.userMessage()}")
                    }
                } catch (e: Exception) {
                    toast("头像上传失败：${e.message ?: "未知错误"}")
                }
            }

            is MediaResult.Failed -> toast(result.reason)
            MediaResult.Cancelled -> Unit
        }
    }

    fun handleChatImage(result: MediaResult) {
        if (result is MediaResult.Picked && blockedByLifecycle()) return
        when (result) {
            is MediaResult.Picked -> {
                // Sending a picture also consumes an active "reply" selection.
                val quotedId = replyTo?.id
                replyTo = null
                scope.launch {
                    val s = session
                    if (s == null || s.activeRoom == null) {
                        toast("请先打开一个会话再发图片")
                        return@launch
                    }
                    toast("正在压缩并上传图片…")
                    val bytes = withContext(Dispatchers.IO) { compressImage(context, result.uri) }
                    if (bytes == null) {
                        toast("读取图片失败，请重新选择")
                        return@launch
                    }
                    if (bytes.size > MAX_UPLOAD_BYTES) {
                        toast("图片压缩后仍然太大，请换一张")
                        return@launch
                    }
                    val error = s.sendImage(bytes, imageFileName("chat"), replyToId = quotedId)
                    reportChatError(error, "发送图片失败")
                }
            }

            is MediaResult.Failed -> toast(result.reason)
            MediaResult.Cancelled -> Unit
        }
    }

    /**
     * Attaches an arbitrary file picked with the system document picker. The
     * bytes are encrypted client-side before upload (see ChatSession.sendFile);
     * files above the backend's 10 MB cap are rejected before reading.
     */
    fun handleChatFile(result: MediaResult) {
        if (result is MediaResult.Picked && blockedByLifecycle()) return
        when (result) {
            is MediaResult.Picked -> {
                val quotedId = replyTo?.id
                replyTo = null
                scope.launch {
                    val s = session
                    if (s == null || s.activeRoom == null) {
                        toast("请先打开一个会话再发文件")
                        return@launch
                    }
                    val read = withContext(Dispatchers.IO) { readPickedDocument(context, result.uri) }
                    when (read) {
                        is DocumentRead.Success -> {
                            val error = s.sendFile(
                                bytes = read.bytes,
                                fileName = read.name,
                                mime = read.mime,
                                replyToId = quotedId,
                            )
                            reportChatError(error, "发送文件失败")
                        }

                        is DocumentRead.TooLarge -> toast(
                            "文件太大：${read.name}（${formatFileSize(read.size)}）。" +
                                "服务器附件上限为 10 MB，请选择更小的文件。",
                        )

                        is DocumentRead.Failed -> toast(read.reason)
                    }
                }
            }

            is MediaResult.Failed -> toast(result.reason)
            MediaResult.Cancelled -> Unit
        }
    }

    /** Downloads+decrypts one attachment and opens it with the system viewer. */
    fun openAttachmentMessage(message: Message) {
        val s = session ?: return
        // 省流量：文件不存在自动下载，只有点开才下；点开 = 用户明确要这一份，
        // 先在 `DataSaver` 里登记（蜂窝网络下这次允许下载），再走原来的下载流程。
        message.attachmentId?.let { DataSaver.requestMedia(it) }
        scope.launch {
            toast("正在下载并解密附件…")
            val downloaded = s.downloadAttachment(message) ?: return@launch
            val saved = withContext(Dispatchers.IO) {
                saveChatAttachment(context, downloaded.bytes, downloaded.name)
            }
            if (saved == null) {
                toast("保存附件失败，请重试")
                return@launch
            }
            openChatAttachment(context, saved.second, downloaded.mime)
        }
    }
    fun openJoinGroupDialog(prefill: String = "") {
        joinGroupOpen = true
        joinGroupBusy = false
        joinGroupError = null
        joinGroupNotice = null
        joinGroupPreview = null
        joinGroupInitialCode = prefill
        joinSearchResults = emptyList()
        joinSearchBusy = false
        joinSearchError = null
    }

    fun startScan() {
        scanBusy = false
        scanError = null
        scanResult = null
        navigateTo(Screen.Scan)
    }

    /**
     * 扫码扫到一个人之后的落地动作（#6）：**先看是不是好友**。
     *
     * 不是好友 → 进「添加好友」页并带出对方信息（`AddFriendDraft` 投递，页面自己
     * 查一次资料、渲染确认卡），用户点「发送好友验证」；直接开私聊是没有意义的：
     * 服务器只给好友开 DM，非好友要么报错，要么留下一个打不开的空会话。
     * 已经是好友 → 保持原行为，`POST /rooms/dm` 打开会话。
     */
    fun openScannedAccount(account: com.aegis.chat.net.ScanPayload.AccountLink) {
        val s = session
        if (s == null) {
            scanError = "请先登录服务器，再用好友二维码发起私聊"
            return
        }
        val target = account.nickname.trim()
        val alreadyFriend = target.isNotBlank() &&
            contacts.any { it.name.equals(target, ignoreCase = true) }
        if (!alreadyFriend) {
            if (target.isBlank()) {
                scanError = "这张二维码里没有昵称，无法添加好友"
                return
            }
            // 投递一次待查目标：添加好友页打开即自动查出对方资料（头像/昵称/ID）。
            AddFriendDraft.put(target)
            addFriendBusy = false
            addFriendError = null
            addFriendNotice = "扫码识别到 $target：还不是你的好友，发送验证后对方会出现在通讯录"
            scanResult = null
            leaveScanIfOpen()
            navigateTo(Screen.AddFriend)
            return
        }
        scope.launch {
            val (room, error) = s.openDirectMessage(target)
            if (room == null) {
                scanError = error?.userMessage() ?: "打开私聊失败，请重试"
                return@launch
            }
            scanResult = null
            leaveScanIfOpen()
            openRoomObject(room)
        }
    }

    fun handleScannedText(raw: String) {
        if (scanResult != null) return
        scanError = null
        scanResult = when (val payload = ScanPayloadParser.parse(raw)) {
            is ScanPayload.ServerLink -> ScanResultUi(
                raw = payload.raw,
                title = "识别到服务器地址",
                message = "服务器地址：${payload.baseUrl}。点下面的按钮进入添加服务器流程，" +
                    "客户端会请求 /server/info 校验它是不是可用的 ChatUI 服务器。",
                actionLabel = "添加这台服务器",
                action = {
                    scanResult = null
                    goAddServerWithPrefill(payload.baseUrl)
                },
            )

            is ScanPayload.AccountLink -> {
                val sameServer = payload.serverBaseUrl == null || payload.serverBaseUrl == serverAddress
                when {
                    !sameServer -> ScanResultUi(
                        raw = payload.raw,
                        title = "好友二维码来自其它服务器",
                        message = "这个二维码指向 ${payload.serverBaseUrl}。" +
                            "请先添加并登录那台服务器，再扫码即可直接发起私聊。",
                        actionLabel = "添加那台服务器",
                        action = {
                            scanResult = null
                            payload.serverBaseUrl?.let { goAddServerWithPrefill(it) }
                        },
                    )

                    session == null -> ScanResultUi(
                        raw = payload.raw,
                        title = "识别到好友：${payload.nickname}",
                        message = "当前还没有登录任何服务器。先登录这台服务器，再扫描同一张码即可直接打开私聊。",
                    )

                    else -> ScanResultUi(
                        raw = payload.raw,
                        title = "识别到好友：${payload.nickname}",
                        message = "点下面的按钮会用服务器真实的私聊接口（POST /rooms/dm）打开你们的会话。",
                        actionLabel = "打开私聊",
                        action = {
                            scanResult = null
                            openScannedAccount(payload)
                        },
                    )
                }
            }

            is ScanPayload.GroupInvite -> {
                val sameServer = payload.serverBaseUrl == null || payload.serverBaseUrl == serverAddress
                when {
                    session == null -> ScanResultUi(
                        raw = payload.raw,
                        title = "识别到群聊/频道邀请",
                        message = "当前还没有登录任何服务器。先登录这台服务器，再点开邀请链接即可加入。",
                    )

                    !sameServer -> ScanResultUi(
                        raw = payload.raw,
                        title = "群邀请来自其它服务器",
                        message = "这个邀请链接指向 ${payload.serverBaseUrl}。" +
                            "请先添加并登录那台服务器，再打开邀请链接加入。",
                        actionLabel = "添加那台服务器",
                        action = {
                            scanResult = null
                            payload.serverBaseUrl?.let { goAddServerWithPrefill(it) }
                        },
                    )

                    else -> ScanResultUi(
                        raw = payload.raw,
                        title = "识别到群聊/频道邀请",
                        message = "点下面的按钮预览群信息并加入；如果这个群开启了加入审批，会先提交申请。",
                        actionLabel = "打开群邀请",
                        action = {
                            scanResult = null
                            leaveScanIfOpen()
                            joinGroupOpen = true
                            joinGroupBusy = false
                            joinGroupError = null
                            joinGroupNotice = null
                            joinGroupPreview = null
                            joinGroupInitialCode = payload.code
                        },
                    )
                }
            }

            is ScanPayload.PlainText -> ScanResultUi(
                raw = payload.text,
                title = "识别到二维码内容",
                message = "这不是服务器或好友二维码，所以不会自动跳转。可以复制内容后手动处理。",
            )

            is ScanPayload.Unsupported -> {
                scanError = payload.reason
                null
            }
        }
    }

    fun decodeScanUri(uri: Uri) {
        if (scanBusy) return
        scanBusy = true
        scanError = null
        scanResult = null
        scope.launch {
            val bytes = withContext(Dispatchers.IO) { readImageBytes(context, uri) }
            if (bytes == null) {
                scanBusy = false
                scanError = "读取图片失败，请重新选择一张图片"
                return@launch
            }
            val text = withContext(Dispatchers.Default) { QrDecoder.decodeImageBytes(bytes) }
            scanBusy = false
            if (text.isNullOrBlank()) {
                scanError = "图片里没有识别到二维码。请确认二维码完整、清晰，或换一张图片再试。"
            } else {
                handleScannedText(text)
            }
        }
    }

    // -- Room dialogs / refresh ----------------------------------------------

    fun openNewChatDialog(dm: Boolean) {
        if (blockedByLifecycle()) return
        newChatOpen = true
        newChatDm = dm
        newChatName = ""
        newChatBusy = false
        newChatError = null
    }

    /** `POST /rooms` or `POST /rooms/dm`, then opens the resulting room. */
    fun submitNewChat() {
        if (blockedByLifecycle()) return
        val s = session ?: return
        val name = newChatName.trim()
        if (name.isBlank()) {
            newChatError = if (newChatDm) "请输入对方昵称" else "请输入频道名称"
            return
        }
        newChatBusy = true
        newChatError = null
        scope.launch {
            val result = if (newChatDm) s.openDirectMessage(name) else s.createChannel(name)
            val room = result.first
            val error = result.second
            newChatBusy = false
            if (room == null) {
                newChatError = error?.userMessage() ?: "创建失败，请重试"
            } else {
                newChatOpen = false
                newChatName = ""
                openRoomObject(room)
            }
        }
    }

    fun refreshRoomsNow() {
        val s = session ?: return
        scope.launch {
            val error = s.refreshRooms()
            if (error == null) {
                toast(if (s.rooms.isEmpty()) "已刷新：还没有频道，创建一个" else "已刷新 ${s.rooms.size} 个会话")
            } else if (error.isUnauthorized) {
                val stored = activeStored
                val account = activeAccount
                if (stored != null && account != null) handleSessionExpired(stored, account)
            } else {
                toast(error.userMessage())
            }
        }
    }

    fun startDirectMessage(nickname: String) {
        val s = session
        if (s == null) {
            addFriendError = "请先登录服务器"
            return
        }
        val trimmed = nickname.trim()
        if (trimmed.isBlank()) {
            addFriendError = "请输入对方昵称"
            return
        }
        addFriendBusy = true
        addFriendError = null
        scope.launch {
            val (room, error) = s.openDirectMessage(trimmed)
            addFriendBusy = false
            if (room == null) {
                addFriendError = error?.userMessage() ?: "发起私聊失败，请重试"
            } else {
                navigateBack()
                openRoomObject(room)
            }
        }
    }

    fun openFriendChat(friend: Friend) {
        val s = session
        if (s == null) {
            toast("请先登录服务器")
            return
        }
        if (friend.name.isBlank()) {
            toast("这个成员的信息不完整，无法发起私聊")
            return
        }
        scope.launch {
            val (room, error) = s.openDirectMessage(friend.name)
            if (room == null) {
                toast(error?.userMessage() ?: "发起私聊失败")
            } else {
                openRoomObject(room)
            }
        }
    }

    // -- Friends / verification / members ------------------------------------

    fun openFriendRequests() {
        val s = session ?: return
        friendListBusy = true
        friendListError = null
        navigateTo(Screen.FriendRequests)
        scope.launch {
            val error = s.refreshFriends()
            friendListBusy = false
            friendListError = error?.userMessage()
            if (error != null && error.isUnsupportedEndpoint) {
                friendListError = "这台服务器的后端还不支持好友验证，请升级服务器"
            }
        }
    }

    fun sendFriendRequestNow(nickname: String, message: String) {
        if (blockedByLifecycle()) return
        val s = session ?: return
        addFriendBusy = true
        addFriendError = null
        addFriendNotice = null
        scope.launch {
            val result = s.sendFriendRequest(nickname, message.ifBlank { null })
            val request = result.first
            val error = result.second
            addFriendBusy = false
            if (request == null) {
                addFriendError = error?.userMessage() ?: "发送失败，请重试"
            } else {
                addFriendNotice = "好友验证已发送给 ${request.toNickname.ifBlank { nickname }}，等待对方接受"
            }
        }
    }

    fun answerFriendRequest(request: FriendRequestDto, accept: Boolean) {
        val s = session ?: return
        friendListBusy = true
        friendListError = null
        scope.launch {
            val error = if (accept) s.acceptFriendRequest(request.id) else s.rejectFriendRequest(request.id)
            friendListBusy = false
            friendListError = error?.userMessage()
            toast(
                when {
                    error != null -> error.userMessage()
                    accept -> "已添加 ${request.fromNickname} 为好友，可以私聊了"
                    else -> "已拒绝好友申请"
                },
            )
        }
    }

    fun removeFriend(friend: FriendDto) {
        val s = session ?: return
        friendListBusy = true
        scope.launch {
            val error = s.deleteFriend(friend.nickname)
            friendListBusy = false
            friendListError = error?.userMessage()
            toast(if (error == null) "已删除好友 ${friend.nickname}" else error.userMessage())
        }
    }

    fun blockFriend(friend: FriendDto) {
        val s = session ?: return
        friendListBusy = true
        scope.launch {
            val error = s.blockUser(friend.nickname)
            friendListBusy = false
            friendListError = error?.userMessage()
            toast(if (error == null) "已拉黑 ${friend.nickname}" else error.userMessage())
        }
    }

    fun unblockFriend(friend: FriendDto) {
        val s = session ?: return
        friendListBusy = true
        scope.launch {
            val error = s.unblockUser(friend.nickname)
            friendListBusy = false
            friendListError = error?.userMessage()
            toast(if (error == null) "已解除拉黑 ${friend.nickname}" else error.userMessage())
        }
    }

    /** Deletes a friendship from the member profile page (confirm dialog there). */
    fun deleteFriendFromProfile(friend: Friend) {
        val s = session ?: return
        val target = s.friendByNickname(friend.name)?.nickname ?: friend.name
        friendListBusy = true
        friendListError = null
        scope.launch {
            val error = s.deleteFriend(target)
            friendListBusy = false
            friendListError = error?.userMessage()
            toast(if (error == null) "已删除好友 $target" else error.userMessage())
            if (error == null) navigateBack()
        }
    }

    /** 清除与某个好友的聊天记录（服务端一起删）。 */
    fun clearHistoryWithFriend(friend: Friend) {
        val s = session ?: return
        val room = s.rooms.firstOrNull { it.kind == "dm" && it.members.any { m -> m.id == friend.id } }
        if (room == null) {
            toast("还没有和 TA 的聊天记录")
            return
        }
        friendListBusy = true
        scope.launch {
            val error = s.clearHistory(room)
            friendListBusy = false
            toast(if (error == null) "已清除聊天记录" else error.userMessage())
        }
    }

    /** Blocks an account from the member profile page (confirm dialog there). */
    fun blockFriendFromProfile(friend: Friend) {
        val s = session ?: return
        val target = s.friendByNickname(friend.name)?.nickname ?: friend.name
        friendListBusy = true
        friendListError = null
        scope.launch {
            val error = s.blockUser(target)
            friendListBusy = false
            friendListError = error?.userMessage()
            toast(if (error == null) "已拉黑 $target，对方无法给你发消息" else error.userMessage())
        }
    }

    /** Unblocks an account from the member profile page / block-list page. */
    fun unblockFriendByNickname(nickname: String) {
        val s = session ?: return
        friendListBusy = true
        friendListError = null
        scope.launch {
            val error = s.unblockUser(nickname)
            friendListBusy = false
            friendListError = error?.userMessage()
            toast(if (error == null) "已解除拉黑 $nickname" else error.userMessage())
        }
    }

    // -- Friend detail → settings (task-20) -----------------------------------

    /** `PATCH /friends/:nickname` — syncs the remark into contacts and the detail. */
    fun saveFriendRemark(friend: Friend, remark: String) {
        val s = session ?: return
        if (friendSettingsBusy) return
        friendSettingsBusy = true
        friendSettingsError = null
        scope.launch {
            val error = s.updateFriendRemark(friend.name, remark)
            friendSettingsBusy = false
            if (error != null) {
                friendSettingsError = error.userMessage()
                toast("备注保存失败：${error.userMessage()}")
            } else {
                val saved = s.friendByNickname(friend.name)?.remark.orEmpty()
                if (selectedFriend?.id == friend.id) {
                    selectedFriend = selectedFriend?.copy(remark = saved)
                }
                friendRemarkSavedVersion += 1
                toast(if (saved.isBlank()) "已恢复显示昵称" else "备注已保存：$saved")
            }
        }
    }

    fun setFriendPrivateChat(friend: Friend, enabled: Boolean) {
        FriendLocalPrefs.setPrivateChat(context, friend.name, enabled)
        // 入口已经隐藏（SECRET_CHAT_VISIBLE = false），这里再兜一层：
        // 任何路径下都不再冒出带「私密聊天」字样的提示。
        toast(
            if (E2EE_UI_VISIBLE) {
                if (enabled) "已开启私密聊天（仅本机）" else "已关闭私密聊天"
            } else {
                "已保存"
            },
        )
    }

    fun setFriendAutoDelete(friend: Friend, value: String) {
        FriendLocalPrefs.setAutoDelete(context, friend.name, value)
        toast(if (value == FriendLocalPrefs.AUTO_DELETE_OFF) "已关闭自动删除" else "自动删除：$value（仅本机）")
    }

    fun blockFriendFromSettings(friend: Friend) {
        val s = session ?: return
        if (friendSettingsBusy) return
        friendSettingsBusy = true
        friendSettingsError = null
        scope.launch {
            val error = s.blockUser(friend.name)
            friendSettingsBusy = false
            if (error != null) {
                friendSettingsError = error.userMessage()
                toast("屏蔽失败：${error.userMessage()}")
            } else {
                toast("已屏蔽 ${friend.name}，对方无法给你发消息")
            }
        }
    }

    fun unblockFriendFromSettings(friend: Friend) {
        val s = session ?: return
        if (friendSettingsBusy) return
        friendSettingsBusy = true
        friendSettingsError = null
        scope.launch {
            val error = s.unblockUser(friend.name)
            friendSettingsBusy = false
            if (error != null) {
                friendSettingsError = error.userMessage()
                toast("解除屏蔽失败：${error.userMessage()}")
            } else {
                toast("已解除屏蔽 ${friend.name}")
            }
        }
    }

    /** Deletes the friendship from the settings page, then leaves both pages. */
    fun deleteFriendFromSettings(friend: Friend) {
        val s = session ?: return
        if (friendSettingsBusy) return
        friendSettingsBusy = true
        friendSettingsError = null
        scope.launch {
            val error = s.deleteFriend(friend.name)
            friendSettingsBusy = false
            if (error != null) {
                friendSettingsError = error.userMessage()
                toast("删除好友失败：${error.userMessage()}")
            } else {
                FriendLocalPrefs.clear(context, friend.name)
                selectedFriend = null
                toast("已删除好友 ${friend.name}")
                goHome()
                tab = 1
            }
        }
    }

    fun inviteMember(nickname: String) {
        val s = session ?: return
        val room = s.activeRoom ?: return
        inviteMemberBusy = true
        inviteMemberError = null
        scope.launch {
            val error = s.addMember(nickname, room.id)
            inviteMemberBusy = false
            if (error != null) {
                inviteMemberError = error.userMessage()
            } else {
                inviteSuccessVersion += 1
                // 0.1.14 审核制：这一步只发出 pending 邀请，对方同意后才进群。
                toast("已向 $nickname 发送邀请，等待对方同意")
            }
        }
    }

    // -- 通讯录「群审核」（邀请在群里发，处理在通讯录做） ---------------------

    /** 拉一次 `GET /rooms/invites`：通讯录徽标 + 群审核页都用这一份。 */
    fun refreshInvites() {
        val s = session ?: return
        scope.launch { s.refreshRoomInvites() }
    }

    /** 同意/拒绝别人邀请我进群：同意后我才真的进群（审核制）。 */
    fun answerRoomInvite(invite: RoomInviteDto, accept: Boolean) {
        val s = session ?: return
        scope.launch {
            val error = s.respondRoomInvite(invite.id, accept)
            when {
                error != null -> toast("处理失败：${error.userMessage()}")
                accept -> toast("已加入「${invite.roomTitle}」")
                else -> toast("已拒绝「${invite.roomTitle}」")
            }
        }
    }

    /** 同意/拒绝某人的入群申请：同意后对方进群。 */
    fun answerGroupJoinRequest(invite: RoomInviteDto, approve: Boolean) {
        val s = session ?: return
        scope.launch {
            val error = s.respondGroupJoinRequest(invite, approve)
            val who = invite.userName.ifBlank { invite.inviterName }.ifBlank { "对方" }
            when {
                error != null -> toast("处理失败：${error.userMessage()}")
                approve -> toast("已同意 $who 加入「${invite.roomTitle}」")
                else -> toast("已拒绝 $who 的入群申请")
            }
        }
    }

    /** 群聊右上角「邀请别人加入群聊」：多选好友 → 逐个发 pending 邀请。 */
    fun inviteFriendsToActiveRoom(names: List<String>) {
        val s = session ?: return
        val room = s.activeRoom ?: return
        if (names.isEmpty()) return
        groupInviteBusy = true
        groupInviteError = null
        scope.launch {
            val (invited, error) = s.addMembersToRoom(room.id, names)
            groupInviteBusy = false
            when {
                invited > 0 -> {
                    overlay = null
                    toast("已向 $invited 人发送邀请，等待对方同意")
                }
                error != null -> groupInviteError = error.userMessage()
                else -> groupInviteError = "没有可邀请的人"
            }
        }
    }

    fun removeMember(member: RoomMember) {
        val s = session ?: return
        val room = s.activeRoom ?: return
        inviteMemberBusy = true
        inviteMemberError = null
        scope.launch {
            val error = s.removeMember(member.id, room.id)
            inviteMemberBusy = false
            if (error != null) {
                inviteMemberError = error.userMessage()
            } else {
                toast("已移除 ${member.nickname}")
            }
        }
    }

    fun saveNickname(newName: String) {
        val s = session ?: return
        val stored = activeStored ?: return
        val account = activeAccount ?: return
        scope.launch {
            val result = s.updateNickname(newName)
            val resolved = result.first
            val error = result.second
            when {
                error != null -> toast(error.userMessage())
                resolved != null && resolved != nickname -> {
                    persist(store.renameAccount(stored.id, account.id, resolved))
                    nickname = resolved
                    toast("昵称已修改为 $resolved")
                }
            }
        }
    }

    // -- Group / channel management (backend 1.3.0) --------------------------

    /** Accepts a raw invite link, a `…/api/v1/join/<code>` URL or a bare code. */
    fun extractInviteCode(input: String): String {
        val text = input.trim()
        if (text.isEmpty()) return ""
        val joinIdx = text.lastIndexOf("/join/", ignoreCase = true)
        if (joinIdx >= 0) {
            return text.substring(joinIdx + "/join/".length)
                .substringBefore('?')
                .substringBefore('#')
                .trim('/')
        }
        if (text.contains("code=", ignoreCase = true)) {
            return text.substringAfter("code=", "").substringBefore('&').substringBefore('#').trim('/')
        }
        return text.trim('/')
    }

    fun openGroupInfo() {
        val s = session ?: return
        val room = s.activeRoom ?: return
        // 私密聊天的入口是 ⋮ 里的「私密聊天信息」（onOpenSecretChatInfo）；这里再兜一次，
        // 免得别的调用方把 e2ee 房间带进群管理页（没有群管理/加入审批可拉）。
        if (room.isE2ee) {
            navigateTo(Screen.SecretChatInfo)
            return
        }
        navigateTo(Screen.GroupInfo)
        scope.launch {
            s.refreshMembers(room.id)
            s.loadJoinRequests()
        }
    }

    fun createGroupNow(name: String, description: String, joinApproval: Boolean) {
        if (blockedByLifecycle()) return
        val s = session ?: return
        createGroupBusy = true
        createGroupError = null
        scope.launch {
            val result = s.createGroup(name, description, joinApproval)
            createGroupBusy = false
            val room = result.first
            if (room == null) {
                createGroupError = result.second?.userMessage() ?: "创建群聊失败，请重试"
                return@launch
            }
            createGroupOpen = false
            openRoomObject(room)
        }
    }

    fun previewJoinGroup(input: String) {
        val s = session ?: return
        val code = extractInviteCode(input)
        if (code.isEmpty()) {
            joinGroupError = "请输入邀请链接或邀请码"
            return
        }
        joinGroupBusy = true
        joinGroupError = null
        joinGroupNotice = null
        joinGroupPreview = null
        scope.launch {
            val result = s.loadJoinPreview(code)
            joinGroupBusy = false
            joinGroupPreview = result.first
            joinGroupError = result.second?.userMessage()
        }
    }

    fun joinGroupNow(input: String, message: String) {
        if (blockedByLifecycle()) return
        val s = session ?: return
        val code = extractInviteCode(input)
        if (code.isEmpty()) {
            joinGroupError = "请输入邀请链接或邀请码"
            return
        }
        joinGroupBusy = true
        joinGroupError = null
        joinGroupNotice = null
        scope.launch {
            val result = s.joinByCode(code, message.ifBlank { null })
            joinGroupBusy = false
            val joined = result.first
            if (joined == null) {
                joinGroupError = result.second?.userMessage() ?: "加入失败，请重试"
                return@launch
            }
            val joinedRoom = joined.room
            if (joined.isJoined && joinedRoom != null) {
                joinGroupOpen = false
                joinGroupPreview = null
                joinGroupInitialCode = ""
                openRoomObject(joinedRoom)
            } else {
                joinGroupNotice = "已提交加入申请，等待管理员审批"
                joinGroupPreview = null
            }
        }
    }

    fun searchJoinRooms(input: String) {
        val s = session ?: return
        val query = input.trim()
        if (query.isEmpty()) {
            joinSearchError = "请输入群聊/频道名称"
            return
        }
        joinSearchBusy = true
        joinSearchError = null
        scope.launch {
            val result = s.searchRooms(query)
            joinSearchBusy = false
            joinSearchResults = result.first
            joinSearchError = result.second?.userMessage()
            if (result.second == null && result.first.isEmpty()) {
                joinSearchError = "没有找到名称匹配的群聊/频道"
            }
        }
    }

    fun joinRoomByIdNow(roomId: String, message: String) {
        val s = session ?: return
        joinSearchBusy = true
        joinSearchError = null
        joinGroupNotice = null
        scope.launch {
            val result = s.joinByRoomId(roomId, message.ifBlank { null })
            joinSearchBusy = false
            val joined = result.first
            if (joined == null) {
                // 409 ALREADY_MEMBER / REQUEST_PENDING arrive as backend messages.
                joinSearchError = result.second?.userMessage() ?: "加入失败，请重试"
                return@launch
            }
            val joinedRoom = joined.room
            if (joined.isJoined && joinedRoom != null) {
                joinGroupOpen = false
                joinGroupPreview = null
                joinSearchResults = emptyList()
                openRoomObject(joinedRoom)
            } else {
                joinGroupNotice = "已提交加入申请，等待管理员审批"
            }
        }
    }

    // -- Account deletion / owner transfer (backend 1.6.0) --------------------
    fun openDeleteAccountDialog() {
        deleteAccountOpen = true
        deleteAccountPassword = ""
        deleteAccountConfirmText = ""
        deleteAccountError = null
        deleteAccountBusy = false
    }

    fun confirmDeleteAccount() {
        val s = session ?: return
        val server = activeStored ?: return
        val account = activeAccount ?: return
        if (deleteAccountPassword.isBlank() || deleteAccountConfirmText.trim() != "注销") {
            deleteAccountError = "请输入密码并输入“注销”确认"
            return
        }
        if (deleteAccountBusy) return
        deleteAccountBusy = true
        deleteAccountError = null
        val password = deleteAccountPassword
        scope.launch {
            val error = s.deleteAccount(password)
            deleteAccountBusy = false
            if (error != null) {
                if (error.code == "OWNER_MUST_TRANSFER" || error.httpStatus == 409 &&
                    error.message.contains("转让")
                ) {
                    deleteAccountOpen = false
                    toast("你是服务器 owner，请先在服务器设置里转让服主，再注销账号")
                    openServerSettings(activeServerId)
                } else {
                    deleteAccountError = error.userMessage()
                }
                return@launch
            }
            // Backend confirmed: clear all local traces for this account.
            runCatching {
                E2eeAccount.clearStoredIdentity(
                    e2eeSecrets,
                    E2eeAccount.namespace(server.baseUrl, account.id),
                )
            }
            runCatching {
                val cache = ChatCache(context.applicationContext, server.id, account.id)
                cache.clear()
                cache.close()
            }
            persist(store.removeAccount(server.id, account.id))
            store.setLastActiveServerId(null)
            deleteAccountOpen = false
            activeServerId = null
            activeAccountId = null
            nickname = ""
            userId = ""
            serverName = ""
            serverAddress = ""
            serverRegistration = ""
            serverRetentionDays = 0
            isOwner = false
            adminStats = null
            adminSettings = null
            posts = emptyList()
            devices = emptyList()
            avatarPath = null
            avatarId = null
            avatarUrl = null
            bio = ""
            backStack.clear()
            screen = Screen.Servers
            tab = 0
            toast("账号已注销，本机数据已清除")
        }
    }

    fun transferServerOwnerTo(nickname: String) {
        val s = session ?: return
        val target = nickname.trim()
        if (target.isEmpty()) {
            transferOwnerError = "请输入要转让的成员昵称"
            return
        }
        if (transferOwnerBusy) return
        transferOwnerBusy = true
        transferOwnerError = null
        scope.launch {
            val result = s.transferServerOwner(target)
            transferOwnerBusy = false
            val owner = result.first
            if (owner == null) {
                val reason = result.second?.userMessage() ?: "转让服主失败，请重试"
                transferOwnerError = reason
                // 0.1.x：转让入口从「服务器设置」搬到了「服务器管理」，那个对话框
                // 只负责选人，失败原因必须在这里 toast，否则用户只看到对话框关掉。
                toast(reason)
                return@launch
            }
            isOwner = false
            adminStats = null
            adminError = null
            toast("已把服主转让给 ${owner.ownerNickname}")
        }
    }

    // 设置 → 服务器管理 → 转让服主（按昵称或 ID 搜人的选择器）真正落地的地方。
    // 用 session 当 key：换服务器 / 重连后回调拿到的是最新的 session。
    LaunchedEffect(session) {
        ServerAdminCenter.onTransferOwner = { nickname -> transferServerOwnerTo(nickname) }
    }

    val copyServerLink: (String) -> Unit = { link ->
        clipboard.setText(AnnotatedString(link))
        toast("服务器链接已复制")
    }

    val personalLink: String = if (nickname.isNotBlank() && userId.isNotBlank() && serverAddress.isNotBlank()) {
        val encodedServer = java.net.URLEncoder.encode(serverAddress, "UTF-8")
        val encodedName = java.net.URLEncoder.encode(nickname, "UTF-8")
        val encodedId = java.net.URLEncoder.encode(userId, "UTF-8")
        "chatui://user?server=$encodedServer&name=$encodedName&id=$encodedId"
    } else {
        ""
    }

    // Live room list + WebSocket for the logged-in account. Keyed on [session]:
    // switching accounts or logging out cancels the socket and drops the state.
    //
    // Notifications: the session detects incoming messages and passes their
    // context; the pure [NotificationPlanner] applies the user's switches and
    // Android posts the notification (foreground + open room = silent).
    LaunchedEffect(session) {
        val s = session ?: run {
            ConnectionService.stop(context)
            return@LaunchedEffect
        }
        ChatNotificationManager.ensureChannels(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        // Default is NO persistent foreground service: only the periodic worker
        // runs unless the user enabled "实时后台" in Settings.
        BackgroundSync.syncRealtimeService(context, loggedIn = true)
        BackgroundSync.ensurePeriodicSync(context)
        BackgroundSync.requestIgnoreBatteryOptimizationsOnce(context)
        s.appForeground = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        s.onIncomingNotification = { message, room, isCurrent, foreground, muted, unreadCount ->
            val decision = NotificationPlanner.decide(
                settings = currentNotificationSettings(),
                roomId = room.id,
                roomName = room.name,
                roomKind = room.kind,
                senderName = message.displaySender,
                text = message.text,
                isImage = message.isImage,
                isCurrentRoom = isCurrent,
                appInForeground = foreground,
                muted = muted,
                unreadCount = unreadCount,
            )
            ChatNotificationManager.notifyMessage(context, decision, room.id, unreadCount)
        }
        launch {
            s.notices.collect { toast(it) }
        }
        launch {
            // Encryption failures are not toasts: they accumulate into the one
            // M3 dialog (see showE2eeProblem), so a single broken room cannot
            // flood the screen.
            s.e2eeProblems.collect { problem -> showE2eeProblem(problem) }
        }
        launch {
            val error = s.refreshRooms()
            if (error != null) {
                val stored = activeStored
                val account = activeAccount
                if (error.isUnauthorized && stored != null && account != null) {
                    handleSessionExpired(stored, account)
                } else {
                    toast(error.userMessage())
                }
            }
        }
        launch { loadPosts() }
        launch { s.refreshFriends() }
        // The socket itself is opened by its own effect below, so a network change
        // or a keep-alive watchdog tick can restart it without rebuilding the
        // session (cancelling that effect closes the old socket first).
        // 注册成功时先让用户看「记住你的 ID」，那张关掉后再弹保活引导：
        // 两个弹层同时堆上来，新用户会顺手把重要的一张划掉。
        if (rememberUid == null && GuidePrompts.evaluate(context, loggedIn = true).shouldShow) {
            guideOpen = true
        }
    }

    // 「记住你的 ID」关掉之后再补一次保活引导（上面那个 effect 只在会话变化时跑，
    // 记 ID 的弹窗关闭不会让它重跑）。
    LaunchedEffect(session, rememberUid) {
        if (session == null || rememberUid != null || guideOpen) return@LaunchedEffect
        if (GuidePrompts.evaluate(context, loggedIn = true).shouldShow) guideOpen = true
    }

    // Keep-alive socket: re-opened whenever the account changes, whenever the OS
    // reports a usable network again, and whenever ConnectionService's watchdog
    // ("1s → 2s → … → 60s") decides it is time to retry.
    val reconnectEpoch by ReconnectSignal.epoch.collectAsState()
    // 换账号 / 重新登录：上一轮的「已下线」结论作废（不然新登录的账号永远连不上）。
    // 只在**拿到新会话**时清；退出登录（session == null）时保留——那时下线弹窗
    // 正是要显示给用户看的那一个（token 已经失效，不可能再自动连回去）。
    // 顺带把弹窗「重新登录」的动作接上（只有这里知道该进哪一屏）。
    DisposableEffect(session) {
        if (session != null) OfflineHub.clear()
        OfflineHub.onRelogin = {
            OfflineHub.clear()
            authError = null
            if (screen != Screen.Auth) navigateTo(Screen.Auth)
        }
        onDispose { OfflineHub.onRelogin = null }
    }
    LaunchedEffect(session, reconnectEpoch) {
        val s = session ?: return@LaunchedEffect
        // 已经判定「本机已下线」：不再偷偷连回去，等用户在弹窗里点「重新连接」，
        // 或者网络恢复后由 ConnectionService 重连（那时 offline 已经清掉）。
        if (OfflineHub.offline) return@LaunchedEffect
        s.listen()
    }

    // Foreground/background gating for notifications.
    DisposableEffect(session, lifecycleOwner) {
        val s = session
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    if (s != null) {
                        s.appForeground = true
                        // 回到前台 = 可能刚从「WS 断着/进程在后台」回来：断线期间的
                        // member_joined / members 快照不会重放，成员列表和回执只能是
                        // 本地旧值。这里按新鲜度自动补一次（节流在 ChatSession 里），
                        // 用户不需要手动下拉；15s 内的重复调用会被挡掉。
                        if (AppVisibility.isForeground) scope.launch { s.onForeground() }
                    }
                }
                Lifecycle.Event.ON_STOP -> s?.appForeground = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Mirrors the socket state into two places: the thin bar at the top of the
    // app (offline / reconnecting) and the keep-alive watchdog's view of the
    // connection. **No system notification**: 连接/断线/重连一律只在界面里轻提示。
    LaunchedEffect(session?.wsConnected, OfflineHub.offline) {
        val s = session ?: run {
            LinkStatusStore.reset()
            return@LaunchedEffect
        }
        if (OfflineHub.offline) {
            // 状态机已经放弃重连：顶上那条「正在重连 N 秒」必须停，
            // 改由下线弹窗告诉用户「已经断开了，点这里重连」。
            LinkStatusStore.reset()
        } else if (s.wsConnected) {
            LinkStatusStore.onConnected()
        } else {
            LinkStatusStore.onDropped(hasNetwork = NetworkMonitor.isOnline(context))
        }
        if (BackgroundSync.isRealtimeEnabled(context)) {
            ConnectionService.updateConnected(s.wsConnected)
        }
    }

    // -- 服务器关停 / 紧急公告：应用级轮询 ------------------------------------
    // 用户反馈「紧急公告不及时」：以前只有「WS 连上（含重连）」时才拉一次
    // `/server/info`，而且弹窗宿主只在 HomeScreen 里。现在宿主挂在应用根
    // （ChatApp 里），这里再补一条前台轮询：服主刚发的公告最迟 15 秒内到达，
    // 不管用户当前在哪一屏。`/server/info` 支持内容哈希 ETag，命中 304 时
    // ServerLifecycleCenter 不重新解析、不重发状态。
    LaunchedEffect(session, activeServerId) {
        if (session == null) return@LaunchedEffect
        while (true) {
            if (AppVisibility.isForeground) ServerLifecycleCenter.refresh()
            delay(LIFECYCLE_POLL_MS)
        }
    }

    // -- 旁路实时帧（`data/RealtimeHub`）：宿主这一侧 ------------------------
    //
    // 和上面那条 15 秒轮询是互补而不是替代：WS 断线窗口里的帧不会重放，轮询仍是
    // 最终保障；连得上时这些帧让「关停/紧急公告/投票/精华/群文件/服务器设置」
    // 从「等下一轮」变成「立刻」。房间/成员层的那几条由 `ChatSession` 订阅同一条
    // 总线落地（名片、群主、邀请、私密聊天席位），这里只 `when` 自己那几条。
    LaunchedEffect(session, activeServerId) {
        RealtimeHub.signals.collect { signal -> applyRealtimeSignal(signal) }
    }

    // -- 全程兜底同步：不靠用户下拉/重进 -------------------------------------
    //
    // WS 是主通道，但它会断：断线窗口里的 `message` / `room_updated` /
    // `member_joined` / 禁言变更都不会重放，客户端手里就只剩旧状态（真机反馈的
    // 「必须手动刷新才更新」）。这里每 30 秒静默补一次**列表级**事实：
    //   - `/rooms`（带 ETag，304 时不解析、不覆盖内存）→ 会话列表的预览/未读/
    //     最后一条时间、房间名与权限、私密聊天状态；
    //   - 正在看的群/频道再补一次公告元数据（禁言状态 `muteAll` / 单人禁言
    //     到期时间只在这个接口里，RoomDto 上没有）。
    // 只在可见时跑，退到后台自动停；失败了也只留在日志里，不打扰用户。
    LaunchedEffect(session, activeServerId) {
        val s = session ?: return@LaunchedEffect
        while (true) {
            delay(BACKGROUND_SYNC_MS)
            if (!AppVisibility.isForeground) continue
            s.refreshRooms(force = false)
            if (s.activeRoom?.isManaged == true) announcement?.refreshRooms(silent = true)
        }
    }

    // -- 连接状态轻提示（用户明确要求：不要系统通知，最多一个小提示）---------
    // 规则：
    //  1. 只有「上一次是已连接 → 现在断开」才提示，冷启动 / 刚登录 / 切服务器时
    //     第一次拿到的状态一律不提示（`wasConnected` 初值 false）；
    //  2. 掉线提示 30 秒内不重复（重连循环抖动时不刷屏）；
    //  3. 重连成功提示一次「已重新连接」；
    //  4. 都是 Snackbar（约 3–4 秒自动消失），不打断操作。
    var linkWasConnected by remember(session) { mutableStateOf(false) }
    var lastLinkNoticeAtMillis by remember(session) { mutableStateOf(0L) }
    LaunchedEffect(session, session?.wsConnected) {
        if (session == null) {
            linkWasConnected = false
            return@LaunchedEffect
        }
        val connectedNow = session.wsConnected
        val wasConnected = linkWasConnected
        linkWasConnected = connectedNow
        if (!wasConnected) return@LaunchedEffect
        if (connectedNow) {
            snack("已重新连接")
            return@LaunchedEffect
        }
        val now = System.currentTimeMillis()
        if (now - lastLinkNoticeAtMillis < LINK_NOTICE_DEBOUNCE_MS) return@LaunchedEffect
        lastLinkNoticeAtMillis = now
        snack("连接已断开，正在重连…")
    }

    // The Settings switch writes RealtimeBackgroundPrefs; apply it immediately.
    LaunchedEffect(RealtimeBackgroundPrefs.enabled, session) {
        BackgroundSync.syncRealtimeService(context, loggedIn = session != null)
        BackgroundSync.ensurePeriodicSync(context)
    }

    // Persist the notification switches whenever they change.

    // Tapping a message notification opens that room (cold start included).
    val pendingRoom by MainActivity.pendingRoomId.collectAsState()
    LaunchedEffect(pendingRoom, session?.rooms) {
        val roomId = pendingRoom ?: return@LaunchedEffect
        val s = session ?: return@LaunchedEffect
        val room = s.rooms.firstOrNull { it.id == roomId } ?: return@LaunchedEffect
        MainActivity.pendingRoomId.value = null
        openRoomObject(room)
    }

    // Leaving the session (logout / account switch) stops the optional service.
    DisposableEffect(session) {
        onDispose { if (session == null) BackgroundSync.syncRealtimeService(context, loggedIn = false) }
    }

    val homeActions = HomeActions(
        onTab = { tab = it },
        onArchive = { row ->
            if (row.id !in archivedIds) {
                archivedIds.add(row.id)
                archiveStore.save(archivedIds)
            }
        },
        onOpenRow = ::openRow,
        onOpenArchive = { navigateTo(Screen.Archive) },
        onAddFriend = {
            addFriendBusy = false
            addFriendError = null
            addFriendNotice = null
            navigateTo(Screen.AddFriend)
        },
        onOpenFriendRequests = { openFriendRequests() },
        onOpenBlocklist = { navigateTo(Screen.Blacklist) },
        onOpenFriend = { friend ->
            if (friend.id.isNotBlank()) {
                selectedFriend = friend
                navigateTo(Screen.FriendProfile)
            }
        },
        onOpenInvite = {
            inviteServerId = activeServerId
            overlay = "invite"
        },
        onOpenDevices = {
            navigateTo(Screen.Devices)
            loadDevices()
        },
        onOpenServerSettings = { openServerSettings(activeServerId) },
        onOpenAbout = { navigateTo(Screen.About) },
        onLogout = { logout() },
        onDeleteAccount = { openDeleteAccountDialog() },
        onSwitchAccount = { accountChooserServerId = activeServerId },
        onBackToServers = {
            backStack.clear()
            screen = Screen.Servers
            tab = 0
        },
        onEditProfile = { navigateTo(Screen.EditProfile) },
        onOpenSettingsTab = { tab = 3 },
        onOpenAdmin = {
            navigateTo(Screen.Admin)
            fetchAdminStats()
        },
        onPublishPost = { openPostComposer() },
        onPickPhoto = { media.pickPhoto { result -> applyAvatar(result) } },
        onOpenSearch = { navigateTo(Screen.Search) },
        onOpenNotifications = { navigateTo(Screen.Notifications) },
        onOpenChatBackground = { navigateTo(Screen.ChatBackground) },
        onOpenThemeColors = { navigateTo(Screen.ThemeColors) },
        onOpenNightMode = { overlay = "nightMode" },
        onSwitchOtherAccount = { other ->
            val server = storedServers.firstOrNull { it.id == other.serverId }
            val account = server?.accounts?.firstOrNull { it.id == other.accountId }
            if (server != null && account != null) {
                openServer(server, account)
            } else {
                toast("这个账号已不存在")
            }
        },
        onScanQr = { startScan() },
        onCopyServerLink = copyServerLink,
        onOpenOtherAccounts = { navigateTo(Screen.OtherAccounts) },
        onArchivePost = { setPostArchived(it, true) },
        onRestorePost = { setPostArchived(it, false) },
        onDeletePost = { deletePost(it) },
        onRefreshPosts = { loadPosts() },
        onRefreshRooms = { refreshRoomsNow() },
        onExportLogs = {
            exportLogsLauncher.launch("Aegis-logs-${System.currentTimeMillis()}.txt")
        },
        // No connection toast: the home list shows an inline "未连接" banner and
        // clicking it refreshes rooms, which also nudges the WS retry loop.
        onRetryConnection = { refreshRoomsNow() },
        onNewChat = { openNewChatDialog(dm = false) },
        onCreateGroup = {
            createGroupOpen = true
            createGroupBusy = false
            createGroupError = null
        },
        onJoinGroup = { openJoinGroupDialog() },
        // The E2EE explanation now lives in 设置 → 隐私与安全 → 端到端加密
        // (SettingsTab), together with the room-key rotation entries that used
        // to sit in the chat overflow menu.
        onRotateRoomKey = { roomId ->
            scope.launch {
                val room = session?.rooms?.firstOrNull { it.id == roomId }
                if (room == null) {
                    toast("这个会话已不存在")
                    return@launch
                }
                val error = session?.rotateRoomKey(room)
                if (error == null) {
                    toast("已为「${room.name}」生成新的房间密钥，旧消息仍可解密")
                } else {
                    reportChatError(error, "轮换失败")
                }
            }
        },
        // 设置 → 服务器 → 公告发布人设置（只有服主看得到这一行）。
        onOpenAnnouncementSettings = { announcementPostersOpen = true },
        // 通讯录「群审核」：入口只负责跳页；同意/拒绝都在群审核页里做（审核制：同意才进群）。
        onOpenGroupReview = { navigateTo(Screen.GroupReview) },
        onRefreshRoomInvites = { refreshInvites() },
        onAcceptRoomInvite = { invite -> answerRoomInvite(invite, accept = true) },
        onRejectRoomInvite = { invite -> answerRoomInvite(invite, accept = false) },
        onApproveGroupJoinRequest = { invite -> answerGroupJoinRequest(invite, approve = true) },
        onRejectGroupJoinRequest = { invite -> answerGroupJoinRequest(invite, approve = false) },
    )

    // 设置页「备份与导出」入口的接线（ui/SettingsTab.kt 只负责点击）：
    // 导航回调 + 当前账号的备份依赖，退出登录/切账号时一起换掉。
    SideEffect {
        BackupHost.attach(
            opener = { navigateTo(Screen.Backup) },
            controller = backupController,
        )
    }

    // 公告发布人设置（服主）：管理员能不能在全服公告频道发言。
    if (announcementPostersOpen) {
        AnnouncementPostersDialog(
            adminPost = announcement?.adminPost == true,
            busy = false,
            error = announcement?.error,
            onSave = { adminPost ->
                scope.launch {
                    val error = announcement?.saveAnnouncementAdminPost(adminPost)
                    if (error == null) {
                        announcementPostersOpen = false
                        toast(
                            if (adminPost) "管理员现在也能发全服公告" else "只有服主能发全服公告",
                        )
                    } else {
                        toast(error)
                    }
                }
            },
            onDismiss = { announcementPostersOpen = false },
        )
    }

    // Real `GET /rooms` + cached last message; unread conversations first, then
    // newest conversation first (the UI renders this order as-is).
    val roomRows = session?.let { s ->
        val rows = s.rooms.map { room ->
            room.toHomeRow(
                unread = s.unread[room.id] ?: 0,
                preview = s.previews[room.id],
                myId = userId,
                muted = s.isMuted(room.id),
                online = room.kind == "dm" &&
                    room.members.any { it.id != userId && it.id in s.onlineUsers },
            )
        }
        // 全服公告是服务端下发的**系统会话**：必须无条件出现在会话列表里。
        // 列表还没回来 / 老服务器的 `/rooms` 没带上它时，也留一行占位（点了会
        // 重新拉一次列表），不允许因为「没好友、没群」把列表清空而一起消失。
        val shown = if (rows.none { it.announcement } && s.roomsLoadedOnce) {
            rows + announcementPlaceholderRow()
        } else {
            rows
        }
        ReadTracker.sortHomeRows(shown)
    } ?: emptyList()

    // 注册顺序分配的数字 ID（第一个注册的账号是 1）。房间成员对象里就带着 uid，
    // 所以正常情况下不用额外请求；一个房间都没有时再问一次 `GET /users/:nickname`。
    // 旧服务器没有这个字段 → 保持 null，界面把 ID 行整块隐藏。
    val uidFromRooms: Long? = if (userId.isBlank()) {
        null
    } else {
        session?.rooms.orEmpty()
            .asSequence()
            .flatMap { it.members.asSequence() }
            .firstOrNull { it.id == userId && it.uid != null }
            ?.uid
    }
    var myUid by remember(userId) { mutableStateOf<Long?>(null) }
    LaunchedEffect(userId, uidFromRooms, nickname) {
        if (userId.isBlank()) {
            myUid = null
            return@LaunchedEffect
        }
        if (uidFromRooms != null) {
            myUid = uidFromRooms
            return@LaunchedEffect
        }
        if (myUid != null) return@LaunchedEffect
        val api = accountApi ?: return@LaunchedEffect
        if (nickname.isBlank()) return@LaunchedEffect
        myUid = try {
            api.getUserProfile(nickname).uid
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.event("PROFILE", "own uid lookup failed: ${e.message}")
            null
        }
    }

    // 头像可能在别的设备上换过：本机没有服务端头像信息时拉一次
    // `GET /users/:nickname` 补上（本地文件只是离线兜底，别的账号看的是这个）。
    LaunchedEffect(userId, nickname) {
        if (userId.isBlank() || nickname.isBlank()) return@LaunchedEffect
        if (avatarId != null || avatarUrl != null) return@LaunchedEffect
        val api = accountApi ?: return@LaunchedEffect
        val server = activeStored ?: return@LaunchedEffect
        val account = activeAccount ?: return@LaunchedEffect
        val remote = try {
            api.getUserProfile(nickname)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.event("PROFILE", "own avatar lookup failed: ${e.message}")
            null
        } ?: return@LaunchedEffect
        val remoteId = remote.avatarId?.takeIf { it.isNotBlank() }
        val remoteUrl = remote.avatarUrl?.takeIf { it.isNotBlank() }
        if (remoteId == null && remoteUrl == null) return@LaunchedEffect
        avatarId = remoteId
        avatarUrl = remoteUrl
        profiles.setServerAvatar(server.id, account.id, remoteId, remoteUrl)
    }

    val homeState = HomeUiState(
        serverName = serverName,
        serverAddress = serverAddress,
        rows = roomRows,
        otherAccounts = otherAccounts,
        mutedIds = emptySet(),
        archivedIds = archivedIds.toSet(),
        friends = contacts,
        posts = posts,
        isOwner = isOwner,
        // Settings → 主题颜色 subtitle: the two real states, no dead accent name.
        themeLabel = if (monet) "跟随壁纸（Monet）" else "蓝色基线",
        nightModeLabel = nightMode.label,
        backgroundLabel = chatBackground.label,
        notifications = notificationPrefs,
        nickname = nickname,
        userId = userId,
        // 数字 ID 只在「我的」页资料卡显示；旧服务器为 null → 那一行不渲染。
        uid = myUid,
        bio = bio,
        avatarPath = avatarPath,
        postsLoading = postsLoading,
        postsError = postsError,
        retentionDays = serverRetentionDays,
        roomsLoading = session?.let { it.roomsLoading || !it.roomsLoadedOnce } ?: false,
        roomsError = session?.roomsError,
        e2eeStatus = session?.e2eeStatusLabel(keystoreBacked = e2eeSecrets.keystoreBacked) ?: "",
        e2eeEnabled = session?.encryptionEnabled == true,
        e2eeUnavailableReason = session?.encryptionUnavailableReason,
        e2eeKeystoreBacked = e2eeSecrets.keystoreBacked,
        // 设置 → 端到端加密 → 房间密钥: only rooms this device holds a key for,
        // and only the creator's own rooms are actually rotatable.
        e2eeRooms = session?.let { s ->
            s.rooms.map { room ->
                E2eeRoomKeyEntry(
                    roomId = room.id,
                    title = room.name.ifBlank { "未命名会话" },
                    hasKey = s.roomKeyPresent(room.id),
                    // compact 列表没有 members：先看服务端给的本人角色，再看成员首行
                    // （服务端成员顺序是「群主在前」），两条都保住旧行为。
                    canRotate = room.role == RoomMember.ROLE_CREATOR ||
                        room.members.firstOrNull()?.id == userId,
                )
            }
        }.orEmpty(),

        unreadTotal = session?.unread?.values?.sum() ?: 0,
        newFriendRequestCount = session?.pendingFriendRequestCount ?: 0,
        blockedCount = session?.blockedUsers?.size ?: 0,
        connected = session?.wsConnected ?: true,
        deletedFriendIds = contacts.filter { it.deleted }.map { it.id }.toSet(),
        deletedMemberIds = session?.rooms.orEmpty()
            .asSequence()
            .flatMap { it.members.asSequence() }
            .filter { it.deleted }
            .map { it.id }
            .toSet(),
        // 通讯录「群审核」的待处理条目（老服务器没有 `/rooms/invites` → 一直空，徽标不显示）。
        roomInvites = session?.roomInvites.orEmpty(),
        roomInvitesLoading = session?.roomInvitesLoading == true,
    )

    // -- Cold start: restore the last account straight into Home ---------------
    // Only when a local token still exists; otherwise the server list stays up
    // and tapping the account asks for the password (see LoginPolicy).
    var startupRestored by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (startupRestored) return@LaunchedEffect
        startupRestored = true
        if (storedServers.isEmpty()) return@LaunchedEffect
        val preferred = store.lastActiveServerId()
            ?.let { id -> storedServers.firstOrNull { it.id == id } }
        val server = preferred
            ?: storedServers.firstOrNull { it.isLoggedIn }
            ?: return@LaunchedEffect
        val account = LoginPolicy.restoreAccount(server, server.activeAccountId)
            ?: return@LaunchedEffect
        enterServerValidated(server, account)
    }

    // WS `server_owner_changed`: owner transfer applies without a restart.
    LaunchedEffect(session, session?.serverOwnerId, userId) {
        val s = session ?: return@LaunchedEffect
        if (s.serverOwnerId.isNotBlank()) {
            isOwner = s.serverOwnerId == userId
            if (!isOwner) {
                adminStats = null
                adminError = null
            }
        }
    }

    // Brand migration: the new package has its own data dir, so old ChatUI data
    // cannot be read. Explain once (never crash, never block the app).
    LaunchedEffect(Unit) {
        val prefs = context.getSharedPreferences("aegis_migration", android.content.Context.MODE_PRIVATE)
        if (prefs.getBoolean("shown", false)) return@LaunchedEffect
        prefs.edit().putBoolean("shown", true).apply()
        val oldPackage = "com.chatui" + ".demo"
        val oldInstalled = runCatching { context.packageManager.getPackageInfo(oldPackage, 0) }.isSuccess
        if (oldInstalled) {
            showInfo(
                "欢迎使用 Aegis",
                // 「端到端加密密钥」这个说法在加密 UI 关闭期间会把注意力引到
                // 用不了的功能上，改成「本机密钥」（意思一样，不提加密方式）。
                "Aegis 使用了全新的应用包名，旧版（ChatUI）的本地聊天记录、账号与本机密钥" +
                    "不会自动迁移。\n\n可以继续使用旧版查看或导出旧数据，也可以在 Aegis 中重新登录/" +
                    "注册账号；服务器上的账号、好友与消息不受影响。",
            )
        }
    }

    // -- Friend requests: poll every 10 s so the badge/list stay fresh ---------
    // A future backend WS event can replace/short-circuit this loop.
    LaunchedEffect(session) {
        val s = session ?: return@LaunchedEffect
        while (isActive) {
            delay(10_000)
            runCatching { s.refreshFriends() }
        }
    }

    // Live voice recording timer; auto-stops at the 60 s cap.
    LaunchedEffect(voiceRecordOpen) {
        while (voiceRecordOpen && voiceRecorder.isRecording) {
            voiceElapsed = voiceRecorder.elapsedMillis()
            if (voiceElapsed >= 60_000L) {
                confirmVoiceAction()
                break
            }
            delay(200)
        }
    }

    val callVisible = callController?.state?.isVisible == true
    val dialogsOpen = overlay != null || accountChooserServerId != null || leaveTargetId != null ||
        infoTitle != null || newChatOpen || postComposerOpen

    // Explicit back policy (user-reported bug): Home root goes to the server
    // list; only the server list root exits the app. Secondary screens pop one
    // level at a time. Pure function so the behaviour is unit-testable.
    val navigationBack: () -> Unit = {
        val action = NavigationPolicy.backAction(
            atServers = screen == Screen.Servers,
            backStackSize = backStack.size,
        )
        when (action) {
            BackAction.ExitApp -> (context as? android.app.Activity)?.finish()
            BackAction.ShowServers -> {
                backStack.clear()
                screen = Screen.Servers
                tab = 0
            }
            BackAction.PopBackStack -> navigateBack()
        }
    }

    BackHandler(
        enabled = overlay != null || accountChooserServerId != null || leaveTargetId != null ||
            infoTitle != null || newChatOpen || postComposerOpen,
    ) {
        when {
            infoTitle != null -> infoTitle = null
            postComposerOpen -> if (!postBusy) postComposerOpen = false
            newChatOpen -> if (!newChatBusy) newChatOpen = false
            overlay != null -> overlay = null
            accountChooserServerId != null -> accountChooserServerId = null
            else -> leaveTargetId = null
        }
    }
    // Button/gesture fallback (always here; predictive below takes precedence).
    BackHandler(enabled = !dialogsOpen && !callVisible) { navigationBack() }
    if (Build.VERSION.SDK_INT >= 34) {
        // Predictive gesture: slide to the server list from Home, never exit.
        // Disabled on the server-list root so the system handles the exit.
        PredictiveBackHandler(enabled = !dialogsOpen && !callVisible && screen != Screen.Servers) { progress ->
            try {
                progress.collect { backProgress = it.progress }
                if (backStack.isNotEmpty()) {
                    navigateBack()
                } else {
                    backStack.clear()
                    screen = Screen.Servers
                    tab = 0
                }
            } finally {
                backProgress = 0f
            }
        }
    }

    // A call is modal: back dismisses the end card, declines a ringing call, or
    // explains that the hang-up button must be used (avoids leaving a live mic).
    BackHandler(enabled = callVisible) {
        val controller = callController ?: return@BackHandler
        when {
            controller.state.isEnded -> controller.dismissEnded()
            controller.state.phase == CallPhase.Ringing -> controller.rejectIncoming()
            else -> toast("通话中，请使用挂断按钮")
        }
    }

    // -- 私密聊天：禁止截屏与录屏（task-29）-----------------------------------
    // 真值只有一处：Session 内共享的 SecretChatScreenState
    // （乐观值 > 服务端字段 screenProtected > 本机兜底 > e2ee 默认开）。
    val secretChatState = rememberSecretChatScreenState(activeServerId)
    val hostActivity = rememberHostActivity()
    val secureRoom = session?.activeRoom?.takeIf { it.isE2ee }
    // 只有正在看这个私密聊天（会话页或它的信息页）才挡；离开、切到普通聊天立刻清掉。
    val secureRoomVisible = secureRoom != null &&
        (screen == Screen.Chat || screen == Screen.SecretChatInfo)
    val screenProtected = secureRoomVisible && secretChatState.effective(secureRoom)
    var secretChatBusy by remember { mutableStateOf(false) }
    var secretChatError by remember { mutableStateOf<String?>(null) }
    // 进入 → 加 FLAG_SECURE；离开/关闭开关 → 清掉（旋转/深色切换不会重建 Activity，
    // 万一重建，这个 effect 会在新窗口上重新加上）。
    SecureWindowEffect(activity = hostActivity, enabled = screenProtected)
    // 开关关掉时（Android 14 起）监听截屏告诉对方；API < 34 没有回调，页面里如实写。
    ScreenCaptureWatcher(
        activity = hostActivity,
        enabled = secureRoomVisible && !screenProtected,
        onCaptured = {
            val room = secureRoom
            val live = session
            if (room != null && live != null) {
                val sent = live.sendCallFrame(
                    SecretChatPrivacy.captureFrame(room.id, System.currentTimeMillis()),
                )
                toast(if (sent) "已通知对方：你截取了屏幕" else "截屏提示没发出去（连接断开）")
            }
        },
    )
    // 点开关：先本地生效（离线也挡），再提交服务端；服务端回显一致就把权威值还给它，
    // 这样对方改开关时这边也能同步过来。
    fun setSecretChatScreenProtected(value: Boolean) {
        val live = session ?: return
        val room = live.activeRoom?.takeIf { it.isE2ee } ?: return
        secretChatState.choose(room, value)
        secretChatBusy = true
        secretChatError = null
        scope.launch {
            val echoed = runCatching {
                accountApi?.setScreenProtected(room.id, value)
            }.getOrElse { error ->
                // 旧后端没有这个端点（404/405）：本机照样按用户的选择挡，只提示一句，不刷屏。
                secretChatError = when {
                    error is ApiException && error.isUnsupportedEndpoint ->
                        "服务器还没有这个开关（本机仍按你的选择生效）"
                    error is ApiException -> "保存失败：${error.userMessage()}"
                    else -> "保存失败：${error.message ?: "未知错误"}"
                }
                null
            }
            // 服务端回显和本次选择一致 → 把权威值交还服务器（对方改了这边也能同步）。
            secretChatState.confirm(room.id, echoed?.screenProtected)
            secretChatBusy = false
        }
    }

    ChatUiTheme(darkTheme = dark, dynamicColor = monet) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            // ── 应用级弹窗宿主（与「当前在哪一屏 / 哪个 tab」无关）─────────────
            // 紧急公告 / 关停倒计时 / 下线提示都挂在这里：登录后整棵组合树都在，
            // 不依赖 HomeScreen 是否被组合。以前 ServerLifecycleHost() 只在
            // HomeScreen 里，用户在聊天页、设置页、通讯录里都收不到紧急公告
            // （用户反馈「只有在本机会话里才弹 / 在主页不弹 / 点进通讯录才突然弹」）。
            ServerLifecycleHost()
            OfflineDialogHost()
            // Provided by ChatUiTheme: false when the system turns animations off.
            val animationsEnabled = LocalAnimationsEnabled.current
            // ── 自适应外壳（task-37）────────────────────────────────────────────
            // 宽度类由 ui/Adaptive.kt 的 AdaptiveScope 用 BoxWithConstraints 手算，
            // 阈值 600 / 840 与桌面端同一份：
            //   Compact  (<600dp)   底部 NavigationBar + 单栏（原来的手机布局）
            //   Medium   (600–839)  左侧 MainNavigationRail 80dp + 单栏
            //   Expanded (≥840)     **永远**双栏：rail + 会话列表 320dp + 右侧
            //                       会话；没有选中会话时右侧是空状态占位
            // 形态只由「宽度 + screen + tab」推导，不另存一份布局状态，所以旋转、
            // 折叠展开、桌面端拉窗口时当前会话都还在（session.activeRoom 没动）。
            AdaptiveScope(Modifier.fillMaxSize()) { widthClass ->
                // 左栏导航**永远在**（用户反馈）：以前的规则是「只有主页 / 会话页才画
                // rail」，所以一点「服务器状态」「服务器管理」「群信息」这类二级页，
                // 左栏就整根消失、页面看起来是整屏跳走的。现在只要不是手机窄屏、
                // 也不是登录前的服务器列表 / 登录流程，宽屏就一直保留 rail；
                // 二级页画在 rail 右边的内容区里，不会越过导航栏。
                val loggedInShell = screen != Screen.Servers &&
                    screen != Screen.AddServer &&
                    screen != Screen.VerifyServer &&
                    screen != Screen.Auth
                val railVisible = widthClass != WidthClass.Compact && loggedInShell
                // 「会话面」= 聊天页，或主页的会话 tab。其余一级面（通讯录/我的/设置）
                // 保持单栏：那里没有会话列表可放，硬拆双栏只会两边都空。
                val chatSurface = screen == Screen.Chat ||
                    (screen == Screen.Home && tab == 0)
                // 从会话页派生出来的二级页（群信息 / 群文件 / 精华消息 / 私密聊天信息 /
                // 发起投票）：宽屏下也留在双栏里 —— 左边会话列表照旧可见，右边是那一页，
                // 返回直接回到同一个会话（用户反馈「点进去左边列表就消失了」）。
                // 这些页都必须有 activeRoom 才有意义，所以只用「有房间」来兜底。
                val chatDetailSurface = screen == Screen.GroupInfo ||
                    screen == Screen.RoomFiles ||
                    screen == Screen.Highlights ||
                    screen == Screen.SecretChatInfo ||
                    screen == Screen.PollCreate
                // Expanded 始终双栏（宽屏反馈：以前没有选中会话就退回手机单栏）。
                // Medium 按原规则单栏（平板竖屏 320dp 的列表栏会把聊天挤没了）。
                val twoPane = widthClass == WidthClass.Expanded &&
                    (chatSurface || chatDetailSurface)
                // 双栏右侧显示什么：会话面就是会话本体；会话派生出来的二级页就是那一屏。
                // （以前的写法是「双栏恒等于会话页」，二级页一进来就会被换成聊天页。）
                val paneTarget = if (screen == Screen.Home) Screen.Chat else screen
                // 双栏右侧显示什么：有选中会话就是会话本体，没有就是空状态占位。
                // 判定用 activeRoom 而不是 screen：这样「取消选中」时右侧整体消失，
                // 不会留下标题栏（用户反馈的中间态）。
                val paneHasRoom = session?.activeRoom != null
                // 空状态占位只在「会话面」上用；二级页在没房间时会自己 navigateBack。
                val paneEmpty = twoPane && !paneHasRoom &&
                    (screen == Screen.Home || screen == Screen.Chat)
                // 宽屏双栏里按返回键 = 取消选中（右侧回空状态），而不是离开会话列表：
                // 双栏本来就没有返回箭头（showBack=false），返回语义应该落在「收起会话」上。
                // 二级页（群信息等）不抢这个返回：那里的返回应该是「回聊天页」。
                // 注册在自适应外壳内部 → 比外层的「返回上一屏」优先级高。
                if (twoPane && paneHasRoom &&
                    (screen == Screen.Home || screen == Screen.Chat)
                ) {
                    BackHandler(enabled = !dialogsOpen && !callVisible) { closeChatSelection() }
                }
                // rail 是"顶层切换"：从会话页点一级入口等于回到那个 tab 的首页，
                // 不再往返回栈里压东西（和系统底部导航条的语义一致）。
                val selectPrimaryTab: (Int) -> Unit = { next ->
                    tab = next
                    // 注意：这里**不再**顺手 closeChatSelection()。宽屏双栏里会话列表
                    // 一直就在左边，点一级入口「聊天」并不需要把右边正在看的会话扔掉；
                    // 以前那一下正好是「右栏忽然空掉」的来源之一。取消选中只由返回键
                    // （双栏里注册的 BackHandler）显式触发。
                    if (screen != Screen.Home) {
                        backStack.clear()
                        screen = Screen.Home
                    }
                }
                Row(Modifier.fillMaxSize()) {
                    if (railVisible) {
                        MainNavigationRail(
                            selected = tab,
                            onSelect = selectPrimaryTab,
                            unreadTotal = maxOf(
                                homeState.unreadTotal,
                                totalUnreadOf(homeState.rows),
                            ),
                        )
                        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                    if (twoPane) {
                        // Expanded 双栏：左边会话列表（选中行 secondaryContainer），
                        // 右边会话本体；两个栏之间是 outlineVariant 分隔线。
                        ConversationListPane(
                            state = homeState,
                            actions = homeActions,
                            selectedRowId = session?.activeRoom?.id,
                            modifier = Modifier
                                .width(AdaptiveWidth.ListPaneWidth)
                                .fillMaxHeight(),
                        )
                        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                    Box(Modifier.weight(1f)) {
            if (paneEmpty) {
                // 宽屏 + 会话面上没选中会话：右栏就是这块占位，不再退回单栏布局。
                ConversationEmptyPane(
                    onNewChat = { openNewChatDialog(dm = false) },
                )
            } else {
            AnimatedContent(
                // 双栏右栏：会话面画会话，会话派生出来的二级页（群信息 / 群文件 /
                // 精华 / 私密聊天信息 / 投票）画它自己 —— 左边列表不动。
                targetState = if (twoPane) paneTarget else screen,
                transitionSpec = {
                    val forward = depth(targetState) >= depth(initialState)
                    if (twoPane || !animationsEnabled) {
                        // 双栏：右栏换的只是「同一个面板里的会话」，不是换页面。
                        // 这里必须**不叠内容**——以前用整屏滑动时新旧两份都铺满
                        // 右栏，用户看到的就是「两块内容重叠在一起」。系统关闭动画
                        // 时同样直接换屏，不做任何过渡。
                        androidx.compose.animation.EnterTransition.None togetherWith
                            androidx.compose.animation.ExitTransition.None
                    } else if (forward) {
                        // 前进：新页面从右侧 1/8 屏滑入 + 淡入；旧页面向左轻推。
                        (slideInHorizontally(tween(Motion.Page, easing = Motion.Standard)) { it / 8 } +
                            fadeIn(tween(Motion.Page, easing = Motion.Standard))) togetherWith
                            (slideOutHorizontally(tween(Motion.PageOut, easing = Motion.Accelerate)) { -it / 8 } +
                                fadeOut(tween(Motion.PageOut, easing = Motion.Accelerate)))
                    } else {
                        // 返回：方向相反。
                        (slideInHorizontally(tween(Motion.Page, easing = Motion.Standard)) { -it / 8 } +
                            fadeIn(tween(Motion.Page, easing = Motion.Standard))) togetherWith
                            (slideOutHorizontally(tween(Motion.PageOut, easing = Motion.Accelerate)) { it / 8 } +
                                fadeOut(tween(Motion.PageOut, easing = Motion.Accelerate)))
                    }
                },
                label = "screen",
                // 内容身份：单栏时就是「哪一屏」；双栏时右栏整块的身份是**会话 id**，
                // 换会话必须换一整个子树（否则旧会话的 remember 状态——滚动位置、
                // 长按选中的那条消息、附件面板——会被带到新会话里，看起来像内容叠在一起）。
                contentKey = { target ->
                    // 加屏幕名：双栏右侧从「会话」换成「群信息」时也必须是新的子树，
                    // 否则两者的 remember 状态会互相串（滚动位置、展开的面板）。
                    if (twoPane) {
                        "pane:${session?.activeRoom?.id.orEmpty()}:${target.name}"
                    } else {
                        target.name
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = 1f - 0.08f * backProgress
                        scaleY = 1f - 0.08f * backProgress
                        translationX = size.width * 0.12f * backProgress
                        alpha = 1f - 0.25f * backProgress
                    },
            ) { target ->
                when (target) {
                    Screen.Backup -> {
                        val controller = BackupHost.controller
                        if (controller == null) {
                            // 退出登录后旧的回退栈里可能还留着这一屏。
                            LaunchedEffect(Unit) { navigateBack() }
                        } else {
                            BackupScreen(
                                controller = controller,
                                onBack = { navigateBack() },
                            )
                        }
                    }

                    Screen.Servers -> ServersScreen(
                        servers = servers,
                        onAdd = {
                            addHost = ""
                            addError = null
                            addBusy = false
                            pendingBaseUrl = ""
                            pendingServerInfo = null
                            navigateTo(Screen.AddServer)
                        },
                        onOpen = { server ->
                            val stored = storedServers.firstOrNull { it.id == server.id }
                            if (stored == null) {
                                toast("服务器已不存在")
                            } else if (stored.accounts.size > 1) {
                                accountChooserServerId = stored.id
                            } else {
                                val account = stored.activeAccount
                                if (account != null) {
                                    openServer(stored, account)
                                } else {
                                    authServerName = displayName(stored)
                                    pendingBaseUrl = stored.baseUrl
                                    pendingServerInfo = null
                                    authNickname = ""
                                    authError = null
                                    navigateTo(Screen.Auth)
                                }
                            }
                        },
                        onSwitchAccount = { accountChooserServerId = it.id },
                        onLeaveServer = { leaveTargetId = it.id },
                        onInvite = { server ->
                            inviteServerId = server.id
                            overlay = "invite"
                        },
                        // 0.1.x：三点菜单不再进「服务器设置」（那属于设置页的「服务器
                        // 管理」），只留重命名 / 设为默认 / 退出这类列表操作。
                        onRename = { server, name ->
                            val renamed = store.rename(server.id, name)
                            persist(renamed)
                            toast("已重命名为「$name」")
                        },
                        onSetDefault = { server ->
                            store.setLastActiveServerId(server.id)
                            toast("下次启动会直接进「${server.name}」")
                        },
                        defaultServerId = store.lastActiveServerId(),
                        onAddOfficial = { addOfficialServer() },
                    )

                    Screen.AddServer -> AddServerScreen(
                        onBack = { navigateBack() },
                        onConnect = { connectToServer() },
                        onScan = { startScan() },
                        onOfficial = { addOfficialServer() },
                        host = addHost,
                        onHostChange = {
                            addHost = it
                            addError = null
                        },
                        busy = addBusy,
                        error = addError,
                    )

                    Screen.VerifyServer -> VerifyServerScreen(
                        onBack = { navigateBack() },
                        onTrust = {
                            authNickname = ""
                            authServerName = pendingServerInfo?.name ?: pendingBaseUrl
                            authError = null
                            navigateTo(Screen.Auth)
                        },
                        info = pendingServerInfo,
                        baseUrl = pendingBaseUrl,
                    )

                    Screen.Auth -> AuthScreen(
                        onBack = {
                            authError = null
                            navigateBack()
                        },
                        onDone = { navigateBack() },
                        savedNickname = authNickname,
                        serverName = authServerName,
                        busy = authBusy,
                        error = authError,
                        registration = serverRegistration,
                        onAuthenticate = ::authenticate,
                    )

                    Screen.Home -> CompositionLocalProvider(
                        // 「我的」页 / 资料编辑页从这里读服务端头像（本地文件只兜底）。
                        LocalOwnAvatar provides ServerAvatar(avatarId = avatarId, avatarUrl = avatarUrl),
                    ) {
                        HomeScreen(
                            tab = tab,
                            state = homeState,
                            actions = homeActions,
                            loadImage = imageLoader,
                            versionWarning = if (versionWarningDismissed) {
                                null
                            } else {
                                VersionCompat.warning(
                                    AppInfo.versionName,
                                    serverApiVersion,
                                    serverMinClientVersion,
                                )
                            },
                            onDismissVersionWarning = { versionWarningDismissed = true },
                        )
                    }

                    Screen.Chat -> {
                        val room = session?.activeRoom
                        val s = session
                        val dmPeer = if (room?.kind == "dm") {
                            room.members.firstOrNull { it.id != userId } ?: room.members.firstOrNull()
                        } else {
                            null
                        }
                        // -- 0.1.1：全服公告只读态 / 禁言倒计时 / @所有人 / 二级确认 --
                        val announcementRoom = room != null &&
                            isAnnouncementRoom(room.id, room.kind)
                        val roomMeta = announcement?.meta(room?.id)
                        val myRoomRole = s?.myRole(room) ?: RoomMember.ROLE_MEMBER
                        val canPostAnnouncement = !announcementRoom || AnnouncementPolicy.canPost(
                            serverCanPost = roomMeta?.canPost,
                            myId = userId,
                            creatorId = room?.creatorId.orEmpty(),
                            myRole = myRoomRole,
                            adminPost = announcement?.adminPost == true,
                            posters = roomMeta?.announcementPosters.orEmpty(),
                        )
                        val personalMuteUntil = roomMeta?.memberMuteUntil?.get(userId)
                        val muteActive = room != null && !announcementRoom &&
                            Mutes.myMuteUntil(
                                myId = userId,
                                myRole = myRoomRole,
                                personalUntilMillis = personalMuteUntil,
                                muteAll = roomMeta?.muteAll == true,
                                muteAllUntilMillis = roomMeta?.muteAllUntil,
                                nowMillis = System.currentTimeMillis(),
                            ) > 0L
                        val chatNow = rememberNowMillis(active = muteActive)
                        val myMuteUntil = if (room == null || announcementRoom) {
                            0L
                        } else {
                            Mutes.myMuteUntil(
                                myId = userId,
                                myRole = myRoomRole,
                                personalUntilMillis = personalMuteUntil,
                                muteAll = roomMeta?.muteAll == true,
                                muteAllUntilMillis = roomMeta?.muteAllUntil,
                                nowMillis = chatNow,
                            )
                        }
                        val muteCountdown = if (myMuteUntil > chatNow) {
                            Mutes.countdownText(myMuteUntil, chatNow)
                        } else {
                            null
                        }
                        val announcementScope = "${activeServerId.orEmpty()}:${userId.orEmpty()}"
                        var noticeFullOpen by remember(room?.id) { mutableStateOf(false) }
                        // 群公告板只存在于群/频道。**私聊（dm）没有公告板**：服务端
                        // `GET /rooms/:id/notice` 对 DM 直接 400（`assertNotDmRoom`），
                        // 以前每进一个私聊都打一条 400、还每 3 分钟再打一条，日志里
                        // 一片红。这里先从房间类型就挡住，控制器里再兜一层。
                        val noticeBoardRoom = room != null && room.kind != "dm"
                        // 打开房间时同步群公告板（自动上报已读）+ 公告/禁言元数据。
                        LaunchedEffect(room?.id, announcement, noticeBoardRoom) {
                            val id = room?.id
                            val controller = announcement
                            if (id != null && controller != null && noticeBoardRoom) {
                                controller.openRoom(
                                    id,
                                    markRead = !announcementRoom,
                                    isDm = room?.kind == "dm",
                                )
                                // `notice_updated` / `notice_read` 现在由 WS 实时推送
                                // （见 NoticeHub）：这里只留一条很慢的兜底回看，防止
                                // 某次推送在断线窗口里漏掉。20 秒，且只有群/频道才跑。
                                while (true) {
                                    delay(NOTICE_POLL_MS)
                                    controller.reloadNotice(id, markRead = false)
                                }
                            } else if (controller != null) {
                                // 私聊 / 全服公告频道没有公告板：不请求，并顺手把上一个群
                                // 留下的横幅清掉——不然「隔壁群的公告」会跟着出现在私聊顶部。
                                controller.dismissNoticeBanner()
                            }
                        }
                        // 离开聊天页（返回、进群信息、切 tab…）时立刻把草稿发出去，
                        // 不等 800ms 防抖；onDispose 不依赖本页的 scope。
                        DisposableEffect(room?.id) {
                            onDispose { s?.requestDraftFlush() }
                        }
                        // 0.1.5 草稿：进入会话时恢复（服务端优先、断网回落本机），
                        // 或另一台设备经 WS 推来新草稿。只在输入框为空、或用户
                        // 还没动过输入框时覆盖，绝不冲掉正在打的字。
                        val draftSnapshot = s?.draftSnapshot
                        LaunchedEffect(room?.id, draftSnapshot?.seq) {
                            val snapshot = draftSnapshot ?: return@LaunchedEffect
                            if (snapshot.roomId != room?.id) return@LaunchedEffect
                            if (input.isBlank() || !draftDirty) {
                                input = snapshot.text
                                draftDirty = false
                            }
                        }
                        // 真正的发送：普通消息与「确认后的全服公告」共用这一段，
                        // 避免两处各写一遍 E2EE 与失败处理。
                        val performSend: (String, String?) -> Unit = performSend@{ text, quotedId ->
                            // 服务器关停：不发送，文字留在输入框里（读历史照常）。
                            if (blockedByLifecycle()) return@performSend
                            input = ""
                            // 输入框已清空：草稿由 ChatSession.send() 一并清掉。
                            draftDirty = false
                            replyTo = null
                            scope.launch {
                                val error = s?.send(text, quotedId)
                                when (error?.code) {
                                    // A refused (unencryptable) send never reaches the
                                    // timeline: put the text back so it is not lost.
                                    "E2EE_UNAVAILABLE" -> {
                                        if (input.isBlank()) input = text
                                        if (replyTo == null && quotedId != null) {
                                            replyTo = s?.messages?.firstOrNull { it.id == quotedId }
                                        }
                                        reportChatError(error, "发送失败")
                                    }
                                    "TOO_MANY_MENTIONS" -> toast(TOO_MANY_MENTIONS_HINT)
                                    "MUTED", "READ_ONLY" -> {
                                        if (error != null) toast(announcementErrorMessage(error))
                                        if (input.isBlank()) input = text
                                        announcement?.refreshRooms()
                                    }
                                    else -> reportChatError(error, "发送失败")
                                }
                            }
                        }
                        // 0.1.10 群精华：已经在精华里的消息，长按菜单里显示「移出精华」。
                        // 0.1.13+：`highlight_added` 帧已带摘要/发送者，本地能直接插出整行；
                        // pending 仍然保留（老服务端的帧只有 messageId，或者本机列表还没
                        // 加载过时），它和 `roomHighlights` 一起构成「已在精华里」的判据。
                        val highlightedIds =
                            roomHighlights.map { it.messageId }.toSet() + pendingHighlightIds
                        // 用显式类型的局部量而不是在条件分支里写 lambda 字面量：
                        // 类型写死在这里，handlers 不依赖从形参反推。
                        var openPollCreate: (() -> Unit)? = null
                        if (room != null && room.isManaged && !announcementRoom) {
                            openPollCreate = { navigateTo(Screen.PollCreate) }
                        }
                        // 0.1.14 群投票：投票不再是聊天页顶部的一条固定区域，改成并进
                        // 消息列表（`ChatScreen` 内部按 createdAt 插进时间线，跟着消息一起
                        // 滚，见 `mergeChatTimeline`）。数据仍旧是 ChatApp 作用域的
                        // `roomPolls`（进群拉一次 + 20 秒兜底重拉），这里只决定「这个房间
                        // 显不显示投票」：群/频道显示，私聊和全服公告频道不显示。
                        val showPolls = room != null && room.isManaged && !announcementRoom
                        // 走动的「现在」：投票到期 / 倒计时要在页面上自己动，不能等重进。
                        // 没有投票（或都结束了）时停表，省掉每 15 秒一次的重组。
                        val pollsNow = rememberNowMillis(
                            active = showPolls && roomPolls.any { !it.closed },
                        )
                        var highlightToggle: ((Message) -> Unit)? = null
                        if (room != null && room.isManaged &&
                            room.roleOf(userId) != RoomMember.ROLE_MEMBER
                        ) {
                            val roomId = room.id
                            highlightToggle = { message ->
                                setHighlight(roomId, message.id, add = message.id !in highlightedIds)
                            }
                        }
                        ChatScreen(
                            // Expanded 双栏：左边就是会话列表，顶栏不显示返回箭头。
                            showBack = !twoPane,
                            // 0.1.10 群投票：「+」面板里的「投票」格，只在群/频道里出现
                            // （全服公告频道不给入口）；私聊为 null，面板里没有这一格。
                            onOpenPollCreate = openPollCreate,
                            // 0.1.14 群投票：卡片并进消息列表（跟着消息一起滚）。
                            // 这里只是把宿主已有的那份状态原样交过去，投票仍由 ChatApp
                            // 作用域负责拉取 / 乐观更新 / 失败重试，界面不再自己拉。
                            polls = if (showPolls) roomPolls else emptyList(),
                            pollsNowMillis = pollsNow,
                            canVotePolls = room != null &&
                                s?.canSendIn(room) != false && muteCountdown == null,
                            canClosePolls = myRoomRole != RoomMember.ROLE_MEMBER,
                            pollsBusy = pollBusy,
                            votingPollIds = votingPollIds,
                            // 「这一间还没成功拉到过」= 加载中；失败时不显示加载态
                            // （列表第一行改成「加载失败 + 重试」，已有卡片不清空）。
                            //
                            // 这两个都要再乘 `showPolls`：私聊/公告频道不拉投票，
                            // `pollLoadedFor` 永远不等于它的 roomId，不 gate 的话会在
                            // 私聊里凭空显示一行「正在加载群投票…」，也会把上一间群的
                            // 失败原因带过来。
                            pollsLoading = showPolls && pollError == null && room != null &&
                                pollLoadedFor != room.id,
                            pollsError = if (showPolls) pollError else null,
                            onRetryPolls = {
                                val id = room?.id
                                if (id != null) reloadPolls(id)
                            },
                            onCreatePoll = openPollCreate,
                            onVotePoll = { pollId, ids ->
                                val id = room?.id
                                if (id != null) voteRoomPoll(id, pollId, ids)
                            },
                            onClosePoll = { pollId ->
                                val id = room?.id
                                if (id != null) closeRoomPoll(id, pollId)
                            },
                            // 0.1.10 群精华：群主/管理员的长按菜单里才有这一行。
                            onToggleHighlight = highlightToggle,
                            highlightedMessageIds = highlightedIds,
                            // 0.1.13 名片：点卡片 → 资料页；「打招呼」→ 和这个人开聊。
                            // `contacts` 已经把「真好友」和「同服务器成员」并在一起，是这张
                            // 表里最全的一份人；找不到（转发来的陌生人名片）才落到加好友页。
                            onOpenUserProfile = { targetUserId ->
                                val hit = contacts.firstOrNull { it.id == targetUserId }
                                if (hit != null) {
                                    selectedFriend = hit
                                    navigateTo(Screen.FriendProfile)
                                } else {
                                    navigateTo(Screen.AddFriend)
                                }
                            },
                            // 0.1.13 名片：发出去进同一套 outbox（断网/杀进程不丢）。
                            // 私密聊天会被 `sendCard` 拒（E2EE_UNSUPPORTED），照常弹错误。
                            onSendCard = { contact ->
                                scope.launch {
                                    val error = session?.sendCard(
                                        targetUserId = contact.id,
                                        nickname = contact.nickname,
                                        uid = contact.uid,
                                        avatarId = contact.avatarId,
                                        avatarUrl = contact.avatarUrl,
                                    )
                                    if (error != null) toast(error.userMessage())
                                }
                            },
                            myUserId = userId,
                            // 标题兜底统一走 `chatHeaderTitle`：房间名 → 私聊对方昵称 →
                            // 类型名（私聊/群聊/频道）。名字还没下发时不再出现空标题或
                            // id 首字符（「u」/「优」那种怪字符）。
                            title = room?.let { r -> chatHeaderTitle(r, userId) } ?: chatTitle,
                            isChannel = room?.kind != "dm" && !announcementRoom,
                            // 私聊：顶栏只写对方昵称，不写「2 位成员」这类人数说明。
                            isDirect = room?.kind == "dm",
                            // 全服公告：非发布者输入栏整块换成一行置灰文字，
                            // 并说明原因（不在发布人名单 / 服主关了开关 / 被禁言）。
                            announcementReadOnly = announcementRoom && !canPostAnnouncement,
                            announcementReadOnlyReason = if (announcementRoom && !canPostAnnouncement) {
                                AnnouncementPolicy.readOnlyReason(
                                    serverCanPost = roomMeta?.canPost,
                                    myId = userId,
                                    creatorId = room?.creatorId.orEmpty(),
                                    myRole = myRoomRole,
                                    adminPost = announcement?.adminPost == true,
                                    posters = roomMeta?.announcementPosters.orEmpty(),
                                    mutedUntilMillis = personalMuteUntil ?: 0L,
                                    nowMillis = System.currentTimeMillis(),
                                )
                            } else {
                                null
                            },
                            // 全服公告频道不支持回复：口径统一在「房间是不是公告频道」，
                            // 菜单里的「回复」和输入栏上方的引用条一起消失。
                            canReply = !announcementRoom,
                            // 被禁言（全员或个人）：输入栏换成到期倒计时。
                            muteCountdown = muteCountdown,
                            // @所有人：creator/admin 或有 pinMessages 的成员。
                            canMentionAll = room != null && !announcementRoom &&
                                MentionAll.allowed(myRoomRole, s?.canPinIn(room) == true),
                            // 有 deleteMessages 权限：别人的消息也能删、自己的不限 2 分钟。
                            canDeleteAnyMessage = s?.canDeleteMessagesIn(room) == true,
                            // 房间顶部：公告说明卡 + `notice_updated` 横幅（都只有一条）。
                            topBanner = {
                                // 0.1.10：进群时各拉一次投票与精华消息（两者都是独立资源，
                                // 不进消息流；换房间靠 key 重新拉）。
                                //
                                // 服务端其实会广播 `poll_created` / `poll_updated` /
                                // `poll_closed`，但 `ServerEvent` 是 shared 的 sealed
                                // interface（桌面端有穷尽 when），这一轮不动它；改成
                                // 「聊天页开着就每 20 秒自动重拉一次」——票数和开关状态
                                // 不再是「退出重进才更新」。effect 随组合销毁，离开就停。
                                LaunchedEffect(room?.id) {
                                    val id = room?.id ?: return@LaunchedEffect
                                    if (room?.isManaged != true) return@LaunchedEffect
                                    reloadPolls(id)
                                    reloadHighlights(id)
                                    while (true) {
                                        delay(CHAT_EXTRAS_POLL_MS)
                                        reloadPolls(id)
                                    }
                                }
                                Column {
                                    if (announcementRoom) AnnouncementInfoCard()
                                    val banner = announcement?.noticeBanner
                                    if (banner != null) {
                                        NoticeBanner(
                                            notice = banner,
                                            onClick = { noticeFullOpen = true },
                                            onDismiss = { announcement?.dismissNoticeBanner() },
                                        )
                                    }
                                    // 群投票（0.1.14）：**不在这里**画了。
                                    // 以前这里放一整段 `ChatPollsSection`，等于把投票钉在聊天页
                                    // 最上方（不随消息滚动、还占掉一条高度）。现在卡片由
                                    // `ChatScreen(polls = …)` 按 createdAt 插进消息列表，
                                    // 和普通消息一起滚；这里只剩公告那两块。
                                }
                            },
                            typing = false,
                            // 人数走 memberCount（compact 列表没有 members，直接数会变 0）。
                            memberCount = room?.memberCountOrSize() ?: 0,
                            onlineCount = 0,
                            messages = s?.messages ?: emptyList(),
                            input = input,
                            background = chatBackgroundColor,
                            backgroundImagePath = chatBackgroundImage,
                            backgroundScopeKey = chatBackgroundScope,
                            // Per-friend local switches shown on the chat page.
                            privateChat = dmPeer?.let { FriendLocalPrefs.privateChat(it.nickname) } == true,
                            autoDelete = dmPeer?.let { FriendLocalPrefs.autoDelete(it.nickname) }
                                ?: FriendLocalPrefs.AUTO_DELETE_OFF,
                            roomId = room?.id ?: "",
                            replyTo = replyTo,
                            forwardRooms = roomRows,
                            muted = room?.id?.let { s?.isMuted(it) } ?: false,
                            onToggleMute = {
                                val id = room?.id
                                if (id != null && s != null) {
                                    val nowMuted = s.toggleMute(id)
                                    toast(
                                        if (nowMuted) {
                                            "免打扰已开启：这个会话收到消息不再提醒（未读照常计数）"
                                        } else {
                                            "免打扰已关闭"
                                        },
                                    )
                                }
                            },
                            // Member management comes from the real task-15 member API.
                            onInviteMember = if (room != null && room.kind != "dm") {
                                invite@{ nickname -> inviteMember(nickname) }
                            } else {
                                null
                            },
                            // Group/channel management page (roles, permissions,
                            // invite links, approvals). 私密聊天没有群管理，只给「私密聊天信息」。
                            onOpenGroupInfo = if (room != null && room.isManaged) {
                                { openGroupInfo() }
                            } else {
                                null
                            },
                            // 私密聊天信息：端到端加密那一行 + 隐私（禁止截屏/录屏）开关。
                            onOpenSecretChatInfo = if (room != null && room.isE2ee) {
                                { navigateTo(Screen.SecretChatInfo) }
                            } else {
                                null
                            },
                            // 私密聊天（e2ee）：聊天页按它隐藏转发等能力，不信 SecretChatHub 的兜底。
                            secretChat = room?.isE2ee == true,
                            // Channel where ordinary members may only read.
                            readOnly = room != null && room.isManaged && s?.canSendIn(room) == false,
                            // 1:1 calls: only in DMs and while no other call is live.
                            onVoiceCall = if (dmPeer != null) {
                                { startCall(dmPeer.id, dmPeer.nickname, CallMedia.Audio) }
                            } else {
                                null
                            },
                            onVideoCall = if (dmPeer != null) {
                                { startCall(dmPeer.id, dmPeer.nickname, CallMedia.Video) }
                            } else {
                                null
                            },
                            // Voice messages target the open room (E2EE, kind=voice).
                            onRecordVoice = if (session != null && room != null &&
                                s?.canSendIn(room) != false
                            ) {
                                { requestVoiceRecording() }
                            } else {
                                null
                            },
                            callBusy = callController?.state?.isOngoing == true,
                            // Message actions follow the same role/permission model.
                            canPinMessages = if (room != null) s?.canPinIn(room) ?: true else true,
                            inviteBusy = inviteMemberBusy,
                            inviteError = inviteMemberError,
                            inviteCandidates = s?.friends.orEmpty().map { it.nickname },
                            inviteSuccessVersion = inviteSuccessVersion,
                            members = room?.members.orEmpty(),
                            onRemoveMember = if (room != null && s?.isRoomAdmin(room) == true) {
                                remove@{ member -> removeMember(member) }
                            } else {
                                null
                            },
                            memberActionBusy = inviteMemberBusy,
                            memberActionError = inviteMemberError,
                            historyLoading = s?.historyLoading ?: false,
                            historyError = s?.historyError,
                            canLoadMoreHistory = s?.canLoadMoreHistory ?: false,
                            onLoadMoreHistory = loadMore@{
                                if (s == null) return@loadMore
                                val active = s.activeRoom
                                scope.launch {
                                    // 「重试」和「继续加载」共用这一个入口：
                                    // 失败提示下面那个按钮点下去必须真的重来一次，
                                    // 不能因为 `historyError` 还在、或被去重逻辑挡住
                                    // 就变成「点了没反应」。
                                    val error = when {
                                        s.historyError != null -> s.retrySelectedRoom()
                                        active != null && s.messages.isEmpty() -> s.retrySelectedRoom()
                                        else -> s.loadMoreHistory()
                                    }
                                    if (error != null) toast("加载消息失败：${error.userMessage()}")
                                }
                            },
                            onReachedBottom = {
                                if (s != null) {
                                    scope.launch { s.reportRead() }
                                }
                            },
                            onRetryMessage = { id ->
                                scope.launch {
                                    reportChatError(s?.retry(id), "重试失败")
                                }
                            },
                            onInput = { text ->
                                input = text
                                // 用户改过输入框：另一台设备的草稿不再覆盖它。
                                draftDirty = text.isNotEmpty()
                                // 0.1.5 草稿：本机先落盘，800ms 防抖后推服务端。
                                s?.stageDraft(text)
                            },
                            onSend = send@{
                                val text = input.trim()
                                if (text.isEmpty() || s == null) return@send
                                // 服主发全服公告：先二次确认（「不再提醒」按
                                // server+account 存在本机），确认后走同一条发送路径。
                                if (announcementRoom &&
                                    !AnnouncementPrefs.skipPostConfirm(context, announcementScope)
                                ) {
                                    announcementConfirmSkip = false
                                    announcementConfirmText = text
                                    return@send
                                }
                                performSend(text, replyTo?.id)
                            },
                            onPickGallery = { media.pickPhoto { result -> handleChatImage(result) } },
                            onTakePhoto = { media.takePhoto { result -> handleChatImage(result) } },
                            onPickFile = { media.pickFile { result -> handleChatFile(result) } },
                            loadImage = imageLoader,
                            // E2EE 图片走的是宿主注入的这条闭包（不是 `imageLoader`），
                            // 所以省流量门要在这里再包一层：不允许自动下载时返回 null，
                            // `EncryptedAttachmentImage` 画「点击下载」占位，点一下
                            // （`DataSaver.requestMedia`）再重试才会真的下载解密。
                            loadMessageImage = s?.let { chat ->
                                { message: Message ->
                                    val attachmentId = message.attachmentId
                                    if (attachmentId != null &&
                                        !DataSaver.shouldLoadMedia(context, attachmentId)
                                    ) {
                                        null
                                    } else {
                                        chat.loadAttachmentImage(message)
                                    }
                                }
                            },
                            uploadProgress = s?.uploadProgress.orEmpty(),
                            onOpenFile = { message -> openAttachmentMessage(message) },
                            encryptedRoom = s?.roomEncryption == RoomEncryption.Active,
                            onRotateRoomKey = if (
                                s?.activeRoom?.members?.firstOrNull()?.id == userId
                            ) {
                                rotate@{
                                    scope.launch {
                                        val error = s?.rotateRoomKey()
                                        toast(
                                            if (error == null) {
                                                "已生成新的房间密钥（新 epoch），旧消息仍可解密"
                                            } else {
                                                error.userMessage()
                                            },
                                        )
                                    }
                                }
                            } else {
                                null
                            },
                            onBack = {
                                replyTo = null
                                draftDirty = false
                                // 离开聊天页立即把草稿写完，不等 800ms 防抖。
                                scope.launch { s?.flushDraft() }
                                navigateBack()
                            },
                            // 群聊右上角：原来弹的是「邀请别人加入服务器」（给服务器拉人，
                            // 用户明确说不要），现在只邀请进**当前这个群**。
                            onInvite = {
                                val current = s?.activeRoom
                                // 群聊 / 频道 → 邀请进这个群；私聊和全服公告频道没有「拉人」这件事，
                                // 保留原来的服务器邀请入口。
                                val canInviteToRoom = current != null &&
                                    current.kind != "dm" &&
                                    !isAnnouncementRoom(current.id, current.kind)
                                if (canInviteToRoom) {
                                    groupInviteError = null
                                    overlay = "groupInvite"
                                } else {
                                    inviteServerId = activeServerId
                                    overlay = "invite"
                                }
                            },
                            onDeleteMessage = { id, forEveryone ->
                                scope.launch {
                                    val error = s?.deleteMessage(id, forEveryone)
                                    if (error != null) {
                                        // 超过 2 分钟撤回会被服务端以 TOO_LATE 拒绝。
                                        toast(
                                            if (error.code == "TOO_LATE") {
                                                Recall.TOO_LATE_HINT
                                            } else {
                                                error.userMessage()
                                            },
                                        )
                                    } else {
                                        toast(if (forEveryone) "已撤回" else "已删除（仅为你）")
                                    }
                                }
                            },
                            onEditMessage = { id, text ->
                                scope.launch {
                                    val error = s?.editMessage(id, text)
                                    toast(if (error == null) "已编辑" else error.userMessage())
                                }
                            },
                            onPinMessage = { id, pinned ->
                                scope.launch {
                                    val error = s?.setPinned(id, pinned)
                                    if (error != null) {
                                        toast(error.userMessage())
                                    } else {
                                        toast(if (pinned) "已置顶" else "已取消置顶")
                                    }
                                }
                            },
                            onReplyMessage = { replyTo = it },
                            onCancelReply = { replyTo = null },
                            onForwardMessage = { message, row ->
                                scope.launch {
                                    val error = s?.forwardMessage(message.id, row.id)
                                    toast(
                                        if (error == null) {
                                            "已转发到「${row.title}」"
                                        } else {
                                            error.userMessage()
                                        },
                                    )
                                }
                            },
                        )

                        // 服主发全服公告的二次确认（「不再提醒」写进本机开关）。
                        announcementConfirmText?.let { pending ->
                            AnnouncementPostConfirmDialog(
                                dontRemindAgain = announcementConfirmSkip,
                                busy = false,
                                onDontRemindChange = { skip ->
                                    announcementConfirmSkip = skip
                                    AnnouncementPrefs.setSkipPostConfirm(
                                        context,
                                        announcementScope,
                                        skip,
                                    )
                                },
                                onConfirm = {
                                    announcementConfirmText = null
                                    performSend(pending, null)
                                },
                                onDismiss = { announcementConfirmText = null },
                            )
                        }

                        // 点开群公告横幅 → 看全文。
                        if (noticeFullOpen) {
                            val banner = announcement?.noticeBanner ?: announcement?.notice
                            if (banner != null) {
                                NoticeFullDialog(
                                    notice = banner,
                                    onOpenRoomInfo = {
                                        noticeFullOpen = false
                                        announcement?.acknowledgeNoticeBanner()
                                        openGroupInfo()
                                    },
                                    onDismiss = {
                                        noticeFullOpen = false
                                        announcement?.acknowledgeNoticeBanner()
                                    },
                                )
                            } else {
                                noticeFullOpen = false
                            }
                        }
                    }

                    Screen.Blacklist -> BlocklistScreen(
                        blocked = session?.blockedUsers.orEmpty(),
                        busy = friendListBusy,
                        error = friendListError,
                        onUnblock = { user -> unblockFriendByNickname(user.nickname) },
                        onBack = { navigateBack() },
                    )

                    Screen.SecretChatInfo -> {
                        // 私密聊天信息页：端到端加密说明 + 隐私（禁止截屏/录屏）。
                        // 普通聊天到不了这里：入口只对 e2ee 房间显示。
                        val room = session?.activeRoom
                        if (room == null) {
                            LaunchedEffect(Unit) { navigateBack() }
                        } else {
                            SecretChatInfoScreen(
                                roomName = room.name,
                                screenProtected = screenProtected,
                                busy = secretChatBusy,
                                error = secretChatError,
                                onBack = { navigateBack() },
                                onToggle = { value -> setSecretChatScreenProtected(value) },
                                // 「密钥」区块：要读 KeyHealthHub（握着 ChatSession），
                                // 所以由宿主注入，shared 的页面只留槽位。
                                keyHealthSection = { SecretKeyAutoResendRow() },
                            )
                        }
                    }

                    Screen.GroupInfo -> {
                        val s = session
                        val room = s?.activeRoom
                        if (s == null || room == null) {
                            LaunchedEffect(Unit) { navigateBack() }
                        } else {
                            val link = s.activeInviteLink
                            val inviteUrl = link?.let { current ->
                                val url = current.url
                                if (url.startsWith("http://", true) || url.startsWith("https://", true)) {
                                    url
                                } else {
                                    serverAddress.trimEnd('/') + url
                                }
                            }
                            // 0.1.10 群名片：服务端只在 GET /members 里回 cardName，
                            // 保存成功后先用本机覆盖值（ChatApp 作用域）显示，
                            // 下次进群/刷新自然以服务端为准。
                            GroupInfoScreen(
                                room = room,
                                myId = s.myId,
                                joinRequests = s.joinRequests,
                                inviteLink = link,
                                inviteUrl = inviteUrl,
                                friendCandidates = s.friends.map { it.nickname },
                                busy = s.groupBusy || inviteMemberBusy || s.joinRequestsLoading,
                                error = s.groupError ?: inviteMemberError,
                                onBack = { navigateBack() },
                                onSaveInfo = { name, description ->
                                    scope.launch {
                                        val error = s.updateRoomInfo(name = name, description = description)
                                        toast(if (error == null) "群信息已保存" else error.userMessage())
                                    }
                                },
                                onUpdatePermissions = { permissions: RoomPermissions ->
                                    scope.launch {
                                        val error = s.updatePermissions(permissions)
                                        toast(if (error == null) "成员权限已更新" else error.userMessage())
                                    }
                                },
                                onSetJoinApproval = { required ->
                                    scope.launch {
                                        val error = s.setJoinApproval(required)
                                        toast(
                                            if (error == null) {
                                                if (required) "已开启加入审批" else "已关闭加入审批"
                                            } else {
                                                error.userMessage()
                                            },
                                        )
                                    }
                                },
                                onPromote = { member ->
                                    scope.launch {
                                        val error = s.promoteMember(member.id)
                                        toast(if (error == null) "已把 ${member.nickname} 设为管理员" else error.userMessage())
                                    }
                                },
                                onDemote = { member ->
                                    scope.launch {
                                        val error = s.demoteMember(member.id)
                                        toast(if (error == null) "已取消 ${member.nickname} 的管理员" else error.userMessage())
                                    }
                                },
                                onRemoveMember = { member ->
                                    scope.launch {
                                        val error = s.removeMember(member.id)
                                        toast(if (error == null) "已移除 ${member.nickname}" else error.userMessage())
                                    }
                                },
                                onAddMember = { nickname -> inviteMember(nickname) },
                                onGenerateInviteLink = { reset ->
                                    scope.launch {
                                        val error = s.createInviteLink(reset)
                                        toast(
                                            if (error == null) {
                                                if (reset) "邀请链接已重置" else "邀请链接已生成"
                                            } else {
                                                error.userMessage()
                                            },
                                        )
                                    }
                                },
                                onRefreshJoinRequests = { scope.launch { s.loadJoinRequests() } },
                                // 成员列表自动刷新（WS 帧 + 这一页开着时的 20s 兜底轮询）：
                                // 新成员被拉进来后最多 20 秒就出现在列表里，不用手动刷新。
                                onRefreshMembers = {
                                    scope.launch {
                                        if (s.membersAreStale(room.id, maxAgeMillis = 6_000L)) {
                                            s.refreshMembers(room.id)
                                        }
                                    }
                                },
                                onApproveRequest = { request ->
                                    scope.launch {
                                        val error = s.approveJoinRequest(request.id)
                                        toast(if (error == null) "已通过 ${request.nickname} 的申请" else error.userMessage())
                                    }
                                },
                                onRejectRequest = { request ->
                                    scope.launch {
                                        val error = s.rejectJoinRequest(request.id)
                                        toast(if (error == null) "已拒绝 ${request.nickname} 的申请" else error.userMessage())
                                    }
                                },
                                onLeave = {
                                    scope.launch {
                                        val error = s.leaveRoom(room.id)
                                        if (error == null) {
                                            toast("已退出${if (room.isChannel) "频道" else "群聊"}")
                                            goHome()
                                        } else {
                                            toast(error.userMessage())
                                        }
                                    }
                                },
                                onDelete = {
                                    scope.launch {
                                        val error = s.deleteActiveRoom()
                                        if (error == null) {
                                            toast("已删除${if (room.isChannel) "频道" else "群聊"}")
                                            goHome()
                                        } else {
                                            toast(error.userMessage())
                                        }
                                    }
                                },
                                // -- 0.1.10：群文件 / 精华消息 / 群名片 -------------------
                                onOpenFiles = { navigateTo(Screen.RoomFiles) },
                                onOpenHighlights = { navigateTo(Screen.Highlights) },
                                myCardName = myCardNameOverride
                                    ?: room.member(userId)?.cardName.orEmpty(),
                                onSaveCardName = { name -> saveMyGroupCardName(room.id, name) },
                                // -- 0.1.1：群公告板 / 禁言 / 群主转让 -----------------
                                notice = if (announcement?.noticeRoomId == room.id) {
                                    announcement.notice
                                } else {
                                    null
                                },
                                noticeBusy = announcement?.noticeBusy == true,
                                onSaveNotice = { text ->
                                    scope.launch {
                                        val error = announcement?.saveNotice(room.id, text)
                                        toast(if (error == null) "群公告已保存" else error)
                                    }
                                },
                                muteAll = announcement?.meta(room.id)?.muteAll == true,
                                muteAllUntil = announcement?.meta(room.id)?.muteAllUntil,
                                memberMuteUntil = announcement?.meta(room.id)?.memberMuteUntil.orEmpty(),
                                onSetMuteAll = { enabled, untilMinutes ->
                                    scope.launch {
                                        val error = announcement?.setMuteAll(room.id, enabled, untilMinutes)
                                        toast(
                                            if (error == null) {
                                                if (enabled) "已开启全员禁言" else "已关闭全员禁言"
                                            } else {
                                                error
                                            },
                                        )
                                    }
                                },
                                onMuteMember = { member, minutes ->
                                    scope.launch {
                                        val (error, until) =
                                            announcement?.muteMember(room.id, member.id, minutes)
                                                ?: (null to null)
                                        toast(
                                            when {
                                                error != null -> error
                                                minutes == 0 -> "已解除 ${member.nickname} 的禁言"
                                                until != null ->
                                                    "已禁言 ${member.nickname}：${Mutes.durationLabel(minutes.toLong())}"
                                                else -> "已禁言 ${member.nickname}"
                                            },
                                        )
                                    }
                                },
                                onTransferOwner = { member ->
                                    scope.launch {
                                        val error = announcement?.transferOwner(room.id, member.id)
                                        if (error == null) {
                                            s.refreshRooms()
                                            toast("已把群主转让给 ${member.nickname}")
                                        } else {
                                            toast(error)
                                        }
                                    }
                                },
                            )
                        }
                    }

                    // -- 0.1.10 群文件 / 相册 / 语音 ---------------------------------
                    // 分页状态在 RoomFilesScreen 自己身上（三个 Tab 各一份），宿主只给
                    // `loadPage`；`stats` 拿不到就不传，标题副行退回群名。
                    Screen.RoomFiles -> {
                        val room = session?.activeRoom
                        if (room == null) {
                            LaunchedEffect(Unit) { navigateBack() }
                        } else {
                            LaunchedEffect(room.id) { loadRoomFileStats(room.id) }
                            RoomFilesScreen(
                                roomId = room.id,
                                roomName = room.name,
                                // 删除入口跟着 deleteMessages 权限走（群主/管理员恒为 true）。
                                canDelete = room.permissionsFor(userId).deleteMessages,
                                loadPage = { roomId, kind, cursor ->
                                    val api = accountApi
                                    if (api == null) {
                                        RoomFilePage()
                                    } else {
                                        api.roomFiles(roomId, kind.wire, cursor)
                                    }
                                },
                                onBack = { navigateBack() },
                                loadImage = imageLoader,
                                onDownload = { item -> downloadRoomFile(item) },
                                onPlayVoice = { item -> downloadRoomFile(item) },
                                onDelete = { item -> deleteRoomFileMessage(room.id, item) },
                                stats = roomFileStats,
                                // 0.1.14：别人（或我这台设备的另一个入口）刚删掉的文件，
                                // 收到 `file_removed` 就立刻从三个 Tab 里消失。
                                removedKeys = removedFileKeys,
                            )
                        }
                    }

                    // -- 0.1.10 精华消息 ---------------------------------------------
                    // 列表是只读的：点一条 → 回到聊天页并滚到原消息（和全局搜索同一条
                    // `MessageJump` 路径）；`canManage` 时每行才有「移出精华」。
                    Screen.Highlights -> {
                        val room = session?.activeRoom
                        if (room == null) {
                            LaunchedEffect(Unit) { navigateBack() }
                        } else {
                            // 从聊天页过来时通常已经拉过；为空才补一次，避免白屏。
                            // 0.1.13+：新服务端的 `highlight_added` 帧自带摘要 → 本地已经
                            // 是完整的一行（`highlightsStale` 保持 false，不重复请求）；
                            // 老服务端的帧只有 messageId → 进页时补一次权威列表。
                            LaunchedEffect(room.id) {
                                if (roomHighlights.isEmpty() || highlightsStale) {
                                    reloadHighlights(room.id)
                                }
                            }
                            HighlightsScreen(
                                roomName = room.name,
                                highlights = roomHighlights,
                                loading = highlightsLoading,
                                error = highlightsError,
                                canManage = room.roleOf(userId) != RoomMember.ROLE_MEMBER,
                                onBack = { navigateBack() },
                                onRefresh = { reloadHighlights(room.id) },
                                onOpenMessage = { messageId ->
                                    MessageJump.request(room.id, messageId)
                                    backToChatScreen()
                                },
                                onRemove = { item -> setHighlight(room.id, item.messageId, add = false) },
                            )
                        }
                    }

                    // -- 0.1.10 发起群投票 -------------------------------------------
                    // 发布成功后宿主回到聊天页并重拉投票列表：投票不是消息，但卡片会
                    // 按 createdAt 插进消息列表（跟着一起滚），所以刚发的那张就在末尾。
                    Screen.PollCreate -> {
                        val room = session?.activeRoom
                        if (room == null) {
                            LaunchedEffect(Unit) { navigateBack() }
                        } else {
                            PollCreateScreen(
                                roomName = room.name,
                                busy = pollBusy,
                                error = pollError,
                                onBack = {
                                    pollError = null
                                    navigateBack()
                                },
                                onPublish = { question, options, multiple, anonymous, hours ->
                                    createRoomPoll(room.id, question, options, multiple, anonymous, hours)
                                },
                            )
                        }
                    }

                    Screen.Scan -> ScanScreen(
                        onBack = { navigateBack() },
                        onDetected = { raw -> handleScannedText(raw) },
                        onPickGallery = {
                            media.pickPhoto { result ->
                                when (result) {
                                    is MediaResult.Picked -> decodeScanUri(result.uri)
                                    is MediaResult.Failed -> scanError = result.reason
                                    MediaResult.Cancelled -> Unit
                                }
                            }
                        },
                        busy = scanBusy,
                        error = scanError,
                        result = scanResult,
                        onClearResult = {
                            scanResult = null
                            scanError = null
                            scanBusy = false
                        },
                        onOpenManualInput = {
                            scanResult = null
                            scanError = null
                            if (!leaveScanIfOpen() && screen != Screen.AddServer) {
                                navigateTo(Screen.AddServer)
                            }
                            if (screen == Screen.Servers) navigateTo(Screen.AddServer)
                        },
                    )

                    Screen.Devices -> DevicesScreen(
                        onBack = { navigateBack() },
                        devices = devices.map { it.toUiDevice() },
                        loading = devicesLoading,
                        error = devicesError,
                        busy = deviceBusy,
                        onRefresh = { loadDevices() },
                        onRevoke = { device -> devices.firstOrNull { it.id == device.id }?.let(::revokeDevice) },
                        onRevokeOthers = { revokeOtherDevices() },
                        onMigrate = { navigateTo(Screen.DeviceMigrate) },
                    )

                    // 0.1.6 换手机向导。客户端只在登录态构建（打包要有缓存和密钥仓库），
                    // 退出登录后回退栈里可能还留着这一屏，所以这里再兜一次。
                    Screen.DeviceMigrate -> {
                        val client = migrateClient
                        if (client == null) {
                            LaunchedEffect(Unit) { navigateBack() }
                        } else {
                            MigrateScreen(
                                client = client,
                                accountLabel = activeAccount?.nickname.orEmpty(),
                                serverBaseUrl = activeStored?.baseUrl.orEmpty(),
                                onBack = { navigateBack() },
                                // 长任务放进 App 级 scope：退出这一页也不会中断上传/下载。
                                hostScope = scope,
                            )
                        }
                    }

                    Screen.Archive -> ArchiveScreen(
                        rows = roomRows.filter { it.id in archivedIds },
                        onBack = { navigateBack() },
                        onOpen = ::openRow,
                        onUnarchive = { row ->
                            archivedIds.remove(row.id)
                            archiveStore.save(archivedIds)
                        },
                    )

                    Screen.ServerSettings -> {
                        val settingsServer = storedServers.firstOrNull { it.id == settingsServerId }
                            ?: activeStored
                        val ownsActiveServer = settingsServer?.id != null &&
                            settingsServer.id == activeServerId && isOwner
                        ServerSettingsScreen(
                            onBack = { navigateBack() },
                            onInvite = {
                                inviteServerId = settingsServer?.id ?: activeServerId
                                overlay = "invite"
                            },
                            address = settingsServer?.baseUrl ?: "",
                            isOwner = ownsActiveServer,
                            settings = if (ownsActiveServer) adminSettings else null,
                            loading = adminSettingsLoading,
                            error = if (ownsActiveServer) adminSettingsError else null,
                            saving = adminSettingsSaving,
                            saveError = adminSettingsSaveError,
                            savedMessage = adminSettingsSavedMessage,
                            onRefresh = { loadAdminSettings() },
                            onSave = ::saveAdminSettings,
                            // Owner transfer picker (1.6.0): server members except me.
                            members = session?.rooms.orEmpty()
                                .asSequence()
                                .flatMap { it.members.asSequence() }
                                .filter { it.id.isNotBlank() && it.id != userId && !it.deleted }
                                .distinctBy { it.id }
                                .toList(),
                            onTransferServerOwner = if (ownsActiveServer) {
                                { nickname -> transferServerOwnerTo(nickname) }
                            } else {
                                null
                            },
                            transferBusy = transferOwnerBusy,
                            transferError = transferOwnerError,
                            // 0.1.9 低带宽模式：只有 server owner 能切（PUT /admin/settings）。
                            onToggleLowBandwidth = if (ownsActiveServer) {
                                { enabled -> setLowBandwidth(enabled) }
                            } else {
                                null
                            },
                            lowBandwidthSaving = adminSettingsSaving,
                        )
                    }

                    Screen.About -> AboutScreen(
                        onBack = { navigateBack() },
                        serverVersion = serverVersion ?: AppLog.serverVersion,
                        serverName = serverName,
                        clientVersion = AppInfo.versionName,
                        minClientVersion = serverMinClientVersion,
                        rechecking = versionRechecking,
                        recheckMessage = versionRecheckMessage,
                        onRecheck = { recheckServerVersion() },
                    )

                    Screen.EditProfile -> EditProfileScreen(
                        nickname = nickname,
                        bio = bio,
                        avatarPath = avatarPath,
                        avatarId = avatarId,
                        avatarUrl = avatarUrl,
                        loadImage = imageLoader,
                        onBack = { navigateBack() },
                        onPickPhoto = { media.pickPhoto { result -> applyAvatar(result) } },
                        onSave = { newName, newBio ->
                            bio = newBio
                            val server = activeStored
                            val account = activeAccount
                            if (server != null && account != null) {
                                profiles.setBio(server.id, account.id, newBio)
                            }
                            val trimmed = newName.trim()
                            if (trimmed.isNotBlank() && trimmed != nickname) {
                                saveNickname(trimmed)
                            } else {
                                toast("资料已保存")
                            }
                            // The bio is stored on the server as well (PATCH /users/me),
                            // so other people's profile pages can actually read it. A
                            // failure shows one snackbar and never blocks going back.
                            accountApi?.let { api ->
                                scope.launch {
                                    try {
                                        api.updateMyProfile(bio = newBio)
                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        snack(
                                            "签名没能保存到服务器：" +
                                                ((e as? ApiException)?.userMessage() ?: e.message ?: "网络异常"),
                                        )
                                    }
                                }
                            }
                            navigateBack()
                        },
                    )

                    Screen.Search -> SearchScreen(
                        rows = roomRows,
                        onBack = { navigateBack() },
                        onOpenRow = ::openRow,
                    )

                    Screen.Notifications -> {
                        LaunchedEffect(Unit) {
                            if (!ChatNotificationManager.canPostNotifications(context)) {
                                showInfo(
                                    "通知权限未开启",
                                    "系统里还没有允许「聊天」发送通知。请到 系统设置 → 应用 → 聊天 → 通知 " +
                                        "里打开；允许后新消息提醒、免打扰开关才会生效。",
                                )
                            }
                        }
                        NotificationsScreen(
                            prefs = notificationPrefs,
                            onChange = { prefs ->
                                // The shared store is the source of truth and writes
                                // the toggle immediately; the notifier reads it live.
                                NotificationPrefsStore.update(context, prefs)
                            },
                            onBack = { navigateBack() },
                        )
                    }

                    Screen.ChatBackground -> ChatBackgroundScreen(
                        selected = chatBackground,
                        onSelect = { chatBackground = it },
                        onBack = { navigateBack() },
                        scopeKey = chatBackgroundScope,
                    )

                    Screen.ThemeColors -> ThemeColorsScreen(
                        selected = accent,
                        monet = monet,
                        // Persisted: the switch survives restarts and repaints the
                        // whole app immediately (DynamicColorPrefs is observable).
                        onToggleMonet = { enabled -> DynamicColorPrefs.setEnabled(context, enabled) },
                        onSelect = { selected ->
                            accent = selected
                            DynamicColorPrefs.setEnabled(context, false)
                        },
                        onBack = { navigateBack() },
                    )

                    Screen.Admin -> AdminScreen(
                        onBack = { navigateBack() },
                        stats = adminStats,
                        loading = adminLoading,
                        error = adminError,
                        onRefresh = { fetchAdminStats() },
                        autoRefresh = adminAutoRefresh,
                        onToggleAutoRefresh = { enabled ->
                            adminAutoRefresh = enabled
                            if (!enabled) adminError = null
                        },
                        lastUpdatedMillis = adminLastUpdatedMillis,
                        refreshIntervalMillis = 1_000L,
                        // Owner transfer is also reachable from the dashboard.
                        members = session?.rooms.orEmpty()
                            .asSequence()
                            .flatMap { it.members.asSequence() }
                            .filter { it.id.isNotBlank() && it.id != userId && !it.deleted }
                            .distinctBy { it.id }
                            .toList(),
                        onTransferServerOwner = if (isOwner) {
                            { nickname -> transferServerOwnerTo(nickname) }
                        } else {
                            null
                        },
                        transferBusy = transferOwnerBusy,
                        transferError = transferOwnerError,
                    )

                    Screen.AddFriend -> AddFriendScreen(
                        busy = addFriendBusy,
                        error = addFriendError,
                        notice = addFriendNotice,
                        onBack = { navigateBack() },
                        nickname = nickname,
                        serverName = serverName,
                        personalLink = personalLink,
                        // 「昵称或数字 ID」：纯数字走 `GET /users/by-uid/:uid`，其余按昵称。
                        lookup = accountApi?.let { api ->
                            val resolver: suspend (String) -> UserProfileDto? = { query ->
                                api.findUser(query)
                            }
                            resolver
                        },
                        onSendFriendRequest = { target, message -> sendFriendRequestNow(target, message) },
                    )

                    Screen.GroupReview -> GroupReviewScreen(
                        invites = session?.roomInvites.orEmpty(),
                        loading = session?.roomInvitesLoading == true,
                        onBack = { navigateBack() },
                        onRefresh = { refreshInvites() },
                        onAcceptInvite = { invite -> answerRoomInvite(invite, accept = true) },
                        onRejectInvite = { invite -> answerRoomInvite(invite, accept = false) },
                        onApproveRequest = { invite -> answerGroupJoinRequest(invite, approve = true) },
                        onRejectRequest = { invite -> answerGroupJoinRequest(invite, approve = false) },
                    )

                    Screen.FriendRequests -> FriendVerificationScreen(
                        incoming = session?.incomingFriendRequests.orEmpty(),
                        outgoing = session?.outgoingFriendRequests.orEmpty(),
                        friends = session?.friends.orEmpty(),
                        blocked = session?.blockedUsers.orEmpty(),
                        busy = friendListBusy,
                        error = friendListError,
                        onBack = { navigateBack() },
                        onAccept = { answerFriendRequest(it, accept = true) },
                        onReject = { answerFriendRequest(it, accept = false) },
                        onDeleteFriend = { removeFriend(it) },
                        onBlock = { blockFriend(it) },
                        onUnblock = { unblockFriend(it) },
                        onAddFriend = {
                            addFriendBusy = false
                            addFriendError = null
                            addFriendNotice = null
                            navigateTo(Screen.AddFriend)
                        },
                    )

                    Screen.OtherAccounts -> OtherAccountsScreen(
                        accounts = otherAccounts,
                        notify = otherNotify,
                        onToggleNotify = { otherNotify = it },
                        onSwitch = { other ->
                            val server = storedServers.firstOrNull { it.id == other.serverId }
                            val account = server?.accounts?.firstOrNull { it.id == other.accountId }
                            if (server != null && account != null) {
                                openServer(server, account)
                            } else {
                                toast("这个账号已不存在")
                            }
                        },
                        onBack = { navigateBack() },
                    )

                    Screen.FriendProfile -> {
                        val rawFriend = selectedFriend
                        // Always show the freshest remark/name from the friend list.
                        val friend = rawFriend?.let { f ->
                            session?.friendByNickname(f.name)?.let { dto ->
                                f.copy(id = dto.id, remark = dto.remark.orEmpty())
                            } ?: f
                        }
                        if (friend == null) {
                            // The member disappeared (e.g. left the room); go back.
                            LaunchedEffect(Unit) { navigateBack() }
                        } else {
                            // Real profile of this account (`GET /users/:nickname`):
                            // one fetch per nickname, retried from the inline row.
                            var profile by remember(friend.name) { mutableStateOf<UserProfileDto?>(null) }
                            var profileLoading by remember(friend.name) { mutableStateOf(true) }
                            var profileError by remember(friend.name) { mutableStateOf<String?>(null) }
                            var profileAttempt by remember(friend.name) { mutableStateOf(0) }
                            LaunchedEffect(friend.name, profileAttempt) {
                                val api = accountApi
                                if (api == null) {
                                    profileLoading = false
                                    profileError = "资料加载失败"
                                    return@LaunchedEffect
                                }
                                profileLoading = true
                                profileError = null
                                try {
                                    val loaded = api.getUserProfile(friend.name)
                                    if (loaded.isUsable) profile = loaded else profileError = "资料加载失败"
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    AppLog.event("PROFILE", "load ${friend.name} failed: ${e.message}")
                                    profileError = "资料加载失败"
                                } finally {
                                    profileLoading = false
                                }
                            }
                            FriendProfileScreen(
                                friend = friend,
                                posts = posts.filter { it.authorId == friend.id && !it.archived },
                                onBack = { navigateBack() },
                                onMessage = { openFriendChat(friend) },
                                onShare = {
                                    shareFriend = friend
                                    overlay = "shareProfile"
                                },
                                onServerInfo = {
                                    showInfo(
                                        "所在服务器",
                                        "$serverName（$serverAddress）。通讯录只显示这台服务器上的成员。",
                                    )
                                },
                                serverName = serverName,
                                loadImage = imageLoader,
                                // Live bio / avatar / join date / presence, plus the
                                // single inline retry when the request failed.
                                profile = profile,
                                profileLoading = profileLoading,
                                profileError = profileError,
                                onRetryProfile = { profileAttempt += 1 },
                                // WeChat-style ⋮: only accepted friends get settings.
                                onOpenSettings = if (session?.friendByNickname(friend.name) != null) {
                                    {
                                        friendSettingsError = null
                                        friendSettingsBusy = false
                                        navigateTo(Screen.FriendSettings)
                                    }
                                } else {
                                    null
                                },
                                // 1:1 calls from the member profile (voice/video).
                                onVoiceCall = {
                                    startCall(friend.id, friend.name, CallMedia.Audio)
                                },
                                onVideoCall = {
                                    startCall(friend.id, friend.name, CallMedia.Video)
                                },
                                callBusy = callController?.state?.isOngoing == true,
                                // Friend management: delete / block / unblock. The
                                // actions only appear when the backend supports
                                // friends and this account is actually a friend.
                                isBlocked = session?.isBlocked(friend.name) == true,
                                onDeleteFriend = if (session?.friendByNickname(friend.name) != null) {
                                    { deleteFriendFromProfile(friend) }
                                } else {
                                    null
                                },
                                onClearHistory = if (session != null) {
                                    { clearHistoryWithFriend(friend) }
                                } else {
                                    null
                                },
                                onBlock = if (
                                    session?.friendByNickname(friend.name) != null &&
                                    session?.isBlocked(friend.name) != true
                                ) {
                                    { blockFriendFromProfile(friend) }
                                } else {
                                    null
                                },
                                onUnblock = if (session?.isBlocked(friend.name) == true) {
                                    { unblockFriendByNickname(session?.blockedUsers?.firstOrNull { it.id == friend.id }?.nickname ?: friend.name) }
                                } else {
                                    null
                                },
                                friendActionBusy = friendListBusy,
                                onSaveRemark = { remark -> saveFriendRemark(friend, remark) },
                                remarkBusy = friendSettingsBusy,
                                remarkError = friendSettingsError,
                                remarkSavedVersion = friendRemarkSavedVersion,
                                // The friend list and the profile answer can disagree for
                                // a moment after a deletion; either one greys the page.
                                deleted = friend.deleted || profile?.deleted == true,
                            )
                        }
                    }

                    Screen.FriendSettings -> {
                        val friend = selectedFriend?.let { f ->
                            session?.friendByNickname(f.name)?.let { dto ->
                                f.copy(id = dto.id, remark = dto.remark.orEmpty())
                            } ?: f
                        }
                        if (friend == null) {
                            LaunchedEffect(Unit) { navigateBack() }
                        } else {
                            val isFriend = session?.friendByNickname(friend.name) != null
                            FriendSettingsScreen(
                                friend = friend,
                                remark = friend.remark,
                                privateChat = FriendLocalPrefs.privateChat(friend.name),
                                autoDelete = FriendLocalPrefs.autoDelete(friend.name),
                                isBlocked = session?.isBlocked(friend.name) == true,
                                busy = friendSettingsBusy,
                                error = friendSettingsError,
                                remarkSavedVersion = friendRemarkSavedVersion,
                                onBack = {
                                    friendSettingsError = null
                                    navigateBack()
                                },
                                onSaveRemark = { remark -> saveFriendRemark(friend, remark) },
                                onTogglePrivateChat = { enabled -> setFriendPrivateChat(friend, enabled) },
                                onAutoDeleteChange = { value -> setFriendAutoDelete(friend, value) },
                                onShare = {
                                    shareFriend = friend
                                    overlay = "shareProfile"
                                },
                                onBlock = if (isFriend && session?.isBlocked(friend.name) != true) {
                                    { blockFriendFromSettings(friend) }
                                } else {
                                    null
                                },
                                onUnblock = if (session?.isBlocked(friend.name) == true) {
                                    { unblockFriendFromSettings(friend) }
                                } else {
                                    null
                                },
                                onDeleteFriend = if (isFriend) {
                                    { deleteFriendFromSettings(friend) }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }
                    }   // else：双栏右侧有会话（或非双栏）→ 正常按 screen 渲染
                    }   // Box(Modifier.weight(1f))：内容区
                }       // Row：rail / 会话列表 / 内容
            }           // AdaptiveScope：宽度类
        }

        accountChooserServerId?.let { serverId ->
            val stored = storedServers.firstOrNull { it.id == serverId }
            if (stored == null) {
                accountChooserServerId = null
            } else {
                AccountChooserDialog(
                    server = stored.toUiEntry(owner = stored.id == activeServerId && isOwner),
                    onDismiss = { accountChooserServerId = null },
                    onSelect = { account ->
                        accountChooserServerId = null
                        openServer(stored, stored.account(account.id) ?: return@AccountChooserDialog)
                    },
                    onAddAccount = {
                        accountChooserServerId = null
                        pendingBaseUrl = stored.baseUrl
                        pendingServerInfo = null
                        authNickname = ""
                        authServerName = displayName(stored)
                        authError = null
                        navigateTo(Screen.Auth)
                    },
                )
            }
        }

        leaveTargetId?.let { serverId ->
            val stored = storedServers.firstOrNull { it.id == serverId }
            if (stored == null) {
                leaveTargetId = null
            } else {
                LeaveServerDialog(
                    server = stored.toUiEntry(owner = false),
                    onDismiss = { leaveTargetId = null },
                    onConfirm = {
                        persist(store.remove(serverId))
                        if (activeServerId == serverId) {
                            activeServerId = null
                            activeAccountId = null
                            nickname = ""
                            userId = ""
                            serverName = ""
                            serverAddress = ""
                            serverRegistration = ""
                            serverRetentionDays = 0
                            isOwner = false
                            adminStats = null
                            adminSettings = null
                            posts = emptyList()
                            devices = emptyList()
                            avatarPath = null
                            avatarId = null
                            avatarUrl = null
                            bio = ""
                        }
                        leaveTargetId = null
                        toast("已退出「${displayName(stored)}」，本机数据已删除")
                    },
                )
            }
        }

        when (overlay) {
            "groupInvite" -> {
                val inviteRoom = session?.activeRoom
                if (inviteRoom == null) {
                    overlay = null
                } else {
                    GroupInviteFriendsDialog(
                        roomName = inviteRoom.name,
                        friends = contacts,
                        memberIds = inviteRoom.members.map { it.id }.toSet(),
                        memberNicknames = inviteRoom.members.map { it.nickname.lowercase() }.toSet(),
                        busy = groupInviteBusy,
                        error = groupInviteError,
                        onDismiss = { if (!groupInviteBusy) overlay = null },
                        onInvite = { names -> inviteFriendsToActiveRoom(names) },
                    )
                }
            }

            "invite" -> {
                val inviteServer = storedServers.firstOrNull {
                    it.id == (inviteServerId ?: activeServerId)
                }
                // 0.1.x：邀请改成「按 ID 或昵称搜人」的对话框 —— 原来这里只有一张
                // 二维码 sheet，点了等于没用（用户实测反馈）。链接仍然在里面可复制。
                ServerInviteDialog(
                    serverAddress = inviteServer?.baseUrl ?: serverAddress,
                    onDismiss = { overlay = null },
                )
            }

            "shareProfile" -> {
                val friend = shareFriend
                if (friend == null) {
                    overlay = null
                } else {
                    ShareProfileSheet(
                        nickname = friend.name,
                        serverAddress = serverAddress,
                        userId = friend.id,
                        onDismiss = { overlay = null },
                    )
                }
            }

            "nightMode" -> NightModeDialog(
                current = nightMode,
                onSelect = { nightMode = it },
                onDismiss = { overlay = null },
            )
        }

        if (newChatOpen) {
            NewChatDialog(
                dmMode = newChatDm,
                name = newChatName,
                busy = newChatBusy,
                error = newChatError,
                onModeChange = {
                    newChatDm = it
                    newChatError = null
                },
                onNameChange = {
                    newChatName = it
                    newChatError = null
                },
                onConfirm = { submitNewChat() },
                onDismiss = { if (!newChatBusy) newChatOpen = false },
            )
        }

        if (createGroupOpen) {
            CreateGroupDialog(
                busy = createGroupBusy,
                error = createGroupError,
                onDismiss = { if (!createGroupBusy) createGroupOpen = false },
                onCreate = { name, description, joinApproval ->
                    createGroupNow(name, description, joinApproval)
                },
            )
        }

        if (joinGroupOpen) {
            JoinGroupDialog(
                preview = joinGroupPreview,
                initialCode = joinGroupInitialCode,
                busy = joinGroupBusy || joinSearchBusy,
                error = joinGroupError,
                notice = joinGroupNotice,
                onDismiss = { if (!joinGroupBusy && !joinSearchBusy) joinGroupOpen = false },
                onPreview = { input -> previewJoinGroup(input) },
                onJoin = { input, message -> joinGroupNow(input, message) },
                searchResults = joinSearchResults,
                searchBusy = joinSearchBusy,
                searchError = joinSearchError,
                onSearch = { query -> searchJoinRooms(query) },
                onJoinRoomId = { roomId, message -> joinRoomByIdNow(roomId, message) },
            )
        }

        if (postComposerOpen) {
            PostComposerSheet(
                text = postText,
                onTextChange = { postText = it },
                image = postImageBitmap,
                busy = postBusy,
                error = postError,
                onPickGallery = { media.pickPhoto { result -> applyPostImage(result) } },
                onTakePhoto = { media.takePhoto { result -> applyPostImage(result) } },
                onRemoveImage = {
                    postImageBytes = null
                    postImageBitmap = null
                },
                onPublish = { publishPost() },
                onDismiss = { if (!postBusy) postComposerOpen = false },
            )
        }

        DeleteAccountDialog(
            open = deleteAccountOpen,
            password = deleteAccountPassword,
            confirmText = deleteAccountConfirmText,
            busy = deleteAccountBusy,
            error = deleteAccountError,
            onPasswordChange = { deleteAccountPassword = it; deleteAccountError = null },
            onConfirmTextChange = { deleteAccountConfirmText = it; deleteAccountError = null },
            onConfirm = { confirmDeleteAccount() },
            onDismiss = { if (!deleteAccountBusy) deleteAccountOpen = false },
        )

        VoiceRecordDialog(
            open = voiceRecordOpen,
            elapsedMillis = voiceElapsed,
            busy = voiceBusy,
            error = voiceRecordError,
            onStopAndSend = { confirmVoiceAction() },
            onCancel = { cancelVoiceRecording() },
        )

        infoTitle?.let { title ->
            InfoDialog(
                title = title,
                text = infoText,
                onDismiss = { infoTitle = null },
            )
        }

        // 注册成功后的一次性提醒：记住这个数字 ID。点遮罩、按返回都不会关闭，
        // 必须点「我记住了」（或先在弹窗里复制）。登录不弹。
        rememberUid?.let { rememberedUid ->
            RememberUidDialog(
                uid = rememberedUid,
                onDismiss = { rememberUid = null },
            )
        }

        // 0.1.9 版本不一致（task-46）：客户端太旧 → 红色阻断框；服务器新/旧 →
        // 非阻断提示，列出「差在哪些功能」。三种都按 (serverId, serverVersion,
        // clientVersion) 去重，只弹一次；设置 → 关于 里可以随时重新检查。
        versionPrompt?.let { prompt ->
            when (prompt.status) {
                VersionCompat.Status.CLIENT_TOO_OLD -> VersionBlockedDialog(
                    clientVersion = prompt.clientVersion,
                    requiredVersion = prompt.minClientVersion
                        ?: prompt.recommendedClientVersion
                        ?: stringsNow().versionServerUnknown,
                    serverVersion = prompt.serverVersion,
                    onUpdate = {
                        versionPrompt = null
                        showInfo(
                            stringsNow().versionBlockedTitle,
                            stringsNow().versionUpdateHint(
                                prompt.clientVersion,
                                prompt.minClientVersion
                                    ?: prompt.recommendedClientVersion
                                    ?: stringsNow().versionServerUnknown,
                            ),
                        )
                    },
                    onLogout = {
                        versionPrompt = null
                        logout()
                    },
                )

                VersionCompat.Status.SERVER_AHEAD -> VersionServerAheadDialog(
                    clientVersion = prompt.clientVersion,
                    serverVersion = prompt.serverVersion,
                    newFeatureIds = prompt.newFeatures,
                    onDismiss = { versionPrompt = null },
                )

                VersionCompat.Status.SERVER_BEHIND -> VersionServerBehindDialog(
                    clientVersion = prompt.clientVersion,
                    serverVersion = prompt.serverVersion,
                    missingFeatureIds = prompt.missingFeatures,
                    onDismiss = { versionPrompt = null },
                )

                VersionCompat.Status.COMPATIBLE -> Unit
            }
        }

        // The only place encryption talks back: one problem, one dialog, with a
        // retry action where one exists (re-sync room keys / retry the send).
        e2eeProblem?.let { problem ->
            E2eeProblemDialog(
                problem = problem,
                onDismiss = { e2eeProblem = null },
                onRetry = if (problem.retryable) {
                    {
                        e2eeProblem = null
                        // Let the same kind be reported again after a retry.
                        seenE2eeProblems.remove(problem.kind)
                        scope.launch {
                            val error = session?.resyncRoomKeys()
                            when {
                                error != null -> toast(error.userMessage())
                                problem.kind == E2eeProblemKind.CannotEncrypt ->
                                    toast("已重新同步密钥，可以再发一次了")
                            }
                        }
                    }
                } else {
                    null
                },
            )
        }

        // 保活引导：首次登录后弹一次，之后从「设置 → 保活与自启动」进入。
        if (guideOpen) {
            NotificationGuideSheet(
                onDismiss = { guideOpen = false },
                onSeen = { GuidePrompts.markShown(context) },
            )
        }

        // Full-screen call UI: drawn last so it also covers dialogs/overlays.
        val activeCall = callController
        if (activeCall != null && activeCall.state.isVisible) {
            CallOverlayScreen(
                state = activeCall.state,
                elapsedSeconds = activeCall.elapsedSeconds,
                engine = activeCall.currentEngine(),
                lastDurationSeconds = activeCall.lastDurationSeconds,
                onAccept = { acceptIncomingCall() },
                onReject = { activeCall.rejectIncoming() },
                onHangup = { activeCall.hangup() },
                onToggleMute = { activeCall.toggleMute() },
                onToggleSpeaker = { activeCall.toggleSpeaker() },
                onToggleCamera = { activeCall.toggleCamera() },
                onSwitchCamera = { activeCall.switchCamera() },
                onDismiss = { activeCall.dismissEnded() },
            )
        }

        // Thin keep-alive bar: offline / reconnecting (3dp M3 progress indicator).
        ConnectionStatusBar()

        // Non-blocking snackbars (e.g. "签名没能保存到服务器") float above whichever
        // screen is open; the Box itself is transparent and never eats touches.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
            contentAlignment = Alignment.BottomCenter,
        ) {
            SnackbarHost(hostState = snackbarHostState)
        }
    }
}

/** Outcome of the runtime-permission dialog that gates starting/accepting calls. */
private sealed interface PendingCallPermission {
    data class Outgoing(
        val peerId: String,
        val peerName: String,
        val media: CallMedia,
    ) : PendingCallPermission

    data class Accept(val media: CallMedia) : PendingCallPermission
}

// ---------------------------------------------------------------------------
// Persistence → UI mapping
// ---------------------------------------------------------------------------

private val serverPalette = listOf(
    Color(0xFF006A67),
    Color(0xFF4B607C),
    Color(0xFF7D5260),
    Color(0xFF3F6E5A),
    Color(0xFF5E4B7C),
)

private fun paletteColor(key: String): Color =
    serverPalette[(key.hashCode() and 0x7fffffff) % serverPalette.size]

private fun StoredServer.toUiEntry(owner: Boolean): ServerEntry {
    val displayName = name.ifBlank { baseUrl }
    return ServerEntry(
        id = id,
        name = displayName,
        address = baseUrl,
        online = accounts.any { it.isLoggedIn },
        unread = 0,
        avatarColor = paletteColor(id),
        initial = displayName.take(1).ifBlank { "服" },
        accounts = accounts.map { Account(it.id, it.nickname, it.lastUsed, loggedIn = it.isLoggedIn) },
        activeAccountId = activeAccountId ?: accounts.firstOrNull()?.id ?: "",
        owner = owner,
    )
}

private fun AdminStats.toView(): AdminStatsView = AdminStatsView(
    cpuPercent = cpuPercent,
    memoryPercent = memoryPercent,
    uptimeSeconds = uptimeSeconds,
    users = users,
    channels = channels,
    groups = groups,
    dms = dms,
    messages = messages,
    storageBytes = storageBytes,
    retentionDays = retentionDays,
    storageTotalBytes = storageTotalBytes,
    onlineUsers = onlineUsers,
    latencyMs = latencyMs,
    bandwidthIn = bandwidthIn,
    bandwidthOut = bandwidthOut,
)

/**
 * 会话列表里「全服公告」的兜底行。
 *
 * `GET /rooms` 还没回来、或者老服务器没把公告频道带进列表时也保留这一行：
 * 用户反馈「没好友时公告频道不显示」，而它是服务端下发的系统会话，不该受
 * 好友列表 / 空列表 / 排序 / 归档影响。点它会重新拉一次 `/rooms`
 * （见 `openRow`），回来以后自动换成真房间。
 *
 * 只在 `roomsLoadedOnce == true` 时才补（登录瞬间列表还没到，不要先摆一行假的）。
 */
private fun announcementPlaceholderRow(): HomeRow = HomeRow(
    id = ANNOUNCEMENT_ROOM_ID,
    channel = true,
    title = "全服公告",
    preview = "服务器公告 · 只读",
    time = "",
    unread = 0,
    color = identityColor(ANNOUNCEMENT_ROOM_ID),
    initial = "全",
    kind = ANNOUNCEMENT_ROOM_KIND,
    announcement = true,
)

/** Maps a real room onto the home list row (preview only when already loaded). */
private fun RoomDto.toHomeRow(
    unread: Int,
    preview: Message?,
    myId: String,
    muted: Boolean,
    online: Boolean,
): HomeRow {
    val direct = kind == "dm"
    val colorKey = if (direct) members.firstOrNull { it.id != myId }?.id ?: id else id
    // 人数是纯展示：compact 列表（低带宽模式）只有 memberCount、没有 members。
    val count = memberCountOrSize()
    // 标题兜底：房间名 → 私聊对方昵称 → 类型名。名字没下发时**不能**空着或退到 id
    // （`u_9f3a…` 取首字符就显示成「u」这种怪字符，用户反馈过）。
    val peerName = if (direct) {
        members.firstOrNull { it.id.isNotBlank() && it.id != myId }?.displayName?.trim().orEmpty()
    } else {
        ""
    }
    val displayTitle = name.trim().ifBlank {
        when {
            peerName.isNotEmpty() -> peerName
            direct -> "私聊"
            kind == "announcement" -> "全服公告"
            kind == "group" -> "群聊"
            else -> "频道"
        }
    }
    val subtitle = when {
        preview != null -> "${preview.displaySender}：${preview.summary}"
        // 私聊不写「2 人」：一对一的人数没有信息量（用户反馈：别写「两个人」）。
        direct -> "私聊"
        kind == "group" -> "群聊 · $count 人"
        kind == "announcement" -> "服务器公告 · 只读"
        else -> "频道 · $count 人"
    }
    return HomeRow(
        id = id,
        channel = !direct,
        title = displayTitle,
        preview = subtitle,
        time = preview?.time.orEmpty(),
        unread = unread,
        color = identityColor(colorKey),
        initial = displayTitle.take(1).ifBlank { "?" },
        kind = kind,
        muted = muted,
        online = online,
        lastMessageAtMillis = preview?.createdAtMillis ?: 0L,
        // 全服公告频道：会话列表第一条、`!` 图标 + 「公告」标签，不能滑动删除。
        // 用 isAnnouncementRoom 判定（kind 或固定 room id 任一命中），这样服务端
        // 把它当普通 channel 下发时也照样置顶常驻（用户反馈：没好友时公告频道消失）。
        announcement = isAnnouncementRoom(id, kind),
    )
}

/** Maps a real `POST /posts` object onto the UI model. */
private fun PostDto.toUiPost(): Post = Post(
    id = id,
    text = text,
    time = formatServerTime(createdAt),
    archived = archived,
    authorId = authorId,
    authorName = authorName,
    attachmentId = attachmentId,
)

/** Maps a real `GET /devices` object onto the device row. */
private fun DeviceDto.toUiDevice(): DeviceItem = DeviceItem(
    id = id,
    name = name,
    detail = buildString {
        append(lastSeen?.let { "最近活跃：${formatServerTime(it)}" } ?: "最近活跃时间未知")
        if (online) append(" · 在线")
        if (sessions > 1) append(" · $sessions 个登录")
    },
    role = if (current) "本机" else if (online) "在线" else "已授权",
    phone = !name.contains("PC", true) &&
        !name.contains("Windows", true) &&
        !name.contains("Mac", true) &&
        !name.contains("笔记本", true),
    current = current,
    // 0.1.5：在线绿点 + 会话数直接来自 GET /devices 的新字段。
    online = online,
    sessions = sessions,
)

private val SERVER_TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val SERVER_DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd")

/** Formats a backend ISO-8601 timestamp for the UI (falls back to the raw text). */
private fun formatServerTime(iso: String?): String {
    if (iso.isNullOrBlank()) return ""
    return try {
        val zone = ZoneId.systemDefault()
        val zoned = Instant.parse(iso).atZone(zone)
        val time = zoned.toLocalTime().format(SERVER_TIME_FORMAT)
        if (zoned.toLocalDate() == LocalDate.now(zone)) {
            time
        } else {
            zoned.toLocalDate().format(SERVER_DATE_FORMAT) + " " + time
        }
    } catch (_: Exception) {
        iso
    }
}
