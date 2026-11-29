// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// "Should the app animate at all?"
//
// Today that answer lives in `ui/anim/Motion.kt` as a `ContentObserver` on
// `Settings.Global.ANIMATOR_DURATION_SCALE` (a developer-option / accessibility /
// battery-saver switch). Compose already scales its own clocks by that value, but
// the app additionally skips animations entirely — an explicit skip is cheaper
// and provable in tests (design-guidelines §3).
//
// S3-a landed that split: the observer wrapper is now
// `android/.../ui/anim/SystemAnimations.kt` (`rememberSystemAnimationsEnabled`)
// and it calls [animationsEnabled] for the value; `shared/.../ui/anim/Motion.kt`
// keeps the tokens and reads only `LocalAnimationsEnabled`.
//
// Shape: an object with one function, not a `val`, because the live-updating
// observer needs a `Context` and a lifecycle. The *value* is therefore polled per
// read; `Motion.rememberSystemAnimationsEnabled()` (S3) wraps this in the
// `ContentObserver`-driven Compose state, so the re-registration stays in one
// place and this object stays a total function.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

/** The system animation scale, as one boolean. */
expect object AnimScale {

    /**
     * `true` while the OS allows animations (scale > 0).
     *
     * Android: `Settings.Global.ANIMATOR_DURATION_SCALE`, defaulting to `1f` —
     * exactly the read `Motion.readAnimationScale` did. Before the host has
     * installed its context the answer is `true` (fail open: showing motion is
     * the behaviour the app shipped with).
     *
     * Desktop: reads the GTK "enable animations" setting when it is readable,
     * otherwise `true`.
     */
    fun animationsEnabled(): Boolean
}
