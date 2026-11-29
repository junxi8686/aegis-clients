package com.aegis.chat.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.widget.Toast
import com.aegis.chat.data.Friend
import com.aegis.chat.i18n.LocalStrings
import com.aegis.chat.net.InviteLinkDto
import com.aegis.chat.net.JoinPreviewDto
import com.aegis.chat.net.JoinRequestDto
import com.aegis.chat.net.RoomDto
import com.aegis.chat.net.RoomMember
import com.aegis.chat.net.RoomPermissions
import com.aegis.chat.net.memberCountOrSize
import kotlinx.coroutines.delay

// ---------------------------------------------------------------------------
// Group / channel management (backend 1.3.0): roles, permissions, invite
// links, join approval, member administration, leave/delete.
// ---------------------------------------------------------------------------

/**
 * 群成员页开着时的兜底轮询周期。
 *
 * WS 的 `members` 快照不会重放（断线/后台期间的进出群都收不到），所以这一页
 * 开着的时候自己每 20 秒拉一次；配合 WS 的即时帧，用户看不到「要手动刷新」。
 */
private const val GROUP_INFO_MEMBERS_POLL_MS = 20_000L

/** Chinese label for a backend role. */
fun roleLabel(role: String): String = when (role) {
    RoomMember.ROLE_CREATOR -> "群主"
    RoomMember.ROLE_ADMIN -> "管理员"
    else -> "成员"
}

