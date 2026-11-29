package com.aegis.chat

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aegis.chat.ui.ChatUiTheme
import com.aegis.chat.ui.SecretChatInfoScreen
import com.aegis.chat.ui.SecretChatPrivacy
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Android 13 及以下（API < 34）的降级表现：没有 `registerScreenCaptureCallback`，
 * 所以不监听、不假装检测得到，页面只留一行「此系统版本无法检测截屏」。
 *
 * Android 14 及以上的另一面见 [SecretChatPrivacyTest]。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "zh-rCN-w411dp-h891dp-xxhdpi")
class SecretChatPrivacyLegacyAndroidTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun olderAndroidHasNoScreenshotDetection() {
        assertFalse(SecretChatPrivacy.canDetectCapture())
    }

    @Test
    fun pageExplainsThatDetectionIsUnavailable() {
        rule.setContent {
            ChatUiTheme {
                SecretChatInfoScreen(
                    roomName = "小林",
                    screenProtected = false,
                    onBack = {},
                    onToggle = {},
                )
            }
        }
        rule.waitForIdle()
        // 关掉保护后：副文案照旧，但检测那行必须如实说做不到。
        rule.onNodeWithText("关闭后对方截图会收到提示（Android 14 及以上）").assertExists()
        rule.onNodeWithText("此系统版本无法检测截屏").assertExists()
    }
}
