package com.aegis.chat.ui

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.aegis.chat.data.AppVisibility
import com.aegis.chat.data.BackgroundSync
import com.aegis.chat.data.LinkStatusStore
import com.aegis.chat.data.NetworkMonitor
import com.aegis.chat.data.RomAutoStart
import com.aegis.chat.data.SyncProgress
import com.aegis.chat.i18n.LocalStrings
import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow
import kotlinx.coroutines.delay

/**
 * 设置 → 「保活与自启动」入口 + 引导面板（task-19）。
 *
 * The user rejected FCM and a self-hosted push service, so reliability comes from
 * three things the user can actually see and switch on:
 *
 *  1. 通知权限 — without it nothing is ever posted;
 *  2. 忽略电池优化 — without it the process is frozen in Doze;
 *  3. 各 ROM 的「自启动 / 后台运行」— without it the process is killed when the
 *     task is swiped away on MIUI/EMUI/ColorOS/OriginOS/Flyme/One UI.
 *
 * Everything here is a *jump*: the app can only open the vendor page, the user
 * flips the switch. Every jump goes through [RomAutoStart] (ComponentName attempts
 * → battery list → app details) and every failure degrades to a toast-like line
 * of copy instead of a crash.
 *
 * MD3 rules from docs/design-guidelines.md: theme tokens only, rows ≥48dp,
 * animation ≤300ms (and Compose honours the system animation scale automatically).
 */
@Composable
fun NotificationGuideEntry(modifier: Modifier = Modifier) {
    val s = LocalStrings.current
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var summary by remember { mutableStateOf(guideSummary(context)) }

    // 语言切换后立刻重算那一行副标题（不只是等 ON_RESUME）。
    LaunchedEffect(s) { summary = guideSummary(context) }

    // Refresh the subtitle when the user comes back from a system settings page.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) summary = guideSummary(context)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Reuses the shared settings row (ui/Components.kt) so the entry looks exactly
    // like its neighbours: 40dp tinted icon tile, title + summary, chevron.
    Box(modifier.fillMaxWidth()) {
        SettingRow(
            icon = Icons.Filled.NotificationsActive,
            title = s.notifGuideTitle,
            subtitle = summary,
            onClick = { open = true },
        )
    }

    if (open) {
        NotificationGuideSheet(onDismiss = { open = false })
    }
}

/** "通知已允许 · 电池优化已忽略" — one line for the settings subtitle. */
private fun guideSummary(context: Context, strings: Strings = stringsNow()): String {
    val notifications = com.aegis.chat.notify.ChatNotificationManager.canPostNotifications(context)
    val battery = BackgroundSync.isIgnoringBatteryOptimizations(context)
    val realtime = BackgroundSync.isRealtimeEnabled(context)
    val parts = buildList {
        add(if (notifications) strings.notifGuideNotifAllowed else strings.notifGuideNotifDenied)
        add(if (battery) strings.notifGuideBackgroundFree else strings.notifGuideBackgroundLimited)
        if (realtime) add(strings.notifGuideLiveOn)
    }
    return parts.joinToString(" · ")
}

