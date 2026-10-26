package com.aegis.chat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aegis.chat.call.CallDirection
import com.aegis.chat.call.CallEndReason
import com.aegis.chat.call.CallMedia
import com.aegis.chat.call.CallPhase
import com.aegis.chat.call.CallState
import com.aegis.chat.ui.CallOverlayScreen
import com.aegis.chat.ui.ChatUiTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * JVM screenshots of the call UI (incoming ringing, active audio, active video
 * without a real engine, ended/busy). The WebRTC surfaces need a device; here
 * the audio-only and avatar states are rendered so layout can be reviewed.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "zh-rCN-w411dp-h891dp-xxhdpi")
class CallScreenshotTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun shot(name: String, content: @Composable () -> Unit) {
        rule.setContent {
            ChatUiTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    content()
                }
            }
        }
        rule.waitForIdle()
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        val activity = rule.activity
        val metrics = activity.resources.displayMetrics
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val decor = activity.window.decorView
        decor.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        decor.layout(0, 0, width, height)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        decor.draw(Canvas(bitmap))
        val dir = File(System.getProperty("user.dir") ?: ".", "screenshots").apply { mkdirs() }
        val file = File(dir, "$name.png")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        println("SCREENSHOT ${file.absolutePath} ${bitmap.width}x${bitmap.height}")
    }

    @Composable
    private fun Call(state: CallState, elapsed: Long = 0L) {
        CallOverlayScreen(
            state = state,
            elapsedSeconds = elapsed,
            engine = null,
            onAccept = {},
            onReject = {},
            onHangup = {},
            onToggleMute = {},
            onToggleSpeaker = {},
            onToggleCamera = {},
            onSwitchCamera = {},
            onDismiss = {},
        )
    }

    @Test
    fun incomingVideoCall() = shot("40-call-incoming") {
        Call(
            CallState(
                phase = CallPhase.Ringing,
                callId = "call-demo-in",
                direction = CallDirection.Incoming,
                peerUserId = "u_demo",
                peerName = "小林",
                media = CallMedia.Video,
                speakerOn = true,
                cameraEnabled = true,
            ),
        )
    }

    @Test
    fun activeAudioCall() = shot("41-call-active-audio") {
        Call(
            CallState(
                phase = CallPhase.Active,
                callId = "call-demo-audio",
                direction = CallDirection.Outgoing,
                peerUserId = "u_demo",
                peerName = "小林",
                media = CallMedia.Audio,
                startedAtMillis = System.currentTimeMillis() - 65_000,
            ),
            elapsed = 65,
        )
    }

    @Test
    fun activeVideoCallWithoutEngine() = shot("42-call-active-video") {
        Call(
            CallState(
                phase = CallPhase.Active,
                callId = "call-demo-video",
                direction = CallDirection.Outgoing,
                peerUserId = "u_demo",
                peerName = "小林",
                media = CallMedia.Video,
                speakerOn = true,
                cameraEnabled = true,
                startedAtMillis = System.currentTimeMillis() - 12_000,
            ),
            elapsed = 12,
        )
    }

    @Test
    fun endedBusyCall() = shot("43-call-ended-busy") {
        Call(
            CallState(
                phase = CallPhase.Ended,
                callId = "call-demo-busy",
                direction = CallDirection.Outgoing,
                peerUserId = "u_demo",
                peerName = "小林",
                media = CallMedia.Audio,
                endReason = CallEndReason.Busy,
            ),
        )
    }
}
