package com.aegis.chat.ui

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.aegis.chat.R
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import com.aegis.chat.AppInfo
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------------
// Settings tab. Every colour here comes from MaterialTheme.colorScheme, so the
// whole page repaints when the theme accent changes.
// ---------------------------------------------------------------------------

/**
 * In-process scroll offset for the settings page. Navigating to a sub-page
 * replaces the whole screen, so `remember` state would be lost; this small
 * holder keeps the position when the user comes back.
 */
private object SettingsScrollMemory {
    var offset: Int = 0
}

/**
 * "实时后台" switch: default OFF (the system checks messages about every 15
 * minutes). Turning it on asks the data layer to keep a low-priority foreground
 * connection; chat-dev's service reads this same preference file.
 */
object RealtimeBackgroundPrefs {
    private const val PREFS_NAME = "chatui_realtime_background"
    private const val KEY_ENABLED = "enabled"
    private var appContext: android.content.Context? = null
    private var prefs: android.content.SharedPreferences? = null

    var enabled: Boolean by mutableStateOf(false)
        private set

    fun attach(context: android.content.Context) {
        val app = context.applicationContext
        if (appContext === app) return
        appContext = app
        prefs = app.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
        enabled = prefs?.getBoolean(KEY_ENABLED, false) ?: false
    }

    fun setEnabled(context: android.content.Context, value: Boolean) {
        attach(context)
        enabled = value
        prefs?.edit()?.putBoolean(KEY_ENABLED, value)?.apply()
    }
}

