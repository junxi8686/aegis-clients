package com.aegis.chat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aegis.chat.data.DemoData
import com.aegis.chat.data.HomeRow
import com.aegis.chat.ui.ChatScreen
import com.aegis.chat.ui.ChatUiTheme
import com.aegis.chat.ui.CustomChatBackground
import com.aegis.chat.ui.HomeActions
import com.aegis.chat.ui.HomeScreen
import com.aegis.chat.ui.HomeUiState
import com.aegis.chat.ui.ThemeAccent
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * Screenshots for the theme/background work: the same screens rendered with
 * different accents and in dark mode, plus a chat page with a custom background
 * picture. Written to `app/screenshots` like ScreenshotTest.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "zh-rCN-w411dp-h891dp-xxhdpi")
class ThemeScreenshotTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun shot(
        name: String,
        accent: ThemeAccent = ThemeAccent.Teal,
        dark: Boolean = false,
        action: (() -> Unit)? = null,
        content: @Composable () -> Unit,
    ) {
        rule.setContent {
            ChatUiTheme(darkTheme = dark, accent = accent) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    content()
                }
            }
        }
        rule.waitForIdle()
        action?.invoke()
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
        FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
        println("SCREENSHOT ${file.absolutePath} ${bitmap.width}x${bitmap.height}")
    }

    private fun homeState() = HomeUiState(
        serverName = DemoData.serverName,
        nickname = DemoData.meName,
        userId = DemoData.meId,
        isOwner = true,
        rows = listOf(
            HomeRow(
                id = "unread-channel",
                channel = true,
                title = "综合",
                preview = "阿澈：这条消息还没读",
                time = "21:32",
                unread = 3,
                color = Color(0xFF006A67),
                initial = "综",
                lastMessageAtMillis = 300,
            ),
            HomeRow(
                id = "unread-dm",
                channel = false,
                title = "小林",
                preview = "明天开黑？",
                time = "21:30",
                unread = 12,
                color = Color(0xFF7D5260),
                initial = "林",
                kind = "dm",
                online = true,
                lastMessageAtMillis = 250,
            ),
            HomeRow(
                id = "muted-dm",
                channel = false,
                title = "路人甲",
                preview = "已免打扰的会话",
                time = "20:10",
                unread = 1,
                color = Color(0xFF4B607C),
                initial = "路",
                kind = "dm",
                muted = true,
                lastMessageAtMillis = 200,
            ),
            HomeRow(
                id = "read-channel",
                channel = true,
                title = "公告",
                preview = "本周六维护 10 分钟",
                time = "昨天",
                unread = 0,
                color = Color(0xFF006A67),
                initial = "公",
                lastMessageAtMillis = 100,
            ),
        ),
        unreadTotal = 16,
    )

    @Test
    fun homeUnreadBlue() = shot("33-home-unread-blue", accent = ThemeAccent.Blue) {
        HomeScreen(tab = 0, state = homeState(), actions = HomeActions())
    }

    @Test
    fun homeDarkPurple() = shot("34-home-dark-purple", accent = ThemeAccent.Purple, dark = true) {
        HomeScreen(tab = 0, state = homeState(), actions = HomeActions())
    }

    @Test
    fun settingsOrange() = shot("35-settings-orange", accent = ThemeAccent.Orange) {
        HomeScreen(tab = 3, state = homeState(), actions = HomeActions())
    }    @Test
    fun chatCustomBackground() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val png = gradientPng()
        runBlocking { CustomChatBackground.storeBytes(context, png) }
        try {
            shot("36-chat-custom-background", accent = ThemeAccent.Green) {
                ChatScreen(
                    title = "# 综合",
                    isChannel = true,
                    typing = false,
                    memberCount = 5,
                    onlineCount = 2,
                    messages = DemoData.messages,
                    input = "",
                    background = null,
                    roomId = "c1",
                    onInput = {},
                    onSend = {},
                    onBack = {},
                    onInvite = {},
                    animatedTyping = false,
                    onReachedBottom = {},
                )
            }
        } finally {
            runBlocking { CustomChatBackground.clearBackground(context) }
        }
    }

    private fun gradientPng(): ByteArray {
        val bitmap = Bitmap.createBitmap(320, 480, Bitmap.Config.ARGB_8888)
        val paint = Paint().apply {
            shader = LinearGradient(
                0f, 0f, 320f, 480f,
                intArrayOf(0xFF7D5260.toInt(), 0xFF006A67.toInt(), 0xFF4B607C.toInt()),
                null,
                Shader.TileMode.CLAMP,
            )
        }
        Canvas(bitmap).drawRect(0f, 0f, 320f, 480f, paint)
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }
}
