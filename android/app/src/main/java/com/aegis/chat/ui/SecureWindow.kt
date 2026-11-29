package com.aegis.chat.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import com.aegis.chat.log.AppLog

// ---------------------------------------------------------------------------
// 窗口层：FLAG_SECURE 开关与 Android 14+ 截屏回调。这一层永远留在 Android。
// ---------------------------------------------------------------------------

/** 从 Compose 的 Context 逐层解包出宿主 Activity（预览/测试里可能没有）。 */
fun Context.hostActivityOrNull(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}

@Composable
fun rememberHostActivity(): Activity? {
    val context = LocalContext.current
    return remember(context) { context.hostActivityOrNull() }
}

/**
 * 私密聊天窗口保护：`enabled` 为真时给整个窗口加 [WindowManager.LayoutParams.FLAG_SECURE]，
 * 变假或离开组合时**清掉**（绝不能把整个 App 永久锁死）。
 *
 * 加/清时机：
 *  - 加：进入 `encryption == "e2ee"` 且开关为开的房间（含从会话列表直接点进来）；
 *  - 清：返回上一页、切到普通聊天/其他页面、用户把开关关掉、页面销毁。
 *  - 旋转 / 深色切换：MainActivity 声明了 `configChanges`，Activity 不重建，flag 保持不变；
 *    万一被系统重建（例如语言切换），这个 effect 会在新窗口上重新 +flag。
 *  - 进程进后台**不清**：最近任务缩略图也要挡住，所以不能在 onStop 里清。
 */
@Composable
fun SecureWindowEffect(activity: Activity?, enabled: Boolean) {
    DisposableEffect(activity, enabled) {
        val window = activity?.window
        if (window != null && enabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            AppLog.event("SECURE", "FLAG_SECURE on")
        }
        onDispose {
            if (window != null && enabled) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                AppLog.event("SECURE", "FLAG_SECURE off")
            }
        }
    }
}

/**
 * 关掉截屏保护时才需要监听：Android 14+ 用官方回调告诉对方“我截了屏”，
 * API < 34 什么也不做（界面上如实写「此系统版本无法检测截屏」）。
 *
 * 注意：窗口带 FLAG_SECURE 时系统不会回调（本来也截不了），所以 [enabled]
 * 应该在开关为**关闭**时才为真。
 */
@Composable
fun ScreenCaptureWatcher(activity: Activity?, enabled: Boolean, onCaptured: () -> Unit) {
    if (activity == null || !enabled) return
    if (!SecretChatPrivacy.canDetectCapture()) return
    ScreenCaptureWatcherApi34(activity, onCaptured)
}

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
@Composable
private fun ScreenCaptureWatcherApi34(activity: Activity, onCaptured: () -> Unit) {
    val latest = rememberUpdatedState(onCaptured)
    DisposableEffect(activity) {
        val callback = Activity.ScreenCaptureCallback { latest.value() }
        val registered = runCatching {
            activity.registerScreenCaptureCallback(activity.mainExecutor, callback)
        }.onFailure { error ->
            AppLog.exception("screen-capture register", error)
        }.isSuccess
        onDispose {
            if (registered) {
                runCatching { activity.unregisterScreenCaptureCallback(callback) }
            }
        }
    }
}
