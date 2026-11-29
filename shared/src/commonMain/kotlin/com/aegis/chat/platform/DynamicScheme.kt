// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// Monet / 莫奈取色, as a nullable scheme.
//
// `Theme.kt` picks the palette per launch:
//   1. dynamic (SDK ≥ 31, user setting on): `dynamicLightColorScheme` /
//      `dynamicDarkColorScheme` — the wallpaper decides;
//   2. otherwise the deterministic blue baseline (a plain `lightColorScheme`),
//      which is also what JVM screenshot tests render.
//
// Shared code can express (2) but not (1): `dynamic*ColorScheme` takes a `Context`.
// `null` therefore means "use your baseline", and the desktop actual always
// returns `null` — there is no wallpaper colour on a JVM window, and inventing one
// per desktop would make the same account look different on the two clients
// (`/tmp/NOTES-shared-phase3-plan.md` §9.3).
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable

/**
 * The platform's wallpaper-derived scheme, or `null` for "no dynamic colour
 * here — fall back to the blue baseline".
 *
 * @param dark which variant to ask for; the caller already resolved 夜间模式.
 */
@Composable
expect fun dynamicColorSchemeOrNull(dark: Boolean): ColorScheme?
