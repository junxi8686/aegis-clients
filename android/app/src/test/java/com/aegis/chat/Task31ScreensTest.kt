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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aegis.chat.data.DemoData
import com.aegis.chat.data.Friend
import com.aegis.chat.ui.ChatUiTheme
import com.aegis.chat.ui.EditProfileScreen
import com.aegis.chat.ui.HomeActions
import com.aegis.chat.ui.HomeScreen
import com.aegis.chat.ui.HomeUiState
import com.aegis.chat.ui.ServersScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * Task-31 screenshots: server list refresh/latency layout, contacts with personal
 * QR + 5 recent friends + blocklist entry, Home back arrow / single scan entry,
 * the Telegram-style quick-actions sheet, editable nickname and the de-duplicated
 * settings entries.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "zh-rCN-w411dp-h891dp-xxhdpi")
class Task31ScreensTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun shot(
        name: String,
        action: (() -> Unit)? = null,
        content: @Composable () -> Unit,
    ) {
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

    private fun friend(index: Int, remark: String? = null) = Friend(
        id = "u_$index",
        name = "好友$index",
        status = if (index % 2 == 0) "好友 · 在线" else "好友",
        color = listOf(
            Color(0xFF006A67),
            Color(0xFF7D5260),
            Color(0xFF4B607C),
        )[index % 3],
        initial = "友",
        remark = remark.orEmpty(),
    )

    private fun homeState(
        friends: List<Friend> = emptyList(),
        blockedCount: Int = 0,
    ) = HomeUiState(
        serverName = "小明的服务器",
        serverAddress = "http://192.168.1.10:8080",
        nickname = "阿澈",
        userId = "u_1",
        isOwner = true,
        friends = friends,
        blockedCount = blockedCount,
        unreadTotal = 3,
        newFriendRequestCount = 2,
        rows = DemoData.homeRows,
    )

    @Test
    fun serversListWithRefresh() = shot("45-servers-refresh") {
        ServersScreen(
            servers = DemoData.servers,
            onAdd = {},
            onOpen = {},
            onSwitchAccount = {},
            onLeaveServer = {},
            onInvite = {},
            onServerSettings = {},
        )
    }

    @Test
    fun contactsRecentFriendsAndQr() = shot("46-contacts-recent") {
        HomeScreen(
            tab = 1,
            state = homeState(
                friends = (1..7).map { friend(it, if (it == 2) "同事" else null) },
                blockedCount = 2,
            ),
            actions = HomeActions(),
        )
    }

    @Test
    fun homeSingleScanAndBackArrow() = shot("47-home-topbar") {
        HomeScreen(tab = 0, state = homeState(), actions = HomeActions())
    }

    /** Quick-actions sheet entries (Telegram-style compose menu). */
    @Test
    fun quickActionsSheetShowsTelegramEntries() {
        rule.setContent {
            ChatUiTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    HomeScreen(tab = 0, state = homeState(), actions = HomeActions())
                }
            }
        }
        rule.onNodeWithContentDescription("新建").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("新建群聊").assertExists()
        rule.onNodeWithText("新建频道").assertExists()
        rule.onNodeWithText("加入群聊 / 频道").assertExists()
        rule.onNodeWithText("找好友").assertExists()
    }

    @Test
    fun editableNickname() = shot("49-edit-profile-nickname") {
        EditProfileScreen(
            nickname = "阿澈",
            bio = "自托管服务器管理员",
            onBack = {},
            onSave = { _, _ -> },
        )
    }

    @Test
    fun settingsDeduplicatedEntries() = shot("50-settings-entries") {
        HomeScreen(tab = 3, state = homeState(), actions = HomeActions())
    }
}
