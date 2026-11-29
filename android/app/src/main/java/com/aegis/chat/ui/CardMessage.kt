// ── 0.1.13 名片消息（`kind = "card"`）的气泡 ────────────────────────────────
//
// 用户的问题：点「名片」发出去之后，对方看到的是**一行普通文字**（昵称 + ID），
// 既不像一张名片，也点不进资料页。原因是旧实现把名片当成文本塞进输入框（见
// AttachPanel.kt 里的旧注释），消息模型里根本没有"名片"这种类型。
//
// 现在的分层：
//   * 服务端：`kind = "card"` + `cardUserId`（真实用户 id），随消息下发 `cardUser`
//     （昵称 / 数字 ID / 头像的公开快照）；
//   * 客户端：`Message.cardUserId` / `Message.cardUser`（`data/` 模型、`ChatCache`
//     的 v6 两列、`OutboxEntry` 的待发队列都带着它们）；
//   * 这一层只负责**画**：头像 + 昵称 + `ID n` + 「打招呼 / 加好友」，点卡片进资料页。
//
// 老消息兼容：`kind != "card"`、`cardUser == null`（目标注销了）、或干脆是历史
// 上那种"只有文本的名片"，[CardMessageBubble] 一律退回普通文本渲染 —— 不崩、
// 不画空卡片、也不吞掉正文。
// ────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.ui

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aegis.chat.data.Message
import com.aegis.chat.i18n.LocalStrings
import com.aegis.chat.net.CardUserDto
import com.aegis.chat.net.cleanDisplayText
import kotlinx.coroutines.launch

/** 名片卡上那个人的最小信息（渲染 + 按钮都用它）。 */
data class CardTarget(
    /** 服务端用户 id（精确、唯一；昵称可以重复，所以发送时只认这个）。 */
    val userId: String,
    val nickname: String,
    /** 顺序数字 ID（`ID n`）；旧服务器 / 旧数据为 null，那一行就不显示。 */
    val uid: Long? = null,
    val avatarId: String? = null,
    val avatarUrl: String? = null,
)

/**
 * [Message] → 名片卡要画的东西；**不是名片就 null**。
 *
 * null 的三种情况（都是"按文本渲染"，不是错误）：
 * 1. `kind != "card"`：普通消息 / 图片 / 语音；
 * 2. `cardUser == null`：名片上的人已经注销或被删了（服务端只回 `cardUserId`）；
 * 3. 历史消息：只有文本，连 `kind` 都没有。
 */
fun Message.cardTarget(): CardTarget? {
    if (kind != "card") return null
    val user = cardUser ?: return null
    val id = cleanDisplayText(user.id) ?: cleanDisplayText(cardUserId)
    val nickname = cleanDisplayText(user.nickname)
    if (id == null || nickname == null) return null
    return CardTarget(
        userId = id,
        nickname = nickname,
        uid = user.uid,
        avatarId = cleanDisplayText(user.avatarId),
        avatarUrl = cleanDisplayText(user.avatarUrl),
    )
}

/** 服务端 `cardUser` → [CardTarget]（发送前预览、待发气泡用同一份形状）。 */
fun CardUserDto.toCardTarget(fallbackUserId: String? = null): CardTarget? {
    val id = cleanDisplayText(id) ?: cleanDisplayText(fallbackUserId)
    val name = cleanDisplayText(nickname)
    if (id == null || name == null) return null
    return CardTarget(
        userId = id,
        nickname = name,
        uid = uid,
        avatarId = cleanDisplayText(avatarId),
        avatarUrl = cleanDisplayText(avatarUrl),
    )
}

/**
 * 这张名片上的人**是不是已经是好友**。
 *
 * 为什么要问这一句：「加好友」对已经是好友的人毫无意义（服务端会回 409 /
 * `ALREADY_FRIENDS`），而「打招呼」对陌生人也没意义（私聊要先是好友）。
 * 两个按钮二选一，靠的就是这个状态。
 *
 * 数据来自 `UserDirectory.friends()`（`GET /friends`），本进程内缓存 60 秒：
 * 一屏里可能有好几张名片，不该每张都发一次请求。失败 → null（按钮退回「加好友」，
 * 点了也不会炸：服务端会再说一遍"已经是好友了"）。
 */
object CardFriendState {
    private const val TTL_MS = 60_000L
    private val friends = mutableStateMapOf<String, Boolean>()
    private var loadedAt = 0L

    /** 已知且未过期 → true/false；没查过/过期 → null（界面先按「加好友」画）。 */
    fun peek(userId: String): Boolean? {
        if (loadedAt == 0L) return null
        if (System.currentTimeMillis() - loadedAt > TTL_MS) return null
        return friends[userId] ?: false
    }

