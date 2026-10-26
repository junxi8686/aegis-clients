package com.aegis.chat.ui

import android.app.LocaleManager
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/** One selectable language: [tag] is a BCP-47 tag, or [AppLanguage.SYSTEM]. */
data class AppLanguageOption(val tag: String, val label: String)

/**
 * In-app language selection (Task-40).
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
    const val SYSTEM = "system"
    private const val PREFS_NAME = "aegis_language"
    private const val KEY_TAG = "tag"

    /** Native names (never translated — users must recognise their language). */
    val options: List<AppLanguageOption> = listOf(
        AppLanguageOption(SYSTEM, "跟随系统 / System"),
        AppLanguageOption("en", "English"),
        AppLanguageOption("zh-CN", "简体中文"),
        AppLanguageOption("ja", "日本語"),
        AppLanguageOption("es", "Español"),
        AppLanguageOption("ru", "Русский"),
    )

    var currentTag: String by mutableStateOf(SYSTEM)
        private set

    private var prefs: SharedPreferences? = null

    fun attach(context: Context) {
        val app = context.applicationContext
        val store = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = store
        val stored = store.getString(KEY_TAG, SYSTEM) ?: SYSTEM
        currentTag = if (stored in options.map { it.tag }) stored else SYSTEM
    }

    fun labelFor(tag: String): String =
        options.firstOrNull { it.tag == tag }?.label ?: options.first().label

    fun set(context: Context, tag: String) {
        attach(context)
        currentTag = if (tag in options.map { it.tag }) tag else SYSTEM
        prefs?.edit()?.putString(KEY_TAG, currentTag)?.apply()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                val manager = context.getSystemService(LocaleManager::class.java)
                manager?.applicationLocales = if (currentTag == SYSTEM) {
                    LocaleList.getEmptyLocaleList()
                } else {
                    LocaleList.forLanguageTags(currentTag)
                }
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
