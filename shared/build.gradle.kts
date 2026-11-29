import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Aegis shared module: Kotlin Multiplatform, one source of truth for
//  - i18n/   (Lang, Strings + 5 languages, LocalStrings, provider)
//  - crypto/ (pure wire codec; the Tink engine stays per-platform for now)
//  - data/   (pure timeline / backoff arithmetic; models follow in phase 2)
//
// Version policy: every plugin version below is copied from `android/build.gradle.kts`
// (AGP 8.13.2, Kotlin 2.3.21) and `desktop/build.gradle.kts` (Kotlin 2.3.21,
// Compose 1.12.2). Keeping them identical is what makes the composite build work
// and keeps the artifacts already in the workspace Gradle cache usable — a
// different patch level would trigger downloads nobody asked for.
plugins {
    kotlin("multiplatform") version "2.3.21"
    // Required by `net/ApiModels.kt`: all 48 wire DTOs are `@Serializable` so the
    // desktop client can decode them with kotlinx-serialization
    // (`X.serializer()`), which is the whole point of the shared wire model.
    // Version MUST equal the Kotlin plugin version above (2.3.21): the serialization
    // compiler plugin is shipped per Kotlin release and refuses a mismatched frontend.
    kotlin("plugin.serialization") version "2.3.21"
    id("com.android.library") version "8.13.2"
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.21"
    id("org.jetbrains.compose") version "1.12.2"
}

// Coordinates the two hosts substitute against (`includeBuild` + dependency
// substitution). Bump together with the hosts, not independently.
group = "com.aegis.chat"
version = "0.1.0"

/**
 * Single source of truth for the E2EE library.
 *
 * Tink has **no** multiplatform artifact: `com.google.crypto.tink:tink` is a
 * plain JVM jar and `tink-android` is an AAR. Declaring either in `commonMain`
 * fails metadata compilation ("no matching variant of com.google.crypto.tink:
 * tink ... commonMainMetadataElements"). So the version is pinned here and the
 * artifact is declared per platform source set — common code must stay free of
 * Tink types and reach it through `expect/actual` (see
 * `src/androidMain/kotlin/com/aegis/chat/crypto/PENDING-MOVE.md`).
 */
val tinkVersion = "1.24.0"

kotlin {
    androidTarget {
        compilerOptions {
            // Same bytecode level as android/app (JvmTarget.JVM_17).
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    // The desktop client's target name; creates the `desktopMain` source set.
    jvm("desktop") {
        compilerOptions {
            // 17 (not 21): the desktop host runs on 21, and 17 bytecode keeps the
            // module loadable from the Android side of the graph too.
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    sourceSets {
        val commonMain by getting {
            dependencies {
                // 显式坐标（CMP 1.12 起 `compose.runtime` 这类访问器已废弃，会被当成构建错误）
                implementation("org.jetbrains.compose.runtime:runtime:1.9.1")
                implementation("org.jetbrains.compose.foundation:foundation:1.9.1")
                // `data/Message.kt` 的 `senderColor: Color?` 需要 ui-graphics
                implementation("org.jetbrains.compose.ui:ui:1.9.1")
                implementation("org.jetbrains.compose.material3:material3:1.9.0")
                // JetBrains 在 1.7.3 之后不再发布 KMP 图标；core 提供 Icons/Icons.Filled，
                // extended 提供 85 个只有它有的图标（详见原注释）
                implementation("org.jetbrains.compose.material:material-icons-core:1.7.3")
                implementation("org.jetbrains.compose.material:material-icons-extended:1.7.3")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
            }
        }

        val androidMain by getting {
            dependencies {
                implementation("com.google.crypto.tink:tink-android:$tinkVersion")
                implementation("androidx.activity:activity-compose:1.9.3")
                implementation("com.google.zxing:core:3.5.3")
            }
        }

        val desktopMain by getting {
            dependencies {
                implementation("com.google.crypto.tink:tink:$tinkVersion")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
                implementation("com.google.zxing:core:3.5.3")
            }
        }

        // 两个 JVM 目标共享的中间源集（MigrateClient 用 java.io/java.security）
        val jvmCommonMain = create("jvmCommonMain") { dependsOn(commonMain) }
        androidMain.dependsOn(jvmCommonMain)
        desktopMain.dependsOn(jvmCommonMain)
    }
}

// The `java.time` backport for the Android target. Declared as a project-level
// AGP configuration (not a source-set dependency), which is why it cannot live
// inside `androidMain.dependencies { }`. String notation on purpose: this is a
// KMP script, and the Kotlin-DSL accessor for an AGP configuration is not
// guaranteed to be generated here, `add()` always resolves it by name.
dependencies {
    add("coreLibraryDesugaring", "com.android.tools:desugar_jdk_libs:2.1.5")
}

android {
    // Must not collide with app (`com.aegis.chat`) or desktop (`com.aegis.desktop`):
    // a library namespace is the R class + generated manifest package.
    namespace = "com.aegis.chat.shared"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // `androidMain/.../net/WireTime.android.kt` uses java.time (8 call
        // sites: Instant / OffsetDateTime / LocalDateTime / DateTimeFormatter /
        // ZoneId) while minSdk is 24 — API 26 for `java.time`, so without
        // desugaring the AAR would NoClassDefFoundError on Android 7/8.
        //
        // A library module is never dexed on its own: the consuming app's D8
        // rewrites the classes of every dex input, including this AAR, so the
        // *app* flag (android/app/build.gradle.kts) is what fixes the crash. The
        // flag here is the module's half of the contract — it keeps
        // desugar_jdk_libs on the android target's compile classpath, stops
        // Lint's NewApi from flagging these APIs, and keeps the module honest if
        // another host app ever consumes it without the flag.
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures {
        // Resources are not part of this module: copy lives in Kotlin `Strings`,
        // so no res/ and no BuildConfig.
        buildConfig = false
    }
}
