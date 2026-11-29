// ── SHARED (phase 3 / S3-c) ─────────────────────────────────────────────────
// Moved here from android/app/src/main/java/com/aegis/chat/ui/PollScreen.kt
// verbatim (611 lines, 7 top-level declarations: `PollCreateScreen`, `PollCard`,
// `PollSwitchRow`, `PollOptionRow`, `pollDeadlineText`, `pollDurationLabel`,
// `pollDraftErrorText`).
//
// 群投票的发布页 + 消息里的投票卡片 + 到期/百分比文案。
// 依赖全部已在 shared：
//   * `data.{RoomPoll, PollOption, PollDraft, PollDraftError, PollDraftRules,
//     PollDuration, PollMath}` → `data/RoomExtrasModels.kt`（S4-data 批搬的）；
//   * 同包 `GroupExtrasStrings` → 本批抽出的 `ui/GroupExtrasStrings.kt`。
// 零 `android.*`（`imePadding()`/`LinearProgressIndicator`/`FilterChip` 都是 CMP
// 公共 API，和 `Posts.kt` 里那三处 inset 修饰符同源）。
//
// 包名不变 → `ChatScreens`/`AttachPanel`/`MessageActions` 里的 `PollCard(...)` 等
// 调用点零改动。
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Poll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aegis.chat.data.PollDraft
import com.aegis.chat.data.PollDraftError
import com.aegis.chat.data.PollDraftRules
import com.aegis.chat.data.PollDuration
import com.aegis.chat.data.PollMath
import com.aegis.chat.data.PollOption
import com.aegis.chat.data.RoomPoll

// ---------------------------------------------------------------------------
// 0.1.x 群投票（对标 QQ 群投票）
//
// 两个部分：
//   1. [PollCreateScreen]：聊天页「+」→「投票」进来的发布页；
//   2. [PollCard]：消息流里那张投票卡片（票数、百分比进度条、已投标记、截止时间、
//      管理员「结束投票」）。宿主把它放在这条消息的气泡位置即可。
//
// 数据模型全是 data 层（`data/RoomExtrasModels.kt`），这一层只做渲染与本地交互状态。
// ---------------------------------------------------------------------------

private fun pollDurationLabel(duration: PollDuration): String = when (duration) {
    PollDuration.OneHour -> GroupExtrasStrings.pollDuration1h
    PollDuration.OneDay -> GroupExtrasStrings.pollDuration1d
    PollDuration.SevenDays -> GroupExtrasStrings.pollDuration7d
    PollDuration.Unlimited -> GroupExtrasStrings.pollDurationNone
}

private fun pollDraftErrorText(error: PollDraftError): String = when (error) {
    PollDraftError.QuestionEmpty -> GroupExtrasStrings.pollErrQuestionEmpty
    PollDraftError.QuestionTooLong -> GroupExtrasStrings.pollErrQuestionTooLong
    PollDraftError.TooFewOptions -> GroupExtrasStrings.pollErrTooFewOptions
    PollDraftError.TooManyOptions -> GroupExtrasStrings.pollErrTooManyOptions
    PollDraftError.OptionTooLong -> GroupExtrasStrings.pollErrOptionTooLong
    PollDraftError.DuplicateOptions -> GroupExtrasStrings.pollErrDuplicateOptions
}

private fun pollDeadlineText(poll: RoomPoll, nowMillis: Long, ended: Boolean): String {
    if (ended) return GroupExtrasStrings.pollEnded
    val remaining = PollMath.remainingMillis(poll, nowMillis) ?: return GroupExtrasStrings.pollNoDeadline
    return GroupExtrasStrings.pollRemaining(remaining)
}

// ---------------------------------------------------------------------------
// 发布页
// ---------------------------------------------------------------------------

