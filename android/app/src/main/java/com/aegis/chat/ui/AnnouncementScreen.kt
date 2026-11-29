package com.aegis.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aegis.chat.i18n.LocalStrings
import com.aegis.chat.data.Message
import com.aegis.chat.net.RoomMember
import kotlinx.coroutines.delay

/**
 * 0.1.1 全服公告频道 + 群管理面板的 M3 组件集合。
 *
 * 只用 `MaterialTheme` 的角色（primary / surfaceContainer* / error / outline …）、
 * M3 默认组件（`Switch` / `ListItem` / `AlertDialog` / `ModalBottomSheet` /
 * `SegmentedButton`）和 `MaterialTheme.shapes`，不写死颜色、高度和圆角。
 * 左右统一 16dp，可点区域 ≥48dp（`IconButton` 默认 48dp）。
 */

// ---------------------------------------------------------------------------
// 全服公告频道：顶部说明 + 只读 / 禁言输入栏
// ---------------------------------------------------------------------------

/** 公告频道顶部那一条 tonal 说明（M3 filled card，不进聊天流）。 */
@Composable
fun AnnouncementInfoCard(modifier: Modifier = Modifier) {
    val s = LocalStrings.current
    InfoCard(
        icon = Icons.Filled.Campaign,
        title = s.announceChannelTitle,
        text = s.announceInfoText,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/**
 * 非发布者：输入栏整块换成一行置灰文字，没有输入框、没有发送按钮。
 *
 * [reason] 是**为什么不能发**（"你还不是公告发布人" / "服主关了开关" / "你被禁言"），
 * 由 [AnnouncementPolicy.readOnlyReason] 算；null 时用默认那一句
 * 「只有服主和公告发布人可以发布全服公告」。
 */
@Composable
fun AnnouncementReadOnlyBar(reason: String? = null, modifier: Modifier = Modifier) {
    val s = LocalStrings.current
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .heightIn(min = 56.dp)
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Filled.NotificationsOff,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = reason ?: s.announceReadOnly,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 被禁言（含全员禁言）：输入栏换成一行到期倒计时，文字用 `error` 语义色。 */
@Composable
fun MutedComposerBar(countdown: String, modifier: Modifier = Modifier) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .heightIn(min = 56.dp)
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Filled.NotificationsOff,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.error,
            )
            Text(
                text = countdown,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 输入栏（带 @所有人）
// ---------------------------------------------------------------------------

/**
 * 聊天输入栏。与普通会话里的那一份长得一样，多出两件事：
 * 打出 `@` 时弹「所有人」（仅 creator/admin/有 pinMessages 的账号），
 * 选中后把 `@` 换成「@所有人 」，宿主据此给消息带 `mentionsAll`。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnnouncementComposer(
    input: String,
    onInput: (String) -> Unit,
    onSend: () -> Unit,
    onAttach: () -> Unit = {},
    canMentionAll: Boolean = false,
    placeholder: String? = null,
    /**
     * 附件面板是否打开。面板 UI 在 `ui/AttachPanel.kt`（由 client-input 提供），
     * 这里只暴露状态与回调，不画面板 —— 避免两边各写一个。
     */
    attachOpen: Boolean = false,
    /** 点附件按钮：面板的开关（没接面板时退回 [onAttach] 的旧行为）。 */
    onToggleAttach: () -> Unit = onAttach,
    /** 输入框拿到焦点（面板可以据此收起）。 */
    onInputFocus: () -> Unit = {},
) {
    val s = LocalStrings.current
    var mentionSheet by remember { mutableStateOf(false) }
    // 焦点只在「从未聚焦 → 聚焦」那一次通知宿主，避免面板收到一串重复回调。
    var inputHadFocus by remember { mutableStateOf(false) }

    // 打出 '@' 的那一下弹一次；继续打字或删掉就不再弹。
    val offerMention = MentionAll.shouldOffer(input, canMentionAll)
    LaunchedEffect(offerMention, input) {
        if (offerMention) mentionSheet = true
    }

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
            // 「+」按钮：面板打开时旋转 45° 变成「×」（ui/AttachPanel.kt 里实现，
            // 面板本体挂在宿主 bottomBar 的输入栏下方，这里只管这个开关按钮）。
            AttachToggleButton(open = attachOpen, onClick = onToggleAttach)
            OutlinedTextField(
                value = input,
                onValueChange = onInput,
                placeholder = { Text(placeholder ?: s.chatInputHint) },
                singleLine = true,
                shape = CircleShape,
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged { state ->
                        if (state.isFocused && !inputHadFocus) {
                            inputHadFocus = true
                            onInputFocus()
                        } else if (!state.isFocused) {
                            inputHadFocus = false
                        }
                    },
            )
            IconButton(
                onClick = onSend,
                modifier = Modifier
                    .size(48.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape),
            ) {
                Icon(
                    Icons.Filled.Send,
                    contentDescription = s.chatSend,
                    tint = MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
    }

    if (mentionSheet) {
        ModalBottomSheet(
            onDismissRequest = { mentionSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(modifier = Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
                Text(
                    s.mentionSheetTitle,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                Spacer(Modifier.height(8.dp))
                ListItem(
                    headlineContent = { Text("@${s.mentionAllToken}") },
                    supportingContent = { Text(s.mentionSheetBody) },
                    leadingContent = {
                        Icon(Icons.Filled.Campaign, contentDescription = null)
                    },
                    modifier = Modifier.heightIn(min = 56.dp),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Button(
                        onClick = {
                            onInput(MentionAll.insert(input, s.mentionAllToken))
                            mentionSheet = false
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(s.mentionInsert(s.mentionAllToken)) }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 服主发公告前的二次确认（带「不再提醒」）
// ---------------------------------------------------------------------------

@Composable
fun AnnouncementPostConfirmDialog(
    dontRemindAgain: Boolean,
    busy: Boolean,
    onDontRemindChange: (Boolean) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val s = LocalStrings.current
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        icon = { Icon(Icons.Filled.Campaign, contentDescription = null) },
        title = { Text(s.announceConfirmTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(s.announceConfirmText)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(s.announceDontRemind, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Switch(checked = dontRemindAgain, onCheckedChange = onDontRemindChange)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !busy) { Text(s.announcePublishAll) }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(s.commonCancel) } },
    )
}

// ---------------------------------------------------------------------------
// 群公告板：房间顶部横幅 + 信息页卡片 + 编辑面板
// ---------------------------------------------------------------------------

/** `notice_updated` 之后房间顶部那条可点开的横幅。 */
@Composable
fun NoticeBanner(
    notice: RoomNotice,
    onClick: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = LocalStrings.current
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Filled.Info, contentDescription = null, modifier = Modifier.size(18.dp))
            Column(Modifier.weight(1f)) {
                Text(s.noticeUpdatedBanner, style = MaterialTheme.typography.labelLarge)
                Text(
                    notice.text,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = onDismiss) { Text(s.commonGotIt) }
        }
    }
}

/** 房间信息页顶部的公告卡片：全文 + 「已读 8/12」。 */
@Composable
fun NoticeCard(
    notice: RoomNotice?,
    canEdit: Boolean,
    busy: Boolean,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = LocalStrings.current
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.Campaign,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(8.dp))
                Text(s.noticeTitle, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                if (notice != null && notice.hasText) {
                    Text(
                        notice.readLabel(s),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (notice == null || !notice.hasText) {
                Text(
                    s.noticeEmpty,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(notice.text, style = MaterialTheme.typography.bodyMedium)
                val meta = buildString {
                    notice.updatedByName?.takeIf { it.isNotBlank() }?.let { append(s.noticeUpdatedBy(it)) }
                    notice.updatedAt?.takeIf { it.isNotBlank() }?.let {
                        if (isNotEmpty()) append(" · ")
                        append(it)
                    }
                }
                if (meta.isNotBlank()) {
                    Text(
                        meta,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (canEdit) {
                OutlinedButton(onClick = onEdit, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (notice?.hasText == true) s.noticeEdit else s.noticePublish)
                }
            }
        }
    }
}

/** 编辑群公告的底部面板：多行输入 + 字数上限。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoticeEditSheet(
    initial: String,
    busy: Boolean,
    error: String?,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val s = LocalStrings.current
    var text by remember { mutableStateOf(initial) }
    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(s.noticeTitle, style = MaterialTheme.typography.headlineSmall)
            Text(
                s.noticeEditBody,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = text,
                onValueChange = { if (it.length <= NOTICE_MAX_LENGTH) text = it },
                placeholder = { Text(s.noticeEditHint) },
                minLines = 4,
                maxLines = 8,
                enabled = !busy,
                supportingText = { Text("${text.length}/$NOTICE_MAX_LENGTH") },
                modifier = Modifier.fillMaxWidth(),
            )
            if (error != null) {
                Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            Button(
                onClick = { onSave(text) },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(s.noticeSave) }
        }
    }
}

/** 服务端 `PUT /rooms/:id/notice` 的 `text` 上限。 */
const val NOTICE_MAX_LENGTH = 2000

/** 长按消息后的「撤回 / 删除」对话框（2 分钟时限在客户端先拦一次）。 */
@Composable
fun RecallMessageDialog(
    message: Message,
    nowMillis: Long,
    canDeleteAny: Boolean,
    onRecall: () -> Unit,
    onDeleteForMe: () -> Unit,
    onDeleteForAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    val s = LocalStrings.current
    val canRecallNow = Recall.canRecall(message, nowMillis, canDeleteAny)
    val tooLate = Recall.tooLate(message, nowMillis) && !canDeleteAny
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(Recall.dialogTitle(message, canRecallNow, s)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    when {
                        tooLate -> s.recallTooLate
                        message.mine -> s.recallBodyMine
                        else -> s.recallBodyOther
                    },
                )
                Text(
                    if (tooLate) s.recallDeleteWays else s.recallDeleteForMeHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = onDeleteForMe) { Text(s.msgDeleteForMe) }
                if (message.mine && canRecallNow) {
                    TextButton(onClick = onRecall) { Text(s.recallAction) }
                } else {
                    TextButton(onClick = onDeleteForAll, enabled = canDeleteAny || message.mine) {
                        Text(Recall.primaryLabel(message, canRecallNow, s), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.commonCancel) } },
    )
}

// ---------------------------------------------------------------------------
// 群管理面板：全员禁言
// ---------------------------------------------------------------------------

/**
 * 「全员禁言」卡片：`Switch` + 到期时间 `SegmentedButton`（1 小时 / 1 天 / 7 天 / 永久）。
 *
 * 打开开关时按当前选中的时段下发 `muteAllUntil`；关掉就是把 `muteAll` 设成 false
 * （服务端同时清空到期时间）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MuteAllCard(
    muteAll: Boolean,
    muteAllUntil: Long?,
    nowMillis: Long,
    busy: Boolean,
    onToggle: (Boolean, Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = LocalStrings.current
    val options = muteAllOptions(s)
    var selected by remember { mutableStateOf(options[1]) }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(s.muteAllTitle, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        if (muteAll) {
                            Mutes.muteAllCaption(muteAllUntil, nowMillis, s)
                        } else {
                            s.muteAllOffCaption
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = muteAll,
                    enabled = !busy,
                    onCheckedChange = { onToggle(it, if (it) selected.minutes else null) },
                )
            }
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                options.forEachIndexed { index, option ->
                    SegmentedButton(
                        selected = muteAll && selected == option,
                        onClick = {
                            selected = option
                            if (muteAll) onToggle(true, option.minutes)
                        },
                        enabled = !busy,
                        shape = SegmentedButtonDefaults.itemShape(index, options.size),
                    ) { Text(option.label, style = MaterialTheme.typography.labelMedium) }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 群管理面板：成员行 + ⋯ 菜单
// ---------------------------------------------------------------------------

/**
 * 一行成员：头像 + 昵称 + 角色徽标 + 禁言状态，右侧「⋯」菜单
 * （设/撤管理员、禁言 1 小时 / 1 天 / 7 天 / 解除、移出群聊）。
 *
 * 权限判定与服务端一致：只有群主能设/撤管理员；不能对群主/自己操作；
 * 管理员不能禁言或移出其他管理员。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemberAdminRow(
    member: RoomMember,
    myId: String,
    myRole: String,
    muteUntil: Long?,
    nowMillis: Long,
    canKick: Boolean,
    busy: Boolean,
    onPromote: () -> Unit,
    onDemote: () -> Unit,
    onMute: (Int) -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = LocalStrings.current
    val muteChoices = muteOptions(s)
    var menuOpen by remember(member.id) { mutableStateOf(false) }
    var muteMenuOpen by remember(member.id) { mutableStateOf(false) }

    val isSelf = member.id == myId
    val iAmCreator = myRole == RoomMember.ROLE_CREATOR
    val targetIsCreator = member.role == RoomMember.ROLE_CREATOR
    val targetIsAdmin = member.role == RoomMember.ROLE_ADMIN
    val canPromote = iAmCreator && !isSelf && !targetIsCreator && !targetIsAdmin && !member.deleted
    val canDemote = iAmCreator && !isSelf && targetIsAdmin && !member.deleted
    val canManageThis = !isSelf && !targetIsCreator && !member.deleted &&
        (iAmCreator || (myRole == RoomMember.ROLE_ADMIN && !targetIsAdmin))
    val canMute = canManageThis && (canKick || iAmCreator || myRole == RoomMember.ROLE_ADMIN)
    val canRemove = canKick && canManageThis
    // 取到局部 val：下面的分支里要用非空的到期时间（参数本身是 Long?）。
    val mutedUntil = muteUntil
    val mutedNow = mutedUntil != null && mutedUntil > nowMillis

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 3.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 成员头像：同一个数据源（远程 avatarUrl → 本地 → 首字母）。
            DirectoryAvatar(
                userId = member.id,
                nickname = member.nickname,
                initial = member.nickname.take(1).ifBlank { "?" },
                color = if (mutedNow) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                size = 40.dp,
                corner = 12.dp,
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        if (isSelf) s.groupMe(member.nickname) else member.nickname,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!member.deleted) PresenceDot(online = member.online)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    GroupRoleBadge(member.role)
                    if (mutedNow) {
                        Text(
                            Mutes.countdownText(mutedUntil, nowMillis, s) ?: s.muteStateMuted,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        Text(
                            if (member.deleted) {
                                s.friendAccountDeleted
                            } else if (member.online) {
                                s.commonOnline
                            } else {
                                s.commonOffline
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Box {
                IconButton(onClick = { menuOpen = true }, enabled = !busy) {
                    Icon(Icons.Filled.MoreVert, contentDescription = s.memberManage(member.nickname))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (canPromote) {
                        DropdownMenuItem(
                            text = { Text(s.groupMakeAdmin) },
                            leadingIcon = { Icon(Icons.Filled.Shield, contentDescription = null) },
                            onClick = {
                                menuOpen = false
                                onPromote()
                            },
                        )
                    }
                    if (canDemote) {
                        DropdownMenuItem(
                            text = { Text(s.groupDismissAdmin) },
                            leadingIcon = { Icon(Icons.Filled.Shield, contentDescription = null) },
                            onClick = {
                                menuOpen = false
                                onDemote()
                            },
                        )
                    }
                    if (canMute) {
                        DropdownMenuItem(
                            text = { Text(if (mutedNow) s.muteAdjust else s.muteAction) },
                            leadingIcon = { Icon(Icons.Filled.NotificationsOff, contentDescription = null) },
                            onClick = {
                                menuOpen = false
                                muteMenuOpen = true
                            },
                        )
                    }
                    if (canRemove) {
                        DropdownMenuItem(
                            text = { Text(s.groupRemoveMemberAction, color = MaterialTheme.colorScheme.error) },
                            leadingIcon = {
                                Icon(
                                    Icons.Filled.PersonRemove,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            },
                            onClick = {
                                menuOpen = false
                                onRemove()
                            },
                        )
                    }
                    if (!canPromote && !canDemote && !canMute && !canRemove) {
                        DropdownMenuItem(
                            text = { Text(s.memberNoActions) },
                            enabled = false,
                            onClick = { menuOpen = false },
                        )
                    }
                }
                DropdownMenu(expanded = muteMenuOpen, onDismissRequest = { muteMenuOpen = false }) {
                    Text(
                        s.muteDialogTitle(member.nickname),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                    HorizontalDivider()
                    muteChoices.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option.label) },
                            leadingIcon = if (option.minutes == 0) {
                                { Icon(Icons.Filled.Check, contentDescription = null) }
                            } else {
                                null
                            },
                            onClick = {
                                muteMenuOpen = false
                                onMute(option.minutes)
                            },
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 群主区：转让群主
// ---------------------------------------------------------------------------

/** 群主区那一行「转让群主」入口（只有群主看得见）。 */
@Composable
fun TransferOwnerSection(
    selectedNickname: String?,
    busy: Boolean,
    onTransfer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = LocalStrings.current
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(s.groupOwner, style = MaterialTheme.typography.titleSmall)
            Text(
                s.groupTransferOwnerBody,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = onTransfer,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Filled.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    if (selectedNickname.isNullOrBlank()) {
                        s.groupTransferOwner
                    } else {
                        s.groupTransferOwnerTo(selectedNickname)
                    },
                )
            }
        }
    }
}

/** 转让群主的二次确认（说明不可撤销，破坏性操作按钮用 error 色）。 */
@Composable
fun TransferOwnerDialog(
    member: RoomMember,
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val s = LocalStrings.current
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        icon = { Icon(Icons.Filled.SwapHoriz, contentDescription = null) },
        title = { Text(s.groupTransferConfirmTitle(member.nickname)) },
        text = {
            Text(s.groupTransferConfirmBody(member.nickname))
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !busy) {
                Text(s.groupTransferAction, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(s.commonCancel) } },
    )
}

/** 移出成员前的确认（M3 默认对话框，破坏性按钮放右侧）。 */
@Composable
fun RemoveMemberDialog(
    member: RoomMember,
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val s = LocalStrings.current
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        icon = { Icon(Icons.Filled.PersonRemove, contentDescription = null) },
        title = { Text(s.groupRemoveConfirmTitle(member.nickname)) },
        text = { Text(s.groupRemoveConfirmBody) },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !busy) {
                Text(s.groupRemoveAction, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(s.commonCancel) } },
    )
}

// ---------------------------------------------------------------------------
// 全服公告发布人设置（服务器设置里的一行）
// ---------------------------------------------------------------------------

/** 服主：是否允许管理员也在全服公告频道发言。 */
@Composable
fun AnnouncementPostersDialog(
    adminPost: Boolean,
    busy: Boolean,
    error: String?,
    onSave: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val s = LocalStrings.current
    var checked by remember(adminPost) { mutableStateOf(adminPost) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        icon = { Icon(Icons.Filled.Campaign, contentDescription = null) },
        title = { Text(s.announcePostersTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(s.announceAdminCanPost, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            s.announceAdminCanPostSub,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = checked, onCheckedChange = { checked = it }, enabled = !busy)
                }
                if (error != null) {
                    Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(checked) }, enabled = !busy) { Text(s.commonSave) }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(s.commonCancel) } },
    )
}

// ---------------------------------------------------------------------------
// 小工具
// ---------------------------------------------------------------------------

/**
 * 每 [intervalMillis] 走一格的「现在」，给禁言倒计时用。
 * [active] 为 false 时不启动循环（没有禁言就没有常驻计时器）。
 */
@Composable
fun rememberNowMillis(active: Boolean, intervalMillis: Long = 15_000L): Long {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        while (true) {
            now = System.currentTimeMillis()
            delay(intervalMillis)
        }
    }
    return now
}


/** 「群公告全文」对话框：横幅点开后看全文，可再跳到房间信息页。 */
@Composable
fun NoticeFullDialog(
    notice: RoomNotice,
    onOpenRoomInfo: () -> Unit,
    onDismiss: () -> Unit,
) {
    val s = LocalStrings.current
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.Campaign, contentDescription = null) },
        title = { Text(s.noticeTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(notice.text.ifBlank { s.noticeEmptyBracket }, style = MaterialTheme.typography.bodyMedium)
                Text(
                    buildString {
                        append(notice.readLabel(s))
                        notice.updatedByName?.takeIf { it.isNotBlank() }?.let {
                            append(" · ")
                            append(s.noticeUpdatedBy(it))
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(s.commonGotIt) } },
        dismissButton = {
            TextButton(onClick = onOpenRoomInfo) { Text(s.noticeOpenRoomInfo) }
        },
    )
}
