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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.aegis.chat.R
import androidx.compose.ui.unit.dp
import com.aegis.chat.data.Account
import com.aegis.chat.data.ServerEntry
import com.aegis.chat.i18n.LocalStrings
import kotlinx.coroutines.delay
import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow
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
    val s = LocalStrings.current
    var selectedId by remember { mutableStateOf(server.activeAccountId) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.Person, contentDescription = null) },
        title = { Text(s.authLoginWhichAccount) },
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
                TextButton(onClick = onAddAccount) { Text(s.authLoginWithOther) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    server.accounts.firstOrNull { it.id == selectedId }?.let(onSelect)
                },
            ) { Text(s.authSignIn) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.commonCancel) } },
    )
}

@Composable
fun LeaveServerDialog(
    server: ServerEntry,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val s = LocalStrings.current
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.Logout, contentDescription = null) },
        title = { Text(s.authSignOutConfirmTitle) },
        text = {
            Text(
                s.authSignOutConfirmBody(server.name) + s.authSignOutConfirmBody2,
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(s.commonLeave, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.commonCancel) } },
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
    /** 宿主提供的图片加载器（候选行头像）；null 时只显示首字母。 */
    loadImage: ImageLoader? = null,
) {
    val s = LocalStrings.current
    val context = LocalContext.current
    // 「发起私聊」的输入是**昵称或数字 ID**：昵称不唯一，所以输入（防抖 300ms）之后
    // 先给候选列表，点一个人把昵称填进输入框——宿主的 POST /rooms/dm 完全不用改。
    var candidates by remember { mutableStateOf<List<UserHit>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    LaunchedEffect(dmMode, name) {
        if (!dmMode) {
            candidates = emptyList()
            searching = false
            return@LaunchedEffect
        }
        val query = name.trim()
        if (query.isEmpty()) {
            candidates = emptyList()
            searching = false
            return@LaunchedEffect
        }
        delay(300)
        searching = true
        candidates = UserDirectory.search(context, query)
        searching = false
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (dmMode) s.dialogNewDm else s.homeNewChannel) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !dmMode,
                        onClick = { onModeChange(false) },
                        label = { Text(s.groupChannel) },
                    )
                    FilterChip(
                        selected = dmMode,
                        onClick = { onModeChange(true) },
                        label = { Text(s.uiDirectChat) },
                    )
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = onNameChange,
                    label = {
                        Text(if (dmMode) s.friendFieldNicknameOrId else s.dialogChannelName)
                    },
                    supportingText = {
                        Text(
                            if (dmMode) {
                                if (UserDirectory.isNumericQuery(name.trim())) {
                                    s.friendNumericByUid
                                } else {
                                    s.friendNicknameFuzzy
                                }
                            } else {
                                s.dialogChannelHint
                            },
                        )
                    },
                    singleLine = true,
                    enabled = !busy,
                    isError = error != null,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (dmMode) {
                    when {
                        searching && candidates.isEmpty() -> Text(
                            s.friendLookingUp,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        candidates.isEmpty() -> Unit
                        else -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                if (candidates.size > 1) s.friendMultipleMatches(candidates.size) else s.friendMultipleMatchesHint,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            candidates.take(4).forEach { hit ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = !busy) { onNameChange(hit.nickname) }
                                        .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    DirectoryAvatar(
                                        userId = hit.id,
                                        nickname = hit.nickname,
                                        initial = hit.nickname.take(1).ifBlank { "?" },
                                        color = MaterialTheme.colorScheme.primary,
                                        size = 32.dp,
                                        corner = 10.dp,
                                        load = loadImage,
                                    )
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            hit.nickname,
                                            style = MaterialTheme.typography.bodyLarge,
                                        )
                                        if (hit.uid != null) {
                                            // 唯一标识：同名的人靠这一行区分。
                                            Text(
                                                "ID ${hit.uid}",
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
                Text(if (dmMode) s.dialogNewDm else s.dialogCreateChannel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text(s.commonCancel) }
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
    val s = LocalStrings.current
    var remark by remember(current) { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(s.friendEditContact) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    s.dialogNicknameLine(nickname),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = remark,
                    onValueChange = { remark = it },
                    label = { Text(s.friendSetAlias) },
                    supportingText = { Text(s.friendAliasHint) },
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
                        Text(s.friendSavingAlias, style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (error != null) {
                    Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(remark.trim()) }, enabled = !busy) { Text(s.commonSave) }
        },
        dismissButton = {
            TextButton(onClick = { if (!busy) onDismiss() }, enabled = !busy) { Text(s.commonCancel) }
        },
    )
}

/** Auto-delete interval for one conversation (local-only, shown on the chat page). */
@Composable
fun FriendAutoDeleteDialog(current: String, onSelect: (String) -> Unit, onDismiss: () -> Unit) {
    val s = LocalStrings.current
    // The stored value stays stable (it is persisted per friend); only the label is translated.
    val options = listOf(
        FriendLocalPrefs.AUTO_DELETE_OFF to s.dialogAutoDeleteOff,
        "1 天" to s.timeDays(1),
        "7 天" to s.timeDays(7),
        "30 天" to s.timeDays(30),
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.friendAutoDeleteMessages) },
        text = {
            Column {
                Text(
                    s.dialogAutoDeleteScopeHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                options.forEach { (value, label) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(value) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = value == current, onClick = { onSelect(value) })
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(s.commonDone) } },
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
    val s = LocalStrings.current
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
        title = { Text(s.adminTransferOwner) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    s.dialogTransferBody,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(s.groupSearchMember) },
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
                            s.adminNoMatchingMember,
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
                Text(s.adminTransferConfirm, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text(s.commonCancel) }
        },
    )
}

private fun RoomMember.roleLabel(strings: Strings = stringsNow()): String = when (role) {
    RoomMember.ROLE_CREATOR -> strings.adminOwnerRole
    RoomMember.ROLE_ADMIN -> strings.groupAdmin
    else -> strings.groupMember
}
