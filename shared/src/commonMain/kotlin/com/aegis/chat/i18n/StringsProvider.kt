// ── SHARED (phase 2.5 / task-52) — THE ONLY OWNER OF THE i18n BRIDGE ─────────
// One module owns `ProvideStrings` / `stringsNow` / `resolveLangTag` /
// `currentLang` / `SelectedLangTag`, and this is it.
//
// History, because two earlier layouts exist in the git tree:
//   • phase 1 copied the Android file here verbatim (it read `AppLanguage`
//     directly, which cannot compile in `commonMain`);
//   • phase 2 therefore kept the bridge in `android/app` and left `shared` with
//     only `defaultStrings()` — the same facade class
//     (`com.aegis.chat.i18n.StringsProviderKt`) must never come from both the
//     app sources and the AAR, or dexing fails with "defined multiple times".
//
// Phase 2.5 inverts the direction instead of duplicating: the **host pushes its
// stored tag into [SelectedLangTag]**, and every resolver below reads that
// state. `shared` stays free of Android API (no `Context`, no
// `SharedPreferences`, no `LocaleManager`) — Android's `ui/AppLanguage` only
// writes the preference and this object; desktop will do the same in phase 3.
//
// Resolution chain (see /tmp/NOTES-i18n-ownership.md):
//   AppLanguage.currentTag ─(setter)→ SelectedLangTag.tag
//        ├─ stringsNow()            → Lang.fromTag(resolveLangTag(tag, tag)) → stringsFor(lang)
//        ├─ ProvideStrings { }      → LocalStrings (composable tree) + LocalSelectedLangTag
//        └─ defaultStrings()        → OS locale only (no preference; used as plain defaults)
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.i18n

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The language tag the **host app** has stored in its own preferences
 * (`"system"`, `"en"`, `"zh-CN"`, …), held as Compose snapshot state.
 *
 * Only the host writes it — Android: `ui/AppLanguage.attach()` (read the
 * preference) and `ui/AppLanguage.set()` (user changed it in Settings, the tag is
 * also pushed to `LocaleManager` there). Everything else in the code base reads
 * it through [stringsNow] / [ProvideStrings], so the language choice has exactly
 * one source of truth and `shared` still never touches an Android type.
 *
 * Reading [tag] inside a composable is observable: a language change recomposes
 * the readers (`ProvideStrings` re-provides `LocalStrings`). Reading it from a
 * plain function ([stringsNow] in notification builders, error handlers, toast
 * helpers) simply returns the value in effect.
 *
 * Default is [Lang.SYSTEM] ("follow the OS"), which is also what
 * `AppLanguage.currentTag` starts at before the preference is read, so a call
 * that runs before `attach()` resolves exactly as it did before the move.
 */
object SelectedLangTag {

    private var selected by mutableStateOf(Lang.SYSTEM)

    /**
     * The stored tag, verbatim (`"system"` included). Blank input is normalised
     * to [Lang.SYSTEM] rather than stored — a blank tag means "no choice", and
     * `Lang.fromTag("")` would resolve the same way, but keeping the stored value
     * canonical makes the preference readable in logs.
     */
    var tag: String
        get() = selected
        set(value) {
            val next = value.trim()
            selected = next.ifEmpty { Lang.SYSTEM }
        }

    /** Back to "follow the system" without touching any host preference. */
    fun reset() {
        selected = Lang.SYSTEM
    }
}

/**
 * The language tag **actually in effect** inside the current composition, i.e.
 * the [resolveLangTag] output rather than the raw preference.
 *
 * [ProvideStrings] provides it next to [LocalStrings], so a composable that has
 * to format a date or build a tag (`"en-US"`, `"zh-CN"`) can read the same
 * decision the copy comes from instead of re-deriving it. Outside a
 * `ProvideStrings`, the value is [Lang.SYSTEM] — call [currentLang] for the
 * resolved language there.
 *
 * Unread today (0 call sites); it exists so phase 3 can wire date formatting to
 * the *effective* tag without adding a second bridge.
 */
val LocalSelectedLangTag = staticCompositionLocalOf<String> { Lang.SYSTEM }

/**
 * The language that is actually in effect, given the request [langTag] (what a
 * caller asked for) and the [selectedTag] stored by the host.
 *
 * Precedence: an explicit user choice wins over a caller default; a caller
 * default wins over the system locale. `system`/blank on both sides means
 * "follow the OS". `Lang.SYSTEM` and the host's `"system"` are the same string,
 * which is why this can live here without seeing `AppLanguage`.
 */
fun resolveLangTag(langTag: String, selectedTag: String): String = when {
    selectedTag.isNotBlank() && selectedTag != Lang.SYSTEM -> selectedTag
    langTag.isNotBlank() && langTag != Lang.SYSTEM -> langTag
    else -> Lang.systemTag()
}

/** The [Lang] currently in effect, for non-composable call sites. */
fun currentLang(langTag: String = SelectedLangTag.tag): Lang =
    Lang.fromTag(resolveLangTag(langTag, SelectedLangTag.tag))

/**
 * Strings for the current language, for **non-Composable** call sites:
 * notification builders, `Toast`/snackbar helpers, `ApiException.userMessage()`,
 * coroutine error handlers.
 *
 * Composable code should read [LocalStrings] (or take the [Strings] from
 * `LocalStrings.current`) instead, so it recomposes on a language change; the
 * exceptions are composables that need copy *before* composing a sub-tree
 * (dynamic dialog titles, `remember`d labels), which is what this function is
 * for there too.
 *
 * @param langTag what the caller asks for; the host's stored choice still wins
 *   (see [resolveLangTag]), so `stringsNow("en")` on a `zh-CN` preference returns
 *   Chinese copy — the same semantics the Android-local implementation had.
 */
fun stringsNow(langTag: String = SelectedLangTag.tag): Strings =
    stringsFor(currentLang(langTag))

/**
 * Publishes the strings for the current language to [content], and the tag they
 * were resolved from to [LocalSelectedLangTag].
 *
 * ```
 * setContent {
 *     ChatUiTheme {           // Android: already calls ProvideStrings() itself
 *         AegisApp()
 *     }
 * }
 * ```
 *
 * Reads [SelectedLangTag] (observable), so changing the language in Settings
 * re-provides [LocalStrings] and recomposes every reader — no activity
 * recreation, no restart. `static` locals on purpose: [LocalStrings] is read by
 * nearly every composable, and on a language change the whole tree *should*
 * recompose.
 */
@Composable
fun ProvideStrings(langTag: String = SelectedLangTag.tag, content: @Composable () -> Unit) {
    // Read the observable state inside the composable body (not only in the
    // default argument) so this provider is a guaranteed recomposition subscriber.
    val selected = SelectedLangTag.tag
    val effectiveTag = resolveLangTag(langTag, selected)
    val strings = remember(effectiveTag) { stringsFor(Lang.fromTag(effectiveTag)) }
    CompositionLocalProvider(
        LocalStrings provides strings,
        LocalSelectedLangTag provides effectiveTag,
        content = content,
    )
}
