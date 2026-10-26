package com.aegis.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.FlipCameraAndroid
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.aegis.chat.R
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.aegis.chat.call.CallEndReason
import com.aegis.chat.call.CallMedia
import com.aegis.chat.call.CallPhase
import com.aegis.chat.call.CallState
import com.aegis.chat.call.WebRtcEngine
import com.aegis.chat.call.formatCallDuration
import kotlinx.coroutines.delay
import org.webrtc.SurfaceViewRenderer

/**
 * Full-screen 1:1 call UI (Telegram-style): outgoing dialing, incoming ringing
 * with accept/reject, active audio/video with mute/speaker/video/camera-switch
 * controls and a timer, and an end card for busy/reject/timeout/hangup.
 *
 * The screen is a pure function of [CallState] plus the optional
 * [WebRtcEngine] (for video surfaces); signing/WebRTC live in
 * `com.aegis.chat.call`.
 */
@Composable
fun CallOverlayScreen(
    state: CallState,
    elapsedSeconds: Long,
    engine: WebRtcEngine?,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    onHangup: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onToggleCamera: () -> Unit,
    onSwitchCamera: () -> Unit,
    onDismiss: () -> Unit,
    lastDurationSeconds: Long = 0L,
) {
    // A call should not let the screen go dark.
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    // The end card closes itself after a few seconds; the user can also tap.
    LaunchedEffect(state.callId, state.phase) {
        if (state.phase == CallPhase.Ended) {
            delay(4_000)
            onDismiss()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF0B1412), Color(0xFF132A25), Color(0xFF09100E)),
                ),
            ),
    ) {
        when (state.phase) {
            CallPhase.Active -> CallEnterAnimation {
                if (state.media == CallMedia.Video) {
                    ActiveVideoCall(state, elapsedSeconds, engine, onToggleMute, onToggleSpeaker,
                        onToggleCamera, onSwitchCamera, onHangup)
                } else {
                    ActiveAudioCall(state, elapsedSeconds, onToggleMute, onToggleSpeaker, onHangup)
                }
            }

            CallPhase.Ringing -> CallEnterAnimation { RingingCall(state, onAccept, onReject) }
            CallPhase.Dialing, CallPhase.Connecting -> CallEnterAnimation { DialingCall(state, onHangup) }
            CallPhase.Ended -> CallEnterAnimation { EndedCall(state, onDismiss, lastDurationSeconds) }
            CallPhase.Idle -> Unit
        }
    }
}

/**
 * Short entrance animation for every call phase (scale + fade, finite tween).
 * A one-shot animation keeps Robolectric screenshot tests from hanging while
 * still giving the call UI a Telegram-style settle-in feel.
 */
@Composable
private fun CallEnterAnimation(content: @Composable () -> Unit) {
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val progress by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(durationMillis = 260),
        label = "callEnter",
    )
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = progress
                val scale = 0.94f + 0.06f * progress
                scaleX = scale
                scaleY = scale
            },
    ) {
        content()
    }
}

@Composable
private fun RingingCall(state: CallState, onAccept: () -> Unit, onReject: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .padding(horizontal = 32.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(48.dp))
        CallHeader(state, subtitle = if (state.media == CallMedia.Video) "视频来电" else "语音来电")
        Spacer(Modifier.weight(1f))
        CallAvatar(state.peerName, size = 132.dp)
        Spacer(Modifier.height(20.dp))
        Text(
            text = if (state.media == CallMedia.Video) "邀请你进行视频通话" else "邀请你进行语音通话",
            color = Color.White.copy(alpha = 0.85f),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.weight(1f))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CallControl(
                icon = Icons.Filled.CallEnd,
                label = "拒绝",
                container = Color(0xFFE5484D),
                onClick = onReject,
            )
            CallControl(
                icon = Icons.Filled.Call,
                label = "接听",
                container = Color(0xFF2E7D32),
                onClick = onAccept,
            )
        }
        Spacer(Modifier.height(32.dp))
        Text(
            "接听后将使用麦克风${if (state.media == CallMedia.Video) "和摄像头" else ""}，通话通过 WebRTC 端到端加密",
            color = Color.White.copy(alpha = 0.55f),
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun DialingCall(state: CallState, onHangup: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .padding(horizontal = 32.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(48.dp))
        CallHeader(
            state,
            subtitle = if (state.media == CallMedia.Video) "视频通话" else "语音通话",
        )
        Spacer(Modifier.weight(1f))
        CallAvatar(state.peerName, size = 132.dp)
        Spacer(Modifier.height(20.dp))
        Text(
            text = when (state.phase) {
                CallPhase.Connecting -> "正在连接…"
                else -> "正在呼叫…"
            },
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "等待对方接听",
            color = Color.White.copy(alpha = 0.65f),
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.weight(1f))
        CallControl(
            icon = Icons.Filled.CallEnd,
            label = "取消",
            container = Color(0xFFE5484D),
            onClick = onHangup,
        )
        Spacer(Modifier.height(48.dp))
    }
}