@Composable
fun SettingsTab(state: HomeUiState, actions: HomeActions) {
    val context = LocalContext.current
    var hasCustomBackground by remember { mutableStateOf(CustomChatBackground.hasCustomBackground()) }
    var realtimeBackground by remember { mutableStateOf(RealtimeBackgroundPrefs.enabled) }
    var backgroundRunOpen by remember { mutableStateOf(false) }
    var languageOpen by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        CustomChatBackground.attach(context)
        NotificationPrefsStore.attach(context)
        RealtimeBackgroundPrefs.attach(context)
        AppLanguage.attach(context)
        realtimeBackground = RealtimeBackgroundPrefs.enabled
    }
    val storedNotificationPrefs = NotificationPrefsStore.current
    // Keep the scroll position across "settings → sub-page → back".
    val scrollState = remember { ScrollState(SettingsScrollMemory.offset) }
    LaunchedEffect(scrollState) {
        snapshotFlow { scrollState.value }.collect { offset ->
            SettingsScrollMemory.offset = offset
        }
    }

    val themeSubtitle = if (state.themeLabel.startsWith("跟随壁纸")) {
        "跟随壁纸（Monet）"
    } else {
        "跟随主题：${state.themeLabel}"
    }
    val backgroundSubtitle = if (hasCustomBackground) {
        "自定义图片（本机）"
    } else {
        "跟随主题色 · 无图片"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(vertical = 8.dp),
    ) {
        SectionLabel(stringResource(R.string.settings_general))
        SettingRow(
            Icons.Filled.Language,
            stringResource(R.string.settings_language),
            AppLanguage.labelFor(AppLanguage.currentTag),
            onClick = { languageOpen = true },
        )
        SettingRow(
            Icons.Filled.Notifications,
            stringResource(R.string.settings_notifications),
            storedNotificationPrefs.summary,
            onClick = actions.onOpenNotifications,
        )
        SettingRow(
            icon = Icons.Filled.BatterySaver,
            title = stringResource(R.string.settings_realtime_background),
            subtitle = if (realtimeBackground) {
                stringResource(R.string.settings_realtime_background_sub_on)
            } else {
                stringResource(R.string.settings_realtime_background_sub_off)
            },
            onClick = {
                val next = !realtimeBackground
                RealtimeBackgroundPrefs.setEnabled(context, next)
                realtimeBackground = next
            },
            trailing = {
                Switch(
                    checked = realtimeBackground,
                    onCheckedChange = { checked ->
                        RealtimeBackgroundPrefs.setEnabled(context, checked)
                        realtimeBackground = checked
                    },
                )
            },
        )
        SettingRow(
            icon = Icons.Filled.BatteryChargingFull,
            title = stringResource(R.string.settings_background_run),
            subtitle = stringResource(R.string.settings_background_run_sub),
            onClick = { backgroundRunOpen = true },
        )
        SettingRow(
            Icons.Filled.Wallpaper,
            stringResource(R.string.settings_chat_background),
            backgroundSubtitle,
            onClick = actions.onOpenChatBackground,
        )
        SettingRow(
            Icons.Filled.Palette,
            stringResource(R.string.settings_theme_color),
            themeSubtitle,
            onClick = actions.onOpenThemeColors,
        )
        SettingRow(
            Icons.Filled.DarkMode,
            stringResource(R.string.settings_night_mode),
            "${state.nightModeLabel} · 深色下背景同样跟随主题",
            onClick = actions.onOpenNightMode,
        )
        SectionLabel(stringResource(R.string.settings_server))
        if (state.isOwner) {
            SettingRow(
                Icons.Filled.Groups,
                stringResource(R.string.settings_server_admin),
                stringResource(R.string.settings_server_admin_sub),
                onClick = actions.onOpenAdmin,
            )
            SettingRow(
                Icons.Filled.Timer,
                stringResource(R.string.settings_server_settings),
                stringResource(R.string.settings_server_settings_sub),
                onClick = actions.onOpenServerSettings,
            )
        }
        SectionLabel(stringResource(R.string.settings_account_security))
        SettingRow(
            Icons.Filled.DeleteForever,
            stringResource(R.string.settings_delete_account),
            stringResource(R.string.settings_delete_account_sub),
            danger = true,
            onClick = actions.onDeleteAccount,
        )
        SectionLabel(stringResource(R.string.settings_other))
        if (state.e2eeStatus.isNotBlank()) {
            SettingRow(
                Icons.Filled.Lock,
                stringResource(R.string.settings_e2ee),
                state.e2eeStatus,
                onClick = actions.onOpenE2eeInfo,
            )
        }
        SectionLabel(stringResource(R.string.settings_help))
        SettingRow(
            Icons.Filled.UploadFile,
            stringResource(R.string.settings_help_export),
            stringResource(R.string.settings_help_export_sub),
            onClick = actions.onExportLogs,
        )
        SettingRow(Icons.Filled.Info, stringResource(R.string.settings_about), onClick = actions.onOpenAbout)
        SettingRow(
            Icons.Filled.SwapHoriz,
            stringResource(R.string.settings_switch_account),
            stringResource(R.string.settings_switch_account_sub),
            onClick = actions.onSwitchAccount,
        )
        SettingRow(Icons.Filled.Logout, stringResource(R.string.settings_logout), danger = true, onClick = actions.onLogout)
        Text(
            text = "Chat UI ${AppInfo.versionName} · 自托管客户端",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 24.dp),
        )
    }

    if (backgroundRunOpen) {
        BackgroundRunSettingsDialog(onDismiss = { backgroundRunOpen = false })
    }
    if (languageOpen) {
        LanguageDialog(
            currentTag = AppLanguage.currentTag,
            onSelect = { tag ->
                AppLanguage.set(context, tag)
                languageOpen = false
            },
            onDismiss = { languageOpen = false },
        )
    }
}

/** In-app language picker (Task-40): follow system or one of the 5 languages. */
@Composable
private fun LanguageDialog(
    currentTag: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_language_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                AppLanguage.options.forEach { option ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(option.tag) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = option.tag == currentTag,
                            onClick = { onSelect(option.tag) },
                        )
                        Text(option.label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
                Text(
                    stringResource(R.string.settings_language_restart_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_done)) }
        },
    )
}

/**
 * Background-run guidance. Android itself offers "ignore battery optimizations";
 * Chinese OEM ROMs hide auto-start behind vendor settings, so each row opens the
 * matching system page and silently falls back to the app-details page.
 */
