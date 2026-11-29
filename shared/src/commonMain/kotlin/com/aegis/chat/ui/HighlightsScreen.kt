// ── SHARED (phase 3 / S3-c) ─────────────────────────────────────────────────
// Moved here from android/app/src/main/java/com/aegis/chat/ui/HighlightsScreen.kt
// verbatim (235 lines, 2 top-level declarations: `HighlightsScreen`, `HighlightRow`).
//
// 群精华消息列表（含「移出精华」确认弹窗）。依赖：`data.HighlightItem`、
// `data.formatRoomExtrasTime`（都在 shared 的 `data/RoomExtrasModels.kt`）以及同包的
// `GroupExtrasStrings`（本批一起搬进 shared 的 `ui/GroupExtrasStrings.kt`）。
// 零 `android.*`、零 `Toast`、零 `R.`。
//
// 包名不变 → 宿主调用点（`MainActivity` 的导航分支）零改动。
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aegis.chat.data.HighlightItem
import com.aegis.chat.data.formatRoomExtrasTime

// ---------------------------------------------------------------------------
// 0.1.x 精华消息（对标 QQ 群的「群精华」）
//
// 列表只读：宿主把 `GET /rooms/:id/highlights` 的结果映射成 [HighlightItem] 传进来，
// 点一行回调 `messageId` 让宿主滚到原消息；有权限（creator/admin）才出现「移出精华」。
// ---------------------------------------------------------------------------

/**
 * 精华消息列表。
 *
 * @param highlights 已按服务端顺序（新→旧）排好的精华消息。
 * @param loading 首次加载中（[highlights] 为空时显示骨架屏）。
 * @param error 拉取失败的错误文案（[highlights] 为空时显示错误态 + 重试）。
 * @param canManage 群主/管理员 → 每行多一个「移出精华」按钮。
 * @param onOpenMessage 跳到原消息（宿主按 messageId 定位到会话里的那条）。
 * @param onRemove 移出精华（宿主调 `DELETE /rooms/:id/highlights`）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HighlightsScreen(
    roomName: String,
    highlights: List<HighlightItem>,
    loading: Boolean,
    error: String?,
    canManage: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onOpenMessage: (messageId: String) -> Unit,
    modifier: Modifier = Modifier,
    onRemove: (HighlightItem) -> Unit = {},
) {
    var pendingRemove by remember { mutableStateOf<HighlightItem?>(null) }

    Scaffold(
        modifier = modifier,
        topBar = {
            AppTopBar(
                title = GroupExtrasStrings.highlightsTitle,
                subtitle = roomName.ifBlank { null },
                onBack = onBack,
                actions = {
                    IconButton(onClick = onRefresh, enabled = !loading) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = GroupExtrasStrings.highlightsRefresh,
                        )
                    }
                },
            )
        },
    ) { padding ->
        when {
            loading && highlights.isEmpty() -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                SkeletonList(rows = 6)
            }

            error != null && highlights.isEmpty() -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 32.dp, vertical = 64.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                TextButton(onClick = onRefresh) { Text(GroupExtrasStrings.commonRetry) }
            }

            highlights.isEmpty() -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 32.dp, vertical = 64.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Star,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(40.dp),
                )
                Text(
                    text = GroupExtrasStrings.highlightsEmpty,
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = GroupExtrasStrings.highlightsEmptyHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            else -> LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
            ) {
                items(highlights, key = { it.id }) { item ->
                    HighlightRow(
                        item = item,
                        canManage = canManage,
                        onOpen = { onOpenMessage(item.messageId) },
                        onRemove = { pendingRemove = item },
                    )
                }
            }
        }
    }

    val target = pendingRemove
    if (target != null) {
        AlertDialog(
            onDismissRequest = { pendingRemove = null },
            title = { Text(GroupExtrasStrings.highlightsRemoveTitle) },
            text = { Text(GroupExtrasStrings.highlightsRemoveBody) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRemove(target)
                        pendingRemove = null
                    },
                ) { Text(GroupExtrasStrings.highlightsRemove, color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemove = null }) {
                    Text(GroupExtrasStrings.commonCancel)
                }
            },
        )
    }
}

@Composable
private fun HighlightRow(
    item: HighlightItem,
    canManage: Boolean,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable(onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Avatar(
            text = item.authorName.take(1).ifBlank { "?" },
            color = MaterialTheme.colorScheme.primary,
            size = 40.dp,
            corner = 12.dp,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = item.excerpt.ifBlank { GroupExtrasStrings.highlightsEmptyExcerpt },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = listOf(
                    item.authorName.ifBlank { GroupExtrasStrings.highlightsUnknownAuthor },
                    formatRoomExtrasTime(item.createdAtMillis),
                ).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (canManage) {
            IconButton(onClick = onRemove) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = GroupExtrasStrings.highlightsRemove,
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}
