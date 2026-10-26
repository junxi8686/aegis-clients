package com.aegis.chat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aegis.chat.data.Friend
import com.aegis.chat.data.Post
import com.aegis.chat.ui.ChatUiTheme
import com.aegis.chat.ui.FriendLocalPrefs
import com.aegis.chat.ui.FriendProfileScreen
import com.aegis.chat.ui.FriendSettingsScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * Task-20: friend detail page (remark / anonymous id / server / posts / message)
 * and the WeChat-style ⋮ friend settings page (remark, private chat, auto-delete,
 * share, block, delete). Also covers the local preference store.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "zh-rCN-w411dp-h891dp-xxhdpi")
class FriendSettingsTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val friend = Friend(
        id = "u_friend_1",
        name = "阿澈",
        status = "好友 · 在线",
        color = Color(0xFF006A67),
        initial = "阿",
        remark = "同事",
    )

    private val posts = listOf(
        Post(
            id = "p_1",
            text = "今天服务器又稳了一天 🎉",
            time = "昨天 18:20",
            imageColor = Color(0xFF9CF1EA),
            authorId = "u_friend_1",
            authorName = "阿澈",
        ),
        Post(
            id = "p_2",
            text = "把频道目录重新整理了一遍",
            time = "10-20",
            authorId = "u_friend_1",
            authorName = "阿澈",
        ),
    )

    private fun shot(name: String, content: @androidx.compose.runtime.Composable () -> Unit) {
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
        FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
        println("SCREENSHOT ${file.absolutePath} ${bitmap.width}x${bitmap.height}")
    }

    @Test
    fun friendProfileShowsRemarkIdServerAndPosts() = shot("39-friend-profile") {
        FriendProfileScreen(
            friend = friend,
            posts = posts,
            onBack = {},
            onMessage = {},
            onShare = {},
            serverName = "小明的服务器",
            onOpenSettings = {},
        )
    }

    @Test
    fun friendSettingsPage() = shot("44-friend-settings") {
        FriendSettingsScreen(
            friend = friend,
            remark = "同事",
            privateChat = true,
            autoDelete = "7 天",
            isBlocked = false,
            onBack = {},
            onSaveRemark = {},
            onTogglePrivateChat = {},
            onAutoDeleteChange = {},
            onShare = {},
            onBlock = {},
            onDeleteFriend = {},
        )
    }

    @Test
    fun settingsEntryIsHiddenForNonFriends() {
        rule.setContent {
            ChatUiTheme {
                FriendProfileScreen(
                    friend = friend,
                    posts = emptyList(),
                    onBack = {},
                    onMessage = {},
                    onShare = {},
                    onOpenSettings = null,
                )
            }
        }
        rule.onNodeWithContentDescription("好友设置").assertDoesNotExist()
    }

    @Test
    fun settingsEntryIsShownForFriends() {
        rule.setContent {
            ChatUiTheme {
                FriendProfileScreen(
                    friend = friend,
                    posts = emptyList(),
                    onBack = {},
                    onMessage = {},
                    onShare = {},
                    onOpenSettings = {},
                )
            }
        }
        rule.onNodeWithContentDescription("好友设置").assertExists()
    }

    @Test
    fun localPrefsPersistPerFriendAndCanBeCleared() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        try {
            FriendLocalPrefs.attach(context)
            FriendLocalPrefs.setPrivateChat(context, friend.name, true)
            FriendLocalPrefs.setAutoDelete(context, friend.name, "30 天")
            assertTrue(FriendLocalPrefs.privateChat(friend.name))
            assertEquals("30 天", FriendLocalPrefs.autoDelete(friend.name))
            // A different friend is unaffected.
            assertFalse(FriendLocalPrefs.privateChat("小林"))
            assertEquals(FriendLocalPrefs.AUTO_DELETE_OFF, FriendLocalPrefs.autoDelete("小林"))
        } finally {
            FriendLocalPrefs.clear(context, friend.name)
        }
        assertFalse(FriendLocalPrefs.privateChat(friend.name))
        assertEquals(FriendLocalPrefs.AUTO_DELETE_OFF, FriendLocalPrefs.autoDelete(friend.name))
    }
}
