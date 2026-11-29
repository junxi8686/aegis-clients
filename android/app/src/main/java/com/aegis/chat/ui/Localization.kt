// ── ANDROID HOST (phase 3 / S3-a) ───────────────────────────────────────────
// `ui/Localization.kt` stays on Android, by design (S3-a brief: "不搬").
//
// Why: `AppLanguage` is the *storage + platform* half of the language choice —
// `SharedPreferences` (`aegis_language/tag`), `android.app.LocaleManager` (API 33+
// per-app language), and the `Configuration` `Context` wrapper `ChatUiTheme`
// provides through `LocalContext`/`LocalConfiguration`. None of that is
// expressible in `commonMain`, and the shared side already has its own half
// (`i18n.SelectedLangTag` + `ProvideStrings` + `platform.LanguagePlatform`).
//
// What S3-a *did* take out of this file:
//   `AppLanguageOption`, the native language list, `options`, `labelFor`,
//   `knownTags` → `shared/.../ui/AppLanguageCatalog.kt` (pure display data).
//   The members below are kept as thin delegations so the 13 call sites
//   (`SettingsTab`, `Theme`, …) keep compiling with no import and no argument
//   change; nothing about what the picker shows has changed.
//
// Still not wired to `platform.LanguagePlatform`: `AppLanguage` writes the same
// `aegis_language/tag` preference with the same `LocaleManager` mirror, so
// moving it onto the seam is a behaviour-preserving rewrite for S4/S5, not part
// of this move-only batch.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.ui

import android.app.LocaleManager
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import com.aegis.chat.i18n.SelectedLangTag
import java.util.Locale

/**
 * In-app language selection (Task-40) — **Android host side only**.
 *
 * Ownership after task-52: this object owns the *preference* (read/write
 * `aegis_language/tag`) and the *platform* half of the choice (system per-app
 * language via [LocaleManager], and the `Configuration` wrapper used by
 * [ChatUiTheme]). It no longer owns any copy resolution: the one bridge
 * (`ProvideStrings` / `stringsNow` / `resolveLangTag` / `currentLang` /
 * `SelectedLangTag`) lives in `shared/.../i18n/StringsProvider.kt`.
 *
 * After S3-a it also no longer owns the *display* half: the tag list and the
 * labels are [AppLanguageCatalog] in `shared/commonMain`, which is what the
 * settings picker and a future desktop picker both read.
 *
 * The hand-off is a single field: [currentTag] delegates to
 * `SelectedLangTag.tag`, so writing it here is exactly what `stringsNow()` and
 * `ProvideStrings()` (shared, 152 + 27 call sites) read. Keeping the setter
 * private means the preference and the shared state cannot drift apart.
 *
 * - Android 13+ also sets the system per-app language through [LocaleManager]
 *   (survives process death and shows up in the system settings).
 * - On older versions (and immediately inside Compose) the chosen locale is
 *   applied by [localizedContext], a Configuration wrapper used by
 *   [ChatUiTheme]; no Activity/MainActivity changes are required.
 *
 * The default is "follow system". The preference is stored in
 * `aegis_language/tag` and applied on the next app start.
 */
object AppLanguage {

    /** Preference value meaning "follow the system"; `AppLanguageCatalog.SYSTEM`. */
    val SYSTEM: String = AppLanguageCatalog.SYSTEM

    private const val PREFS_NAME = "aegis_language"
    private const val KEY_TAG = "tag"

    /** Selectable languages, with "follow system" in the current app language. */
    val options: List<AppLanguageOption>
        get() = AppLanguageCatalog.options

    /**
     * The selected tag. Backed by the shared layer (`SelectedLangTag.tag`, Compose
     * snapshot state), so composables that read it — `ChatUiTheme` remembers the
     * localized context from it — recompose when Settings changes the language,
     * and non-composable code (`stringsNow()`) sees the same value.
     */
    var currentTag: String
        get() = SelectedLangTag.tag
        private set(value) {
            SelectedLangTag.tag = value
        }

    private var prefs: SharedPreferences? = null

    /** Reads the stored choice and publishes it to the shared layer. */
    fun attach(context: Context) {
        val app = context.applicationContext
        val store = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = store
        val stored = store.getString(KEY_TAG, SYSTEM) ?: SYSTEM
        currentTag = if (AppLanguageCatalog.isKnown(stored)) stored else SYSTEM
    }

    fun labelFor(tag: String): String = AppLanguageCatalog.labelFor(tag)

    /**
     * Stores [tag], publishes it to the shared layer, and (Android 13+) tells the
     * OS this app prefers that language.
     */
    fun set(context: Context, tag: String) {
        attach(context)
        currentTag = if (AppLanguageCatalog.isKnown(tag)) tag else SYSTEM
        prefs?.edit()?.putString(KEY_TAG, currentTag)?.apply()
        applySystemPerAppLanguage(context)
    }

    /**
     * Mirrors the choice into the system's per-app language setting (API 33+).
     *
     * Best effort on purpose: this is a system convenience, not the source of
     * truth — if the platform call throws, [currentTag] and the stored preference
     * are already correct and the in-app copy still follows them.
     */
    private fun applySystemPerAppLanguage(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        runCatching {
            val manager = context.getSystemService(LocaleManager::class.java) ?: return@runCatching
            manager.applicationLocales = if (currentTag == SYSTEM) {
                LocaleList.getEmptyLocaleList()
            } else {
                LocaleList.forLanguageTags(currentTag)
            }
        }
    }

    /**
     * Returns a Context whose resources use the selected language. `SYSTEM`
     * returns [base] untouched so the OS locale wins.
     */
    fun localizedContext(base: Context): Context {
        val tag = currentTag
        if (tag == SYSTEM) return base
        val locale = Locale.forLanguageTag(tag)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }
}

/** Locale used for date/number formatting in the UI. */
fun AppLanguage.numberLocale(context: Context): Locale =
    localizedLocale(context)

fun localizedLocale(context: Context): Locale {
    val tag = AppLanguage.currentTag
    return if (tag == AppLanguage.SYSTEM) {
        context.resources.configuration.locales[0] ?: Locale.getDefault()
    } else {
        Locale.forLanguageTag(tag)
    }
}
