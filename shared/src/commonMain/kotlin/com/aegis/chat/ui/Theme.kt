// ── SHARED (phase 3 / S3-b) ─────────────────────────────────────────────────
// The **palette half** of `ui/Theme.kt` — 30 of that file's 33 top-level
// declarations, moved here unchanged (same package `com.aegis.chat.ui`, so no
// call site anywhere needs an import edit).
//
// Moved verbatim:
//   AppTypography · AppShapes
//   the 19 baseline colour constants (Blue*/Error*/TertiarySeed*/ScrimBaseline)
//   BlueBaselineLight · BlueBaselineDark · blueBaselineScheme()
//   InactiveAccountGrey · blendColors() · lightTint() · darkTint()
//   buildLightScheme() · buildDarkScheme()          ← legacy accent ramp helpers
//
// Kept in `android/.../ui/Theme.kt` (3 declarations — all of them host-bound):
//   ChatUiTheme        needs Activity / WindowCompat / ProvideStrings
//   DynamicColorPrefs  needs Context + SharedPreferences
//   isDynamicColorSupported()  was `Build.VERSION.SDK_INT >= S`; it now reads the
//                              shared `PlatformInfo.sdkInt` seam (same value)
//
// **One new declaration**: `appColorScheme()`. It is the old `when` block inside
// `ChatUiTheme` (Monet on → wallpaper palette, else blue baseline) turned into a
// shared function, and it is the single consumer of the
// `com.aegis.chat.platform.DynamicScheme` seam. The Android composable is now
// only *hosting* (system bar icon colours, locale wrapper, animation local);
// desktop gets the identical rule for free because its actual always returns
// `null` → blue baseline.
//
// Zero Android imports: `Color`, `ColorScheme`, `Typography`, `Shapes` and the
// `lightColorScheme` / `darkColorScheme` builders are Material 3 **common** API.
// `ThemeAccent` already lived here since S3-a (`ui/Appearance.kt`), which is why
// `buildLightScheme` / `buildDarkScheme` could come along — they are still the
// regression target of `android/app/src/test/.../ThemeAndUnreadTest.kt`.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.aegis.chat.platform.dynamicColorSchemeOrNull

/**
 * Material 3 default type scale. Screens use the semantic styles
 * (`titleLarge`, `bodyMedium`, `labelSmall`, …) instead of ad-hoc sizes.
 */
val AppTypography = Typography()

/**
 * Material 3 default shape family (4 / 8 / 12 / 16 / 28 dp). Cards use
 * [Shapes.large], list icon containers [Shapes.medium], sheets [Shapes.extraLarge].
 */
val AppShapes = Shapes()

// ---------------------------------------------------------------------------
// 蓝色基线 (blue baseline) — the fallback palette.
//
// Values are the Material 3 blue tonal ramps published with the blue baseline
// theme (the same family Android 12 uses before it reaches the wallpaper):
// primary/container are fixed by the spec, the rest are the matching M3 roles
// so text and icons keep ≥ 4.5:1 contrast in both modes.
// ---------------------------------------------------------------------------

private val BlueLightPrimary = Color(0xFF0B57D0)
private val BlueLightOnPrimary = Color(0xFFFFFFFF)
private val BlueLightPrimaryContainer = Color(0xFFD3E3FD)
private val BlueLightOnPrimaryContainer = Color(0xFF041E49)

private val BlueDarkPrimary = Color(0xFFA8C7FA)
private val BlueDarkOnPrimary = Color(0xFF062E6F)
private val BlueDarkPrimaryContainer = Color(0xFF0842A0)
private val BlueDarkOnPrimaryContainer = Color(0xFFD3E3FD)

/** Material 3 baseline *error* roles (red stays red under every palette). */
private val ErrorLight = Color(0xFFBA1A1A)
private val OnErrorLight = Color(0xFFFFFFFF)
private val ErrorContainerLight = Color(0xFFFFDAD6)
private val OnErrorContainerLight = Color(0xFF410002)
private val ErrorDark = Color(0xFFFFB4AB)
private val OnErrorDark = Color(0xFF690005)
private val ErrorContainerDark = Color(0xFF93000A)
private val OnErrorContainerDark = Color(0xFFFFDAD6)

