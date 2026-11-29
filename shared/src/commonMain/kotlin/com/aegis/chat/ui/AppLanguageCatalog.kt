// ── SHARED (phase 3 / S3-a) ─────────────────────────────────────────────────
// The **display half** of `ui/Localization.kt`; the storage/platform half stays
// Android (see `android/.../ui/Localization.kt`).
//
// `Localization.kt` itself cannot move — `AppLanguage` owns the preference
// (`aegis_language/tag`), mirrors the choice into `LocaleManager` (API 33+) and
// builds the `Context` wrapper used by `ChatUiTheme`, all of which need
// `android.app.LocaleManager` / `SharedPreferences` / `Configuration`.
//
// What does move is everything that is pure presentation:
//   • `AppLanguageOption` (one row of the picker);
//   • the native language list (`English` / `简体中文` / … — never translated);
//   • `options` — the list with "follow system" labelled in the **current app
//     language** through `stringsNow()`, which is already shared;
//   • `labelFor(tag)` and `isKnown(tag)` — the two predicates the Android store
//     used to compute from its own private `knownTags`.
//
// No behaviour change: the list contents, the `""` placeholder label of the
// "follow system" row and the fallback to `options.first().label` are the
// originals, moved verbatim. `AppLanguage` delegates here, so its 13 call sites
// (`SettingsTab` ×5, `Theme` ×3, `MainActivity` …) are untouched.
//
// This is the piece a desktop language picker needs; `platform.LanguagePlatform`
// (S1) already covers the "tell the OS" half for both hosts.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.ui

import com.aegis.chat.i18n.Lang
import com.aegis.chat.i18n.stringsNow

/** One selectable language: [tag] is a BCP-47 tag, or [AppLanguageCatalog.SYSTEM]. */
data class AppLanguageOption(val tag: String, val label: String)

/**
 * The languages the app offers, as display data.
 *
 * Deliberately free of any host type: the Android side keeps the choice in
 * `SharedPreferences` and tells the OS through `LocaleManager`, and this object
 * never sees either. Tag values are the same BCP-47 strings `com.aegis.chat.i18n.Lang`
 * ships copy for (`zh-CN` / `en` / `ja` / `es` / `ru`) plus
 * [SYSTEM] = `Lang.SYSTEM` — one shared value, so the preference and the resolver
 * cannot drift.
 */
object AppLanguageCatalog {

    /**
     * Preference value meaning "follow the system".
     *
     * Not a hard-coded literal: it *is* `com.aegis.chat.i18n.Lang.SYSTEM`
     * (`"system"`). Before task-52 the app had its own `"system"` string while
     * the shared `resolveLangTag` compared against `Lang.SYSTEM`; one module owns
     * the value now, so the two cannot drift.
     */
    val SYSTEM: String = Lang.SYSTEM

    /**
     * Native names (never translated — users must recognise their language).
     * The "follow system" row carries no copy here: it is labelled in the app
     * language by [options], so it reads right in every locale.
     */
    private val nativeOptions: List<AppLanguageOption> = listOf(
        AppLanguageOption(SYSTEM, ""),
        AppLanguageOption("en", "English"),
        AppLanguageOption("zh-CN", "简体中文"),
        AppLanguageOption("ja", "日本語"),
        AppLanguageOption("es", "Español"),
        AppLanguageOption("ru", "Русский"),
    )

    /** Selectable languages, with "follow system" in the current app language. */
    val options: List<AppLanguageOption>
        get() = nativeOptions.map { option ->
            if (option.tag == SYSTEM) {
                option.copy(label = stringsNow().langFollowSystem)
            } else {
                option
            }
        }

    /** Tags this build accepts; anything else falls back to [SYSTEM]. */
    private val knownTags: Set<String> = nativeOptions.mapTo(linkedSetOf()) { it.tag }

    /** `true` when [tag] is one of [options]' tags (including [SYSTEM]). */
    fun isKnown(tag: String): Boolean = tag in knownTags

    /** The label for [tag], falling back to the first row ("follow system"). */
    fun labelFor(tag: String): String =
        options.firstOrNull { it.tag == tag }?.label ?: options.first().label
}
