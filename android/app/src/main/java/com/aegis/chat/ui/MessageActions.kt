package com.aegis.chat.ui

import android.media.MediaPlayer
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aegis.chat.data.DataSaver
import com.aegis.chat.data.HomeRow
import com.aegis.chat.data.Message
import com.aegis.chat.data.formatVoiceDuration
import com.aegis.chat.i18n.LocalStrings
import com.aegis.chat.net.FriendDto
import com.aegis.chat.net.FriendRequestDto
import com.aegis.chat.net.RoomMember
import kotlinx.coroutines.launch
import java.io.File

// ---------------------------------------------------------------------------
// Telegram-style message actions: long-press bottom sheet, reply preview,
// pinned banner, edit / delete / forward dialogs.
// Everything is local UI state; the host passes callbacks and owns the list.
// ---------------------------------------------------------------------------

/** Bottom sheet shown on long-press: 复制 / 回复 / 编辑 / 置顶 / 转发 / 删除. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageActionSheet(
    message: Message,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onReply: () -> Unit,
    onEdit: () -> Unit,
    onTogglePin: () -> Unit,
    onForward: () -> Unit,
    onDelete: () -> Unit,
    /** False when the current role lacks the `pinMessages` permission. */
    allowPin: Boolean = true,
    /**
     * 这条会话支不支持「回复」。
     *
     * 全服公告频道没有引用语义：菜单里不要出现「回复」这一行，点了一个点了没
     * 反应的入口比没有更糟（用户反馈的原话）。
     */
    allowReply: Boolean = true,
    /**
     * 0.1.10 群精华：`null` 时这一行不出现（私聊 / 非群主管理员 / 宿主还没接线）。
     * 点了以后宿主去 `POST /rooms/:id/highlights {messageId}`。
     */
    onToggleHighlight: (() -> Unit)? = null,
    /** 这条消息已经在精华里 → 菜单显示「移出精华」而不是「设为精华」。 */
    isHighlighted: Boolean = false,
) {
    val s = LocalStrings.current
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
                s.msgActions,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            Text(
                text = s.msgPreview(message.displaySender, message.summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            Spacer(Modifier.height(8.dp))
            // An image-only message has no text to copy and its caption cannot be
            // edited in this release, so those two rows stay hidden instead of
            // being buttons that do nothing.
            if (!message.isImage || message.text.isNotBlank()) {
                MessageActionRow(s.commonCopy, Icons.Filled.ContentCopy, onCopy)
            }
            if (allowReply) {
                MessageActionRow(s.msgReply, Icons.AutoMirrored.Filled.Reply, onReply)
            }
            if (message.mine && !message.system && !message.isImage) {
                MessageActionRow(s.commonEdit, Icons.Filled.Edit, onEdit)
            }
            if (allowPin) {
                MessageActionRow(
                    if (message.pinned) s.msgUnpin else s.msgPin,
                    Icons.Filled.PushPin,
                    onTogglePin,
                )
            }
            // 群精华（0.1.10）：只有群主/管理员看得到（宿主传 null 就整行消失）。
            val toggleHighlight = onToggleHighlight
            if (toggleHighlight != null && !message.system) {
                MessageActionRow(
                    if (isHighlighted) s.msgUnhighlight else s.msgHighlight,
                    Icons.Filled.Star,
                    toggleHighlight,
                )
            }
            MessageActionRow(s.msgForward, Icons.AutoMirrored.Filled.Forward, onForward)
            MessageActionRow(
                label = s.commonDelete,
                icon = Icons.Filled.Delete,
                danger = true,
                onClick = onDelete,
            )
        }
    }
}

@Composable
private fun MessageActionRow(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    danger: Boolean = false,
) {
    val tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint)
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** "正在回复 阿澈" strip above the composer; X cancels the reply. */
@Composable
fun ReplyPreviewBar(
    replyTo: Message,
    onCancel: () -> Unit,
) {
    val s = LocalStrings.current
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .width(3.dp)
                    .height(32.dp)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = s.msgReplyingTo(replyTo.displaySender),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = replyTo.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onCancel) {
                Icon(Icons.Filled.Close, contentDescription = s.msgCancelReply)
            }
        }
    }
}

