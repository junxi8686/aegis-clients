// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// Android actual of `LanguagePlatform`.
//
// Split of ownership with the app (`ui/Localization.kt`, `AppLanguage`):
//  - **the preference** (`aegis_language/tag`, values `"system"`/`"en"`/`"zh-CN"`/
//    `"ja"`/`"es"`/`"ru"`) lives in exactly one file — this one. The app's
//    `AppLanguage` already reads this store; S2 switches it to delegate here, and
//    because both use the same name and key, existing installs keep their choice;
//  - **the OS mirror** (`LocaleManager`, API 33+) is best effort and never the
//    source of truth: if it throws, the stored preference is already correct.
//
// `Lang.SYSTEM` is reused instead of a `"system"` literal so the value can never
// drift from what `stringsNow()`/`resolveLangTag` compare against (that drift was
// task-52's bug).
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

import android.app.LocaleManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.LocaleList
import com.aegis.chat.i18n.Lang
import com.aegis.chat.i18n.PlatformLocale

actual object LanguagePlatform {

    private const val PREFS_NAME = "aegis_language"
    private const val KEY_TAG = "tag"

    private fun prefs(): SharedPreferences? =
        AndroidPlatform.appContextOrNull()
            ?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** `Locale.getDefault().toLanguageTag()` — already the owner of this fact. */
    actual fun systemTag(): String = PlatformLocale.systemTag()

    actual fun setAppLanguage(tag: String?) {
        val stored = tag?.takeIf { it.isNotBlank() } ?: Lang.SYSTEM
        prefs()?.edit()?.putString(KEY_TAG, stored)?.apply()
        mirrorToSystemLocale(tag)
    }

    actual fun storedAppLanguage(): String? =
        prefs()?.getString(KEY_TAG, null)?.takeIf { it.isNotBlank() && it != Lang.SYSTEM }

    actual val supportsPerAppLocale: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    /**
     * Android 13+ per-app language. A no-op below API 33 (the in-app switch still
     * works there through the `Configuration` wrapper the theme applies).
     */
    private fun mirrorToSystemLocale(tag: String?) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val context = AndroidPlatform.appContextOrNull() ?: return
        // Best effort by design: a system convenience, never the source of truth.
        runCatching {
            val manager = context.getSystemService(LocaleManager::class.java) ?: return@runCatching
            manager.applicationLocales = if (tag.isNullOrBlank()) {
                LocaleList.getEmptyLocaleList()
            } else {
                LocaleList.forLanguageTags(tag)
            }
        }
    }
}
