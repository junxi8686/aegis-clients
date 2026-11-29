// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// The app language preference's platform half.
//
// Two responsibilities, kept apart on purpose:
//  - **copy resolution** already lives in `i18n` (`SelectedLangTag` /
//    `ProvideStrings` / `stringsNow`) and does **not** belong here;
//  - **telling the OS** — and remembering the choice — is platform work, and that
//    is this object.
//
// Android: writes `aegis_language/tag` (the same store `AppLanguage` uses) and, on
// API 33+, mirrors the choice into `LocaleManager.applicationLocales` so the
// system settings page and process-level resources agree. Desktop: no per-app
// language API exists, so it writes the same logical preference and reports it on
// the next start (`supportsPerAppLocale == false`).
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

/**
 * Platform side of the in-app language switch.
 *
 * `tag` is a BCP-47 tag (`"zh-CN"`, `"en"`) or `null` for "follow the system".
 */
expect object LanguagePlatform {

    /**
     * BCP-47 tag of the OS locale, e.g. `zh-CN`. Never blank — the caller
     * (`Lang.resolveLangTag`) treats it as the last fallback after the user's
     * explicit choice.
     */
    fun systemTag(): String

    /**
     * Persists the choice and, where the OS supports it, tells the OS.
     *
     * `null` = follow the system. On Android this is visible to the next process
     * start immediately (and to the current process through the configuration
     * wrapper the theme applies); on desktop the host re-reads it at startup.
     */
    fun setAppLanguage(tag: String?)

    /**
     * Whether the OS has per-app languages (Android 13+). The settings screen
     * uses it to decide between "立刻生效" and "重启后生效" copy.
     */
    val supportsPerAppLocale: Boolean

    /** The stored preference, `null` when never set. Reads the same store [setAppLanguage] writes. */
    fun storedAppLanguage(): String?
}
