import org.jetbrains.compose.desktop.application.dsl.TargetFormat

// Aegis desktop client (Linux first, Compose Multiplatform).
// Kotlin / Compose versions are aligned with the versions already cached by the
// workspace toolchain (android/ uses Kotlin 2.3.21 as well).
plugins {
    kotlin("jvm") version "2.3.21"
    kotlin("plugin.serialization") version "2.3.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.21"
    id("org.jetbrains.compose") version "1.12.2"
}

group = "com.aegis.desktop"
version = "0.1.0"

/** Single source of truth for the WebRTC version (API + native jars). */
val webrtcVersion = "1.0.2"

/**
 * Native libwebrtc artifact for the *build* host: webrtc-java publishes one
 * classifier per platform. Linux x86_64 is the shipped target; the rest are
 * here so a developer on another OS can still run the client.
 */
fun webrtcNativeClassifier(): String {
    val os = System.getProperty("os.name").lowercase()
    val arch = System.getProperty("os.arch").lowercase()
    val aarch64 = arch.contains("aarch64") || arch.contains("arm64")
    return when {
        os.contains("mac") || os.contains("darwin") -> if (aarch64) "macos-aarch64" else "macos-x86_64"
        os.contains("win") -> if (aarch64) "windows-aarch64" else "windows-x86_64"
        aarch64 -> "linux-aarch64"
        arch.startsWith("arm") -> "linux-aarch32"
        else -> "linux-x86_64"
    }
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(compose.desktop.currentOs)
    // Explicit desktop coordinates instead of the deprecated `compose.material3`
    // / `compose.foundation` accessors: the KMP metadata of the plain artifacts
    // pulls androidx modules (google() Maven) that a JVM-only build must not
    // resolve. material3 tracks its own version line (1.9.0), the rest follows
    // the Compose Multiplatform version (1.12.2).
    implementation("org.jetbrains.compose.material3:material3-desktop:1.9.0")
    implementation("org.jetbrains.compose.foundation:foundation-desktop:1.12.2")
    // Icons (Send / Settings / Search / Back …). JetBrains stopped shipping
    // icons after 1.7.3; the vectors are plain ImageVectors and stay binary
    // compatible with the current runtime.
    implementation("org.jetbrains.compose.material:material-icons-core-desktop:1.7.3")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // X25519 HPKE (identity keys / room-key wrapping) + AES-256-GCM, same
    // library and version the Android client uses (com.google.crypto.tink).
    implementation("com.google.crypto.tink:tink:1.24.0")

    // 1:1 voice/video (WebRTC). `webrtc-java` is the JVM API mirroring
    // org.webrtc; the bundled libwebrtc ships as a per-platform classifier jar.
    // Transitivity is off on purpose: the published POM computes the classifier
    // from Maven OS profiles, which Gradle does not evaluate the same way, so
    // the native artifact is added explicitly for the build host. Verified on
    // Debian 13 x86_64 with 1.0.2 (load + offer/answer + ICE CONNECTED, see
    // /tmp/NOTES-desktop-calls.md).
    implementation("dev.onvoid.webrtc:webrtc-java:$webrtcVersion") { isTransitive = false }
    runtimeOnly("dev.onvoid.webrtc:webrtc-java:$webrtcVersion:${webrtcNativeClassifier()}")

    // `shared/` — the Kotlin Multiplatform module (i18n + platform seams + the
    // pure data/crypto arithmetic). This is the line the README of `shared/`
    // calls "phase 2d": the coordinate is substituted by
    // `includeBuild("../shared")` in `settings.gradle.kts`, and variant matching
    // hands us the `jvm("desktop")` target (the androidTarget is never selected
    // because this build has no AGP on its classpath).
    //
    // Required by `Main.kt`, which now installs the platform seams
    // (`DesktopNotifier` / `DesktopWindowController` / `rememberDesktopAppEnv` /
    // `ProvideAppEnv`). Versions are aligned on purpose (Kotlin 2.3.21,
    // Compose Multiplatform 1.12.2) so this adds no new download.
    //
    // Since the 2026-11-28 cutover it also carries what used to be desktop copies:
    // `com.aegis.chat.ui` (ThemeAccent/NightMode/isNightNow + AppTypography/Shapes
    // + buildLightScheme/buildDarkScheme), `com.aegis.chat.net.ApiException`, and
    // `com.aegis.chat.crypto` (the interop proof's *reference* side — it is why
    // this coordinate must resolve to the `jvm("desktop")` variant; see
    // /tmp/NOTES-desktop-cutover.md §6).
    implementation("com.aegis.chat:shared")
}

