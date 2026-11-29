package com.aegis.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aegis.desktop.call.CallController
import com.aegis.desktop.call.CallDevices
import com.aegis.desktop.call.CallMedia
import com.aegis.desktop.call.CallPhase
import com.aegis.desktop.call.CallState
import com.aegis.desktop.call.callEndTitle
import com.aegis.desktop.call.callStatusText
import com.aegis.desktop.call.formatCallDuration
import com.aegis.desktop.call.mediaLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import kotlin.math.min

/**
 * Full-window 1:1 call surface: incoming ring, dialing/connecting, the live
 * call (remote video + local self-view, mute / speaker / camera / hangup, a
 * timer and camera+microphone dropdowns) and the end card.
 *
 * A pure function of [CallController.state]; every button maps to one
 * controller action. Only MaterialTheme tokens are used, so the call window
 * follows the same accent/night mode as the rest of the app.
 */
@Composable
fun CallScreen(
    controller: CallController,
    state: CallState,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxSize()
            // Swallow clicks on the empty areas so the chat behind stays inert.
            .pointerInput(Unit) { detectTapGestures { } },
        color = MaterialTheme.colorScheme.surface,
    ) {
        when (state.phase) {
            CallPhase.Ringing -> IncomingPane(controller, state)
            CallPhase.Ended -> EndedPane(controller, state)
            else -> OngoingPane(controller, state)
        }
    }
}

// -- Incoming ---------------------------------------------------------------

@Composable
private fun IncomingPane(controller: CallController, state: CallState) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        InitialAvatar(state.peerName.ifBlank { "?" }, size = 96.dp)
        Spacer(Modifier.height(20.dp))
        Text(
            text = state.peerName.ifBlank { "未知来电" },
            style = MaterialTheme.typography.headlineSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "${mediaLabel(state.media)}来电",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(40.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Button(
                onClick = controller::rejectIncoming,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text("拒绝")
            }
            if (state.media == CallMedia.Video) {
                OutlinedButton(onClick = { controller.acceptIncoming(withVideo = false) }) {
                    Text("接听（语音）")
                }
                FilledTonalButton(onClick = { controller.acceptIncoming(withVideo = true) }) {
                    Text("接听视频")
                }
            } else {
                Button(onClick = { controller.acceptIncoming(withVideo = false) }) {
                    Text("接听")
                }
            }
        }
    }
}

// -- Ended ------------------------------------------------------------------

@Composable
private fun EndedPane(controller: CallController, state: CallState) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        InitialAvatar(state.peerName.ifBlank { "?" }, size = 72.dp)
        Spacer(Modifier.height(18.dp))
        Text(callEndTitle(state), style = MaterialTheme.typography.titleLarge)
        if (state.detail.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = state.detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (controller.lastDurationSeconds > 0) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = "通话时长 ${formatCallDuration(controller.lastDurationSeconds)}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(28.dp))
        FilledTonalButton(onClick = controller::dismissEnded) { Text("关闭") }
    }
}

// -- Ongoing ----------------------------------------------------------------

