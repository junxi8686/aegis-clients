// ── SHARED (phase 3 / S3-a) ─────────────────────────────────────────────────
// Moved here from android/app/src/main/java/com/aegis/chat/ui/anim/Motion.kt.
//
// Split on the one Android dependency the file had — "does the OS allow
// animations?":
//
//   Motion.readAnimationScale(Context)          → com.aegis.chat.platform.AnimScale
//   Motion.rememberSystemAnimationsEnabled()    → stays Android, moved verbatim to
//     (ContentObserver + Handler + Looper +          android/.../ui/anim/SystemAnimations.kt
//      Settings.Global.ANIMATOR_DURATION_SCALE)
//
// Everything else in the file (the token object, `LocalAnimationsEnabled`, the
// four `Modifier` motions, `rememberEnterProgress`, `motionItemModifier`) was
// already pure Compose runtime/foundation/animation-core.
//
// `LocalAnimationsEnabled` keeps its `true` default: a subtree rendered without
// the theme (preview, screenshot test, desktop) animates exactly as it did
// before, and the Android `ChatUiTheme` still provides the real value.
//
// Package unchanged (`com.aegis.chat.ui.anim`) → `Theme.kt`, `ChatScreens.kt`
// and `MainActivity.kt` keep their existing imports.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.ui.anim

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

// ---------------------------------------------------------------------------
// Motion tokens (MD3 motion + docs/design-guidelines.md §3).
//
//   * 小元件 100–200 ms，页面/容器 200–300 ms；
//   * 缓动标准 cubic-bezier(.2, 0, 0, 1)，加速 cubic-bezier(.4, 0, 1, 1)；
//   * 只动 transform / opacity；
//   * 系统「动画时长缩放 = 0」（开发者选项关动画、省电模式、无障碍要求）时
//     整个 App 跳过动效 —— 见 [LocalAnimationsEnabled]。
//
// Screens never hard-code a duration: they read these tokens, so one change
// here re-times the whole app and the acceptance checklist stays checkable.
// ---------------------------------------------------------------------------
object Motion {

    /** 页面进出（AnimatedContent）。 */
    const val Page = 240
    const val PageOut = 200

    /** 弹窗进场：scale 0.94 → 1 + fade。 */
    const val Dialog = 180

    /** 列表项：首次淡入 / 移动 / 移除。 */
    const val ItemFade = 180
    const val ItemPlacement = 220
    const val ItemFadeOut = 150

    /** 发送消息气泡：slideInVertically(24dp) + fade。 */
    const val Bubble = 200
    const val BubbleOffsetDp = 24

    /** 底部 tab 图标回弹 1 → 1.12 → 1。 */
    const val TabUp = 90
    const val TabDown = 120
    const val TabPeakScale = 1.12f

    /** 输入栏 `+` → `×` 旋转（45°）。 */
    const val AttachRotate = 200

    /** 图片/附件解码完成后淡入。 */
    const val ImageFade = 200

    /** 发送中 → 已发送 / 失败 的状态图标交叉淡入。 */
    const val StatusFade = 150

    /** 首屏列表逐项进场：每项延迟 40ms，最多 10 项（长列表不逐项延迟）。 */
    const val StaggerStep = 40
    const val StaggerMaxItems = 10
    const val StaggerOffsetDp = 8

    /** 骨架屏呼吸：alpha 0.4 ↔ 0.9，一个来回 1.2s。 */
    const val SkeletonHalfPeriod = 600
    const val SkeletonMinAlpha = 0.40f
    const val SkeletonMaxAlpha = 0.90f
    /** 系统关动画时的静态骨架透明度（不闪、不呼吸）。 */
    const val SkeletonStaticAlpha = 0.65f

    /** MD3 标准缓动 `cubic-bezier(.2, 0, 0, 1)`。 */
    val Standard: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** MD3 加速缓动 `cubic-bezier(.4, 0, 1, 1)`（仅用在退场）。 */
    val Accelerate: Easing = CubicBezierEasing(0.4f, 0f, 1f, 1f)
}

/**
 * Provided once by `ChatUiTheme`; `true` = animations run, `false` = every
 * animation in the app renders its end state immediately.
 *
 * The value itself is decided by the host: Android's
 * `ui/anim/SystemAnimations.kt` observes
 * `Settings.Global.ANIMATOR_DURATION_SCALE` (through
 * [com.aegis.chat.platform.AnimScale]) and provides the result. Common code only
 * reads this local, so the "skip all motion" rule stays one decision.
 */
val LocalAnimationsEnabled = compositionLocalOf { true }

/** Shorthand for [LocalAnimationsEnabled] in composables. */
@Composable
fun animationsEnabled(): Boolean = LocalAnimationsEnabled.current