    /** 拉一次好友列表（节流）；返回问的那个人是不是好友。 */
    suspend fun isFriend(context: android.content.Context, userId: String): Boolean? {
        val now = System.currentTimeMillis()
        if (loadedAt == 0L || now - loadedAt > TTL_MS) {
            val loaded = UserDirectory.friends(context)
            if (loaded.isEmpty()) return null
            friends.clear()
            loaded.forEach { hit -> if (hit.id.isNotBlank()) friends[hit.id] = true }
            loadedAt = now
        }
        return friends[userId] ?: false
    }

    /** 加好友成功（或本来就是好友）之后立刻更新缓存，不用等下一次 `/friends`。 */
    fun markFriend(userId: String) {
        if (userId.isNotBlank()) friends[userId] = true
    }
}

/**
 * 名片卡：头像 + 昵称 + `ID n` + 一个按钮（「打招呼」或「加好友」）。
 *
 * 卡片自己是「白卡」样式（`surfaceContainerLowest` + 1dp 描边感），所以放在
 * **自己的气泡**和**对方的气泡**里都读得清——对方的 primaryContainer 和自己的
 * surfaceContainerHigh 背景都不会把字吃掉。
 *
 * @param onOpenProfile 点卡片（或头像）→ 宿主打开资料页。**这是名片的核心动作**，
 *   宿主不接线就只显示信息、点不动（不会崩）。
 * @param onGreet 已是好友时按钮的动作（打开私聊）。null = 这个宿主还不能开私聊，
 *   按钮统一走「加好友」（已加过的好友点了会提示"已经是好友"），绝不摆死按钮。
 */
