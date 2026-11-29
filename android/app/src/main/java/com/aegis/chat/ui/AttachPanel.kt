package com.aegis.chat.ui

import android.widget.Toast
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContactPage
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Poll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import com.aegis.chat.i18n.LocalStrings
import com.aegis.chat.ui.anim.Motion
import com.aegis.chat.net.UserProfileDto
import com.aegis.chat.net.cleanDisplayText
import com.aegis.chat.net.apiClientFor
import com.aegis.chat.ui.anim.animationsEnabled

// ---------------------------------------------------------------------------
// 微信式附件面板（输入栏「+」→ 下方 4 列图标网格）
//
// 规矩（见 docs/design-guidelines.md §2–§3）：
//   * 容器 surfaceContainerLow，图标块 surfaceContainerHighest，文字 labelMedium(12sp)；
//   * 只放真能用的入口（宿主没接线就不显示，绝不放死按钮）；
//   * 动效 200 ms，transform/opacity 为主，系统关闭动画时直接到位。
// ---------------------------------------------------------------------------

/** 面板展开/收起与「+」旋转的时长（MD3「容器 200–300 ms」的下限）。 */
const val ATTACH_PANEL_MOTION_MS = 200

/** 面板最小高度：约两行 64dp 图标块 + 12sp 文字（200–240dp 区间）。 */
private val AttachPanelMinHeight = 200.dp

/** 图标块边长（触控区由整格撑到 ≥48dp×86dp）。 */
private val AttachIconBlock = 64.dp

/** 网格列数。 */
private const val ATTACH_COLUMNS = 4

/**
 * 入场动画：从输入栏下沿往下展开 + 淡入。
 *
 * 面板挂在 `bottomBar` 的 `Column` 里、输入栏之后，所以展开时输入栏整体上抬，
 * 聊天窗口不动（不覆盖）。系统关闭动画时返回 [EnterTransition.None]，直接到位。
 */
@Composable
fun attachPanelEnter(): EnterTransition =
    if (animationsEnabled()) {
        expandVertically(
            animationSpec = tween(ATTACH_PANEL_MOTION_MS, easing = Motion.Standard),
            expandFrom = Alignment.Top,
        ) + fadeIn(animationSpec = tween(ATTACH_PANEL_MOTION_MS, easing = Motion.Standard))
    } else {
        EnterTransition.None
    }

/** 出场动画：往上收 + 淡出，比入场略快。 */
@Composable
fun attachPanelExit(): ExitTransition =
    if (animationsEnabled()) {
        shrinkVertically(
            animationSpec = tween(ATTACH_PANEL_MOTION_MS, easing = Motion.Accelerate),
            shrinkTowards = Alignment.Top,
        ) + fadeOut(animationSpec = tween(ATTACH_PANEL_MOTION_MS, easing = Motion.Accelerate))
    } else {
        ExitTransition.None
    }

/** 面板里的一格：图标 + 文案 + 点击行为。 */
data class AttachAction(
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
)

/**
 * 图标集合放在这里，宿主（`Screens.kt`）不必为了换图标去改 import 块——
 * 那个文件同时有好几路在改，少碰一处少一次冲突。
 */
object AttachIcons {
    val gallery: ImageVector = Icons.Filled.PhotoLibrary
    val camera: ImageVector = Icons.Filled.PhotoCamera
    val file: ImageVector = Icons.Filled.InsertDriveFile
    val voice: ImageVector = Icons.Filled.Mic
    val contact: ImageVector = Icons.Filled.ContactPage

    /** 群投票（只在群聊里挂；入口卡片与文案见 `PollScreen.kt` / `attachPollAction`）。 */
    val poll: ImageVector = Icons.Filled.Poll
}

/**
 * 输入栏左侧的「+」按钮：面板打开时旋转 45° 变成「×」。
 *
 * 旋转用 `animateFloatAsState`（只动 transform，200 ms）；`contentDescription`
 * 跟着状态变，读屏用户能听出「展开/收起」。
 */
