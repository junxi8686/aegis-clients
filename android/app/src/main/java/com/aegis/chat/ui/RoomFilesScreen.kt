package com.aegis.chat.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aegis.chat.data.RoomFileItem
import com.aegis.chat.data.RoomFileKind
import com.aegis.chat.data.RoomFilePage
import com.aegis.chat.data.RoomFileRow
import com.aegis.chat.data.RoomFileStats
import com.aegis.chat.data.RoomFilesGrouping
import com.aegis.chat.data.RoomFilesLayout
import com.aegis.chat.data.formatFileSize
import com.aegis.chat.data.formatRoomExtrasTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

// ---------------------------------------------------------------------------
// 0.1.x 群扩展（群文件/相册/语音、精华消息、群名片、群投票）的界面。
//
// 规矩（沿用 0.1.1 群管理那套）：
//   * 只用 M3 默认组件 + MaterialTheme 的角色（primary / surfaceContainer* / error …），
//     不写死颜色、字号、圆角；卡片统一 `MaterialTheme.shapes.medium`；
//   * 左右 16dp、可点区域 ≥48dp；
//   * 宿主没接线的入口不显示（绝不放死按钮）。
//
// 文案集中在同包的 [GroupExtrasStrings]（已搬到 shared，见
// `shared/…/ui/GroupExtrasStrings.kt`）：键名语义化，之后整体换成
// `stringsNow().xxx` 只需改这一个 object 的方法体，界面代码不用动。
// ---------------------------------------------------------------------------

// ---------------------------------------------------------------------------
// 群文件 / 相册 / 语音
// ---------------------------------------------------------------------------

/**
 * 群文件页的数据来源，由宿主注入（以后接 `ApiClient.roomFiles`）。
 *
 * 分页语义：第一次传 `cursor = null`；返回的 [RoomFilePage.nextCursor] 原样回传取下一页，
 * [RoomFilePage.hasMore] 为 false 时停止。抛出的异常由界面显示成错误态 + 重试。
 */
typealias RoomFilesLoader =
    suspend (roomId: String, kind: RoomFileKind, cursor: String?) -> RoomFilePage

/** 一个 Tab 的界面状态（三个 Tab 各存一份，来回切不丢已加载的列表）。 */
private class RoomFilesTabUiState {
    var items by mutableStateOf<List<RoomFileItem>>(emptyList())
    var cursor by mutableStateOf<String?>(null)
    var hasMore by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var refreshing by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var loaded by mutableStateOf(false)
    var appendFailed by mutableStateOf(false)

    /** 下拉刷新 / 手动刷新的请求号（+1 就重新拉第一页）。 */
    var request by mutableStateOf(0)

    /** 已经拉过的请求号，避免切 Tab 回来重复刷第一页。 */
    var handledRequest by mutableStateOf(-1)

    /** 加载更多失败后的重试号（+1 就让 LaunchedEffect 再跑一次）。 */
    var loadMoreTick by mutableStateOf(0)
}

/** 群文件页开着时的自动刷新周期（只在列表停在顶部时生效，见 [RoomFilesScreen]）。 */
private const val ROOM_FILES_AUTO_REFRESH_MS = 20_000L

private val ROOM_FILE_KINDS: List<RoomFileKind> = listOf(
    RoomFileKind.File,
    RoomFileKind.Image,
    RoomFileKind.Voice,
)