@Composable
private fun ActiveAudioCall(
    state: CallState,
    elapsedSeconds: Long,
    onToggleMute: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onHangup: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .padding(horizontal = 24.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(40.dp))
        CallHeader(state, subtitle = "端到端加密 · WebRTC")
        Spacer(Modifier.weight(1f))
        CallAvatar(state.peerName, size = 148.dp)
        Spacer(Modifier.height(24.dp))
        Text(
            text = state.peerName.ifBlank { "对方" },
            color = Color.White,
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(
            text = formatCallDuration(elapsedSeconds),
            color = Color.White.copy(alpha = 0.75f),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(top = 6.dp),
        )
        Spacer(Modifier.weight(1f))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            ToggleControl(
                icon = if (state.muted) Icons.Filled.MicOff else Icons.Filled.Mic,
                label = if (state.muted) "取消静音" else "静音",
                active = state.muted,
                onClick = onToggleMute,
            )
            ToggleControl(
                icon = if (state.speakerOn) Icons.Filled.VolumeUp else Icons.Filled.VolumeOff,
                label = "免提",
                active = state.speakerOn,
                onClick = onToggleSpeaker,
            )
            CallControl(
                icon = Icons.Filled.CallEnd,
                label = "挂断",
                container = Color(0xFFE5484D),
                onClick = onHangup,
                size = 64.dp,
            )
        }
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
private fun ActiveVideoCall(
    state: CallState,
    elapsedSeconds: Long,
    engine: WebRtcEngine?,
    onToggleMute: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onToggleCamera: () -> Unit,
    onSwitchCamera: () -> Unit,
    onHangup: () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        // Remote party, full screen.
        VideoSurface(
            engine = engine,
            local = false,
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
        )
        if (engine == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CallAvatar(state.peerName, size = 120.dp)
            }
        }
        // Dim the video slightly so white controls stay readable.
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent, Color.Black.copy(alpha = 0.6f)),
                    ),
                ),
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CallHeader(state, subtitle = "端到端加密 · WebRTC")
            // Local preview, top-right.
            if (state.cameraEnabled) {
                Box(
                    Modifier
                        .align(Alignment.End)
                        .padding(top = 72.dp)
                        .size(width = 104.dp, height = 144.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(18.dp)),
                ) {
                    VideoSurface(
                        engine = engine,
                        local = true,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = state.peerName.ifBlank { "对方" },
                color = Color.White,
                style = MaterialTheme.typography.titleLarge,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = formatCallDuration(elapsedSeconds),
                color = Color.White.copy(alpha = 0.8f),
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(24.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                ToggleControl(
                    icon = if (state.muted) Icons.Filled.MicOff else Icons.Filled.Mic,
                    label = if (state.muted) "取消静音" else "静音",
                    active = state.muted,
                    onClick = onToggleMute,
                )
                ToggleControl(
                    icon = if (state.speakerOn) Icons.Filled.VolumeUp else Icons.Filled.VolumeOff,
                    label = "免提",
                    active = state.speakerOn,
                    onClick = onToggleSpeaker,
                )
                ToggleControl(
                    icon = if (state.cameraEnabled) Icons.Filled.Videocam else Icons.Filled.VideocamOff,
                    label = if (state.cameraEnabled) "关闭视频" else "开启视频",
                    active = !state.cameraEnabled,
                    onClick = onToggleCamera,
                )
                ToggleControl(
                    icon = Icons.Filled.FlipCameraAndroid,
                    label = "前后切换",
                    active = false,
                    onClick = onSwitchCamera,
                )
                CallControl(
                    icon = Icons.Filled.CallEnd,
                    label = "挂断",
                    container = Color(0xFFE5484D),
                    onClick = onHangup,
                    size = 60.dp,
                )
            }
        }
    }
}

