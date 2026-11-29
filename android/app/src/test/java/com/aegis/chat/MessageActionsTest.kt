package com.aegis.chat

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aegis.chat.data.Message
import com.aegis.chat.ui.ChatScreen
import com.aegis.chat.ui.ChatUiTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Behaviour tests for the Telegram-style message actions. Screenshot tests
 * cannot capture ModalBottomSheet / AlertDialog windows (they live in their own
 * window), so the long-press menu and the delete options are verified through
 * the semantics tree here.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "zh-rCN-w411dp-h891dp-xxhdpi")
class MessageActionsTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val deleteCalls = mutableListOf<Pair<String, Boolean>>()

    private fun showChat(messages: List<Message>) {
        rule.setContent {
            ChatUiTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    ChatScreen(
                        title = "# 综合",
                        isChannel = true,
                        typing = false,
                        memberCount = 5,
                        onlineCount = 3,
                        messages = messages,
                        input = "",
                        onInput = {},
                        onSend = {},
                        onBack = {},
                        onInvite = {},
                        onDeleteMessage = { id, forEveryone -> deleteCalls += id to forEveryone },
                        animatedTyping = false,
                    )
                }
            }
        }
    }

    @Test
    fun longPressOpensMessageActions() {
        showChat(
            listOf(
                Message("m1", "阿澈", "你好", "21:00", senderColor = Color(0xFF006A67)),
            ),
        )
        rule.onNodeWithText("你好").performTouchInput { longClick() }

        rule.onNodeWithText("复制").assertExists()
        rule.onNodeWithText("回复").assertExists()
        rule.onNodeWithText("置顶").assertExists()
        rule.onNodeWithText("转发").assertExists()
        rule.onNodeWithText("删除").assertExists()
        // Other people's messages cannot be edited.
        rule.onNodeWithText("编辑").assertDoesNotExist()
    }

    @Test
    fun ownMessageOffersEditAndDeleteForEveryone() {
        showChat(
            listOf(
                Message("m1", text = "我的消息", time = "21:00", mine = true),
            ),
        )
        rule.onNodeWithText("我的消息").performTouchInput { longClick() }

        rule.onNodeWithText("编辑").assertExists()
        rule.onNodeWithText("删除").performClick()

        rule.onNodeWithText("仅为我删除").assertExists()
        // 0.1.x：自己的消息在撤回时限内（本地行 createdAtMillis = 0 视为刚发出），
        // 主操作按钮文案是「撤回」而不是「为所有人删除」；回调仍是
        // onDeleteMessage(id, forEveryone = true)。
        rule.onNodeWithText("撤回").assertExists()
        rule.onNodeWithText("撤回").performClick()

        org.junit.Assert.assertEquals(listOf("m1" to true), deleteCalls)
    }

    @Test
    fun otherMessageOnlyOffersDeleteForMe() {
        showChat(
            listOf(
                Message("m1", "阿澈", "别人的消息", "21:00", senderColor = Color(0xFF006A67)),
            ),
        )
        rule.onNodeWithText("别人的消息").performTouchInput { longClick() }
        rule.onNodeWithText("删除").performClick()

        rule.onNodeWithText("仅为我删除").assertExists()
        // 0.1.x：别人的消息仍渲染「为所有人删除」这一主按钮，但 enabled =
        // canDeleteAny || message.mine = false —— 断言「存在但不可点」而不是
        // 「不存在」（旧断言基于只有自己的消息才渲染该按钮的那版 UI）。
        rule.onNodeWithText("为所有人删除").assertExists()
        rule.onNodeWithText("为所有人删除").assertIsNotEnabled()

        rule.onNodeWithText("仅为我删除").performClick()
        org.junit.Assert.assertEquals(listOf("m1" to false), deleteCalls)
    }
}
