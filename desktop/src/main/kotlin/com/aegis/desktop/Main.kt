package com.aegis.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.aegis.chat.platform.DesktopNotifier
import com.aegis.chat.platform.DesktopWindowController
import com.aegis.chat.platform.ProvideAppEnv
import com.aegis.chat.platform.rememberDesktopAppEnv
import com.aegis.desktop.ui.AegisTheme
import com.aegis.desktop.ui.LoginScreen
import com.aegis.desktop.ui.MainShell
import java.awt.Dimension

/**
 * Aegis desktop client entry point.
 *
 * One window, no multi-window: the adaptive scaffold inside decides between the
 * bottom bar (compact), the navigation rail (medium) and rail + dual pane
 * (expanded) as the window is resized.
 */
fun main() = application {
    val windowState = rememberWindowState(
        width = 1280.dp,
        height = 820.dp,
        position = WindowPosition(Alignment.Center),
    )
    val scope = rememberCoroutineScope()
    val state = remember { AppState(scope) }

    // ── 平台缝（phase 3 / S1 的缝，S2 在这里接线）──────────────────────────────
    // 桌面没有 application 级 Context，也没有 `install(...)` 要调：七个宿主接口
    // 的实现全都无状态或只依赖 XDG 路径，构造它们没有副作用（不动文件、不开设备），
    // 所以「先装不坏」。真正需要宿主句柄的只有两个，由这里持有并传进去：
    //  - `DesktopWindowController`：要等窗口存在才知道是哪个 `ComposeWindow`
    //    （下面 `desktopWindow.frame = window`）；`setSecureContent` 在桌面恒返回
    //    false（没有 FLAG_SECURE 等价物），界面据此如实显示，不假装受保护；
    //  - `DesktopNotifier`：toast 推 `DesktopNotifier.toasts`（SharedFlow），
    //    S6 的壳会把它灌进 SnackbarHost；现在先 `println` 留痕。
    val desktopNotifier = remember { DesktopNotifier() }
    val desktopWindow = remember { DesktopWindowController() }
    val appEnv = rememberDesktopAppEnv(notifier = desktopNotifier, window = desktopWindow)

    Window(
        onCloseRequest = ::exitApplication,
        state = windowState,
        title = "${APP_NAME} ${APP_VERSION}",
    ) {
        // Below 480dp the conversation becomes unusable; the guideline's
        // comfortable minimum (900x600) is the default window size instead of a
        // hard floor, so the Compact band stays reachable on small screens.
        LaunchedEffect(Unit) {
            window.minimumSize = Dimension(480, 560)
        }
        LaunchedEffect(Unit) { state.restoreSavedSession() }
        // `WindowController.setWindowTitle` / FLAG_SECURE 需要一个 Frame：窗口只有
        // 在这里才存在，所以第一个组合时把句柄交给控制器（窗口重建会重新赋一次）。
        LaunchedEffect(desktopWindow) { desktopWindow.frame = window }
        val systemDark = isSystemInDarkTheme()
        // 和 Android 的 `setContent { ProvideAppEnv(rememberAndroidAppEnv()) { … } }`
        // 对齐：整棵树只 provide 一次，桌面 UI 搬进 shared 之后读 `LocalAppEnv`
        // 就有实现（现在桌面壳还是自己的 Compose 代码，不读它，接上不会改变行为）。
        ProvideAppEnv(appEnv) {
            AegisTheme(darkTheme = state.isDark(systemDark), accent = state.activeAccent) {
                when (state.screen) {
                    AppScreen.Login -> LoginScreen(state)
                    AppScreen.Chat -> MainShell(state)
                }
            }
        }
    }
}
