package com.aegis.chat.i18n

/**
 * Desktop side of [PlatformLocale].
 *
 * The JVM default locale — on Linux that follows `LANG`/`LANGUAGE`. The desktop
 * client has no per-app language override yet, so this is the whole story; when
 * it grows one, it will inject `LocalSelectedLangTag` and leave this alone.
 */
actual object PlatformLocale {

    actual fun systemTag(): String = java.util.Locale.getDefault().toLanguageTag()
}
