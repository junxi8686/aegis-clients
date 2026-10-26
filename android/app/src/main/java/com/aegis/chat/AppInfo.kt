package com.aegis.chat

/**
 * App-wide metadata. The version shown in the UI comes from Gradle
 * (`versionName` in app/build.gradle.kts) so it can never drift from the APK.
 */
object AppInfo {
    val versionName: String = BuildConfig.VERSION_NAME
}
