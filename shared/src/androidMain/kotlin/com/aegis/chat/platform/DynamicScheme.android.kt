// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// Android actual of `dynamicColorSchemeOrNull` — 莫奈取色.
//
// Exactly the branch `ui/Theme.kt` had:
//
//   dynamicColor && SDK_INT >= S ->
//       if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
//
// The `Context` comes from the composition here (not from `AndroidPlatform`),
// because the scheme must follow the *localised* context the theme provides: on
// API 31+ a dynamic scheme is derived per-`Context`, and reading the application
// context would keep the palette pinned to the process-wide configuration.
//
// `null` below API 31 → the caller's blue baseline, unchanged.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import android.os.Build

@Composable
actual fun dynamicColorSchemeOrNull(dark: Boolean): ColorScheme? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
    val context = LocalContext.current
    return if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
}
