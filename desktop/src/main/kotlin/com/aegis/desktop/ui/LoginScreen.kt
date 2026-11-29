package com.aegis.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aegis.desktop.AppState
import kotlinx.coroutines.launch

/**
 * Login / register screen: multi-server list on the left of the form, address +
 * nickname + password in the middle. Enter submits; the server's
 * `/api/v1/server/info` answer is shown so the user knows what they are joining.
 */
@Composable
fun LoginScreen(state: AppState) {
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf(state.config.activeBaseUrl.ifBlank { "127.0.0.1:8080" }) }
    var nickname by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var probeText by remember { mutableStateOf<String?>(null) }

    Box(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center,
    ) {
        Card(
            modifier = Modifier.widthIn(max = 520.dp).padding(24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            shape = MaterialTheme.shapes.extraLarge,
        ) {
            Column(
                modifier = Modifier
                    .padding(28.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(color = MaterialTheme.colorScheme.primary, shape = CircleShape) {
                        Text(
                            "A",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                    Column {
                        Text("Aegis", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            "自托管 · 匿名 · 端到端加密聊天",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (state.config.servers.isNotEmpty()) {
                    Text("已保存的服务器", style = MaterialTheme.typography.labelLarge)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        state.config.servers.forEach { saved ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                FilterChip(
                                    selected = address == saved.baseUrl,
                                    onClick = {
                                        address = saved.baseUrl
                                        nickname = saved.nickname
                                        probeText = null
                                    },
                                    label = {
                                        Text(
                                            text = saved.baseUrl + if (saved.nickname.isNotBlank()) " · ${saved.nickname}" else "",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                )
                                if (saved.token.isNotBlank()) {
                                    OutlinedButton(onClick = { state.resume(saved) }) { Text("继续") }
                                }
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it; probeText = null },
                    label = { Text("服务器地址") },
                    placeholder = { Text("127.0.0.1:8080") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    supportingText = { probeText?.let { Text(it) } },
                )
                OutlinedTextField(
                    value = nickname,
                    onValueChange = { nickname = it },
                    label = { Text("昵称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("密码") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        if (!state.busy) state.login(address, nickname, password, register = false)
                    }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown && event.key == Key.Enter && !state.busy) {
                                state.login(address, nickname, password, register = false)
                                true
                            } else {
                                false
                            }
                        },
                )

                state.errorMessage?.let { message ->
                    Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = { state.login(address, nickname, password, register = false) },
                        enabled = !state.busy && nickname.isNotBlank() && password.isNotBlank(),
                        modifier = Modifier.height(48.dp),
                    ) {
                        if (state.busy) {
                            CircularProgressIndicator(modifier = Modifier.width(20.dp), strokeWidth = 2.dp)
                        } else {
                            Text("登录")
                        }
                    }
                    OutlinedButton(
                        onClick = { state.login(address, nickname, password, register = true) },
                        enabled = !state.busy && nickname.isNotBlank() && password.isNotBlank(),
                        modifier = Modifier.height(48.dp),
                    ) { Text("注册新账号") }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                probeText = "连接中…"
                                val info = state.probeServer(address)
                                probeText = info?.let {
                                    "服务器：${it.name.ifBlank { "未命名" }} · 版本 ${it.version ?: "?"} · " +
                                        "注册${if (it.registrationOpen) "开放" else "关闭"} · 协议 ${it.apiVersion ?: "?"}"
                                } ?: "无法连接该服务器"
                            }
                        },
                        enabled = !state.busy,
                    ) { Text("测试连接") }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "版本 0.1.0 · 身份密钥保存在 ~/.config/aegis/",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