/**
 * 群文件页：文件 / 相册 / 语音三个 Tab（`SecondaryTabRow`）。
 *
 * - 列表按上传人分组、时间倒序；相册 Tab 三列缩略图（点击看大图）；
 * - 空态 / 加载态 / 错误态 / 下拉刷新 / 上滑加载更多都有；
 * - 删除入口只在 [canDelete]（宿主按 `deleteMessages` 权限算）为 true 时出现。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoomFilesScreen(
    roomId: String,
    roomName: String,
    canDelete: Boolean,
    loadPage: RoomFilesLoader,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    loadImage: ImageLoader? = null,
    onDownload: ((RoomFileItem) -> Unit)? = null,
    onPlayVoice: ((RoomFileItem) -> Unit)? = null,
    onDelete: (RoomFileItem) -> Unit = {},
    stats: RoomFileStats? = null,
    initialKind: RoomFileKind = RoomFileKind.File,
    /**
     * 已经被 `file_removed` 删掉的条目（`messageId` / `attachmentId`，宿主维护）。
     *
     * 页面开着时宿主收到帧就往里加一条，这里立刻把三个 Tab 里对应的行摘掉；
     * 页面关着时宿主也记着，进来时（第一次渲染前的那次 `LaunchedEffect`）就滤掉。
     * 下一页 `/files` 本来也不会再返回它 —— 这只是让「刚被删掉」和「翻到那一页」
     * 之间不再残留一行点不开的文件。
     */
    removedKeys: Set<String> = emptySet(),
) {
    var tab by remember(roomId) {
        mutableStateOf(if (initialKind in ROOM_FILE_KINDS) initialKind else RoomFileKind.File)
    }
    val states = remember(roomId) {
        mutableStateMapOf(
            RoomFileKind.File to RoomFilesTabUiState(),
            RoomFileKind.Image to RoomFilesTabUiState(),
            RoomFileKind.Voice to RoomFilesTabUiState(),
        )
    }
    val state = states.getValue(tab)
    val listState = remember(tab) { LazyListState() }

    // 群文件/相册列表自动刷新：这一页开着的时候每 20 秒把当前 Tab 的第一页重拉一次
    // （别人刚传的文件不用退出重进才出现）。只在「列表停在顶部」时刷新——用户在
    // 往下翻已加载的多页时不打断他，滚动位置和已加载的页都保住。
    LaunchedEffect(tab) {
        while (true) {
            delay(ROOM_FILES_AUTO_REFRESH_MS)
            val ui = state
            if (ui.loaded && !ui.loading && !ui.refreshing && listState.firstVisibleItemIndex <= 1) {
                ui.request += 1
            }
        }
    }
    val latestLoader by rememberUpdatedState(loadPage)
    var viewer by remember { mutableStateOf<ImageBitmap?>(null) }
    var pendingDelete by remember { mutableStateOf<RoomFileItem?>(null) }

    // `file_removed`：三个 Tab 都把被删的那一条摘掉（幂等，重复的 key 不会出错）。
    // 放在列表渲染之前，所以「别人刚删了文件」这一幕不会先留下一行可点的死条目。
    LaunchedEffect(roomId, removedKeys) {
        if (removedKeys.isEmpty()) return@LaunchedEffect
        states.values.forEach { ui ->
            val kept = ui.items.filterNot {
                it.messageId in removedKeys || it.attachmentId in removedKeys
            }
            if (kept.size != ui.items.size) ui.items = kept
        }
    }

    val subtitle = remember(roomName, stats) {
        buildString {
            append(roomName)
            val summary = stats
            if (summary != null && summary.count > 0) {
                append(" · ")
                append(GroupExtrasStrings.filesStats(summary.count, formatFileSize(summary.totalBytes)))
            }
        }.trim()
    }

    // 第一页：切 Tab / 下拉刷新 / 点刷新按钮都会走这里。
    // handledRequest 记住「这个请求号已经拉过了」，来回切 Tab 不会重复刷第一页。
    LaunchedEffect(tab, state.request) {
        val ui = state
        val kind = tab
        if (ui.loaded && ui.request == ui.handledRequest) return@LaunchedEffect
        val refresh = ui.loaded
        ui.handledRequest = ui.request
        if (refresh) ui.refreshing = true else ui.loading = true
        ui.error = null
        try {
            val page = latestLoader(roomId, kind, null)
            ui.items = page.items.sortedByDescending { it.createdAtMillis }
            ui.cursor = page.nextCursor
            ui.hasMore = page.hasMore && page.items.isNotEmpty()
            ui.loaded = true
            ui.appendFailed = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            ui.error = failure.message?.takeIf { it.isNotBlank() }
                ?: GroupExtrasStrings.filesLoadFailed
        } finally {
            ui.loading = false
            ui.refreshing = false
        }
    }

    val atEnd by remember(tab) {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 3
        }
    }

    // 加载更多：滚到接近底部时自动拉下一页（失败后停在重试行，不自动重试）。
    LaunchedEffect(tab, atEnd, state.hasMore, state.items.size, state.loadMoreTick) {
        val ui = state
        if (!atEnd || !ui.hasMore || ui.loading || ui.refreshing || ui.appendFailed) {
            return@LaunchedEffect
        }
        ui.loading = true
        try {
            val page = latestLoader(roomId, tab, ui.cursor)
            if (page.items.isEmpty()) {
                ui.hasMore = false
            } else {
                val known = ui.items.mapTo(HashSet()) { it.id }
                val merged = ui.items + page.items.filterNot { it.id in known }
                ui.items = merged.sortedByDescending { it.createdAtMillis }
                ui.cursor = page.nextCursor
                ui.hasMore = page.hasMore && page.nextCursor != null
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ui.appendFailed = true
        } finally {
            ui.loading = false
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            AppTopBar(
                title = GroupExtrasStrings.filesTitle,
                subtitle = subtitle.ifBlank { null },
                onBack = onBack,
                actions = {
                    IconButton(
                        onClick = { state.request += 1 },
                        enabled = !state.loading && !state.refreshing,
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = GroupExtrasStrings.filesRefresh)
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            SecondaryTabRow(selectedTabIndex = ROOM_FILE_KINDS.indexOf(tab)) {
                ROOM_FILE_KINDS.forEach { kind ->
                    Tab(
                        selected = tab == kind,
                        onClick = { tab = kind },
                        text = { Text(roomFileTabLabel(kind)) },
                        icon = {
                            Icon(
                                imageVector = roomFileTabIcon(kind),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                    )
                }
            }

            PullToRefreshBox(
                isRefreshing = state.refreshing,
                onRefresh = { state.request += 1 },
                modifier = Modifier.fillMaxSize(),
            ) {
                when {
                    state.loading && state.items.isEmpty() -> SkeletonList(
                        rows = 6,
                        modifier = Modifier.padding(top = 8.dp),
                    )

                    state.error != null && state.items.isEmpty() -> RoomFilesErrorBlock(
                        message = state.error.orEmpty(),
                        onRetry = { state.request += 1 },
                    )

                    state.items.isEmpty() -> RoomFilesEmptyBlock(kind = tab)

                    else -> {
                        val groups = RoomFilesGrouping.group(
                            state.items,
                            GroupExtrasStrings.filesUnknownUploader,
                        )
                        val rows = RoomFilesLayout.rows(
                            groups,
                            grid = tab == RoomFileKind.Image,
                        )
                        val download = onDownload
                        val playVoice = onPlayVoice
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
                        ) {
                            items(rows, key = { it.key }) { row ->
                                when (row) {
                                    is RoomFileRow.Header -> RoomFileGroupHeader(row)

                                    is RoomFileRow.Entry -> RoomFileEntryRow(
                                        item = row.item,
                                        voice = tab == RoomFileKind.Voice,
                                        canDelete = canDelete,
                                        onOpen = download?.let { action -> { action(row.item) } },
                                        onPlay = playVoice?.let { action -> { action(row.item) } },
                                        onDelete = { pendingDelete = row.item },
                                    )

                                    is RoomFileRow.PhotoStrip -> RoomFilePhotoStrip(
                                        items = row.items,
                                        load = loadImage,
                                        onOpen = { bitmap -> viewer = bitmap },
                                        onDownload = download,
                                    )
                                }
                            }
                            item(key = "room-files-footer") {
                                RoomFilesFooter(
                                    loading = state.loading,
                                    appendFailed = state.appendFailed,
                                    hasMore = state.hasMore,
                                    count = state.items.size,
                                    onRetry = {
                                        state.appendFailed = false
                                        state.loadMoreTick += 1
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val shown = viewer
    if (shown != null) {
        FullScreenImageDialog(image = shown, onDismiss = { viewer = null })
    }

    val target = pendingDelete
    if (target != null) {
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(GroupExtrasStrings.filesDeleteTitle) },
            text = {
                Text(
                    GroupExtrasStrings.filesDeleteBody(
                        target.name.ifBlank { GroupExtrasStrings.filesUntitled },
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDelete(target)
                        pendingDelete = null
                    },
                ) { Text(GroupExtrasStrings.commonDelete, color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(GroupExtrasStrings.commonCancel)
                }
            },
        )
    }
}

private fun roomFileTabLabel(kind: RoomFileKind): String = when (kind) {
    RoomFileKind.File -> GroupExtrasStrings.filesTabFiles
    RoomFileKind.Image -> GroupExtrasStrings.filesTabPhotos
    RoomFileKind.Voice -> GroupExtrasStrings.filesTabVoices
}

private fun roomFileTabIcon(kind: RoomFileKind): ImageVector = when (kind) {
    RoomFileKind.File -> Icons.Filled.InsertDriveFile
    RoomFileKind.Image -> Icons.Filled.Photo
    RoomFileKind.Voice -> Icons.Filled.Mic
}

@Composable
private fun RoomFilesErrorBlock(message: String, onRetry: () -> Unit) {
    // 可滚动：空/错误态也要能下拉刷新（PullToRefreshBox 靠子级 nested scroll）。
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
        TextButton(onClick = onRetry) { Text(GroupExtrasStrings.commonRetry) }
    }
}

@Composable
private fun RoomFilesEmptyBlock(kind: RoomFileKind) {
    val title = when (kind) {
        RoomFileKind.File -> GroupExtrasStrings.filesEmptyFiles
        RoomFileKind.Image -> GroupExtrasStrings.filesEmptyPhotos
        RoomFileKind.Voice -> GroupExtrasStrings.filesEmptyVoices
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 32.dp, vertical = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = roomFileTabIcon(kind),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(40.dp),
        )
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text(
            text = GroupExtrasStrings.filesEmptyHint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun RoomFileGroupHeader(row: RoomFileRow.Header) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Avatar(
            text = row.uploaderName.take(1).ifBlank { "?" },
            color = MaterialTheme.colorScheme.primary,
            size = 24.dp,
            corner = 8.dp,
        )
        Text(
            text = row.uploaderName.ifBlank { GroupExtrasStrings.filesUnknownUploader },
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = GroupExtrasStrings.filesGroupCount(row.count),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun RoomFileEntryRow(
    item: RoomFileItem,
    voice: Boolean,
    canDelete: Boolean,
    onOpen: (() -> Unit)?,
    onPlay: (() -> Unit)?,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val open = onOpen
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(if (open != null) Modifier.clickable(onClick = open) else Modifier)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            modifier = Modifier.size(40.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (voice) Icons.Filled.Mic else Icons.Filled.InsertDriveFile,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = item.name.ifBlank { GroupExtrasStrings.filesUntitled },
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = listOfNotNull(
                    item.sizeLabel,
                    item.uploaderName.ifBlank { null },
                    formatRoomExtrasTime(item.createdAtMillis),
                ).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (voice && onPlay != null) {
            IconButton(onClick = onPlay) {
                Icon(Icons.Filled.PlayArrow, contentDescription = GroupExtrasStrings.filesPlay)
            }
        }
        if (!voice && open != null) {
            IconButton(onClick = open) {
                Icon(Icons.Filled.Download, contentDescription = GroupExtrasStrings.filesDownload)
            }
        }
        if (canDelete) {
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = GroupExtrasStrings.commonDelete,
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun RoomFilePhotoStrip(
    items: List<RoomFileItem>,
    load: ImageLoader?,
    onOpen: (ImageBitmap) -> Unit,
    modifier: Modifier = Modifier,
    onDownload: ((RoomFileItem) -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items.forEach { item ->
            RoomFileThumb(
                item = item,
                load = load,
                onOpen = onOpen,
                onTapWithoutImage = onDownload?.let { action -> { action(item) } },
                modifier = Modifier.weight(1f),
            )
        }
        repeat(RoomFilesLayout.PHOTO_COLUMNS - items.size) {
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun RoomFileThumb(
    item: RoomFileItem,
    load: ImageLoader?,
    onOpen: (ImageBitmap) -> Unit,
    modifier: Modifier = Modifier,
    onTapWithoutImage: (() -> Unit)? = null,
) {
    // attempt +1 = 重新拉一次缩略图（失败后点一下重试）。
    var attempt by remember(item.id) { mutableIntStateOf(0) }
    var failed by remember(item.id, attempt) { mutableStateOf(false) }
    val bitmap by produceState<ImageBitmap?>(initialValue = null, item.id, attempt) {
        value = null
        failed = false
        val loader = load ?: return@produceState
        val loaded = try {
            loader(item.attachmentId)
        } catch (_: Exception) {
            null
        }
        failed = loaded == null
        value = loaded
    }
    val shown = bitmap
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            // 缩略图还没加载出来时，点击退化为「下载原图」，不做一个点了没反应的格子。
            .clickable(enabled = shown != null || onTapWithoutImage != null) {
                val current = shown
                if (current != null) onOpen(current) else onTapWithoutImage?.invoke()
            },
        contentAlignment = Alignment.Center,
    ) {
        when {
            shown != null -> Image(
                bitmap = shown,
                contentDescription = item.name.ifBlank { GroupExtrasStrings.filesPhotoOpen },
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )

            load == null -> Icon(
                imageVector = Icons.Filled.Photo,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            failed -> IconButton(onClick = { attempt += 1 }) {
                Icon(
                    imageVector = Icons.Filled.BrokenImage,
                    contentDescription = GroupExtrasStrings.commonRetry,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }

            else -> Md3LoadingIndicator(size = 20.dp)
        }
    }
}

@Composable
private fun RoomFilesFooter(
    loading: Boolean,
    appendFailed: Boolean,
    hasMore: Boolean,
    count: Int,
    onRetry: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        when {
            loading -> CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)

            appendFailed -> TextButton(onClick = onRetry) {
                Text(GroupExtrasStrings.filesLoadMoreFailed)
            }

            !hasMore && count > 0 -> Text(
                text = GroupExtrasStrings.filesEnd,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            else -> Spacer(Modifier.height(8.dp))
        }
    }
}

// ---------------------------------------------------------------------------
// 群信息页的入口卡：群文件 / 精华消息 / 我在本群的昵称
// ---------------------------------------------------------------------------

/**
 * 房间信息页里的「群工具」卡片（群文件 / 精华消息 / 群名片）。
 *
 * [onOpenFiles] / [onOpenHighlights] 为 null 时那一行不出现（宿主还没接导航，
 * 就不摆一个点了没反应的入口）。群名片永远可用：它在本地弹输入框。
 */
@Composable
fun GroupExtrasToolsCard(
    cardName: String,
    onOpenFiles: (() -> Unit)?,
    onOpenHighlights: (() -> Unit)?,
    onEditCardName: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Column {
            if (onOpenFiles != null) {
                GroupExtrasEntryRow(
                    icon = Icons.Filled.Folder,
                    title = GroupExtrasStrings.filesTitle,
                    subtitle = GroupExtrasStrings.filesEntrySubtitle,
                    onClick = onOpenFiles,
                )
                HorizontalDivider(modifier = Modifier.padding(start = 56.dp))
            }
            if (onOpenHighlights != null) {
                GroupExtrasEntryRow(
                    icon = Icons.Filled.Star,
                    title = GroupExtrasStrings.highlightsTitle,
                    subtitle = GroupExtrasStrings.highlightsEntrySubtitle,
                    onClick = onOpenHighlights,
                )
                HorizontalDivider(modifier = Modifier.padding(start = 56.dp))
            }
            GroupExtrasEntryRow(
                icon = Icons.Filled.Person,
                title = GroupExtrasStrings.cardEntryTitle,
                subtitle = cardName.ifBlank { GroupExtrasStrings.cardEntryNone },
                onClick = onEditCardName,
            )
        }
    }
}

@Composable
private fun GroupExtrasEntryRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 「我在本群的昵称」输入框（M3 `AlertDialog`，≤32 字）。
 *
 * 只做本地校验 + 回调；落库由宿主调 `PUT /rooms/:id/members/me/card`，
 * 因此这里没有 busy 之外的网络状态。
 */
@Composable
fun GroupCardNameDialog(
    initial: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    busy: Boolean = false,
) {
    var value by remember(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(GroupExtrasStrings.cardDialogTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it.take(GroupExtrasStrings.CARD_NAME_MAX) },
                    label = { Text(GroupExtrasStrings.cardEntryTitle) },
                    singleLine = true,
                    enabled = !busy,
                    supportingText = {
                        Text(GroupExtrasStrings.cardCounter(value.length))
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = GroupExtrasStrings.cardHint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = { onSave(value.trim()) },
            ) { Text(GroupExtrasStrings.commonSave) }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) {
                Text(GroupExtrasStrings.commonCancel)
            }
        },
    )
}

/** 顶部「+」面板里的投票入口（宿主拼 `AttachAction` 列表时直接调）。 */
fun attachPollAction(onClick: () -> Unit): AttachAction = AttachAction(
    label = GroupExtrasStrings.pollEntry,
    icon = AttachIcons.poll,
    onClick = onClick,
)
