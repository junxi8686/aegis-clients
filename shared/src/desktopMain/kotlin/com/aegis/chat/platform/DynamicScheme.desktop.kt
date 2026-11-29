// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// Desktop actual of `dynamicColorSchemeOrNull` — always `null`.
//
// There is no wallpaper-derived palette for a JVM window, and inventing a
// desktop-only scheme would make the same account look different on the two
// clients (the failure mode `/tmp/NOTES-shared-phase3-plan.md` §9.3 warns about).
// `null` sends the caller to the deterministic blue baseline, which is the same
// scheme the Android client uses when 莫奈取色 is off or unavailable.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable

@Composable
actual fun dynamicColorSchemeOrNull(dark: Boolean): ColorScheme? = null