@Composable
private fun OngoingPane(controller: CallController, state: CallState) {
    var remoteFrame by remember { mutableStateOf<ImageBitmap?>(null) }
    var localFrame by remember { mutableStateOf<ImageBitmap?>(null) }

    DisposableEffect(controller) {
        controller.attachRenderers(
            remote = { width, height, rgba ->
                decodeFrame(width, height, rgba)?.let { remoteFrame = it }
            },
            local = { width, height, rgba ->
                decodeFrame(width, height, rgba)?.let { localFrame = it }
            },
        )
        onDispose { controller.attachRenderers(null) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        val showRemote = state.media == CallMedia.Video && remoteFrame != null
        if (showRemote) {
            Canvas(Modifier.fillMaxSize()) {
                val frame = remoteFrame ?: return@Canvas
                val fit = min(size.width / frame.width, size.height / frame.height)
                val dx = (size.width - frame.width * fit) / 2f
                val dy = (size.height - frame.height * fit) / 2f
                withTransform({
                    translate(dx, dy)
                    scale(fit, fit, Offset.Zero)
                }) {
                    drawImage(frame, filterQuality = FilterQuality.Low)
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                InitialAvatar(state.peerName.ifBlank { "?" }, size = 88.dp)
                Spacer(Modifier.height(14.dp))
                Text(state.peerName.ifBlank { "通话中" }, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (state.media == CallMedia.Video) "等待对方画面…" else callStatusText(state),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Peer name + timer, readable on top of video.
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 20.dp)
                .background(
                    MaterialTheme.colorScheme.scrim.copy(alpha = 0.38f),
                    RoundedCornerShape(16.dp),
                )
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = state.peerName.ifBlank { "通话中" },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.inverseOnSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (state.phase == CallPhase.Active) {
                    formatCallDuration(controller.elapsedSeconds)
                } else {
                    callStatusText(state)
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.inverseOnSurface,
            )
        }

        // Local self-view, top-right.
        val self = localFrame
        if (state.videoEnabled && self != null) {
            Canvas(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 16.dp, end = 16.dp)
                    .size(width = 160.dp, height = 120.dp)
                    .background(
                        MaterialTheme.colorScheme.surfaceContainerHigh,
                        RoundedCornerShape(12.dp),
                    )
                    .padding(2.dp),
            ) {
                val fit = min(size.width / self.width, size.height / self.height)
                val dx = (size.width - self.width * fit) / 2f
                val dy = (size.height - self.height * fit) / 2f
                withTransform({
                    translate(dx, dy)
                    scale(fit, fit, Offset.Zero)
                }) {
                    drawImage(self, filterQuality = FilterQuality.Low)
                }
            }
        }

        CallControls(
            controller = controller,
            state = state,
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
        )
    }
}

@Composable
private fun CallControls(
    controller: CallController,
    state: CallState,
    modifier: Modifier = Modifier,
) {
    var cameras by remember { mutableStateOf(emptyList<CallDevices.Entry>()) }
    var microphones by remember { mutableStateOf(emptyList<CallDevices.Entry>()) }
    var speakers by remember { mutableStateOf(emptyList<CallDevices.Entry>()) }

    LaunchedEffect(Unit) {
        val (cams, mics, outs) = withContext(Dispatchers.IO) {
            Triple(CallDevices.cameras(), CallDevices.microphones(), CallDevices.speakers())
        }
        cameras = cams
        microphones = mics
        speakers = outs
    }

    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.88f))
            .padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.media == CallMedia.Video) {
                DeviceMenu(
                    label = "摄像头",
                    selected = controller.devices.camera,
                    entries = cameras,
                    onSelect = controller::selectCamera,
                )
            }
            DeviceMenu(
                label = "麦克风",
                selected = controller.devices.microphone,
                entries = microphones,
                onSelect = controller::selectMicrophone,
            )
            DeviceMenu(
                label = "扬声器",
                selected = controller.devices.speaker,
                entries = speakers,
                onSelect = controller::selectSpeaker,
            )
        }

        Spacer(Modifier.height(10.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ToggleControl(
                active = state.muted,
                activeLabel = "取消静音",
                idleLabel = "静音",
                onClick = controller::toggleMute,
            )
            ToggleControl(
                active = !state.speakerOn,
                activeLabel = "打开扬声器",
                idleLabel = "扬声器",
                onClick = controller::toggleSpeaker,
            )
            if (state.media == CallMedia.Video) {
                ToggleControl(
                    active = !state.cameraEnabled,
                    activeLabel = "打开摄像头",
                    idleLabel = "关闭摄像头",
                    onClick = controller::toggleCamera,
                )
                OutlinedButton(onClick = controller::switchCamera) { Text("切换摄像头") }
            }
            Button(
                onClick = controller::hangup,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text("挂断")
            }
        }

        if (state.phase != CallPhase.Active) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = callStatusText(state),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ToggleControl(
    active: Boolean,
    activeLabel: String,
    idleLabel: String,
    onClick: () -> Unit,
) {
    if (active) {
        FilledTonalButton(onClick = onClick) { Text(activeLabel) }
    } else {
        OutlinedButton(onClick = onClick) { Text(idleLabel) }
    }
}

@Composable
private fun DeviceMenu(
    label: String,
    selected: String?,
    entries: List<CallDevices.Entry>,
    onSelect: (String?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val current = entries.firstOrNull { it.descriptor == selected }?.label ?: "系统默认"
    Box {
        TextButton(onClick = { expanded = true }, enabled = entries.isNotEmpty()) {
            Text(
                text = "$label：$current",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("系统默认") },
                onClick = {
                    onSelect(null)
                    expanded = false
                },
            )
            entries.forEach { entry ->
                DropdownMenuItem(
                    text = { Text(entry.label) },
                    onClick = {
                        onSelect(entry.descriptor)
                        expanded = false
                    },
                )
            }
        }
    }
}

/**
 * I420 -> RGBA already happened inside the engine (native converter); this only
 * wraps the pixels in a Skia image Compose can draw.
 */
private fun decodeFrame(width: Int, height: Int, rgba: ByteArray): ImageBitmap? = runCatching {
    val info = ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.OPAQUE)
    Image.makeRaster(info, rgba, width * 4).toComposeImageBitmap()
}.getOrNull()
