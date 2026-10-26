package com.aegis.chat.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Message
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.aegis.chat.R
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aegis.chat.net.RoomMember
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Server numbers as returned by `GET /admin/stats`. Kept in the UI layer so the
 * screen can be rendered in screenshot tests without a live backend.
 *
 * [storageTotalBytes], [onlineUsers] and [latencyMs] are optional: the backend
 * only returns them on newer versions (`-1`/`0` mean "not reported"), so the UI
 * degrades instead of showing fake numbers.
 */
data class AdminStatsView(
    val cpuPercent: Double,
    val memoryPercent: Double,
    val uptimeSeconds: Long,
    val users: Int,
    val channels: Int,
    val groups: Int,
    val dms: Int,
    val messages: Int,
    val storageBytes: Long,
    val retentionDays: Int,
    val storageTotalBytes: Long = 0L,
    val onlineUsers: Int = -1,
    val latencyMs: Long = -1L,
)

/**
 * MD3 "Expressive" server-health dashboard for the owner.
 *
 * Layout: every metric sits in a tonal card (24dp corner, surfaceContainerLow /
 * High, 1dp outline) inside three labelled groups. Motion is finite only
 * (AnimatedContent for changing numbers, spring progress bars, a 500ms refresh
 * icon spin) so Robolectric can always reach idle.
 *
 * Auto refresh is owned by the host: it polls `GET /admin/stats` every second and
 * feeds this screen through [onRefresh]/[autoRefresh]/[lastUpdatedMillis].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminScreen(
    onBack: () -> Unit,
    stats: AdminStatsView? = null,
    loading: Boolean = false,
    error: String? = null,
    onRefresh: () -> Unit = {},
    /** Host-controlled 1s polling switch. */
    autoRefresh: Boolean = true,
    onToggleAutoRefresh: (Boolean) -> Unit = {},
    /** Epoch millis of the last successful stats response (0 = unknown). */
    lastUpdatedMillis: Long = 0L,
    refreshIntervalMillis: Long = 1_000L,
    /** Members offered by the owner-only transfer picker. */
    members: List<RoomMember> = emptyList(),
    /** Owner-only: transfer the server; null hides the entry. */
    onTransferServerOwner: ((String) -> Unit)? = null,
    transferBusy: Boolean = false,
    transferError: String? = null,
) {
    var transferOpen by remember { mutableStateOf(false) }
    var spin by remember { mutableFloatStateOf(0f) }
    val spinAngle by animateFloatAsState(
        targetValue = spin,
        animationSpec = tween(durationMillis = 550),
        label = "refreshSpin",
    )

    Scaffold(
        topBar = {
            AppTopBar(
                title = "服务器管理",
                subtitle = "运行状态 · 只读",
                onBack = onBack,
                actions = {
                    // Finite spin (finite animation, screenshot-test safe).
                    IconButton(
                        onClick = {
                            spin += 360f
                            onRefresh()
                        },
                    ) {
                        Icon(
                            Icons.Filled.Refresh,
                            contentDescription = "刷新统计数据",
                            modifier = Modifier.graphicsLayer { rotationZ = spinAngle },
                        )
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                AutoRefreshCard(
                    autoRefresh = autoRefresh,
                    onToggle = onToggleAutoRefresh,
                    lastUpdatedMillis = lastUpdatedMillis,
                    refreshIntervalMillis = refreshIntervalMillis,
                    loading = loading,
                    hasData = stats != null,
                )
            }
            if (onTransferServerOwner != null) {
                item {
                    TransferOwnerRow(onClick = { transferOpen = true })
                }
            }
            error?.let { message ->
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.Filled.CloudQueue, contentDescription = null, modifier = Modifier.size(18.dp))
                            Column(Modifier.weight(1f)) {
                                Text("刷新失败，显示上次数据", style = MaterialTheme.typography.labelLarge)
                                Text(
                                    message,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            }

            val current = stats
            if (current == null) {
                if (loading) {
                    // Static skeleton (no shimmer loop) keeps tests idle.
                    item { SectionLabel("运行状态") }
                    item { SkeletonCard(height = 96.dp) }
                    item { SkeletonCard(height = 96.dp) }
                    item { SectionLabel("用户与消息") }
                    item { SkeletonRow() }
                    item { SectionLabel("存储与保留") }
                    item { SkeletonCard(height = 72.dp) }
                } else {
                    item {
                        InfoCard(
                            icon = Icons.Filled.Memory,
                            title = "还没有服务器统计数据",
                            text = "只有服务器 owner 能查看统计。点右上角刷新按钮重试。",
                            container = MaterialTheme.colorScheme.surfaceContainerLow,
                            content = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            } else {
                // -- 运行状态 ---------------------------------------------------
                item { SectionLabel("运行状态") }
                item {
                    MetricCard(
                        title = "CPU 占用",
                        value = "${formatOneDecimal(current.cpuPercent)}%",
                        progress = (current.cpuPercent / 100.0).toFloat().coerceIn(0f, 1f),
                        icon = Icons.Filled.Memory,
                        accent = MaterialTheme.colorScheme.primary,
                    )
                }
                item {
                    MetricCard(
                        title = "内存占用",
                        value = "${formatOneDecimal(current.memoryPercent)}%",
                        progress = (current.memoryPercent / 100.0).toFloat().coerceIn(0f, 1f),
                        icon = Icons.Filled.Storage,
                        accent = MaterialTheme.colorScheme.tertiary,
                    )
                }
                item {
                    StatCard(
                        icon = Icons.Filled.AccessTime,
                        label = "持续运行时间",
                        value = formatUptime(current.uptimeSeconds),
                    )
                }

                // -- 用户与消息 -------------------------------------------------
                item { SectionLabel("用户与消息") }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        BigStatCard("用户", current.users, Icons.Filled.Person, Modifier.weight(1f))
                        BigStatCard("消息", current.messages, Icons.Filled.Message, Modifier.weight(1f))
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        BigStatCard("频道", current.channels, Icons.Filled.Public, Modifier.weight(1f))
                        BigStatCard("群聊", current.groups, Icons.Filled.Groups, Modifier.weight(1f))
                        BigStatCard("私聊", current.dms, Icons.Filled.Group, Modifier.weight(1f))
                    }
                }

                // -- 存储与保留 -------------------------------------------------
                item { SectionLabel("存储与保留") }
                item {
                    StorageCard(
                        usedBytes = current.storageBytes,
                        totalBytes = current.storageTotalBytes,
                    )
                }
                item {
                    StatCard(
                        icon = Icons.Filled.Timer,
                        label = "消息保留",
                        value = if (current.retentionDays == 0) "永久保留" else "${current.retentionDays} 天",
                    )
                }
                if (current.onlineUsers >= 0 || current.latencyMs >= 0) {
                    item { SectionLabel("连接") }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (current.onlineUsers >= 0) {
                                BigStatCard(
                                    "在线用户",
                                    current.onlineUsers,
                                    Icons.Filled.Wifi,
                                    Modifier.weight(1f),
                                )
                            }
                            if (current.latencyMs >= 0) {
                                StatCard(
                                    icon = Icons.Filled.Wifi,
                                    label = "服务器延迟",
                                    value = "${current.latencyMs} ms",
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
    }

    if (transferOpen && onTransferServerOwner != null) {
        TransferServerOwnerDialog(
            members = members.filterNot { it.role == RoomMember.ROLE_CREATOR },
            busy = transferBusy,
            error = transferError,
            onConfirm = { nickname -> onTransferServerOwner.invoke(nickname) },
            onDismiss = { if (!transferBusy) transferOpen = false },
        )
    }
}

// ---------------------------------------------------------------------------
// Pieces
// ---------------------------------------------------------------------------

/** Owner-only shortcut card: opens the transfer-owner member picker. */
@Composable
private fun TransferOwnerRow(onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                Icons.Filled.AdminPanelSettings,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
            Column(Modifier.weight(1f)) {
                Text("转让服主", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "不可撤销 · 转让后管理入口会消失",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                "选择成员",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun AutoRefreshCard(
    autoRefresh: Boolean,
    onToggle: (Boolean) -> Unit,
    lastUpdatedMillis: Long,
    refreshIntervalMillis: Long,
    loading: Boolean,
    hasData: Boolean,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.Timer,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("自动刷新 · ${refreshIntervalMillis / 1000}s", style = MaterialTheme.typography.titleSmall)
                    Text(
                        when {
                            loading && hasData -> "正在刷新…（保留上次数据）"
                            loading -> "正在获取服务器状态…"
                            lastUpdatedMillis > 0 -> "最后更新：${formatClock(lastUpdatedMillis)}"
                            else -> "还没有成功获取过数据"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = autoRefresh, onCheckedChange = onToggle)
            }
            if (!autoRefresh) {
                Text(
                    "自动刷新已暂停，点右上角刷新按钮手动更新。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun MetricCard(
    title: String,
    value: String,
    progress: Float,
    icon: ImageVector,
    accent: androidx.compose.ui.graphics.Color,
) {
    val animatedProgress by animateFloatAsState(
        targetValue = progress,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "metricProgress",
    )
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .then(Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = accent)
                }
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        if (progress >= 0.85f) "负载较高" else "运行平稳",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                AnimatedNumberText(value, style = MaterialTheme.typography.headlineSmall)
            }
            LinearProgressIndicator(
                progress = { animatedProgress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp),
                color = accent,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            )
        }
    }
}

@Composable
private fun StorageCard(usedBytes: Long, totalBytes: Long) {
    val fraction = if (totalBytes > 0) {
        (usedBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
    } else {
        0f
    }
    val animatedProgress by animateFloatAsState(
        targetValue = fraction,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "storageProgress",
    )
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.Storage,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text("数据目录占用", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                AnimatedNumberText(
                    if (totalBytes > 0) {
                        "${formatBytes(usedBytes)} / ${formatBytes(totalBytes)}"
                    } else {
                        formatBytes(usedBytes)
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            if (totalBytes > 0) {
                LinearProgressIndicator(
                    progress = { animatedProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                )
                Text(
                    "${(fraction * 100).toInt()}% 已使用",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    "服务器未返回总容量，仅显示已用大小。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun StatCard(
    icon: ImageVector,
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            AnimatedNumberText(value, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun BigStatCard(
    label: String,
    value: Int,
    icon: ImageVector,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = modifier,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            AnimatedNumberText("$value", style = MaterialTheme.typography.headlineSmall)
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Value text with a finite fade/slide when the number changes. */
@Composable
private fun AnimatedNumberText(
    value: String,
    style: androidx.compose.ui.text.TextStyle,
) {
    AnimatedContent(
        targetState = value,
        transitionSpec = {
            (fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 3 }) togetherWith
                (fadeOut(tween(120)) + slideOutVertically(tween(120)) { -it / 3 })
        },
        label = "metricValue",
    ) { shown ->
        Text(
            text = shown,
            style = style,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SkeletonCard(height: androidx.compose.ui.unit.Dp) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .height(height),
    ) {}
}

@Composable
private fun SkeletonRow() {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SkeletonCard(height = 88.dp)
        SkeletonCard(height = 88.dp)
    }
}

// ---------------------------------------------------------------------------
// Formatting
// ---------------------------------------------------------------------------

private fun formatOneDecimal(value: Double): String {
    val rounded = Math.round(value * 10.0) / 10.0
    return if (rounded == rounded.toLong().toDouble()) rounded.toLong().toString() else rounded.toString()
}

private fun formatUptime(seconds: Long): String {
    if (seconds <= 0) return "刚刚启动"
    val days = seconds / 86_400
    val hours = (seconds % 86_400) / 3_600
    val minutes = (seconds % 3_600) / 60
    return buildString {
        if (days > 0) append("$days 天 ")
        if (hours > 0) append("$hours 小时 ")
        append("$minutes 分")
    }.trim()
}

private fun formatBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format("%.1f KB", bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> String.format("%.1f MB", bytes / (1024.0 * 1024))
    else -> String.format("%.1f GB", bytes / (1024.0 * 1024 * 1024))
}

private val CLOCK_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

private fun formatClock(epochMillis: Long): String = try {
    Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).toLocalTime().format(CLOCK_FORMAT)
} catch (_: Exception) {
    "—"
}
