// ── ANDROID HOST (phase 3 / S3-a) ───────────────────────────────────────────
// The only part of `ui/anim/Motion.kt` that could not follow the rest into
// `shared/src/commonMain`: the live `ContentObserver` on
// `Settings.Global.ANIMATOR_DURATION_SCALE`.
//
// Split on purpose:
//   • the *value* ("is the scale > 0?") belongs to the shared seam
//     `com.aegis.chat.platform.AnimScale.animationsEnabled()`, which performs the
//     identical `Settings.Global.getFloat(...)` read;
//   • the *live update* (register/unregister an observer through the composition's
//     `Context`, so flipping the developer switch applies without a restart) has
//     no seam and is inherently Android — it stays here.
//
// `ui/Theme.kt` calls [rememberSystemAnimationsEnabled] and provides
// `LocalAnimationsEnabled` (now in shared); every other file reads that local,
// so "skip all motion" is still one decision. Desktop can add a polling version
// of this function in S6 if it ever needs to react without a restart.
//
// **S2 已接线，兼容分支已删除。** S3-a 当时保留了一段
// `AndroidPlatform.appContextOrNull() ?: readAnimationScale(context)` 的兜底：
// 那时 `AndroidPlatform.install(...)` 全仓 0 调用点，只读 seam 会让
// fail-open 的 `true` 覆盖用户关掉的动画。现在 `MainActivity.onCreate` 的第一行
// （`super.onCreate` 之后）就调 `AndroidPlatform.install(this)`，seam 在 App 进程里
// 永远有 applicationContext，兜底分支成了死代码，故删除。
//
// 没有宿主的两条路（Compose 预览、Robolectric 截图测试直接调 `ChatUiTheme`）
// 仍然走 `AnimScale` 的 fail-open 分支得到 `true` —— 与接线前 `readAnimationScale`
// 在「读不到/没注册」时的返回值一致，测试行为不变。
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.ui.anim

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.aegis.chat.platform.AnimScale

/**
 * `true` while the system allows animations.
 *
 * The value comes from [AnimScale] (the shared seam), registered through a
 * [ContentObserver] so flipping the developer switch applies live, without a
 * restart (same requirement as the theme switch).
 */
@Composable
fun rememberSystemAnimationsEnabled(): Boolean {
    val context = LocalContext.current
    var enabled by remember(context) { mutableStateOf(AnimScale.animationsEnabled()) }
    DisposableEffect(context) {
        val resolver = context.contentResolver
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                enabled = AnimScale.animationsEnabled()
            }
        }
        resolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
            false,
            observer,
        )
        enabled = AnimScale.animationsEnabled()
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return enabled
}
