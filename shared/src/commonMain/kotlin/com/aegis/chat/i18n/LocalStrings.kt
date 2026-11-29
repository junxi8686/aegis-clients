// ── SHARED (phase 1) ─────────────────────────────────────────────────────
// Moved here from android/app/src/main/java/com/aegis/chat/i18n/LocalStrings.kt.
// `android/app` depends on `com.aegis.chat:shared` and no longer carries a copy
// (the same class in two dex inputs is "defined multiple times"). One owner.
// ─────────────────────────────────────────────────────────────────────────

package com.aegis.chat.i18n

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The strings for the language currently selected in the app.
 *
 * Read it in any composable with `LocalStrings.current.chatSend`. The default is
 * [StringsZh] so that previews and any composable rendered outside a provider still
 * show real copy instead of blank text.
 *
 * This is a `staticCompositionLocalOf` on purpose: the value only changes when the
 * user switches language, and when it does we want the **whole** tree to recompose
 * (that is exactly what `static` gives us, and it is cheaper than a dynamic local
 * for something read in nearly every composable).
 */
val LocalStrings = staticCompositionLocalOf<Strings> { StringsZh }

/** The strings object for [lang]. */
fun stringsFor(lang: Lang): Strings = when (lang) {
    Lang.ZH_CN -> StringsZh
    Lang.EN -> StringsEn
    Lang.JA -> StringsJa
    Lang.ES -> StringsEs
    Lang.RU -> StringsRu
}

/** The strings object for a BCP-47 [tag], falling back through [Lang.fromTag]. */
fun stringsFor(tag: String): Strings = stringsFor(Lang.fromTag(tag))

/**
 * Platform-independent provider: renders [content] with [lang]'s strings.
 *
 * Hosts normally go through `ProvideStrings { … }` in `StringsProvider.kt`
 * (same package, same module — the *only* provider), which resolves the tag the
 * host stored in its own preferences (`SelectedLangTag`, written by
 * `ui/AppLanguage` on Android). This overload takes an explicit [Lang] and needs
 * nothing but Compose runtime, so it suits previews, tests and JVM-only hosts.
 */
@Composable
fun ProvideStringsFor(lang: Lang, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalStrings provides stringsFor(lang), content = content)
}
