package com.aegis.chat.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoDelete
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aegis.chat.data.Friend
import com.aegis.chat.data.Post
import com.aegis.chat.i18n.LocalStrings
import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.net.UserProfileDto
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// ---------------------------------------------------------------------------
// Per-friend local preferences (private chat + auto-delete). These never go to
// the server: they only affect how this device presents/retains the DM.
// ---------------------------------------------------------------------------

object FriendLocalPrefs {

    const val AUTO_DELETE_OFF = "关闭"
    const val PRIVATE_CHAT = "privateChat"
    const val AUTO_DELETE = "autoDelete"

    private const val PREFS_NAME = "chatui_friend_prefs"

    private var appContext: Context? = null
    private var prefs: android.content.SharedPreferences? = null

    /** Bumped on every write so Compose readers recompose. */
    var revision by mutableStateOf(0)
        private set

    fun attach(context: Context) {
        val app = context.applicationContext
        if (appContext === app) return
        appContext = app
        prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        revision += 1
    }

    /** True when private chat was enabled locally for [nickname]. */
    fun privateChat(nickname: String): Boolean {
        val ignored = revision
        return prefs?.getBoolean("$nickname:$PRIVATE_CHAT", false) ?: false
    }

    /** One of 关闭 / 1 天 / 7 天 / 30 天 (local only). */
    fun autoDelete(nickname: String): String {
        val ignored = revision
        return prefs?.getString("$nickname:$AUTO_DELETE", AUTO_DELETE_OFF) ?: AUTO_DELETE_OFF
    }

    fun setPrivateChat(context: Context, nickname: String, enabled: Boolean) {
        attach(context)
        prefs?.edit()?.putBoolean("$nickname:$PRIVATE_CHAT", enabled)?.apply()
        revision += 1
    }

    fun setAutoDelete(context: Context, nickname: String, value: String) {
        attach(context)
        prefs?.edit()?.putString("$nickname:$AUTO_DELETE", value)?.apply()
        revision += 1
    }

    /** Removes all local preferences for a friend (used when deleting them). */
    fun clear(context: Context, nickname: String) {
        attach(context)
        prefs?.edit()
            ?.remove("$nickname:$PRIVATE_CHAT")
            ?.remove("$nickname:$AUTO_DELETE")
            ?.apply()
        revision += 1
    }
}

