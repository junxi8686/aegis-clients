package com.aegis.chat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aegis.chat.data.DemoData
import com.aegis.chat.net.AdminSettings
import com.aegis.chat.ui.AboutScreen
import com.aegis.chat.ui.ChatUiTheme
import com.aegis.chat.ui.HomeActions
import com.aegis.chat.ui.HomeScreen
import com.aegis.chat.ui.HomeUiState
import com.aegis.chat.ui.MessageSkeletonList
import com.aegis.chat.ui.ServerSettingsScreen
import com.aegis.chat.ui.SkeletonList
import com.aegis.chat.ui.SkeletonPostCards
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * Task-37: server avatar settings, help/feedback + export-log entry, About with
 * the server version, the dismissible version-warning banner and the MD3
 * skeleton loading surfaces.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "zh-rCN-w411dp-h891dp-xxhdpi")
class Task37UiTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun shot(name: String, action: (() -> Unit)? = null, content: @Composable () -> Unit) {
        rule.setContent {
            ChatUiTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    content()
                }
            }
        }
        rule.waitForIdle()
        action?.invoke()
        rule.mainClock.advanceTimeBy(600)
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
        serverName = "小明的服务器",
        serverAddress = "https://8.163.40.39:8443",
        nickname = "阿澈",
        userId = "u_1",
        isOwner = true,
        rows = DemoData.homeRows,
        unreadTotal = 3,
    )

    private fun gradientBitmap(): android.graphics.Bitmap {
        val bitmap = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888)
        val paint = Paint().apply {
            shader = LinearGradient(
                0f, 0f, 160f, 160f,
                intArrayOf(0xFF006A67.toInt(), 0xFF4B607C.toInt()),
                null,
                Shader.TileMode.CLAMP,
            )
        }
        Canvas(bitmap).drawRect(0f, 0f, 160f, 160f, paint)
        return bitmap
    }

    @Test
    fun serverAvatarSettings() = shot("55-server-avatar-settings") {
        ServerSettingsScreen(
            onBack = {},
            onInvite = {},
            address = "https://8.163.40.39:8443",
            isOwner = true,
            settings = AdminSettings(
                name = "小明的服务器",
                memberCap = 20,
                registration = "open",
                inviteCode = "",
                retentionDays = 30,
            ),
            serverAvatar = gradientBitmap().asImageBitmap(),
            onUploadAvatar = {},
        )
    }

    @Test
    fun settingsHelpAndExportLog() = shot("56-settings-help") {
        HomeScreen(tab = 3, state = homeState(), actions = HomeActions())
    }

    @Test
    fun aboutShowsServerVersion() = shot("57-about-version") {
        AboutScreen(onBack = {}, serverVersion = "1.7.1", serverName = "小明的服务器")
    }

    @Test
    fun homeVersionWarningBanner() = shot("58-version-warning") {
        HomeScreen(
            tab = 0,
            state = homeState(),
            actions = HomeActions(),
            versionWarning = "服务器版本过低（1.2.0）：部分功能不可用，请让管理员升级服务器。",
        )
    }

    @Test
    fun loadingSkeletons() = shot("59-loading-skeletons") {
        Column(Modifier.fillMaxSize()) {
            SkeletonList(rows = 3)
            Spacer(Modifier.height(12.dp))
            MessageSkeletonList(count = 2)
            SkeletonPostCards(count = 1)
        }
    }

    @Test
    fun versionWarningCanBeDismissed() {
        var dismissed = false
        rule.setContent {
            ChatUiTheme {
                HomeScreen(
                    tab = 0,
                    state = homeState(),
                    actions = HomeActions(),
                    versionWarning = "服务器版本过低，请升级。",
                    onDismissVersionWarning = { dismissed = true },
                )
            }
        }
        rule.onNodeWithText("服务器版本过低，请升级。").assertExists()
        rule.onNodeWithContentDescription("关闭版本提示").performClick()
        rule.runOnIdle { assertTrue(dismissed) }
    }
}
