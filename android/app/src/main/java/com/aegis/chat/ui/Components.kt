package com.aegis.chat.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.aegis.chat.R
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aegis.chat.data.Message
import com.aegis.chat.data.MessageStatus
import com.aegis.chat.data.formatFileSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ---------------------------------------------------------------------------
// Shared Material 3 building blocks.
// ---------------------------------------------------------------------------

@Composable
fun Avatar(
    text: String,
    color: Color,
    size: Dp = 48.dp,
    corner: Dp = 16.dp,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(color),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = Color.White,
            fontSize = (size.value * 0.38f).sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

/** Round avatar, Telegram-profile style. */
@Composable
fun AvatarCircle(
    text: String,
    color: Color,
    size: Dp = 96.dp,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(color),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = Color.White,
            fontSize = (size.value * 0.36f).sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
fun StatusDot(online: Boolean) {
    Box(
        Modifier
            .size(8.dp)
            .clip(CircleShape)
            .background(if (online) Color(0xFF2E7D32) else MaterialTheme.colorScheme.outlineVariant),
    )
}

/**
 * Unread counter badge: red (theme `error` role) with white text so it is
 * clearly visible on any accent, capped at `99+` like WeChat/Telegram.
 */
@Composable
fun UnreadBadge(count: Int) {
    if (count <= 0) return
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.error,
        contentColor = MaterialTheme.colorScheme.onError,
    ) {
        Text(
            text = unreadBadgeText(count),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
        )
    }
}

/** `1` … `99`, then `99+`; shared by list rows, contacts and the bottom tab. */
fun unreadBadgeText(count: Int): String = if (count > 99) "99+" else "$count"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppTopBar(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    TopAppBar(
        title = {
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        navigationIcon = {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                }
            }
        },
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(
            // One role for every top bar in the app, so it repaints with the
            // accent together with the page background and bottom navigation.
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    )
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
fun InfoCard(
    icon: ImageVector,
    title: String,
    text: String,
    modifier: Modifier = Modifier,
    container: Color = MaterialTheme.colorScheme.secondaryContainer,
    content: Color = MaterialTheme.colorScheme.onSecondaryContainer,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = container,
        contentColor = content,
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(4.dp))
                Text(text, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
fun SettingRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit = {},
    danger: Boolean = false,
    trailing: @Composable (() -> Unit)? = null,
) {
    val tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(
                    if (danger) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (trailing != null) {
            trailing()
        } else {
            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Three dots after "正在输入" — the Telegram-style typing hint. */
@Composable
fun TypingDots(
    animated: Boolean,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    if (!animated) {
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            repeat(3) {
                Box(
                    Modifier
                        .size(4.dp)
                        .clip(CircleShape)
                        .background(color.copy(alpha = 0.55f)),
                )
            }
        }
        return
    }

    val transition = rememberInfiniteTransition(label = "typing")
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        repeat(3) { index ->
            val alpha by transition.animateFloat(
                initialValue = 0.25f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(600, delayMillis = index * 150, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "dot$index",
            )
            Box(
                Modifier
                    .size(4.dp)
                    .clip(CircleShape)
                    .background(color.copy(alpha = alpha)),
            )
        }
    }
}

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
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = if (message.mine) Arrangement.End else Arrangement.Start,
    ) {
        Column(horizontalAlignment = if (message.mine) Alignment.End else Alignment.Start) {
            if (!message.mine && message.sender != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(start = 12.dp, bottom = 2.dp),
                ) {
                    Text(
                        text = message.sender,
                        style = MaterialTheme.typography.labelSmall,
                        color = message.senderColor ?: MaterialTheme.colorScheme.primary,
                    )
                    PresenceDot(online = message.senderOnline)
                }
            }
            // Long-press opens the message actions. A plain bubble has no tap
            // action, so only the long-press gesture detector is installed —
            // there is no dead "onClick = {}" handler here.
            val bubbleModifier = if (onLongClick != null) {
                Modifier.pointerInput(message.id) {
                    detectTapGestures(onLongPress = { onLongClick() })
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
                    if (message.forwardedFrom != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.Forward,
                                contentDescription = "转发",
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = "转发自 ${message.forwardedFrom}",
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
                            sender = message.replyToSender,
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
                    } else {
                        Text(
                            text = message.text,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.padding(top = 2.dp, start = 4.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = message.time,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (message.decryptFailed) {
                    Text(
                        text = "无法解密",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else if (message.encrypted) {
                    Icon(
                        Icons.Filled.Lock,
                        contentDescription = "端到端加密",
                        modifier = Modifier.size(12.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (message.notEncrypted) {
                    Text(
                        text = "未加密（旧消息）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (message.edited) {
                    Text(
                        text = "已编辑",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (message.pinned) {
                    Icon(
                        Icons.Filled.PushPin,
                        contentDescription = "已置顶",
                        modifier = Modifier.size(13.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (message.mine) {
                    when (message.status) {
                        MessageStatus.Pending -> {
                            Icon(
                                Icons.Filled.Schedule,
                                contentDescription = "发送中",
                                modifier = Modifier.size(13.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                "发送中…",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        MessageStatus.Failed -> {
                            Row(
                                modifier = Modifier.clickable(enabled = onRetry != null) { onRetry?.invoke() },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Icon(
                                    Icons.Filled.ErrorOutline,
                                    contentDescription = "发送失败",
                                    modifier = Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.error,
                                )
                                Text(
                                    text = "发送失败，点击重试",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }

                        MessageStatus.Sent -> if (message.readByOthers) {
                            Icon(
                                Icons.Filled.DoneAll,
                                contentDescription = "对方已读",
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        } else {
                            Icon(
                                Icons.Filled.Done,
                                contentDescription = "已提交服务器",
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Small green/grey presence dot. Used next to a member's name (message sender,
 * DM row, member list); the data comes from the backend presence API / WS
 * `presence` events, never from a local guess.
 */
@Composable
fun PresenceDot(online: Boolean, size: Dp = 7.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(
                if (online) Color(0xFF2E7D32) else MaterialTheme.colorScheme.outlineVariant,
            ),
    )
}

/** The picture inside an image message: local preview, cached/downloaded, or a hint. */
@Composable
private fun MessageImage(
    message: Message,
    loadImage: ImageLoader?,
    onImageClick: ((ImageBitmap) -> Unit)?,
) {
    val localBytes = message.localImageBytes
    if (localBytes != null) {
        val bitmap by produceState<ImageBitmap?>(initialValue = null, localBytes) {
            value = withContext(Dispatchers.Default) { decodeImageBitmap(localBytes) }
        }
        val shown = bitmap
        if (shown != null) {
            Image(
                bitmap = shown,
                contentDescription = "图片",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .widthIn(max = 240.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onImageClick?.invoke(shown) },
            )
        } else {
            Box(
                modifier = Modifier
                    .size(width = 180.dp, height = 120.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }
        return
    }
    val attachmentId = message.attachmentId
    if (attachmentId == null) {
        SystemPill("图片已丢失")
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
 */
@Composable
private fun EncryptedAttachmentImage(
    message: Message,
    load: suspend (Message) -> ImageBitmap?,
    onOpen: ((ImageBitmap) -> Unit)?,
) {
    var attempt by remember(message.id, message.attachmentEnc?.epoch) { mutableIntStateOf(0) }
    val image by produceState<ImageBitmap?>(null, message.id, message.attachmentEnc?.epoch, attempt) {
        value = load(message)
    }
    val shown = image
    when {
        shown != null -> Image(
            bitmap = shown,
            contentDescription = "加密图片",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .widthIn(max = 240.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable { onOpen?.invoke(shown) },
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
                    "无法解密附件，点此重试",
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
            contentDescription = "文件",
            modifier = Modifier.size(28.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Column(modifier = Modifier.widthIn(max = 220.dp)) {
            Text(
                text = message.fileName ?: "文件",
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
                "无法解密",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        } else if (!pending) {
            Icon(
                Icons.Filled.Download,
                contentDescription = "下载文件",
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
                text = sender ?: "消息",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = text ?: "原始消息已删除",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun SystemPill(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
    }
}

/** Four tabs: 主页 (channels + DMs), 通讯录, 我的, 设置. */
@Composable
fun MainBottomBar(selected: Int, onSelect: (Int) -> Unit, unreadTotal: Int = 0) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        NavigationBarItem(
            selected = selected == 0,
            onClick = { onSelect(0) },
            icon = { HomeTabIcon(unreadTotal = unreadTotal) },
            label = { Text("主页") },
        )
        NavigationBarItem(
            selected = selected == 1,
            onClick = { onSelect(1) },
            icon = { Icon(Icons.Filled.People, contentDescription = null) },
            label = { Text("通讯录") },
        )
        NavigationBarItem(
            selected = selected == 2,
            onClick = { onSelect(2) },
            icon = { Icon(Icons.Filled.Person, contentDescription = null) },
            label = { Text("我的") },
        )
        NavigationBarItem(
            selected = selected == 3,
            onClick = { onSelect(3) },
            icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
            label = { Text("设置") },
        )
    }
}

/** Home tab icon with the total unread badge (red, capped at 99+). */
@Composable
private fun HomeTabIcon(unreadTotal: Int) {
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
                Text(unreadBadgeText(unreadTotal), fontSize = 9.sp)
            }
        },
    ) {
        Icon(Icons.Filled.Home, contentDescription = "主页，$unreadTotal 条未读")
    }
}

/** Channel avatar: a "#" tile; groups get "群", announcement channels get "!". */
@Composable
fun ChannelIcon(announcement: Boolean, group: Boolean = false) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = when {
                group -> "群"
                announcement -> "!"
                else -> "#"
            },
            fontSize = if (announcement && !group) 20.sp else 22.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun TagPill(text: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@Composable
fun EmptyHint(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 32.dp),
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun TagRowSpacer() {
    Spacer(Modifier.width(0.dp))
}

// Pinyin initial for A–Z grouping. Only a small demo table plus ASCII; the
// real client would use a proper pinyin library, but the list stays sorted
// and sectioned the same way.
private val PINYIN_INITIALS = mapOf(
    '阿' to 'A', '白' to 'B', '陈' to 'C', '韩' to 'H', '李' to 'L', '林' to 'L',
    '路' to 'L', '王' to 'W', '小' to 'X', '张' to 'Z', '周' to 'Z', '赵' to 'Z',
    '开' to 'K', '摸' to 'M',
)

fun initialOf(name: String): Char {
    val first = name.firstOrNull() ?: return '#'
    return PINYIN_INITIALS[first] ?: if (first in 'A'..'Z' || first in 'a'..'z') first.uppercaseChar() else '#'
}
