// ── SHARED (phase 3 / S3-a) ─────────────────────────────────────────────────
// Moved here from android/app/src/main/java/com/aegis/chat/ui/Adaptive.kt
// verbatim (136 lines, 6 top-level declarations, level 0).
//
// Its own header already claimed "这个文件里没有一个 Android import"; verified:
// Compose runtime/foundation/layout + `Dp` only. The desktop client keeps its
// own `com.aegis.desktop.ui.SizeClass` until it switches to this file (S6).
//
// Package unchanged (`com.aegis.chat.ui`) → every call site
// (`LocalWidthClass`, `AdaptiveScope`, `widthClassFor`, `AdaptiveWidth`) resolves
// through the AAR with no import edit.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 自适应布局的唯一真相（task-37）：断点、宽度常量、宽度类。
 *
 * **这个文件里没有一个 Android import**（只有 Compose 通用能力 + kotlin），
 * 所以它能原样搬进以后的 `shared/commonMain`，桌面端直接引用同一份，
 * 不要再各写一套数字。平台专属的入口（LocalContext / Activity / 窗口回调）
 * 一概不在这里，也不需要：宽度用 `BoxWithConstraints` 量就够。
 *
 * 三档照 M3 window size class，和桌面端 `desktop/…/ui/ChatScreen.kt` 里的
 * `SizeClass`（600 / 840）保持同一套阈值：
 *
 * | 宽度 | 宽度类 | 形态 |
 * |------|--------|------|
 * | `< 600dp` | [WidthClass.Compact] | 底部 NavigationBar + 单栏（手机竖屏，原来的布局）|
 * | `600–839dp` | [WidthClass.Medium] | 左侧 NavigationRail + 单栏（平板竖屏、展开的折叠屏、手机横屏）|
 * | `≥ 840dp` | [WidthClass.Expanded] | 左侧 rail + 会话列表 320dp + 会话（平板横屏 / 桌面窗口）|
 */
enum class WidthClass {
    /** `< 600dp`：手机竖屏。底部导航条，单栏。 */
    Compact,

    /** `600–839dp`：平板竖屏 / 展开的折叠屏 / 手机横屏。左侧 rail，单栏。 */
    Medium,

    /** `≥ 840dp`：平板横屏 / 桌面窗口。左侧 rail，聊天页双栏。 */
    Expanded,
}

/**
 * 自适应布局的全部尺寸常量。纯 Kotlin：桌面端、安卓端、以后的 commonMain
 * 只认这一份，改一处两端一起变。
 */
object AdaptiveWidth {
    /** Compact → Medium 的分界。 */
    val CompactBreakpoint: Dp = 600.dp

    /** Medium → Expanded 的分界。 */
    val ExpandedBreakpoint: Dp = 840.dp

    /** 左侧导航 rail 宽度（桌面端 `NavigationRail` 同宽）。 */
    val RailWidth: Dp = 80.dp

    /**
     * Expanded 双栏时会话列表那一栏的宽度（桌面端 `ListPaneWidth` 同值，
     * 设计规范给的是 320–360dp）。
     */
    val ListPaneWidth: Dp = 320.dp

    /**
     * 一级页（设置 / 我的 / 通讯录）单栏时的最大内容宽度，超出的部分留白居中：
     * 宽屏上把手表盘铺满 1200dp 并不好读。
     */
    val ContentMaxWidth: Dp = 840.dp

    /** 通用外边距：rail、列表、内容统一 16dp。 */
    val Gutter: Dp = 16.dp
}

/** 纯函数：宽度 → 宽度类。可单测，不依赖 Compose。 */
fun widthClassFor(width: Dp): WidthClass = when {
    width < AdaptiveWidth.CompactBreakpoint -> WidthClass.Compact
    width < AdaptiveWidth.ExpandedBreakpoint -> WidthClass.Medium
    else -> WidthClass.Expanded
}

/**
 * 当前窗口（外壳）的宽度类。由 [AdaptiveScope] 在外壳根部提供一次，
 * 叶子组件直接 `LocalWidthClass.current` 读，不再各自测量。
 *
 * 默认 [WidthClass.Compact]：截图测试、`@Preview` 里没有外壳时拿到的就是
 * 原来的手机布局，旧测试因此不需要改。
 */
val LocalWidthClass = staticCompositionLocalOf { WidthClass.Compact }

/**
 * 自适应外壳：量一次可用宽度，把宽度类同时交给 [content] 和 [LocalWidthClass]。
 *
 * 用法（每个窗口只包一层，放在 Surface 里的最外层）：
 * ```
 * AdaptiveScope(Modifier.fillMaxSize()) { widthClass ->
 *     if (widthClass == WidthClass.Compact) { …底部导航条… }
 *     else { Row { MainNavigationRail(…); content } }
 * }
 * ```
 *
 * 只用 `BoxWithConstraints`：折叠屏展开、多窗口拖动、桌面端改窗口大小时，
 * 约束变了这里就重新算，不需要 Activity / Configuration / 窗口回调。
 */
@Composable
fun AdaptiveScope(
    modifier: Modifier = Modifier,
    content: @Composable (WidthClass) -> Unit,
) {
    BoxWithConstraints(modifier = modifier) {
        val widthClass = widthClassFor(maxWidth)
        CompositionLocalProvider(LocalWidthClass provides widthClass) {
            content(widthClass)
        }
    }
}

/**
 * 在自己的容器里量一次宽度类并记住它。
 *
 * 外壳已经用 [AdaptiveScope] 提供过一次时，叶子组件应该读 [LocalWidthClass]：
 * 这个函数量的是**自己所在容器**的宽度，放进对话框、抽屉、双栏里的一栏就会
 * 报那一栏的宽度类，不是窗口的。
 *
 * 实现说明（待编译验证点）：`BoxWithConstraints` 的 content 是 `Unit` 返回，
 * 拿不到返回值，所以用一个 remember 住的 state 把量到的类带出来；值没变时
 * 不写回，不会来回重组。它本身不占地方（没有子节点，量出来是 0×0），
 * `maxWidth` 拿到的是父容器给的可用宽度。
 */
@Composable
fun rememberWidthClass(): WidthClass {
    var measured by remember { mutableStateOf(WidthClass.Compact) }
    BoxWithConstraints {
        val next = widthClassFor(maxWidth)
        if (measured != next) measured = next
    }
    return measured
}
