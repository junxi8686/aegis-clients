package com.aegis.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aegis.chat.ui.NightMode
import com.aegis.chat.ui.ThemeAccent
import com.aegis.desktop.AppState
import com.aegis.desktop.APP_VERSION
import com.aegis.desktop.store.ConfigStore
import kotlinx.coroutines.launch

/**
 * Settings: server, E2EE, appearance, saved servers, about.
 * Sections are cards on `surfaceContainerLow`; all colours come from the theme.
 */
@Composable
fun SettingsPane(state: AppState, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val server = state.session
    val info = state.serverInfo
    val account = state.e2ee
    val selected = state.selectedRoom

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("设置", style = MaterialTheme.typography.headlineSmall)

        SettingsCard("服务器") {
            LabeledValue("地址", server?.baseUrl ?: "—")
            LabeledValue("名称", info?.name?.ifBlank { "未命名服务器" } ?: "—")
            LabeledValue("版本 / 协议", "${info?.version ?: "?"} / ${info?.apiVersion ?: "?"}")
            LabeledValue("连接状态", state.connectionState)
            LabeledValue("账号", "${server?.nickname ?: "—"}  (${server?.userId ?: "—"})")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { state.refreshRooms() }) { Text("刷新会话") }
                OutlinedButton(onClick = { state.logout() }) { Text("退出登录") }
            }
        }

        SettingsCard("端到端加密") {
            LabeledValue("状态", account?.encryptionStatusLabel() ?: "未启用")
            LabeledValue("算法", "X25519 (DHKEM) + HKDF-SHA256 + AES-256-GCM")
            LabeledValue("身份密钥", account?.identityOrNull()?.let { "keyId=${it.keyId}" } ?: "本设备无身份密钥")
            LabeledValue(
                "会话密钥",
                selected?.let { room ->
                    val epochs = account?.knownEpochs(room.id).orEmpty()
                    if (epochs.isEmpty()) {
                        "「${room.displayName(server?.userId.orEmpty())}」暂无房间密钥"
                    } else {
                        "「${room.displayName(server?.userId.orEmpty())}」epoch ${epochs.joinToString(", ")}"
                    }
                } ?: "未选择会话",
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        val room = state.selectedRoom ?: return@OutlinedButton
                        scope.launch { state.e2ee?.ensureRoom(room); state.refreshRooms() }
                    },
                    enabled = selected != null,
                ) { Text("重新同步房间密钥") }
            }
            Text(
                text = "密钥只在本机生成；服务器只保存每个成员各自的 HPKE 包裹块，无法解密消息。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        SettingsCard("外观") {
            Text("主题色", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeAccent.entries.forEach { accent ->
                    FilterChip(
                        selected = state.activeAccent == accent,
                        onClick = { state.setAccent(accent) },
                        label = { Text(accent.label) },
                    )
                }
            }
            Text("夜间模式", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NightMode.entries.forEach { mode ->
                    FilterChip(
                        selected = state.config.nightMode == mode.name,
                        onClick = { state.setNightMode(mode) },
                        label = { Text(mode.label) },
                    )
                }
            }
        }

        SettingsCard("已保存的服务器") {
            if (state.config.servers.isEmpty()) {
                Text("还没有保存的服务器", color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                state.config.servers.forEach { saved ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(saved.baseUrl, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = saved.nickname.ifBlank { "未登录" } +
                                    if (saved.baseUrl == server?.baseUrl) " · 当前" else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = { state.resume(saved) }) { Text("切换") }
                        TextButton(onClick = { state.forgetServer(saved.baseUrl) }) {
                            Text("移除", color = MaterialTheme.colorScheme.error)
                        }
                    }
                    HorizontalDivider(color = dividerColor())
                }
            }
        }

        SettingsCard("关于") {
            LabeledValue("版本", "Aegis 桌面版 $APP_VERSION")
            LabeledValue("数据目录", ConfigStore.baseDir().toString())
            Text(
                text = "桌面端与安卓端使用同一套协议和同一套 E2EE 格式，消息可以互通。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun LabeledValue(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.height(20.dp).fillMaxWidth(0.28f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
    }
}
