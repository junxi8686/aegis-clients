// ── ANDROID HOST (phase 3 / S3-b) ───────────────────────────────────────────
// What is left of `ui/Theme.kt` after the palette moved to
// `shared/src/commonMain/.../ui/Theme.kt` (30 of 33 declarations, verbatim).
//
// **Renamed `Theme.kt` → `ChatTheme.kt`** (declarations unchanged, call sites
// unaffected — nobody imports a file). Kotlin puts every top-level declaration of
// `Theme.kt` in package `com.aegis.chat.ui` into the facade class
// `com.aegis.chat.ui.ThemeKt`; keeping the old name here while the shared module
// now produces its own `com.aegis.chat.ui.ThemeKt` would ship two classes with the
// same FQN in the app's dex inputs ("Type … is defined multiple times"). Same
// reason S3-a renamed `Appearance.kt` → `AppearanceStore.kt` and `anim/Motion.kt`
// → `anim/SystemAnimations.kt`.
//
//   ChatUiTheme         the composable that *hosts* the theme. It no longer knows
//                       which palette wins: `appColorScheme(darkTheme, dynamicColor)`
//                       (shared) asks the `DynamicScheme` seam and falls back to
//                       `blueBaselineScheme` — the identical rule the old `when`
//                       block implemented, now shared with desktop.
//   DynamicColorPrefs   莫奈取色 switch; Context + SharedPreferences, stays here.
//   isDynamicColorSupported()  `Build.VERSION.SDK_INT >= S`, now read through the
//                       shared `PlatformInfo.sdkInt` seam (same value, no
//                       `android.os.Build` in this file).
//
// Everything else in this file is host plumbing that has no common equivalent:
// `Activity`/`WindowCompat` for the system bar icon colours, `AppLanguage`'s
// localised `Context`/`Configuration` wrapper, and `ProvideStrings` (shared i18n)
// wrapped around the whole tree so `LocalStrings` follows the app language.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.ui

import android.app.Activity
import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.aegis.chat.i18n.ProvideStrings
import com.aegis.chat.platform.PlatformInfo
import com.aegis.chat.ui.anim.LocalAnimationsEnabled
import com.aegis.chat.ui.anim.rememberSystemAnimationsEnabled

// ---------------------------------------------------------------------------
// 留在 Android 的三件事：莫奈开关（持久化）、平台能力判定、主题宿主。
// 色板本身（AppTypography / AppShapes / 蓝色基线 / 语义色 / 旧 accent 渐变）
// 已整体搬进 shared 的同名文件，包名不变，调用点零改动。
// ---------------------------------------------------------------------------

/** `Build.VERSION_CODES.S` — Android 12, the first release with Monet. */
private const val MONET_MIN_SDK = 31

/**
 * `true` when this device can do Monet (Android 12 / API 31 and up).
 *
 * Reads the shared [PlatformInfo.sdkInt] seam instead of `Build.VERSION.SDK_INT`
 * (S3-b): the value is identical on Android, and `SettingsTab` already reads the
 * same seam, so "can this device do Monet?" has one source. Desktop reports `0`
 * → `false`, which is correct: a JVM window has no wallpaper palette.
 */
fun isDynamicColorSupported(): Boolean = PlatformInfo.sdkInt >= MONET_MIN_SDK

// ---------------------------------------------------------------------------
// 莫奈取色 setting (persisted, Compose-observable).
// ---------------------------------------------------------------------------

/**
 * The 「莫奈取色（跟随壁纸）」 switch, remembered across restarts.
 *
 * Mirrors the [NotificationPrefsStore] pattern: one SharedPreferences file, a
 * Compose-observable value, and reads that never block the first frame
 * (default **on** — Monet is the product default, both per the spec and because
 * the fallback palette is only the safety net).
 *
 * `enabled` is what the app should *use*: on API < 31 there is no Monet, so it
 * reports `false` even though the stored preference is `true` — flipping the
 * device back to Android 12+ keeps the user's choice.
 */
object DynamicColorPrefs {

    private const val PREFS_NAME = "chatui_theme_prefs"
    private const val KEY_DYNAMIC_COLOR = "dynamicColor"

