package com.aegis.chat.ui

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * Add a friend by nickname: sends a real verification request
 * (`POST /friend-requests`). The request only becomes a friend after the other
 * side accepts on their 新的朋友 page.
 *
 * [onSendFriendRequest] is wired by the host; the legacy [onStartDirectMessage]
 * fallback only exists so an old caller still compiles.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddFriendScreen(
    onBack: () -> Unit,
    nickname: String = "",
    serverName: String = "",
    personalLink: String = "",
    busy: Boolean = false,
    error: String? = null,
    notice: String? = null,
    onSendFriendRequest: ((nickname: String, message: String) -> Unit)? = null,
    onStartDirectMessage: (String) -> Unit = {},
    // Kept for source compatibility; this page has no scan entry (single scan per
    // screen rule: 通讯录右上角 already owns it).
    onScan: () -> Unit = {},
) {
    var targetNickname by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val canSend = !busy && targetNickname.isNotBlank()

    Scaffold(topBar = { AppTopBar("加好友", "按昵称发送好友验证", onBack = onBack) }) { padding ->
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
                        "按昵称加好友",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        "输入对方在这台服务器里的昵称，发送好友验证。对方在「新的朋友」里通过后，" +
                            "你们才会成为好友并出现在通讯录里。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = targetNickname,
                        onValueChange = { targetNickname = it },
                        label = { Text("对方昵称") },
                        singleLine = true,
                        enabled = !busy,
                        isError = error != null,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = message,
                        onValueChange = { if (it.length <= 80) message = it },
                        label = { Text("验证消息（可选）") },
                        placeholder = { Text("我是…") },
                        singleLine = true,
                        enabled = !busy,
                        supportingText = { Text("${message.length}/80") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (error != null) {
                        Text(
                            text = error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (notice != null && error == null) {
                        Text(
                            text = notice,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Button(
                        onClick = {
                            val target = targetNickname.trim()
                            if (onSendFriendRequest != null) {
                                onSendFriendRequest.invoke(target, message.trim())
                            } else {
                                // Transitional fallback for hosts not wired yet.
                                onStartDirectMessage(target)
                            }
                        },
                        enabled = canSend,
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
                            Text("正在发送好友验证…")
                        } else {
                            Icon(Icons.Filled.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(8.dp))
                            Text("发送好友验证")
                        }
                    }
                }
            }

            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("我的二维码", style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (personalLink.isNotBlank()) {
                            "朋友在同一服务器扫码后，可以直接加你为好友。"
                        } else {
                            "登录后才会生成个人二维码。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    if (personalLink.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = Color.White,
                            modifier = Modifier.padding(4.dp),
                        ) {
                            Image(
                                bitmap = rememberQrCode(personalLink, 640),
                                contentDescription = "我的好友二维码",
                                modifier = Modifier.size(180.dp),
                            )
                        }
                        Text(
                            "${nickname.ifBlank { "未登录" }} · ${serverName.ifBlank { "当前服务器" }}",
                            style = MaterialTheme.typography.labelMedium,
                        )
                        OutlinedButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(personalLink))
                                Toast.makeText(context, "我的链接已复制", Toast.LENGTH_SHORT).show()
                            },
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("复制我的链接")
                        }
                    } else {
                        Icon(
                            Icons.Filled.PersonAdd,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