@Composable
fun AttachToggleButton(
    open: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = LocalStrings.current
    val rotation by animateFloatAsState(
        targetValue = if (open) 45f else 0f,
        animationSpec = if (animationsEnabled()) {
            tween(ATTACH_PANEL_MOTION_MS, easing = Motion.Standard)
        } else {
            snap()
        },
        label = "attachToggleRotation",
    )
    IconButton(onClick = onClick, modifier = modifier) {
        Icon(
            imageVector = Icons.Filled.Add,
            contentDescription = if (open) s.attachPanelCollapse else s.chatAttach,
            modifier = Modifier.rotate(rotation),
        )
    }
}

/**
 * 4 列图标网格。行数由入口数量决定（当前最多 6 个 → 两行），不滚动：
 * 面板本身就是短列表，`LazyVerticalGrid` 在这里没有收益。
 */
@Composable
fun AttachPanel(
    actions: List<AttachAction>,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = AttachPanelMinHeight)
                .navigationBarsPadding()
                .padding(horizontal = 8.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            actions.chunked(ATTACH_COLUMNS).forEach { rowActions ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    rowActions.forEach { action ->
                        AttachCell(action = action, modifier = Modifier.weight(1f))
                    }
                    // 不足一行时补空位，保证各格宽度一致（4 列对齐）。
                    repeat(ATTACH_COLUMNS - rowActions.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun AttachCell(action: AttachAction, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = action.onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            modifier = Modifier.size(AttachIconBlock),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = action.icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(28.dp),
                )
            }
        }
        Text(
            text = action.label,
            // M3 labelMedium 就是 12sp，不再自己写死字号。
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/**
 * 可以做成名片发出去的人。
 *
 * [id] 是**服务端用户 id**（发送名片时唯一可信的标识）；[uid] 只是"给人看/给人念"
 * 的顺序数字 ID（旧服务器没有 → null，界面就不显示 `ID n`）。昵称可以重复，所以
 * 任何跳转/发送都必须用 [id]，绝不能用昵称兜底。
 */
data class ShareableContact(
    val id: String,
    val nickname: String,
    val uid: Long? = null,
    /** 服务端头像的附件 id（`GET /uploads/:id` 的末段）；没有就是首字母头像。 */
    val avatarId: String? = null,
    val avatarUrl: String? = null,
)

/**
 * 「名片」选择层：**按昵称或数字 ID 搜人，选中就发一张名片**。
 *
 * 三件事：
 *  1. **搜索**：输入框认两种查询——纯数字走 `GET /users/by-uid/:uid`（精确定位），
 *     其余走「昵称候选列表」。昵称**可以重复**，所以非数字查询永远返回列表让人挑：
 *     服务端 0.1.13 的 `GET /users/search?q=`（完全相同 → 前缀 → 包含）优先，再并上
 *     本会话可见的人（群成员 / 单聊对方），老服务器也有东西可搜。
 *  2. **选中即发送**：宿主给了 [onSend] 就走结构化名片（`kind = "card"`）；没给就退回
 *     老行为（把"昵称 · ID n"放进剪贴板），绝不假装发出去。
 *  3. **不崩**：没登录 / 网络不通 / 老服务器没有 `/users/search` → 列表退回本地可见
 *     的人，一个字都不会报错。
 *
 * @param onSend 选中一个人 → 发名片。**这是唯一需要宿主接的线**（见
 *   `/tmp/NOTES-fix-card.md` 的接线片段）。
 * @param selfId 自己的 userId：从候选里剔掉（给自己发名片没有意义）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactCardPickerSheet(
    contacts: List<ShareableContact>,
    onDismiss: () -> Unit,
    onSend: ((ShareableContact) -> Unit)? = null,
    selfId: String? = null,
    roomId: String? = null,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val s = LocalStrings.current
    var query by remember { mutableStateOf("") }
    // 输入停 200ms 才查：每敲一个字打一次服务端会把搜索打成刷屏。
    val debounced = rememberDebouncedValue(query)
    var results by remember { mutableStateOf(emptyList<ShareableContact>()) }
    var searching by remember { mutableStateOf(false) }

    // 会话里可见的人（群成员 / 单聊对方），去掉自己后当"空搜索"的默认列表。
    val visible = remember(contacts, selfId) {
        contacts.filterNot { it.id.isBlank() || it.id == selfId }.distinctBy { it.id }
    }

    fun pick(contact: ShareableContact) {
        if (onSend != null) {
            onSend(contact)
        } else {
            // 宿主还没接线：保持旧行为（复制文本），不要让用户以为已经发出去了。
            val card = buildString {
                append(contact.nickname)
                contact.uid?.let { append("\nID ").append(it) }
            }
            clipboard.setText(AnnotatedString(card))
            Toast.makeText(context, s.friendShareCardCopied, Toast.LENGTH_SHORT).show()
        }
        onDismiss()
    }

    LaunchedEffect(debounced, visible) {
        val q = debounced.trim()
        if (q.isEmpty()) {
            results = visible
            searching = false
            return@LaunchedEffect
        }
        searching = true
        val api = apiClientFor(context)
        val out = LinkedHashMap<String, ShareableContact>()
        fun add(contact: ShareableContact?) {
            if (contact == null || contact.id.isBlank() || contact.id == selfId) return
            if (contact.id !in out) out[contact.id] = contact
        }
        if (UserDirectory.isNumericQuery(q)) {
            // 纯数字 = 精确 ID：只有一个人（可能是 0 个）。
            val uid = q.toLongOrNull() ?: 0L
            add(runCatching { api?.getUserByUid(uid) }.getOrNull()?.toShareable())
        } else {
            // 1) 服务端候选列表（昵称可重复 → 这里天然是多条）。
            runCatching { api?.searchUsers(q).orEmpty() }
                .getOrDefault(emptyList())
                .forEach { dto -> add(dto.toShareable()) }
            // 2) 本会话可见的人里昵称包含关键词的（老服务器 / 离线时唯一的来源）。
            visible.filter { it.nickname.contains(q, ignoreCase = true) }.forEach(::add)
            // 3) 一条都没找到时，再试一次"昵称精确命中"（老后端昵称唯一，这条就是答案）。
            if (out.isEmpty()) {
                add(runCatching { api?.findUser(q) }.getOrNull()?.toShareable())
            }
        }
        results = out.values.take(UserDirectory.MAX_CANDIDATES)
        searching = false
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
        ) {
            Text(
                text = s.cardPickerTitle,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            Text(
                text = s.cardPickerHint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            // 搜索框：昵称或数字 ID。清空输入立刻回到"可见的人"，不残留上一次结果。
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(s.cardPickerSearchHint) },
                singleLine = true,
                shape = CircleShape,
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    when {
                        searching -> CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                        query.isNotEmpty() -> IconButton(onClick = { query = "" }) {
                            Icon(Icons.Filled.Close, contentDescription = s.userSearchClear)
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
            val shown = if (query.isBlank()) visible else results
            Column(
                Modifier
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                shown.forEach { contact ->
                    ListItem(
                        headlineContent = {
                            Text(contact.nickname, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                        supportingContent = {
                            // 数字 ID 是"到底是哪一个同名的人"的唯一线索，能显示就必须显示。
                            Text(contact.uid?.let { "ID $it" } ?: s.friendShareCardNoUid)
                        },
                        leadingContent = {
                            UserAvatar(
                                path = null,
                                text = contact.nickname.take(1).ifBlank { "?" },
                                color = MaterialTheme.colorScheme.primary,
                                size = 40.dp,
                                corner = 12.dp,
                                avatarId = contact.avatarId,
                                avatarUrl = contact.avatarUrl,
                                load = { key -> UserDirectory.loadAvatar(context, key) },
                            )
                        },
                        modifier = Modifier.clickable { pick(contact) },
                    )
                }
                if (shown.isEmpty()) {
                    Text(
                        text = if (query.isBlank()) s.friendShareCardEmpty else s.cardPickerEmpty,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

/** 服务端资料 → 名片选择层的一行（只保留发送名片真正要用的字段）。 */
private fun UserProfileDto.toShareable(): ShareableContact? {
    val userId = cleanDisplayText(id) ?: return null
    val name = cleanDisplayText(nickname) ?: return null
    return ShareableContact(
        id = userId,
        nickname = name,
        uid = uid,
        avatarId = cleanDisplayText(avatarId),
        avatarUrl = cleanDisplayText(avatarUrl),
    )
}
