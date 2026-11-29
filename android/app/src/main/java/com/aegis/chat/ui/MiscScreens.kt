package com.aegis.chat.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Laptop
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.aegis.chat.i18n.LocalStrings
import com.aegis.chat.data.DeviceItem
import com.aegis.chat.net.AdminSettings
import com.aegis.chat.net.RoomMember
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------------
// 其余独立屏：设备管理、服务器设置。
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicesScreen(
    onBack: () -> Unit,
    devices: List<DeviceItem> = emptyList(),
    loading: Boolean = false,
    error: String? = null,
    busy: Boolean = false,
    onRefresh: () -> Unit = {},
    onRevoke: (DeviceItem) -> Unit = {},
    onRevokeOthers: () -> Unit = {},
    /** 我的 → 设备管理 → 「迁移到新手机」（0.1.6 换手机向导）。 */
    onMigrate: () -> Unit = {},
) {
    val s = LocalStrings.current
    var revokeTarget by remember { mutableStateOf<DeviceItem?>(null) }
    var confirmRevokeOthers by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            AppTopBar(
                title = "设备管理",
                subtitle = "登录这个账号的设备",
                onBack = onBack,
                actions = {
                    IconButton(onClick = onRefresh, enabled = !loading) {
                        Icon(Icons.Filled.Refresh, contentDescription = "刷新设备")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item {
                Box(Modifier.padding(16.dp)) {
                    InfoCard(
                        icon = Icons.Filled.Devices,
                        title = "服务器上的真实设备列表",
                        text = "数据来自 GET /devices。撤销后该设备的登录令牌立即失效，" +
                            "它的下一次请求会收到 401；撤销当前设备等于立刻退出登录。",
                    )
                }
            }
            item {
                // 0.1.6 换手机：入口放在设备列表上面——来这一页的人通常就是为了换设备。
                SettingRow(
                    icon = Icons.Filled.QrCode2,
                    title = s.migrateEntryTitle,
                    subtitle = s.migrateEntrySubtitle,
                    onClick = onMigrate,
                )
            }
            when {
                loading && devices.isEmpty() -> item { SkeletonList(rows = 4) }

                error != null && devices.isEmpty() -> item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "加载设备失败：$error",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        Button(onClick = onRefresh, enabled = !loading) { Text("重试") }
                    }
                }

                else -> {
                    val onlineCount = devices.count { it.online }
                    item {
                        SectionLabel(
                            if (onlineCount > 0) {
                                "已登录设备 · ${devices.size} · 在线 $onlineCount"
                            } else {
                                "已登录设备 · ${devices.size}"
                            },
                        )
                    }
                    items(devices, key = { it.id }) { device ->
                        DeviceRow(
                            device = device,
                            onRevoke = if (device.current || !device.revoked) {
                                ({ revokeTarget = device })
                            } else {
                                null
                            },
                        )
                    }
                    if (devices.any { !it.current }) {
                        item {
                            Box(Modifier.padding(16.dp)) {
                                OutlinedButton(
                                    onClick = { confirmRevokeOthers = true },
                                    enabled = !busy,
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text("撤销其它所有设备") }
                            }
                        }
                    }
                    if (error != null) {
                        item {
                            Text(
                                "刷新失败：$error",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                    }
                    item {
                        Text(
                            "同一个账号可以在多台设备上登录；撤销后对方需要重新输入密码。" +
                                "设备名来自登录时客户端上报的机型。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }

    revokeTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { revokeTarget = null },
            title = { Text(if (target.current) "撤销当前设备？" else "撤销这台设备？") },
            text = {
                Text(
                    if (target.current) {
                        "撤销「${target.name}」后，这台设备上的登录令牌立即失效，你会被退出登录并需要重新登录。"
                    } else {
                        "撤销「${target.name}」后，它上面的登录令牌立即失效，下一次请求会返回 401。"
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        revokeTarget = null
                        onRevoke(target)
                    },
                ) { Text("撤销", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { revokeTarget = null }) { Text("取消") } },
        )
    }

    if (confirmRevokeOthers) {
        AlertDialog(
            onDismissRequest = { confirmRevokeOthers = false },
            title = { Text("撤销其它所有设备？") },
            text = { Text("除了当前这台设备，其它设备的登录令牌都会立即失效，需要重新输入密码登录。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmRevokeOthers = false
                        onRevokeOthers()
                    },
                ) { Text("全部撤销", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmRevokeOthers = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun DeviceRow(device: DeviceItem, onRevoke: (() -> Unit)? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(
                    if (device.revoked) {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    } else {
                        MaterialTheme.colorScheme.primaryContainer
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (device.phone) Icons.Filled.PhoneAndroid else Icons.Filled.Laptop,
                contentDescription = null,
                tint = if (device.revoked) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onPrimaryContainer
                },
            )
        }
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // 0.1.5 多设备：在线 = 这台设备现在握着一条 WS 连接（真绿点，不是猜测）。
                StatusDot(online = device.online)
                Text(device.name, style = MaterialTheme.typography.titleSmall)
                if (device.current) TagPill("本机")
            }
            Text(
                device.detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (onRevoke != null && !device.revoked) {
            TextButton(onClick = onRevoke) {
                Text("撤销", color = MaterialTheme.colorScheme.error)
            }
        } else {
            Text(
                device.role,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Owner-only server configuration, backed by `GET/PUT /admin/settings`:
 * name, member cap, registration mode, invite code and message retention.
 * Saving really updates the running server (and its persisted settings.json).
 *
 * 0.1.11 去重后这一页只做「改服务器本身」这一件事，入口只有一处：
 * 设置 → 服务器 → 服务器管理 → 名称与注册。下面三个参数还留在签名里只是为了
 * 不让宿主的调用点多改一遍，页面本身**不再**渲染它们：
 *  - [onInvite]：邀请入口在服务器管理页（`ServerManagementScreen`）；
 *  - [onTransferServerOwner] / [members] / [transferBusy] / [transferError]：
 *    转让服主在服务器管理页；
 *  - [onToggleLowBandwidth] / [lowBandwidthSaving]：低带宽开关在服务器管理页。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerSettingsScreen(
    onBack: () -> Unit,
    /** 由服务器管理页承接（本页不渲染；见函数注释）。 */
    onInvite: () -> Unit,
    /** Kept for source compatibility; server management is a top-level entry. */
    onOpenAdmin: () -> Unit = {},
    address: String = "",
    isOwner: Boolean = false,
    settings: AdminSettings? = null,
    loading: Boolean = false,
    error: String? = null,
    saving: Boolean = false,
    saveError: String? = null,
    savedMessage: String? = null,
    onRefresh: () -> Unit = {},
    onSave: (name: String, memberCap: String, registration: String, inviteCode: String, retentionDays: String) -> Unit =
        { _, _, _, _, _ -> },
    /** Resolved server avatar (`/uploads/:avatarId`); null = initial letter. */
    serverAvatar: ImageBitmap? = null,
    avatarBusy: Boolean = false,
    avatarError: String? = null,
    /** Owner-only: receives the picked photo; host uploads + PUTs avatarId. */
    onUploadAvatar: ((Uri) -> Unit)? = null,
    /** 由服务器管理页承接（本页不渲染）。 */
    members: List<RoomMember> = emptyList(),
    /** 由服务器管理页承接（本页不渲染）。 */
    onTransferServerOwner: ((String) -> Unit)? = null,
    transferBusy: Boolean = false,
    transferError: String? = null,
    /** 由服务器管理页承接（本页不渲染）：0.1.9 低带宽模式开关。 */
    onToggleLowBandwidth: ((Boolean) -> Unit)? = null,
    lowBandwidthSaving: Boolean = false,
) {
    var name by remember(settings) { mutableStateOf(settings?.name.orEmpty()) }
    var memberCap by remember(settings) { mutableStateOf((settings?.memberCap ?: 0).toString()) }
    var registration by remember(settings) { mutableStateOf(settings?.registration ?: "open") }
    var inviteCode by remember(settings) { mutableStateOf(settings?.inviteCode.orEmpty()) }
    var retentionDays by remember(settings) { mutableStateOf((settings?.retentionDays ?: 0).toString()) }

    Scaffold(topBar = { AppTopBar("服务器设置", "仅服主可修改", onBack = onBack) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ServerSettingsAvatarCard(
                avatar = serverAvatar,
                isOwner = isOwner,
                busy = avatarBusy,
                error = avatarError,
                onPick = onUploadAvatar,
            )
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.padding(16.dp)) {
                    Text("服务器信息", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(8.dp))
                    ServerInfoLine("服务器地址", address.ifBlank { "—" })
                    ServerInfoLine(
                        "消息保留",
                        if ((settings?.retentionDays ?: 0) == 0) "永久保留" else "${settings?.retentionDays} 天",
                    )
                    ServerInfoLine("注册方式", registrationLabel(settings?.registration))
                    ServerInfoLine("成员上限", if ((settings?.memberCap ?: 0) == 0) "不限" else "${settings?.memberCap}")
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            // 0.1.11 去重：「邀请入驻服务器」和「转让服主」的入口都只有一处 ——
            // 设置 → 服务器 → 服务器管理（ui/ServerAdminScreen.kt 的
            // ServerManagementScreen）。这一页只保留「改服务器本身」的表单，不再
            // 复制那两条入口，否则同一个操作会有两个可点的地方。

            when {
                !isOwner -> InfoCard(
                    icon = Icons.Filled.AdminPanelSettings,
                    title = "只有服务器 owner 能修改设置",
                    text = "当前账号不是这台服务器的 owner。可以查看服务器信息，但保存会被服务器以 403 拒绝。",
                    container = MaterialTheme.colorScheme.errorContainer,
                    content = MaterialTheme.colorScheme.onErrorContainer,
                )

                loading && settings == null -> Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Md3LoadingIndicator(size = 28.dp)
                    Text("正在读取服务器设置…", style = MaterialTheme.typography.bodySmall)
                }

                error != null && settings == null -> Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "读取服务器设置失败：$error",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    Button(onClick = onRefresh, enabled = !loading) { Text("重试") }
                }

                else -> {
                    Text(
                        "运行时设置（GET/PUT /admin/settings）",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    // 0.1.9 低带宽模式的状态看「设置 → 服务器 → 服务器状态」，
                    // 开关在「服务器管理 → 服务器设置」；这一页不再放第二个开关
                    // （0.1.11 去重：同一个设置项只有一个入口）。
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("服务器名称") },
                        supportingText = { Text("保存后 /server/info 立即返回新名称") },
                        singleLine = true,
                        enabled = !saving,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = memberCap,
                        onValueChange = { memberCap = it.filter(Char::isDigit) },
                        label = { Text("成员上限") },
                        supportingText = { Text("0 = 不限；达到上限后注册返回 403") },
                        singleLine = true,
                        enabled = !saving,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("注册方式", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("open" to "开放", "invite" to "邀请码", "closed" to "关闭").forEach { (value, label) ->
                            FilterChip(
                                selected = registration == value,
                                onClick = { registration = value },
                                enabled = !saving,
                                label = { Text(label) },
                            )
                        }
                    }
                    if (registration == "invite") {
                        OutlinedTextField(
                            value = inviteCode,
                            onValueChange = { inviteCode = it },
                            label = { Text("邀请码") },
                            supportingText = { Text("留空时服务器会自动生成一个") },
                            singleLine = true,
                            enabled = !saving,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    OutlinedTextField(
                        value = retentionDays,
                        onValueChange = { retentionDays = it.filter(Char::isDigit) },
                        label = { Text("消息保留天数") },
                        supportingText = { Text("0 = 永久保留；保存后服务器立即清理过期消息") },
                        singleLine = true,
                        enabled = !saving,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (saveError != null) {
                        Text(
                            "保存失败：$saveError",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    savedMessage?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Button(
                        onClick = { onSave(name, memberCap, registration, inviteCode, retentionDays) },
                        enabled = !saving && name.isNotBlank(),
                        modifier = Modifier
                            .fillMaxWidth(),
                    ) {
                        if (saving) {
                            Md3LoadingIndicator(
                                size = 18.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                                trackColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.25f),
                            )
                            Spacer(Modifier.width(10.dp))
                            Text("正在保存…")
                        } else {
                            Text("保存服务器设置")
                        }
                    }
                }
            }
            Text(
                text = "这些设置持久化在服务器的 data/settings.json，重启后仍然有效；" +
                    "启动参数显式指定的值优先于本页保存的值。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/**
 * Server avatar card: owner can pick a new picture (system Photo Picker, no
 * storage permission); everybody else sees it read-only.
 */
@Composable
private fun ServerSettingsAvatarCard(
    avatar: ImageBitmap?,
    isOwner: Boolean,
    busy: Boolean,
    error: String?,
    onPick: ((Uri) -> Unit)?,
) {
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) onPick?.invoke(uri)
    }
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ImageOrInitialAvatar(
                    image = avatar,
                    text = "服",
                    color = MaterialTheme.colorScheme.primary,
                    size = 56.dp,
                    corner = 18.dp,
                )
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("服务器头像", style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (isOwner && onPick != null) {
                            "会显示在服务器列表里；点击右侧按钮从系统相册选择"
                        } else {
                            "由服务器 owner 设置"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (isOwner && onPick != null) {
                    if (busy) {
                        Md3LoadingIndicator(size = 26.dp)
                    } else {
                        OutlinedButton(
                            onClick = {
                                picker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            },
                        ) { Text("更换头像") }
                    }
                }
            }
            error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}
