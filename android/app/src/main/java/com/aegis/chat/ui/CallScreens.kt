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
import androidx.compose.material.icons.filled.Person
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
import com.aegis.chat.call.callEndTitle
import com.aegis.chat.call.callLocalVideoBanner
import com.aegis.chat.call.callLocalVideoPreviewText
import com.aegis.chat.i18n.LocalStrings
import com.aegis.chat.call.WebRtcEngine
import com.aegis.chat.call.formatCallDuration
import kotlinx.coroutines.delay
import org.webrtc.SurfaceViewRenderer

// ---------------------------------------------------------------------------
// 通话媒体层色值 —— **语义色，不是品牌色**，所以刻意不取 colorScheme。
//
// 语音/视频通话是一块全屏深色媒体层：远端画面和白色控件必须压在近黑底上才
// 看得清，浅色主题下也一样（播放器、相机取景器同理）。下面三个值只描述这层
// 深色渐变底，不参与主题；界面其它地方（按钮、文字、图标）一律用
// MaterialTheme.colorScheme，本文件里剩下的 Color.White 也只是“媒体层上的内容
// 色”，同样属于这一层语义。
// ---------------------------------------------------------------------------
private val CallMediaBackdropTop = Color(0xFF0B1412)
private val CallMediaBackdropMiddle = Color(0xFF132A25)
private val CallMediaBackdropBottom = Color(0xFF09100E)

/** 深色媒体层上“已选中”控件的文字/图标色（与白色控件成对使用）。 */
private val CallMediaOnActiveControl = Color(0xFF0B1412)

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
                    listOf(CallMediaBackdropTop, CallMediaBackdropMiddle, CallMediaBackdropBottom),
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
    val s = LocalStrings.current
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
            subtitle = if (state.media == CallMedia.Video) {
                s.callIncomingVideo
            } else {
                s.callIncomingVoice
            },
        )
        Spacer(Modifier.weight(1f))
        CallAvatar(state.peerName, size = 132.dp)
        Spacer(Modifier.height(20.dp))
        Text(
            text = if (state.media == CallMedia.Video) s.callInviteVideo else s.callInviteVoice,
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
                label = s.groupReject,
                container = MaterialTheme.colorScheme.error,
                content = MaterialTheme.colorScheme.onError,
                onClick = onReject,
            )
            CallControl(
                icon = Icons.Filled.Call,
                label = s.callAnswer,
                container = MaterialTheme.colorScheme.primary,
                content = MaterialTheme.colorScheme.onPrimary,
                onClick = onAccept,
            )
        }
        Spacer(Modifier.height(32.dp))
        Text(
            if (state.media == CallMedia.Video) {
                s.callAcceptHintMicCamera
            } else {
                s.callAcceptHintMicOnly
            },
            color = Color.White.copy(alpha = 0.55f),
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun DialingCall(state: CallState, onHangup: () -> Unit) {
    val s = LocalStrings.current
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
            subtitle = if (state.media == CallMedia.Video) s.chatVideoCall else s.chatVoiceCall,
        )
        Spacer(Modifier.weight(1f))
        CallAvatar(state.peerName, size = 132.dp)
        Spacer(Modifier.height(20.dp))
        Text(
            text = when (state.phase) {
                CallPhase.Connecting -> s.callConnecting
                else -> s.callCalling
            },
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = s.callWaitingAnswer,
            color = Color.White.copy(alpha = 0.65f),
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.weight(1f))
        CallControl(
            icon = Icons.Filled.CallEnd,
            label = s.commonCancel,
            container = MaterialTheme.colorScheme.error,
            content = MaterialTheme.colorScheme.onError,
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
    val s = LocalStrings.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .padding(horizontal = 24.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(40.dp))
        CallHeader(state, subtitle = s.callInProgress)
        Spacer(Modifier.weight(1f))
        CallAvatar(state.peerName, size = 148.dp)
        Spacer(Modifier.height(24.dp))
        Text(
            text = state.peerName.ifBlank { s.callPeer },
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
                label = if (state.muted) s.callUnmuteMic else s.callMuteMic,
                active = state.muted,
                onClick = onToggleMute,
            )
            ToggleControl(
                icon = if (state.speakerOn) Icons.Filled.VolumeUp else Icons.Filled.VolumeOff,
                label = s.callSpeaker,
                active = state.speakerOn,
                onClick = onToggleSpeaker,
            )
            CallControl(
                icon = Icons.Filled.CallEnd,
                label = s.callHangUp,
                container = MaterialTheme.colorScheme.error,
                content = MaterialTheme.colorScheme.onError,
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
    val s = LocalStrings.current
    Box(Modifier.fillMaxSize()) {
        // Remote party, full screen. This keeps running when our own camera is
        // gone: the peer's video is still being received (requirement 5).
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
            CallHeader(state, subtitle = s.callInProgress)
            // Why the local picture is missing (no camera / no permission /
            // camera held by another app). Persistent, not a toast: the user may
            // be looking at the peer's video when it happens.
            if (state.localVideoIssue.isFailure) {
                LocalVideoIssueBanner(
                    text = s.callLocalVideoBanner(state.localVideoIssue),
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            // Local preview, top-right: camera, or a placeholder that never
            // renders a black rectangle.
            Box(
                Modifier
                    .align(Alignment.End)
                    .padding(top = 72.dp)
                    .size(width = 104.dp, height = 144.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
                    .background(Color.White.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center,
            ) {
                if (state.cameraEnabled && engine != null && !state.localVideoIssue.isFailure) {
                    VideoSurface(
                        engine = engine,
                        local = true,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    LocalPreviewPlaceholder(
                        text = s.callLocalVideoPreviewText(state),
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = state.peerName.ifBlank { s.callPeer },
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
                    label = if (state.muted) s.callUnmuteMic else s.callMuteMic,
                    active = state.muted,
                    onClick = onToggleMute,
                )
                ToggleControl(
                    icon = if (state.speakerOn) Icons.Filled.VolumeUp else Icons.Filled.VolumeOff,
                    label = s.callSpeaker,
                    active = state.speakerOn,
                    onClick = onToggleSpeaker,
                )
                ToggleControl(
                    icon = if (state.cameraEnabled) Icons.Filled.Videocam else Icons.Filled.VideocamOff,
                    label = if (state.cameraEnabled) s.callCameraOff else s.callCameraOn,
                    active = !state.cameraEnabled,
                    onClick = onToggleCamera,
                )
                ToggleControl(
                    icon = Icons.Filled.FlipCameraAndroid,
                    label = s.callFlipCamera,
                    active = false,
                    onClick = onSwitchCamera,
                )
                CallControl(
                    icon = Icons.Filled.CallEnd,
                    label = s.callHangUp,
                    container = MaterialTheme.colorScheme.error,
                    content = MaterialTheme.colorScheme.onError,
                    onClick = onHangup,
                    size = 60.dp,
                )
            }
        }
    }
}

@Composable
private fun EndedCall(state: CallState, onDismiss: () -> Unit, lastDurationSeconds: Long) {
    val s = LocalStrings.current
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
            text = s.callEndTitle(state),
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
                text = s.callDurationLabel(formatCallDuration(lastDurationSeconds)),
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
                Text(s.commonClose)
            }
        }
    }
}

@Composable
private fun CallHeader(state: CallState, subtitle: String) {
    val s = LocalStrings.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = when (state.media) {
                CallMedia.Video -> s.chatVideoCall
                CallMedia.Audio -> s.chatVoiceCall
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
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        modifier = Modifier.size(size),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = name.take(1).ifBlank { "?" },
                style = MaterialTheme.typography.displaySmall,
            )
        }
    }
}

/**
 * Why the self-view is missing, as a chip over the remote video.
 *
 * A toast disappears after two seconds while the user is watching the peer's
 * picture, so the reason also lives in the layout. It is *not* a "call changed to
 * voice" banner: the remote video is still there, only our camera is not.
 */
@Composable
private fun LocalVideoIssueBanner(text: String, modifier: Modifier = Modifier) {
    if (text.isBlank()) return
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color.White.copy(alpha = 0.16f),
        contentColor = Color.White,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.VideocamOff,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = text,
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
                textAlign = TextAlign.Start,
            )
        }
    }
}