/**
 * The guide itself. Also opened once automatically after the first login (see
 * `MainActivity`), because a user who never finds this screen gets no messages
 * while the app is closed and blames the app.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationGuideSheet(
    onDismiss: () -> Unit,
    /** Called after the sheet was dismissed, so the one-shot prompt is remembered. */
    onSeen: () -> Unit = {},
) {
    val context = LocalContext.current
    val s = LocalStrings.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var status by remember { mutableStateOf(snapshotStatus(context)) }
    var guidanceOpen by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    // The same pure plan the service uses, so the copy cannot drift from reality
    // ("电池优化还开着，后台消息可能延迟到下次打开应用").
    var planWarning by remember {
        mutableStateOf(BackgroundSync.linkPlan(context, loggedIn = true).warning)
    }
    val family = remember { BackgroundSync.romFamily(context) }

    fun refresh() {
        status = snapshotStatus(context)
        planWarning = BackgroundSync.linkPlan(context, loggedIn = true).warning
    }

    ModalBottomSheet(
        onDismissRequest = {
            onSeen()
            onDismiss()
        },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(s.notifGuideHeadline, style = MaterialTheme.typography.titleLarge)
            Text(
                s.notifGuideBody,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                if (family.isDomestic) {
                    s.notifGuideDetected(family.label, family.hint)
                } else {
                    s.notifGuideFamily(family.label, family.hint)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            planWarning?.let { warning ->
                Text(
                    warning,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            GuideStatusRow(
                done = status.notifications,
                title = s.notifAllow,
                detail = if (status.notifications) s.notifAllowedBody else s.notifDeniedBody,
                actionLabel = s.notifOpenSystemSettings,
                onClick = {
                    val opened = openNotificationSettings(context)
                    feedback = if (opened) s.notifOpenedSettings else s.notifNoSettingsPage
                    refresh()
                },
            )
            GuideStatusRow(
                done = status.batteryFree,
                title = s.notifIgnoreBattery,
                detail = if (status.batteryFree) {
                    s.notifBatteryFree
                } else {
                    s.notifBatteryFrozen
                },
                actionLabel = s.setGoToSettings,
                onClick = {
                    val label = RomAutoStart.openBatteryOptimization(context)
                    feedback = if (label != null) s.notifJumpTo(label) else s.notifNoBatteryPage
                    refresh()
                },
            )
            GuideStatusRow(
                done = status.realtimeOn,
                title = s.notifLiveConnection,
                detail = if (status.realtimeOn) {
                    s.notifLiveOnBody
                } else {
                    s.notifLiveOffBody
                },
                actionLabel = if (status.realtimeOn) s.commonDisable else s.commonEnable,
                onClick = {
                    BackgroundSync.setRealtimeEnabled(context, !status.realtimeOn)
                    refresh()
                },
            )

            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            SettingEntryRow(
                icon = Icons.Filled.BatteryChargingFull,
                title = s.notifAutoStartManage(family.label),
                subtitle = family.hint,
                onClick = {
                    val label = RomAutoStart.open(context, family)
                    feedback = if (label != null) s.notifJumped(label) else s.notifNoEntry
                    if (label == null) guidanceOpen = true
                },
            )
            SettingEntryRow(
                icon = Icons.Filled.Refresh,
                title = s.notifCheckNowAction,
                subtitle = s.notifCheckNowBody,
                onClick = {
                    val sent = BackgroundSync.requestManualCheck(context)
                    feedback = if (sent) s.notifCheckStarted else s.notifCheckThrottled
                },
            )

            SettingEntryRow(
                icon = Icons.Filled.OpenInNew,
                title = s.notifManualSteps(family.label),
                subtitle = if (guidanceOpen) s.commonCollapse else s.notifManualStepsBody,
                trailingIcon = if (guidanceOpen) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                onClick = { guidanceOpen = !guidanceOpen },
            )
            AnimatedVisibility(
                visible = guidanceOpen,
                enter = fadeIn(tween(200)) + expandVertically(tween(200)),
                exit = fadeOut(tween(200)) + shrinkVertically(tween(200)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    RomAutoStart.guidance(family).forEachIndexed { index, step ->
                        Text(
                            "${index + 1}. $step",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            feedback?.let { message ->
                Text(
                    message,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            Text(
                s.notifLiveExplanation,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(
                    onClick = {
                        onSeen()
                        onDismiss()
                    },
                ) { Text(s.commonGotIt) }
            }
        }
    }
}

/** Live system state shown in the guide. */
private data class GuideStatus(
    val notifications: Boolean,
    val batteryFree: Boolean,
    val realtimeOn: Boolean,
)

private fun snapshotStatus(context: Context) = GuideStatus(
    notifications = runCatching {
        com.aegis.chat.notify.ChatNotificationManager.canPostNotifications(context)
    }.getOrDefault(true),
    batteryFree = BackgroundSync.isIgnoringBatteryOptimizations(context),
    realtimeOn = BackgroundSync.isRealtimeEnabled(context),
)

private fun openNotificationSettings(context: Context): Boolean = runCatching {
    context.startActivity(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
    true
}.getOrElse {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(android.net.Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        true
    }.getOrDefault(false)
}

/**
 * One line in the guide: a state icon on the left (done / still needs work),
 * title + explanation, and a text action. 56dp tall, whole row is tappable.
 */
@Composable
private fun GuideStatusRow(
    done: Boolean,
    title: String,
    detail: String,
    actionLabel: String,
    onClick: () -> Unit,
) {
    val s = LocalStrings.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // min-height instead of a fixed one: the row grows with the system
            // font scale (design guidelines §4) and still hits the 48dp target.
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = if (done) Icons.Filled.CheckCircle else Icons.Filled.WarningAmber,
            contentDescription = if (done) s.notifStatusSet else s.notifStatusNeedsSetup,
            tint = if (done) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.error
            },
            modifier = Modifier.size(24.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            actionLabel,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/**
 * A settings-style row used both by the guide and by the entry point in
 * `SettingsTab`. Kept local so the guide can be dropped into any settings column
 * without touching the private row helper there.
 */
@Composable
private fun SettingEntryRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    trailingIcon: ImageVector? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
            )
        }
        trailingIcon?.let {
            Icon(
                imageVector = it,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

/**
 * Thin bar at the top of the app: offline / reconnecting.
 *
 * MD3 `LinearProgressIndicator` at 3dp (the task's spec), one line of text under
 * it. It is invisible whenever the socket is healthy, so it never competes with
 * the top app bar; enter/exit is 200ms and Compose skips it entirely when the
 * system animation scale is 0.
 */
@Composable
fun ConnectionStatusBar(modifier: Modifier = Modifier) {
    val status by LinkStatusStore.state.collectAsState()
    // "正在同步 N 条消息" shares the same bar: both cases mean "not all caught up".
    val syncing by SyncProgress.pending.collectAsState()
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    val visible = status.showBanner || syncing > 0
    val label = if (syncing > 0) SyncProgress.describe() else status.label(now)

    LaunchedEffect(status.phase, status.sinceMillis) {
        if (!status.showBanner) return@LaunchedEffect
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000L)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(200)),
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    )
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                    )
                }
            }
        }
    }
}

/**
 * Process-wide keep-alive plumbing, called once from `MainActivity`:
 *  - [NetworkMonitor] registers the one `NetworkCallback` that turns a Wi-Fi /
 *    mobile-data change into an immediate socket retry;
 *  - [AppVisibility] tells the background poller whether the user is looking at
 *    the app already (so a 60 s poll never notifies about a visible message).
 */
@Composable
fun KeepAliveEffects() {
    val context = LocalContext.current
    LaunchedEffect(Unit) { NetworkMonitor.attach(context) }
    AppVisibilityEffect()
}

/**
 * Marks the app as foreground/background for the background poller, so a
 * 60-second poll never notifies about something already on screen.
 * Called once from `MainActivity`.
 */
@Composable
fun AppVisibilityEffect() {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> AppVisibility.onResume()
                Lifecycle.Event.ON_STOP -> AppVisibility.onStop()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        AppVisibility.onResume()
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            AppVisibility.onStop()
        }
    }
}