/** Material 3 baseline *tertiary* seed (a dusty rose, kept for the old accents). */
private val TertiarySeedLight = Color(0xFF7D5260)
private val TertiarySeedDark = Color(0xFFFFB1C8)

/** Material 3 baseline scrim (black, 32% applied by components that need it). */
private val ScrimBaseline = Color(0xFF000000)

/**
 * 蓝色基线 · 浅色。Every role is spelled out (no derivation) so the palette is
 * auditable: `primaryContainer #D3E3FD` / `onPrimaryContainer #041E49` etc. are
 * the published M3 blue values, contrast-checked against their own pairs.
 */
private val BlueBaselineLight: ColorScheme = lightColorScheme(
    primary = BlueLightPrimary,
    onPrimary = BlueLightOnPrimary,
    primaryContainer = BlueLightPrimaryContainer,
    onPrimaryContainer = BlueLightOnPrimaryContainer,
    inversePrimary = BlueDarkPrimary,
    secondary = Color(0xFF545F71),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD8E2F8),
    onSecondaryContainer = Color(0xFF111C2B),
    tertiary = Color(0xFF6A5779),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF2DAFF),
    onTertiaryContainer = Color(0xFF25132F),
    error = ErrorLight,
    onError = OnErrorLight,
    errorContainer = ErrorContainerLight,
    onErrorContainer = OnErrorContainerLight,
    background = Color(0xFFF8F9FF),
    onBackground = Color(0xFF191C20),
    surface = Color(0xFFF8F9FF),
    onSurface = Color(0xFF191C20),
    surfaceVariant = Color(0xFFE0E2EC),
    onSurfaceVariant = Color(0xFF44474F),
    surfaceTint = BlueLightPrimary,
    inverseSurface = Color(0xFF2E3036),
    inverseOnSurface = Color(0xFFEFF0F7),
    outline = Color(0xFF74777F),
    outlineVariant = Color(0xFFC4C6D0),
    scrim = ScrimBaseline,
    surfaceBright = Color(0xFFF8F9FF),
    surfaceDim = Color(0xFFD8DAE0),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF2F3FA),
    surfaceContainer = Color(0xFFECEEF4),
    surfaceContainerHigh = Color(0xFFE6E8EE),
    surfaceContainerHighest = Color(0xFFE0E2EC),
)

/** 蓝色基线 · 深色（primary `#A8C7FA`，container `#0842A0`）。 */
private val BlueBaselineDark: ColorScheme = darkColorScheme(
    primary = BlueDarkPrimary,
    onPrimary = BlueDarkOnPrimary,
    primaryContainer = BlueDarkPrimaryContainer,
    onPrimaryContainer = BlueDarkOnPrimaryContainer,
    inversePrimary = BlueLightPrimary,
    secondary = Color(0xFFBFC6DC),
    onSecondary = Color(0xFF293042),
    secondaryContainer = Color(0xFF3F4759),
    onSecondaryContainer = Color(0xFFDBE2F9),
    tertiary = Color(0xFFD9B8E8),
    onTertiary = Color(0xFF3C2A47),
    tertiaryContainer = Color(0xFF533560),
    onTertiaryContainer = Color(0xFFF3D9FF),
    error = ErrorDark,
    onError = OnErrorDark,
    errorContainer = ErrorContainerDark,
    onErrorContainer = OnErrorContainerDark,
    background = Color(0xFF111318),
    onBackground = Color(0xFFE1E2E8),
    surface = Color(0xFF111318),
    onSurface = Color(0xFFE1E2E8),
    surfaceVariant = Color(0xFF44474F),
    onSurfaceVariant = Color(0xFFC4C6D0),
    surfaceTint = BlueDarkPrimary,
    inverseSurface = Color(0xFFE1E2E8),
    inverseOnSurface = Color(0xFF2E3036),
    outline = Color(0xFF8E9099),
    outlineVariant = Color(0xFF44474F),
    scrim = ScrimBaseline,
    surfaceBright = Color(0xFF37393F),
    surfaceDim = Color(0xFF111318),
    surfaceContainerLowest = Color(0xFF0C0E13),
    surfaceContainerLow = Color(0xFF191C20),
    surfaceContainer = Color(0xFF1D2024),
    surfaceContainerHigh = Color(0xFF282A2F),
    surfaceContainerHighest = Color(0xFF33353A),
)