@Composable
private fun EndedCall(state: CallState, onDismiss: () -> Unit, lastDurationSeconds: Long) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .padding(horizontal = 32.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CallAvatar(state.peerName, size = 112.dp)
        Spacer(Modifier.height(24.dp))
        Text(
            text = state.endTitle,
            color = Color.White,
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        if (state.detail.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = state.detail,
                color = Color.White.copy(alpha = 0.7f),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
        }
        if (lastDurationSeconds > 0) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "通话时长 ${formatCallDuration(lastDurationSeconds)}",
                color = Color.White.copy(alpha = 0.55f),
                style = MaterialTheme.typography.labelSmall,
            )
        }
        Spacer(Modifier.height(32.dp))
        Surface(
            onClick = onDismiss,
            shape = RoundedCornerShape(28.dp),
            color = Color.White.copy(alpha = 0.14f),
            contentColor = Color.White,
            modifier = Modifier.height(48.dp),
        ) {
            Box(Modifier.padding(horizontal = 32.dp), contentAlignment = Alignment.Center) {
                Text("关闭")
            }
        }
    }
}

@Composable
private fun CallHeader(state: CallState, subtitle: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = when (state.media) {
                CallMedia.Video -> "视频通话"
                CallMedia.Audio -> "语音通话"
            },
            color = Color.White.copy(alpha = 0.6f),
            style = MaterialTheme.typography.labelMedium,
        )
        Text(
            text = subtitle,
            color = Color.White.copy(alpha = 0.85f),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
private fun CallAvatar(name: String, size: androidx.compose.ui.unit.Dp) {
    Surface(
        shape = CircleShape,
        color = Color(0xFF2F6D5F),
        modifier = Modifier.size(size),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = name.take(1).ifBlank { "?" },
                color = Color.White,
                style = MaterialTheme.typography.displaySmall,
            )
        }
    }
}

@Composable
private fun ToggleControl(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        CallControl(
            icon = icon,
            label = label,
            container = if (active) Color.White else Color.White.copy(alpha = 0.16f),
            content = if (active) Color(0xFF0B1412) else Color.White,
            onClick = onClick,
        )
    }
}

@Composable
private fun CallControl(
    icon: ImageVector,
    label: String,
    container: Color,
    onClick: () -> Unit,
    content: Color = Color.White,
    size: androidx.compose.ui.unit.Dp = 60.dp,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = container,
            contentColor = content,
            modifier = Modifier.size(size),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    modifier = Modifier.size(size * 0.42f),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.8f),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

/**
 * Hosts a [SurfaceViewRenderer] for one video track. The renderer is attached
 * to the current [WebRtcEngine] and released with the composable.
 */
@Composable
private fun VideoSurface(engine: WebRtcEngine?, local: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    if (engine == null) {
        Box(modifier.background(Color.Black))
        return
    }
    val renderer = androidx.compose.runtime.remember(engine, local) {
        SurfaceViewRenderer(context)
    }
    DisposableEffect(engine, renderer, local) {
        if (local) engine.attachLocalRenderer(renderer) else engine.attachRemoteRenderer(renderer)
        onDispose {
            if (local) engine.detachLocalRenderer(renderer) else engine.detachRemoteRenderer(renderer)
            renderer.release()
        }
    }
    AndroidView(factory = { renderer }, modifier = modifier)
}
