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
import com.aegis.chat.ui.AdminScreen
import com.aegis.chat.ui.AdminStatsView
import com.aegis.chat.ui.ChatUiTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.time.Instant

/**
 * Task-42 screenshots: MD3 card dashboard, error banner keeping the last data,
 * skeleton while loading and the empty state.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "zh-rCN-w411dp-h891dp-xxhdpi")
class AdminDashboardTest {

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
        rule.mainClock.advanceTimeBy(900)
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

    private val stats = AdminStatsView(
        cpuPercent = 37.4,
        memoryPercent = 62.0,
        uptimeSeconds = 3 * 86_400L + 4 * 3_600L + 12 * 60L,
        users = 12,
        channels = 4,
        groups = 3,
        dms = 9,
        messages = 1234,
        storageBytes = 48L * 1024 * 1024 * 1024 / 10,
        retentionDays = 30,
        storageTotalBytes = 48L * 1024 * 1024 * 1024,
        onlineUsers = 5,
        latencyMs = 42,
    )

    private val updatedAt = Instant.parse("2026-10-26T12:34:56Z").toEpochMilli()

    @Test
    fun adminDashboard() = shot("51-admin-dashboard") {
        AdminScreen(
            onBack = {},
            stats = stats,
            loading = false,
            autoRefresh = true,
            lastUpdatedMillis = updatedAt,
        )
    }

    @Test
    fun adminErrorKeepsLastData() = shot("52-admin-error") {
        AdminScreen(
            onBack = {},
            stats = stats,
            loading = false,
            error = "连接服务器超时，请检查地址和网络后重试",
            autoRefresh = true,
            lastUpdatedMillis = updatedAt,
        )
    }

    @Test
    fun adminSkeleton() = shot("53-admin-skeleton") {
        AdminScreen(onBack = {}, stats = null, loading = true, autoRefresh = true)
    }

    @Test
    fun adminEmptyState() = shot("54-admin-empty") {
        AdminScreen(onBack = {}, stats = null, loading = false, autoRefresh = false)
    }
}
