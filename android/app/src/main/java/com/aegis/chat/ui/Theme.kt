package com.aegis.chat.ui

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

// ---------------------------------------------------------------------------
// Material 3 colour scheme derived from the chosen accent.
//
// Every *surface-ish* role (background / surface / all surfaceContainer levels
// / surfaceVariant / outline) is generated from the accent's tonal colours, so
// switching the theme accent really repaints the whole app: page background,
// top app bars, the bottom navigation bar, settings/profile/contacts pages and
// the default chat background. Previously only primary/secondary were swapped
// and the hard-coded teal-tinted surfaces stayed behind — that is the bug this
// file fixes.
//
// Text/icon roles are blended towards black (light scheme) or white (dark
// scheme) and contrast-verified by ThemeColorTest.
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

/** Complete light scheme for [accent]; all background roles follow the accent. */
fun buildLightScheme(accent: ThemeAccent): ColorScheme {
    val primary = accent.lightPrimary
    val container = accent.lightPrimaryContainer
    val onSurface = blendColors(primary, Color.Black, 0.88f)
    val background = lightTint(accent, 0.58f)
    val surface = lightTint(accent, 0.66f)
    val onSurfaceVariant = blendColors(primary, Color.Black, 0.58f)
    val surfaceContainer = lightTint(accent, 0.52f)
    val secondary = blendColors(primary, onSurface, 0.72f)
    val tertiary = blendColors(primary, Color(0xFF4B607C), 0.58f)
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
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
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
        scrim = Color(0xFF000000),
        surfaceBright = lightTint(accent, 0.80f),
        surfaceDim = blendColors(surfaceContainer, onSurface, 0.08f),
        surfaceContainerLowest = lightTint(accent, 0.78f),
        surfaceContainerLow = lightTint(accent, 0.60f),
        surfaceContainer = surfaceContainer,
        surfaceContainerHigh = lightTint(accent, 0.44f),
        surfaceContainerHighest = lightTint(accent, 0.36f),
    )
}

/** Complete dark scheme for [accent]; all background roles follow the accent. */
fun buildDarkScheme(accent: ThemeAccent): ColorScheme {
    val primary = accent.darkPrimary
    val container = accent.darkPrimaryContainer
    val onSurface = blendColors(primary, Color.White, 0.90f)
    val background = darkTint(accent, 0.64f)
    val surface = darkTint(accent, 0.55f)
    val onSurfaceVariant = blendColors(primary, Color.White, 0.68f)
    val secondary = blendColors(primary, Color.White, 0.30f)
    val tertiary = blendColors(primary, Color(0xFFB3C8E8), 0.70f)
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
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF690005),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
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
        scrim = Color(0xFF000000),
        surfaceBright = darkTint(accent, 0.28f),
        surfaceDim = darkTint(accent, 0.70f),
        surfaceContainerLowest = darkTint(accent, 0.72f),
        surfaceContainerLow = darkTint(accent, 0.60f),
        surfaceContainer = darkTint(accent, 0.50f),
        surfaceContainerHigh = darkTint(accent, 0.42f),
        surfaceContainerHighest = darkTint(accent, 0.34f),
    )
}

@Composable
fun ChatUiTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    accent: ThemeAccent = ThemeAccent.Teal,
    monet: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    // In-app language (Task-40): apply the Configuration wrapper to every
    // Compose screen, so stringResource() and locale formats follow the choice.
    LaunchedEffect(Unit) { AppLanguage.attach(context.applicationContext) }
    val localizedContext = remember(AppLanguage.currentTag) {
        AppLanguage.localizedContext(context)
    }
    val scheme = when {
        monet && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        darkTheme -> buildDarkScheme(accent)
        else -> buildLightScheme(accent)
    }

    // Edge-to-edge is enabled by the activity; only the system bar icon colours
    // need to follow the in-app theme (which may differ from the system setting
    // when the user picks 夜间模式 = 关闭/定时).
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !darkTheme
                controller.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    CompositionLocalProvider(
        LocalContext provides localizedContext,
        LocalConfiguration provides localizedContext.resources.configuration,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            content = content,
        )
    }
}
