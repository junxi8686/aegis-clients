package com.aegis.chat.ui

import android.widget.Toast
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
import com.aegis.chat.i18n.LocalStrings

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
    val s = LocalStrings.current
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
            Text(s.serverQrInvite, style = MaterialTheme.typography.headlineSmall)
            Text(
                serverName.ifBlank { s.serverQrCurrentServer },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (inviteLink.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color.White,
                    modifier = Modifier.padding(4.dp),
                ) {
                    QrImage(
                        content = inviteLink,
                        size = 768,
                        contentDescription = s.serverQrImageDesc,
                        modifier = Modifier.size(220.dp),
                    )
                }
                Text(
                    s.serverQrScanHint,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    s.serverQrInviteEmpty,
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
                            Toast.makeText(context, s.serverLinkCopied, Toast.LENGTH_SHORT).show()
                        }
                    },
                    enabled = inviteLink.isNotBlank(),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(s.commonCopyLink)
                }
                Button(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text(s.commonDone) }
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
    val s = LocalStrings.current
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
            Text(s.friendMyQr, style = MaterialTheme.typography.headlineSmall)
            Text(
                "${nickname.ifBlank { s.commonNotLoggedIn }} · ${serverName.ifBlank { s.serverQrCurrentServer }}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (link.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color.White,
                    modifier = Modifier.padding(4.dp),
                ) {
                    QrImage(
                        content = link,
                        size = 640,
                        contentDescription = s.friendMyQr,
                        modifier = Modifier.size(210.dp),
                    )
                }
                Text(
                    s.friendMyQrScanHint,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    s.friendMyQrEmpty,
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
                            Toast.makeText(context, s.friendMyLinkCopied, Toast.LENGTH_SHORT).show()
                        }
                    },
                    enabled = link.isNotBlank(),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(s.commonCopyLink)
                }
                Button(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text(s.commonDone) }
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
    val s = LocalStrings.current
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
            Text(s.friendShareContact, style = MaterialTheme.typography.headlineSmall)
            Text(nickname.ifBlank { s.friendUnknownUser }, style = MaterialTheme.typography.titleMedium)
            if (link.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color.White,
                    modifier = Modifier.padding(4.dp),
                ) {
                    QrImage(
                        content = link,
                        size = 640,
                        contentDescription = s.friendContactQr,
                        modifier = Modifier.size(200.dp),
                    )
                }
                Text(
                    s.friendContactQrHint(nickname),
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
                            Toast.makeText(context, s.friendContactLinkCopied, Toast.LENGTH_SHORT).show()
                        }
                    },
                    enabled = link.isNotBlank(),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(s.commonCopyLink)
                }
                Button(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text(s.commonDone) }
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
