package com.aegis.chat.ui

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

// ---------------------------------------------------------------------------
// Bottom sheets built from real server/account data: invite QR, my QR and a
// shared contact QR. Scanning any of them works through the real scanner page.
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerInviteSheet(
    onDismiss: () -> Unit,
    serverName: String = "",
    inviteLink: String = "",
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("邀请加入服务器", style = MaterialTheme.typography.headlineSmall)
            Text(
                serverName.ifBlank { "当前服务器" },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (inviteLink.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color.White,
                    modifier = Modifier.padding(4.dp),
                ) {
                    Image(
                        bitmap = rememberQrCode(inviteLink, 768),
                        contentDescription = "服务器二维码",
                        modifier = Modifier.size(220.dp),
                    )
                }
                Text(
                    "让朋友打开「扫一扫」→ 拍照或从相册选择这张二维码，就会自动填好服务器地址并校验。",
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    "登录后才会生成这台服务器的邀请信息。",
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        if (inviteLink.isNotBlank()) {
                            clipboard.setText(AnnotatedString(inviteLink))
                            Toast.makeText(context, "服务器链接已复制", Toast.LENGTH_SHORT).show()
                        }
                    },
                    enabled = inviteLink.isNotBlank(),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("复制链接")
                }
                Button(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("完成") }
            }
        }
    }
}

/** My personal QR code, built from the real logged-in account. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MyQrSheet(
    onDismiss: () -> Unit,
    nickname: String = "",
    serverName: String = "",
    link: String = "",
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("我的二维码", style = MaterialTheme.typography.headlineSmall)
            Text(
                "${nickname.ifBlank { "未登录" }} · ${serverName.ifBlank { "当前服务器" }}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (link.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color.White,
                    modifier = Modifier.padding(4.dp),
                ) {
                    Image(
                        bitmap = rememberQrCode(link, 640),
                        contentDescription = "我的二维码",
                        modifier = Modifier.size(210.dp),
                    )
                }
                Text(
                    "朋友用「扫一扫」识别这张码后，如果和你在同一台服务器，会直接打开你们的私聊。",
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    "登录后才会生成个人二维码。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        if (link.isNotBlank()) {
                            clipboard.setText(AnnotatedString(link))
                            Toast.makeText(context, "我的链接已复制", Toast.LENGTH_SHORT).show()
                        }
                    },
                    enabled = link.isNotBlank(),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("复制链接")
                }
                Button(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("完成") }
            }
        }
    }
}

/** Share one contact as a QR code (same payload the scanner understands). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareProfileSheet(
    nickname: String,
    serverAddress: String,
    userId: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val link = rememberProfileLink(serverAddress, nickname, userId)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("分享联系人", style = MaterialTheme.typography.headlineSmall)
            Text(nickname.ifBlank { "未知用户" }, style = MaterialTheme.typography.titleMedium)
            if (link.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color.White,
                    modifier = Modifier.padding(4.dp),
                ) {
                    Image(
                        bitmap = rememberQrCode(link, 640),
                        contentDescription = "联系人二维码",
                        modifier = Modifier.size(200.dp),
                    )
                }
                Text(
                    "对方在同一台服务器上扫码后，会直接和 ${nickname} 打开私聊。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        if (link.isNotBlank()) {
                            clipboard.setText(AnnotatedString(link))
                            Toast.makeText(context, "联系人链接已复制", Toast.LENGTH_SHORT).show()
                        }
                    },
                    enabled = link.isNotBlank(),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("复制链接")
                }
                Button(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("完成") }
            }
        }
    }
}

/** `chatui://user?server=…&name=…&id=…` — the payload [ShareProfileSheet] shows. */
@Composable
fun rememberProfileLink(serverAddress: String, nickname: String, userId: String): String {
    if (serverAddress.isBlank() || nickname.isBlank()) return ""
    val encodedServer = java.net.URLEncoder.encode(serverAddress, "UTF-8")
    val encodedName = java.net.URLEncoder.encode(nickname, "UTF-8")
    val encodedId = java.net.URLEncoder.encode(userId, "UTF-8")
    return androidx.compose.runtime.remember(serverAddress, nickname, userId) {
        "chatui://user?server=$encodedServer&name=$encodedName&id=$encodedId"
    }
}
