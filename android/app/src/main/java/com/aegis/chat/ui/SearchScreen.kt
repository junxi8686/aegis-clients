package com.aegis.chat.ui

import android.content.Context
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.aegis.chat.data.ChatCache
import com.aegis.chat.data.HomeRow
import com.aegis.chat.data.SearchFilters
import com.aegis.chat.data.SearchHit
import com.aegis.chat.data.SearchIndex
import com.aegis.chat.data.SearchIndexStats
import com.aegis.chat.data.SearchMessageType
import com.aegis.chat.data.SearchOutcome
import com.aegis.chat.data.SearchTimeRange
import com.aegis.chat.i18n.LocalStrings
import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.net.ServerStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Cross-conversation search.
 *
 * Three tabs (消息 / 好友 / 群聊). The message tab queries the encrypted local
 * index built by [SearchIndex] — decrypted history only, never the server — and
 * groups the hits per conversation. Tapping a hit hands the message id to
 * [MessageJump] and opens the room through the normal navigation callback, so
 * `ChatScreen` can scroll to it.
 *
 * An empty query shows the recent conversations instead of an empty page.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    rows: List<HomeRow>,
    onBack: () -> Unit,
    onOpenRow: (HomeRow) -> Unit,
) {
    val context = LocalContext.current
    val s = LocalStrings.current
    var query by remember { mutableStateOf("") }
    var tab by remember { mutableStateOf(0) }
    var typeFilter by remember { mutableStateOf<SearchMessageType?>(null) }
    var timeRange by remember { mutableStateOf(SearchTimeRange.All) }
    var roomFilter by remember { mutableStateOf<String?>(null) }
    var outcome by remember { mutableStateOf<SearchOutcome?>(null) }
    var searching by remember { mutableStateOf(false) }
    var syncFraction by remember { mutableStateOf<Float?>(null) }
    var stats by remember { mutableStateOf<SearchIndexStats?>(null) }
    var indexError by remember { mutableStateOf<String?>(null) }

    val scope = remember { resolveSearchScope(context) }
    val cache = remember(scope) { scope?.let { ChatCache(context, it.serverId, it.accountId) } }
    val index = remember(scope) {
        scope?.let { resolved ->
            runCatching { SearchIndex(context, resolved.serverId, resolved.accountId) }
                .getOrNull()
                ?.also { created -> cache?.let(created::attach) }
        }
    }
    DisposableEffect(scope) {
        onDispose {
            index?.close()
            cache?.close()
        }
    }

    // One reconcile pass on open; afterwards only the rooms that actually got a
    // new message / edit / delete are re-read (see ChatCache.MessageWriteListener).
    LaunchedEffect(index) {
        val engine = index ?: return@LaunchedEffect
        val source = cache ?: return@LaunchedEffect
        syncFraction = 0f
        runCatching {
            withContext(Dispatchers.IO) {
                engine.syncAll(source) { progress -> syncFraction = progress.fraction }
                engine.stats()
            }
        }.onSuccess { stats = it }
            .onFailure { indexError = it.message ?: s.chatIndexFailed }
        syncFraction = null
    }

    LaunchedEffect(query, tab, typeFilter, timeRange, roomFilter, index) {
        val engine = index ?: return@LaunchedEffect
        val source = cache ?: return@LaunchedEffect
        if (tab != 0 || query.isBlank()) {
            outcome = null
            searching = false
            return@LaunchedEffect
        }
        searching = true
        delay(120) // debounce: one query per pause in typing
        val filters = SearchFilters(
            roomIds = roomFilter?.let { setOf(it) } ?: emptySet(),
            range = timeRange,
            types = typeFilter?.let { setOf(it) } ?: emptySet(),
        )
        withContext(Dispatchers.IO) {
            if (engine.hasPendingChanges()) engine.flushPending(source)
            engine.search(query, filters)
        }.let { outcome = it }
        searching = false
    }

    val accent = MaterialTheme.colorScheme.primary
    val roomsById = remember(rows) { rows.associateBy { it.id } }
    val hits = outcome?.hits.orEmpty()
    val grouped = remember(hits) { hits.groupBy { it.entry.roomId } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text(s.chatSearchTitle) },
                        singleLine = true,
                        shape = CircleShape,
                        leadingIcon = {
                            Icon(Icons.Filled.Search, contentDescription = null)
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {}),
                        modifier = Modifier.fillMaxWidth(),
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = s.commonBack)
                    }
                },
                actions = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Filled.Close, contentDescription = s.chatSearchClear)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            SecondaryTabRow(selectedTabIndex = tab) {
                listOf(s.chatSearchTypeMessage, s.chatSearchTypeFriend, s.chatSearchTypeGroup)
                    .forEachIndexed { position, label ->
                        Tab(
                            selected = tab == position,
                            onClick = { tab = position },
                            text = { Text(label) },
                        )
                    }
            }

            val busyFraction = syncFraction
            if (busyFraction != null) {
                // Index build / delta fold: determinate so the bar actually moves.
                LinearProgressIndicator(
                    progress = { busyFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                )
            } else if (searching) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                )
            } else {
                Spacer(Modifier.height(3.dp))
            }

            if (tab == 0) {
                FilterBar(
                    rows = rows,
                    typeFilter = typeFilter,
                    onTypeFilter = { typeFilter = it },
                    timeRange = timeRange,
                    onTimeRange = { timeRange = it },
                    roomFilter = roomFilter,
                    onRoomFilter = { roomFilter = it },
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                when (tab) {
                0 -> MessageResults(
                    query = query,
                    hitGroups = grouped,
                    roomsById = roomsById,
                    outcome = outcome,
                    searching = searching,
                    stats = stats,
                    indexError = indexError,
                    recentRows = sortHomeRows(rows),
                    onOpenRecent = onOpenRow,
                    onOpenHit = { hit ->
                        val room = roomsById[hit.entry.roomId] ?: fallbackRow(hit.entry.roomId, accent, s)
                        MessageJump.request(hit.entry.roomId, hit.entry.messageId)
                        onOpenRow(room)
                    },
                )
                1 -> UserSearchTab(
                    query = query,
                    rows = rows.filter { !it.channel }.filter { matchesRow(it, query) },
                    onOpenRow = onOpenRow,
                )
                else -> ConversationTab(
                    title = s.chatSearchTypeGroup,
                    emptyText = s.chatSearchGroupsEmpty,
                    rows = rows.filter { it.channel }.filter { matchesRow(it, query) },
                    onOpenRow = onOpenRow,
                )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 「好友」Tab：「用户」分组（本地好友 + 按 ID / 昵称精确命中）
// ---------------------------------------------------------------------------

/**
 * 全局搜索的「用户」分组。
 *
 * 两件事：本地好友按昵称/签名过滤（不联网），以及服务端精确查找
 * （纯数字 → `GET /users/by-uid/:uid`，否则 `GET /users/:nickname`），
 * 结果卡片和通讯录页共用 [UserHitCard]。查询 200 ms 防抖，输入为空时不发请求。
 *
 * 加好友走现有好友申请接口（`POST /friend-requests`）：用 [addTarget] 状态触发，
 * 这样这里不需要协程作用域，也不会因为重排丢掉结果。
 */
@Composable
private fun UserSearchTab(
    query: String,
    rows: List<HomeRow>,
    onOpenRow: (HomeRow) -> Unit,
) {
    val context = LocalContext.current
    val s = LocalStrings.current
    val trimmed = rememberDebouncedValue(query).trim()

    var friends by remember { mutableStateOf<List<UserHit>>(emptyList()) }
    var remote by remember { mutableStateOf<UserLookup?>(null) }
    var busy by remember { mutableStateOf(false) }
    var addTarget by remember { mutableStateOf<String?>(null) }
    var addBusy by remember { mutableStateOf(false) }
    var addNotice by remember { mutableStateOf<String?>(null) }

    // 好友列表只在进入这一 Tab 时拉一次；精确查找跟着输入走。
    LaunchedEffect(Unit) {
        friends = UserDirectory.friends(context)
    }
    LaunchedEffect(trimmed) {
        if (trimmed.isEmpty()) {
            remote = null
            busy = false
            return@LaunchedEffect
        }
        busy = true
        remote = UserDirectory.exact(context, trimmed)
        busy = false
    }
    LaunchedEffect(addTarget) {
        val target = addTarget ?: return@LaunchedEffect
        addBusy = true
        val failure = UserDirectory.addFriend(context, target)
        addNotice = failure ?: s.chatSearchFriendRequestSent
        addBusy = false
        addTarget = null
    }
    // 结果提示自己消失，不在页面上越堆越多。
    LaunchedEffect(addNotice) {
        if (addNotice != null) {
            delay(2600)
            addNotice = null
        }
    }

    val matches = remember(friends, trimmed) {
        if (trimmed.isEmpty()) {
            friends
        } else {
            friends.filter {
                it.nickname.contains(trimmed, ignoreCase = true) ||
                    it.bio.contains(trimmed, ignoreCase = true)
            }
        }
    }
    // 点好友只有在这台设备上已有和 TA 的会话时才跳转，不造死入口。
    val roomsByTitle = remember(rows) { rows.associateBy { it.title } }
    val remoteHit = remote?.first

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item { SectionLabel(s.chatSearchUsersSection(matches.size)) }
        items(matches, key = { "user-${it.id}" }) { user ->
            val room = roomsByTitle[user.nickname]
            UserResultRow(
                user = user,
                onOpen = room?.let { target -> { onOpenRow(target) } },
            )
        }
        if (matches.isEmpty() && !busy) {
            item { EmptyHint(s.chatSearchNoFriends) }
        }
        if (trimmed.isNotEmpty()) {
            item { SectionLabel(s.chatSearchExactLookup) }
            if (remoteHit != null) {
                item(key = "user-exact-${remoteHit.id}") {
                    Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                        UserHitCard(
                            hit = remoteHit,
                            busy = addBusy,
                            onAdd = { addTarget = remoteHit.nickname },
                        )
                    }
                }
            }
            if (busy) {
                item {
                    Text(
                        text = s.friendLookingUp,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            } else if (remoteHit == null) {
                item { UserSearchEmptyHint() }
            }
        }
        addNotice?.let { notice ->
            item {
                Text(
                    text = notice,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
        item { SectionLabel(s.chatSearchRoomsSection(rows.size)) }
        items(rows, key = { "user-row-${it.id}" }) { row ->
            ConversationRow(row = row, onClick = { onOpenRow(row) })
        }
        if (rows.isEmpty()) item { EmptyHint(s.chatSearchNoConversations) }
    }
}

/** 一个本地好友：头像 + 昵称 + 签名；有会话时整行可点（不会跳进空房间）。 */
@Composable
private fun UserResultRow(
    user: UserHit,
    onOpen: (() -> Unit)?,
) {
    val s = LocalStrings.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 好友行头像：同一个数据源（远程 → 本地 → 首字母）。
        DirectoryAvatar(
            userId = user.id,
            nickname = user.nickname,
            initial = user.nickname.take(1).ifBlank { "?" },
            color = MaterialTheme.colorScheme.primary,
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = user.nickname,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = user.bio.ifBlank { s.chatSearchNoChatWithThem },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Tabs / filters
// ---------------------------------------------------------------------------

/** Filters: message type chips, time window and conversation, all optional. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterBar(
    rows: List<HomeRow>,
    typeFilter: SearchMessageType?,
    onTypeFilter: (SearchMessageType?) -> Unit,
    timeRange: SearchTimeRange,
    onTimeRange: (SearchTimeRange) -> Unit,
    roomFilter: String?,
    onRoomFilter: (String?) -> Unit,
) {
    val s = LocalStrings.current
    var timeOpen by remember { mutableStateOf(false) }
    var roomOpen by remember { mutableStateOf(false) }
    val roomTitle = rows.firstOrNull { it.id == roomFilter }?.title
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            FilterChip(
                selected = typeFilter == null,
                onClick = { onTypeFilter(null) },
                label = { Text(s.chatSearchAllTypes) },
            )
        }
        SearchMessageType.entries.forEach { type ->
            item(key = "type-${type.name}") {
                FilterChip(
                    selected = typeFilter == type,
                    onClick = { onTypeFilter(if (typeFilter == type) null else type) },
                    label = { Text(s.searchTypeLabel(type)) },
                )
            }
        }
        item {
            Box {
                FilterChip(
                    selected = timeRange != SearchTimeRange.All,
                    onClick = { timeOpen = true },
                    label = { Text(s.searchRangeLabel(timeRange)) },
                    trailingIcon = {
                        Icon(
                            Icons.Filled.ArrowDropDown,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                )
                DropdownMenu(expanded = timeOpen, onDismissRequest = { timeOpen = false }) {
                    SearchTimeRange.entries.forEach { range ->
                        DropdownMenuItem(
                            text = { Text(s.searchRangeLabel(range)) },
                            onClick = {
                                onTimeRange(range)
                                timeOpen = false
                            },
                        )
                    }
                }
            }
        }
        item {
            Box {
                FilterChip(
                    selected = roomFilter != null,
                    onClick = { roomOpen = true },
                    label = {
                        Text(
                            text = roomFilter?.let { roomTitle ?: s.chatSearchSelectedRoom }
                                ?: s.chatSearchAllRooms,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    trailingIcon = {
                        Icon(
                            Icons.Filled.ArrowDropDown,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                )
                DropdownMenu(expanded = roomOpen, onDismissRequest = { roomOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(s.chatSearchAllRooms) },
                        onClick = {
                            onRoomFilter(null)
                            roomOpen = false
                        },
                    )
                    rows.forEach { row ->
                        DropdownMenuItem(
                            text = {
                                Text(row.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            onClick = {
                                onRoomFilter(row.id)
                                roomOpen = false
                            },
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Message results
// ---------------------------------------------------------------------------

@Composable
private fun MessageResults(
    query: String,
    hitGroups: Map<String, List<SearchHit>>,
    roomsById: Map<String, HomeRow>,
    outcome: SearchOutcome?,
    searching: Boolean,
    stats: SearchIndexStats?,
    indexError: String?,
    recentRows: List<HomeRow>,
    onOpenRecent: (HomeRow) -> Unit,
    onOpenHit: (SearchHit) -> Unit,
) {
    val s = LocalStrings.current
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        if (query.isBlank()) {
            item { SectionLabel(s.chatSearchRecentRooms) }
            items(recentRows, key = { "recent-${it.id}" }) { row ->
                ConversationRow(row = row, onClick = { onOpenRecent(row) })
            }
            if (recentRows.isEmpty()) item { EmptyHint(s.chatSearchNoRooms) }
            item {
                Text(
                    text = indexFootnote(stats, indexError, s),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
            return@LazyColumn
        }
        val hitCount = outcome?.hits?.size ?: 0
        item {
            Text(
                text = when {
                    outcome == null && searching -> s.chatSearching
                    hitCount == 0 && searching -> s.chatSearching
                    hitCount == 0 -> s.chatSearchNoMatchFor(query)
                    else -> s.chatSearchHits(hitCount, outcome?.tookMillis ?: 0)
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        hitGroups.forEach { (roomId, roomHits) ->
            item(key = "room-$roomId") {
                RoomHeader(
                    room = roomsById[roomId],
                    fallbackTitle = roomHits.firstOrNull()?.entry?.roomId
                        ?.let { s.chatSearchRoom(it.take(6)) }
                        ?: s.chatSearchConversation,
                    count = roomHits.size,
                )
            }
            items(roomHits, key = { "hit-${it.entry.messageId}" }) { hit ->
                MessageHitRow(hit = hit, onClick = { onOpenHit(hit) })
            }
        }
        if (hitCount == 0 && !searching && outcome == null) {
            item { EmptyHint(s.chatSearchKeywordEmpty) }
        }
        item {
            Text(
                text = indexFootnote(stats, indexError, s),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
    }
}

@Composable
private fun RoomHeader(
    room: HomeRow?,
    fallbackTitle: String,
    count: Int,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (room != null && room.channel) {
            ChannelIcon(room.announcement, group = room.kind == "group")
        } else {
            Avatar(
                room?.initial ?: fallbackTitle.take(1),
                room?.color ?: MaterialTheme.colorScheme.primary,
                size = 28.dp,
                corner = 10.dp,
            )
        }
        Text(
            text = room?.title ?: fallbackTitle,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "$count",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MessageHitRow(hit: SearchHit, onClick: () -> Unit) {
    val s = LocalStrings.current
    val entry = hit.entry
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = entry.senderName.ifBlank { entry.senderId },
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = formatHitTime(entry.createdAtMillis),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = highlight(hit.snippet, hit.highlights),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (entry.type != SearchMessageType.Text) {
            Spacer(Modifier.height(4.dp))
            TagPill(s.searchTypeLabel(entry.type))
        }
    }
}

/** Paints every matched range with the primary container role. */
@Composable
private fun highlight(text: String, ranges: List<IntRange>): AnnotatedString {
    val container = MaterialTheme.colorScheme.primaryContainer
    val onContainer = MaterialTheme.colorScheme.onPrimaryContainer
    return buildAnnotatedString {
        var cursor = 0
        ranges.sortedBy { it.first }.forEach { range ->
            val start = range.first.coerceIn(0, text.length)
            val end = (range.last + 1).coerceIn(start, text.length)
            if (start > cursor) append(text.substring(cursor, start))
            if (end > start) {
                withStyle(
                    SpanStyle(
                        background = container,
                        color = onContainer,
                        fontWeight = FontWeight.SemiBold,
                    ),
                ) {
                    append(text.substring(start, end))
                }
            }
            cursor = maxOf(cursor, end)
        }
        if (cursor < text.length) append(text.substring(cursor))
    }
}

@Composable
private fun ConversationRow(row: HomeRow, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (row.channel) {
            ChannelIcon(row.announcement, group = row.kind == "group")
        } else {
            // 私聊行：和主页会话列表、聊天页标题同一个头像数据源。
            DirectoryAvatar(
                nickname = row.title,
                initial = row.initial,
                color = row.color,
                size = 48.dp,
                corner = 16.dp,
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                row.title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                row.preview,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            row.time,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ConversationTab(
    title: String,
    emptyText: String,
    rows: List<HomeRow>,
    onOpenRow: (HomeRow) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item { SectionLabel("$title · ${rows.size}") }
        items(rows, key = { "${title}-${it.id}" }) { row ->
            ConversationRow(row = row, onClick = { onOpenRow(row) })
        }
        if (rows.isEmpty()) item { EmptyHint(emptyText) }
    }
}

// ---------------------------------------------------------------------------
// Helpers
// ---------------------------------------------------------------------------

/** (server, account) whose cache the index is scoped to. */
private data class SearchScope(val serverId: String, val accountId: String)

private fun resolveSearchScope(context: Context): SearchScope? = runCatching {
    val store = ServerStore(context)
    val server = store.lastActiveServerId()?.let(store::find) ?: return null
    val account = server.activeAccount ?: return null
    SearchScope(server.id, account.id)
}.getOrNull()

private fun matchesRow(row: HomeRow, query: String): Boolean =
    query.isBlank() ||
        row.title.contains(query, ignoreCase = true) ||
        row.preview.contains(query, ignoreCase = true)

/** Row used when a hit belongs to a conversation that is not in the home list. */
private fun fallbackRow(
    roomId: String,
    color: Color,
    strings: Strings = stringsNow(),
): HomeRow = HomeRow(
    id = roomId,
    channel = true,
    title = strings.chatSearchRoom(roomId.take(6)),
    preview = "",
    time = "",
    unread = 0,
    color = color,
    initial = strings.chatSearchInitial,
)

private fun indexFootnote(
    stats: SearchIndexStats?,
    error: String?,
    strings: Strings = stringsNow(),
): String = when {
    error != null -> strings.chatIndexUnavailable(error)
    stats == null -> strings.chatIndexBuilding
    stats.keystoreBacked -> strings.chatIndexStatsKeystore(stats.entries, formatIndexSize(stats.bytes))
    else -> strings.chatIndexStats(stats.entries, formatIndexSize(stats.bytes))
}

/**
 * Chip label for a message-type filter.
 *
 * `SearchMessageType` lives in `data/SearchIndex.kt` and keeps its own `label`; the
 * chip text is taken from the catalog here instead, so the whole search page follows
 * the selected language.
 */
private fun Strings.searchTypeLabel(type: SearchMessageType): String = when (type) {
    SearchMessageType.Text -> chatSearchFilterText
    SearchMessageType.Image -> chatSearchFilterImage
    SearchMessageType.File -> chatSearchFilterFile
    SearchMessageType.Voice -> chatSearchFilterVoice
}

/** Chip label for a time-window filter (see [searchTypeLabel]). */
private fun Strings.searchRangeLabel(range: SearchTimeRange): String = when (range) {
    SearchTimeRange.Week -> chatSearchRangeWeek
    SearchTimeRange.Month -> chatSearchRangeMonth
    SearchTimeRange.Year -> chatSearchRangeYear
    SearchTimeRange.All -> commonAll
}

private fun formatIndexSize(bytes: Long): String = when {
    bytes <= 0L -> "0 KB"
    bytes < 1024L * 1024L -> "${(bytes + 1023) / 1024} KB"
    else -> "%.1f MB".format(bytes / (1024f * 1024f))
}

private val SEARCH_TIME_TODAY: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val SEARCH_TIME_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd")
private val SEARCH_TIME_YEAR: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

private fun formatHitTime(millis: Long): String {
    if (millis <= 0L) return ""
    return runCatching {
        val moment = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
        val today = LocalDate.now()
        when {
            moment.toLocalDate() == today -> moment.format(SEARCH_TIME_TODAY)
            moment.year == today.year -> moment.format(SEARCH_TIME_DAY)
            else -> moment.format(SEARCH_TIME_YEAR)
        }
    }.getOrDefault("")
}
