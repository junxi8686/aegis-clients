package com.aegis.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aegis.desktop.UiMessage
import com.aegis.desktop.e2ee.MessageEncryption

/** Round initial-letter avatar used in the room list and the chat top bar. */
@Composable
fun InitialAvatar(name: String, size: Dp = 40.dp, modifier: Modifier = Modifier) {
    val initial = name.trim().take(1).ifBlank { "?" }.uppercase()
    Box(
        modifier = modifier
            .size(size)
            .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initial,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}

/** Small online/offline dot (status colours live in [AegisColors]). */
@Composable
fun PresenceDot(online: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(8.dp)
            .background(if (online) AegisColors.Online else MaterialTheme.colorScheme.outline, CircleShape),
    )
}

/**
 * One chat bubble. Geometry and colours are the Android client's tokens:
 * 18dp corner radius with a 4dp "tail" on the sender's side, 14x9dp inner
 * padding, `primaryContainer` for own messages, `surfaceContainerHighest` for
 * the peer's.
 */
@Composable
fun MessageBubble(message: UiMessage, showSender: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = if (message.mine) Arrangement.End else Arrangement.Start,
    ) {
        Column(horizontalAlignment = if (message.mine) Alignment.End else Alignment.Start) {
            if (!message.mine && showSender) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(start = 12.dp, bottom = 2.dp),
                ) {
                    Text(
                        text = message.dto.senderName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Surface(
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
                modifier = Modifier.widthIn(max = 560.dp),
            ) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)) {
                    Text(
                        text = message.text.ifBlank { "…" },
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    if (message.encryption != MessageEncryption.Encrypted) {
                        Text(
                            text = when (message.encryption) {
                                MessageEncryption.LegacyPlaintext -> "未加密（旧消息）"
                                MessageEncryption.NeedsKeys -> "等待房间密钥"
                                MessageEncryption.Failed -> "无法解密"
                                MessageEncryption.Encrypted -> ""
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

/** Centered hint for an empty list / unselected room. */
@Composable
fun EmptyState(title: String, hint: String? = null, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (hint != null) {
            Text(
                hint,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
                overflow = TextOverflow.Visible,
            )
        }
    }
}

/** A "已启用端到端加密" pill (colour comes from the theme's secondary container). */
@Composable
fun EncryptionBadge(active: Boolean, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = if (active) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHighest
        },
        contentColor = if (active) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
    ) {
        Text(
            text = if (active) "端到端加密" else "未加密",
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

/** Divider colour helper so screens never hard-code a colour. */
@Composable
fun dividerColor(): Color = MaterialTheme.colorScheme.outlineVariant
