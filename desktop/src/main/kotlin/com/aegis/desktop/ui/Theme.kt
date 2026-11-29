package com.aegis.desktop.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.aegis.chat.ui.AppShapes
import com.aegis.chat.ui.AppTypography
import com.aegis.chat.ui.ThemeAccent
import com.aegis.chat.ui.buildDarkScheme
import com.aegis.chat.ui.buildLightScheme

// ---------------------------------------------------------------------------
// Desktop theme entry point — and nothing else.
//
// Ownership after the shared cutover (2026-11-28):
//
//  - **shared owns the palette.** `ThemeAccent` / `NightMode` / `isNightNow()`
//    (`shared/.../ui/Appearance.kt`, S3-a) and `AppTypography` / `AppShapes` /
//    `blendColors` / `buildLightScheme` / `buildDarkScheme` / `blueBaselineScheme`
//    / `appColorScheme` (`shared/.../ui/Theme.kt`, S3-b) are `com.aegis.chat.ui`
//    declarations and are imported above. Everything this file used to declare
//    locally is deleted: it was a value-for-value copy of the Android theme, and
//    with `com.aegis.chat:shared` on the classpath a local copy is a second,
//    silently-diverging palette (package names differ, so the compiler would
//    never have said a word).
//
//  - **desktop keeps only what is host-specific**: this composable (the window's
//    theme entry, with `isSystemInDarkTheme()` and the accent as defaults), the
//    accent-name lookup for `AppConfig`, and the one semantic colour that shared
//    does not publish.
//
// Why `buildLightScheme` / `buildDarkScheme` and not shared's `appColorScheme()`:
// those two are marked *legacy* in shared (Android removed the accent picker, so
// Android always renders the blue baseline), but the desktop client still ships
// an accent picker in Settings → 外观 and must keep honouring it, i.e. same code,
// same values, one implementation. If the accent picker is dropped on desktop
// too, the body below becomes
//     colorScheme = appColorScheme(dark = darkTheme, dynamicColor = false)
// and `accentFor` / `AegisTheme(accent = …)` go away with it — see
// /tmp/NOTES-desktop-cutover.md §3.3.
// ---------------------------------------------------------------------------

/**
 * The accent stored by *name* in `AppConfig` (`ConfigStore`), resolved against
 * shared's [ThemeAccent].
 *
 * `ThemeAccent` used to own this as `fromLabel`; shared's enum carries localised
 * labels through `stringsNow()` instead, so the lookup lives next to the desktop
 * config reader. Unknown/blank names fall back to Teal, the same default the
 * previous `fromLabel` and `AppConfig.accent` used — a config written by an
 * older build therefore keeps its colour.
 */
fun accentFor(name: String): ThemeAccent =
    ThemeAccent.entries.firstOrNull { it.name == name } ?: ThemeAccent.Teal

/**
 * Semantic colours that are not accents (documented per design guidelines §2).
 *
 * Only [Online] is left: `Deleted` (0xFF9E9E9E) was the same value as shared's
 * [com.aegis.chat.ui.InactiveAccountGrey] and had no reader, and shared's
 * `OnlineDot` (same 0xFF2E7D32) is private in `ui/kit/Primitives.kt`, so the
 * presence dot is the one colour with no shared counterpart to import.
 */
object AegisColors {
    /** Online presence dot: green is a status colour, not a theme role. */
    val Online = Color(0xFF2E7D32)
}

/**
 * The desktop window's theme.
 *
 * Name kept as `AegisTheme`: `shared` publishes no competing entry point
 * (`ChatUiTheme` is still Android-only — it needs `Activity` / `WindowCompat` /
 * `ProvideStrings`). If S3 later moves one, this composable should be deleted and
 * `Main.kt` switched over, not renamed into a second entry point.
 */
@Composable
fun AegisTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    accent: ThemeAccent = ThemeAccent.Teal,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) buildDarkScheme(accent) else buildLightScheme(accent),
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}
