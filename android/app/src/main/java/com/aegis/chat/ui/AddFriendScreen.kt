package com.aegis.chat.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aegis.chat.i18n.LocalStrings
import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.net.UserProfileDto
import kotlinx.coroutines.launch

/**
 * 打开「添加好友」页前塞一个待查目标（昵称或数字 ID）。
 *
 * 为什么不用参数：这个页面的调用点在 `MainActivity` 的 `Screen.AddFriend` 分支里，
 * 而触发方（扫到陌生人二维码的 `openScannedAccount`）拿不到那次调用的参数列表。
 * 一个「投递一次、读走即清」的草稿位比给 `Screen` 加 payload 参数改动小得多，
 * 也不会把上一个目标残留到下次打开。
 *
 * 只在主线程读写（Compose 点击/导航回调），不需要额外同步。
 */
object AddFriendDraft {
    private var pending: String? = null

    /** 投递一个待查目标（空白 = 清空，不投递）。 */
    fun put(query: String) {
        pending = query.trim().takeIf { it.isNotBlank() }
    }

    /** 取走并清空；没有待查目标时返回空串。 */
    fun take(): String {
        val value = pending ?: return ""
        pending = null
        return value
    }
}

/**
 * 添加好友页：**昵称或数字 ID** 都能找人。
 *
 * 昵称**不唯一**，所以这里不再把"按昵称查到一个人"当成命中：
 *
 * - 纯数字（1..18 位）→ `GET /users/by-uid/:uid`，**精确**，结果只有一个人；
 * - 其他输入 → 候选**列表**（服务器 `GET /users/:nickname` 的命中 + 通讯录里昵称
 *   包含关键词的好友），用户自己点一个；列表为空才说「没找到」。
 *
 * 发送验证时优先用选中那条的**数字 ID**（`POST /friend-requests {uid}`）——
 * 昵称可以重复，ID 才是唯一标识；只有旧服务器没有 uid 时才退回昵称。
 *
 * 结果来自三处，按顺序取：宿主给的 [search]，其次宿主给的 [lookup]（单条精确），
 * 最后是本页自己的 [UserDirectory.search]。扫码进来时用 [initialQuery]（或
 * [AddFriendDraft]）预填目标并自动查一次。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddFriendScreen(
    onBack: () -> Unit,
    nickname: String = "",
    serverName: String = "",
    personalLink: String = "",
    busy: Boolean = false,
    error: String? = null,
    notice: String? = null,
    onSendFriendRequest: ((nickname: String, message: String) -> Unit)? = null,
    onStartDirectMessage: (String) -> Unit = {},
    // Kept for source compatibility; this page has no scan entry (single scan per
    // screen rule: 通讯录右上角 already owns it).
    onScan: () -> Unit = {},
    /**
     * 按「昵称或数字 ID」**精确**找人（老接口，单条）。命中返回资料，没命中返回
     * null（不是错误），网络/鉴权错误照常抛出。null 表示宿主没提供。
     */
    lookup: (suspend (String) -> UserProfileDto?)? = null,
    /**
     * 按「昵称或数字 ID」找人，返回**候选列表**（新接口）。给了它就用它，
     * 不再走 [lookup]。宿主没有时本页自己用 [UserDirectory.search]（同一套接口）。
     */
    search: (suspend (String) -> List<UserHit>)? = null,
    /**
     * 按选中的账号发验证（宿主可在这里改用 uid 发）。null 时本页直接用
     * [UserDirectory.addFriend]（有 uid 就发 uid）。
     */
    onSendFriendRequestTo: ((UserHit, String) -> Unit)? = null,
    /** 预填的目标（扫码进来时就是对方的昵称或数字 ID）。 */
    initialQuery: String = "",
    /** 宿主提供的图片加载器（确认卡/候选列表里的头像）；null 时只显示首字母。 */
    loadImage: ImageLoader? = null,
) {
    val s = LocalStrings.current
    // 预填：显式参数优先，其次是一次性草稿位（扫到陌生人 → 添加好友）。
    val seeded = remember(initialQuery) { initialQuery.ifBlank { AddFriendDraft.take() } }
    var query by remember(seeded) { mutableStateOf(seeded) }
    var message by remember { mutableStateOf("") }
    /** 候选列表（0 = 没查到；1 = 精确命中或只有一个同名人；>1 = 让用户选）。 */
    var candidates by remember { mutableStateOf<List<UserHit>>(emptyList()) }
    /** 用户选中（或自动选中）的那一个；null = 还没选。 */
    var selected by remember { mutableStateOf<UserHit?>(null) }
    var lookupDone by remember { mutableStateOf(false) }
    var lookupBusy by remember { mutableStateOf(false) }
    var lookupError by remember { mutableStateOf<String?>(null) }
    // 本页自己发验证时的状态（宿主没接 onSendFriendRequest 时用）。
    var sendBusy by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }
    var localNotice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    val trimmedQuery = query.trim()
    // 纯数字 = 按注册 ID 找；其他 = 按昵称搜（可能有多条结果）。
    val numericQuery = UserDirectory.isNumericQuery(trimmedQuery)
    // 确认过就用服务器回的昵称发申请（大小写/空格以服务器为准）。
    val targetNickname = selected?.nickname?.takeIf { it.isNotBlank() } ?: trimmedQuery
    val foundDeleted = selected?.deleted == true
    val anyBusy = busy || sendBusy || lookupBusy
    val canSend = !anyBusy && targetNickname.isNotBlank() && !foundDeleted

    fun applyHits(hits: List<UserHit>) {
        val cleaned = hits.filter { it.id.isNotBlank() || it.nickname.isNotBlank() }
        candidates = cleaned
        // 只有一条结果就直接替用户选中；多条时**不猜**，等用户点。
        selected = cleaned.singleOrNull()
        lookupError = if (cleaned.isEmpty()) {
            if (numericQuery) s.friendLookupNotFoundId else s.friendLookupNotFoundNickname
        } else {
            null
        }
    }

    fun runSearch(typed: String = trimmedQuery) {
        val target = typed.trim()
        if (target.isEmpty() || lookupBusy) return
        val targetIsNumeric = UserDirectory.isNumericQuery(target)
        lookupBusy = true
        lookupDone = false
        lookupError = null
        candidates = emptyList()
        selected = null
        localError = null
        localNotice = null
        scope.launch {
            try {
                val hits = when {
                    search != null -> search.invoke(target)
                    targetIsNumeric && lookup != null -> {
                        val dto = lookup.invoke(target)
                        if (dto == null) emptyList() else listOf(dto.toHit())
                    }
                    else -> {
                        // 昵称不唯一：**一律给候选列表**（服务器精确命中 + 通讯录里
                        // 同名的好友）。宿主的老 lookup 只用于纯数字的精确路径
                        // （上面那一支），避免同一次查询发两遍请求。
                        UserDirectory.search(context, target, s)
                    }
                }
                if (target == query.trim()) {
                    applyHits(hits)
                    lookupDone = true
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                lookupError = e.message ?: s.friendLookupFailed
            } finally {
                lookupBusy = false
            }
        }
    }

    fun send(target: UserHit) {
        when {
            onSendFriendRequestTo != null -> onSendFriendRequestTo(target, message.trim())
            onSendFriendRequest != null -> onSendFriendRequest(target.nickname, message.trim())
            else -> {
                // 宿主没接线：本页直接发（有 uid 就按 uid，昵称不当唯一键）。
                if (sendBusy) return
                sendBusy = true
                localError = null
                localNotice = null
                scope.launch {
                    val failure = UserDirectory.addFriend(context, target, message.trim(), s)
                    sendBusy = false
                    if (failure == null) {
                        localNotice = s.friendRequestSent(target.nickname)
                    } else {
                        localError = failure
                    }
                }
            }
        }
    }

    // 扫码进来（带了预填目标）就先把人查出来：确认卡/候选列表一打开就在。
    LaunchedEffect(seeded) {
        if (seeded.isNotBlank() && selected == null) runSearch(seeded)
    }

    Scaffold(
        topBar = { AppTopBar(s.scrAddFriend, s.friendAddFriendSub, onBack = onBack) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        s.friendAddByIdTitle,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        s.friendAddByIdHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = query,
                        onValueChange = {
                            query = it
                            // 输入变了，上一次的候选/确认卡/提示全部作废。
                            candidates = emptyList()
                            selected = null
                            lookupError = null
                            localError = null
                            localNotice = null
                        },
                        label = { Text(s.friendFieldNicknameOrId) },
                        placeholder = { Text(s.friendFieldNicknameOrIdHint) },
                        singleLine = true,
                        enabled = !busy,
                        isError = error != null || lookupError != null,
                        supportingText = {
                            Text(
                                if (numericQuery) {
                                    s.friendNumericByUid
                                } else {
                                    s.friendNicknameFuzzy
                                },
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = { runSearch() },
                            enabled = !anyBusy && trimmedQuery.isNotEmpty(),
                            modifier = Modifier.height(44.dp),
                        ) {
                                if (lookupBusy) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(s.friendLookingUp)
                                } else {
                                    Icon(
                                        Icons.Filled.Search,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                Text(if (numericQuery) s.friendLookupById else s.friendLookupByNickname)
                            }
                        }
                    }
                    val lookupErrorText = lookupError
                    if (lookupErrorText != null) {
                        Text(
                            text = lookupErrorText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }

            // 昵称不唯一：非数字查询永远先给**候选列表**（可能 0/1/多条），
            // 多条时用户自己点一个；只有一条时才自动选中、直接给确认卡。
            if (candidates.size > 1) {
                Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            s.friendMultipleMatches(candidates.size),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            s.friendMultipleMatchesHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        candidates.forEach { candidate ->
                            UserHitCard(
                                hit = candidate,
                                addEnabled = candidate.id != selected?.id,
                                load = loadImage,
                                addLabel = if (candidate.id == selected?.id) s.commonSelected else s.friendPickThis,
                                onAdd = {
                                    selected = candidate
                                    lookupError = null
                                    localError = null
                                    localNotice = null
                                },
                            )
                        }
                    }
                }
            }

            // 选中（或唯一命中）之后的确认卡：头像 + 昵称 + ID。ID 只在这里和「我的」页出现。
            selected?.let { hit ->
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            // 头像是真的：候选里带了 avatarId / avatarUrl（见 UserHitCard）。
                            UserAvatar(
                                path = null,
                                text = (hit.nickname.ifBlank { "?" }).take(1),
                                color = MaterialTheme.colorScheme.primary,
                                size = 48.dp,
                                corner = 16.dp,
                                avatarId = hit.avatarId,
                                avatarUrl = hit.avatarUrl,
                                load = loadImage,
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    hit.nickname.ifBlank { s.friendUnnamedAccount },
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                val hitUid = hit.uid
                                if (hitUid != null) {
                                    // 唯一标识就是这一行：昵称可能重复，ID 不会。
                                    Text(
                                        "ID $hitUid",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                } else if (hit.id.isNotBlank()) {
                                    // 旧服务器没有数字 ID：这里不显示占位，就一行说明。
                                    Text(
                                        s.friendNoNumericId,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    val text = hit.uid?.toString() ?: hit.nickname
                                    clipboard.setText(AnnotatedString(text))
                                    Toast.makeText(
                                        context,
                                        if (hit.uid != null) s.profileIdCopied else s.friendNicknameCopied,
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                },
                            ) {
                                Icon(
                                    Icons.Filled.ContentCopy,
                                    contentDescription = s.commonCopy,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        if (hitDeletedText(hit, s) != null) {
                            Text(
                                text = hitDeletedText(hit, s).orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }

            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = message,
                        onValueChange = { if (it.length <= 80) message = it },
                        label = { Text(s.friendVerifyMessage) },
                        placeholder = { Text(s.friendVerifyMessageHint) },
                        singleLine = true,
                        enabled = !busy,
                        supportingText = { Text("${message.length}/80") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val shownError = error ?: localError
                    if (shownError != null) {
                        Text(
                            text = shownError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    val shownNotice = notice ?: localNotice
                    if (shownNotice != null && shownError == null) {
                        Text(
                            text = shownNotice,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Button(
                        onClick = {
                            // 选中了就用选中那人；只有精确 ID/昵称命中但没列表时用输入内容。
                            val target = selected
                            if (target != null) {
                                send(target)
                            } else if (onSendFriendRequest != null) {
                                onSendFriendRequest.invoke(targetNickname, message.trim())
                            } else {
                                // Transitional fallback for hosts not wired yet.
                                onStartDirectMessage(targetNickname)
                            }
                        },
                        enabled = canSend,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                    ) {
                        if (anyBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            Spacer(Modifier.size(8.dp))
                            Text(s.friendSendingVerify)
                        } else {
                            Icon(Icons.Filled.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(8.dp))
                            Text(
                                if (selected != null) {
                                    s.friendSendVerifyTo(targetNickname)
                                } else {
                                    s.friendSendVerify
                                },
                            )
                        }
                    }
                }
            }

            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(s.friendMyQr, style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (personalLink.isNotBlank()) {
                            s.friendMyQrHint
                        } else {
                            s.friendMyQrEmpty
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    if (personalLink.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = Color.White,
                            modifier = Modifier.padding(4.dp),
                        ) {
                            QrImage(
                                content = personalLink,
                                size = 640,
                                contentDescription = s.friendMyFriendQr,
                                modifier = Modifier.size(180.dp),
                            )
                        }
                        Text(
                            "${nickname.ifBlank { s.commonNotLoggedIn }} · ${serverName.ifBlank { s.serverQrCurrentServer }}",
                            style = MaterialTheme.typography.labelMedium,
                        )
                        OutlinedButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(personalLink))
                                Toast.makeText(context, s.friendMyLinkCopied, Toast.LENGTH_SHORT).show()
                            },
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(6.dp))
                            Text(s.friendCopyMyLink)
                        }
                    } else {
                        Icon(
                            Icons.Filled.PersonAdd,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 账户已注销时给一句说明，否则返回 null（确认卡里只在这一种情况下报警）。 */
private fun hitDeletedText(hit: UserHit, strings: Strings = stringsNow()): String? =
    if (hit.deleted) strings.friendDeletedCannotAdd else null
