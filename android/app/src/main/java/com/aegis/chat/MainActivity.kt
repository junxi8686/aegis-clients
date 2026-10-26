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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import com.aegis.chat.data.BackAction
import com.aegis.chat.data.BackgroundSync
import com.aegis.chat.data.ChatCache
import com.aegis.chat.data.DeviceItem
import com.aegis.chat.data.Friend
import com.aegis.chat.data.HomeRow
import com.aegis.chat.data.Message
import com.aegis.chat.data.NavigationPolicy
import com.aegis.chat.data.NotificationPlanner
import com.aegis.chat.data.NotificationSettings
import com.aegis.chat.data.OtherAccount
import com.aegis.chat.data.Post
import com.aegis.chat.data.ReadTracker
import com.aegis.chat.data.ServerEntry
import com.aegis.chat.data.VoiceRecorder
import com.aegis.chat.data.formatFileSize
import com.aegis.chat.log.AppLog
import com.aegis.chat.net.VersionCompat
import com.aegis.chat.e2ee.ApiClientE2eeApi
import com.aegis.chat.e2ee.E2eeAccount
import com.aegis.chat.e2ee.KeystoreSecretStore
import com.aegis.chat.e2ee.RoomEncryption
import com.aegis.chat.net.AdminSettings
import com.aegis.chat.net.AdminStats
import com.aegis.chat.net.ApiClient
import com.aegis.chat.net.ApiException
import com.aegis.chat.net.DeviceDto
import com.aegis.chat.net.EndpointParser
import com.aegis.chat.net.FriendDto
import com.aegis.chat.net.FriendRequestDto
import com.aegis.chat.net.InviteLinkDto
import com.aegis.chat.net.JoinPreviewDto
import com.aegis.chat.net.JoinRequestDto
import com.aegis.chat.net.LoginPolicy
import com.aegis.chat.net.PostDto
import com.aegis.chat.net.ProfileStore
import com.aegis.chat.net.RoomDto
import com.aegis.chat.net.RoomMember
import com.aegis.chat.net.RoomPermissions
import com.aegis.chat.net.ScanPayload
import com.aegis.chat.net.ScanPayloadParser
import com.aegis.chat.net.ServerInfo
import com.aegis.chat.net.ServerStore
import com.aegis.chat.net.StoredAccount
import com.aegis.chat.net.StoredServer
import com.aegis.chat.net.TlsPinning
import com.aegis.chat.net.userMessage
import com.aegis.chat.notify.ChatNotificationManager
import com.aegis.chat.service.ConnectionService
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import com.aegis.chat.ui.AboutScreen
import com.aegis.chat.ui.AccountChooserDialog
import com.aegis.chat.ui.AddServerScreen
import com.aegis.chat.ui.AdminScreen
import com.aegis.chat.ui.AdminStatsView
import com.aegis.chat.ui.ArchiveScreen
import com.aegis.chat.ui.AuthScreen
import com.aegis.chat.ui.DeleteAccountDialog
import com.aegis.chat.ui.VoicePlayback
import com.aegis.chat.ui.VoiceRecordDialog
import com.aegis.chat.ui.RealtimeBackgroundPrefs
import com.aegis.chat.ui.BlocklistScreen
import com.aegis.chat.ui.ChatBackground
import com.aegis.chat.ui.ChatBackgroundScreen
import com.aegis.chat.ui.ChatScreen
import com.aegis.chat.ui.ChatSession
import com.aegis.chat.ui.ChatUiTheme
import com.aegis.chat.ui.CallOverlayScreen
import com.aegis.chat.ui.CustomChatBackground
import com.aegis.chat.ui.DevicesScreen
import com.aegis.chat.ui.DocumentRead
import com.aegis.chat.ui.EditProfileScreen
import com.aegis.chat.ui.CreateGroupDialog
import com.aegis.chat.ui.FriendProfileScreen
import com.aegis.chat.ui.FriendLocalPrefs
import com.aegis.chat.ui.FriendRequestComposerScreen
import com.aegis.chat.ui.FriendSettingsScreen
import com.aegis.chat.ui.FriendVerificationScreen
import com.aegis.chat.ui.GroupInfoScreen
import com.aegis.chat.ui.HomeActions
import com.aegis.chat.ui.HomeScreen
import com.aegis.chat.ui.HomeUiState
import com.aegis.chat.ui.ImageLoader
import com.aegis.chat.ui.InfoDialog
import com.aegis.chat.ui.JoinGroupDialog
import com.aegis.chat.ui.LeaveServerDialog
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
import com.aegis.chat.ui.ScanResultUi
import com.aegis.chat.ui.ScanScreen
import com.aegis.chat.ui.SearchScreen
import com.aegis.chat.ui.ServerInviteSheet
import com.aegis.chat.ui.ServerSettingsScreen
import com.aegis.chat.ui.ServersScreen
import com.aegis.chat.ui.ShareProfileSheet
import com.aegis.chat.ui.ThemeAccent
import com.aegis.chat.ui.ThemeColorsScreen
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
    Scan,
}

