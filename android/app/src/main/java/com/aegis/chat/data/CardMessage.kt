// ── 0.1.13 名片消息（`kind = "card"`）：数据层的胶水 ─────────────────────────
//
// 名片要穿过四层，每一层都有一个"最小连接点"：
//
//   UI 选择层（ui/AttachPanel.kt）
//        │  选中一个人 → 一个真实的 userId
//        ▼
//   发送队列（data/OutboxStore.kt，[OutboxEntry.cardUserId] / [OutboxEntry.cardUser]）
//        │  断网/杀进程也不丢；重试用同一个 clientMsgId（服务端幂等）
//        ▼
//   HTTP（net/ApiClient.kt 的 `sendCardMessage`：kind=card + cardUserId）
//        │
//        ▼
//   消息模型（[MessageDto] / [CachedMessage] / [Message] 的 cardUserId + cardUser）
//        │
//        ▼
//   气泡（ui/CardMessage.kt：头像 + 昵称 + ID n + 打招呼/加好友）
//
// 这个文件只放**连接处**的三件小事，好让宿主那边的接线短到可以写进 NOTES：
//   1. [cardOutboxEntry] —— 从"选中的人"造一条待发名片（含本地资料快照）；
//   2. [ApiClient.sendCardEntry] —— 把待发名片真正发出去（一行）；
//   3. [MessageDto.cardInto] / [CachedMessage.cardInto] / [Message.cardInto] ——
//      三个模型互转时把名片字段带过去（`copy(...)` 一行一个）。
//
// 为什么不在 [com.aegis.chat.net.MessagesApi.sendMessage] 上加参数：那个签名在
// `shared/.../MessagesApi.kt`，是跨端（desktop 也用）的接口；名片只是多一个 body
// 字段，单独一个方法不用惊动别的实现。
// ────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.data

import com.aegis.chat.net.ApiClient
import com.aegis.chat.net.CardUserDto
import com.aegis.chat.net.MessageDto
import com.aegis.chat.net.cleanDisplayText

/**
 * 名片消息的正文：`昵称` 换行 `ID n`。
 *
 * 为什么名片还要有文本：老客户端不认识 `kind = "card"`，读到的就是这行字——
 * 它必须是**人能看懂**的名片（昵称 + 数字 ID），而不是 `{"cardUserId":...}` 这种
 * 机器串。同时它也是目标注销之后的降级显示内容。
 *
 * [uid] 为 null（旧服务器没有顺序数字 ID）时只写昵称，不会出现 `ID null`。
 */
fun cardMessageText(nickname: String, uid: Long?): String {
    val name = cleanDisplayText(nickname) ?: ""
    return if (uid != null && uid > 0L) "$name\nID $uid" else name
}

/**
 * 造一条**待发名片**（进 [OutboxStore] 的那条）。
 *
 * [cardUser] 是本地快照：待发气泡要立刻画得出头像/昵称，不能等服务器把 `cardUser`
 * 回过来（离线时可能等十分钟）。真正发出去的只有 [cardUserId]——资料由服务端解析，
 * 客户端不能借名片伪造别人的昵称。
 *
 * @param targetUserId 服务端用户 id（**必须是 id**：昵称可以重复）
 * @param replyToId 名片也能当回复发（与普通消息同一条路径）
 */
fun cardOutboxEntry(
    clientMsgId: String,
    roomId: String,
    targetUserId: String,
    nickname: String,
    uid: Long? = null,
    avatarId: String? = null,
    avatarUrl: String? = null,
    replyToId: String? = null,
    replyToSender: String? = null,
    replyToText: String? = null,
): OutboxEntry {
    val id = targetUserId.trim()
    val name = cleanDisplayText(nickname) ?: ""
    return OutboxEntry(
        clientMsgId = clientMsgId,
        roomId = roomId,
        kind = "card",
        text = cardMessageText(name, uid),
        cardUserId = id,
        cardUser = CardUserDto(
            id = id,
            nickname = name,
            uid = uid,
            avatarId = cleanDisplayText(avatarId),
            avatarUrl = cleanDisplayText(avatarUrl),
        ),
        replyToId = replyToId,
        replyToSender = replyToSender,
        replyToText = replyToText,
        createdAt = System.currentTimeMillis(),
    )
}

/**
 * 把一条排队中的名片发出去（`ChatSession.deliverOnce` 里一行调它）。
 *
 * 名片没有附件、没有密文：私密聊天（e2ee）里发名片本来就会被服务端拒（正文必须是
 * 空、内容全在 `enc` 里），所以调用方在加密房间里应当直接拒绝发送名片，而不是走到
 * 这里——见 `/tmp/NOTES-fix-card.md` 的接线说明。
 */
suspend fun ApiClient.sendCardEntry(entry: OutboxEntry): MessageDto {
    val cardUserId = entry.cardUserId
        ?: error("sendCardEntry: 这条队列消息不是名片（cardUserId 为空）")
    return sendCardMessage(
        roomId = entry.roomId,
        cardUserId = cardUserId,
        text = entry.text,
        clientMsgId = entry.clientMsgId,
        replyToId = entry.replyToId,
    )
}

/** `MessageDto → Message`：名片字段照抄（`ChatSession` 的 `toUi()` 里一行）。 */
fun MessageDto.cardInto(ui: Message): Message = ui.copy(
    cardUserId = cardUserId,
    cardUser = cardUser,
)

/** `CachedMessage → Message`：离线缓存读回来的名片字段照抄（`toUi()` 里一行）。 */
fun CachedMessage.cardInto(ui: Message): Message = ui.copy(
    cardUserId = cardUserId,
    cardUser = cardUser,
)

/** `Message → CachedMessage`：落库时带上名片字段（`toCached()` 里一行）。 */
fun Message.cardInto(cached: CachedMessage): CachedMessage = cached.copy(
    cardUserId = cardUserId,
    cardUser = cardUser,
)