/**
 * 发起群投票：问题 + 2–10 个选项 + 单选/多选 + 匿名 + 有效期。
 *
 * @param onPublish 发布回调：`durationHours = null` 表示不限时（服务端不下发该字段）。
 * @param busy 宿主正在 `POST /rooms/:id/polls`。
 * @param error 宿主回来的错误文案（400/403 等）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PollCreateScreen(
    roomName: String,
    onBack: () -> Unit,
    onPublish: (
        question: String,
        options: List<String>,
        multiple: Boolean,
        anonymous: Boolean,
        durationHours: Int?,
    ) -> Unit,
    modifier: Modifier = Modifier,
    busy: Boolean = false,
    error: String? = null,
    initialDraft: PollDraft = PollDraft(),
) {
    var draft by remember { mutableStateOf(initialDraft) }
    val validation = PollDraftRules.validate(draft.question, draft.options)
    val touched = draft.question.isNotBlank() || draft.options.any { it.isNotBlank() }

    Scaffold(
        modifier = modifier,
        topBar = {
            AppTopBar(
                title = GroupExtrasStrings.pollCreateTitle,
                subtitle = roomName.ifBlank { null },
                onBack = onBack,
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "poll-question") {
                OutlinedTextField(
                    value = draft.question,
                    onValueChange = { next ->
                        if (next.length <= PollDraftRules.MAX_QUESTION_LENGTH) {
                            draft = draft.copy(question = next)
                        }
                    },
                    label = { Text(GroupExtrasStrings.pollQuestionLabel) },
                    placeholder = { Text(GroupExtrasStrings.pollQuestionPlaceholder) },
                    minLines = 2,
                    maxLines = 4,
                    enabled = !busy,
                    supportingText = {
                        Text("${draft.question.length}/${PollDraftRules.MAX_QUESTION_LENGTH}")
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            item(key = "poll-options-label") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = GroupExtrasStrings.pollOptionsLabel,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = GroupExtrasStrings.pollOptionsHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            itemsIndexed(draft.options, key = { index, _ -> "poll-option-$index" }) { index, value ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    OutlinedTextField(
                        value = value,
                        onValueChange = { next ->
                            draft = draft.copy(
                                options = draft.options.toMutableList().also { it[index] = next },
                            )
                        },
                        placeholder = { Text(GroupExtrasStrings.pollOptionPlaceholder(index + 1)) },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = {
                            draft = draft.copy(
                                options = draft.options.filterIndexed { i, _ -> i != index },
                            )
                        },
                        enabled = !busy && PollDraftRules.canRemoveOption(draft.options),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = GroupExtrasStrings.pollRemoveOption,
                        )
                    }
                }
            }

            item(key = "poll-add-option") {
                TextButton(
                    onClick = { draft = draft.copy(options = draft.options + "") },
                    enabled = !busy && PollDraftRules.canAddOption(draft.options),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(GroupExtrasStrings.pollAddOption)
                }
            }

            item(key = "poll-switches") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    PollSwitchRow(
                        title = GroupExtrasStrings.pollMultiple,
                        subtitle = GroupExtrasStrings.pollMultipleSub,
                        checked = draft.multiple,
                        enabled = !busy,
                        onCheckedChange = { draft = draft.copy(multiple = it) },
                    )
                    PollSwitchRow(
                        title = GroupExtrasStrings.pollAnonymous,
                        subtitle = GroupExtrasStrings.pollAnonymousSub,
                        checked = draft.anonymous,
                        enabled = !busy,
                        onCheckedChange = { draft = draft.copy(anonymous = it) },
                    )
                }
            }

            item(key = "poll-duration") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = GroupExtrasStrings.pollDuration,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    // 两行两个：窄屏（360dp）也不会把「不限时」挤出屏幕。
                    PollDuration.entries.chunked(2).forEach { rowOptions ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            rowOptions.forEach { option ->
                                FilterChip(
                                    selected = draft.duration == option,
                                    onClick = { draft = draft.copy(duration = option) },
                                    enabled = !busy,
                                    label = { Text(pollDurationLabel(option)) },
                                )
                            }
                        }
                    }
                }
            }

            val validationMessage = validation?.takeIf { touched }?.let { pollDraftErrorText(it) }
            if (validationMessage != null || error != null) {
                item(key = "poll-error") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (validationMessage != null) {
                            Text(
                                text = validationMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (error != null) {
                            Text(
                                text = error,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }

            item(key = "poll-publish") {
                Button(
                    onClick = {
                        onPublish(
                            draft.question.trim(),
                            draft.cleanedOptions,
                            draft.multiple,
                            draft.anonymous,
                            draft.duration.hours,
                        )
                    },
                    enabled = !busy && validation == null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    if (busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        if (busy) GroupExtrasStrings.pollPublishing else GroupExtrasStrings.pollPublish,
                    )
                }
            }
        }
    }
}

@Composable
private fun PollSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

// ---------------------------------------------------------------------------
// 消息流里的投票卡片
// ---------------------------------------------------------------------------

/**
 * 投票卡片：问题、单选/匿名标记、每项票数与百分比进度条、我的选择、截止时间。
 *
 * - 单选：点某一项直接投（等价 QQ「点一下就算投了」）；
 * - 多选：先勾选多项，再点「投票」；
 * - 已结束（管理员结束或到期）：整体置灰、不能再点，顶部挂「已结束」；
 * - [canClose] 为 true（creator/admin）且还没结束时，右下角有「结束投票」。
 */