/** Used to decide whether a navigation transition slides forward or back. */
private fun depth(screen: Screen): Int = when (screen) {
    Screen.Servers -> 0
    Screen.AddServer, Screen.Home -> 1
    else -> 2
}

/** Backend attachment cap is 10 MB; keep a margin for the base64 envelope. */
private const val MAX_UPLOAD_BYTES = 8 * 1024 * 1024

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        intent?.getStringExtra(ChatNotificationManager.EXTRA_ROOM_ID)?.let { roomId ->
            if (roomId.isNotBlank()) pendingRoomId.value = roomId
        }
        setContent { ChatApp() }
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
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val media = rememberMediaController()
    // The only local state: removed on uninstall, empty on a fresh install.
    val store = remember { ServerStore(context.applicationContext) }
    // Shared switch file for "实时后台"; read by BackgroundSync (FGS/WorkManager).
    RealtimeBackgroundPrefs.attach(context.applicationContext)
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
    var chatTitle by remember { mutableStateOf("") }
    var input by remember { mutableStateOf("") }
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
    var accent by remember { mutableStateOf(ThemeAccent.Teal) }
    var monet by remember { mutableStateOf(false) }
    var nightMode by remember { mutableStateOf(NightMode.System) }
    var chatBackground by remember { mutableStateOf(ChatBackground.Default) }
    // Notification switches live in the shared, persisted store (ui-dev owns the
    // screen); the notifier reads the same object through a pure settings model.
    NotificationPrefsStore.attach(context)
    val notificationPrefs = NotificationPrefsStore.current
    var otherNotify by remember { mutableStateOf(true) }
    var bio by remember { mutableStateOf("") }
    var avatarPath by remember { mutableStateOf<String?>(null) }
    val archivedIds = remember { mutableStateListOf<String>() }

    // Active session (mirrored from ServerStore, never from demo data).
    var activeServerId by remember { mutableStateOf<String?>(null) }
    var activeAccountId by remember { mutableStateOf<String?>(null) }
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
        remember(liveServer.id, liveAccount.token) {
            E2eeAccount(
                myUserId = liveAccount.id,
                myNickname = liveAccount.nickname,
                secrets = e2eeSecrets,
                namespace = E2eeAccount.namespace(liveServer.baseUrl, liveAccount.id),
                api = ApiClientE2eeApi(ApiClient(liveServer.baseUrl) { liveAccount.token }),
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
    val session: ChatSession? = if (
        liveServer != null && liveAccount != null && liveAccount.isLoggedIn
    ) {
        remember(liveServer.id, liveAccount.token) {
            ChatSession(
                baseUrl = liveServer.baseUrl,
                actor = liveAccount,
                e2ee = liveE2ee,
                cache = chatCache,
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
            ApiClient(liveServer.baseUrl) { liveAccount.token }
        }
    } else {
        null
    }
    // Voice bubbles get their decrypted bytes from the active ChatSession.
    DisposableEffect(session) {
        VoicePlayback.loader = session?.let { s -> { message: Message -> s.loadAttachmentBytes(message) } }
        onDispose { VoicePlayback.loader = null }
    }
    DisposableEffect(Unit) {
        onDispose { voiceRecorder.cancel() }
    }

    val imageLoader: ImageLoader? = if (session == null) {
        null
    } else {
        { attachmentId: String -> session.loadImage(attachmentId) }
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
        when (pending) {
            is PendingCallPermission.Outgoing -> {
                val check = CallPermissions.checkStart(
                    granted = granted,
                    media = pending.media,
                    sdkInt = Build.VERSION.SDK_INT,
                    signalingConnected = callTransport?.isConnected == true,
                )
                if (check.canStart) {
                    callController?.startOutgoing(pending.peerId, pending.peerName, pending.media)
                } else {
                    toast(check.message.ifBlank { "无法发起通话" })
                }
            }

            is PendingCallPermission.Accept -> {
                val cameraGranted = CallPermissions.CAMERA in granted
                if (pending.media == CallMedia.Video && !cameraGranted) {
                    toast("未获得相机权限，已按语音通话接听")
                }
                callController?.acceptIncoming(
                    withVideo = pending.media != CallMedia.Video || cameraGranted,
                )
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
            controller.startOutgoing(peerId, peerDisplayName, media)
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
            controller.acceptIncoming(withVideo = media == CallMedia.Video)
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
                toast("语音消息已加密发送")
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
        bio = ""
        authNickname = account.nickname
        authServerName = displayName(server)
        pendingBaseUrl = server.baseUrl
        pendingServerInfo = null
        authError = null
        backStack.clear()
        screen = Screen.Servers
        tab = 0
        toast("登录状态已失效，请重新输入密码登录")
    }

    fun reportApiError(prefix: String, error: ApiException) {
        val server = activeStored
        val account = activeAccount
        if (error.isUnauthorized && server != null && account != null) {
            handleSessionExpired(server, account)
        } else {
            toast("$prefix：${error.userMessage()}")
        }
    }

    fun loadProfile(server: StoredServer, account: StoredAccount) {
        val profile = profiles.get(server.id, account.id)
        avatarPath = profile.avatarPath
        bio = profile.bio
    }

    /** Refreshes server info / validates the token / checks owner rights. */
    fun refreshActiveServer(server: StoredServer, account: StoredAccount) {
        scope.launch {
            val api = ApiClient(server.baseUrl) { account.token }
            try {
                val info = api.serverInfo()
                serverName = info.name.ifBlank { server.name }
                serverAddress = server.baseUrl
                serverRegistration = info.registration
                serverRetentionDays = info.retentionDays
                serverApiVersion = info.apiVersion
                serverMinClientVersion = info.minClientVersion
                serverFeatures = info.features
                AppLog.serverLabel = info.name.ifBlank { server.baseUrl }
                AppLog.serverVersion = info.version.orEmpty()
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
                api.rooms()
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
            val api = ApiClient(server.baseUrl) { account.token }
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
            serverApiVersion = info.apiVersion
            serverMinClientVersion = info.minClientVersion
            serverFeatures = info.features
            AppLog.serverVersion = info.version.orEmpty()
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
                showInfo(
                    "本设备没有加密密钥",
                    "本设备没有该账号的端到端加密身份密钥，历史密文可能无法解密。\n\n" +
                        "如需恢复加密聊天，请重新登录/注册以生成新的密钥；服务器上的账号与消息不受影响。",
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
                    authError = "无法生成端到端加密身份密钥：${e.message ?: "未知错误"}"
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
                    api.login(rawNickname, password, deviceId, deviceName)
                }
                if (result.token.isBlank()) {
                    throw ApiException("BAD_RESPONSE", "服务器没有返回登录令牌")
                }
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
                if (info != null) serverRetentionDays = info.retentionDays
                if (!hasIdentity) {
                    toast(
                        (if (register) "注册成功，已登录 $resolvedNickname" else "登录成功：$resolvedNickname") +
                            " · E2EE 未启用（本设备没有该账号的身份密钥，仅新注册账号可用）",
                    )
                } else {
                    toast(
                        (if (register) "注册成功，已登录 $resolvedNickname" else "登录成功：$resolvedNickname") +
                            " · 端到端加密已开启",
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
        bio = ""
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
                adminStats = ApiClient(server.baseUrl) { account.token }.adminStats().toView()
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
        chatTitle = if (room.kind == "dm") room.name else "# ${room.name}"
        replyTo = null
        input = ""
        navigateTo(Screen.Chat)
        scope.launch {
            val error = session?.openRoom(room)
            if (error != null) toast("加载消息失败：${error.userMessage()}")
        }
    }

    fun openRow(row: HomeRow) {
        val room = session?.rooms?.firstOrNull { it.id == row.id }
        if (room == null) {
            toast("这个会话已不存在，请点右上角刷新会话列表")
            return
        }
        openRoomObject(room)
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
                val file = profiles.avatarFile(server.id, account.id)
                val saved = withContext(Dispatchers.IO) {
                    runCatching { file.writeBytes(jpeg) }.isSuccess
                }
                if (!saved) {
                    toast("保存头像失败，请检查本机存储空间")
                    return@launch
                }
                profiles.setAvatar(server.id, account.id, file.absolutePath)
                avatarPath = file.absolutePath
                toast("头像已更新（只保存在本机）")
            }

            is MediaResult.Failed -> toast(result.reason)
            MediaResult.Cancelled -> Unit
        }
    }

    fun handleChatImage(result: MediaResult) {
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
                    if (error != null) toast("发送图片失败：${error.userMessage()}")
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
                            if (error != null) toast("发送文件失败：${error.userMessage()}")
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

    fun openScannedAccount(account: com.aegis.chat.net.ScanPayload.AccountLink) {
        val s = session
        if (s == null) {
            scanError = "请先登录服务器，再用好友二维码发起私聊"
            return
        }
        scope.launch {
            val (room, error) = s.openDirectMessage(account.nickname)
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
        newChatOpen = true
        newChatDm = dm
        newChatName = ""
        newChatBusy = false
        newChatError = null
    }

    /** `POST /rooms` or `POST /rooms/dm`, then opens the resulting room. */
    fun submitNewChat() {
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
        toast(if (enabled) "已开启私密聊天（仅本机）" else "已关闭私密聊天")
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
                toast("已邀请 $nickname 加入「${room.name}」")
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
        navigateTo(Screen.GroupInfo)
        scope.launch {
            s.refreshMembers(room.id)
            s.loadJoinRequests()
        }
    }

    fun createGroupNow(name: String, description: String, joinApproval: Boolean) {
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
            if (joined.isJoined && joined.room != null) {
                joinGroupOpen = false
                joinGroupPreview = null
                joinGroupInitialCode = ""
                openRoomObject(joined.room)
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
            if (joined.isJoined && joined.room != null) {
                joinGroupOpen = false
                joinGroupPreview = null
                joinSearchResults = emptyList()
                openRoomObject(joined.room)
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
                transferOwnerError = result.second?.userMessage() ?: "转让服主失败，请重试"
                return@launch
            }
            isOwner = false
            adminStats = null
            adminError = null
            toast("已把服主转让给 ${owner.ownerNickname}")
        }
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
        s.listen()
    }

    // Foreground/background gating for notifications.
    DisposableEffect(session, lifecycleOwner) {
        val s = session
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> s?.appForeground = true
                Lifecycle.Event.ON_STOP -> s?.appForeground = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Mirrors the socket state into the optional realtime-background notification
    // (only when the user enabled the persistent connection in Settings).
    LaunchedEffect(session?.wsConnected) {
        session ?: return@LaunchedEffect
        if (BackgroundSync.isRealtimeEnabled(context)) {
            ConnectionService.updateConnected(context, session.wsConnected)
        }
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
        onArchive = { row -> if (row.id !in archivedIds) archivedIds.add(row.id) },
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
        onOpenE2eeInfo = {
            showInfo(
                "端到端加密（E2EE）",
                "消息在发送前用房间密钥（AES-256-GCM）加密，服务器只保存密文，无法读取内容。\n\n" +
                    "每个房间的密钥按成员公钥（X25519 HPKE）分别包裹后上传，只有对应成员能解开；" +
                    "本设备的身份私钥由 Android Keystore 加密保存在应用私有存储中，" +
                    "不会上传服务器。\n\n" +
                    "成员变化或手动轮换时生成新的 epoch 密钥，旧消息仍用旧 epoch 解密。" +
                    "没有加密元数据的旧消息会标记为“未加密（旧消息）”；无法解密的密文显示“无法解密此消息”，不会崩溃。",
            )
        },
    )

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
        ReadTracker.sortHomeRows(rows)
    } ?: emptyList()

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
        themeLabel = if (monet) "跟随壁纸" else accent.label,
        nightModeLabel = nightMode.label,
        backgroundLabel = chatBackground.label,
        notifications = notificationPrefs,
        nickname = nickname,
        userId = userId,
        bio = bio,
        avatarPath = avatarPath,
        postsLoading = postsLoading,
        postsError = postsError,
        retentionDays = serverRetentionDays,
        roomsLoading = session?.let { it.roomsLoading || !it.roomsLoadedOnce } ?: false,
        roomsError = session?.roomsError,
        e2eeStatus = session?.e2eeStatusLabel(keystoreBacked = e2eeSecrets.keystoreBacked) ?: "",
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
                "Aegis 使用了全新的应用包名，旧版（ChatUI）的本地聊天记录、账号与端到端加密密钥" +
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

    ChatUiTheme(darkTheme = dark, accent = accent, monet = monet) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            AnimatedContent(
                targetState = screen,
                transitionSpec = {
                    val forward = depth(targetState) >= depth(initialState)
                    if (forward) {
                        (slideInHorizontally(tween(280)) { it } + fadeIn(tween(280))) togetherWith
                            (slideOutHorizontally(tween(280)) { -it / 4 } + fadeOut(tween(180)))
                    } else {
                        (slideInHorizontally(tween(280)) { -it / 4 } + fadeIn(tween(280))) togetherWith
                            (slideOutHorizontally(tween(280)) { it } + fadeOut(tween(180)))
                    }
                },
                label = "screen",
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
                        onServerSettings = { server ->
                            openServerSettings(server.id)
                        },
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

                    Screen.Home -> HomeScreen(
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

                    Screen.Chat -> {
                        val room = session?.activeRoom
                        val s = session
                        val dmPeer = if (room?.kind == "dm") {
                            room.members.firstOrNull { it.id != userId } ?: room.members.firstOrNull()
                        } else {
                            null
                        }
                        ChatScreen(
                            title = room?.let { r ->
                                if (r.kind == "dm" || r.kind == "group") r.name else "# ${r.name}"
                            } ?: chatTitle,
                            isChannel = room?.kind != "dm",
                            typing = false,
                            memberCount = room?.members?.size ?: 0,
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
                            // invite links, approvals). Hidden for DMs.
                            onOpenGroupInfo = if (room != null && room.isManaged) {
                                { openGroupInfo() }
                            } else {
                                null
                            },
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
                                    val error = if (active != null && s.messages.isEmpty()) {
                                        s.openRoom(active)
                                    } else {
                                        s.loadMoreHistory()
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
                                    s?.retry(id)?.let { toast("重试失败：${it.userMessage()}") }
                                }
                            },
                            onInput = { input = it },
                            onSend = send@{
                                val text = input.trim()
                                if (text.isEmpty() || s == null) return@send
                                val quoted = replyTo
                                input = ""
                                replyTo = null
                                scope.launch {
                                    s.send(text, quoted?.id)?.let { toast("发送失败：${it.userMessage()}") }
                                }
                            },
                            onPickGallery = { media.pickPhoto { result -> handleChatImage(result) } },
                            onTakePhoto = { media.takePhoto { result -> handleChatImage(result) } },
                            onPickFile = { media.pickFile { result -> handleChatFile(result) } },
                            loadImage = imageLoader,
                            loadMessageImage = s?.let { chat ->
                                { message: Message -> chat.loadAttachmentImage(message) }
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
                                navigateBack()
                            },
                            onInvite = {
                                inviteServerId = activeServerId
                                overlay = "invite"
                            },
                            onDeleteMessage = { id, forEveryone ->
                                scope.launch {
                                    val error = s?.deleteMessage(id, forEveryone)
                                    if (error != null) {
                                        toast(error.userMessage())
                                    } else {
                                        toast(if (forEveryone) "已为所有人删除" else "已删除（仅为你）")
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
                    }

                    Screen.Blacklist -> BlocklistScreen(
                        blocked = session?.blockedUsers.orEmpty(),
                        busy = friendListBusy,
                        error = friendListError,
                        onUnblock = { user -> unblockFriendByNickname(user.nickname) },
                        onBack = { navigateBack() },
                    )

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
                    )

                    Screen.Archive -> ArchiveScreen(
                        rows = roomRows.filter { it.id in archivedIds },
                        onBack = { navigateBack() },
                        onOpen = ::openRow,
                        onUnarchive = { row -> archivedIds.remove(row.id) },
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
                        )
                    }

                    Screen.About -> AboutScreen(
                        onBack = { navigateBack() },
                        serverVersion = AppLog.serverVersion,
                        serverName = serverName,
                    )

                    Screen.EditProfile -> EditProfileScreen(
                        nickname = nickname,
                        bio = bio,
                        avatarPath = avatarPath,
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
                        onToggleMonet = { monet = it },
                        onSelect = { selected ->
                            accent = selected
                            monet = false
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

                    Screen.AddFriend -> FriendRequestComposerScreen(
                        busy = addFriendBusy,
                        error = addFriendError,
                        notice = addFriendNotice,
                        onBack = { navigateBack() },
                        onSend = { target, message -> sendFriendRequestNow(target, message) },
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
                                deleted = friend.deleted,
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
                            bio = ""
                        }
                        leaveTargetId = null
                        toast("已退出「${displayName(stored)}」，本机数据已删除")
                    },
                )
            }
        }

        when (overlay) {
            "invite" -> {
                val inviteServer = storedServers.firstOrNull {
                    it.id == (inviteServerId ?: activeServerId)
                }
                ServerInviteSheet(
                    onDismiss = { overlay = null },
                    serverName = inviteServer?.name ?: serverName,
                    inviteLink = inviteServer?.let { server ->
                        "chatui://join?server=" + Uri.encode(server.baseUrl)
                    } ?: "",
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
    val subtitle = when {
        preview != null -> "${preview.displaySender}：${preview.summary}"
        direct -> "私聊 · ${members.size} 人"
        kind == "group" -> "群聊 · ${members.size} 人"
        else -> "频道 · ${members.size} 人"
    }
    return HomeRow(
        id = id,
        channel = !direct,
        title = name,
        preview = subtitle,
        time = preview?.time.orEmpty(),
        unread = unread,
        color = identityColor(colorKey),
        initial = name.take(1).ifBlank { "?" },
        kind = kind,
        muted = muted,
        online = online,
        lastMessageAtMillis = preview?.createdAtMillis ?: 0L,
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
    detail = lastSeen?.let { "最近活跃：${formatServerTime(it)}" } ?: "最近活跃时间未知",
    role = if (current) "当前设备" else "已授权",
    phone = !name.contains("PC", true) &&
        !name.contains("Windows", true) &&
        !name.contains("Mac", true) &&
        !name.contains("笔记本", true),
    current = current,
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
