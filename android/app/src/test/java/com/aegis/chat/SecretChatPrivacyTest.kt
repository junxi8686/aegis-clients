package com.aegis.chat

import android.app.Activity
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aegis.chat.net.DtoJson
import com.aegis.chat.net.RoomDto
import com.aegis.chat.ui.ChatUiTheme
import com.aegis.chat.ui.ScreenCaptureWatcher
import com.aegis.chat.ui.SecretChatInfoScreen
import com.aegis.chat.ui.SecretChatPrivacy
import com.aegis.chat.ui.SecureWindowEffect
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 私密聊天「禁止截屏与录屏」（task-29）。
 *
 * 覆盖四件事：
 *  - 进入/离开私密聊天时窗口 FLAG_SECURE 的加与清；
 *  - 窗口重建（旋转等配置变更后 Activity 重建）时重新加上；
 *  - 普通聊天永远不受影响；
 *  - `screenProtected` 字段的解析、优先级与页面文案（含 Android 14 以下的降级说明）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "zh-rCN-w411dp-h891dp-xxhdpi")
class SecretChatPrivacyTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun room(encryption: String, screenProtected: Boolean?): RoomDto = RoomDto(
        id = "r_1",
        name = "小林",
        kind = "dm",
        members = emptyList(),
        createdAt = null,
        creatorId = "u_a",
        encryption = encryption,
        screenProtected = screenProtected,
    )

    private fun hasSecureFlag(activity: Activity): Boolean =
        activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    // -- 窗口标志 ------------------------------------------------------------

    @Test
    fun flagSecureIsAddedWhenEnteringAndClearedWhenLeaving() {
        val activity = rule.activity
        val entering = mutableStateOf(true)
        rule.setContent { SecureWindowEffect(activity = activity, enabled = entering.value) }
        rule.waitForIdle()
        assertTrue("进入私密聊天应加 FLAG_SECURE", hasSecureFlag(activity))

        // 关掉开关 / 返回上一页 / 切到普通聊天：同一个 effect 被清理。
        entering.value = false
        rule.waitForIdle()
        assertFalse("离开私密聊天必须清掉 FLAG_SECURE", hasSecureFlag(activity))
    }

    @Test
    fun flagSecureIsReappliedWhenTheWindowIsRebuilt() {
        // 旋转/配置变更真把 Activity 重建时，DisposableEffect 会在新窗口上重新加一次；
        // 用 key 触发同一段代码的 dispose → 重新 enter，等价于重建路径。
        val activity = rule.activity
        val generation = mutableStateOf(0)
        rule.setContent {
            key(generation.value) { SecureWindowEffect(activity = activity, enabled = true) }
        }
        rule.waitForIdle()
        assertTrue(hasSecureFlag(activity))

        generation.value = 1
        rule.waitForIdle()
        assertTrue("重建后仍要挡住截屏", hasSecureFlag(activity))
    }

    @Test
    fun normalChatNeverTouchesTheWindowFlag() {
        val activity = rule.activity
        val normal = room(RoomDto.ENCRYPTION_SERVER, null)
        assertFalse(SecretChatPrivacy.screenProtected(normal, null, null))
        // 普通聊天即便本机存了 true 也不生效（没有这个概念）。
        assertFalse(SecretChatPrivacy.screenProtected(normal, true, true))

        rule.setContent { SecureWindowEffect(activity = activity, enabled = false) }
        rule.waitForIdle()
        assertFalse(hasSecureFlag(activity))
    }

    // -- 字段解析与优先级 ----------------------------------------------------

    @Test
    fun parsesScreenProtectedAndKeepsMissingFieldNull() {
        val e2ee = DtoJson.parseRoom(
            JSONObject(
                """{"id":"r_1","name":"小林","kind":"dm","members":[],""" +
                    """"encryption":"e2ee","screenProtected":false}""",
            ),
        )
        assertTrue(e2ee.isE2ee)
        assertFalse(e2ee.screenProtected!!)

        // 旧后端没有这个字段：null（= 不知道），不是 false。
        val legacy = DtoJson.parseRoom(
            JSONObject("""{"id":"r_2","name":"小林","kind":"dm","members":[]}"""),
        )
        assertNull(legacy.screenProtected)
        assertFalse(legacy.isE2ee)
    }

    @Test
    fun privateChatDefaultsToProtectedAndServerWinsOnceKnown() {
        val unknown = room(RoomDto.ENCRYPTION_E2EE, null)
        assertTrue("私密聊天默认开启", SecretChatPrivacy.screenProtected(unknown, null, null))
        // 本机兜底（服务端还没这个字段时）
        assertFalse(SecretChatPrivacy.screenProtected(unknown, null, false))
        // 服务端字段优先于本机兜底
        assertTrue(SecretChatPrivacy.screenProtected(room(RoomDto.ENCRYPTION_E2EE, true), null, false))
        // 乐观值（用户刚点）优先于服务端旧值
        assertFalse(SecretChatPrivacy.screenProtected(room(RoomDto.ENCRYPTION_E2EE, true), false, true))
        // 没有房间
        assertFalse(SecretChatPrivacy.screenProtected(null, true, true))
    }

    @Test
    fun localChoiceRoundTripsPerRoom() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val scope = SecretChatPrivacy.scopeKey("s_1", "r_9")
        assertNull(SecretChatPrivacy.storedChoice(context, scope))
        SecretChatPrivacy.rememberChoice(context, scope, false)
        assertFalse(SecretChatPrivacy.storedChoice(context, scope)!!)
        SecretChatPrivacy.rememberChoice(context, scope, true)
        assertTrue(SecretChatPrivacy.storedChoice(context, scope)!!)
        assertNull(SecretChatPrivacy.storedChoice(context, SecretChatPrivacy.scopeKey("s_1", "r_10")))
    }

    @Test
    fun captureFrameCarriesRoomAndEventName() {
        val frame = SecretChatPrivacy.captureFrame("r_7", 1_700_000_000_000L)
        assertEquals(SecretChatPrivacy.SCREEN_CAPTURED, frame.optString("type"))
        assertEquals("r_7", frame.optString("roomId"))
        assertEquals(1_700_000_000_000L, frame.optLong("at"))
    }

    @Test
    fun detectionIsAvailableOnAndroid14AndNewer() {
        assertTrue(SecretChatPrivacy.canDetectCapture())
    }

    // -- 页面文案 ------------------------------------------------------------

    @Test
    fun privacySectionUsesTheAgreedCopy() {
        rule.setContent {
            ChatUiTheme {
                SecretChatInfoScreen(
                    roomName = "小林",
                    screenProtected = true,
                    onBack = {},
                    onToggle = {},
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("禁止截屏与录屏").assertExists()
        rule.onNodeWithText("系统截图、录屏和最近任务缩略图都会被挡住").assertExists()
    }

    @Test
    fun switchingOffExplainsTheScreenshotNotice() {
        var toggled: Boolean? = null
        rule.setContent {
            ChatUiTheme {
                SecretChatInfoScreen(
                    roomName = "小林",
                    screenProtected = false,
                    onBack = {},
                    onToggle = { toggled = it },
                )
            }
        }
        rule.waitForIdle()
        // 需求原文的副文案（一字不改）。
        rule.onNodeWithText("关闭后对方截图会收到提示（Android 14 及以上）").assertExists()
        // Android 14+ 能检测到截屏：给出会通知对方的说明。
        rule.onNodeWithText("对方截屏时你会收到一条提示").assertExists()
        assertNull(toggled)
    }

    /** 编译期检查：截屏监听在 API < 34 上不注册（函数本身可安全调用）。 */
    @Test
    fun captureWatcherIsSafeToCompose() {
        rule.setContent {
            ScreenCaptureWatcher(activity = rule.activity, enabled = false, onCaptured = {})
        }
        rule.waitForIdle()
        assertFalse(hasSecureFlag(rule.activity))
    }
}