// ---------------------------------------------------------------------------
// Sources.
//
// `src/android-compat/kotlin/` used to be an extra source dir here: a verbatim
// copy of `android/app/.../crypto/` in the *same* package (`com.aegis.chat.crypto`)
// that the E2EE interop proof compared against. It is gone (2026-11-28) —
//
//  * `shared/` now owns `com.aegis.chat.crypto.{Base64Codec, CryptoCodec,
//    EncryptedPayload, CryptoException + subclasses, CryptoWire, Epochs, Aead}`,
//    so an `android-compat` copy of those in a source set of this build was a
//    genuine `Redeclaration` (same FQN from two modules on one classpath);
//  * the interop proof now compares **shared** against `com.aegis.desktop.crypto`
//    (see `tools/InteropProof.kt`), so an Android copy is not needed as a
//    reference implementation either.
//
// Backup of the deleted tree: /tmp/desktop-compat-bak/ (8 files, 878 lines).
// ---------------------------------------------------------------------------
sourceSets {
    main {
        resources.srcDir("src/main/resources")
    }
}

compose.desktop {
    application {
        mainClass = "com.aegis.desktop.MainKt"
        nativeDistributions {
            packageName = "aegis-desktop"
            packageVersion = "0.1.0"
            description = "Aegis — self-hosted, end-to-end encrypted chat (desktop client)"
            vendor = "Aegis"
            targetFormats(TargetFormat.AppImage, TargetFormat.Deb)
        }
    }
}

/**
 * E2EE interoperability evidence: **shared ↔ desktop** (`com.aegis.chat.crypto` vs
 * `com.aegis.desktop.crypto`).
 *
 * Since `src/android-compat/` is gone, the reference side is the module both
 * clients actually compile against: `com.aegis.chat:shared` → the `jvm("desktop")`
 * variant, resolved through `includeBuild("../shared")`. Running this task is
 * therefore also the first end-to-end check that the coordinate resolves to the
 * JVM variant and that its classes are on the runtime classpath.
 */
tasks.register<JavaExec>("e2eeInteropProof") {
    group = "verification"
    description = "Proves the desktop E2EE port and shared's wire codec agree (payload bytes, AAD, base64, epochs)."
    dependsOn(tasks.named("classes"))
    mainClass.set("com.aegis.desktop.tools.InteropProof")
    classpath = sourceSets.main.get().runtimeClasspath + sourceSets.main.get().output
}

/**
 * Dependency warm-up: resolves every runtime classpath (downloads metadata and
 * artifacts into the Gradle cache) without compiling a single source file.
 */
tasks.register("warmCache") {
    group = "build setup"
    description = "Resolves runtime classpaths only (no compilation)."
    doLast {
        val names = listOf("runtimeClasspath", "compileClasspath", "annotationProcessor", "kapt")
        var nodes = 0
        names.forEach { name ->
            val configuration = configurations.findByName(name) ?: return@forEach
            if (!configuration.isCanBeResolved) return@forEach
            runCatching { configuration.resolve() }
                .onSuccess { files ->
                    nodes += files.size
                    println("resolved $name -> ${files.size} files")
                }
                .onFailure { println("skipped $name: ${it.message}") }
        }
        println("warmCache artifact files: $nodes")
    }
}