@Composable
private fun BackgroundRunSettingsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("后台运行设置") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "为了让消息/来电及时送达，可以允许本应用在后台运行。不同手机厂商的设置路径不同，" +
                        "下面这些入口会自动跳到对应的系统页面。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                BackgroundRunRow(
                    title = "忽略电池优化（推荐）",
                    subtitle = "系统不再因为省电而冻结连接",
                    onClick = { openIgnoreBatteryOptimizations(context) },
                )
                BackgroundRunRow(
                    title = "三星：电池 → 后台使用限制",
                    subtitle = "把「聊天」加入“从不休眠的应用”",
                    onClick = { openOemBackgroundSettings(context, Oem.Samsung) },
                )
                BackgroundRunRow(
                    title = "小米：自启动 / 省电策略",
                    subtitle = "允许自启动，并把省电策略改成“无限制”",
                    onClick = { openOemBackgroundSettings(context, Oem.Xiaomi) },
                )
                BackgroundRunRow(
                    title = "华为：应用启动管理",
                    subtitle = "关闭“自动管理”，允许后台活动",
                    onClick = { openOemBackgroundSettings(context, Oem.Huawei) },
                )
                BackgroundRunRow(
                    title = "OPPO / vivo：自启动与后台耗电",
                    subtitle = "允许自启动、后台高耗电",
                    onClick = { openOemBackgroundSettings(context, Oem.BbkVivo) },
                )
                BackgroundRunRow(
                    title = "应用详情（通用回退）",
                    subtitle = "在“应用 → 聊天 → 电池/权限”里手动设置",
                    onClick = { openAppDetails(context) },
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
    )
}

@Composable
private fun BackgroundRunRow(title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text("去设置", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    }
}

private enum class Oem { Samsung, Xiaomi, Huawei, BbkVivo }

