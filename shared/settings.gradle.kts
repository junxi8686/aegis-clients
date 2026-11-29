// Aegis shared module — one Kotlin Multiplatform build, consumed by BOTH clients.
//
//   android/  (Gradle 8.x / AGP 8.13.2 / Kotlin 2.3.21)  ─┐
//   desktop/  (Gradle 8.x / Kotlin 2.3.21 / JVM 21)      ─┴─► includeBuild("../shared")
//
// Repositories: `google()` is required for the Android target (androidx.compose
// artifacts and AGP itself); `mavenCentral()` carries Kotlin/Compose
// Multiplatform, coroutines, serialization and Tink. Deliberately no JetBrains
// Space "compose/dev" repo — see desktop/settings.gradle.kts for why that
// network stalls here and nothing in this module needs a dev build.
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

// Matches the `rootProject.name` convention of the two host builds
// ("ChatUI" / "aegis-desktop"). The included build is its own project, so the
// hosts address it as a normal module: com.aegis.chat:shared.
rootProject.name = "aegis-shared"
