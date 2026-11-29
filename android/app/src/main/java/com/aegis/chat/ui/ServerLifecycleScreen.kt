package com.aegis.chat.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.EventBusy
import androidx.compose.material.icons.filled.EventAvailable
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.aegis.chat.i18n.LocalStrings
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.net.LifecycleDto
import com.aegis.chat.net.MigrateTargetDto
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 设置 → 服务器管理 → 即将关停 / 紧急公告（server-lifecycle-spec.md §1.5，仅服主）。
 *
 * 两个页面都用 `MaterialTheme` 的角色色和 M3 默认组件（`SegmentedButton` /
 * `AlertDialog` / `OutlinedTextField` / `DatePickerDialog`），红色只出现在
 * 关停相关按钮与紧急公告预览上。页面在**全屏 Dialog** 里渲染，所以
 * `SettingsTab` 只需插一行入口，不新增 `Screen` 路由、不动 `HomeActions`。
 */

private val SHUTDOWN_NOTE_HINT: String get() = stringsNow().lifecycleNoteHint
private val URGENT_NOTICE_HINT: String get() = stringsNow().urgentHint

/**
 * 设置 → 服务器管理 → 「停服公告」一行（只渲染一行，点开是全屏的关停计划页）。
 *
 * 0.1.x 重构：设置页把「服务器管理」这一组拆成了逐行入口（公告 / 关停 / 紧急公告
 * 各占一行），所以这里提供一个单行版本；行样式和其它设置项一致（[SettingRow]），
 * 不再用卡片，避免管理组里出现两种行高。
 */
@Composable
fun ServerLifecycleEntryRow(modifier: Modifier = Modifier) {
    val s = LocalStrings.current
    val lifecycle = ServerLifecycleCenter.lifecycle
    var open by remember { mutableStateOf(false) }
    // 宽屏右栏槽位：有右栏时这一页塞进右栏（左栏导航不会被全屏 Dialog 盖掉）；
    // 手机窄屏读到 null，照旧整屏弹。见 ui/HomeScreens.kt 的 SecondaryPageHost。
    val secondary = LocalSecondaryPage.current

    LaunchedEffect(Unit) { ServerLifecycleCenter.refreshAdmin() }

    val active = lifecycle?.takeIf { !it.isRunning }
    val statusText = when {
        active == null -> s.lifecycleRunning
        active.isClosed -> s.lifecycleClosed
        else -> active.timelineLabel()
    }

    Column(modifier = modifier) {
        SettingRow(
            icon = Icons.Filled.EventBusy,
            title = s.serverManageShutdown,
            subtitle = statusText,
            danger = lifecycle?.blocksWrites == true,
            onClick = {
                if (secondary != null) {
                    // push 而不是 open：这两行是从「服务器管理」里点进去的，
                    // 返回要回到服务器管理那一层，不是回到设置列表。
                    secondary.push("server-lifecycle") {
                        ServerLifecycleScreen(onBack = { secondary.pop() })
                    }
                } else {
                    open = true
                }
            },
        )
    }
    if (open) {
        LifecycleFullScreenDialog(onClose = { open = false }) {
            ServerLifecycleScreen(onBack = { open = false })
        }
    }
}

/** 设置 → 服务器管理 → 「紧急公告」一行（服主：改墙上那条横幅）。 */
@Composable
fun UrgentNoticeEntryRow(modifier: Modifier = Modifier) {
    val s = LocalStrings.current
    val notice = ServerLifecycleCenter.notice
    var open by remember { mutableStateOf(false) }
    // 宽屏：右栏内嵌（和上面「停服公告」同一条规则）。
    val secondary = LocalSecondaryPage.current

    LaunchedEffect(Unit) { ServerLifecycleCenter.refreshAdmin() }

    Column(modifier = modifier) {
        SettingRow(
            icon = Icons.Filled.Campaign,
            title = s.urgentTitle,
            subtitle = notice?.takeIf { it.isUsable }?.let { s.urgentPublishedStatus(it.length) }
                ?: s.urgentUnpublished,
            onClick = {
                if (secondary != null) {
                    // 同上：压在「服务器管理」之上，返回回上一层。
                    secondary.push("server-urgent-notice") {
                        UrgentNoticeScreen(onBack = { secondary.pop() })
                    }
                } else {
                    open = true
                }
            },
        )
    }
    if (open) {
        LifecycleFullScreenDialog(onClose = { open = false }) {
            UrgentNoticeScreen(onBack = { open = false })
        }
    }
}

