package com.aegis.desktop.ui

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.MailOutline
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aegis.desktop.AppState
import com.aegis.desktop.net.RoomDto

/** The three adaptive size classes from docs/design-guidelines.md §1. */
enum class SizeClass { Compact, Medium, Expanded }

fun sizeClassFor(width: androidx.compose.ui.unit.Dp): SizeClass = when {
    width < 600.dp -> SizeClass.Compact
    width < 840.dp -> SizeClass.Medium
    else -> SizeClass.Expanded
}

/** Width of the conversation column in the dual-pane layout (guideline: 320–360dp). */
val ListPaneWidth = 320.dp

private enum class Tab(val label: String) { Rooms("会话"), Settings("设置") }

/**
 * The window's only scaffold: it owns the size class, the rail/bottom bar and
 * the two-pane split. Everything the user selected lives in [AppState], so
 * resizing the window never resets the conversation.
 */
@Composable
fun MainShell(state: AppState) {
    var tab by remember { mutableStateOf(Tab.Rooms) }
    var compactChatOpen by remember { mutableStateOf(false) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val sizeClass = sizeClassFor(maxWidth)
        val room = state.selectedRoom
        val showChatOnly = sizeClass == SizeClass.Compact && compactChatOpen && room != null

        val navigationRail: @Composable () -> Unit = {
            NavigationRail(modifier = Modifier.fillMaxHeight()) {
                Spacer(Modifier.height(8.dp))
                NavigationRailItem(
                    selected = tab == Tab.Rooms,
                    onClick = { tab = Tab.Rooms; compactChatOpen = false },
                    icon = { Icon(Icons.Filled.MailOutline, contentDescription = "会话") },
                    label = { Text(Tab.Rooms.label, style = MaterialTheme.typography.labelMedium) },
                    alwaysShowLabel = true,
                )
                NavigationRailItem(
                    selected = tab == Tab.Settings,
                    onClick = { tab = Tab.Settings; compactChatOpen = false },
                    icon = { Icon(Icons.Filled.Settings, contentDescription = "设置") },
                    label = { Text(Tab.Settings.label, style = MaterialTheme.typography.labelMedium) },
                    alwaysShowLabel = true,
                )
            }
        }

        Scaffold(
            bottomBar = {
                if (sizeClass == SizeClass.Compact && !showChatOnly) {
                    NavigationBar {
                        NavigationBarItem(
                            selected = tab == Tab.Rooms,
                            onClick = { tab = Tab.Rooms },
                            icon = { Icon(Icons.Filled.MailOutline, contentDescription = "会话") },
                            label = { Text(Tab.Rooms.label) },
                        )
                        NavigationBarItem(
                            selected = tab == Tab.Settings,
                            onClick = { tab = Tab.Settings },
                            icon = { Icon(Icons.Filled.Settings, contentDescription = "设置") },
                            label = { Text(Tab.Settings.label) },
                        )
                    }
                }
            },
        ) { padding ->
            Column(modifier = Modifier.fillMaxSize().padding(padding)) {
                state.errorMessage?.let { message ->
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        )
                    }
                }
                Row(modifier = Modifier.fillMaxSize()) {
                when (sizeClass) {
                    SizeClass.Medium, SizeClass.Expanded -> {
                        navigationRail()
                        VerticalDivider(color = dividerColor())
                    }
                    SizeClass.Compact -> Unit
                }

                when {
                    tab == Tab.Settings -> SettingsPane(state, Modifier.fillMaxSize())

                    sizeClass == SizeClass.Compact -> {
                        if (showChatOnly && room != null) {
                            ChatPane(
                                state = state,
                                room = room,
                                showBack = true,
                                onBack = { compactChatOpen = false },
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            RoomListPane(
                                state = state,
                                selectedRoomId = state.selectedRoomId,
                                onSelect = { id ->
                                    state.selectRoom(id)
                                    compactChatOpen = true
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }

                    sizeClass == SizeClass.Medium -> {
                        val selected = room
                        if (selected != null && compactChatOpen) {
                            ChatPane(
                                state = state,
                                room = selected,
                                showBack = true,
                                onBack = { compactChatOpen = false },
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            RoomListPane(
                                state = state,
                                selectedRoomId = state.selectedRoomId,
                                onSelect = { id ->
                                    state.selectRoom(id)
                                    compactChatOpen = true
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }

                    else -> {
                        Row(Modifier.fillMaxSize()) {
                            RoomListPane(
                                state = state,
                                selectedRoomId = state.selectedRoomId,
                                onSelect = { state.selectRoom(it) },
                                modifier = Modifier.width(ListPaneWidth).fillMaxHeight(),
                            )
                            VerticalDivider(color = dividerColor())
                            val selected = room
                            if (selected == null) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    EmptyState("选择一个会话", "左侧列表里的消息会在这里显示")
                                }
                            } else {
                                ChatPane(
                                    state = state,
                                    room = selected,
                                    showBack = false,
                                    onBack = {},
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                    }
                }
            }
        }

        // Full-window call surface: incoming ring, live call, end card. It sits
        // above the whole shell so a ringing call is visible from any tab.
        val callController = state.calls
        val callState = callController?.state
        if (callController != null && callState != null && callState.isVisible) {
            CallScreen(callController, callState, Modifier.fillMaxSize())
        }
    }

    LaunchedEffect(state.errorMessage) {
        state.errorMessage?.let { message ->
            // Banners are rendered by the shell; keep it visible for a moment.
            kotlinx.coroutines.delay(6000)
            if (state.errorMessage == message) state.clearBanners()
        }
    }
}

/** Left column: search + the room list (context menu is desktop-only). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RoomListPane(
    state: AppState,
    selectedRoomId: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var query by remember { mutableStateOf("") }
    val searchFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val rooms = remember(state.rooms, query) {
        val needle = query.trim()
        if (needle.isEmpty()) state.rooms else state.rooms.filter {
            it.displayName(state.session?.userId.orEmpty()).contains(needle, ignoreCase = true)
        }
    }

    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.isCtrlPressed && event.key == Key.K) {
                    searchFocus.requestFocus()
                    true
                } else {
                    false
                }
            },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = state.session?.label?.ifBlank { "Aegis" } ?: "Aegis",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = state.connectionState,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).focusRequester(searchFocus),
            singleLine = true,
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            placeholder = { Text("搜索会话（Ctrl+K）") },
            shape = MaterialTheme.shapes.extraLarge,
        )
        HorizontalDivider(modifier = Modifier.padding(top = 12.dp), color = dividerColor())

        Box(Modifier.weight(1f)) {
            if (rooms.isEmpty()) {
                EmptyState("还没有会话", "在服务端创建群组后会出现在这里", Modifier.fillMaxSize())
            } else {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    items(rooms, key = { it.id }) { room ->
                        ContextMenuArea(
                            items = {
                                listOf(
                                    ContextMenuItem("刷新会话") { state.refreshRooms() },
                                    ContextMenuItem("复制会话名") {
                                        // Clipboard access on the desktop uses the AWT clipboard.
                                        java.awt.Toolkit.getDefaultToolkit().systemClipboard
                                            .setContents(java.awt.datatransfer.StringSelection(room.name), null)
                                    },
                                )
                            },
                        ) {
                            RoomRow(
                                room = room,
                                selfId = state.session?.userId.orEmpty(),
                                lastText = state.messages[room.id]?.lastOrNull()?.text.orEmpty(),
                                selected = room.id == selectedRoomId,
                                onClick = { onSelect(room.id) },
                            )
                        }
                    }
                }
                VerticalScrollbar(
                    adapter = rememberScrollbarAdapter(listState),
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                )
            }
        }
    }
}

@Composable
private fun RoomRow(
    room: RoomDto,
    selfId: String,
    lastText: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val background = when {
        selected -> MaterialTheme.colorScheme.secondaryContainer
        hovered -> MaterialTheme.colorScheme.surfaceContainerHighest
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(72.dp)
            .background(background)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        InitialAvatar(room.displayName(selfId))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = room.displayName(selfId),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (room.isChannel) {
                    Text(
                        text = "频道",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
            Text(
                text = lastText.ifBlank { room.description.ifBlank { "${room.members.size} 位成员" } },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Right column: conversation + composer. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatPane(
    state: AppState,
    room: RoomDto,
    showBack: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusManager = LocalFocusManager.current
    val listState = rememberLazyListState()
    var draft by remember(room.id) { mutableStateOf("") }
    val timeline = state.messages[room.id].orEmpty()
    val encrypted = state.e2ee?.canEncrypt(room.id) == true

    LaunchedEffect(timeline.size) {
        if (timeline.isNotEmpty()) listState.animateScrollToItem(timeline.lastIndex)
    }

    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.background)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    focusManager.clearFocus()
                    true
                } else {
                    false
                }
            },
    ) {
        TopAppBar(
            navigationIcon = {
                if (showBack) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            },
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    InitialAvatar(room.displayName(state.session?.userId.orEmpty()), size = 34.dp)
                    Column {
                        Text(
                            room.displayName(state.session?.userId.orEmpty()),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${room.members.size} 位成员 · ${if (room.isDm) "私聊" else if (room.isChannel) "频道" else "群组"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            actions = {
                // 1:1 calls only: the server relays call frames per user pair, and
                // a DM is the only place with exactly one peer.
                val peer = room.otherMember(state.session?.userId.orEmpty())
                if (room.isDm && peer != null) {
                    TextButton(
                        onClick = { state.startCall(room, com.aegis.desktop.call.CallMedia.Audio) },
                        enabled = state.calls != null,
                    ) { Text("语音") }
                    TextButton(
                        onClick = { state.startCall(room, com.aegis.desktop.call.CallMedia.Video) },
                        enabled = state.calls != null,
                    ) { Text("视频") }
                }
                EncryptionBadge(active = encrypted, modifier = Modifier.padding(end = 16.dp))
            },
        )

        Box(Modifier.weight(1f)) {
            if (timeline.isEmpty()) {
                EmptyState(
                    title = "还没有消息",
                    hint = if (encrypted) "此会话已启用端到端加密" else "此会话暂无可用房间密钥",
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(vertical = 8.dp)) {
                    items(timeline, key = { it.dto.id }) { message ->
                        val index = timeline.indexOf(message)
                        val previous = timeline.getOrNull(index - 1)
                        MessageBubble(
                            message = message,
                            showSender = previous?.dto?.senderId != message.dto.senderId,
                        )
                    }
                }
                VerticalScrollbar(
                    adapter = rememberScrollbarAdapter(listState),
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                )
            }
        }

        HorizontalDivider(color = dividerColor())
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(max = 160.dp)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.Enter && !event.isShiftPressed) {
                            if (draft.isNotBlank()) {
                                state.sendMessage(room.id, draft)
                                draft = ""
                            }
                            true
                        } else {
                            false
                        }
                    },
                placeholder = { Text("输入消息，Enter 发送，Shift+Enter 换行") },
                shape = MaterialTheme.shapes.extraLarge,
                maxLines = 6,
            )
            IconButton(
                onClick = {
                    if (draft.isNotBlank()) {
                        state.sendMessage(room.id, draft)
                        draft = ""
                    }
                },
                enabled = draft.isNotBlank(),
                modifier = Modifier.size(48.dp),
            ) {
                if (state.busy) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Filled.Send, contentDescription = "发送", modifier = Modifier.size(24.dp))
                }
            }
        }
    }
}