/** The fallback scheme: `dark = true` for the dark baseline, else the light one. */
fun blueBaselineScheme(dark: Boolean): ColorScheme =
    if (dark) BlueBaselineDark else BlueBaselineLight

// ---------------------------------------------------------------------------
// 语义色 —— 刻意**不**取 colorScheme，因为它们描述的是“状态”，不是主题。
// ---------------------------------------------------------------------------

/**
 * 已注销 / 已删除的成员、好友、发送者用的中性灰。
 *
 * Why a fixed value instead of `onSurfaceVariant`: this colour encodes a state
 * ("这个账号已经不在这台服务器上了")。Under Monet it would otherwise pick up the
 * wallpaper hue and read like a normal member; a flat grey keeps "已注销" visually
 * distinct under every palette, both light and dark.
 */
val InactiveAccountGrey = Color(0xFF9E9E9E)

// ---------------------------------------------------------------------------
// Legacy accent ramp helpers.
//
// 主题色选择已取消（回退固定为蓝色基线），所以运行时不再走这些函数：它们按
// ThemeAccent 的色阶混合出整套 surface。保留是因为 ThemeAndUnreadTest /
// ThemeScreenshotTest 仍以它们为回归目标（对比度与配色渲染），删除会把测试
// 变成孤儿；函数本身不参与 App 的取色。
// ---------------------------------------------------------------------------

/** Linear blend: `fraction = 0` returns [base], `1` returns [other]. */
fun blendColors(base: Color, other: Color, fraction: Float): Color {
    val f = fraction.coerceIn(0f, 1f)
    return Color(
        red = base.red + (other.red - base.red) * f,
        green = base.green + (other.green - base.green) * f,
        blue = base.blue + (other.blue - base.blue) * f,
        alpha = 1f,
    )
}

/** Colour used for the accent's tonal "container" (light scheme). */
private fun lightTint(accent: ThemeAccent, whiteFraction: Float): Color =
    blendColors(accent.lightPrimaryContainer, Color.White, whiteFraction)

/** Colour used for the accent's tonal "container" (dark scheme). */
private fun darkTint(accent: ThemeAccent, blackFraction: Float): Color =
    blendColors(accent.darkPrimaryContainer, Color.Black, blackFraction)

/** Complete light scheme for [accent]; legacy, see the note above. */
fun buildLightScheme(accent: ThemeAccent): ColorScheme {
    val primary = accent.lightPrimary
    val container = accent.lightPrimaryContainer
    val onSurface = blendColors(primary, Color.Black, 0.88f)
    val background = lightTint(accent, 0.58f)
    val surface = lightTint(accent, 0.66f)
    val onSurfaceVariant = blendColors(primary, Color.Black, 0.58f)
    val surfaceContainer = lightTint(accent, 0.52f)
    val secondary = blendColors(primary, onSurface, 0.72f)
    val tertiary = blendColors(primary, TertiarySeedLight, 0.58f)
    val tertiaryContainer = blendColors(tertiary, Color.White, 0.84f)
    return lightColorScheme(
        primary = primary,
        onPrimary = accent.lightOnPrimary,
        primaryContainer = container,
        onPrimaryContainer = accent.lightOnPrimaryContainer,
        inversePrimary = accent.darkPrimary,
        secondary = secondary,
        onSecondary = blendColors(secondary, Color.White, 0.94f),
        secondaryContainer = blendColors(container, Color.White, 0.34f),
        onSecondaryContainer = blendColors(primary, Color.Black, 0.78f),
        tertiary = tertiary,
        onTertiary = Color.White,
        tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = blendColors(tertiary, Color.Black, 0.86f),
        error = ErrorLight,
        onError = OnErrorLight,
        errorContainer = ErrorContainerLight,
        onErrorContainer = OnErrorContainerLight,
        background = background,
        onBackground = onSurface,
        surface = surface,
        onSurface = onSurface,
        surfaceVariant = lightTint(accent, 0.26f),
        onSurfaceVariant = onSurfaceVariant,
        surfaceTint = primary,
        inverseSurface = onSurface,
        inverseOnSurface = background,
        outline = blendColors(onSurfaceVariant, background, 0.42f),
        outlineVariant = blendColors(onSurfaceVariant, background, 0.74f),
        scrim = ScrimBaseline,
        surfaceBright = lightTint(accent, 0.80f),
        surfaceDim = blendColors(surfaceContainer, onSurface, 0.08f),
        surfaceContainerLowest = lightTint(accent, 0.78f),
        surfaceContainerLow = lightTint(accent, 0.60f),
        surfaceContainer = surfaceContainer,
        surfaceContainerHigh = lightTint(accent, 0.44f),
        surfaceContainerHighest = lightTint(accent, 0.36f),
    )
}