// ---------------------------------------------------------------------------
// Member profile shown from the contacts tab. Everything on this page is real
// server data: the account profile (`GET /users/:nickname` — avatar, bio, join
// date, presence), the server post timeline, and the room/remark data the host
// already holds. The actions are real too: open the DM (`POST /rooms/dm`) or
// share the account's QR payload.
// ---------------------------------------------------------------------------

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun FriendProfileScreen(
    friend: Friend,
    posts: List<Post>,
    onBack: () -> Unit,
    onMessage: () -> Unit,
    onShare: () -> Unit,
    onServerInfo: () -> Unit = {},
    serverName: String = "",
    loadImage: ImageLoader? = null,
    /** 1:1 voice call entry; null hides the button. */
    onVoiceCall: (() -> Unit)? = null,
    /** 1:1 video call entry; null hides the button. */
    onVideoCall: (() -> Unit)? = null,
    /** True while another call is dialing/ringing/active. */
    callBusy: Boolean = false,
    /** True when this account is on the current user's block list. */
    isBlocked: Boolean = false,
    /** Delete the friendship (both directions); null hides the action. */
    onDeleteFriend: (() -> Unit)? = null,
    /** 清空与这位好友的聊天记录（服务端一起删）；null 时隐藏。 */
    onClearHistory: (() -> Unit)? = null,
    /** Block this account; null hides the action. */
    onBlock: (() -> Unit)? = null,
    /** Unblock this account (shown when [isBlocked]); null hides the action. */
    onUnblock: (() -> Unit)? = null,
    /** Disables the destructive actions while a request is in flight. */
    friendActionBusy: Boolean = false,
    /** Opens the ⋮ friend-settings page; null hides it (non-friend members). */
    onOpenSettings: (() -> Unit)? = null,
    /** Saves the remark straight from this page (`PATCH /friends/:nickname`). */
    onSaveRemark: ((String) -> Unit)? = null,
    remarkBusy: Boolean = false,
    remarkError: String? = null,
    /** Bumped by the host after a successful save so the dialog closes. */
    remarkSavedVersion: Int = 0,
    /** True when this account was deleted: grey title, no DM/call/block actions. */
    deleted: Boolean = false,
    /**
     * Live profile of this account (`GET /users/:nickname`): bio, avatar,
     * account creation time and presence. Null until the host has an answer, so
     * the page falls back to the list row data instead of showing fake values.
     */
    profile: UserProfileDto? = null,
    /** True while the host is fetching [profile] (renders one skeleton line). */
    profileLoading: Boolean = false,
    /** Set by the host when the fetch failed; renders as "<原因> · 重试". */
    profileError: String? = null,
    /** Retries `GET /users/:nickname`; null makes the retry pill inert. */
    onRetryProfile: (() -> Unit)? = null,
) {
    val s = LocalStrings.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var viewedImage by remember { mutableStateOf<ImageBitmap?>(null) }
    var confirmAction by remember { mutableStateOf<String?>(null) }
    var editRemarkOpen by remember { mutableStateOf(false) }
    // Real avatar bytes: the upload id goes through the same authenticated
    // image loader the chat bubbles use, so no extra networking code is needed.
    val avatarKey = profile?.avatarId?.takeIf { it.isNotBlank() }
        ?: profile?.avatarUrl?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    var avatarBitmap by remember(avatarKey) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(avatarKey) {
        avatarBitmap = if (avatarKey == null) null else loadImage?.invoke(avatarKey)
    }

    LaunchedEffect(remarkSavedVersion) {
        if (remarkSavedVersion > 0) editRemarkOpen = false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = s.commonBack)
                    }
                },
                actions = {
                    // WeChat-style "⋮": only accepted friends get the settings page.
                    if (onOpenSettings != null) {
                        IconButton(onClick = onOpenSettings) {
                            Icon(Icons.Filled.MoreHoriz, contentDescription = s.scrFriendSettings)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(16.dp))
            ProfileAvatarImage(
                bitmap = avatarBitmap,
                initial = friend.initial,
                color = if (deleted) Color(0xFF9E9E9E) else friend.color,
                size = 96.dp,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                friend.remark.ifBlank { friend.name },
                style = MaterialTheme.typography.headlineSmall,
                color = if (deleted) Color(0xFF9E9E9E) else Color.Unspecified,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            if (friend.remark.isNotBlank() && friend.remark != friend.name) {
                Text(
                    s.friendNicknameLabel(friend.name),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(4.dp))
            ProfilePresenceLine(
                profile = profile,
                loading = profileLoading,
                deleted = deleted,
                fallbackStatus = friend.status,
            )
            Spacer(Modifier.height(10.dp))
            ProfileBioLine(profile = profile, loading = profileLoading)
            Spacer(Modifier.height(6.dp))
            ProfileJoinedLine(profile = profile, loading = profileLoading)
            val errorText = profileError
            if (errorText != null && !deleted) {
                Spacer(Modifier.height(10.dp))
                ProfileRetryRow(message = errorText, onRetry = onRetryProfile)
            }
            Spacer(Modifier.height(20.dp))
            if (deleted) {
                InfoCard(
                    icon = Icons.Filled.Person,
                    title = s.friendAccountDeleted,
                    text = s.friendAccountDeletedNote,
                    container = MaterialTheme.colorScheme.surfaceContainerLow,
                    content = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(16.dp))
            } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FriendAction(s.friendMessage, Icons.Filled.Chat, Modifier.weight(1f), onMessage)
                FriendAction(s.friendShareCard, Icons.Filled.Share, Modifier.weight(1f), onShare)
                FriendAction(
                    s.friendCopyId,
                    Icons.Filled.ContentCopy,
                    Modifier.weight(1f),
                ) {
                    // 有注册顺序数字 ID 就复制它（对方核对身份用）；旧服务器没这个
                    // 字段时退回内部主键，行为和以前一致。
                    val uid = profile?.uid
                    if (uid != null) {
                        clipboard.setText(AnnotatedString(uid.toString()))
                        Toast.makeText(context, s.profileIdCopied, Toast.LENGTH_SHORT).show()
                    } else {
                        clipboard.setText(AnnotatedString(friend.id))
                        Toast.makeText(context, s.friendIdCopied, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            if (onVoiceCall != null || onVideoCall != null) {
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (onVoiceCall != null) {
                        FriendAction(
                            s.chatVoiceCall,
                            Icons.Filled.Call,
                            Modifier.weight(1f),
                            onClick = { if (!callBusy) onVoiceCall() },
                        )
                    }
                    if (onVideoCall != null) {
                        FriendAction(
                            s.chatVideoCall,
                            Icons.Filled.Videocam,
                            Modifier.weight(1f),
                            onClick = { if (!callBusy) onVideoCall() },
                        )
                    }
                }
            }
            }
            Spacer(Modifier.height(16.dp))
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            ) {
                Column {
                    SettingRow(
                        icon = Icons.Filled.Edit,
                        title = s.friendRemark,
                        subtitle = friend.remark.ifBlank { s.friendRemarkUnset },
                        onClick = {
                            when {
                                onSaveRemark != null -> editRemarkOpen = true
                                onOpenSettings != null -> onOpenSettings.invoke()
                                else -> {
                                    clipboard.setText(AnnotatedString(friend.name))
                                    Toast.makeText(context, s.friendNicknameCopied, Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                    )
                    SettingRow(
                        icon = Icons.Filled.Person,
                        title = s.commonNickname,
                        subtitle = friend.name.ifBlank { "—" },
                        // Read-only: a friend's nickname is chosen by that account.
                        onClick = {
                            clipboard.setText(AnnotatedString(friend.name))
                            Toast.makeText(context, s.friendNicknameCopiedReadOnly, Toast.LENGTH_SHORT).show()
                        },
                        trailing = {},
                    )
                    // 对方的注册顺序数字 ID：只在这个资料页出现（用于核对身份），
                    // 通讯录/群成员/搜索/气泡里一律不显示。已注销账号和旧服务器
                    // （没有 uid 字段）都整行隐藏。
                    profile?.uid?.takeIf { !deleted }?.let { profileUid ->
                        SettingRow(
                            icon = Icons.Filled.Person,
                            title = "ID",
                            subtitle = s.friendUidHint(profileUid.toString()),
                            onClick = {
                                clipboard.setText(AnnotatedString(profileUid.toString()))
                                Toast.makeText(context, s.profileIdCopied, Toast.LENGTH_SHORT).show()
                            },
                            trailing = {
                                IconButton(
                                    onClick = {
                                        clipboard.setText(AnnotatedString(profileUid.toString()))
                                        Toast.makeText(context, s.profileIdCopied, Toast.LENGTH_SHORT).show()
                                    },
                                ) {
                                    Icon(
                                        Icons.Filled.ContentCopy,
                                        contentDescription = s.commonCopy,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            },
                        )
                    }
                    SettingRow(
                        icon = Icons.Filled.Lock,
                        title = s.friendServer,
                        subtitle = serverName.ifBlank { s.serverQrCurrentServer },
                        onClick = onServerInfo,
                    )
                    if (onDeleteFriend != null || onBlock != null || onUnblock != null) {
                        if (isBlocked) {
                            SettingRow(
                                icon = Icons.Filled.LockOpen,
                                title = s.friendBlockedHere,
                                subtitle = s.friendBlockedHereSub,
                                onClick = { if (!friendActionBusy) onUnblock?.invoke() },
                            )
                        } else if (onBlock != null) {
                            SettingRow(
                                icon = Icons.Filled.Block,
                                title = s.friendBlockThisUser,
                                subtitle = s.friendBlockThisUserSub,
                                danger = true,
                                onClick = { if (!friendActionBusy) confirmAction = "block" },
                            )
                        }
                        if (onClearHistory != null) {
                            SettingRow(
                                icon = Icons.Filled.AutoDelete,
                                title = "清除聊天记录",
                                subtitle = "同时删除服务器上的聊天记录，双方都看不到",
                                danger = true,
                                onClick = { if (!friendActionBusy) confirmAction = "clearHistory" },
                            )
                        }
                        if (onDeleteFriend != null) {
                            SettingRow(
                                icon = Icons.Filled.PersonRemove,
                                title = s.friendDeleteFriend,
                                subtitle = s.friendDeleteFriendSub,
                                danger = true,
                                onClick = { if (!friendActionBusy) confirmAction = "delete" },
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TagPill(s.friendPosts)
                Spacer(Modifier.size(8.dp))
                Text(
                    s.friendPostsFromServer,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))
            if (posts.isEmpty()) {
                Text(
                    s.friendNoPosts,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(vertical = 32.dp),
                )
            } else {
                posts.forEach { post ->
                    PostCard(
                        post = post,
                        canManage = false,
                        loadImage = loadImage,
                        onArchive = {},
                        onRestore = {},
                        onDelete = {},
                        onOpenImage = { viewedImage = it },
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    viewedImage?.let { image ->
        FullScreenImageDialog(image = image, onDismiss = { viewedImage = null })
    }
    confirmAction?.let { action ->
        val deleting = action == "delete"
        val clearing = action == "clearHistory"
        AlertDialog(
            onDismissRequest = { if (!friendActionBusy) confirmAction = null },
            title = {
                Text(
                    when {
                        clearing -> "清除聊天记录"
                        deleting -> s.friendDeleteFriend
                        else -> s.friendBlockUserTitle
                    },
                )
            },
            text = {
                Text(
                    when {
                        clearing -> "会同时删除服务器上你和「${friend.name}」的全部聊天记录，双方都看不到，且无法恢复。"
                        deleting -> s.friendDeleteConfirm(friend.name)
                        else -> s.friendBlockConfirm(friend.name)
                    },
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !friendActionBusy,
                    onClick = {
                        confirmAction = null
                        when {
                            clearing -> onClearHistory?.invoke()
                            deleting -> onDeleteFriend?.invoke()
                            else -> onBlock?.invoke()
                        }
                    },
                ) {
                    Text(
                        if (clearing || deleting) s.commonDelete else s.friendBlockAction,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(enabled = !friendActionBusy, onClick = { confirmAction = null }) {
                    Text(s.commonCancel)
                }
            },
        )
    }

    if (editRemarkOpen && onSaveRemark != null) {
        EditFriendRemarkDialog(
            nickname = friend.name,
            current = friend.remark,
            busy = remarkBusy,
            error = remarkError,
            onSave = { value -> onSaveRemark.invoke(value) },
            onDismiss = { if (!remarkBusy) editRemarkOpen = false },
        )
    }
}

@Composable
private fun FriendAction(
    label: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text(label, style = MaterialTheme.typography.labelMedium)
        }
    }
}

/**
 * WeChat-style friend settings page, opened from the ⋮ on [FriendProfileScreen].
 * Remark changes hit `PATCH /friends/:nickname`; private chat and auto-delete are
 * local switches persisted by [FriendLocalPrefs]; block/unblock and delete go
 * through the real `/blocks` and `/friends` endpoints.
 */
@Composable
fun FriendSettingsScreen(
    friend: Friend,
    remark: String,
    privateChat: Boolean,
    autoDelete: String,
    isBlocked: Boolean,
    busy: Boolean = false,
    error: String? = null,
    /** Bumped by the host after a successful remark save so the dialog closes. */
    remarkSavedVersion: Int = 0,
    onBack: () -> Unit,
    onSaveRemark: (String) -> Unit,
    onTogglePrivateChat: (Boolean) -> Unit,
    onAutoDeleteChange: (String) -> Unit,
    onShare: () -> Unit,
    onBlock: (() -> Unit)? = null,
    onUnblock: (() -> Unit)? = null,
    onDeleteFriend: (() -> Unit)? = null,
) {
    var editRemarkOpen by remember { mutableStateOf(false) }
    val s = LocalStrings.current
    var confirmBlock by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val displayName = remark.ifBlank { friend.name }

    LaunchedEffect(remarkSavedVersion) {
        if (remarkSavedVersion > 0) editRemarkOpen = false
    }

    Scaffold(
        topBar = { AppTopBar(s.scrFriendSettings, displayName, onBack = onBack) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DirectoryAvatar(
                    userId = friend.id,
                    nickname = friend.name,
                    initial = friend.initial,
                    color = friend.color,
                    size = 52.dp,
                    corner = 18.dp,
                )
                Column(Modifier.weight(1f)) {
                    Text(displayName, style = MaterialTheme.typography.titleMedium)
                    Text(
                        s.friendNicknameLabel(friend.name),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            SettingRow(
                icon = Icons.Filled.Edit,
                title = s.friendEditContact,
                subtitle = if (remark.isBlank()) s.friendRemarkNotSet else s.friendRemarkLabel(remark),
                onClick = { if (!busy) editRemarkOpen = true },
            )
            SettingRow(
                icon = Icons.Filled.Share,
                title = s.friendShareContact,
                subtitle = s.friendQrOrLink,
                onClick = onShare,
            )
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            // 私密聊天暂时下线（入口隐藏）：这一行是好友设置页里最后一条用户可见的
            // 私密聊天入口，连同它**自己的分隔线**一起藏，藏掉之后上面那条分隔线
            // 正好接住下面的「加入黑名单」，不会留下两条相邻分隔线（空分组/空标题
            // 的旧坑就是只藏内容、不藏容器留下的）。
            // 恢复：`SECRET_CHAT_VISIBLE = true`（见 ui/SecretChatUi.kt）。
            if (SECRET_CHAT_VISIBLE) {
                SwitchSettingRow(
                    icon = Icons.Filled.Lock,
                    title = s.friendEnableSecretChat,
                    subtitle = s.friendEnableSecretChatSub,
                    checked = privateChat,
                    onCheckedChange = onTogglePrivateChat,
                )
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
            }
            if (isBlocked) {
                SwitchSettingRow(
                    icon = Icons.Filled.Block,
                    title = s.friendBlockedHere,
                    subtitle = s.friendBlockedSwitchSub,
                    checked = true,
                    onCheckedChange = { checked -> if (!checked && !busy) onUnblock?.invoke() },
                )
            } else if (onBlock != null) {
                SettingRow(
                    icon = Icons.Filled.Block,
                    title = s.friendBlockSwitch,
                    subtitle = s.friendBlockSwitchSub,
                    danger = true,
                    onClick = { if (!busy) confirmBlock = true },
                )
            }
            if (onDeleteFriend != null) {
                SettingRow(
                    icon = Icons.Filled.PersonRemove,
                    title = s.friendDeleteFriend,
                    subtitle = s.friendDeleteSwitchSub,
                    danger = true,
                    onClick = { if (!busy) confirmDelete = true },
                )
            }
            if (busy) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(s.friendSaving, style = MaterialTheme.typography.bodySmall)
                }
            }
            error?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            Text(
                s.friendSaveNote,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
    }

    if (editRemarkOpen) {
        EditFriendRemarkDialog(
            nickname = friend.name,
            current = remark,
            busy = busy,
            error = error,
            onSave = { value -> onSaveRemark(value) },
            onDismiss = { if (!busy) editRemarkOpen = false },
        )
    }

    if (confirmBlock) {
        AlertDialog(
            onDismissRequest = { confirmBlock = false },
            title = { Text(s.friendBlockTitle) },
            text = { Text(s.friendBlockConfirm(friend.name)) },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        confirmBlock = false
                        onBlock?.invoke()
                    },
                ) { Text(s.friendBlock, color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmBlock = false }) { Text(s.commonCancel) } },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(s.friendDeleteFriend) },
            text = {
                Text(s.friendDeleteConfirm(friend.name))
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        confirmDelete = false
                        onDeleteFriend?.invoke()
                    },
                ) { Text(s.commonDelete, color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(s.commonCancel) } },
        )
    }
}

@Composable
private fun SwitchSettingRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

// ---------------------------------------------------------------------------
// Friend/member profile header: real avatar, signature, join date, presence.
// Every block degrades to something honest when the profile is missing, so an
// older backend or a failed request never shows invented text.
// ---------------------------------------------------------------------------

/** [bitmap] (the server avatar) when available, else the initial circle. */
@Composable
private fun ProfileAvatarImage(
    bitmap: ImageBitmap?,
    initial: String,
    color: Color,
    size: Dp,
) {
    val s = LocalStrings.current
    if (bitmap == null) {
        AvatarCircle(initial, color, size)
        return
    }
    Image(
        bitmap = bitmap,
        contentDescription = s.friendAvatar,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .size(size)
            .clip(CircleShape),
    )
}

/** Online dot + "在线" / "最近在线 …"; falls back to the list row's status. */
@Composable
private fun ProfilePresenceLine(
    profile: UserProfileDto?,
    loading: Boolean,
    deleted: Boolean,
    fallbackStatus: String,
) {
    val s = LocalStrings.current
    if (deleted) {
        Text(
            s.friendAccountDeleted,
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFF9E9E9E),
        )
        return
    }
    if (profile == null) {
        if (loading) {
            SkeletonBar(width = 84.dp)
        } else {
            Text(
                fallbackStatus.ifBlank { s.homeSameServerMembers },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        StatusDot(online = profile.online)
        Text(
            if (profile.online) s.commonOnline else lastSeenLabel(profile.lastSeenAt, s),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The signature; one restrained line when the account has not written one. */
@Composable
private fun ProfileBioLine(profile: UserProfileDto?, loading: Boolean) {
    if (profile == null) {
        if (loading) SkeletonBar(width = 168.dp)
        return
    }
    val s = LocalStrings.current
    val bio = profile.bio.trim()
    Text(
        text = if (bio.isEmpty()) s.friendNoSignature else bio,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp),
    )
}

/** "加入于 2026-10-26" (account createdAt); hidden when the server omits it. */
@Composable
private fun ProfileJoinedLine(profile: UserProfileDto?, loading: Boolean) {
    if (profile == null) {
        if (loading) SkeletonBar(width = 112.dp, height = 10.dp)
        return
    }
    val s = LocalStrings.current
    val joined = joinDateLabel(profile.createdAt) ?: return
    Text(
        s.friendJoined(joined),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * The single inline failure affordance — no dialog, no toast spam. Tapping it
 * re-runs the profile request; a null [onRetry] simply makes it inert.
 */
@Composable
private fun ProfileRetryRow(message: String, onRetry: (() -> Unit)?) {
    val s = LocalStrings.current
    Surface(
        onClick = { onRetry?.invoke() },
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                Icons.Filled.Refresh,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(14.dp),
            )
            Text(
                s.friendRetryWith(message),
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

/** Neutral placeholder while the profile request is in flight. */
@Composable
private fun SkeletonBar(width: Dp, height: Dp = 12.dp) {
    Box(
        modifier = Modifier
            .size(width = width, height = height)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape),
    )
}

private val PROFILE_TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val PROFILE_MONTH_DAY_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd")
private val PROFILE_DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

/** `2026-10-26` for an ISO-8601 account timestamp; null when unparsable. */
private fun joinDateLabel(iso: String?): String? {
    if (iso.isNullOrBlank()) return null
    val moment = parseIsoOrNull(iso) ?: return null
    return moment.atZone(ZoneId.systemDefault()).toLocalDate().format(PROFILE_DATE_FORMAT)
}

/**
 * "在线" is rendered by the caller; this is the offline variant:
 * 最近在线 刚刚 / X 分钟前 / 今天 HH:mm / 昨天 HH:mm / MM-dd / yyyy-MM-dd.
 */
private fun lastSeenLabel(iso: String?, strings: Strings = stringsNow()): String {
    if (iso.isNullOrBlank()) return strings.commonOffline
    val moment = parseIsoOrNull(iso) ?: return strings.commonOffline
    val zone = ZoneId.systemDefault()
    val now = Instant.now()
    val minutes = java.time.Duration.between(moment, now).toMinutes()
    if (minutes < 60) {
        return if (minutes < 1) {
            strings.friendLastSeenJustNow
        } else {
            strings.friendLastSeenMinutes(minutes.toInt())
        }
    }
    val seenAt = moment.atZone(zone)
    val day = seenAt.toLocalDate()
    val time = seenAt.toLocalTime().format(PROFILE_TIME_FORMAT)
    val today = LocalDate.now(zone)
    return when (day) {
        today -> strings.friendLastSeenToday(time)
        today.minusDays(1) -> strings.friendLastSeenYesterday(time)
        else -> strings.friendLastSeenDate(
            if (day.year == today.year) {
                day.format(PROFILE_MONTH_DAY_FORMAT)
            } else {
                day.format(PROFILE_DATE_FORMAT)
            },
        )
    }
}

/** Tolerant ISO-8601 parser: `…Z`, an offset, or a bare local date-time. */
private fun parseIsoOrNull(iso: String): Instant? = try {
    Instant.parse(iso)
} catch (_: Exception) {
    try {
        java.time.OffsetDateTime.parse(iso).toInstant()
    } catch (_: Exception) {
        try {
            java.time.LocalDateTime.parse(iso).atZone(ZoneId.systemDefault()).toInstant()
        } catch (_: Exception) {
            null
        }
    }
}
