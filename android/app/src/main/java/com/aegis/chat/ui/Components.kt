package com.aegis.chat.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aegis.chat.data.DataSaver
import com.aegis.chat.data.Message
import com.aegis.chat.data.MessageStatus
import com.aegis.chat.data.OutboxAlerts
import com.aegis.chat.data.formatFileSize
import com.aegis.chat.i18n.LocalStrings
import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.net.ApiException
import com.aegis.chat.net.cleanDisplayText
import com.aegis.chat.net.displayNameOf
import com.aegis.chat.net.userMessage
import com.aegis.chat.ui.anim.Motion
import com.aegis.chat.ui.anim.animationsEnabled
import com.aegis.chat.ui.anim.dialogEnterMotion
import com.aegis.chat.ui.anim.rememberEnterProgress
import com.aegis.chat.ui.anim.imageFadeIn
import com.aegis.chat.ui.anim.skeletonBreathing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ---------------------------------------------------------------------------
// 聊天气泡级组件：消息气泡 / 图片 / 附件 / 引用 / 底部导航 / E2EE 错误弹窗。
// 纯展示基元（Avatar、SectionLabel、SettingRow…）已拆到 `ui/kit/Primitives.kt`。
// ---------------------------------------------------------------------------

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessageBubble(
    message: Message,
    onLongClick: (() -> Unit)? = null,
    highlighted: Boolean = false,
    onQuoteClick: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    loadImage: ImageLoader? = null,
    onImageClick: ((ImageBitmap) -> Unit)? = null,
    /** Decrypts+decodes an E2EE attachment image; null falls back to [loadImage]. */
    loadMessageImage: (suspend (Message) -> ImageBitmap?)? = null,
    /** Opens/downloads a file attachment (decrypts it first). */
    onOpenFile: ((Message) -> Unit)? = null,
    /** Real 0..1 upload progress while a pending attachment is being written. */
    uploadProgress: Float? = null,
    /**
     * 0.1.13 名片（`kind = "card"`）：点卡片/头像 → 宿主打开资料页。
     *
     * null（宿主没接线）时卡片照常显示，只是点不动——不摆死按钮、也不崩。
     */
    onCardProfile: ((userId: String) -> Unit)? = null,
    /** 0.1.13 名片：已是好友时那个「打招呼」按钮 → 打开私聊。 */
    onCardGreet: ((userId: String) -> Unit)? = null,
) {
    val s = LocalStrings.current
    // 系统是否允许动画（状态图标交叉淡入 / 冒泡进场都看它）。
    val statusMotionOn = animationsEnabled()
    // 发送消息气泡的进场：slideInVertically(24dp) + fade，200ms。
    // 只对本机刚发出、还没收到服务端回执的气泡播放 —— 滚回列表或重进会话时
    // 老消息（status = Sent）立刻是终态，不会重播；系统关动画时直接跳过。
    val enter = rememberEnterProgress(
        animate = message.mine && message.status == MessageStatus.Pending,
    )
    // True only for a failed, still-queued message (long-press → 删除).
    var confirmDiscard by remember(message.id) { mutableStateOf(false) }
    // 气泡上方的发送者名字：唯一兜底顺序 sender → senderId 前 6 位。
    // 老缓存（`sender_name` 里存过字面量 "null"）在这层就被挡掉，
    // 绝不把 "null"/"NULL" 画到界面上；连 id 都没有才不画名字。
    val sender = if (message.mine) {
        null
    } else {
        displayNameOf(name = message.sender, id = message.senderId)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                val progress = enter.value
                alpha = progress
                translationY = (1f - progress) * Motion.BubbleOffsetDp.dp.toPx()
            }
            .padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = if (message.mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Top,
    ) {
        // 对方消息旁的小头像（群聊里每一行都是具体的人）。头像数据按 senderId 走
        // 同一个好友目录（远程 avatarUrl → 本地 → 首字母），和通讯录/会话列表一致。
        if (!message.mine) {
            DirectoryAvatar(
                userId = message.senderId,
                nickname = message.sender,
                initial = sender?.take(1) ?: "?",
                color = message.senderColor ?: MaterialTheme.colorScheme.primary,
                size = 32.dp,
                corner = 12.dp,
                load = loadImage,
            )
        }
        Column(horizontalAlignment = if (message.mine) Alignment.End else Alignment.Start) {
            if (sender != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(start = 12.dp, bottom = 2.dp),
                ) {
                    Text(
                        text = sender,
                        style = MaterialTheme.typography.labelSmall,
                        color = message.senderColor ?: MaterialTheme.colorScheme.primary,
                    )
                    PresenceDot(online = message.senderOnline)
                }
            }
            // Long-press opens the message actions. A plain bubble has no tap
            // action, so only the long-press gesture detector is installed —
            // there is no dead "onClick = {}" handler here.
            // A failed (still queued) message cannot be edited/pinned/replied
            // to, so its long-press offers the one meaningful action: dropping
            // it from the outbox.
            val failedQueued = message.mine && message.status == MessageStatus.Failed
            val longPress = if (failedQueued && OutboxAlerts.discardFailed != null) {
                { confirmDiscard = true }
            } else {
                onLongClick
            }
            val bubbleModifier = if (longPress != null) {
                Modifier.pointerInput(message.id, failedQueued) {
                    detectTapGestures(onLongPress = { longPress() })
                }
            } else {
                Modifier
            }
            Surface(
                modifier = bubbleModifier,
                shape = RoundedCornerShape(
                    topStart = 18.dp,
                    topEnd = 18.dp,
                    bottomStart = if (message.mine) 18.dp else 4.dp,
                    bottomEnd = if (message.mine) 4.dp else 18.dp,
                ),
                color = if (message.mine) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                },
                contentColor = if (message.mine) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                border = if (highlighted) {
                    BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                } else {
                    null
                },
            ) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)) {
                    val forwardedFrom = message.forwardedFrom
                    if (forwardedFrom != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.Forward,
                                contentDescription = s.msgForward,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = s.msgForwardedFrom(forwardedFrom),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                    if (message.replyToId != null) {
                        ReplyQuote(
                            // 引用里那个名字同样兜一层：历史缓存可能存着 "null"。
                            sender = cleanDisplayText(message.replyToSender),
                            text = message.replyToText,
                            onClick = onQuoteClick,
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                    if (message.isVoice) {
                        VoiceMessageRow(message = message, uploadProgress = uploadProgress)
                        if (message.text.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = message.text,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    } else if (message.isImage) {
                        if (message.attachmentEnc != null && loadMessageImage != null) {
                            EncryptedAttachmentImage(
                                message = message,
                                load = loadMessageImage,
                                onOpen = onImageClick,
                            )
                        } else {
                            // Local preview or a legacy (pre-E2EE) plaintext picture.
                            MessageImage(
                                message = message,
                                loadImage = loadImage,
                                onImageClick = onImageClick,
                            )
                        }
                        if (message.text.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = message.text,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    } else if (message.isFile) {
                        FileAttachmentRow(
                            message = message,
                            uploadProgress = uploadProgress,
                            onOpen = onOpenFile,
                        )
                        if (message.text.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = message.text,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    } else if (message.kind == "card") {
                        // 0.1.13 名片：头像 + 昵称 + ID n + 打招呼/加好友。
                        // 目标注销 / 历史纯文本名片 → 组件内部自己退回文本（见
                        // ui/CardMessage.kt 的 CardMessageBubble），这里不用再判。
                        CardMessageBubble(
                            message = message,
                            mine = message.mine,
                            onOpenProfile = onCardProfile,
                            onGreet = onCardGreet,
                            load = loadImage,
                        )
                    } else {
                        Text(
                            text = message.text,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
            // -- 气泡底部那一行（时间 + 角标 + 状态）------------------------------
            //
            // 这一行以前有两个「同一行里互相压住」的根因（用户截图：文件消息右侧
            // 「13:59」和「发送中…」叠在一起、语音消息「0:05」和时间挤在一起）：
            //
            //  1) 状态被放进 `Crossfade`，而 `Crossfade` 把每个状态画在**同一个
            //     `Box`** 里（`animation` 里 `CrossfadeKt$Crossfade$5$1` 就是
            //     `Box { … }`，多个可见状态叠着画）。`Pending` 分支里 `Icon` 和
            //     `Text` 是并列的两个兄弟节点 → 都落在 Box 左上角，13dp 的时钟
            //     图标直接压在「发送中…」的首字上。
            //  2) 失败原因 `Text`（动态、可两行）也是这一行 `Row` 的子项：文案一长
            //     就把整行撑得比气泡还宽，行从气泡底下漂出去，跟时间/状态挤在一起。
            //
            // 改法：Crossfade 的内容永远只包一层 `Row`（一状态一子节点），图标和
            // 文案在那层 Row 里水平排列；时间/角标/状态一律单行（`maxLines = 1`
            // + `softWrap = false`），失败原因单独一行放在下面。宽度用 `widthIn`
            // 兜住，窄屏（320dp）也不会把这一行撑出气泡。
            Row(
                modifier = Modifier.padding(top = 2.dp, start = 4.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = message.time,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                )
                // Encryption itself is silent: a normal bubble shows no lock or
                // "未加密" tag. 解不开的一条曾在气泡角上留一个可点的「重试」，
                // 现在加密相关 UI 一律隐藏（`E2EE_UI_VISIBLE = false`），角标一起去掉。
                // 正文本身仍然是「无法解密此消息」（`E2eeAccount.FAILED_TEXT`），
                // 所以藏掉角标不会留下空气泡，也不会少一句解释。
                if (E2EE_UI_VISIBLE && message.decryptFailed) {
                    Text(
                        text = if (onRetry != null) s.commonRetry else s.msgCannotDecrypt,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        softWrap = false,
                        modifier = if (onRetry != null) {
                            Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { onRetry?.invoke() }
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        } else {
                            Modifier
                        },
                    )
                }
                if (message.edited) {
                    Text(
                        text = s.msgEdited,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                if (message.pinned) {
                    Icon(
                        Icons.Filled.PushPin,
                        contentDescription = s.msgPinned,
                        modifier = Modifier.size(13.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (message.mine) {
                    // 发送中 → 已发送 / 失败：状态图标交叉淡入 150ms，而不是硬切；
                    // 系统关动画时 duration = 0，等同于立刻切换。
                    Crossfade(
                        targetState = message.status to message.readByOthers,
                        animationSpec = tween(
                            durationMillis = if (statusMotionOn) Motion.StatusFade else 0,
                            easing = Motion.Standard,
                        ),
                        label = "message-status",
                    ) { (status, readByOthers) ->
                    // 只能有一个子节点：Crossfade 把内容画在同一个 Box 里，
                    // 并列两个兄弟节点就是「图标压在文字上」。
                    Row(
                        modifier = Modifier.widthIn(max = 180.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                    when (status) {
                        MessageStatus.Pending -> {
                            Icon(
                                Icons.Filled.Schedule,
                                contentDescription = s.msgSending,
                                modifier = Modifier.size(13.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                s.msgSendingEllipsis,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }

                        MessageStatus.Failed -> {
                            // Tap = retry, long-press = delete the queued message.
                            // The extra vertical padding keeps the touch target
                            // comfortable without enlarging the meta row.
                            Icon(
                                Icons.Filled.ErrorOutline,
                                contentDescription = s.msgSendFailed,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.error,
                            )
                            Text(
                                text = s.msgSendFailedTapRetry,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable(enabled = onRetry != null) { onRetry?.invoke() }
                                    .padding(vertical = 4.dp, horizontal = 2.dp),
                            )
                        }

                        MessageStatus.Sent -> if (readByOthers) {
                            Icon(
                                Icons.Filled.DoneAll,
                                contentDescription = s.msgReadByPeer,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        } else {
                            Icon(
                                Icons.Filled.Done,
                                contentDescription = s.msgSubmitted,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    }
                    }
                }
            }
            // Why it is still queued / why it stopped: the backend reason
            // for a failed send, the retry counter while it backs off.
            //
            // 单独一行（以前挂在上面那个时间/状态 Row 里，长文案会把整行撑出气泡）。
            val note = message.failureReason
            if (message.mine && !note.isNullOrBlank()) {
                Text(
                    text = if (message.status == MessageStatus.Failed) {
                        s.msgPendingNote(note)
                    } else {
                        note
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (message.status == MessageStatus.Failed) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    // 失败原因出现/消失时高度平滑变化（失败 → 重试成功）。
                    modifier = Modifier
                        .animateContentSize()
                        .padding(top = 2.dp, start = 4.dp, end = 4.dp),
                )
            }
        }
    }
    // Long-press on a failed bubble: drop it from the outbox for good. The
    // dialog (not an immediate delete) matches every other destructive action.
    if (confirmDiscard) {
        val key = message.clientMsgId
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(s.msgDeletePendingTitle) },
            text = {
                Text(
                    message.failureReason?.takeIf { it.isNotBlank() }
                        ?: s.msgDeletePendingBody,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDiscard = false
                        if (key != null) OutboxAlerts.discardFailed?.invoke(key)
                    },
                ) {
                    Text(s.commonDelete, color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) { Text(s.commonCancel) }
            },
        )
    }
}

/** The picture inside an image message: local preview, cached/downloaded, or a hint. */
@Composable
private fun MessageImage(
    message: Message,
    loadImage: ImageLoader?,
    onImageClick: ((ImageBitmap) -> Unit)?,
) {
    val s = LocalStrings.current
    val localBytes = message.localImageBytes
    if (localBytes != null) {
        val bitmap by produceState<ImageBitmap?>(initialValue = null, localBytes) {
            value = withContext(Dispatchers.Default) { decodeImageBitmap(localBytes) }
        }
        val shown = bitmap
        if (shown != null) {
            Image(
                bitmap = shown,
                contentDescription = s.msgImage,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .widthIn(max = 240.dp)
                    // 解码完成 → 淡入 200ms；占位期是骨架呼吸，不会有生硬跳变。
                    .imageFadeIn(shown)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onImageClick?.invoke(shown) },
            )
        } else {
            Box(
                modifier = Modifier
                    .size(width = 180.dp, height = 120.dp)
                    .clip(RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                // 骨架呼吸占位（只在解码期间出现；系统关动画时是静态底色）。
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .skeletonBreathing(),
                )
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }
        return
    }
    val attachmentId = message.attachmentId
    if (attachmentId == null) {
        SystemPill(s.msgImageLost)
        return
    }
    RemoteImage(
        attachmentId = attachmentId,
        load = loadImage,
        onOpen = { onImageClick?.invoke(it) },
    )
}

/**
 * An E2EE attachment picture: downloads the ciphertext, decrypts it with the
 * room key of the message's epoch and decodes it. A missing/tampered key shows
 * an explicit "无法解密附件" retry row instead of a broken image.
 *
 * 省流量：这条闭包由宿主注入（不走 `imageLoader`），所以下载判断在这里补一份——
 * `DataSaver.shouldLoadMedia` 不放行时**不下载**，画「点击重试」占位；点一下
 * 由 [DeferredMediaRow] 登记 `DataSaver.requestMedia(id)`，key 变化后自动重下。
 * 主机侧的同名闭包也有一道同样的门（双保险，见 `MainActivity.loadMessageImage`）。
 */
@Composable
private fun EncryptedAttachmentImage(
    message: Message,
    load: suspend (Message) -> ImageBitmap?,
    onOpen: ((ImageBitmap) -> Unit)?,
) {
    val s = LocalStrings.current
    val context = LocalContext.current
    var attempt by remember(message.id, message.attachmentEnc?.epoch) { mutableIntStateOf(0) }
    val attachmentId = message.attachmentId
    // 现在能不能自动下载：用户点过这一条，或当前网络允许自动下载媒体。
    //
    // 用 remember 缓存判断：`shouldLoadMedia` 里要问一次 ConnectivityManager（binder 调用），
    // 不能每次重组都查一遍。key = 附件 + 重试次数 + 「仅 Wi-Fi 下载媒体」开关——
    // 用户点占位（attempt+1，且已先 requestMedia）或改了开关都会重新算。
    // 真到下载那一刻，宿主注入的 `loadMessageImage` 还会再判一次，省流量的门绕不过去。
    val wifiOnlyMedia = DataSaver.wifiOnlyMedia
    val deferred = remember(attachmentId, attempt, wifiOnlyMedia) {
        attachmentId != null && !DataSaver.shouldLoadMedia(context, attachmentId)
    }
    // 第三个 key 把「重试次数」和「是否该等用户点击」合成一个：点了 / 开关变了都会重跑。
    val image by produceState<ImageBitmap?>(null, message.id, message.attachmentEnc?.epoch, attempt to deferred) {
        value = if (deferred) null else load(message)
    }
    val shown = image
    when {
        shown != null -> Image(
            bitmap = shown,
            contentDescription = s.msgEncryptedImage,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .widthIn(max = 240.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable { onOpen?.invoke(shown) },
        )

        // 省流量：还没被允许自动下载（蜂窝网络 + 仅 Wi-Fi 下载媒体）→ 占位，
        // 点一下登记这一条再重试（重试会让上面的 produceState 重新跑一遍）。
        deferred -> DeferredMediaRow(
            attachmentId = attachmentId.orEmpty(),
            onClick = { attempt += 1 },
            modifier = Modifier.widthIn(max = 240.dp),
        )

        message.attachmentFailed -> Surface(
            onClick = { attempt += 1 },
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    Icons.Filled.BrokenImage,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.error,
                )
                Text(
                    s.msgCannotDecryptAttachmentRetry,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        else -> Box(
            modifier = Modifier
                .size(width = 180.dp, height = 120.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        }
    }
}

/** One file message: icon, name, size/MIME, real upload progress or download hint. */
@Composable
private fun FileAttachmentRow(
    message: Message,
    uploadProgress: Float?,
    onOpen: ((Message) -> Unit)?,
) {
    val s = LocalStrings.current
    val pending = message.status == MessageStatus.Pending
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .then(
                if (onOpen != null && !pending) {
                    Modifier.clickable { onOpen(message) }
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            Icons.Filled.InsertDriveFile,
            contentDescription = s.msgFile,
            modifier = Modifier.size(28.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Column(modifier = Modifier.widthIn(max = 220.dp)) {
            Text(
                text = message.fileName ?: s.msgFile,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val details = buildString {
                append(formatFileSize(message.fileSize))
                if (message.fileMime != null && message.fileMime != "application/octet-stream") {
                    if (isNotEmpty()) append(" · ")
                    append(message.fileMime)
                }
            }
            if (details.isNotBlank()) {
                Text(
                    text = details,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (pending && uploadProgress != null) {
                Spacer(Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(
                        progress = { uploadProgress.coerceIn(0f, 1f) },
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                    )
                    Text(
                        text = "${(uploadProgress.coerceIn(0f, 1f) * 100).toInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (message.attachmentFailed) {
            Text(
                s.msgCannotDecrypt,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        } else if (!pending) {
            Icon(
                Icons.Filled.Download,
                contentDescription = s.msgDownloadFile,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** The quoted block at the top of a reply bubble: coloured rule + sender + snippet. */
@Composable
private fun ReplyQuote(
    sender: String?,
    text: String?,
    onClick: (() -> Unit)?,
) {
    val s = LocalStrings.current
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 2.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(3.dp)
                .height(30.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.primary),
        )
        Spacer(Modifier.width(8.dp))
        Column {
            Text(
                text = sender ?: s.msgMessage,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = text ?: s.msgOriginalDeleted,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Four tabs: 主页 (channels + DMs), 通讯录, 我的, 设置. */
@Composable
fun MainBottomBar(selected: Int, onSelect: (Int) -> Unit, unreadTotal: Int = 0) {
    val s = LocalStrings.current
    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        NavigationBarItem(
            selected = selected == 0,
            onClick = { onSelect(0) },
            icon = {
                BouncingTabIcon(selected = selected == 0) { PrimaryTabGlyph(0, unreadTotal) }
            },
            label = { Text(s.navHome) },
        )
        NavigationBarItem(
            selected = selected == 1,
            onClick = { onSelect(1) },
            icon = {
                BouncingTabIcon(selected = selected == 1) { PrimaryTabGlyph(1, unreadTotal) }
            },
            label = { Text(s.navContacts) },
        )
        NavigationBarItem(
            selected = selected == 2,
            onClick = { onSelect(2) },
            icon = {
                BouncingTabIcon(selected = selected == 2) { PrimaryTabGlyph(2, unreadTotal) }
            },
            label = { Text(s.navMe) },
        )
        NavigationBarItem(
            selected = selected == 3,
            onClick = { onSelect(3) },
            icon = {
                BouncingTabIcon(selected = selected == 3) { PrimaryTabGlyph(3, unreadTotal) }
            },
            label = { Text(s.navSettings) },
        )
    }
}

/**
 * 宽屏导航（task-37）：窗口 ≥ 600dp（平板、展开的折叠屏、手机横屏）时用左侧
 * [NavigationRail] 取代 [MainBottomBar]。视觉和桌面端一致：
 *
 * - rail 宽 [AdaptiveWidth.RailWidth]（80dp，`NavigationRail` 的默认宽度）
 * - 四个一级入口，顺序和底部导航条完全一样
 * - 选中态用 M3 默认 indicator（`secondaryContainer`），不自绘、不写死高度
 * - 未读徽标复用 [HomeTabIcon]，和底部导航条同一个徽标
 *
 * 只用 Compose Material3 的通用能力（没有 Context / Activity / 平台 API，
 * 字号走 MaterialTheme），这段以后可以整块搬进 commonMain。
 */
@Composable
fun MainNavigationRail(
    selected: Int,
    onSelect: (Int) -> Unit,
    unreadTotal: Int = 0,
    modifier: Modifier = Modifier,
) {
    val s = LocalStrings.current
    NavigationRail(
        modifier = modifier
            .width(AdaptiveWidth.RailWidth)
            .fillMaxHeight(),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        // 和桌面端一样先留 8dp 顶距；rail 自己的状态栏 inset 由 M3 处理。
        Spacer(Modifier.height(8.dp))
        NavigationRailItem(
            selected = selected == 0,
            onClick = { onSelect(0) },
            icon = {
                BouncingTabIcon(selected = selected == 0) { PrimaryTabGlyph(0, unreadTotal) }
            },
            label = { Text(s.navHome, style = MaterialTheme.typography.labelMedium) },
            alwaysShowLabel = true,
        )
        NavigationRailItem(
            selected = selected == 1,
            onClick = { onSelect(1) },
            icon = {
                BouncingTabIcon(selected = selected == 1) { PrimaryTabGlyph(1, unreadTotal) }
            },
            label = { Text(s.navContacts, style = MaterialTheme.typography.labelMedium) },
            alwaysShowLabel = true,
        )
        NavigationRailItem(
            selected = selected == 2,
            onClick = { onSelect(2) },
            icon = {
                BouncingTabIcon(selected = selected == 2) { PrimaryTabGlyph(2, unreadTotal) }
            },
            label = { Text(s.navMe, style = MaterialTheme.typography.labelMedium) },
            alwaysShowLabel = true,
        )
        NavigationRailItem(
            selected = selected == 3,
            onClick = { onSelect(3) },
            icon = {
                BouncingTabIcon(selected = selected == 3) { PrimaryTabGlyph(3, unreadTotal) }
            },
            label = { Text(s.navSettings, style = MaterialTheme.typography.labelMedium) },
            alwaysShowLabel = true,
        )
    }
}

/**
 * 四个一级入口的图标：底部导航条与左侧 rail 共用同一份，保证两种形态
 * （以及桌面端）的图标永远不会各写一个。
 *
 * 注意（可搬进 commonMain 的待办）：`Icons.Filled.People` 来自
 * material-icons-extended，桌面/CMP 端要么换成 material-icons-core 里有的
 * 图标，要么在共享的 `ui/SharedIcons.kt` 里自绘 vector。见 NOTES。
 */
@Composable
private fun PrimaryTabGlyph(tab: Int, unreadTotal: Int) {
    when (tab) {
        0 -> HomeTabIcon(unreadTotal = unreadTotal)
        1 -> Icon(Icons.Filled.People, contentDescription = null)
        2 -> Icon(Icons.Filled.Person, contentDescription = null)
        else -> Icon(Icons.Filled.Settings, contentDescription = null)
    }
}

/**
 * Tab icon bounce: 1 → 1.1 → 1 when the tab becomes selected (90 ms up,
 * 120 ms back, MD3 standard easing). Transform-only, so it never re-measures the
 * NavigationBar; the M3 selection pill keeps its own animation untouched.
 * With the system animation scale at 0 the icon simply stays at scale 1.
 */
@Composable
private fun BouncingTabIcon(selected: Boolean, content: @Composable () -> Unit) {
    val motionOn = animationsEnabled()
    val scale = remember { Animatable(1f) }
    LaunchedEffect(selected, motionOn) {
        if (selected && motionOn) {
            scale.animateTo(Motion.TabPeakScale, tween(Motion.TabUp, easing = Motion.Standard))
            scale.animateTo(1f, tween(Motion.TabDown, easing = Motion.Standard))
        } else {
            scale.snapTo(1f)
        }
    }
    Box(
        modifier = Modifier.graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
        },
    ) {
        content()
    }
}

/** Home tab icon with the total unread badge (red, capped at 99+). */
@Composable
private fun HomeTabIcon(unreadTotal: Int) {
    val s = LocalStrings.current
    if (unreadTotal <= 0) {
        Icon(Icons.Filled.Home, contentDescription = null)
        return
    }
    BadgedBox(
        badge = {
            Badge(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
            ) {
                Text(
                    text = unreadBadgeText(unreadTotal),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        },
    ) {
        Icon(Icons.Filled.Home, contentDescription = s.navHomeUnread(unreadTotal))
    }
}

/** Channel avatar: a "#" tile; groups get "群", announcement channels get "!". */
@Composable
fun ChannelIcon(announcement: Boolean, group: Boolean = false) {
    val s = LocalStrings.current
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = when {
                group -> s.groupLabel
                announcement -> "!"
                else -> "#"
            },
            fontSize = if (announcement && !group) 20.sp else 22.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Short dialog title for one problem kind. */
fun E2eeProblem.title(strings: Strings = stringsNow()): String = when (kind) {
    E2eeProblemKind.CannotEncrypt -> strings.e2eeTitleCannotEncrypt
    E2eeProblemKind.CannotDecrypt -> strings.e2eeTitleCannotDecrypt
    E2eeProblemKind.Certificate -> strings.e2eeTitleCertFailed
    E2eeProblemKind.MissingKey -> strings.e2eeTitleMissingKey
}

/**
 * Maps a failed backend call onto the one-shot encryption dialog. Returns null
 * for every other error, which keeps its normal toast/inline treatment.
 */
fun e2eeProblemFor(error: ApiException): E2eeProblem? = when (error.code) {
    "E2EE_UNAVAILABLE" ->
        E2eeProblem(E2eeProblemKind.CannotEncrypt, error.userMessage(), retryable = true)
    "CERT_PIN_MISMATCH", "TLS_ERROR" ->
        E2eeProblem(E2eeProblemKind.Certificate, error.userMessage())
    "KEY_MISSING" ->
        E2eeProblem(E2eeProblemKind.MissingKey, error.userMessage(), retryable = true)
    else -> null
}

@Composable
fun E2eeProblemDialog(
    problem: E2eeProblem,
    onDismiss: () -> Unit,
    onRetry: (() -> Unit)? = null,
) {
    val s = LocalStrings.current
    AlertDialog(
        onDismissRequest = onDismiss,
        // 弹窗进场：scale 0.94 → 1 + fade，180ms（系统关闭动画时跳过）。
        modifier = Modifier.dialogEnterMotion(),
        icon = { Icon(Icons.Filled.ErrorOutline, contentDescription = null) },
        title = { Text(problem.title(s)) },
        text = { Text(problem.message, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            if (problem.retryable && onRetry != null) {
                TextButton(onClick = onRetry) { Text(s.commonRetry) }
            } else {
                TextButton(onClick = onDismiss) { Text(s.commonGotIt) }
            }
        },
        dismissButton = if (problem.retryable && onRetry != null) {
            { TextButton(onClick = onDismiss) { Text(s.commonGotIt) } }
        } else {
            null
        },
    )
}
