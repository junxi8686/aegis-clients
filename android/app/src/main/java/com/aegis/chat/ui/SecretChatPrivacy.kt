package com.aegis.chat.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.aegis.chat.log.AppLog
import com.aegis.chat.net.RoomDto
import org.json.JSONObject

// ---------------------------------------------------------------------------
// 私密聊天：本机策略/存储（SecretChatPrivacy）、屏幕状态 hub、设置区块。
// 窗口 FLAG_SECURE 与截屏回调见 `ui/SecureWindow.kt`；信息页见 `ui/SecretChatInfo.kt`。
//
// 私密聊天暂时下线（`SECRET_CHAT_VISIBLE = false`，见 `ui/SecretChatUi.kt`）：
// 这个文件里**没有**用户可见的开关，全是本机策略与状态判断，所以下线期间一行没改。
// 它对应的 UI（截屏保护开关）在 `SecretChatPrivacySection`（shared
// `ui/SecretChatInfo.kt`），唯一入口是聊天页 ⋮ 里的「私密聊天信息」，已在
// `ChatScreens.kt` 用 `if (SECRET_CHAT_VISIBLE)` 藏掉 → 那一屏现在打不开。
// 截图保护本身对老会话继续生效（`SecureWindow` 照读 `SecretChatScreenState`），
// 所以老私密聊天的屏幕照样是黑的——这是期望行为，不是残留入口。
// ---------------------------------------------------------------------------

/**
 * 私密聊天（`encryption == "e2ee"`）的截屏保护。
 *
 * 这段代码只承诺 Android 真正给得到的能力，别在这里加“绝对防截屏”的文案：
 *  - 能挡：系统截图、系统录屏、最近任务（Overview）缩略图 —— 靠
 *    `WindowManager.LayoutParams.FLAG_SECURE`；开着的时候截图会失败、录屏里
 *    这一块是黑的。
 *  - 挡不住：**用另一台手机拍屏幕**（物理上没有任何 API 能阻止）；
 *  - 桌面端（X11/Wayland）没有等价的窗口属性，那边只能提示，不能假装挡住了。
 *  - 检测截屏只有 Android 14（API 34）起才有官方回调 [Activity.ScreenCaptureCallback]；
 *    更早的系统不猜、也不假装检测得到，界面上如实写「此系统版本无法检测截屏」。
 */
object SecretChatPrivacy {

    /** WS 事件：我这边发生了截屏，服务端只转发给该房间的另一名成员（不落库）。 */
    const val SCREEN_CAPTURED = "screen_captured"

    private const val PREFS = "aegis_secret_chat"

    /**
     * Android 14 起才有 `registerScreenCaptureCallback`。
     *
     * 判断本体已随 `SecretChatPrivacySection` 搬进 shared（`ui/SecretChatInfo.kt`
     * 的 `canDetectScreenCapture()`，读 `PlatformInfo.sdkInt`）；这里保留只是为了
     * `SecureWindow` 和两个测试的调用点零改动，值完全等价。
     */
    fun canDetectCapture(): Boolean = canDetectScreenCapture()

    /** 本机兜底存储的 key：服务器 + 房间（同一台手机上可以连多个服务器）。 */
    fun scopeKey(serverId: String?, roomId: String?): String =
        "${serverId.orEmpty()}/${roomId.orEmpty()}"

    /**
     * 实际是否禁止截屏。优先级：
     * 1. [overrideValue]：用户刚点了开关、服务器还没回显时的乐观值（本机内存）；
     * 2. [RoomDto.screenProtected]：服务端权威值（对方改了也能同步过来）；
     * 3. [localChoice]：服务端还没有这个字段（0.1.x 旧后端）时的本机兜底；
     * 4. 都没有 → 私密聊天默认 **开**。
     *
     * 普通聊天（`encryption != "e2ee"`）永远返回 false：那里根本没有这个概念。
     */
    fun screenProtected(room: RoomDto?, overrideValue: Boolean?, localChoice: Boolean?): Boolean {
        if (room == null || !room.isE2ee) return false
        overrideValue?.let { return it }
        room.screenProtected?.let { return it }
        return localChoice ?: true
    }