/**
 * The self-view when there is no local picture (camera off, missing, busy or
 * denied): a person icon and one line instead of a black rectangle that reads as
 * "the call is broken".
 */
@Composable
private fun LocalPreviewPlaceholder(text: String) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.Filled.Person,
            contentDescription = text,
            tint = Color.White.copy(alpha = 0.8f),
            modifier = Modifier.size(34.dp),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = text,
            color = Color.White.copy(alpha = 0.8f),
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.Center,
        )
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
            content = if (active) CallMediaOnActiveControl else Color.White,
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
 *
 * Lifecycle rules that used to crash the call screen:
 *  - `init()` must run exactly once per renderer (the engine tracks this);
 *  - `release()` must run exactly once, on dispose, and never before the
 *    renderer has been detached from the track;
 *  - `addSink` after `release` throws, so a detach/release that races the call
 *    teardown must be swallowed instead of killing the process.
 * The [DisposableEffect] keyed on (engine, renderer, local) is what guarantees
 * "attach once / dispose once" across recompositions; the renderer itself is
 * remembered with the same key so a new engine never reuses a released view.
 *
 * Rotation/PiP: the Activity declares `configChanges` for orientation, so a
 * rotation does not recreate it; entering/exiting Picture-in-Picture does
 * recompose the screen, and that is where a double `release()` used to run
 * (dispose of the old effect + our own cleanup). The release below is guarded by
 * a per-renderer flag, so the second call is a no-op instead of a native call on
 * a freed surface.
 */
@Composable
private fun VideoSurface(engine: WebRtcEngine?, local: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    if (engine == null) {
        Box(modifier.background(Color.Black))
        return
    }
    val renderer = remember(engine, local) { SurfaceViewRenderer(context) }
    // One flag per renderer: "release() already ran", so it runs exactly once.
    val released = remember(renderer) { java.util.concurrent.atomic.AtomicBoolean(false) }
    DisposableEffect(engine, renderer, local) {
        // init + addSink happen once here; the engine ignores a repeated attach.
        runCatching {
            if (local) engine.attachLocalRenderer(renderer) else engine.attachRemoteRenderer(renderer)
        }
        onDispose {
            // Detach first: the sink must be off the track before the GL surface
            // goes away. Then release, at most once.
            runCatching {
                if (local) engine.detachLocalRenderer(renderer) else engine.detachRemoteRenderer(renderer)
            }
            if (released.compareAndSet(false, true)) {
                // The engine may already be released (call ended first): the
                // renderer still owns its GL surface and must free it itself.
                runCatching { renderer.release() }
            }
        }
    }
    AndroidView(factory = { renderer }, modifier = modifier)
}