@Composable
fun GroupRoleBadge(role: String) {
    val label = roleLabel(role)
    val container = when (role) {
        RoomMember.ROLE_CREATOR -> MaterialTheme.colorScheme.primaryContainer
        RoomMember.ROLE_ADMIN -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val content = when (role) {
        RoomMember.ROLE_CREATOR -> MaterialTheme.colorScheme.onPrimaryContainer
        RoomMember.ROLE_ADMIN -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(shape = RoundedCornerShape(6.dp), color = container, contentColor = content) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/**
 * Group/channel information & administration page.
 *
 * All state is host-owned (MainActivity + ChatSession) so backend errors and WS
 * updates are reflected immediately; the screen only renders and calls back.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupInfoScreen(
    room: RoomDto,
    myId: String,
    joinRequests: List<JoinRequestDto>,
    inviteLink: InviteLinkDto?,
    inviteUrl: String?,
    friendCandidates: List<String>,
    busy: Boolean,
    error: String?,
    onBack: () -> Unit,
    onSaveInfo: (name: String, description: String) -> Unit,
    onUpdatePermissions: (RoomPermissions) -> Unit,
    onSetJoinApproval: (Boolean) -> Unit,
    onPromote: (RoomMember) -> Unit,
    onDemote: (RoomMember) -> Unit,
    onRemoveMember: (RoomMember) -> Unit,
    onAddMember: (nickname: String) -> Unit,
    onGenerateInviteLink: (reset: Boolean) -> Unit,
    onRefreshJoinRequests: () -> Unit,
    onApproveRequest: (JoinRequestDto) -> Unit,
    onRejectRequest: (JoinRequestDto) -> Unit,
    onLeave: () -> Unit,
    onDelete: () -> Unit,
    // -- 0.1.1：群公告板 / 禁言 / 群主转让 ----------------------------------
    /** 房间公告板（`GET /rooms/:id/notice`）；null = 还没取到或没有公告板。 */
    notice: RoomNotice? = null,
    noticeBusy: Boolean = false,
    /** 管理员保存公告（空字符串 = 清除）。 */
    onSaveNotice: (String) -> Unit = {},
    /** 全员禁言状态（`GET /rooms` 的 `muteAll` / `muteAllUntil`）。 */
    muteAll: Boolean = false,
    muteAllUntil: Long? = null,
    /** memberId → 个人禁言到期时间（`members[].muteUntil`）。 */
    memberMuteUntil: Map<String, Long> = emptyMap(),
    /** 全员禁言开关：`untilMinutes` = null 表示永久。 */
    onSetMuteAll: (Boolean, Int?) -> Unit = { _, _ -> },
    /** 单人禁言：`minutes` = 0 解除。 */
    onMuteMember: (RoomMember, Int) -> Unit = { _, _ -> },
    /** 群主转让（`POST /rooms/:id/transfer-owner`）。 */
    onTransferOwner: (RoomMember) -> Unit = {},
    // -- 0.1.x：群文件 / 精华消息 / 群名片（新文件里的界面，这里只加入口）-------
    /**
     * 「群文件 / 相册 / 语音」入口（`RoomFilesScreen`）。
     * 宿主接好导航再传；为 null 时这一行不出现，避免死按钮。
     */
    onOpenFiles: (() -> Unit)? = null,
    /** 「精华消息」入口（`HighlightsScreen`），同上。 */
    onOpenHighlights: (() -> Unit)? = null,
    /** 我在本群的昵称（群名片）；空串 = 未设置（服务端 `members[].cardName`）。 */
    myCardName: String = "",
    /** 保存群名片：宿主调 `PUT /rooms/:id/members/me/card`。 */
    onSaveCardName: (String) -> Unit = {},
    /**
     * 成员列表**自动**刷新（`GET /rooms/:id/members`）。
     *
     * 有人被拉进来 / 退群 / 改群名片时，只要 WS 断过一次，客户端就收不到那几帧
     * （服务端的 `members` 快照不会重放），以前只能退出再进这一页才看到新成员。
     * 这一页开着的时候按 [GROUP_INFO_MEMBERS_POLL_MS] 兜底轮询一次，配合 WS 帧，
     * 用户不需要任何手动下拉/重进。
     */
    onRefreshMembers: () -> Unit = {},
) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val myRole = room.roleOf(myId)
    val permissions = room.permissionsFor(myId)
    val isCreator = myRole == RoomMember.ROLE_CREATOR
    val canManage = isCreator || myRole == RoomMember.ROLE_ADMIN
    val canChangeInfo = permissions.changeInfo || canManage
    // 禁言相关文案走 i18n 词条（「已开启全员禁言」与「你被禁言了」是两件事，
    // 不能共用一条，见下面「我的禁言状态」卡片）。
    val s = LocalStrings.current

    var search by remember(room.id) { mutableStateOf("") }
    // 本地过滤带 200ms 防抖：打字时不再每个字符都重排整个成员列表。
    val debouncedSearch = rememberDebouncedText(search)
    // 禁言倒计时只在真的有人被禁言时才起计时器。
    val nowMillis = rememberNowMillis(
        active = muteAll || memberMuteUntil.values.any { it > System.currentTimeMillis() },
    )
    var noticeEditOpen by remember(room.id) { mutableStateOf(false) }
    var transferPickerOpen by remember(room.id) { mutableStateOf(false) }
    var transferTarget by remember(room.id) { mutableStateOf<RoomMember?>(null) }
    var editOpen by remember(room.id) { mutableStateOf(false) }
    var addMemberOpen by remember(room.id) { mutableStateOf(false) }
    var confirmLeave by remember(room.id) { mutableStateOf(false) }
    var confirmDelete by remember(room.id) { mutableStateOf(false) }
    var pendingAction by remember(room.id) { mutableStateOf<Pair<String, RoomMember>?>(null) }
    var cardNameOpen by remember(room.id) { mutableStateOf(false) }

    LaunchedEffect(room.id) { onRefreshJoinRequests() }

    // 成员列表兜底刷新：进这一页先补一次，之后每 GROUP_INFO_MEMBERS_POLL_MS 一次。
    // 只在页面开着时跑（effect 随组合销毁），离开这一页就停，不会在后台打请求。
    //
    // 回调用 `rememberUpdatedState` 拿最新的那一份，**不能**把 lambda 当 key：
    // 宿主每次重组都会传一个新的 lambda，key 一变 effect 就重启 → 立刻再请求一次
    // → 状态变化再重组，变成请求风暴。
    val refreshMembersNow by rememberUpdatedState(onRefreshMembers)
    LaunchedEffect(room.id) {
        refreshMembersNow()
        while (true) {
            delay(GROUP_INFO_MEMBERS_POLL_MS)
            refreshMembersNow()
        }
    }

    Scaffold(
        topBar = {
            AppTopBar(
                title = if (room.isChannel) "# ${room.name}" else room.name,
                subtitle = buildString {
                    append(if (room.isChannel) "频道" else "群聊")
                    append(" · ")
                    append(roleLabel(myRole))
                    append(" · ")
                    // 纯展示：compact 列表只有 memberCount，没有 members 数组。
                    append("${room.memberCountOrSize()} 人")
                    if (room.joinApproval) append(" · 需要审批")
                    // 1.6.0 tombstone: the creator account was soft-deleted.
                    if (room.creatorDeleted) {
                        append(" · 群主：已注销用户")
                    } else if (room.creatorDisplayName.isNotBlank()) {
                        append(" · 群主：${room.creatorDisplayName}")
                    }
                },
                onBack = onBack,
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(bottom = 32.dp),
        ) {
            if (error != null || busy) {
                item {
                    Surface(
                        color = if (error != null) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.secondaryContainer
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = error ?: "正在同步服务器…",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (error != null) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            },
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
            }

            // 群公告板（房间信息页顶部）：全文 + 「已读 8/12」，管理员可编辑。
            item(key = "notice-card") {
                NoticeCard(
                    notice = notice,
                    canEdit = canManage,
                    busy = noticeBusy || busy,
                    onEdit = { noticeEditOpen = true },
                )
            }

            // Header
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Avatar(
                                text = if (room.isChannel) "#" else room.name.take(1).ifBlank { "群" },
                                color = MaterialTheme.colorScheme.primary,
                                size = 56.dp,
                                corner = 18.dp,
                            )
                            Column(Modifier.weight(1f)) {
                                Text(room.name, style = MaterialTheme.typography.titleLarge)
                                Text(
                                    if (room.creatorDeleted) {
                                        "群主：已注销用户 · ${room.memberCountOrSize()} 人"
                                    } else {
                                        "群主：${room.member(room.creatorId)?.nickname ?: "未知"} · ${room.memberCountOrSize()} 人"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            GroupRoleBadge(myRole)
                        }
                        Text(
                            if (room.description.isBlank()) "没有群描述" else room.description,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (room.isChannel) {
                            val adminsOnly = !permissions.sendMessages && !canManage
                            Text(
                                text = if (adminsOnly) "当前状态：仅管理员可发言（你只能阅读）" else "当前状态：成员可以发言",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (adminsOnly) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (canChangeInfo) {
                            OutlinedButton(onClick = { editOpen = true }, enabled = !busy) {
                                Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("编辑名称/描述")
                            }
                        }
                    }
                }
            }

            // 0.1.x：群工具入口（群文件 / 精华消息 / 我在本群的昵称）。
            // 界面在 RoomFilesScreen.kt 的 GroupExtrasToolsCard；这里只接线。
            // 私聊没有「群文件」也没有群名片，整张卡不出现。
            if (!room.isDm) {
                item(key = "group-extras-tools") {
                    GroupExtrasToolsCard(
                        cardName = myCardName,
                        onOpenFiles = onOpenFiles,
                        onOpenHighlights = onOpenHighlights,
                        onEditCardName = { cardNameOpen = true },
                    )
                }
            }

            // 0.1.13 我的禁言状态：**全员禁言不是「你被禁言了」**。
            // 两件事分开说（全员是管理员的设置，个人禁言才是针对我），
            // 数据来自 `announcement.meta()` 合并后的实时快照，WS 帧一到就变，
            // 不需要退出重进这一页，也不需要我先去发一条消息撞 403。
            if (!room.isDm) {
                val myPersonalMuteUntil = memberMuteUntil[myId] ?: 0L
                val muteAllLive = muteAll && (muteAllUntil == null || muteAllUntil > nowMillis)
                when {
                    muteAllLive -> item(key = "my-mute-state") {
                        MyMuteStateCard(
                            title = s.muteAllComposer,
                            caption = Mutes.muteAllCaption(muteAllUntil, nowMillis, s),
                            emphasised = myPersonalMuteUntil > nowMillis,
                        )
                    }

                    myPersonalMuteUntil > nowMillis -> item(key = "my-mute-state") {
                        MyMuteStateCard(
                            title = s.muteStateMuted,
                            caption = Mutes.countdownText(myPersonalMuteUntil, nowMillis, s),
                            emphasised = true,
                        )
                    }
                }
            }

            // Permissions (creator/admin)
            if (canManage) {
                item { SectionLabel("成员权限（默认权限）") }
                // 0.1.1：全员禁言（QQ 招牌）——Switch + 到期时间 SegmentedButton。
                if (!room.isDm) {
                    item(key = "mute-all") {
                        MuteAllCard(
                            muteAll = muteAll,
                            muteAllUntil = muteAllUntil,
                            nowMillis = nowMillis,
                            busy = busy,
                            onToggle = { enabled, minutes -> onSetMuteAll(enabled, minutes) },
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                }
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                    ) {
                        Column(Modifier.padding(8.dp)) {
                            val current = room.defaultPermissions
                                ?: permissions
                            PermissionSwitchRow(
                                title = "仅管理员可发言",
                                subtitle = "关闭后普通成员可以在频道里发消息",
                                checked = !current.sendMessages,
                                enabled = !busy,
                                onCheckedChange = { adminsOnly ->
                                    onUpdatePermissions(current.copy(sendMessages = !adminsOnly))
                                },
                            )
                            PermissionSwitchRow(
                                title = "允许成员置顶消息",
                                checked = current.pinMessages,
                                enabled = !busy,
                                onCheckedChange = { onUpdatePermissions(current.copy(pinMessages = it)) },
                            )
                            PermissionSwitchRow(
                                title = "允许成员邀请好友",
                                checked = current.inviteUsers,
                                enabled = !busy,
                                onCheckedChange = { onUpdatePermissions(current.copy(inviteUsers = it)) },
                            )
                            PermissionSwitchRow(
                                title = "允许成员移除成员",
                                checked = current.kickUsers,
                                enabled = !busy,
                                onCheckedChange = { onUpdatePermissions(current.copy(kickUsers = it)) },
                            )
                            PermissionSwitchRow(
                                title = "允许成员修改群信息",
                                checked = current.changeInfo,
                                enabled = !busy,
                                onCheckedChange = { onUpdatePermissions(current.copy(changeInfo = it)) },
                            )
                            PermissionSwitchRow(
                                title = "允许成员删除他人消息",
                                checked = current.deleteMessages,
                                enabled = !busy,
                                onCheckedChange = { onUpdatePermissions(current.copy(deleteMessages = it)) },
                            )
                            HorizontalDivider(Modifier.padding(vertical = 4.dp))
                            PermissionSwitchRow(
                                title = "加入需要管理员审批",
                                subtitle = "开启后通过邀请链接加入需要在此页审批",
                                checked = room.joinApproval,
                                enabled = !busy,
                                onCheckedChange = { onSetJoinApproval(it) },
                            )
                        }
                    }
                }

                // Join requests
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SectionLabel("加入申请 · ${joinRequests.size}")
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = onRefreshJoinRequests, enabled = !busy) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("刷新")
                        }
                    }
                }
                if (joinRequests.isEmpty()) {
                    item { EmptyHint("没有待处理的加入申请") }
                } else {
                    items(joinRequests, key = { "jq-${it.id}" }) { request ->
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
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Avatar(request.nickname.take(1).ifBlank { "?" }, MaterialTheme.colorScheme.primary, size = 36.dp, corner = 12.dp)
                                Column(Modifier.weight(1f)) {
                                    Text(request.nickname, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        request.message?.takeIf { it.isNotBlank() } ?: "申请加入",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Button(onClick = { onApproveRequest(request) }, enabled = !busy) { Text("通过") }
                                TextButton(onClick = { onRejectRequest(request) }, enabled = !busy) { Text("拒绝") }
                            }
                        }
                    }
                }
            }

            // Invite link (needs inviteUsers permission)
            if (permissions.inviteUsers) {
                item { SectionLabel("邀请链接") }
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                    ) {
                        Column(
                            Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            if (inviteLink != null && inviteUrl != null) {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = Color.White,
                                    modifier = Modifier.padding(4.dp),
                                ) {
                                    QrImage(
                                        content = inviteUrl,
                                        size = 640,
                                        contentDescription = "群邀请二维码",
                                        modifier = Modifier.size(180.dp),
                                    )
                                }
                                Text(
                                    inviteUrl,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = {
                                            clipboard.setText(AnnotatedString(inviteUrl))
                                            Toast.makeText(context, "邀请链接已复制", Toast.LENGTH_SHORT).show()
                                        },
                                    ) {
                                        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("复制")
                                    }
                                    OutlinedButton(onClick = { onGenerateInviteLink(true) }, enabled = !busy) {
                                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("重置链接")
                                    }
                                }
                            } else {
                                Icon(Icons.Filled.QrCode2, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Text(
                                    if (room.joinApproval) {
                                        "生成邀请链接后，对方加入需要你在这里审批。"
                                    } else {
                                        "生成邀请链接后，对方扫码/点链接即可直接加入。"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Button(onClick = { onGenerateInviteLink(false) }, enabled = !busy) {
                                    Icon(Icons.Filled.QrCode2, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("生成邀请链接")
                                }
                            }
                        }
                    }
                }
            }

            // Members
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // 人数用 memberCount（compact 列表没有 members 明细），列表本身仍读 members。
                    SectionLabel("成员 · ${room.memberCountOrSize()}")
                    Spacer(Modifier.weight(1f))
                    if (permissions.inviteUsers) {
                        TextButton(onClick = { addMemberOpen = true }, enabled = !busy) {
                            Icon(Icons.Filled.PersonAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("添加成员")
                        }
                    }
                }
            }
            item {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("搜索成员昵称") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = if (search.isNotEmpty()) {
                        {
                            IconButton(onClick = { search = "" }) {
                                Icon(Icons.Filled.Close, contentDescription = "清除搜索")
                            }
                        }
                    } else {
                        null
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                )
            }
            // 按角色分组（群主 / 管理员 / 成员），组内保持服务端顺序。
            val sections = MemberDirectory.group(room.members, debouncedSearch, myId)
            MemberDirectory.filterHint(debouncedSearch, sections.sumOf { it.members.size })?.let { hint ->
                item(key = "member-search-hint") {
                    Text(
                        hint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
            }
            if (sections.isEmpty()) {
                item { EmptyHint("没有匹配的成员") }
            }
            sections.forEach { section ->
                item(key = "member-section-${section.role}") {
                    SectionLabel("${section.title} · ${section.members.size}")
                }
                items(section.members, key = { "member-${it.id}" }) { member ->
                    MemberAdminRow(
                        member = member,
                        myId = myId,
                        myRole = myRole,
                        muteUntil = memberMuteUntil[member.id],
                        nowMillis = nowMillis,
                        canKick = permissions.kickUsers || canManage,
                        busy = busy,
                        onPromote = { onPromote(member) },
                        onDemote = { onDemote(member) },
                        onMute = { minutes -> onMuteMember(member, minutes) },
                        onRemove = { pendingAction = "remove" to member },
                    )
                }
            }

            // 群主区：转让群主（不可撤销，二次确认）。
            if (isCreator) {
                item(key = "transfer-owner") {
                    TransferOwnerSection(
                        selectedNickname = transferTarget?.nickname,
                        busy = busy,
                        onTransfer = { transferPickerOpen = true },
                    )
                }
            }

            // Leave / delete
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { confirmLeave = true },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("退出${if (room.isChannel) "频道" else "群聊"}")
                    }
                    if (isCreator) {
                        OutlinedButton(
                            onClick = { confirmDelete = true },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                            Spacer(Modifier.width(8.dp))
                            Text("删除${if (room.isChannel) "频道" else "群聊"}", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }

    if (editOpen) {
        var name by remember(room.id) { mutableStateOf(room.name) }
        var description by remember(room.id) { mutableStateOf(room.description) }
        AlertDialog(
            onDismissRequest = { if (!busy) editOpen = false },
            title = { Text("编辑群信息") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("名称") },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = description,
                        onValueChange = { description = it },
                        label = { Text("描述") },
                        minLines = 2,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (error != null) {
                        Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy && name.isNotBlank(),
                    onClick = {
                        onSaveInfo(name.trim(), description.trim())
                        editOpen = false
                    },
                ) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editOpen = false }) { Text("取消") } },
        )
    }

    if (addMemberOpen) {
        var nickname by remember(room.id) { mutableStateOf("") }
        val existing = room.members.map { it.nickname.lowercase() }.toSet()
        val candidates = friendCandidates.filter { it.lowercase() !in existing }
        AlertDialog(
            onDismissRequest = { if (!busy) addMemberOpen = false },
            title = { Text("邀请成员进群") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = nickname,
                        onValueChange = { nickname = it },
                        label = { Text("好友昵称") },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (candidates.isNotEmpty()) {
                        Text("从好友选择", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        candidates.forEach { friend ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { nickname = friend },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Avatar(friend.take(1).ifBlank { "?" }, MaterialTheme.colorScheme.primary, size = 32.dp, corner = 10.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(friend, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                                TextButton(onClick = { onAddMember(friend); addMemberOpen = false }, enabled = !busy) {
                                    Text("发邀请")
                                }
                            }
                        }
                    }
                    if (error != null) {
                        Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    Text(
                        // 0.1.14 审核制：这里只是发一条邀请，对方在通讯录「群审核」里同意后才进群。
                        "只能邀请自己的好友。发出邀请后对方要在通讯录「群审核」里同意才会进群。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy && nickname.isNotBlank(),
                    onClick = {
                        onAddMember(nickname.trim())
                        addMemberOpen = false
                    },
                ) { Text("发邀请") }
            },
            dismissButton = { TextButton(onClick = { addMemberOpen = false }) { Text("取消") } },
        )
    }

    val action = pendingAction
    if (action != null) {
        val member = action.second
        AlertDialog(
            onDismissRequest = { pendingAction = null },
            title = { Text("移除成员？") },
            text = { Text("确定把 ${member.nickname} 移出${if (room.isChannel) "频道" else "群聊"}吗？对方需要重新通过邀请加入。") },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        onRemoveMember(member)
                        pendingAction = null
                    },
                ) { Text("移除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingAction = null }) { Text("取消") } },
        )
    }

    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text("退出${if (room.isChannel) "频道" else "群聊"}？") },
            text = { Text("退出后需要重新通过邀请链接才能加入，历史消息将不再可见。") },
            confirmButton = {
                TextButton(enabled = !busy, onClick = { confirmLeave = false; onLeave() }) {
                    Text("退出", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("取消") } },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除${if (room.isChannel) "频道" else "群聊"}？") },
            text = { Text("这是房主操作：房间和其中的全部消息会被永久删除，所有成员都会被移出。") },
            confirmButton = {
                TextButton(enabled = !busy, onClick = { confirmDelete = false; onDelete() }) {
                    Text("永久删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
        )
    }

    // 群公告编辑（M3 ModalBottomSheet + 多行输入）。
    if (noticeEditOpen) {
        NoticeEditSheet(
            initial = notice?.text.orEmpty(),
            busy = noticeBusy,
            error = error,
            onSave = { text ->
                onSaveNotice(text)
                noticeEditOpen = false
            },
            onDismiss = { noticeEditOpen = false },
        )
    }

    // 我在本群的昵称（群名片，≤32 字）。
    if (cardNameOpen) {
        GroupCardNameDialog(
            initial = myCardName,
            busy = busy,
            onDismiss = { cardNameOpen = false },
            onSave = { name ->
                onSaveCardName(name)
                cardNameOpen = false
            },
        )
    }

    // 群主转让第一步：选一位成员。
    if (transferPickerOpen) {
        val candidates = room.members.filter { it.id != myId && !it.deleted }
        AlertDialog(
            onDismissRequest = { transferPickerOpen = false },
            title = { Text("转让群主给谁？") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (candidates.isEmpty()) {
                        Text("这间房没有其他可以接收群主的成员。")
                    }
                    candidates.forEach { candidate ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable {
                                    transferTarget = candidate
                                    transferPickerOpen = false
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            DirectoryAvatar(
                                userId = candidate.id,
                                nickname = candidate.nickname,
                                initial = candidate.nickname.take(1).ifBlank { "?" },
                                color = MaterialTheme.colorScheme.primary,
                                size = 32.dp,
                                corner = 10.dp,
                            )
                            Text(
                                candidate.nickname,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f),
                            )
                            GroupRoleBadge(candidate.role)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { transferPickerOpen = false }) { Text("取消") } },
        )
    }

    // 群主转让第二步：二次确认（说明不可撤销，按钮用 error 色）。
    transferTarget?.let { target ->
        TransferOwnerDialog(
            member = target,
            busy = busy,
            onConfirm = {
                onTransferOwner(target)
                transferTarget = null
            },
            onDismiss = { transferTarget = null },
        )
    }
}

@Composable
private fun PermissionSwitchRow(
    title: String,
    checked: Boolean,
    enabled: Boolean,
    subtitle: String? = null,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

/** Create a group chat (name/description/approval) — real `POST /rooms` kind=group. */
@Composable
fun CreateGroupDialog(
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onCreate: (name: String, description: String, joinApproval: Boolean) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var joinApproval by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("新建群聊") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("群聊名称") },
                    singleLine = true,
                    enabled = !busy,
                    isError = error != null,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("描述（可选）") },
                    minLines = 2,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("加入需要管理员审批", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "开启后通过邀请链接加入需要审批",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = joinApproval, onCheckedChange = { joinApproval = it }, enabled = !busy)
                }
                if (error != null) {
                    Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && name.isNotBlank(),
                onClick = { onCreate(name.trim(), description.trim(), joinApproval) },
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Text("创建群聊")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") } },
    )
}

/**
 * Join a group/channel by invite link or code: preview from `GET /join/:code`,
 * then `POST /rooms/join` (or `/rooms/join-request` when approval is required).
 */
@Composable
fun JoinGroupDialog(
    preview: JoinPreviewDto?,
    initialCode: String = "",
    busy: Boolean,
    error: String?,
    notice: String?,
    onDismiss: () -> Unit,
    onPreview: (String) -> Unit,
    onJoin: (code: String, message: String) -> Unit,
    /** Name-search results (backend `GET /rooms/search`), 1.8.0 flow. */
    searchResults: List<com.aegis.chat.net.RoomSearchDto> = emptyList(),
    searchBusy: Boolean = false,
    searchError: String? = null,
    onSearch: ((String) -> Unit)? = null,
    /** `POST /rooms/:id/join` by room id from a search result. */
    onJoinRoomId: ((roomId: String, message: String) -> Unit)? = null,
) {
    var input by remember(initialCode) { mutableStateOf(initialCode) }
    var message by remember { mutableStateOf("") }
    var searchQuery by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("加入群聊/频道") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("邀请链接或邀请码") },
                    placeholder = { Text("https://…/api/v1/join/XXXX 或 邀请码") },
                    singleLine = false,
                    maxLines = 3,
                    enabled = !busy,
                    isError = error != null,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(
                    onClick = { onPreview(input.trim()) },
                    enabled = !busy && input.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("预览群信息") }
                val current = preview
                if (current != null) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                if (current.kind == "channel") "# ${current.name}" else current.name,
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                "${if (current.kind == "channel") "频道" else "群聊"} · ${current.memberCount} 人" +
                                    if (current.joinApproval) " · 需要管理员审批" else "",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (current.description.isNotBlank()) {
                                Text(current.description, style = MaterialTheme.typography.bodySmall)
                            }
                            if (current.alreadyMember) {
                                Text(
                                    "你已经是这个会话的成员",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                    if (current.joinApproval && !current.alreadyMember) {
                        OutlinedTextField(
                            value = message,
                            onValueChange = { message = it },
                            label = { Text("申请留言（可选）") },
                            singleLine = true,
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                if (error != null) {
                    Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (notice != null) {
                    Text(notice, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                // 1.8.0: search by name, then join/apply by roomId (no invite code).
                if (onSearch != null) {
                    HorizontalDivider()
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = { Text("按名称搜索群聊/频道") },
                        placeholder = { Text("例如 dev-team") },
                        singleLine = true,
                        enabled = !searchBusy && !busy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(
                        onClick = { onSearch(searchQuery.trim()) },
                        enabled = !searchBusy && !busy && searchQuery.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (searchBusy) "搜索中…" else "搜索") }
                    if (searchError != null) {
                        Text(
                            searchError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    searchResults.forEach { room ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        if (room.kind == "channel") "# ${room.name}" else room.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Text(
                                        "${if (room.kind == "channel") "频道" else "群聊"} · ${room.memberCount} 人" +
                                            if (room.joinApproval) " · 需审批" else "",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                TextButton(
                                    enabled = !searchBusy && !busy,
                                    onClick = { onJoinRoomId?.invoke(room.id, message.trim()) },
                                ) { Text(if (room.joinApproval) "申请" else "加入") }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val current = preview
            val canJoin = current != null && !current.alreadyMember && !busy && input.isNotBlank()
            TextButton(
                enabled = canJoin,
                onClick = {
                    onJoin(input.trim(), message.trim())
                },
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Text(if (current?.joinApproval == true) "提交申请" else "加入")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") } },
    )
}

/** Compact role/permission summary used by the chat screen read-only banner. */
@Composable
fun ChannelReadOnlyBanner(role: String) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Filled.Shield,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Text(
                text = "频道仅管理员可发言（你是${roleLabel(role)}，只能阅读）",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 「我的禁言状态」（0.1.13）
// ---------------------------------------------------------------------------

/**
 * 群信息页里的一句话状态卡：**全员禁言**与**个人禁言**分开说。
 *
 * - 全员禁言：[title] = 「已开启全员禁言」，副行是剩余时间/永久；
 * - 个人禁言：[title] = 「已禁言」，副行是倒计时（到期后这张卡自己消失）。
 *
 * 之所以不用 `error` 红字铺满：全员禁言是管理员的设置，不该让每个成员都以为
 * 自己被处罚；只有**我**确实发不了话时才用 error 语义色。
 */
@Composable
private fun MyMuteStateCard(
    title: String,
    caption: String?,
    emphasised: Boolean,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Filled.Shield,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = if (emphasised) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (emphasised) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
                if (!caption.isNullOrBlank()) {
                    Text(
                        text = caption,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 群聊右上角「邀请别人加入群聊」（0.1.14 审核制）
// ---------------------------------------------------------------------------

/**
 * 群聊里唯一的人邀请入口：**只邀请进当前这个群**（不是邀请进服务器）。
 *
 * 审核制：点「邀请」只发一条 pending 邀请，对方在通讯录「群审核 → 收到的邀请」里
 * 点同意之后才真的进群，所以这里的文案是「等待对方同意」，不是「已加入」。
 * 已经在群里的好友直接禁用（服务端会 409），已注销的也禁用。
 */
@Composable
fun GroupInviteFriendsDialog(
    roomName: String,
    friends: List<Friend>,
    /** 已在群里的成员 id（服务端成员列表；低带宽 compact 模式下可能为空）。 */
    memberIds: Set<String> = emptySet(),
    /** 已在群里的成员小写昵称，跟 [Friend.name] 对。 */
    memberNicknames: Set<String> = emptySet(),
    busy: Boolean = false,
    error: String? = null,
    onDismiss: () -> Unit,
    onInvite: (List<String>) -> Unit,
) {
    var picked by remember { mutableStateOf<Set<String>>(emptySet()) }
    val invitable = remember(friends, memberIds, memberNicknames) {
        friends.filter {
            !it.deleted &&
                it.id !in memberIds &&
                it.name.lowercase() !in memberNicknames
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("邀请别人加入群聊") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "只邀请进「${roomName.trim().ifBlank { "这个群聊" }}」，不是邀请进服务器。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (invitable.isEmpty()) {
                    Text(
                        text = if (friends.isEmpty()) {
                            "还没有好友：先在通讯录「加好友」里发验证，通过后再邀请。"
                        } else {
                            "好友都已经在这个群里了。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                invitable.forEach { friend ->
                    val checked = friend.name in picked
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = !busy) {
                                picked = if (checked) picked - friend.name else picked + friend.name
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = checked, onCheckedChange = null, enabled = !busy)
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = friend.name,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = friend.remark.ifBlank { "好友" },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (error != null) {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Text(
                    text = "发出去之后对方会在通讯录「群审核」里看到这条邀请，同意后才进群。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onInvite(picked.toList()) },
                enabled = !busy && picked.isNotEmpty(),
            ) {
                Text(
                    if (busy) "发送中…"
                    else if (picked.isEmpty()) "邀请" else "邀请 ${picked.size} 人",
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") }
        },
    )
}