@Composable
fun PollCard(
    poll: RoomPoll,
    nowMillis: Long,
    modifier: Modifier = Modifier,
    canVote: Boolean = true,
    canClose: Boolean = false,
    busy: Boolean = false,
    onVote: (Set<String>) -> Unit = {},
    onClose: () -> Unit = {},
) {
    val ended = PollMath.isEnded(poll, nowMillis)
    val interactive = !ended && canVote && !busy
    val total = PollMath.totalVotes(poll)
    var selected by remember(poll.id, poll.myOptionIds) { mutableStateOf(poll.myOptionIds) }
    var confirmClose by remember(poll.id) { mutableStateOf(false) }

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Poll,
                    contentDescription = null,
                    tint = if (ended) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.size(20.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = poll.question.ifBlank { GroupExtrasStrings.pollQuestionLabel },
                        style = MaterialTheme.typography.titleSmall,
                        color = if (ended) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TagPill(
                            if (poll.multiple) {
                                GroupExtrasStrings.pollChoiceMultiple
                            } else {
                                GroupExtrasStrings.pollChoiceSingle
                            },
                        )
                        if (poll.anonymous) TagPill(GroupExtrasStrings.pollAnonymousTag)
                        if (poll.hasVoted) TagPill(GroupExtrasStrings.pollVotedTag)
                        if (ended) TagPill(GroupExtrasStrings.pollEnded)
                    }
                }
            }

            poll.options.forEach { option ->
                PollOptionRow(
                    option = option,
                    total = total,
                    voterCount = poll.voterCount,
                    mine = poll.isMine(option.id) || option.id in selected,
                    enabled = interactive,
                    ended = ended,
                    onSelect = {
                        if (interactive) {
                            if (poll.multiple) {
                                selected = if (option.id in selected) {
                                    selected - option.id
                                } else {
                                    selected + option.id
                                }
                            } else {
                                selected = setOf(option.id)
                                onVote(setOf(option.id))
                            }
                        }
                    },
                )
            }

            if (interactive && poll.multiple && selected.isEmpty()) {
                Text(
                    text = GroupExtrasStrings.pollSelectHint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = if (poll.voterCount > 0) {
                            GroupExtrasStrings.pollVotes(total) + " · " +
                                GroupExtrasStrings.pollVoters(poll.voterCount)
                        } else {
                            GroupExtrasStrings.pollVotes(total)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = pollDeadlineText(poll, nowMillis, ended),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (ended) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                    )
                    if (poll.creatorName.isNotBlank()) {
                        Text(
                            text = GroupExtrasStrings.pollCreator(poll.creatorName),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (!ended && poll.multiple && canVote) {
                    Button(
                        onClick = { if (selected.isNotEmpty()) onVote(selected) },
                        enabled = !busy && selected.isNotEmpty(),
                    ) {
                        Text(
                            when {
                                selected.isEmpty() -> GroupExtrasStrings.pollVote
                                poll.hasVoted -> GroupExtrasStrings.pollVoteAgain
                                else -> GroupExtrasStrings.pollVoteSelected(selected.size)
                            },
                        )
                    }
                }
                if (canClose && !poll.closed) {
                    TextButton(onClick = { confirmClose = true }, enabled = !busy) {
                        Text(GroupExtrasStrings.pollCloseAction)
                    }
                }
            }
        }
    }

    if (confirmClose) {
        AlertDialog(
            onDismissRequest = { confirmClose = false },
            title = { Text(GroupExtrasStrings.pollCloseTitle) },
            text = { Text(GroupExtrasStrings.pollCloseBody) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClose = false
                        onClose()
                    },
                ) { Text(GroupExtrasStrings.pollCloseAction, color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClose = false }) {
                    Text(GroupExtrasStrings.commonCancel)
                }
            },
        )
    }
}

@Composable
private fun PollOptionRow(
    option: PollOption,
    total: Int,
    voterCount: Int,
    mine: Boolean,
    enabled: Boolean,
    ended: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val percent = PollMath.percent(option.votes, voterCount)
    val barColor = when {
        ended -> MaterialTheme.colorScheme.outline
        mine -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(enabled = enabled, onClick = onSelect)
            .padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = option.text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (ended) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (mine) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = GroupExtrasStrings.pollPercent(percent),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = GroupExtrasStrings.pollVotes(option.votes),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LinearProgressIndicator(
            progress = { percent / 100f },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape),
            color = barColor,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        )
    }
}