    private var appContext: Context? = null
    private var prefs: android.content.SharedPreferences? = null

    private val state = mutableStateOf(true)

    /** Stored preference, default `true`; Compose-observable. */
    var stored: Boolean
        get() = state.value
        private set(value) {
            state.value = value
        }

    /**
     * What the app actually uses. On API < 31 there is no Monet, so this is
     * `false` there even though [stored] stays `true` — the switch is greyed out
     * but the user's choice is not thrown away.
     */
    val enabled: Boolean
        get() = stored && isDynamicColorSupported()

    fun attach(context: Context) {
        val app = context.applicationContext
        if (appContext === app) return
        appContext = app
        prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        stored = prefs?.getBoolean(KEY_DYNAMIC_COLOR, true) ?: true
    }

    fun setEnabled(context: Context, value: Boolean) {
        attach(context)
        stored = value
        prefs?.edit()?.putBoolean(KEY_DYNAMIC_COLOR, value)?.apply()
    }
}

/**
 * The app theme.
 *
 * @param darkTheme follows the system by default (`isSystemInDarkTheme()`); the
 *   夜间模式 override in settings passes its own value.
 * @param dynamicColor 莫奈取色 (needs API 31+). The host passes
 *   `DynamicColorPrefs.enabled`, whose default is `true`; the parameter itself
 *   defaults to `false` so JVM screenshot tests always render the deterministic
 *   blue baseline instead of whatever the wallpaper happens to be.
 */
@Composable
fun ChatUiTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    // In-app language (Task-40): apply the Configuration wrapper to every
    // Compose screen, so stringResource() and locale formats follow the choice.
    LaunchedEffect(Unit) { AppLanguage.attach(context.applicationContext) }
    val localizedContext = remember(AppLanguage.currentTag) {
        AppLanguage.localizedContext(context)
    }

    // Recomputed on every recomposition on purpose (no `remember`): the Monet
    // switch and the system dark mode must repaint the app immediately.
    // The decision itself lives in shared `appColorScheme` (DynamicScheme seam +
    // blue baseline) — this composable only hosts it.
    val scheme = appColorScheme(dark = darkTheme, dynamicColor = dynamicColor)

    // 系统「动画时长缩放 = 0」→ 全部动效直接呈现终态 (design-guidelines §3).
    val animationsEnabled = rememberSystemAnimationsEnabled()

    // Edge-to-edge is enabled by the activity; only the system bar icon colours
    // need to follow the in-app theme (which may differ from the system setting
    // when the user picks 夜间模式 = 关闭/定时).
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !darkTheme
                controller.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    CompositionLocalProvider(
        LocalContext provides localizedContext,
        LocalConfiguration provides localizedContext.resources.configuration,
        LocalAnimationsEnabled provides animationsEnabled,
    ) {
        // 界面语言（task-52）：`ProvideStrings` 只存在于 shared，app 只把
        // `AppLanguage.currentTag`（→ shared `SelectedLangTag`）交给它。
        // 在这之前没有任何地方包过根节点，读 `LocalStrings` 的 27 处永远拿到
        // StringsZh 默认值，设置里切语言对它们无效；包在这里后，`LocalStrings`
        // 与 `Activity` 侧的 `stringResource`（LocalConfiguration）同步跟随。
        ProvideStrings {
            MaterialTheme(
                colorScheme = scheme,
                typography = AppTypography,
                shapes = AppShapes,
                content = content,
            )
        }
    }
}

/**
 * 旧签名兼容层：主题色选择已取消（回退固定为蓝色基线），`accent` 被忽略，
 * `monet` 等价于 `dynamicColor`。保留是为了让旧的截图/回归调用继续编译。
 */
@Deprecated(
    "主题色已固定为蓝色基线（或莫奈取色），请改用 ChatUiTheme(darkTheme, dynamicColor)",
    ReplaceWith("ChatUiTheme(darkTheme = darkTheme, dynamicColor = monet, content = content)"),
)
@Composable
fun ChatUiTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    accent: ThemeAccent,
    monet: Boolean = false,
    content: @Composable () -> Unit,
) {
    ChatUiTheme(darkTheme = darkTheme, dynamicColor = monet, content = content)
}