/**
 * Pinned banner at the top of the chat. Tapping it jumps to the newest pinned
 * message; long-pressing unpins it. With several pins it shows "N 条置顶".
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PinnedBanner(
    pinned: List<Message>,
    onClick: () -> Unit,
    onUnpin: () -> Unit,
) {
    if (pinned.isEmpty()) return
    val s = LocalStrings.current
    val newest = pinned.last()
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onClick, onLongClick = onUnpin)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(34.dp)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)),
            )
            Icon(
                Icons.Filled.PushPin,
                contentDescription = s.msgPinnedTitle,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = s.msgPinnedTitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = s.msgPreview(newest.displaySender, newest.summary),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (pinned.size > 1) {
                Text(
                    text = s.msgPinnedCount(pinned.size),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

/** Edit dialog for one of my own messages. */
@Composable
fun EditMessageDialog(
    original: Message,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val s = LocalStrings.current
    var draft by remember(original.id) { mutableStateOf(original.text) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.msgEditTitle) },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = { Text(s.msgEditHint) },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
            )
        },
        confirmButton = {
            TextButton(
                enabled = draft.isNotBlank() && draft.trim() != original.text,
                onClick = { onSave(draft.trim()) },
            ) { Text(s.commonSave) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.commonCancel) } },
    )
}

/**
 * Delete dialog: always offers "仅为我删除"; "为所有人删除" only for my own
 * messages (as the task requires — mates' messages can only be deleted locally).
 */
@Composable
fun DeleteMessageDialog(
    message: Message,
    onDismiss: () -> Unit,
    onDeleteForMe: () -> Unit,
    onDeleteForEveryone: () -> Unit,
) {
    val s = LocalStrings.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.msgDeleteTitle) },
        text = {
            Column {
                Text(
                    s.msgDeleteBody,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                DeleteOption(
                    label = s.msgDeleteForMe,
                    detail = s.msgDeleteForMeHint,
                    icon = Icons.Filled.Delete,
                ) { onDeleteForMe() }
                if (message.mine) {
                    HorizontalDivider()
                    DeleteOption(
                        label = s.msgDeleteForAll,
                        detail = s.msgDeleteForAllHint,
                        icon = Icons.Filled.DeleteForever,
                        danger = true,
                    ) { onDeleteForEveryone() }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(s.commonCancel) } },
    )
}

