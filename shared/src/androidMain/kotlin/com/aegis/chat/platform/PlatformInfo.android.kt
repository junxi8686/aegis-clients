// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// Android actual of `PlatformInfo`.
//
// `appVersion` reads `PackageManager` instead of `BuildConfig`: this module sets
// `buildConfig = false` (it has no `res/`), and the version string that matters is
// the *installed* one anyway — a host that renames or re-versions the APK still
// gets the truth. That is the same value `AppInfo.versionName` (BuildConfig) held
// for the app module, so 设置 → 关于 and `VersionCompat.assess` keep agreeing.
//
// `isTestHarness` is the exact probe `Screens.kt` runs before opening real
// sockets in Robolectric tests, moved here so the shared copy inherits it.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

import android.os.Build

actual object PlatformInfo {

    actual val platformName: String = "Android"

    actual val osVersion: String = Build.VERSION.RELEASE.orEmpty()

    /** `0.1.10` for the current app build; `"unknown"` before the host installed its context. */
    actual val appVersion: String
        get() {
            val context = AndroidPlatform.appContextOrNull() ?: return "unknown"
            return runCatching {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: "unknown"
        }

    actual val sdkInt: Int = Build.VERSION.SDK_INT

    actual val isTestHarness: Boolean =
        Build.FINGERPRINT.contains("robolectric", ignoreCase = true) ||
            Build.PRODUCT.orEmpty().contains("robolectric", ignoreCase = true) ||
            Build.MODEL.orEmpty().contains("robolectric", ignoreCase = true)
}