/** 服务器管理里那两行入口（旧的合并版；保留给外部调用，设置页已改用单行版）。 */
@Composable
fun ServerLifecycleSettingRows(modifier: Modifier = Modifier) {
    val s = LocalStrings.current
    val lifecycle = ServerLifecycleCenter.lifecycle
    val notice = ServerLifecycleCenter.notice
    var page by remember { mutableStateOf(LifecyclePage.None) }

    // 进设置页就顺手拿一次 admin 版状态，入口行显示真实进度而不是占位文案。
    LaunchedEffect(Unit) { ServerLifecycleCenter.refreshAdmin() }

    // 两张卡（M3 shapes.medium + surfaceContainerLow），和设置页其他行区分开：
    // 这里是「服务器状态」，不是普通开关项。
    Column(
        modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 只关心「有排期或已关停」的那一份计划；null = 运行中。
        val active = lifecycle?.takeIf { !it.isRunning }
        val statusText = if (active == null) {
            s.lifecycleRunning
        } else if (active.isClosed) {
            s.lifecycleClosed
        } else {
            active.timelineLabel()
        }
        val captionText = when {
            active == null -> s.lifecycleNoPlanCaption
            active.isClosed -> s.lifecycleClosedCaption
            else -> active.shutdownDateLabel()?.let { s.lifecycleShutdownAtCaption(it) }
                ?: s.lifecycleManageCaption
        }
        ServerLifecycleCard(
            icon = Icons.Filled.EventBusy,
            title = s.lifecycleTitle,
            status = statusText,
            caption = captionText,
            danger = lifecycle?.blocksWrites == true,
            onClick = { page = LifecyclePage.Manage },
        )
        ServerLifecycleCard(
            icon = Icons.Filled.Campaign,
            title = s.urgentTitle,
            status = notice?.takeIf { it.isUsable }?.let { s.urgentPublishedStatus(it.length) }
                ?: s.urgentUnpublished,
            caption = s.urgentEntryCaption,
            danger = false,
            onClick = { page = LifecyclePage.UrgentNotice },
        )
    }

    if (page != LifecyclePage.None) {
        LifecycleFullScreenDialog(onClose = { page = LifecyclePage.None }) {
            when (page) {
                LifecyclePage.Manage -> ServerLifecycleScreen(onBack = { page = LifecyclePage.None })
                LifecyclePage.UrgentNotice -> UrgentNoticeScreen(onBack = { page = LifecyclePage.None })
                LifecyclePage.None -> Unit
            }
        }
    }
}

private enum class LifecyclePage { None, Manage, UrgentNotice }

/** 设置页里的一张状态卡：图标 + 标题 + 状态 + 一行说明 + chevron。 */
@Composable
private fun ServerLifecycleCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    status: String,
    caption: String,
    danger: Boolean,
    onClick: () -> Unit,
) {
    val accent = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(icon, contentDescription = null, tint = accent)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(
                    status,
                    style = MaterialTheme.typography.bodyMedium,
                    color = accent,
                )
                Text(
                    caption,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 全屏页容器：关停/公告管理是一张表单，用 Dialog 撑满窗口，返回键即关闭。 */
@Composable
private fun LifecycleFullScreenDialog(onClose: () -> Unit, content: @Composable () -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            content()
        }
    }
}

// ---------------------------------------------------------------------------
// 即将关停（详情页）
// ---------------------------------------------------------------------------

