// Aegis desktop client — independent Gradle build.
// Lives next to `android/` but shares nothing with it: no AGP, no Android SDK.
//
// Repositories are deliberately limited to Maven Central + the Gradle plugin
// portal: every artifact this build needs (Compose Multiplatform stable,
// Kotlin, OkHttp, Tink) is published there. The JetBrains Space "compose/dev"
// repository stalls on this network, and nothing here needs a dev build.
pluginManagement {
    repositories {
        mavenCentral()
        google()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
        // Compose Multiplatform's desktop artifacts declare androidx modules
        // (collection / annotation / lifecycle) as graph dependencies; they are
        // published on Google's Maven and are needed to resolve the classpath.
        google()
    }
}

rootProject.name = "aegis-desktop"

// ---------------------------------------------------------------------------
// Shared Kotlin Multiplatform module (`shared/`): i18n, the pure crypto wire
// codec and the pure data/crypto arithmetic that both clients run.
//
// Why `includeBuild` instead of `include(":shared")`: this build is JVM-only on
// purpose ("no AGP, no Android SDK", see the header above). A merged build would
// force the `com.android.library` plugin (AGP + an Android SDK lookup) onto this
// build's classpath just to configure a module whose JVM half is all we use.
// A composite build keeps that split: AGP is resolved inside `../shared`, and
// Gradle's variant matching hands us the `jvm("desktop")` variant.
//
// The substitution is live: `build.gradle.kts` declares
//     implementation("com.aegis.chat:shared")
// and the desktop client now consumes the module's `com.aegis.chat.{crypto,net,
// platform,ui}` declarations (theme + appearance + scheme builders, ApiException, the
// crypto wire codec). The Compose Desktop artifacts it needs are declared there
// explicitly (material3-desktop / foundation-desktop), not taken from this
// module's `implementation` deps.
// ---------------------------------------------------------------------------
includeBuild("../shared") {
    dependencySubstitution {
        substitute(module("com.aegis.chat:shared")).using(project(":"))
    }
}
