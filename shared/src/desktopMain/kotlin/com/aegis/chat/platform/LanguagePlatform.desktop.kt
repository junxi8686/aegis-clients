// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// Desktop actual of `LanguagePlatform`.
//
// No desktop OS has per-app languages, so this is: store the choice, report
// `supportsPerAppLocale = false`, and let the host apply it at startup. The store
// is the **same name and key** the Android client writes
// (`aegis_language` / `tag` / `"system"`), so the shared `Lang` resolution sees
// one convention on both platforms and the settings screen can ship identical
// copy on both sides ("重启后生效" instead of "立刻生效").
//
// `Lang.SYSTEM` is reused rather than the literal so it cannot drift from what
// `resolveLangTag` compares against.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

import com.aegis.chat.i18n.Lang
import com.aegis.chat.i18n.PlatformLocale

actual object LanguagePlatform {

    private const val STORE = "aegis_language"
    private const val KEY_TAG = "tag"

    /** The JVM default locale, i.e. what `LANG`/`LANGUAGE` resolved to. */
    actual fun systemTag(): String = PlatformLocale.systemTag()

    actual fun setAppLanguage(tag: String?) {
        val properties = DesktopStorage.loadPrefs(STORE)
        properties.setProperty(KEY_TAG, tag?.takeIf { it.isNotBlank() } ?: Lang.SYSTEM)
        DesktopStorage.savePrefs(STORE, properties)
    }

    actual fun storedAppLanguage(): String? =
        DesktopStorage.loadPrefs(STORE).getProperty(KEY_TAG)
            ?.takeIf { it.isNotBlank() && it != Lang.SYSTEM }

    actual val supportsPerAppLocale: Boolean = false
}
