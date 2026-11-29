import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use(::load)
}

// Robolectric writes a download lock and its jar cache below user.home, which
// is read-only here, so point it at a writable directory that survives cleans.
val robolectricHome = rootProject.file(".robolectric-home").apply { mkdirs() }

// Live backend tests are opt-in. The address (and, for the E2EE disk assertion,
// the server data directory) can be passed as Gradle project properties so a
// long-running Gradle daemon started without the env var still sees them:
//   -PchatuiLiveBaseUrl=http://127.0.0.1:18080 -PchatuiLiveDataDir=<temp dir>
val liveBaseUrl: String = (project.findProperty("chatuiLiveBaseUrl") as String?)
    ?: System.getenv("CHATUI_LIVE_BASE_URL").orEmpty()
val liveDataDir: String = (project.findProperty("chatuiLiveDataDir") as String?)
    ?: System.getenv("CHATUI_LIVE_DATA_DIR").orEmpty()

android {
    namespace = "com.aegis.chat"
    compileSdk = 36

    defaultConfig {
        ndk {
            // 真机只需要这两个架构；x86/x86_64 仅供模拟器，正式包不打包
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
        applicationId = "com.aegis.chat"
        minSdk = 24
        targetSdk = 36
        // Kept in lockstep with the 0.1.10 backend: `VersionCompat.assess` reads
        // BuildConfig.VERSION_NAME, so a stale value here makes a current client
        // show "服务器比你新" instead of "版本一致". compare() splits on '.', so
        // "0.1.10" sorts above "0.1.9" (multi-digit segments are fine).
        versionCode = 9
        versionName = "1.0"

        // Optional self-hosted TURN relay for calls. Empty = STUN-only (calls
        // can fail on symmetric NAT). Set at build time, e.g.:
        //   -PchatuiTurnUrl=turn:turn.example.com:3478
        //   -PchatuiTurnUsername=user -PchatuiTurnPassword=secret
        // or the CHATUI_TURN_URL / CHATUI_TURN_USERNAME / CHATUI_TURN_PASSWORD
        // environment variables. Credentials are baked into the APK (M1 limit).
        fun configValue(property: String, env: String): String =
            ((project.findProperty(property) as String?) ?: System.getenv(env)).orEmpty()
        buildConfigField("String", "TURN_URL", "\"${configValue("chatuiTurnUrl", "CHATUI_TURN_URL")}\"")
        buildConfigField(
            "String",
            "TURN_USERNAME",
            "\"${configValue("chatuiTurnUsername", "CHATUI_TURN_USERNAME")}\"",
        )
        buildConfigField(
            "String",
            "TURN_PASSWORD",
            "\"${configValue("chatuiTurnPassword", "CHATUI_TURN_PASSWORD")}\"",
        )
    }

    signingConfigs {
        if (keystoreProperties.isNotEmpty()) {
            create("release") {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // 正式包：开 R8 裁剪 + 资源压缩（体积能降到原来的 1/3 左右）
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (keystoreProperties.isNotEmpty()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // `java.time` (Instant / LocalDate / LocalTime / DateTimeFormatter /
        // ZoneId / OffsetDateTime / Duration) only exists from API 26, and
        // minSdk is 24. Without desugaring every such call compiles fine and
        // then dies at runtime on Android 7/8 with NoClassDefFoundError — in
        // this app that is *every message timestamp*, so it is a hard crash on
        // the first chat screen, not an edge case.
        //
        // Core library desugaring rewrites those references in the dex, for
        // this module's classes **and** for the `shared` AAR (which has its own
        // `java.time` use in `net/WireTime.android.kt`). The backport itself is
        // the `coreLibraryDesugaring` dependency at the bottom of this file.
        // Side effect: Lint's NewApi stops flagging these APIs below API 26.
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures {
        compose = true
        // The UI shows BuildConfig.VERSION_NAME instead of a hard-coded version.
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.systemProperty(
                    "robolectric.dependency.repo.url",
                    "https://maven.aliyun.com/repository/central",
                )
                // The real user home is read-only on this machine, and Robolectric
                // wants to write a download lock + jar cache there.
                it.systemProperty("user.home", robolectricHome.absolutePath)
                // Android 16 (SDK 36) support inside Robolectric pokes at JDK
                // internals; JDK 21 needs these opened explicitly.
                it.jvmArgs(
                    "--add-opens=java.base/java.io=ALL-UNNAMED",
                    "--add-exports=java.base/jdk.internal.access=ALL-UNNAMED",
                )
                // Opt-in live tests read these (empty string = skipped).
                it.systemProperty("chatui.live.baseUrl", liveBaseUrl)
                it.systemProperty("chatui.live.dataDir", liveDataDir)
                it.maxHeapSize = "3g"
            }
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // -----------------------------------------------------------------------
    // `java.time` backport for minSdk 24 (see compileOptions above). This is a
    // `coreLibraryDesugaring` dependency, not `implementation`: it does not go
    // into the compile classpath as a normal library, D8/L8 uses it to give the
    // dex the `j$.time.*` classes the rewritten call sites link against.
    //
    // Version 2.1.5 is the current 2.x release and is required as 2.x by
    // compileSdk 36 (compileSdk 35+ rejects the 1.x line); AGP 8.13.2 is well
    // above its floor. The artifact lives on **Google's Maven** (`google()` in
    // settings.gradle.kts) — it is *not* on Maven Central, so a repository
    // policy that only declares mavenCentral() would fail to resolve it.
    // Its POM pulls com.android.tools:desugar_jdk_libs_configuration:2.1.5
    // (also from Google's Maven) — both are new downloads on a cold cache.
    // -----------------------------------------------------------------------
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")

    implementation(platform("androidx.compose:compose-bom:2026.06.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    // Best-effort 15-minute background sync when the realtime FGS is off.
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    // Server invite QR code (pure Java, works on the JVM screenshot tests too).
    implementation("com.google.zxing:core:3.5.3")
    // REST + WebSocket client for the self-hosted backend.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Client-side E2EE primitives (X25519 hybrid encryption + AES-GCM).
    implementation("com.google.crypto.tink:tink-android:1.24.0")
    // In-app live camera preview for WeChat-style QR scanning.
    implementation("androidx.camera:camera-core:1.4.2")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    // WebRTC for 1:1 voice/video calls (org.webrtc API, native libs per ABI).
    implementation("io.github.webrtc-sdk:android:125.6422.07")

    // -----------------------------------------------------------------------
    // `shared/` — the Kotlin Multiplatform module both clients compile against
    // (i18n copy, pure crypto wire format, `Message` / `ChatTimeline`, and the
    // JSON-free wire DTOs of `com.aegis.chat.net`).
    //
    // The coordinate is substituted by the composite build registered in
    // `settings.gradle.kts` (`includeBuild("../shared")`), so this is the local
    // project, not a published artifact. Package names are unchanged, which is
    // why not one `import com.aegis.chat.*` line in this module changed.
    //
    // Everything this module used to compile itself and that now lives in the
    // AAR **must stay deleted here**: the same FQN in the app sources and in the
    // dependency is "type defined multiple times" at dexing time. Phase 2
    // removed `i18n/{Strings*,Lang,LocalStrings}`, `crypto/{Base64Codec,
    // CryptoCodec,CryptoException}`, `data/{MessageStatus,SeqGap,
    // ReconnectBackoff}`, `data/ChatTimeline.kt` and the DTO half of
    // `net/ApiModels.kt`; phase 2.5 (task-52) also removed
    // `i18n/StringsProvider.kt`, so the i18n bridge
    // (`ProvideStrings` / `stringsNow` / `Lang` / `SelectedLangTag`) has exactly
    // one owner: `shared`. This module keeps only `ui/Localization.kt`
    // (`AppLanguage`), which owns the preference + `LocaleManager` + the
    // `Configuration` wrapper and hands its tag to `shared`'s `SelectedLangTag`.
    // Do not re-add a file under `app/src/main/java/com/aegis/chat/i18n/`:
    // `compileDebugKotlin` stays green and only `assembleDebug` reports it.
    // -----------------------------------------------------------------------
    implementation("com.aegis.chat:shared")

    // Screenshot tests: Compose rendered by Robolectric on the JVM, so the UI
    // can be verified without an emulator or a connected phone.
    testImplementation(platform("androidx.compose:compose-bom:2026.06.01"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.17")
    testImplementation("androidx.test:core-ktx:1.6.1")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    // TLS certificate-pinning tests: a local HTTPS server with a test cert.
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