/**
 * 0 → 1 entrance progress for one appearing element.
 *
 * [animate] is read once (when the element enters the composition): pass `true`
 * for things that are genuinely new (a bubble that was just sent), `false` for
 * rows that are merely scrolled into view, so scrolling never replays motion.
 * With animations switched off the value starts at 1 — the element is simply
 * there.
 */
@Composable
fun rememberEnterProgress(
    animate: Boolean,
    durationMillis: Int = Motion.Bubble,
): Animatable<Float, AnimationVector1D> {
    val enabled = animationsEnabled()
    val progress = remember {
        Animatable(if (animate && enabled) 0f else 1f)
    }
    LaunchedEffect(progress) {
        if (progress.value < 1f) {
            progress.animateTo(1f, tween(durationMillis, easing = Motion.Standard))
        }
    }
    return progress
}

/**
 * 弹窗进场：整块缩到 0.94 再放大到 1，同时淡入，180 ms。
 *
 * Apply to the `modifier` of a `Dialog`/`AlertDialog`: the modifier lands on the
 * dialog surface, so the whole card scales (never the text alone). When the
 * system turns animations off this returns the receiver unchanged.
 */
@Composable
fun Modifier.dialogEnterMotion(): Modifier {
    if (!animationsEnabled()) return this
    val progress = remember { Animatable(0f) }
    LaunchedEffect(progress) {
        progress.animateTo(1f, tween(Motion.Dialog, easing = Motion.Standard))
    }
    // Read inside graphicsLayer: the animation invalidates drawing only, so the
    // dialog content is not recomposed frame by frame.
    return this.graphicsLayer {
        val p = progress.value
        val scale = 0.94f + 0.06f * p
        scaleX = scale
        scaleY = scale
        alpha = p
    }
}

/**
 * `LazyColumn` item motion: fade in when it appears, animate moves, fade out
 * when removed (M3 keeps this at ~200 ms so long lists never feel sluggish).
 * Skipped entirely when the system asks for no animations.
 */
/**
 * 首屏列表进场：第 [index] 项 fadeIn + slideInVertically(8dp)，延迟 index×40 ms。
 *
 * 只对前 [Motion.StaggerMaxItems] 项生效 —— 长列表逐项延迟既拖慢首屏也浪费帧。
 * 调用方只在“首屏”那一刻传 true（见 Screens 的 staggerFirstFrame），滚动回来的
 * 行不会再播一次。系统关动画时原样返回。
 */
@Composable
fun Modifier.staggeredEnter(index: Int, offsetDp: Int = Motion.StaggerOffsetDp): Modifier {
    if (!animationsEnabled() || index >= Motion.StaggerMaxItems) return this
    val progress = remember { Animatable(0f) }
    LaunchedEffect(progress) {
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = Motion.ItemFade,
                delayMillis = index * Motion.StaggerStep,
                easing = Motion.Standard,
            ),
        )
    }
    return this.graphicsLayer {
        val p = progress.value
        alpha = p
        translationY = (1f - p) * offsetDp.dp.toPx()
    }
}

/**
 * 骨架屏呼吸：alpha 0.4 ↔ 0.9，1.2s 一个来回，只在加载态出现。
 * 无限循环动画只允许出现在加载骨架里（design-guidelines §3）；系统关动画时
 * 返回固定的静态层，不占用渲染循环。
 */
@Composable
fun Modifier.skeletonBreathing(): Modifier {
    if (!animationsEnabled()) return this.graphicsLayer { alpha = Motion.SkeletonStaticAlpha }
    val transition = rememberInfiniteTransition(label = "skeleton")
    val breath by transition.animateFloat(
        initialValue = Motion.SkeletonMinAlpha,
        targetValue = Motion.SkeletonMaxAlpha,
        animationSpec = infiniteRepeatable(
            animation = tween(Motion.SkeletonHalfPeriod, easing = Motion.Standard),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "skeleton-alpha",
    )
    return this.graphicsLayer { alpha = breath }
}

/** 图片/附件解码完成后淡入 200ms；[key] 变化时重新开始。 */
@Composable
fun Modifier.imageFadeIn(key: Any?): Modifier {
    if (!animationsEnabled()) return this
    val progress = remember(key) { Animatable(0f) }
    LaunchedEffect(progress) {
        progress.animateTo(1f, tween(Motion.ImageFade, easing = Motion.Standard))
    }
    return this.graphicsLayer { alpha = progress.value }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LazyItemScope.motionItemModifier(): Modifier {
    if (!animationsEnabled()) return Modifier
    return Modifier.animateItem(
        fadeInSpec = tween(Motion.ItemFade, easing = Motion.Standard),
        placementSpec = tween(Motion.ItemPlacement, easing = Motion.Standard),
        fadeOutSpec = tween(Motion.ItemFadeOut, easing = Motion.Accelerate),
    )
}
