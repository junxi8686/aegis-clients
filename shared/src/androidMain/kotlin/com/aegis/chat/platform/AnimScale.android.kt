// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// Android actual of `AnimScale`.
//
// Lifted from `ui/anim/Motion.kt`:
//
//   Settings.Global.getFloat(context.contentResolver,
//                           Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
//
// Failure modes are the same and both mean "animate": no context installed yet
// (unit tests, previews) and any `SecurityException` on OEM ROMs.
//
// Live updates are *not* handled here — the `ContentObserver` /
// `DisposableEffect` pair lives in `android/.../ui/anim/SystemAnimations.kt`
// (S3-a) as `rememberSystemAnimationsEnabled()`, which polls this function on
// every change. That keeps this object a total function that also works off the
// main thread (e.g. from a notification builder).
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

import android.provider.Settings

actual object AnimScale {

    actual fun animationsEnabled(): Boolean {
        val context = AndroidPlatform.appContextOrNull() ?: return true
        val scale = runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            )
        }.getOrDefault(1f)
        return scale > 0f
    }
}