    /** 本机上一次的选择；从没选过返回 null（和服务端「字段缺失」区分开）。 */
    fun storedChoice(context: Context, scope: String): Boolean? = runCatching {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.contains(scope)) null else prefs.getBoolean(scope, true)
    }.getOrNull()

    /** 记下本机选择（离线、旧后端时仍按它生效）。 */
    fun rememberChoice(context: Context, scope: String, value: Boolean) {
        runCatching {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(scope, value)
                .apply()
        }
    }

    /** 发给服务端的 WS 帧；没有服务器支持时对方收不到，本机不报错。 */
    fun captureFrame(roomId: String, atMillis: Long): JSONObject = JSONObject()
        // 客户端的 WS 帧统一用 `t` 作帧类型（call / key_request 都是）；`type` 保留给
        // 只认旧字段的服务端实现，两把键同值，服务端读哪把都能认出来。
        .put("t", SCREEN_CAPTURED)
        .put("type", SCREEN_CAPTURED)
        .put("roomId", roomId)
        .put("at", atMillis)
}

/**
 * 服务端刚推来的 `screen_protected`（进程级，会话写、界面读）。
 *
 * 为什么需要它：[SecretChatScreenState] 的乐观值（[SecretChatScreenState.choose]）
 * 只在「用户刚点、服务器还没回显」那一刻有效。对端改了这个开关时，服务端会广播
 * `screen_protected`；如果本机还压着一条旧的乐观值，对方的改动会被它盖掉，直到
 * Activity 重建——那正是「对方关了截屏保护，这边却还在挡」的 bug。
 *
 * 键只用 roomId：room id 是服务端生成的 UUID，跨服务器不会撞；会话（ChatSession）
 * 也拿不到宿主的 ServerStore id，掺进键里只会让两边永远对不上。
 */
object SecretChatScreenHub {

    private val values = mutableStateMapOf<String, Boolean>()

    /** 服务端权威值到达：覆盖旧的推送值，下一次 [SecretChatScreenState.effective] 即生效。 */
    fun publish(roomId: String, enabled: Boolean) {
        if (roomId.isBlank() || values[roomId] == enabled) return
        AppLog.event("SECURE", "screen_protected room=$roomId enabled=$enabled")
        values[roomId] = enabled
    }

    /** 用户在本机重新选择后，旧的推送值不该再压着它。 */
    fun clear(roomId: String) {
        values.remove(roomId)
    }

    /** 最近一次服务端推送的值；null = 还没收到过（按房间字段/本机兜底/默认值来）。 */
    fun value(roomId: String?): Boolean? = roomId?.let { values[it] }
}

/**
 * 一台（服务器 + 账号）会话内共享的截屏保护状态。
 *
 * [effective] 是唯一的真值来源，FLAG_SECURE 的 effect 和页面上的 Switch 都读它；
 * 用户点开关时先 [choose]（立刻生效，不等网络），服务器回显一致后 [confirm] 丢掉乐观值，
 * 之后对方改这个开关时也能通过服务器字段同步过来。
 *
 * 优先级：服务端 WS 推送（[SecretChatScreenHub]）> 本机乐观值 > [RoomDto.screenProtected]
 * > 本机兜底 > 私密聊天默认开。
 */
@Stable
class SecretChatScreenState internal constructor(
    private val context: Context,
    private val serverId: String,
) {
    private val overrides = mutableStateMapOf<String, Boolean>()

    fun scopeOf(roomId: String): String = SecretChatPrivacy.scopeKey(serverId, roomId)

    fun effective(room: RoomDto?): Boolean {
        if (room == null || !room.isE2ee) return false
        val id = room.id
        // 1) 服务端刚推的值最权威（对端刚改的开关，比本机旧乐观值更新）。
        SecretChatScreenHub.value(id)?.let { pushed -> return pushed }
        // 2) 本机乐观值（用户刚点）→ 3) 服务端房间字段 → 4) 本机兜底 → 5) 默认开。
        return SecretChatPrivacy.screenProtected(
            room = room,
            overrideValue = overrides[id],
            localChoice = SecretChatPrivacy.storedChoice(context, scopeOf(id)),
        )
    }

    /** 用户点了开关：立刻生效（离线也生效），同时记进本机兜底。 */
    fun choose(room: RoomDto, value: Boolean) {
        if (!room.isE2ee) return
        // 用户这一次点击比之前收到的推送更新：丢掉旧推送值，别让它压住。
        SecretChatScreenHub.clear(room.id)
        overrides[room.id] = value
        SecretChatPrivacy.rememberChoice(context, scopeOf(room.id), value)
    }

    /** 服务器回显和乐观值一致：交还给服务器（对方之后改了也能同步过来）。 */
    fun confirm(roomId: String, echoed: Boolean?) {
        if (echoed != null && overrides[roomId] == echoed) overrides.remove(roomId)
    }
}

@Composable
fun rememberSecretChatScreenState(serverId: String?): SecretChatScreenState {
    val context = LocalContext.current
    return remember(serverId) {
        SecretChatScreenState(context.applicationContext, serverId.orEmpty())
    }
}
