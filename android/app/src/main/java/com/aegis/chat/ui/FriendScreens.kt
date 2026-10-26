package com.aegis.chat.ui

import android.content.Context
import android.widget.Toast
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aegis.chat.data.Friend
import com.aegis.chat.data.Post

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
// server data (room membership + the server post timeline); the actions are
// real too: open the DM (`POST /rooms/dm`) or share the account's QR payload.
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
    serverName: String = "当前服务器",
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
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var viewedImage by remember { mutableStateOf<ImageBitmap?>(null) }
    var confirmAction by remember { mutableStateOf<String?>(null) }
    var editRemarkOpen by remember { mutableStateOf(false) }

    LaunchedEffect(remarkSavedVersion) {
        if (remarkSavedVersion > 0) editRemarkOpen = false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    // WeChat-style "⋮": only accepted friends get the settings page.
                    if (onOpenSettings != null) {
                        IconButton(onClick = onOpenSettings) {
                            Icon(Icons.Filled.MoreHoriz, contentDescription = "好友设置")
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
            AvatarCircle(
                friend.initial,
                if (deleted) Color(0xFF9E9E9E) else friend.color,
                size = 96.dp,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                friend.remark.ifBlank { friend.name },
                style = MaterialTheme.typography.headlineSmall,
                color = if (deleted) Color(0xFF9E9E9E) else Color.Unspecified,
            )
            if (friend.remark.isNotBlank() && friend.remark != friend.name) {
                Text(
                    "昵称：${friend.name}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                if (deleted) "账户已注销" else friend.status.ifBlank { "同服务器成员" },
                style = MaterialTheme.typography.bodySmall,
                color = if (deleted) Color(0xFF9E9E9E) else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(20.dp))
            if (deleted) {
                InfoCard(
                    icon = Icons.Filled.Person,
                    title = "账户已注销",
                    text = "该账户已注销，无法发送消息、添加好友或发起通话；历史消息里的发送者昵称保持不变。",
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
                FriendAction("发消息", Icons.Filled.Chat, Modifier.weight(1f), onMessage)
                FriendAction("分享名片", Icons.Filled.Share, Modifier.weight(1f), onShare)
                FriendAction(
                    "复制 ID",
                    Icons.Filled.ContentCopy,
                    Modifier.weight(1f),
                ) {
                    clipboard.setText(AnnotatedString(friend.id))
                    Toast.makeText(context, "匿名 ID 已复制", Toast.LENGTH_SHORT).show()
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
                            "语音通话",
                            Icons.Filled.Call,
                            Modifier.weight(1f),
                            onClick = { if (!callBusy) onVoiceCall() },
                        )
                    }
                    if (onVideoCall != null) {
                        FriendAction(
                            "视频通话",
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
                        title = "备注",
                        subtitle = friend.remark.ifBlank { "未设置 · 点击修改" },
                        onClick = {
                            when {
                                onSaveRemark != null -> editRemarkOpen = true
                                onOpenSettings != null -> onOpenSettings.invoke()
                                else -> {
                                    clipboard.setText(AnnotatedString(friend.name))
                                    Toast.makeText(context, "昵称已复制", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                    )
                    SettingRow(
                        icon = Icons.Filled.Person,
                        title = "昵称",
                        subtitle = friend.name.ifBlank { "—" },
                        // Read-only: a friend's nickname is chosen by that account.
                        onClick = {
                            clipboard.setText(AnnotatedString(friend.name))
                            Toast.makeText(context, "昵称已复制（只读）", Toast.LENGTH_SHORT).show()
                        },
                        trailing = {},
                    )
                    SettingRow(
                        icon = Icons.Filled.Person,
                        title = "匿名 ID",
                        subtitle = friend.id.ifBlank { "—" },
                        onClick = {
                            clipboard.setText(AnnotatedString(friend.id))
                            Toast.makeText(context, "匿名 ID 已复制", Toast.LENGTH_SHORT).show()
                        },
                        trailing = {
                            IconButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(friend.id))
                                    Toast.makeText(context, "匿名 ID 已复制", Toast.LENGTH_SHORT).show()
                                },
                            ) {
                                Icon(
                                    Icons.Filled.ContentCopy,
                                    contentDescription = "复制",
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        },
                    )
                    SettingRow(
                        icon = Icons.Filled.Lock,
                        title = "所在服务器",
                        subtitle = serverName,
                        onClick = onServerInfo,
                    )
                    if (onDeleteFriend != null || onBlock != null || onUnblock != null) {
                        if (isBlocked) {
                            SettingRow(
                                icon = Icons.Filled.LockOpen,
                                title = "已拉黑此用户",
                                subtitle = "对方无法给你发消息 · 点此解除拉黑",
                                onClick = { if (!friendActionBusy) onUnblock?.invoke() },
                            )
                        } else if (onBlock != null) {
                            SettingRow(
                                icon = Icons.Filled.Block,
                                title = "拉黑此用户",
                                subtitle = "拉黑后对方无法给你发消息",
                                danger = true,
                                onClick = { if (!friendActionBusy) confirmAction = "block" },
                            )
                        }
                        if (onDeleteFriend != null) {
                            SettingRow(
                                icon = Icons.Filled.PersonRemove,
                                title = "删除好友",
                                subtitle = "解除双方好友关系（聊天记录不受影响）",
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
                TagPill("动态")
                Spacer(Modifier.size(8.dp))
                Text(
                    "来自服务器公共时间线",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))
            if (posts.isEmpty()) {
                Text(
                    "TA 还没有发布动态",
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
        AlertDialog(
            onDismissRequest = { if (!friendActionBusy) confirmAction = null },
            title = { Text(if (deleting) "删除好友" else "拉黑用户") },
            text = {
                Text(
                    if (deleting) {
                        "确定删除好友 ${friend.name}？删除后双方的好友关系解除，" +
                            "对方不会再出现在通讯录里（已存在的聊天记录不受影响）。"
                    } else {
                        "确定拉黑 ${friend.name}？拉黑后对方无法给你发消息，" +
                            "你也无法再给对方发送好友申请。"
                    },
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !friendActionBusy,
                    onClick = {
                        confirmAction = null
                        if (deleting) onDeleteFriend?.invoke() else onBlock?.invoke()
                    },
                ) { Text(if (deleting) "删除" else "拉黑", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(enabled = !friendActionBusy, onClick = { confirmAction = null }) {
                    Text("取消")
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
    var autoDeleteOpen by remember { mutableStateOf(false) }
    var confirmBlock by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val displayName = remark.ifBlank { friend.name }

    LaunchedEffect(remarkSavedVersion) {
        if (remarkSavedVersion > 0) editRemarkOpen = false
    }

    Scaffold(
        topBar = { AppTopBar("好友设置", displayName, onBack = onBack) },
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
                AvatarCircle(friend.initial, friend.color, size = 52.dp)
                Column(Modifier.weight(1f)) {
                    Text(displayName, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "昵称：${friend.name}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            SettingRow(
                icon = Icons.Filled.Edit,
                title = "编辑联系人信息",
                subtitle = if (remark.isBlank()) "未设置备注" else "备注：$remark",
                onClick = { if (!busy) editRemarkOpen = true },
            )
            SettingRow(
                icon = Icons.Filled.Share,
                title = "分享联系人",
                subtitle = "二维码 / 链接",
                onClick = onShare,
            )
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            SwitchSettingRow(
                icon = Icons.Filled.Lock,
                title = "开启私密聊天",
                subtitle = "聊天页标记为私密会话（本机开关，仅在本设备生效）",
                checked = privateChat,
                onCheckedChange = onTogglePrivateChat,
            )
            SettingRow(
                icon = Icons.Filled.AutoDelete,
                title = "自动删除消息",
                subtitle = if (autoDelete == FriendLocalPrefs.AUTO_DELETE_OFF) "关闭" else autoDelete,
                onClick = { if (!busy) autoDeleteOpen = true },
            )
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            if (isBlocked) {
                SwitchSettingRow(
                    icon = Icons.Filled.Block,
                    title = "已拉黑此用户",
                    subtitle = "对方无法给你发消息 · 关闭开关即解除拉黑",
                    checked = true,
                    onCheckedChange = { checked -> if (!checked && !busy) onUnblock?.invoke() },
                )
            } else if (onBlock != null) {
                SettingRow(
                    icon = Icons.Filled.Block,
                    title = "屏蔽（拉黑）",
                    subtitle = "拉黑后对方无法给你发消息，消息也不再显示",
                    danger = true,
                    onClick = { if (!busy) confirmBlock = true },
                )
            }
            if (onDeleteFriend != null) {
                SettingRow(
                    icon = Icons.Filled.PersonRemove,
                    title = "删除好友",
                    subtitle = "解除双方好友关系，之后需要重新验证",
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
                    Text("正在保存…", style = MaterialTheme.typography.bodySmall)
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
                "备注保存在服务器上（双方好友关系内），私密聊天与自动删除只保存在本机；" +
                    "失败时会显示服务器返回的原因。",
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

    if (autoDeleteOpen) {
        FriendAutoDeleteDialog(
            current = autoDelete,
            onSelect = { value ->
                onAutoDeleteChange(value)
                autoDeleteOpen = false
            },
            onDismiss = { autoDeleteOpen = false },
        )
    }

    if (confirmBlock) {
        AlertDialog(
            onDismissRequest = { confirmBlock = false },
            title = { Text("屏蔽好友") },
            text = { Text("确定拉黑 ${friend.name}？拉黑后对方无法给你发消息，你也无法再给对方发送好友申请。") },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        confirmBlock = false
                        onBlock?.invoke()
                    },
                ) { Text("屏蔽", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmBlock = false }) { Text("取消") } },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除好友") },
            text = {
                Text(
                    "确定删除好友 ${friend.name}？删除后双方的好友关系解除，" +
                        "对方不会再出现在通讯录里（已存在的聊天记录不受影响）。",
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        confirmDelete = false
                        onDeleteFriend?.invoke()
                    },
                ) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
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
