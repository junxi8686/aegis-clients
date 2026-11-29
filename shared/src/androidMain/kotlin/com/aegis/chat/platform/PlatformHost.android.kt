// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// The one Android-only piece of state the `expect object`s cannot take as a
// parameter: the application `Context`.
//
// Why a holder instead of a context parameter: `expect object AnimScale` has to
// answer a `Context`-free question (`animationsEnabled()`), yet
// `Settings.Global.getFloat` needs a resolver. Three ways out, all bad except
// this one:
//  - put `Context` in the common signature → 10 call sites in common code cannot
//    produce one (that is the entire reason these are expect/actual);
//  - make everything `@Composable` → `CommonTime`/`PlatformInfo` must work from
//    plain code (`stringsNow()`-style fallbacks, notification bodies);
//  - hold one `applicationContext` here, installed once.
//
// Deliberate fail-open: every reader is `…OrNull()`, and each actual answers with
// the value the app shipped with when the host has not installed yet (`true`
// animations, `"unknown"` version, default locale). That keeps unit tests and
// Compose previews working without a host, and makes the install order a
// performance question instead of a crash.
//
// Host wiring (S2, one line, in `MainActivity.onCreate` before `setContent`):
//   AndroidPlatform.install(this)              // application context
//   AndroidPlatform.setActivityProvider { this }  // window-level things
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper

/** Android host handles for the shared platform layer. */
object AndroidPlatform {

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var activityProvider: (() -> Activity?)? = null

    /**
     * Installs the application context; safe to call repeatedly.
     *
     * Called from the host's `onCreate` with `Activity` or `Application` —
     * `applicationContext` is taken internally, so nothing here outlives the
     * process.
     */
    fun install(context: Context) {
        appContext = context.applicationContext ?: context
    }

    /**
     * Registers how to reach the *current* Activity (needed for `FLAG_SECURE` and
     * the window title).
     *
     * A provider, not a stored reference: `MainActivity` is recreated on a
     * configuration change, and a stale `Activity` reference leaks the whole view
     * hierarchy. Pass `null` from `onDestroy` when the provider was that activity.
     */
    fun setActivityProvider(provider: (() -> Activity?)?) {
        activityProvider = provider
    }

    /** The installed application context, or `null` before [install]. */
    fun appContextOrNull(): Context? = appContext

    /** The current host Activity, or `null` when there is none (previews, tests). */
    fun activityOrNull(): Activity? = activityProvider?.invoke() ?: appContext?.findActivityOrNull()
}

/**
 * Unwraps `ContextWrapper`s until an `Activity` shows up.
 *
 * `LocalContext.current` inside a Compose `Activity` is usually a
 * `ContextThemeWrapper`, so `context as? Activity` alone is not enough. Same walk
 * as the app's `Context.hostActivityOrNull()` in `SecretChatPrivacy.kt`.
 */
fun Context.findActivityOrNull(): Activity? {
    var current: Context? = this
    var guard = 0
    while (current is ContextWrapper && guard++ < 16) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}
