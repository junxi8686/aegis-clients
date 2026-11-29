// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// Desktop actual of `AnimScale`.
//
// There is no cross-desktop "animation scale" API. What exists on Linux (the
// desktop host's target) is the GTK preference `gtk-enable-animations`, which is
// what the accessibility panel writes and what most GNOME apps honour — so that
// is what we read, from the two settings files GTK uses. Anything else (macOS
// "reduce motion", Windows "animation effects") needs a native call this phase
// does not take; the honest answer there is `true`, i.e. the behaviour the app
// shipped with.
//
// `AEGIS_DISABLE_ANIMATIONS=1` is the explicit override for demos and screenshot
// runs. Cached for 2 s because `Motion` polls this on every read of
// `LocalAnimationsEnabled` — reading a file per frame would be silly, and a 2 s
// lag on an accessibility toggle is invisible.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

import java.io.File

actual object AnimScale {

    private const val CACHE_MILLIS = 2_000L

    @Volatile
    private var cached: Boolean? = null

    @Volatile
    private var cachedAt: Long = 0L

    actual fun animationsEnabled(): Boolean {
        val now = System.currentTimeMillis()
        val value = cached
        if (value != null && now - cachedAt < CACHE_MILLIS) return value
        val fresh = readGtkAnimations() ?: true
        cached = fresh
        cachedAt = now
        return fresh
    }

    /** `null` when no GTK setting is readable (macOS/Windows, or no GTK config). */
    private fun readGtkAnimations(): Boolean? {
        if (System.getenv("AEGIS_DISABLE_ANIMATIONS") == "1") return false
        val configHome = System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() }
            ?: (System.getProperty("user.home").orEmpty() + "/.config")
        for (dir in listOf("gtk-4.0", "gtk-3.0")) {
            val file = File(configHome, "$dir/settings.ini")
            val text = runCatching { if (file.isFile) file.readText() else null }.getOrNull()
                ?: continue
            val match = Regex("""(?m)^\s*gtk-enable-animations\s*=\s*(\w+)\s*$""").find(text)
                ?: continue
            return when (match.groupValues[1].lowercase()) {
                "false", "0" -> false
                "true", "1" -> true
                else -> null
            }
        }
        return null
    }
}
