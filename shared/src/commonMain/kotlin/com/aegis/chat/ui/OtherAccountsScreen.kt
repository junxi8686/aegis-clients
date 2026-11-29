// ── SHARED (phase 3 / S3-c) ─────────────────────────────────────────────────
// Moved here from android/app/src/main/java/com/aegis/chat/ui/OtherAccountsScreen.kt
// verbatim (169 lines, 1 top-level declaration: `OtherAccountsScreen`).
//
// 多账号列表页（「其他账号」：每个账号一行，显示未读数、静音开关、切号按钮）。
// 依赖只有 `data.OtherAccount`（shared 的 `data/DemoData.kt`）和
// `i18n.LocalStrings` —— 零 `android.*`、零 `LocalContext`、零资源 id，
// `Scaffold`/`LazyColumn`/`Switch`/`RoundedCornerShape` 全是 CMP 公共 API。
//
// 包名不变（`com.aegis.chat.ui`）→ `MainActivity` 与 `MiscScreens`/`HomeScreens`
// 的现有引用（同包无需 import）继续解析。
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aegis.chat.data.OtherAccount
import com.aegis.chat.i18n.LocalStrings

/**
 * "其他账号" page, modelled on QQ's linked-account view but trimmed to what
 * actually exists in this product: logged-in accounts are automatic, so there
 * is no add/manage-account entry and no "other QQ accounts" shelf.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OtherAccountsScreen(
    accounts: List<OtherAccount>,
    notify: Boolean,
    onToggleNotify: (Boolean) -> Unit,
    onSwitch: (OtherAccount) -> Unit,
    onBack: () -> Unit,
) {
    val s = LocalStrings.current
    val unreadAccounts = accounts.filter { it.unread > 0 }

    Scaffold(
        topBar = { AppTopBar(s.scrOtherAccounts, s.authOtherAccountsSub, onBack = onBack) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            Icons.Filled.Notifications,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Column(Modifier.weight(1f)) {
                            Text(s.authOtherAccountsNotify, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                s.authOtherAccountsNotifySub,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = notify, onCheckedChange = onToggleNotify)
                    }
                }
            }

            item { SectionLabel(s.authLoggedInCount(accounts.size)) }
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    accounts.forEach { account ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.clickable { onSwitch(account) },
                        ) {
                            Box {
                                AvatarCircle(account.initial, account.color, size = 56.dp)
                                if (account.unread > 0) {
                                    Box(Modifier.align(Alignment.TopEnd)) {
                                        UnreadBadge(account.unread)
                                    }
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(account.nickname, style = MaterialTheme.typography.labelMedium)
                            Text(
                                account.serverName,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            item {
                Text(
                    s.authOtherAccountsHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            item { SectionLabel(s.chatSearchTypeMessage) }
            if (unreadAccounts.isEmpty()) {
                item { EmptyHint(s.authNoNewMessages) }
            } else {
                items(unreadAccounts, key = { it.accountId }) { account ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSwitch(account) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Avatar(account.initial, account.color, size = 44.dp, corner = 14.dp)
                        Column(Modifier.weight(1f)) {
                            Text(
                                "${account.serverName} · ${account.nickname}",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                s.authNewMessagesCount(account.unread),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Icon(
                            Icons.Filled.SwapHoriz,
                            contentDescription = s.serverSwitchAccount,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}
