// ── SHARED (phase 1) ─────────────────────────────────────────────────────────
// Moved here from android/app/src/main/java/com/aegis/chat/i18n/Lang.kt.
// `android/app` depends on `com.aegis.chat:shared` and no longer carries a copy
// (the same class in two dex inputs is "defined multiple times"). One owner.
//
// Changed for commonMain:
//   - `java.util.Locale` is JVM-only, so `Lang.locale` is no longer here: the
//     JVM implementations live in androidMain/desktopMain (`LangPlatform.*.kt`)
//     as an extension property with the same name, so call sites are unchanged.
//   - `Locale.ROOT` -> `lowercase()`, which is locale-independent in common code.
//   - `systemTag()` -> `PlatformLocale.systemTag()` (expect/actual).
// ─────────────────────────────────────────────────────────────────────────────
package com.aegis.chat.i18n

/**
 * The languages Aegis actually ships copy for.
 *
 * This is deliberately **not** an Android `Configuration`/`Locale` type: the same file
 * is compiled into the Compose Desktop client too, so it can only use Kotlin common
 * plus the tiny [PlatformLocale] expect declaration.
 *
 * [tag] is the BCP-47 tag stored in preferences and shown by the system per-app
 * language setting, so it must stay in sync with the Android `ui/AppLanguage.options`
 * (`en` / `zh-CN` / `ja` / `es` / `ru`).
 */
enum class Lang(val tag: String) {
    ZH_CN("zh-CN"),
    EN("en"),
    JA("ja"),
    ES("es"),
    RU("ru"),
    ;

    /** The language's own name, never translated (users must recognise their language). */
    val nativeName: String
        get() = when (this) {
            ZH_CN -> "简体中文"
            EN -> "English"
            JA -> "日本語"
            ES -> "Español"
            RU -> "Русский"
        }

    /**
     * BCP-47 tag this language formats dates and numbers with.
     *
     * Platform code turns it into a real locale object:
     * `Lang.locale` (a `java.util.Locale`) is declared in `LangPlatform.android.kt`
     * / `LangPlatform.desktop.kt` for the two JVM hosts.
     */
    val localeTag: String
        get() = tag

    companion object {
        /**
         * Preference value meaning "follow the system" — mirrors
         * `com.aegis.chat.ui.AppLanguage.SYSTEM` on Android (`"system"`).
         */
        const val SYSTEM = "system"

        /** The language this build shows when no explicit choice has been made. */
        val DEFAULT: Lang = EN

        /**
         * Resolves a stored/requested tag to a [Lang].
         *
         * Unknown tags and [SYSTEM] fall back to the system locale, and if the system
         * locale is not one we ship copy for, to [DEFAULT]. Accepts full tags with
         * script/region subtags (`zh-Hans-CN`, `en-GB`) and bare languages (`zh`, `ja`).
         */
        fun fromTag(tag: String): Lang {
            val normalized = tag.trim()
            if (normalized.isEmpty() || normalized.equals(SYSTEM, ignoreCase = true)) {
                return fromSystem()
            }
            explicitOrNull(normalized)?.let { return it }
            // "en-US" -> "en", "zh-Hans-CN" -> "zh"
            val language = normalized.substringBefore('-').substringBefore('_')
            return explicitOrNull(language) ?: fromSystem()
        }

        /** The language matching the current OS locale, or [DEFAULT] if unsupported. */
        fun fromSystem(): Lang = explicitOrNull(systemTag()) ?: DEFAULT

        /** BCP-47 tag of the current system locale (`zh-CN`, `en-US`, …). */
        fun systemTag(): String = PlatformLocale.systemTag()

        /** Matches a tag exactly, then by language prefix; `null` when unsupported. */
        private fun explicitOrNull(tag: String): Lang? {
            // `lowercase()` in common Kotlin is locale-independent — the Locale.ROOT
            // of the JVM original, so Turkish-i style surprises cannot creep in.
            val lower = tag.lowercase()
            entries.firstOrNull { it.tag.lowercase() == lower }?.let { return it }
            val language = lower.substringBefore('-').substringBefore('_')
            return entries.firstOrNull { it.tag.substringBefore('-') == language }
        }
    }
}