private fun openIgnoreBatteryOptimizations(context: android.content.Context) {
    val packageUri = Uri.fromParts("package", context.packageName, null)
    try {
        context.startActivity(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        return
    } catch (_: Exception) {
        // Fall through to the battery-optimization list / app details.
    }
    try {
        context.startActivity(
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    } catch (_: Exception) {
        openAppDetails(context)
    }
}

private fun openOemBackgroundSettings(context: android.content.Context, oem: Oem) {
    val candidates = when (oem) {
        Oem.Samsung -> listOf(
            ComponentName("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"),
            ComponentName("com.samsung.android.sm", "com.samsung.android.sm.ui.battery.BatteryActivity"),
        )
        Oem.Xiaomi -> listOf(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            ComponentName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"),
        )
        Oem.Huawei -> listOf(
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
        )
        Oem.BbkVivo -> listOf(
            ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            ComponentName("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
            ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
        )
    }
    for (component in candidates) {
        try {
            context.startActivity(
                Intent().setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return
        } catch (_: Exception) {
            // Try the next candidate, then fall back to app details.
        }
    }
    openAppDetails(context)
}

private fun openAppDetails(context: android.content.Context) {
    try {
        context.startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    } catch (_: Exception) {
        // No settings activity at all on this device; nothing to open.
    }
}

@Composable
fun NotificationsScreen(
    prefs: NotificationPrefs,
    onChange: (NotificationPrefs) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { NotificationPrefsStore.attach(context) }
    // The persisted store is the source of truth; the host-provided value only
    // seeds older call sites. Every toggle is written immediately.
    val stored = NotificationPrefsStore.current
    var notificationsAllowed by remember { mutableStateOf(areNotificationsAllowed(context)) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { notificationsAllowed = areNotificationsAllowed(context) }

    fun save(next: NotificationPrefs) {
        NotificationPrefsStore.update(context, next)
        onChange(next)
    }

    Scaffold(topBar = { AppTopBar("通知", "开关立即保存到本机", onBack = onBack) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // -- Real system notification permission status -------------------
            InfoCard(
                icon = Icons.Filled.Notifications,
                title = if (notificationsAllowed) "系统通知权限：已开启" else "系统通知权限：未开启",
                text = if (notificationsAllowed) {
                    "系统允许本应用发送通知。下面的开关决定哪些会话会提醒、是否响铃或震动。"
                } else {
                    "系统当前屏蔽了本应用的通知，下面的开关不会真的弹出提醒。" +
                        "请在系统设置里允许通知（Android 13 及以上还需要授予通知权限）。"
                },
                container = if (notificationsAllowed) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.errorContainer
                },
                content = if (notificationsAllowed) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onErrorContainer
                },
            )
            if (!notificationsAllowed) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        Button(
                            onClick = {
                                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("申请通知权限") }
                    }
                    OutlinedButton(
                        onClick = { openNotificationSettings(context) },
                        modifier = Modifier.weight(1f),
                    ) { Text("去系统设置") }
                }
            }
            Spacer(Modifier.height(12.dp))

            Text("接收哪些消息的通知", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            SwitchRow("私聊消息", stored.privateChats) { save(stored.copy(privateChats = it)) }
            SwitchRow("频道消息", stored.channels) { save(stored.copy(channels = it)) }
            SwitchRow("群聊消息", stored.groups) { save(stored.copy(groups = it)) }
            HorizontalDivider(Modifier.padding(vertical = 12.dp))
            Text("提醒方式", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            SwitchRow("声音", stored.sound) { save(stored.copy(sound = it)) }
            SwitchRow("震动", stored.vibrate) { save(stored.copy(vibrate = it)) }
            Spacer(Modifier.height(16.dp))
            Text(
                text = "当前：${stored.summary} · " +
                    "声音" + (if (stored.sound) "开" else "关") +
                    " / 震动" + (if (stored.vibrate) "开" else "关"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "开关保存在本机（SharedPreferences），重启应用后仍然生效；" +
                    "所有服务器的通知会合并显示，消息能否实时送达取决于系统后台策略" +
                    "（可在设置页的“实时后台”里调整）。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** True when the OS currently allows this app to post notifications. */
private fun areNotificationsAllowed(context: android.content.Context): Boolean =
    NotificationManagerCompat.from(context).areNotificationsEnabled()

/** Opens the system notification settings for this app (ROM fallbacks included). */
private fun openNotificationSettings(context: android.content.Context) {
    val appSettings = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    try {
        context.startActivity(appSettings)
        return
    } catch (_: Exception) {
        // Fall through to the app-details page.
    }
    try {
        context.startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    } catch (_: Exception) {
        // No settings activity at all on this device; nothing else to open.
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

// ---------------------------------------------------------------------------
// Chat background: theme default or a locally picked picture.
// ---------------------------------------------------------------------------

@Composable
fun ChatBackgroundScreen(
    selected: ChatBackground,
    onSelect: (ChatBackground) -> Unit,
    onBack: () -> Unit,
    /**
     * Per-server/account scope (`CustomChatBackground.scopeKeyFor(serverId, accountId)`).
     * Defaults to the install-wide background.
     */
    scopeKey: String = CustomChatBackground.DEFAULT_SCOPE,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var customPath by remember(scopeKey) { mutableStateOf(CustomChatBackground.backgroundPath(scopeKey)) }
    LaunchedEffect(Unit) { CustomChatBackground.attach(context) }

    val pickLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            error = null
            val path = CustomChatBackground.setBackground(context, uri, scopeKey)
            busy = false
            if (path == null) {
                error = "读取图片失败，请重新选择一张"
            } else {
                customPath = path
                // The host keeps a colour preset value; reset it so the custom
                // picture (rendered by ChatBackgroundLayer) is what users see.
                onSelect(ChatBackground.Default)
            }
        }
    }

    Scaffold(topBar = { AppTopBar("聊天背景", "主题默认或本机图片", onBack = onBack) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "聊天页背景默认跟随主题色（换主题时一起变）；也可以选一张本机照片，" +
                    "图片居中裁切并叠加 40% 蒙层，保证消息文字清晰可读。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Text(
                "主题默认",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            ThemeDefaultTile(
                selected = customPath == null,
                onClick = {
                    CustomChatBackground.clearBackground(context, scopeKey)
                    customPath = null
                    error = null
                    onSelect(ChatBackground.Default)
                },
            )

            Text(
                "自定义图片",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            CustomBackgroundPreview(path = customPath)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        pickLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(if (customPath == null) "从相册选择图片" else "更换图片")
                }
                if (customPath != null) {
                    OutlinedButton(
                        onClick = {
                            CustomChatBackground.clearBackground(context, scopeKey)
                            customPath = null
                            error = null
                            onSelect(ChatBackground.Default)
                        },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    ) { Text("移除图片") }
                }
            }
            if (busy) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("正在保存图片…", style = MaterialTheme.typography.bodySmall)
                }
            }
            error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            Text(
                "图片保存在本机应用私有目录，不上传服务器；按当前服务器账号分别保存" +
                    "（未指定账号时整机生效）。恢复默认会删除本机图片。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = {
                    CustomChatBackground.clearBackground(context, scopeKey)
                    customPath = null
                    error = null
                    onSelect(ChatBackground.Default)
                },
                enabled = !busy && (customPath != null || selected != ChatBackground.Default),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
            ) { Text("恢复默认背景") }
        }
    }
}

/** Preview of the pure theme background (no picture). */
@Composable
private fun ThemeDefaultTile(
    selected: Boolean,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(96.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.background)
                .then(
                    if (selected) {
                        Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(16.dp))
                    } else {
                        Modifier
                    },
                ),
        ) {
            // Miniature of the app: top bar + bubbles + bottom bar, all theme roles.
            Column(Modifier.fillMaxSize()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(16.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainer),
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        Modifier
                            .weight(1f)
                            .height(22.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    )
                    Box(
                        Modifier
                            .weight(1f)
                            .height(22.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                    )
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(16.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainer),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("跟随主题（当前配色）", style = MaterialTheme.typography.labelMedium)
            if (selected) {
                Spacer(Modifier.size(8.dp))
                TagPill("已选")
            }
        }
    }
}

/** Preview of the picked picture, with the same scrim the chat page uses. */
@Composable
private fun CustomBackgroundPreview(path: String?) {
    val picture by produceState<ImageBitmap?>(initialValue = null, path) {
        value = if (path.isNullOrBlank()) null else loadLocalBitmap(path)
    }
    val lightTheme = MaterialTheme.colorScheme.background.luminance() > 0.5f
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(150.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        val shown = picture
        if (shown != null) {
            Image(
                bitmap = shown,
                contentDescription = "自定义聊天背景预览",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        if (lightTheme) Color.White.copy(alpha = 0.40f) else Color.Black.copy(alpha = 0.45f),
                    ),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(10.dp),
            ) {
                TagPill("40% 蒙层预览")
            }
        } else {
            Text(
                "还没有选择图片",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Theme colour picker.
// ---------------------------------------------------------------------------

@Composable
fun ThemeColorsScreen(
    selected: ThemeAccent,
    monet: Boolean,
    onToggleMonet: (Boolean) -> Unit,
    onSelect: (ThemeAccent) -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(topBar = { AppTopBar("主题颜色", "全局生效", onBack = onBack) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            InfoCard(
                icon = Icons.Filled.Palette,
                title = themeStateLabel(selected, monet),
                text = "页面背景、顶栏、底部导航栏、设置/我的/通讯录和聊天默认背景会一起换成这套配色；" +
                    "深色模式下自动使用对应的暗色方案。",
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.tertiary),
                )
                Column(Modifier.weight(1f)) {
                    Text("跟随壁纸（Monet）", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Android 12 及以上，从系统壁纸取色；关闭后使用下面的固定主题色",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = monet, onCheckedChange = onToggleMonet)
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            Text(
                "固定主题色",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            ThemeAccent.entries.forEach { accent ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(accent) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(accent.lightPrimary),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(accent.label, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            if (!monet && accent == selected) "当前使用" else "点击切换",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (!monet && accent == selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    RadioButton(selected = !monet && accent == selected, onClick = { onSelect(accent) })
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "主题色只影响本机显示，不会同步到服务器。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun NightModeDialog(current: NightMode, onSelect: (NightMode) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("夜间模式") },
        text = {
            Column {
                NightMode.entries.forEach { mode ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(mode) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = mode == current, onClick = { onSelect(mode) })
                        Column {
                            Text(mode.label, style = MaterialTheme.typography.bodyLarge)
                            if (mode == NightMode.Scheduled) {
                                Text(
                                    "到点自动切换，白天自动换回来",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
    )
}
