// ── SHARED (phase 3 / S1) ────────────────────────────────────────────────────
// What the app knows about the machine it is running on.
//
// Replaces three Android-only reads that the UI did directly:
//  - `BuildConfig.VERSION_NAME` (via `AppInfo.versionName`) in the profile/about
//    screen and in `VersionCompat.assess` — shared has `buildConfig = false`, so
//    the Android actual reads it from `PackageManager` instead, which is the same
//    string and cannot drift from the APK;
//  - `Build.VERSION.SDK_INT` in `SettingsTab` / `SecretChatPrivacy`;
//  - the Robolectric probe in `Screens.kt` (`Build.FINGERPRINT.contains(...)`),
//    which exists so JVM screenshot tests never open real sockets.
//
// Everything is a `val` on an object: these facts do not change at runtime, and
// Compose call sites can read them during composition without a `remember`.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.platform

/**
 * Host identity.
 *
 * `platformName` / `osVersion` / `appVersion` are the three every screen may
 * show; `sdkInt` / `isTestHarness` are the two behavioural switches the UI
 * already depended on.
 */
expect object PlatformInfo {

    /** `"Android"` or `"Desktop"`. Never localised — it goes into diagnostics. */
    val platformName: String

    /** Human-readable OS version: Android `Build.VERSION.RELEASE`, desktop `os.name + " " + os.version`. */
    val osVersion: String

    /**
     * Version shown in 设置 → 关于 and sent to `/server/info` version checks.
     *
     * Android: `PackageManager.getPackageInfo(...).versionName` (today `0.1.10`).
     * Desktop: the JVM's implementation version, else `"0.1.0"` — see the desktop
     * actual for the override property.
     */
    val appVersion: String

    /** Android API level; `0` on desktop. Gates `Settings.Global` / `LocaleManager` paths. */
    val sdkInt: Int

    /**
     * `true` under Robolectric / screenshot tests.
     *
     * Android checks `FINGERPRINT`/`PRODUCT`/`MODEL` for `"robolectric"` exactly
     * as `Screens.kt` does; desktop is always `false`.
     */
    val isTestHarness: Boolean
}