private val DAY_OPTIONS = listOf(1, 3, 7, 30)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerLifecycleScreen(onBack: () -> Unit) {
    val s = LocalStrings.current
    val lifecycle = ServerLifecycleCenter.lifecycle
    val scope = rememberCoroutineScope()

    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmSaveOpen by remember { mutableStateOf(false) }
    var confirmImmediateOpen by remember { mutableStateOf(false) }
    var confirmCancelOpen by remember { mutableStateOf(false) }

    var days by remember { mutableStateOf(7) }
    var customMode by remember { mutableStateOf(false) }
    var customDateMillis by remember { mutableStateOf<Long?>(null) }
    var datePickerOpen by remember { mutableStateOf(false) }

    var note by remember { mutableStateOf("") }
    var migrateName by remember { mutableStateOf("") }
    var migrateUrl by remember { mutableStateOf("") }
    var migrateFingerprint by remember { mutableStateOf("") }

    LaunchedEffect(Unit) { ServerLifecycleCenter.refreshAdmin() }
    // 服务器状态变了就把表单同步成服务端的值（保存成功后也是这条路径）。
    LaunchedEffect(lifecycle) {
        val current = lifecycle ?: return@LaunchedEffect
        note = current.note
        migrateName = current.migrate?.name.orEmpty()
        migrateUrl = current.migrate?.url.orEmpty()
        migrateFingerprint = current.migrate?.fingerprint.orEmpty()
    }

    fun plannedShutdownAt(): String? = if (customMode) {
        customDateMillis?.let(::isoFromPickerMillis)
    } else {
        shutdownIsoInDays(days)
    }

    fun migrateTarget(): MigrateTargetDto? {
        if (migrateName.isBlank() && migrateUrl.isBlank() && migrateFingerprint.isBlank()) return null
        return MigrateTargetDto(
            name = migrateName.trim(),
            url = migrateUrl.trim(),
            fingerprint = migrateFingerprint.trim().ifBlank { null },
        )
    }

    fun submit(state: String, immediate: Boolean) {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            val error = ServerLifecycleCenter.save(
                state = state,
                shutdownAt = if (state == LifecycleDto.STATE_PENDING && !immediate) {
                    plannedShutdownAt()
                } else {
                    null
                },
                immediate = immediate,
                note = note.trim(),
                migrate = migrateTarget(),
            )
            busy = false
            message = error ?: when {
                immediate -> s.lifecycleSavedImmediate
                state == LifecycleDto.STATE_CLOSED -> s.lifecycleMarkedClosed
                else -> s.lifecyclePlanSaved(ServerLifecycleCenter.lifecycle?.timelineLabel().orEmpty())
            }
        }
    }

    Scaffold(
        topBar = {
            AppTopBar(
                title = s.lifecycleTitle,
                subtitle = lifecycle?.timelineLabel() ?: s.lifecycleRunning,
                onBack = onBack,
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            LifecycleStatusCard(lifecycle)

            message?.let { text ->
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
            }

            Text(s.lifecycleShutdownTime, style = MaterialTheme.typography.titleSmall)
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                DAY_OPTIONS.forEachIndexed { index, option ->
                    SegmentedButton(
                        selected = !customMode && days == option,
                        onClick = {
                            customMode = false
                            days = option
                        },
                        enabled = !busy,
                        shape = SegmentedButtonDefaults.itemShape(index, DAY_OPTIONS.size),
                    ) { Text(s.timeDays(option), style = MaterialTheme.typography.labelMedium) }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = customMode,
                    onClick = { datePickerOpen = true },
                    enabled = !busy,
                    label = {
                        Text(
                            if (customMode) {
                                s.lifecycleCustomPickedAt(
                                    customDateMillis?.let(::pickerDateLabel) ?: s.lifecycleChooseDate,
                                )
                            } else {
                                s.lifecycleCustomDate
                            },
                        )
                    },
                )
                Text(
                    text = if (customMode) {
                        s.lifecycleShutdownAtValue(
                            customDateMillis?.let(::pickerDateLabel) ?: s.lifecycleNotChosen,
                        )
                    } else {
                        s.lifecycleExpectedShutdown(shutdownDateLabel(days))
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            OutlinedButton(
                onClick = { confirmImmediateOpen = true },
                enabled = !busy,
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                ),
            ) { Text(s.lifecycleImmediate) }

            Text(s.lifecycleOwnerNote, style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = note,
                onValueChange = { note = it.take(300) },
                label = { Text(s.lifecycleNoteLabel) },
                supportingText = { Text(SHUTDOWN_NOTE_HINT) },
                minLines = 2,
                maxLines = 5,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            )

            Text(s.lifecycleMigrateSection, style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = migrateName,
                onValueChange = { migrateName = it.take(40) },
                label = { Text(s.lifecycleNewServerName) },
                singleLine = true,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = migrateUrl,
                onValueChange = { migrateUrl = it.trim() },
                label = { Text(s.lifecycleNewServerAddress) },
                placeholder = { Text("https://new.example.com:8443") },
                supportingText = { Text(s.lifecycleMigrateUrlHint) },
                singleLine = true,
                enabled = !busy,
                isError = migrateUrl.isNotBlank() && !looksLikeAddress(migrateUrl),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = migrateFingerprint,
                onValueChange = { migrateFingerprint = it.trim().take(200) },
                label = { Text(s.lifecycleFingerprintOptional) },
                placeholder = { Text("AB:CD:EF:…") },
                singleLine = true,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            )

            Button(
                onClick = { confirmSaveOpen = true },
                enabled = !busy && (!customMode || customDateMillis != null) &&
                    (migrateUrl.isBlank() || looksLikeAddress(migrateUrl)),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (busy) {
                    Md3LoadingIndicator(size = 16.dp, color = MaterialTheme.colorScheme.onError)
                    Spacer(Modifier.width(8.dp))
                }
                Text(s.lifecycleSavePlan)
            }

            if (lifecycle != null && !lifecycle.isRunning) {
                OutlinedButton(
                    onClick = { confirmCancelOpen = true },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(s.lifecycleCancelRestore) }
            }

            Text(
                s.lifecycleClosedExplain,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (datePickerOpen) {
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = customDateMillis)
        DatePickerDialog(
            onDismissRequest = { datePickerOpen = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let {
                            customDateMillis = it
                            customMode = true
                        }
                        datePickerOpen = false
                    },
                ) { Text(s.commonConfirm) }
            },
            dismissButton = {
                TextButton(onClick = { datePickerOpen = false }) { Text(s.commonCancel) }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }

    if (confirmSaveOpen) {
        ConfirmShutdownDialog(
            title = s.lifecycleConfirmSaveTitle,
            body = if (customMode && customDateMillis != null) {
                s.lifecycleConfirmSaveBodyDate(pickerDateLabel(customDateMillis!!))
            } else {
                s.lifecycleConfirmSaveBodyWithDays(shutdownDateLabel(days), days)
            },
            confirmLabel = s.lifecycleConfirmShutdown,
            onConfirm = {
                confirmSaveOpen = false
                submit(LifecycleDto.STATE_PENDING, immediate = false)
            },
            onDismiss = { confirmSaveOpen = false },
        )
    }

    if (confirmImmediateOpen) {
        ConfirmShutdownDialog(
            title = s.lifecycleImmediateTitle,
            body = s.lifecycleImmediateBody,
            confirmLabel = s.lifecycleImmediate,
            onConfirm = {
                confirmImmediateOpen = false
                submit(LifecycleDto.STATE_PENDING, immediate = true)
            },
            onDismiss = { confirmImmediateOpen = false },
        )
    }

    if (confirmCancelOpen) {
        ConfirmShutdownDialog(
            title = s.lifecycleCancelConfirmTitle,
            body = s.lifecycleCancelConfirmBody,
            confirmLabel = s.lifecycleCancelAction,
            neutral = true,
            onConfirm = {
                confirmCancelOpen = false
                if (busy) return@ConfirmShutdownDialog
                busy = true
                message = null
                scope.launch {
                    val error = ServerLifecycleCenter.cancelShutdown()
                    busy = false
                    message = error ?: s.lifecycleCancelDone
                }
            },
            onDismiss = { confirmCancelOpen = false },
        )
    }
}

@Composable
private fun LifecycleStatusCard(lifecycle: LifecycleDto?) {
    val s = LocalStrings.current
    val closedLike = lifecycle?.blocksWrites == true
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (closedLike) {
            MaterialTheme.colorScheme.errorContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = if (closedLike) Icons.Filled.Warning else Icons.Filled.EventAvailable,
                    contentDescription = null,
                    tint = if (closedLike) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                )
                Text(
                    text = when {
                        lifecycle == null -> s.lifecycleRunning
                        lifecycle.isRunning -> s.lifecycleRunning
                        lifecycle.isClosed -> s.lifecycleClosed
                        else -> s.lifecycleScheduledStatus(lifecycle.timelineLabel())
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            lifecycle?.shutdownDateLabel()?.let { date ->
                Text(
                    s.lifecycleShutdownAtColon(date),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (closedLike) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            if (!lifecycle?.note.isNullOrBlank()) {
                Text(
                    lifecycle?.note.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (closedLike) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ConfirmShutdownDialog(
    title: String,
    body: String,
    confirmLabel: String,
    neutral: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val s = LocalStrings.current
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                Icons.Filled.Warning,
                contentDescription = null,
                tint = if (neutral) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
        },
        title = { Text(title) },
        text = { Text(body, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    confirmLabel,
                    color = if (neutral) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.commonBack) } },
    )
}

// ---------------------------------------------------------------------------
// 紧急公告（发布 / 撤回）
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UrgentNoticeScreen(onBack: () -> Unit) {
    val s = LocalStrings.current
    val published = ServerLifecycleCenter.notice
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var ttlHours by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmPublishOpen by remember { mutableStateOf(false) }
    var confirmWithdrawOpen by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { ServerLifecycleCenter.refreshAdmin() }

    val draft = text.trim()
    val canPublish = draft.isNotEmpty() && draft.length <= 500 && !busy

    Scaffold(
        topBar = {
            AppTopBar(
                title = s.urgentTitle,
                subtitle = if (published?.isUsable == true) s.urgentPublished else s.urgentUnpublished,
                onBack = onBack,
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            message?.let { text2 ->
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text2,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
            }

            published?.takeIf { it.isUsable }?.let { current ->
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(s.urgentCurrent, style = MaterialTheme.typography.titleSmall)
                        Text(
                            current.text,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                        current.createdAt?.takeIf { it.isNotBlank() }?.let {
                            Text(
                                s.urgentPublishedAt(it),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(
                            onClick = { confirmWithdrawOpen = true },
                            enabled = !busy,
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                        ) { Text(s.urgentWithdrawAction) }
                    }
                }
            }

            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(500) },
                label = { Text(s.urgentContentLabel) },
                supportingText = {
                    Text("$URGENT_NOTICE_HINT · ${text.length}/500")
                },
                minLines = 4,
                maxLines = 8,
                isError = text.length >= 500,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            )

            Text(s.urgentTtlLabel, style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    0 to s.urgentTtlForever,
                    24 to s.timeHours(24),
                    72 to s.timeHours(72),
                ).forEach { (hours, label) ->
                    FilterChip(
                        selected = ttlHours == hours,
                        onClick = { ttlHours = hours },
                        enabled = !busy,
                        label = { Text(label) },
                    )
                }
            }

            // 实时红色预览：和成员真正看到的弹窗一致（errorContainer + error 标题 + 警示图标）。
            Text(s.commonPreview, style = MaterialTheme.typography.titleSmall)
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            Icons.Filled.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                        )
                        Text(
                            s.urgentTitle,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Text(
                        text = draft.ifEmpty { s.urgentPreviewPlaceholder },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        Text(s.urgentAck, color = MaterialTheme.colorScheme.error)
                    }
                }
            }

            Button(
                onClick = { confirmPublishOpen = true },
                enabled = canPublish,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (busy) {
                    Md3LoadingIndicator(size = 16.dp, color = MaterialTheme.colorScheme.onError)
                    Spacer(Modifier.width(8.dp))
                }
                Text(if (published?.isUsable == true) s.urgentRepublish else s.urgentPublish)
            }

            Text(
                s.urgentPublishHint,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (confirmPublishOpen) {
        ConfirmShutdownDialog(
            title = s.urgentConfirmPublishTitle,
            body = draft,
            confirmLabel = s.urgentPublish,
            onConfirm = {
                confirmPublishOpen = false
                if (busy) return@ConfirmShutdownDialog
                busy = true
                message = null
                scope.launch {
                    val error = ServerLifecycleCenter.publishNotice(draft, ttlHours)
                    busy = false
                    message = error ?: s.urgentPublishDone
                }
            },
            onDismiss = { confirmPublishOpen = false },
        )
    }

    if (confirmWithdrawOpen) {
        ConfirmShutdownDialog(
            title = s.urgentConfirmWithdrawTitle,
            body = s.urgentWithdrawBody,
            confirmLabel = s.urgentWithdraw,
            onConfirm = {
                confirmWithdrawOpen = false
                if (busy) return@ConfirmShutdownDialog
                busy = true
                message = null
                scope.launch {
                    val error = ServerLifecycleCenter.withdrawNotice()
                    busy = false
                    message = error ?: s.urgentWithdrawDone
                }
            },
            onDismiss = { confirmWithdrawOpen = false },
        )
    }
}

// ---------------------------------------------------------------------------
// 小工具：日期 / 地址
// ---------------------------------------------------------------------------

private val PICKER_DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

/** `N 天后` → 本地时间 `yyyy-MM-dd HH:mm` 的 ISO 串（当天 23:59 关停）。 */
private fun shutdownIsoInDays(days: Int): String =
    LocalDate.now()
        .plusDays(days.toLong())
        .atTime(23, 59)
        .atZone(ZoneId.systemDefault())
        .toInstant()
        .toString()

/** DatePicker 给的是 UTC 当日 0 点，这里转成同一时刻的 ISO 串交给服务端。 */
private fun isoFromPickerMillis(millis: Long): String =
    Instant.ofEpochMilli(millis).toString()

private fun pickerDateLabel(millis: Long): String =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate().format(PICKER_DATE_FORMAT)

private fun shutdownDateLabel(days: Int): String =
    LocalDate.now()
        .plusDays(days.toLong())
        .atTime(23, 59)
        .atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))

/** `host:port` / `http(s)://…` 都算合法；只做轻量拦截，真正的校验在服务端。 */
private fun looksLikeAddress(value: String): Boolean {
    val text = value.trim()
    if (text.isEmpty()) return true
    return text.startsWith("http://") || text.startsWith("https://") || text.contains('.') ||
        text.contains(':')
}
