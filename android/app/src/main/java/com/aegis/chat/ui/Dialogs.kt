package com.aegis.chat.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.aegis.chat.R
import androidx.compose.ui.unit.dp
import com.aegis.chat.data.Account
import com.aegis.chat.data.ServerEntry
import com.aegis.chat.net.RoomMember

/**
 * One server may hold several accounts (main + alt). Tapping such a server
 * asks which one to use, instead of silently logging into the last one.
 */
@Composable
fun AccountChooserDialog(
    server: ServerEntry,
    onDismiss: () -> Unit,
    onSelect: (Account) -> Unit,
    onAddAccount: () -> Unit,
) {
    var selectedId by remember { mutableStateOf(server.activeAccountId) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.Person, contentDescription = null) },
        title = { Text("登录哪个账号？") },
        text = {
            Column {
                Text(
                    "${server.name} · ${server.address}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                server.accounts.forEach { account ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedId = account.id }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        RadioButton(selected = account.id == selectedId, onClick = { selectedId = account.id })
                        Column {
                            Text(account.nickname, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                com.aegis.chat.net.LoginPolicy.accountSubtitle(
                                    loggedIn = account.loggedIn,
                                    lastUsed = account.lastUsed,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                TextButton(onClick = onAddAccount) { Text("使用其他账号登录") }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    server.accounts.firstOrNull { it.id == selectedId }?.let(onSelect)
                },
            ) { Text("登录") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
fun LeaveServerDialog(
    server: ServerEntry,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.Logout, contentDescription = null) },
        title = { Text("退出服务器？") },
        text = {
            Text(
                "退出「${server.name}」后，会删除本机上的这个服务器、它的账号和聊天记录。" +
                    "服务器上的账号不会被删除，之后可以重新扫码加入。",
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("退出", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/**
 * "New channel / new DM" dialog. Both paths hit the real REST endpoints
 * (`POST /rooms`, `POST /rooms/dm`); [busy]/[error] are driven by the host so a
 * failed request shows the backend reason instead of closing silently.
 */
@Composable
fun NewChatDialog(
    dmMode: Boolean,
    name: String,
    busy: Boolean,
    error: String?,
    onModeChange: (Boolean) -> Unit,
    onNameChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (dmMode) "发起私聊" else "新建频道") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !dmMode,
                        onClick = { onModeChange(false) },
                        label = { Text("频道") },
                    )
                    FilterChip(
                        selected = dmMode,
                        onClick = { onModeChange(true) },
                        label = { Text("私聊") },
                    )
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = onNameChange,
                    label = { Text(if (dmMode) "对方昵称" else "频道名称") },
                    supportingText = {
                        Text(
                            if (dmMode) {
                                "对方必须已经在这台服务器注册；已有私聊会直接打开。"
                            } else {
                                "频道创建后只有创建者能加入，未读用户稍后可通过私聊找到你。"
                            },
                        )
                    },
                    singleLine = true,
                    enabled = !busy,
                    isError = error != null,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (error != null) {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !busy && name.isNotBlank()) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Text(if (dmMode) "发起私聊" else "创建频道")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") }
        },
    )
}

// ---------------------------------------------------------------------------
// Friend settings dialogs: remark (server-side PATCH) and auto-delete (local).
// ---------------------------------------------------------------------------

/** Edit the remark of a friend; saved through `PATCH /friends/:nickname`. */
@Composable
fun EditFriendRemarkDialog(
    nickname: String,
    current: String,
    busy: Boolean = false,
    error: String? = null,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var remark by remember(current) { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("编辑联系人信息") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "昵称：$nickname",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = remark,
                    onValueChange = { remark = it },
                    label = { Text("备注名") },
                    supportingText = { Text("只显示给你自己；留空则恢复显示昵称") },
                    singleLine = true,
                    enabled = !busy,
                    isError = error != null,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (busy) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text("正在保存备注…", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (error != null) {
                    Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(remark.trim()) }, enabled = !busy) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = { if (!busy) onDismiss() }, enabled = !busy) { Text("取消") }
        },
    )
}

/** Auto-delete interval for one conversation (local-only, shown on the chat page). */
@Composable
fun FriendAutoDeleteDialog(current: String, onSelect: (String) -> Unit, onDismiss: () -> Unit) {
    val options = listOf(
        FriendLocalPrefs.AUTO_DELETE_OFF,
        "1 天",
        "7 天",
        "30 天",
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("自动删除消息") },
        text = {
            Column {
                Text(
                    "仅在本机生效：聊天页顶部会显示当前设置；切换设备后需要重新设置。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                options.forEach { option ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(option) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = option == current, onClick = { onSelect(option) })
                        Text(option, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
    )
}

/**
 * Owner-only "转让服主" dialog: search members, pick one, confirm twice.
 * The transfer is irreversible — the host performs `POST /admin/transfer-owner`
 * and then refreshes owner state so the management entries disappear.
 */
@Composable
fun TransferServerOwnerDialog(
    members: List<RoomMember>,
    busy: Boolean = false,
    error: String? = null,
    onConfirm: (nickname: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<RoomMember?>(null) }
    val filtered = remember(members, query) {
        val q = query.trim()
        if (q.isEmpty()) members else members.filter {
            it.nickname.contains(q, ignoreCase = true) || it.id.contains(q, ignoreCase = true)
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("转让服主") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "选择一个服务器成员接任服主。转让后你会变成普通成员，管理入口会消失；" +
                        "此操作不可撤销。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("搜索成员昵称") },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                Column(
                    modifier = Modifier
                        .heightIn(max = 280.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (filtered.isEmpty()) {
                        Text(
                            "没有匹配的成员",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    filtered.forEach { member ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !busy) { selected = member }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = selected?.id == member.id,
                                onClick = { if (!busy) selected = member },
                            )
                            Column(Modifier.weight(1f)) {
                                Text(
                                    member.nickname.ifBlank { member.id },
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 1,
                                )
                                Text(
                                    member.roleLabel(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && selected != null,
                onClick = {
                    val target = selected ?: return@TextButton
                    if (busy) return@TextButton
                    onConfirm(target.nickname)
                },
            ) {
                if (busy) {
                    Md3LoadingIndicator(size = 16.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Text("确认转让", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text("取消") }
        },
    )
}

private fun RoomMember.roleLabel(): String = when (role) {
    RoomMember.ROLE_CREATOR -> "服主 / 创建者"
    RoomMember.ROLE_ADMIN -> "管理员"
    else -> "成员"
}
