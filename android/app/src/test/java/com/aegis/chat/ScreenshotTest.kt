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
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aegis.chat.data.DemoData
import com.aegis.chat.data.Message
import com.aegis.chat.data.OtherAccount
import com.aegis.chat.data.Post
import com.aegis.chat.net.AdminSettings
import com.aegis.chat.ui.AboutScreen
import com.aegis.chat.ui.AddFriendScreen
import com.aegis.chat.ui.AddServerScreen
import com.aegis.chat.ui.AdminScreen
import com.aegis.chat.ui.ArchiveScreen
import com.aegis.chat.ui.AuthScreen
import com.aegis.chat.ui.ChatBackground
import com.aegis.chat.ui.ChatBackgroundScreen
import com.aegis.chat.ui.ChatScreen
import com.aegis.chat.ui.ChatUiTheme
import com.aegis.chat.ui.DevicesScreen
import com.aegis.chat.ui.EditProfileScreen
import com.aegis.chat.ui.FriendProfileScreen
import com.aegis.chat.ui.HomeActions
import com.aegis.chat.ui.HomeScreen
import com.aegis.chat.ui.HomeUiState
import com.aegis.chat.ui.NotificationPrefs
import com.aegis.chat.ui.NotificationsScreen
import com.aegis.chat.ui.OtherAccountsScreen
import com.aegis.chat.ui.RecoveryScreen
import com.aegis.chat.ui.SearchScreen
import com.aegis.chat.ui.ServerSettingsScreen
import com.aegis.chat.ui.ServersScreen
import com.aegis.chat.ui.ThemeAccent
import com.aegis.chat.ui.ThemeColorsScreen
import com.aegis.chat.ui.VerifyServerScreen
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
 * Renders the real Compose screens on the JVM (Robolectric native graphics)
 * and writes PNGs, so the UI can be checked without an emulator or a phone.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "zh-rCN-w411dp-h891dp-xxhdpi")
class ScreenshotTest {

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
    private fun Home(tab: Int) {
        HomeScreen(
            tab = tab,
            state = HomeUiState(
                // DemoData stays test-only: production always passes real state.
                serverName = DemoData.serverName,
                nickname = DemoData.meName,
                isOwner = true,
                userId = DemoData.meId,
                rows = DemoData.homeRows,
                otherAccounts = listOf(
                    OtherAccount("s3", "a5", "开黑小队", "打野位", 3, Color(0xFF7D5260), "打"),
                    OtherAccount("s2", "a3", "摸鱼基地", "摸鱼王", 1, Color(0xFF4B607C), "摸"),
                ),
                friends = DemoData.friends,
                posts = listOf(
                    Post(
                        "p1",
                        "今天服务器又稳了一天 🎉",
                        "昨天 18:20",
                        imageColor = Color(0xFF9CF1EA),
                        authorId = DemoData.meId,
                        authorName = DemoData.meName,
                    ),
                    Post(
                        "p2",
                        "把频道目录重新整理了一遍",
                        "10-20",
                        authorName = "小林",
                    ),
                ),
                bio = "自托管服务器管理员",
                retentionDays = DemoData.retentionDays,
            ),
            actions = HomeActions(),
        )
    }

    @Composable
    private fun Chat(
        messages: List<Message>,
        typing: Boolean = false,
        replyTo: Message? = null,
    ) {
        ChatScreen(
            title = "# 综合",
            isChannel = true,
            typing = typing,
            memberCount = DemoData.memberCount,
            onlineCount = DemoData.onlineCount,
            messages = messages,
            input = "",
            background = null,
            roomId = "c1",
            replyTo = replyTo,
            onInput = {},
            onSend = {},
            onBack = {},
            onInvite = {},
            onDeleteMessage = { _, _ -> },
            animatedTyping = false,
        )
    }

