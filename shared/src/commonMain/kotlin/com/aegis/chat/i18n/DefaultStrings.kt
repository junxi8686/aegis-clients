// ── SHARED (phase 2, revised in phase 2.5 / task-52) ─────────────────────────
// `defaultStrings()` — copy for the language the **operating system** is set to.
//
// This file used to be the whole `shared` side of i18n: phase 2 left the bridge
// (`ProvideStrings` / `stringsNow` / `resolveLangTag`) in `android/app`, because
// only the app could see `ui/AppLanguage`, and the two same-package copies would
// have been one facade class in two dex inputs ("defined multiple times").
//
// Phase 2.5 replaced that compromise with ownership: the bridge lives in
// `i18n/StringsProvider.kt` (this module), and the host *pushes* its stored tag
// into `SelectedLangTag`. [defaultStrings] is deliberately **not** that bridge —
// it is the plain-default fallback described below.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.i18n

/**
 * Copy for the language the **operating system** is set to.
 *
 * This is what every `strings: Strings = …` default in `commonMain` resolves to
 * when the host passes nothing:
 *
 * ```
 * fun withReplySnapshots(messages: List<Message>, strings: Strings = defaultStrings())
 * ```
 *
 * It is a *fallback*, not the app's language setting. Hosts that own a
 * preference call `stringsNow()` (which follows `SelectedLangTag`) at the call
 * sites where the rendered language matters — Android does this for
 * `ChatTimeline.withReplySnapshots` in `ui/ChatSession.kt`.
 *
 * Why not make the default follow the preference: a default parameter has no
 * composition to read from, and faking it with a mutable global would make the
 * output depend on initialisation order — worse than a documented OS-locale
 * default for a pure function such as `ReconnectBackoff.describe()`.
 */
fun defaultStrings(): Strings = stringsFor(Lang.fromTag(Lang.systemTag()))