@Composable
private fun DeleteOption(
    label: String,
    detail: String,
    icon: ImageVector,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint)
        Column {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = tint)
            Text(
                detail,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Forward sheet: picks one of the real rooms passed in by the host screen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ForwardMessageSheet(
    message: Message,
    roomId: String,
    onDismiss: () -> Unit,
    onPick: (HomeRow) -> Unit,
    rooms: List<HomeRow> = emptyList(),
) {
    val s = LocalStrings.current
    val targets = rooms.filter { it.id != roomId }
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
                s.msgForwardTo,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            Text(
                text = s.msgForwardPreview(message.displaySender, message.summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            Spacer(Modifier.height(8.dp))
            Column(
                modifier = Modifier
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (targets.isEmpty()) {
                    Text(
                        s.msgForwardNoRooms,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                    )
                }
                targets.forEach { row ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPick(row) }
                            .padding(horizontal = 24.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        // 转发目标列表里的私聊行也用同一个头像数据源；频道/群聊仍是首字母图标。
                        if (row.channel) {
                            Avatar(row.initial, row.color, size = 40.dp, corner = 12.dp)
                        } else {
                            DirectoryAvatar(
                                nickname = row.title,
                                initial = row.initial,
                                color = row.color,
                                size = 40.dp,
                                corner = 12.dp,
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text(row.title, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = if (row.channel) s.groupChannel else s.adminDirectChats,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Friend verification + member management (task-16)
// ---------------------------------------------------------------------------

/** Send a friend-verification request by nickname; DM is only allowed afterwards. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FriendRequestComposerScreen(
    busy: Boolean,
    error: String?,
    notice: String?,
    onBack: () -> Unit,
    onSend: (nickname: String, message: String) -> Unit,
) {
    val s = LocalStrings.current
    var nickname by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    Scaffold(topBar = { AppTopBar(s.friendAddTitle, s.friendSendVerify, onBack = onBack) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        s.friendAddByNickname,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        s.friendAddByNicknameHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = nickname,
                        onValueChange = { nickname = it },
                        label = { Text(s.friendTargetNickname) },
                        singleLine = true,
                        enabled = !busy,
                        isError = error != null,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = message,
                        onValueChange = { if (it.length <= 200) message = it },
                        label = { Text(s.friendVerifyMessage) },
                        minLines = 2,
                        enabled = !busy,
                        supportingText = { Text("${message.length}/200") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (error != null) {
                        Text(
                            text = error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (notice != null) {
                        Text(
                            text = notice,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Button(
                        onClick = { onSend(nickname.trim(), message.trim()) },
                        enabled = !busy && nickname.isNotBlank(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                    ) {
                        if (busy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            Spacer(Modifier.size(8.dp))
                            Text(s.friendSendingVerify)
                        } else {
                            Icon(Icons.Filled.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(8.dp))
                            Text(s.friendSendVerify)
                        }
                    }
                }
            }
            Text(
                s.friendNewFriendsTip,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** "新的朋友" screen: incoming/outgoing verification requests + friend management. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FriendVerificationScreen(
    incoming: List<FriendRequestDto>,
    outgoing: List<FriendRequestDto>,
    friends: List<FriendDto>,
    blocked: List<FriendDto>,
    busy: Boolean,
    error: String?,
    onBack: () -> Unit,
    onAccept: (FriendRequestDto) -> Unit,
    onReject: (FriendRequestDto) -> Unit,
    onDeleteFriend: (FriendDto) -> Unit,
    onBlock: (FriendDto) -> Unit,
    onUnblock: (FriendDto) -> Unit,
    onAddFriend: () -> Unit,
) {
    val s = LocalStrings.current
    val pending = incoming.filter { it.isPending }
    Scaffold(
        topBar = { AppTopBar(s.scrNewFriends, s.friendVerifications(pending.size), onBack = onBack) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            // 加好友入口统一放在通讯录（“加好友”按钮）；这里不再重复放
            // “按昵称发送好友验证”，避免同一功能两个入口。
            if (error != null) {
                item {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
            }
            item { SectionLabel(s.friendPending(pending.size)) }
            if (pending.isEmpty()) {
                item { EmptyHint(s.friendNoVerifications) }
            }
            items(pending, key = { "in-${it.id}" }) { request ->
                RequestRow(
                    title = request.fromNickname.ifBlank { s.friendUnknownUser },
                    detail = request.message?.takeIf { it.isNotBlank() } ?: s.friendWantsToAdd,
                    busy = busy,
                    acceptLabel = s.friendAccept,
                    rejectLabel = s.groupReject,
                    onAccept = { onAccept(request) },
                    onReject = { onReject(request) },
                )
            }
            val waiting = outgoing.filter { it.isPending }
            if (waiting.isNotEmpty()) {
                item { SectionLabel(s.friendSentCount(waiting.size)) }
                items(waiting, key = { "out-${it.id}" }) { request ->
                    RequestRow(
                        title = request.toNickname.ifBlank { request.toId },
                        detail = request.message?.takeIf { it.isNotBlank() } ?: s.friendWaitingVerify,
                        busy = busy,
                        acceptLabel = null,
                        rejectLabel = null,
                        onAccept = {},
                        onReject = {},
                    )
                }
            }
            item { SectionLabel(s.homeFriendsCount(friends.size)) }
            if (friends.isEmpty()) {
                item { EmptyHint(s.friendEmptyHint) }
            }
            items(friends, key = { "friend-${it.id}" }) { friend ->
                FriendManageRow(
                    name = friend.remark?.takeIf { it.isNotBlank() } ?: friend.nickname,
                    subtitle = s.friendCanChat,
                    primaryLabel = s.commonDelete,
                    secondaryLabel = s.friendBlockAction,
                    busy = busy,
                    onPrimary = { onDeleteFriend(friend) },
                    onSecondary = { onBlock(friend) },
                )
            }
            item { SectionLabel(s.friendBlockedCount(blocked.size)) }
            if (blocked.isEmpty()) {
                item { EmptyHint(s.friendNoBlocked) }
            }
            items(blocked, key = { "blocked-${it.id}" }) { user ->
                FriendManageRow(
                    name = user.nickname,
                    subtitle = s.friendBlockedNote,
                    primaryLabel = s.friendUnblock,
                    secondaryLabel = null,
                    busy = busy,
                    onPrimary = { onUnblock(user) },
                    onSecondary = {},
                )
            }
        }
    }
}

@Composable
private fun RequestRow(
    title: String,
    detail: String,
    busy: Boolean,
    acceptLabel: String?,
    rejectLabel: String?,
    onAccept: () -> Unit,
    onReject: () -> Unit,
) {
    CardRow(
        title = title,
        detail = detail,
        actions = {
            if (acceptLabel != null) {
                Button(onClick = onAccept, enabled = !busy) { Text(acceptLabel) }
            }
            if (rejectLabel != null) {
                TextButton(onClick = onReject, enabled = !busy) { Text(rejectLabel) }
            }
        },
    )
}

@Composable
private fun FriendManageRow(
    name: String,
    subtitle: String,
    primaryLabel: String,
    secondaryLabel: String?,
    busy: Boolean,
    onPrimary: () -> Unit,
    onSecondary: () -> Unit,
) {
    CardRow(
        title = name,
        detail = subtitle,
        actions = {
            TextButton(onClick = onPrimary, enabled = !busy) { Text(primaryLabel) }
            if (secondaryLabel != null) {
                TextButton(onClick = onSecondary, enabled = !busy) { Text(secondaryLabel) }
            }
        },
    )
}

@Composable
private fun CardRow(
    title: String,
    detail: String,
    actions: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Avatar(title.take(1).ifBlank { "?" }, identityColor(title), size = 40.dp, corner = 12.dp)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            actions()
        }
    }
}

/**
 * Room member management: invite a friend by nickname / from the friend list,
 * see current members, and let the room admin remove someone.
 */
@Composable
fun InviteMemberDialog(
    roomName: String,
    members: List<RoomMember>,
    friends: List<FriendDto>,
    canManage: Boolean,
    busy: Boolean,
    error: String?,
    onAdd: (nickname: String) -> Unit,
    onRemove: (RoomMember) -> Unit,
    onDismiss: () -> Unit,
) {
    val s = LocalStrings.current
    var nickname by remember { mutableStateOf("") }
    val memberIds = members.map { it.id }.toSet()
    val candidates = friends.filter { it.id !in memberIds }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.chatInviteMembersTitle(roomName)) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = nickname,
                    onValueChange = { nickname = it },
                    label = { Text(s.groupFriendNickname) },
                    singleLine = true,
                    enabled = !busy,
                    isError = error != null,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (error != null) {
                    Text(
                        error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Button(
                    onClick = { onAdd(nickname.trim()) },
                    enabled = !busy && nickname.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(s.groupInviteToJoin) }
                if (candidates.isNotEmpty()) {
                    Text(
                        s.groupChooseFromFriends,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    candidates.forEach { friend ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                friend.remark?.takeIf { it.isNotBlank() } ?: friend.nickname,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { onAdd(friend.nickname) }, enabled = !busy) {
                                Text(s.chatInvite)
                            }
                        }
                    }
                }
                HorizontalDivider()
                Text(
                    s.chatMembersCurrent(members.size),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                members.forEach { member ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PresenceDot(online = member.online)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            member.nickname.ifBlank { member.id },
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f),
                        )
                        if (canManage && member.id != members.firstOrNull()?.id) {
                            TextButton(onClick = { onRemove(member) }, enabled = !busy) {
                                Text(s.commonRemove, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
                Text(
                    s.groupOnlyOwnerRemove,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(s.commonDone) } },
    )
}
/** Dedicated 黑名单 page: every blocked account with an "解除拉黑" action. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlocklistScreen(
    blocked: List<FriendDto>,
    busy: Boolean,
    error: String?,
    onUnblock: (FriendDto) -> Unit,
    onBack: () -> Unit,
) {
    val s = LocalStrings.current
    Scaffold(
        topBar = { AppTopBar(s.scrBlacklist, s.friendBlockedListSub, onBack = onBack) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            if (error != null) {
                item {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
            }
            if (blocked.isEmpty()) {
                item { EmptyHint(s.friendNoBlocked) }
            }
            items(blocked, key = { "blocked-page-${it.id}" }) { user ->
                FriendManageRow(
                    name = user.nickname,
                    subtitle = s.friendBlockedNote,
                    primaryLabel = s.friendUnblock,
                    secondaryLabel = null,
                    busy = busy,
                    onPrimary = { onUnblock(user) },
                    onSecondary = {},
                )
            }
        }
    }
}


// ---------------------------------------------------------------------------
// Voice messages: E2EE attachment playback + recording dialog.
// ---------------------------------------------------------------------------

/**
 * Bridge to the active ChatSession: downloads and AES-GCM-decrypts a voice
 * attachment. MainActivity sets this when the session changes; keeping it here
 * avoids threading a new parameter through the (separately owned) ChatScreen.
 */
/**
 * The word the user must type to confirm account deletion. It is a fixed sentinel
 * shared by the label and the check, so it stays the same in every language
 * (localizing it would change what people have to type to delete their account).
 */
private const val DELETE_CONFIRM_WORD = "注销"

object VoicePlayback {
    /** Returns the decrypted AAC bytes for [message], or null on failure. */
    var loader: (suspend (Message) -> ByteArray?)? = null
}

/** Play/pause voice bubble with duration and live progress. */
@Composable
fun VoiceMessageRow(
    message: Message,
    uploadProgress: Float? = null,
) {
    val s = LocalStrings.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var loading by remember(message.id) { mutableStateOf(false) }
    var playing by remember(message.id) { mutableStateOf(false) }
    var positionMs by remember(message.id) { mutableLongStateOf(0L) }
    var playingMs by remember(message.id) { mutableLongStateOf(0L) }
    var error by remember(message.id) { mutableStateOf<String?>(null) }
    var player by remember(message.id) { mutableStateOf<MediaPlayer?>(null) }
    var tempFile by remember(message.id) { mutableStateOf<File?>(null) }

    fun teardown() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        tempFile?.delete()
        tempFile = null
        playing = false
        playingMs = 0L
        positionMs = 0L
    }

    DisposableEffect(message.id) {
        onDispose { teardown() }
    }

    // Progress ticker while playing.
    LaunchedEffect(playing, player) {
        while (playing) {
            val current = runCatching { player?.currentPosition?.toLong() }.getOrNull() ?: 0L
            positionMs = current
            playingMs = runCatching { player?.duration?.toLong() }.getOrNull()
                ?.takeIf { it > 0 } ?: message.voiceDurationMs
            kotlinx.coroutines.delay(120)
        }
    }

    fun start() {
        if (loading) return
        if (message.attachmentUploading) return
        val existing = player
        if (existing != null) {
            runCatching { existing.start() }
            playing = true
            return
        }
        loading = true
        error = null
        scope.launch {
            // 省流量：语音没有自动下载/自动播放路径，只有这里（用户点播放）会拉字节。
            // 点播放 = 明确要听这一条：先登记 `requestMedia`，宿主那侧的 VoicePlayback
            // 门（MainActivity）才放行；蜂窝网络下不会被「仅 Wi-Fi 下载媒体」拦掉。
            message.attachmentId?.let { DataSaver.requestMedia(it) }
            val bytes = message.localFileBytes ?: VoicePlayback.loader?.invoke(message)
            loading = false
            if (bytes == null || bytes.isEmpty()) {
                error = s.msgVoiceLoadFailed
                return@launch
            }
            runCatching {
                val file = File.createTempFile("voice-play-", ".m4a", context.cacheDir)
                file.writeBytes(bytes)
                tempFile = file
                val mp = MediaPlayer()
                mp.setDataSource(file.absolutePath)
                mp.prepare()
                mp.setOnCompletionListener { completed ->
                    runCatching { completed.seekTo(0) }
                    playing = false
                    positionMs = 0L
                }
                mp.setOnErrorListener { failed, _, _ ->
                    runCatching { failed.release() }
                    player = null
                    playing = false
                    error = s.msgVoicePlayFailed
                    true
                }
                mp.start()
                player = mp
                playing = true
                playingMs = mp.duration.toLong().takeIf { it > 0 } ?: message.voiceDurationMs
            }.onFailure {
                error = s.msgVoicePlayFailedDetail(it.message ?: s.commonUnknownError)
                teardown()
            }
        }
    }

    fun toggle() {
        if (playing) {
            runCatching { player?.pause() }
            playing = false
        } else {
            start()
        }
    }

    val duration = if (playingMs > 0) playingMs else message.voiceDurationMs
    val progress = if (duration > 0) (positionMs.toFloat() / duration).coerceIn(0f, 1f) else 0f

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.width(220.dp),
    ) {
        IconButton(onClick = { toggle() }) {
            when {
                loading -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                playing -> Icon(Icons.Filled.Pause, contentDescription = s.msgVoicePause)
                else -> Icon(Icons.Filled.PlayArrow, contentDescription = s.msgVoicePlay)
            }
        }
        Column(Modifier.weight(1f)) {
            if (uploadProgress != null && uploadProgress < 1f) {
                LinearProgressIndicator(progress = { uploadProgress }, modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = error ?: formatVoiceDuration(if (playing) duration else message.voiceDurationMs),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            Icons.Filled.Mic,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
    }
}

/**
 * Recording overlay: shows the live elapsed time and sends on stop. The host
 * owns MediaRecorder + the RECORD_AUDIO permission and calls [onStopAndSend].
 */
@Composable
fun VoiceRecordDialog(
    open: Boolean,
    elapsedMillis: Long,
    busy: Boolean,
    error: String? = null,
    onStopAndSend: () -> Unit,
    onCancel: () -> Unit,
) {
    if (!open) return
    val s = LocalStrings.current
    AlertDialog(
        onDismissRequest = { if (!busy) onCancel() },
        icon = { Icon(Icons.Filled.Mic, contentDescription = null) },
        title = { Text(s.msgRecordVoice) },
        text = {
            Column {
                Text(
                    text = formatVoiceDuration(elapsedMillis),
                    style = MaterialTheme.typography.headlineMedium,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    s.msgRecordingHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (error != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onStopAndSend, enabled = !busy) {
                if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                else Text(s.msgStopAndSend)
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, enabled = !busy) { Text(s.commonCancel) }
        },
    )
}


/**
 * "注销账号" confirmation (backend 1.6.0): password + typing 注销, then
 * `DELETE /users/me`. Owner accounts get a 409 and are sent to the owner-transfer
 * entry; nothing is deleted locally before the backend confirms.
 */
@Composable
fun DeleteAccountDialog(
    open: Boolean,
    password: String,
    confirmText: String,
    busy: Boolean,
    error: String?,
    onPasswordChange: (String) -> Unit,
    onConfirmTextChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (!open) return
    val s = LocalStrings.current
    val ready = password.isNotBlank() && confirmText.trim() == DELETE_CONFIRM_WORD && !busy
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        icon = { Icon(Icons.Filled.DeleteForever, contentDescription = null) },
        title = { Text(s.authDeleteAccount) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    s.authDeleteWarn + s.authDeleteWarn2,
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = onPasswordChange,
                    label = { Text(s.authEnterPasswordToConfirm) },
                    singleLine = true,
                    enabled = !busy,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = confirmText,
                    onValueChange = onConfirmTextChange,
                    label = { Text(s.authTypeDeleteToConfirm(DELETE_CONFIRM_WORD)) },
                    singleLine = true,
                    enabled = !busy,
                    isError = confirmText.isNotBlank() && confirmText.trim() != DELETE_CONFIRM_WORD,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (error != null) {
                    Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = ready) {
                Text(s.authDeleteConfirm, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(s.commonCancel) } },
    )
}