@Composable
fun CardMessageCard(
    target: CardTarget,
    modifier: Modifier = Modifier,
    mine: Boolean = false,
    isSelf: Boolean = false,
    onOpenProfile: (() -> Unit)? = null,
    onGreet: (() -> Unit)? = null,
    load: ImageLoader? = null,
) {
    val s = LocalStrings.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 好友状态：先读缓存（同步，不会闪），再后台刷新一次。
    var friend by remember(target.userId) { mutableStateOf(CardFriendState.peek(target.userId)) }
    LaunchedEffect(target.userId) {
        if (!isSelf) friend = CardFriendState.isFriend(context, target.userId) ?: friend
    }
    // 「加好友」请求进行中 / 已经发过：按钮变成不可点的"已发送"。
    var sending by remember(target.userId) { mutableStateOf(false) }
    var sent by remember(target.userId) { mutableStateOf(false) }

    val effectiveLoad: ImageLoader = load ?: { key -> UserDirectory.loadAvatar(context, key) }
    val shape = RoundedCornerShape(18.dp)
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        // 自己的名片稍微"轻"一点：靠一圈描边和气泡分开，不抢对方名片的层次。
        tonalElevation = if (mine) 0.dp else 1.dp,
        shadowElevation = 1.dp,
        border = if (mine) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
        modifier = modifier
            .width(248.dp)
            .clip(shape)
            .then(if (onOpenProfile != null) Modifier.clickable { onOpenProfile() } else Modifier),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // 头像：服务端头像优先，没有就是首字母（和通讯录/成员列表同一套缓存）。
                UserAvatar(
                    path = null,
                    text = target.nickname.take(1).ifBlank { "?" },
                    color = MaterialTheme.colorScheme.primary,
                    size = 44.dp,
                    corner = 14.dp,
                    avatarId = target.avatarId,
                    avatarUrl = target.avatarUrl,
                    load = if (target.avatarId != null || target.avatarUrl != null) effectiveLoad else null,
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = target.nickname,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    // 数字 ID 是"精确定位这个人"的那一行；旧服务器没有 uid 就不显示。
                    target.uid?.let { uid ->
                        Text(
                            text = "ID $uid",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
                // 名片上那个小图标，让人一眼看出这是"个人名片"而不是普通文本。
                Icon(
                    imageVector = Icons.Filled.PersonAdd,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
            // 自己的名片：没有「加自己」这种动作，只显示信息（也不多说一句废话）。
            if (isSelf) return@Column
            Spacer(Modifier.height(8.dp))
            // 是好友 → 「打招呼」（开私聊；宿主没给 onGreet 时退一步开资料页）；
            // 不是好友 → 「加好友」（这一条自己就能做完，不依赖宿主）。
            val greetReady = friend == true && (onGreet != null || onOpenProfile != null)
            // 好友但宿主一个动作都没接：宁可不显示按钮，也不摆一个点了没反应的。
            if (friend == true && !greetReady) return@Column
            val buttonEnabled = greetReady || (!sending && !sent)
            FilledTonalButton(
                onClick = {
                    if (greetReady) {
                        onGreet?.invoke() ?: onOpenProfile?.invoke()
                    } else {
                        sending = true
                        scope.launch {
                            val error = UserDirectory.addFriend(
                                context = context,
                                hit = UserHit(
                                    id = target.userId,
                                    nickname = target.nickname,
                                    uid = target.uid,
                                    avatarId = target.avatarId,
                                    avatarUrl = target.avatarUrl,
                                ),
                            )
                            sending = false
                            if (error == null) {
                                sent = true
                                CardFriendState.markFriend(target.userId)
                                Toast.makeText(context, s.cardFriendRequestSent, Toast.LENGTH_SHORT)
                                    .show()
                            } else {
                                Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                },
                enabled = buttonEnabled,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp),
            ) {
                Text(
                    text = when {
                        sent -> s.cardFriendRequestSent
                        friend == true -> s.cardGreet
                        else -> s.cardAddFriend
                    },
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

/**
 * 聊天里的名片气泡：是名片就画卡，不是（或目标已经没了）就退回文本。
 *
 * 接线签名（宿主只需要这三个回调）：
 * ```
 * CardMessageBubble(
 *     message = message,
 *     mine = message.mine,
 *     onOpenProfile = { userId -> openProfile(userId) },   // 点卡片进资料页
 *     onGreet = { userId -> openChat(userId) },            // 「打招呼」= 开私聊
 *     load = imageLoader,
 * )
 * ```
 * 三个都给 null 也**不会崩**：卡片照常显示（信息本身有用），只是点不动。
 *
 * @param fallback 不是名片时画什么。默认就是普通正文（`Text(message.text)`）；
 *   宿主已经有自己的文字气泡时，把那条路径传进来即可，不会出现双份气泡。
 */
@Composable
fun CardMessageBubble(
    message: Message,
    mine: Boolean,
    modifier: Modifier = Modifier,
    isSelf: Boolean = false,
    onOpenProfile: ((userId: String) -> Unit)? = null,
    onGreet: ((userId: String) -> Unit)? = null,
    load: ImageLoader? = null,
    fallback: (@Composable () -> Unit)? = null,
) {
    val s = LocalStrings.current
    val target = message.cardTarget()
    if (target == null) {
        // 老消息 / 目标已注销：正文照旧。`kind == "card"` 但解析不出人时多给一行
        // 说明，免得用户以为"名片坏了"；纯文本消息就一个字都不多。
        if (message.kind == "card" && message.text.isNotBlank()) {
            Column(modifier) {
                if (fallback != null) {
                    fallback()
                } else {
                    Text(message.text, style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    text = s.cardTargetGone,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        } else if (fallback != null) {
            fallback()
        } else if (message.kind == "card") {
            // 名片但解析不出人、正文也为空（旧消息 / 早期版本发出去的）：
            // 一定要画点东西——否则这条气泡在列表里是**完全不可见**的，
            // 用户看到的就是"消息凭空消失"。
            Column(modifier) {
                Text(
                    text = "名片",
                    style = MaterialTheme.typography.bodyMedium,
                )
                val cardUserId = message.cardUserId
                if (!cardUserId.isNullOrBlank()) {
                    Text(
                        text = cardUserId,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            Text(
                text = message.text,
                style = MaterialTheme.typography.bodyMedium,
                modifier = modifier,
            )
        }
        return
    }
    CardMessageCard(
        target = target,
        modifier = modifier,
        mine = mine,
        // 自己的名片：由宿主判断（它才知道"我"是谁）；判断不出来也不影响展示。
        isSelf = isSelf,
        onOpenProfile = onOpenProfile?.let { open -> openTarget(target.userId, open) },
        onGreet = onGreet?.let { greet -> openTarget(target.userId, greet) },
        load = load,
    )
}

/** `(userId: String) -> Unit` 收窄成卡片要的无参闭包（避免每帧造新 lambda 的歧义）。 */
private fun openTarget(userId: String, action: (String) -> Unit): () -> Unit =
    { action(userId) }

/** 待发（outbox）气泡用的入口：还没拿到服务端 `cardUser`，先用本地快照画。 */
@Composable
fun PendingCardMessageCard(
    cardUser: CardUserDto?,
    cardUserId: String?,
    modifier: Modifier = Modifier,
    isSelf: Boolean = false,
    onOpenProfile: ((userId: String) -> Unit)? = null,
    onGreet: ((userId: String) -> Unit)? = null,
    load: ImageLoader? = null,
) {
    val target = cardUser?.toCardTarget(cardUserId) ?: return
    CardMessageCard(
        target = target,
        modifier = modifier,
        mine = true,
        isSelf = isSelf,
        onOpenProfile = onOpenProfile?.let { open -> openTarget(target.userId, open) },
        onGreet = onGreet?.let { greet -> openTarget(target.userId, greet) },
        load = load,
    )
}
