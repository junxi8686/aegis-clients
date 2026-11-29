package com.aegis.chat.i18n

/**
 * Android side of [PlatformLocale].
 *
 * `Locale.getDefault()` is the locale the OS is set to; on Android 13+ the
 * per-app language setting (`LocaleManager`) rewrites it for this app's process,
 * which is exactly why the shared layer must not try to read it itself.
 */
actual object PlatformLocale {

    actual fun systemTag(): String = java.util.Locale.getDefault().toLanguageTag()
}
