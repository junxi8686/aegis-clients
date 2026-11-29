package com.aegis.chat.i18n

/**
 * The one platform fact the shared i18n layer cannot get from Kotlin common:
 * which language the operating system is set to.
 *
 * Why an `expect object` instead of a constructor parameter:
 *  - `Lang.fromTag("system")` and `stringsNow()` have to keep working from plain
 *    (non-composable, non-injected) call sites — notification builders, error
 *    messages, `ReconnectBackoff.describe()` defaults — exactly as they did when
 *    this code lived inside the Android app;
 *  - there is no ambient "current locale" in common Kotlin, and the two hosts
 *    disagree about where it comes from (Android: `Locale.getDefault()`, which
 *    the per-app language setting rewrites; desktop: the JVM default locale).
 *
 * The Android app's *language preference* (system / en / zh-CN / …) is a
 * different thing and is **not** read here: the host owns it
 * (`ui/AppLanguage` on Android), writes it into `SelectedLangTag`, and
 * `ProvideStrings` / `stringsNow` resolve from that. This object only answers
 * "what does the OS say", which is the last fallback.
 */
expect object PlatformLocale {

    /** BCP-47 tag of the OS locale, e.g. `zh-CN`, `en-US`. Never blank. */
    fun systemTag(): String
}
