// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// Desktop actual of `PlatformInfo`.
//
// `appVersion` has three sources, in order:
//  1. `-Daegis.appVersion=…` — what the desktop host's launcher passes, so a dev
//     build can say which commit it is;
//  2. the jar's `Implementation-Version` (present when packaged with
//     `jpackage` / a manifest-ed fat jar);
//  3. `"0.1.0"`, which is exactly what `desktop/.../BuildInfo.kt` hard-codes today
//     (`APP_VERSION`). Reading it here means one owner once S6 deletes that file.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

actual object PlatformInfo {

    actual val platformName: String = "Desktop"

    actual val osVersion: String =
        "${System.getProperty("os.name").orEmpty()} ${System.getProperty("os.version").orEmpty()}"
            .trim()

    actual val appVersion: String
        get() = System.getProperty("aegis.appVersion")?.takeIf { it.isNotBlank() }
            ?: runCatching { PlatformInfo::class.java.`package`?.implementationVersion }.getOrNull()
            ?: "0.1.0"

    /** No API levels off Android. `0` is what `Build.VERSION.SDK_INT` comparisons expect. */
    actual val sdkInt: Int = 0

    /** `true` only when a test harness sets `-Daegis.testHarness=true` (headless desktop tests). */
    actual val isTestHarness: Boolean =
        System.getProperty("aegis.testHarness")?.equals("true", ignoreCase = true) == true
}
