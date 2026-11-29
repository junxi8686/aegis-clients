package com.aegis.chat.i18n

import java.util.Locale

/**
 * The `java.util.Locale` for this language, for date/number formatting.
 *
 * `expect/actual` cannot be used here: `java.util.Locale` is not a common type,
 * so the property cannot appear in `commonMain` at all. Both JVM hosts declare
 * this extension instead — same name, same package, so call sites
 * (`lang.locale`) are byte-for-byte unchanged from the pre-move Android code.
 *
 * Lives next to [Lang.systemTag]; keep the two in sync when a language is added.
 */
val Lang.locale: Locale
    get() = when (this) {
        Lang.ZH_CN -> Locale.SIMPLIFIED_CHINESE
        Lang.EN -> Locale.ENGLISH
        Lang.JA -> Locale.JAPANESE
        Lang.ES -> Locale("es")
        Lang.RU -> Locale("ru")
    }
