// ── SHARED (phase 3 / S3-c) ─────────────────────────────────────────────────
// Moved here from android/app/src/main/java/com/aegis/chat/ui/VersionMismatchDialog.kt
// verbatim (203 lines, 4 top-level declarations: `VersionBlockedDialog`,
// `VersionServerAheadDialog`, `VersionServerBehindDialog`, `VersionDiffList`).
//
// 版本不匹配的四个对话框（阻断 / 服务端更新 / 客户端更新 / 差异清单）。
// 依赖只有 `net.VersionCompat`（本批同一 commit 搬进 shared 的 `net/VersionCompat.kt`）
// 和 `i18n.stringsNow`（shared）。零 `android.*`；`DialogProperties` 是
// `androidx.compose.ui.window`，CMP 桌面端也有同名实现。
// 文件里提到 `ChatUiTheme` 的两处都是**注释**，没有引用（脚本核对过）。
//
// 包名不变 → `MainActivity`/`ChatScreens`/`HomeScreens` 的调用点零改动。
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.net.VersionCompat

/**
 * 客户端 / 服务端版本不一致时的三个对话框（0.1.9，task-46 客户端部分）。
 *
 * 分两种语气，规则只有一条：**能继续用就绝不遮挡**。
 *
 *  - [VersionBlockedDialog]：服务端 `minClientVersion` 高于本机（服务器版本高、客户端
 *    太旧）。红色 `errorContainer`、遮罩/返回键都关不掉，只能「去更新」或「退出登录」——
 *    继续用下去会丢消息或写出服务端读不懂的数据；
 *  - [VersionServerAheadDialog]：服务器已升级、本机还能用。非阻断，「知道了」+「查看差异」，
 *    差异列的是 `features` 里本机**不认识**的项（服务器新增的能力）；
 *  - [VersionServerBehindDialog]：本机比服务器新（服务器旧）。非阻断，「知道了」+
 *    「查看受影响功能」，列的是本机需要、而服务器没声明的 feature——也就是被禁用的入口。
 *
 * 文案全部走 `i18n/` 五语言词条（`stringsNow()` 取用户选择的语言）。task-52 之后
 * `ChatUiTheme` 已经包了唯一的 `ProvideStrings`（shared），`LocalStrings` 与
 * `stringsNow()` 走同一条解析链；弹窗仍用 `stringsNow()` 是因为它们由 Activity 直接
 * `show`，不保证在主题的 composition 里。
 */
@Composable
fun VersionBlockedDialog(
    clientVersion: String,
    requiredVersion: String,
    serverVersion: String? = null,
    onUpdate: () -> Unit,
    onLogout: () -> Unit,
) {
    val strings = stringsNow()
    AlertDialog(
        onDismissRequest = {
            // 遮罩、返回键都不关闭：只有「去更新」/「退出登录」两个出口。
        },
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
        // 唯一的红色弹窗：这里是真的用不了，不是提醒。
        containerColor = MaterialTheme.colorScheme.errorContainer,
        iconContentColor = MaterialTheme.colorScheme.onErrorContainer,
        titleContentColor = MaterialTheme.colorScheme.onErrorContainer,
        textContentColor = MaterialTheme.colorScheme.onErrorContainer,
        icon = { Icon(Icons.Filled.SystemUpdate, contentDescription = null) },
        title = { Text(strings.versionBlockedTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(strings.versionBlockedBody(requiredVersion, clientVersion))
                Text(
                    strings.versionAboutLine(
                        clientVersion,
                        serverVersion ?: strings.versionServerUnknown,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onUpdate) { Text(strings.versionBlockedUpdate) }
        },
        dismissButton = {
            TextButton(onClick = onLogout) { Text(strings.versionBlockedLogout) }
        },
    )
}

/**
 * 服务器比客户端新（但还能用）：非阻断，列出本机不认识的新功能。
 *
 * [newFeatureIds] 为空时不显示「查看差异」按钮——服务器只是升了版本号，没有新能力。
 */
@Composable
fun VersionServerAheadDialog(
    clientVersion: String,
    serverVersion: String?,
    newFeatureIds: List<String>,
    onDismiss: () -> Unit,
) {
    val strings = stringsNow()
    var detailsOpen by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.SystemUpdate, contentDescription = null) },
        title = { Text(strings.versionAheadTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(strings.versionAheadBody(serverVersion ?: strings.versionServerUnknown, clientVersion))
                if (detailsOpen) {
                    VersionDiffList(
                        label = strings.versionAheadDetailsLabel,
                        ids = newFeatureIds,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(strings.commonGotIt) }
        },
        dismissButton = {
            if (newFeatureIds.isNotEmpty() && !detailsOpen) {
                TextButton(onClick = { detailsOpen = true }) { Text(strings.versionAheadDetails) }
            }
        },
    )
}

/**
 * 服务器比客户端旧：非阻断，列出这台服务器上没有的入口。
 *
 * [missingFeatureIds] 按 [VersionCompat.NAMED_FEATURES] 的顺序给出，已经过滤成
 * “用户看得懂的名字”，所以这里不可能是空的——空了就不该弹这个框。
 */
@Composable
fun VersionServerBehindDialog(
    clientVersion: String,
    serverVersion: String?,
    missingFeatureIds: List<String>,
    onDismiss: () -> Unit,
) {
    val strings = stringsNow()
    var detailsOpen by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.VpnKey, contentDescription = null) },
        title = { Text(strings.versionBehindTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(strings.versionBehindBody(serverVersion ?: strings.versionServerUnknown, clientVersion))
                if (detailsOpen) {
                    VersionDiffList(
                        label = strings.versionBehindDetailsLabel,
                        ids = missingFeatureIds,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(strings.commonGotIt) }
        },
        dismissButton = {
            if (missingFeatureIds.isNotEmpty() && !detailsOpen) {
                TextButton(onClick = { detailsOpen = true }) { Text(strings.versionBehindDetails) }
            }
        },
    )
}

/** 「这里差了什么」的那一小段列表：标题 + 每行一个 feature 的人话名字。 */
@Composable
private fun VersionDiffList(label: String, ids: List<String>) {
    val strings = stringsNow()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 240.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        ids.forEach { id ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("·", style = MaterialTheme.typography.bodyMedium)
                Text(
                    strings.versionFeatureLabel(id),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}
