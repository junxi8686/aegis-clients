package com.aegis.chat.i18n

import java.util.Locale

/**
 * Desktop copy of `LangPlatform.android.kt` — see that file for why this cannot
 * be an `expect/actual` property ([java.util.Locale] is not a common type).
 *
 * The two files are intentionally identical: the language list is the same in
 * both clients, and a change to one without the other is a bug either way.
 */
val Lang.locale: Locale
    get() = when (this) {
        Lang.ZH_CN -> Locale.SIMPLIFIED_CHINESE
        Lang.EN -> Locale.ENGLISH
        Lang.JA -> Locale.JAPANESE
        Lang.ES -> Locale("es")
        Lang.RU -> Locale("ru")
    }
