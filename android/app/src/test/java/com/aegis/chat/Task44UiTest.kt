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
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aegis.chat.data.Friend
import com.aegis.chat.net.AdminSettings
import com.aegis.chat.net.RoomMember
import com.aegis.chat.ui.AdminScreen
import com.aegis.chat.ui.AdminStatsView
import com.aegis.chat.ui.ChatUiTheme
import com.aegis.chat.ui.FriendProfileScreen
import com.aegis.chat.ui.FriendVerificationScreen
import com.aegis.chat.ui.HomeActions
import com.aegis.chat.ui.HomeScreen
import com.aegis.chat.ui.HomeUiState
import com.aegis.chat.ui.ServerSettingsScreen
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
 * Task-44: account deletion entry, owner transfer picker, deleted-account rows
 * and the removal of the duplicated "按昵称发送好友验证" entry.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "zh-rCN-w411dp-h891dp-xxhdpi")
class Task44UiTest {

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
        rule.mainClock.advanceTimeBy(700)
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

    private fun friend(id: String, name: String, remark: String = "") = Friend(
        id = id,
        name = name,
        status = "好友 · 在线",
        color = Color(0xFF006A67),
        initial = name.take(1),
        remark = remark,
        friendSinceMillis = 1_000L,
    )

    private fun homeState(deletedFriendIds: Set<String> = emptySet()) = HomeUiState(
        serverName = "小明的服务器",
        serverAddress = "http://192.168.1.10:8080",
        nickname = "阿澈",
        userId = "u_1",
        isOwner = true,
        friends = listOf(
            friend("u_2", "小明"),
            friend("u_3", "小红", "同事"),
            friend("u_4", "小刚"),
        ),
        deletedFriendIds = deletedFriendIds,
        unreadTotal = 3,
    )

    private val members = listOf(
        RoomMember(id = "u_1", nickname = "阿澈", role = RoomMember.ROLE_CREATOR),
        RoomMember(id = "u_2", nickname = "小明", role = RoomMember.ROLE_MEMBER),
        RoomMember(id = "u_3", nickname = "小红", role = RoomMember.ROLE_ADMIN),
    )

    private val adminStats = AdminStatsView(
        cpuPercent = 31.0,
        memoryPercent = 48.0,
        uptimeSeconds = 7_200,
        users = 12,
        channels = 4,
        groups = 3,
        dms = 9,
        messages = 1234,
        storageBytes = 1_000_000,
        retentionDays = 30,
    )

    private val serverSettings = AdminSettings(
        name = "小明的服务器",
        memberCap = 20,
        registration = "open",
        inviteCode = "",
        retentionDays = 30,
    )

    @Test
    fun settingsAccountSecuritySection() = shot("60-settings-account-security") {
        HomeScreen(tab = 3, state = homeState(), actions = HomeActions())
    }

    @Test
    fun serverSettingsTransferOwnerRow() = shot("61-server-settings-transfer") {
        ServerSettingsScreen(
            onBack = {},
            onInvite = {},
            address = "https://8.163.40.39:8443",
            isOwner = true,
            settings = serverSettings,
            members = members,
            onTransferServerOwner = {},
        )
    }

    @Test
    fun adminTransferOwnerRow() = shot("62-admin-transfer") {
        AdminScreen(
            onBack = {},
            stats = adminStats,
            members = members,
            onTransferServerOwner = {},
        )
    }

    @Test
    fun deletedFriendRowIsGreyAndInert() = shot("63-deleted-friend") {
        HomeScreen(
            tab = 1,
            state = homeState(deletedFriendIds = setOf("u_2")),
            actions = HomeActions(),
        )
    }

    @Test
    fun deletedFriendProfile() = shot("64-deleted-profile") {
        FriendProfileScreen(
            friend = friend("u_2", "小明"),
            posts = emptyList(),
            onBack = {},
            onMessage = {},
            onShare = {},
            deleted = true,
        )
    }

    @Test
    fun accountDeleteRowInvokesCallback() {
        var called = false
        rule.setContent {
            ChatUiTheme {
                HomeScreen(
                    tab = 3,
                    state = homeState(),
                    actions = HomeActions(onDeleteAccount = { called = true }),
                )
            }
        }
        rule.onNodeWithText("注销账号").assertExists()
        // 设置页比一屏高（新增了设备管理/备份/服务器生命周期等分区），这行现在在
        // 首屏之外；不先滚动到它，performClick 注入的点击落在视口外会被丢弃，
        // 回调自然不触发。performScrollTo 走 verticalScroll 的语义滚动。
        rule.onNodeWithText("注销账号").performScrollTo().performClick()
        rule.runOnIdle { assertTrue(called) }
    }

    @Test
    fun transferOwnerRowOnlyForOwner() {
        rule.setContent {
            ChatUiTheme {
                ServerSettingsScreen(
                    onBack = {},
                    onInvite = {},
                    isOwner = true,
                    settings = serverSettings,
                    members = members,
                    onTransferServerOwner = {},
                )
            }
        }
        rule.onNodeWithText("转让服主").assertExists()
    }

    @Test
    fun transferOwnerRowHiddenForMembers() {
        rule.setContent {
            ChatUiTheme {
                ServerSettingsScreen(
                    onBack = {},
                    onInvite = {},
                    isOwner = false,
                    settings = serverSettings,
                    members = members,
                    onTransferServerOwner = {},
                )
            }
        }
        rule.onNodeWithText("转让服主").assertDoesNotExist()
    }

    @Test
    fun friendVerificationHasNoDuplicateAddEntry() {
        rule.setContent {
            ChatUiTheme {
                FriendVerificationScreen(
                    incoming = emptyList(),
                    outgoing = emptyList(),
                    friends = emptyList(),
                    blocked = emptyList(),
                    busy = false,
                    error = null,
                    onBack = {},
                    onAccept = {},
                    onReject = {},
                    onDeleteFriend = {},
                    onBlock = {},
                    onUnblock = {},
                    onAddFriend = {},
                )
            }
        }
        rule.onNodeWithText("还没有新的好友验证").assertExists()
        rule.onNodeWithText("按昵称发送好友验证").assertDoesNotExist()
    }
}