/** Complete dark scheme for [accent]; legacy, see the note above. */
fun buildDarkScheme(accent: ThemeAccent): ColorScheme {
    val primary = accent.darkPrimary
    val container = accent.darkPrimaryContainer
    val onSurface = blendColors(primary, Color.White, 0.90f)
    val background = darkTint(accent, 0.64f)
    val surface = darkTint(accent, 0.55f)
    val onSurfaceVariant = blendColors(primary, Color.White, 0.68f)
    val secondary = blendColors(primary, Color.White, 0.30f)
    val tertiary = blendColors(primary, TertiarySeedDark, 0.70f)
    return darkColorScheme(
        primary = primary,
        onPrimary = accent.darkOnPrimary,
        primaryContainer = container,
        onPrimaryContainer = accent.darkOnPrimaryContainer,
        inversePrimary = accent.lightPrimary,
        secondary = secondary,
        onSecondary = background,
        secondaryContainer = blendColors(container, Color.Black, 0.30f),
        onSecondaryContainer = blendColors(primary, Color.White, 0.86f),
        tertiary = tertiary,
        onTertiary = background,
        tertiaryContainer = blendColors(tertiary, Color.Black, 0.56f),
        onTertiaryContainer = blendColors(tertiary, Color.White, 0.88f),
        error = ErrorDark,
        onError = OnErrorDark,
        errorContainer = ErrorContainerDark,
        onErrorContainer = OnErrorContainerDark,
        background = background,
        onBackground = onSurface,
        surface = surface,
        onSurface = onSurface,
        surfaceVariant = darkTint(accent, 0.34f),
        onSurfaceVariant = onSurfaceVariant,
        surfaceTint = primary,
        inverseSurface = onSurface,
        inverseOnSurface = background,
        outline = blendColors(onSurfaceVariant, background, 0.46f),
        outlineVariant = blendColors(onSurfaceVariant, background, 0.70f),
        scrim = ScrimBaseline,
        surfaceBright = darkTint(accent, 0.28f),
        surfaceDim = darkTint(accent, 0.70f),
        surfaceContainerLowest = darkTint(accent, 0.72f),
        surfaceContainerLow = darkTint(accent, 0.60f),
        surfaceContainer = darkTint(accent, 0.50f),
        surfaceContainerHigh = darkTint(accent, 0.42f),
        surfaceContainerHighest = darkTint(accent, 0.34f),
    )
}

// ---------------------------------------------------------------------------
// 取色决策（原 `ChatUiTheme` 里的 `when` 块）—— 现在只有这一处决定用哪套配色。
// ---------------------------------------------------------------------------

/**
 * The scheme the app renders with: the platform's wallpaper palette when
 * [dynamicColor] is on *and* the platform has one, else the blue baseline.
 *
 * Platform half is the `DynamicScheme` seam: [dynamicColorSchemeOrNull] returns
 * `null` below Android 12 (and always on desktop), which is exactly the old
 * `dynamicColor && isDynamicColorSupported()` guard — the baseline is what both
 * clients render, so an account looks the same everywhere.
 *
 * Deliberately **not** `remember`ed: the 莫奈 switch and the system dark mode have
 * to repaint the app on the very next recomposition.
 */
@Composable
fun appColorScheme(dark: Boolean, dynamicColor: Boolean): ColorScheme {
    val dynamic = if (dynamicColor) dynamicColorSchemeOrNull(dark) else null
    return dynamic ?: blueBaselineScheme(dark)
}
