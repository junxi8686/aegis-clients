// ── SHARED (phase 3 / S3-c) ─────────────────────────────────────────────────
// Moved here from android/app/src/main/java/com/aegis/chat/ui/SecretChatInfo.kt
// (74 lines, 1 top-level declaration: `SecretChatInfoScreen`) — **plus the two
// composables it composes**, which lived in sibling Android files and would
// otherwise have left shared referencing Android-only code:
//
//   * `SecretChatInfoLine`      ← android `ui/SecretChatUi.kt`   (30 lines, pure)
//   * `SecretChatPrivacySection` ← android `ui/SecretChatPrivacy.kt` (85 lines)
//     + its private `Caption` helper
//   * `canDetectScreenCapture()` (new, 1 line + 1 const) replaces the one Android
//     call the section made: `SecretChatPrivacy.canDetectCapture()`, which was
//     literally `Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE`.
//     Same trick (and same justification) as S3-b's `isDynamicColorSupported()`:
//     `PlatformInfo.sdkInt` is the S1 seam for `Build.VERSION.SDK_INT` (0 on
//     desktop → "can't detect", which is the honest answer on X11/Wayland).
//     The Android original now delegates here, so there is one owner per fact.
//
// **What did not move, and why**: the page's third block,
// `SecretKeyAutoResendRow()` (`android ui/KeyHealthUi.kt`), is reached through
// `KeyHealthHub`, whose `attach(session: ChatSession)` names `ChatSession` — the
// 163 KB Android-only session class that S3-a §9.2 put in the 35-file SCC. Rather
// than drag `ChatSession` (or reshape `KeyHealthHub`) into this batch, the page
// takes it as a **slot**: `keyHealthSection: @Composable () -> Unit = {}`. The host
// (`MainActivity`, the only production call site) passes
// `{ SecretKeyAutoResendRow() }`, byte-for-byte the same rendering as before.
// Tests call the page without it and get the same pixels — `SecretKeyAutoResendRow`
// returns early when `KeyHealthHub.isAvailable()` is false, which is always true
// under Robolectric (no `ChatSession`), so the default is behaviourally identical.
// Unblocking the slot properly = give `KeyHealthHub` a `Host` interface; that is
// next-batch work and it unblocks `KeyHealthUi.kt` (134 lines) at the same time.
//
// Package unchanged (`com.aegis.chat.ui`) → `MainActivity` (1 call site + 2 test
// files) and `ChatScreens.kt:1093` (`SecretChatInfoLine`) keep resolving.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aegis.chat.i18n.LocalStrings
import com.aegis.chat.platform.PlatformInfo

// ---------------------------------------------------------------------------
// 私密聊天信息页（能力说明 + 设置区块入口）。
// ---------------------------------------------------------------------------

/** 截屏检测只有 Android 14（API 34）起才有官方回调 `registerScreenCaptureCallback`。 */
const val SCREEN_CAPTURE_MIN_SDK: Int = 34

/**
 * 这台设备能不能「知道对方截了屏」。
 *
 * Android 14 起才有官方回调；更早的系统和桌面端（`PlatformInfo.sdkInt == 0`）
 * 不猜、也不假装检测得到，界面上如实写「此系统版本无法检测截屏」。
 * Android 侧的同名判断 `SecretChatPrivacy.canDetectCapture()` 现在转调这里。
 */
fun canDetectScreenCapture(): Boolean = PlatformInfo.sdkInt >= SCREEN_CAPTURE_MIN_SDK

/**
 * 私密聊天信息页（聊天页 ⋮ →「群信息 / 成员管理」这一项在私密聊天里进这里）。
 *
 * 页面上只有两块：一行「端到端加密 · 仅本设备」（和聊天信息弹窗共用
 * [SecretChatInfoLine]），以及「隐私」区块。普通聊天不会走到这个页面。
 *
 * [keyHealthSection] 是宿主注入的「密钥」区块（`SecretKeyAutoResendRow`）：它要读
 * `KeyHealthHub`，而 hub 握着 `ChatSession`，所以本批留成槽位而不是搬进来。
 * 不传就什么都不画 —— 和「没有会话时整块隐藏」的原有行为一致。
 */
@Composable
fun SecretChatInfoScreen(
    roomName: String,
    screenProtected: Boolean,
    busy: Boolean = false,
    error: String? = null,
    onBack: () -> Unit,
    onToggle: (Boolean) -> Unit,
    keyHealthSection: @Composable () -> Unit = {},
) {
    val s = LocalStrings.current
    Scaffold(
        topBar = { AppTopBar(s.secretChatInfoTitle, roomName, onBack = onBack) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 8.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SecretChatInfoLine()
                Text(
                    s.secretChatOnlyTheseDevices,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            SecretChatPrivacySection(
                screenProtected = screenProtected,
                busy = busy,
                error = error,
                onToggle = onToggle,
            )
            // 密钥区块：缺钥匙时对方会来申请补发，这里能关掉自动回应（task-26）。
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            keyHealthSection()
        }
    }
}

/**
 * 私密聊天里唯一那行固定说明：`端到端加密 · 仅本设备`。
 *
 * 位置就是「聊天信息」页里的一行（像 Telegram 资料页那样）。全 App 只有这一处
 * 定义，其他私密聊天相关的信息页/区块请复用这个 composable，避免文案分叉。
 */
@Composable
fun SecretChatInfoLine(modifier: Modifier = Modifier) {
    val s = LocalStrings.current
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            Icons.Filled.Lock,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = s.secretChatE2eeLine,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 「隐私」区块：禁止截屏与录屏的 M3 `Switch`。
 *
 * 只在私密聊天的信息页里出现——普通聊天没有这个概念，那里不显示这一块。
 */
@Composable
fun SecretChatPrivacySection(
    screenProtected: Boolean,
    busy: Boolean = false,
    error: String? = null,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = LocalStrings.current
    val canDetect = canDetectScreenCapture()
    Column(modifier.fillMaxWidth()) {
        SectionLabel(s.secretChatPrivacySection)
        SettingRow(
            icon = Icons.Filled.Lock,
            title = s.secretChatScreenProtectTitle,
            subtitle = if (screenProtected) {
                s.secretChatScreenProtectOn
            } else {
                s.secretChatScreenProtectOff
            },
            onClick = { if (!busy) onToggle(!screenProtected) },
            trailing = {
                Switch(
                    checked = screenProtected,
                    onCheckedChange = { value -> if (!busy) onToggle(value) },
                    enabled = !busy,
                )
            },
        )
        when {
            // 关掉保护以后，能不能“知道对方截了屏”取决于系统版本：如实说。
            !screenProtected && !canDetect -> Caption(s.secretChatCannotDetect)
            !screenProtected && canDetect -> Caption(s.secretChatCaptureNotice)
        }
        if (busy) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                Text(s.secretChatPrivacySaving, style = MaterialTheme.typography.bodySmall)
            }
        }
        error?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        // 边界：不夸大能力，用户自己判断够不够。
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Filled.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            Text(
                s.secretChatPrivacyLimit,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Caption(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
}
