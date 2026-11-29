pluginManagement {
    repositories {
        maven { url = uri("file:///home/junxi/.m2-aegis") }  // 预置的 desugar 依赖（网络不稳时兜底）
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven { url = uri("file:///home/junxi/.m2-aegis") }  // 预置的 desugar 依赖（网络不稳时兜底）
        google()
        mavenCentral()
    }
}

rootProject.name = "ChatUI"
include(":app")

// ---------------------------------------------------------------------------
// Shared Kotlin Multiplatform module (`shared/`): i18n, the pure crypto wire
// codec and the pure data/crypto arithmetic that both clients run.
//
// Why `includeBuild` (composite build) and not `include(":shared")`:
//  1. `shared/` targets Android **and** JVM, so pulling it into this build would
//     apply the whole KMP + Compose-Multiplatform + `com.android.library` plugin
//     set at configuration time for every consumer — including the desktop build,
//     which deliberately has no AGP on its classpath at all;
//  2. `shared/` must stay buildable on its own (its own settings, its own
//     `gradle.properties` caps, its own publishing coordinates);
//  3. each host keeps its own `pluginManagement`/repository policy, which a
//     merged build would have to reconcile.
//
// Nothing is consumed yet: only the coordinate substitution is registered, so
// this block does not change what `:app` compiles today. Phase 2 switches the
// app over by deleting its own copies and adding
//     implementation("com.aegis.chat:shared")
// which the substitution below resolves to the included build's root project.
//
// Cost: configuring this build now also configures `../shared` (plugin versions
// there are pinned to the same AGP 8.13.2 / Kotlin 2.3.21, which are already in
// the local Gradle cache).
// ---------------------------------------------------------------------------
includeBuild("../shared") {
    dependencySubstitution {
        substitute(module("com.aegis.chat:shared")).using(project(":"))
    }
}