    @Test
    fun servers() = shot("01-servers") {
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
    fun addServer() = shot("02-add-server") {
        AddServerScreen(onBack = {}, onConnect = {}, onScan = {})
    }

    @Test
    fun verifyServer() = shot("03-verify") {
        VerifyServerScreen(onBack = {}, onTrust = {})
    }

    @Test
    fun login() = shot("04-login") {
        AuthScreen(onBack = {}, onDone = {}, savedNickname = "阿澈")
    }

    @Test
    fun register() = shot(
        name = "05-register",
        action = { rule.onNodeWithText("注册").performClick() },
    ) {
        AuthScreen(onBack = {}, onDone = {})
    }

    @Test
    fun recovery() = shot("06-recovery") {
        RecoveryScreen(onBack = {}, onDone = {})
    }

    @Test
    fun home() = shot("07-home") {
        Home(0)
    }

    @Test
    fun contacts() = shot("08-contacts") {
        Home(1)
    }

    @Test
    fun me() = shot("09-me") {
        Home(2)
    }

    @Test
    fun settings() = shot("10-settings") {
        Home(3)
    }

    @Test
    fun chat() = shot("11-chat") {
        Chat(
            messages = DemoData.messages,
            typing = true,
        )
    }

    /** Reply quote + "已编辑" footer, with the pinned banner above the list. */
    @Test
    fun chatReply() = shot("26-chat-reply") {
        Chat(
            messages = listOf(
                Message(
                    "r1",
                    "阿澈",
                    "默认 30 天，服主能改",
                    "21:30",
                    senderColor = Color(0xFF006A67),
                    pinned = true,
                ),
                Message("r2", text = "理解，那我重要内容自己存一份", time = "21:31", mine = true, edited = true),
                Message(
                    "r3",
                    text = "那我把重要内容自己存一份",
                    time = "21:32",
                    mine = true,
                    replyToId = "r2",
                    replyToSender = "我",
                    replyToText = "理解，那我重要内容自己存一份",
                ),
            ),
        )
    }

    /** Two pins: banner shows the newest summary plus "2 条置顶". */
    @Test
    fun chatPinned() = shot("27-chat-pinned") {
        Chat(
            messages = listOf(
                Message("p1", "阿澈", "默认 30 天，服主能改", "21:30", senderColor = Color(0xFF006A67), pinned = true),
                Message("p2", "小林", "本周六维护 10 分钟", "21:31", senderColor = Color(0xFF7D5260), pinned = true),
                Message(
                    "p3",
                    "阿澈",
                    "客户端下周更新，转发一下",
                    "21:33",
                    senderColor = Color(0xFF006A67),
                    forwardedFrom = "小林",
                ),
            ),
        )
    }

    /** Forwarded marker: "转发自 小林" above the bubble text. */
    @Test
    fun chatForwarded() = shot("28-chat-forwarded") {
        Chat(
            messages = listOf(
                Message("f1", "小林", "我也刚扫码登录了，挺顺的", "21:33", senderColor = Color(0xFF7D5260)),
                Message(
                    "f2",
                    "阿澈",
                    "这个备份脚本挺好用，回头整理一份",
                    "21:34",
                    senderColor = Color(0xFF006A67),
                    forwardedFrom = "小林",
                ),
            ),
        )
    }

    @Test
    fun archive() = shot("12-archive") {
        ArchiveScreen(
            rows = DemoData.homeRows.take(2),
            onBack = {},
            onOpen = {},
            onUnarchive = {},
        )
    }

    @Test
    fun editProfile() = shot("13-edit-profile") {
        EditProfileScreen(
            nickname = "阿澈",
            bio = "自托管服务器管理员",
            onBack = {},
            onSave = { _, _ -> },
        )
    }

    @Test
    fun admin() = shot("14-admin") {
        AdminScreen(onBack = {})
    }

    @Test
    fun friendProfile() = shot("25-friend-profile") {
        FriendProfileScreen(
            friend = DemoData.friends.first(),
            posts = DemoData.friendPosts[DemoData.friends.first().id].orEmpty(),
            onBack = {},
            onMessage = {},
            onShare = {},
        )
    }

    @Test
    fun devices() = shot("15-devices") {
        DevicesScreen(onBack = {}, devices = DemoData.devices.map { it.copy(current = it.id == "v1", detail = "最近活跃：刚刚") })
    }

    @Test
    fun about() = shot("16-about") {
        AboutScreen(onBack = {})
    }

    @Test
    fun notifications() = shot("17-notifications") {
        NotificationsScreen(prefs = NotificationPrefs(), onChange = {}, onBack = {})
    }

    @Test
    fun chatBackground() = shot("18-chat-background") {
        ChatBackgroundScreen(selected = ChatBackground.Default, onSelect = {}, onBack = {})
    }

    @Test
    fun themeColors() = shot("19-theme-colors") {
        ThemeColorsScreen(
            selected = ThemeAccent.Teal,
            monet = false,
            onToggleMonet = {},
            onSelect = {},
            onBack = {},
        )
    }

    @Test
    fun otherAccounts() = shot("23-other-accounts") {
        OtherAccountsScreen(
            accounts = listOf(
                OtherAccount("s3", "a5", "开黑小队", "打野位", 3, Color(0xFF7D5260), "打"),
                OtherAccount("s2", "a3", "摸鱼基地", "摸鱼王", 1, Color(0xFF4B607C), "摸"),
            ),
            notify = true,
            onToggleNotify = {},
            onSwitch = {},
            onBack = {},
        )
    }

    @Test
    fun search() = shot("20-search") {
        SearchScreen(rows = DemoData.homeRows, onBack = {}, onOpenRow = {})
    }

    @Test
    fun serverSettings() = shot("24-server-settings") {
        ServerSettingsScreen(
            onBack = {},
            onInvite = {},
            onOpenAdmin = {},
            address = "http://8.163.40.39:8080",
            isOwner = true,
            settings = AdminSettings(
                name = "小明的服务器",
                memberCap = 20,
                registration = "invite",
                inviteCode = "X7K-2Q9",
                retentionDays = 30,
            ),
        )
    }

    /** Attachment message bubble: an image rendered from locally held bytes. */
    @Test
    fun chatImage() = shot("31-chat-image") {
        Chat(
            messages = listOf(
                Message(
                    id = "img-1",
                    text = "",
                    time = "21:40",
                    mine = true,
                    kind = "image",
                    localImageBytes = tinyPng(),
                ),
                Message("img-2", "小林", "这张图收到啦", "21:41", senderColor = Color(0xFF7D5260)),
            ),
        )
    }

    /** Feed of real posts: author row, image placeholder and archive marker. */
    @Test
    fun postFeed() = shot("32-post-feed") {
        Home(2)
    }

    private fun tinyPng(): ByteArray {
        val bitmap = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawColor(android.graphics.Color.parseColor("#7D5260"))
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }
}
