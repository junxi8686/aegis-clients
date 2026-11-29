package com.aegis.chat.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aegis.chat.data.OfflineHub
import com.aegis.chat.i18n.LocalStrings
import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.net.ApiClient
import com.aegis.chat.net.ApiException
import com.aegis.chat.net.LifecycleDto
import com.aegis.chat.net.MigrateTargetDto
import com.aegis.chat.net.UrgentNoticeDto
import com.aegis.chat.net.userMessage

/**
 * 服务器关停 / 紧急公告 —— 客户端侧（server-lifecycle-spec.md §1.4）。
 *
 * 三个弹窗都从 [ServerLifecycleCenter] 读数据，同一时刻只显示一个，按
 * 「紧急公告 → 关停倒计时 →（点「迁移到新服务器」后）迁移询问」排队。
 * 红色只出现在这三个弹窗和关停相关按钮上（`errorContainer` / `error`），
 * 不扩散到其他界面。
 */

/** 关停后统一给用户的一句话（写操作被拦住时用它）。 */
val SERVER_CLOSED_MESSAGE: String get() = stringsNow().urgentServerClosedMessage

/**
 * 本地去重（每台服务器一份）：
 * - 紧急公告按 `noticeId`：同一条只弹一次，服主换了内容（换 id）会再弹；
 * - 关停倒计时按 `serverId(=baseUrl) + 关停计划`：同一次关停计划内只弹一次；
 * - 迁移询问按 `serverId`：点过「不再提示」就永久静默。
 */
object ServerLifecyclePrefs {

    private const val PREFS_NAME = "chatui_server_lifecycle"
    private const val KEY_NOTICE_SEEN = "notice_seen_"
    private const val KEY_SHUTDOWN_DISMISSED = "shutdown_dismissed_"
    private const val KEY_MIGRATE_MUTED = "migrate_ask_muted_"

    private fun prefs(context: Context) = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** serverId = 服务器 baseUrl（本机唯一、重装后仍稳定）。 */
    private fun bucket(serverKey: String): String =
        serverKey.trim().ifBlank { "local" }.replace('/', '_')

    /** 已经看过的那条紧急公告 id（null = 还没看过任何一条）。 */
    fun noticeSeen(context: Context, serverKey: String): String? =
        prefs(context).getString(KEY_NOTICE_SEEN + bucket(serverKey), null)

    fun markNoticeSeen(context: Context, serverKey: String, noticeId: String) {
        if (noticeId.isBlank()) return
        prefs(context).edit().putString(KEY_NOTICE_SEEN + bucket(serverKey), noticeId).apply()
    }

    /** 已经关闭过的关停计划（[LifecycleDto.dedupeKey]），同一计划内不再弹。 */
    fun dismissedShutdownKey(context: Context, serverKey: String): String? =
        prefs(context).getString(KEY_SHUTDOWN_DISMISSED + bucket(serverKey), null)

    fun markShutdownDismissed(context: Context, serverKey: String, dedupeKey: String) {
        if (dedupeKey.isBlank()) return
        prefs(context)
            .edit()
            .putString(KEY_SHUTDOWN_DISMISSED + bucket(serverKey), dedupeKey)
            .apply()
    }

    /** 迁移询问被「不再提示」永久静默。 */
    fun migrateAskMuted(context: Context, serverKey: String): Boolean =
        prefs(context).getBoolean(KEY_MIGRATE_MUTED + bucket(serverKey), false)

    fun muteMigrateAsk(context: Context, serverKey: String) {
        prefs(context).edit().putBoolean(KEY_MIGRATE_MUTED + bucket(serverKey), true).apply()
    }

    /** 取消关停 / 换服务器后恢复默认，下次还能弹。 */
    fun reset(context: Context, serverKey: String) {
        val b = bucket(serverKey)
        prefs(context).edit()
            .remove(KEY_SHUTDOWN_DISMISSED + b)
            .remove(KEY_MIGRATE_MUTED + b)
            .apply()
    }
}

/**
 * 关停/公告的共享状态 + 接口封装。
 *
 * 由 `MainActivity.enterServer()` 调 [attach] 注入当前服务器的 [ApiClient]
 * （token 会随重新登录变），屏幕和弹窗都只读这里的 Compose 状态，不需要
 * 把 lifecycle 一层层传参数。
 */
object ServerLifecycleCenter {

    /** The copy for the current language (this object is not a composable). */
    private val s: Strings get() = stringsNow()

    /** serverId（= baseUrl）；也是本地去重的前缀。 */
    var serverKey: String by mutableStateOf("")
        private set

    /** 服务器生命周期；旧服务器没有这个字段时是 null（一切照旧）。 */
    var lifecycle: LifecycleDto? by mutableStateOf(null)
        private set

    /** 当前有效的全服紧急公告；null = 没有。 */
    var notice: UrgentNoticeDto? by mutableStateOf(null)
        private set

    var loading: Boolean by mutableStateOf(false)
        private set

    var error: String? by mutableStateOf<String?>(null)
        private set

    /** 服主管理页注入：打开全服公告频道 / 预填并跳到新服务器登录。 */
    var onOpenAnnouncement: (() -> Unit)? = null
    var onMigrateTo: ((MigrateTargetDto) -> Unit)? = null

    private var api: ApiClient? = null

    /**
     * `/server/info` 的 ETag（0.1.9 起服务端按内容哈希下发）。
     *
     * 应用级轮询（15 秒一次）靠它把「没有变化」压成一次 304 空体：不重新解析、
     * 不重发状态，也就不会因为反复刷新把正在弹的公告/关停弹窗顶掉。
     */
    private var etag: String? = null

    /** 关停已生效 → 所有写操作应当被拒绝（读历史照常）。 */
    val blocksWrites: Boolean get() = lifecycle?.blocksWrites == true

    /** 写操作被拦住时给用户的原因；没关停就是 null。 */
    fun writeBlockedReason(): String? = if (blocksWrites) SERVER_CLOSED_MESSAGE else null

    fun attach(baseUrl: String, client: ApiClient) {
        if (serverKey == baseUrl && api === client) return
        serverKey = baseUrl.trim()
        api = client
        etag = null
        lifecycle = null
        notice = null
        error = null
    }

    /** 退出登录 / 切换服务器：把上个服务器的状态清干净，免得串号。 */
    fun detach() {
        serverKey = ""
        api = null
        etag = null
        lifecycle = null
        notice = null
        error = null
        loading = false
    }

    /**
     * 拉一次 `/server/info`（登录后、每次进主界面、WS 重连、以及前台的 15 秒轮询）。
     *
     * 带 `If-None-Match`：304 时保持现有状态不动（尤其不能把 `notice` 清空——
     * 那会让已经弹出来的紧急公告在下一轮轮询时消失）。
     * 旧服务器没有 ETag 时每次都回 200 全量，行为与以前一致。
     */
    suspend fun refresh() {
        val client = api ?: return
        loading = true
        try {
            val result = client.serverInfoIfChanged(etag)
            if (result.notModified) {
                error = null
                return
            }
            val info = result.value ?: return
            etag = result.etag ?: etag
            lifecycle = info.lifecycle
            notice = info.urgentNotice
            error = null
        } catch (e: ApiException) {
            error = e.userMessage()
        } catch (e: Exception) {
            error = e.message ?: s.lifecycleFetchedFailed
        } finally {
            loading = false
        }
    }

    /** 服主管理页打开时用：admin 版接口（能拿到已排期但客户端未生效的细节）。 */
    suspend fun refreshAdmin(): String? {
        val client = api ?: return s.lifecycleNotConnected
        return try {
            lifecycle = client.lifecycle() ?: lifecycle
            notice = client.urgentNotice()
            error = null
            null
        } catch (e: ApiException) {
            if (e.isUnsupportedEndpoint) {
                s.lifecycleUnsupported // 旧服务端：正常浏览，不弹红字
            } else {
                e.userMessage().also { error = it }
            }
        } catch (e: Exception) {
            (e.message ?: s.lifecycleFetchedFailed).also { error = it }
        }
    }

    /** 保存关停计划（`PUT /admin/lifecycle`）；返回错误文案，成功为 null。 */
    suspend fun save(
        state: String,
        shutdownAt: String?,
        immediate: Boolean,
        note: String,
        migrate: MigrateTargetDto?,
    ): String? {
        val client = api ?: return s.lifecycleNotConnected
        return try {
            client.updateLifecycle(
                state = state,
                shutdownAt = shutdownAt,
                immediate = immediate,
                note = note,
                migrate = migrate,
            )?.let { lifecycle = it }
            error = null
            null
        } catch (e: ApiException) {
            e.userMessage().also { error = it }
        } catch (e: Exception) {
            (e.message ?: s.lifecycleSaveFailed).also { error = it }
        }
    }

    /** 取消关停（回到 running）；返回错误文案，成功为 null。 */
    suspend fun cancelShutdown(): String? {
        val client = api ?: return s.lifecycleNotConnected
        return try {
            client.cancelLifecycle()?.let { lifecycle = it }
            error = null
            null
        } catch (e: ApiException) {
            e.userMessage().also { error = it }
        } catch (e: Exception) {
            (e.message ?: s.lifecycleCancelFailed).also { error = it }
        }
    }

    /** 发布紧急公告；返回错误文案，成功为 null。 */
    suspend fun publishNotice(text: String, ttlHours: Int): String? {
        val client = api ?: return s.lifecycleNotConnected
        return try {
            notice = client.publishUrgentNotice(text, ttlHours)
            error = null
            null
        } catch (e: ApiException) {
            e.userMessage().also { error = it }
        } catch (e: Exception) {
            (e.message ?: s.urgentPublishFailed).also { error = it }
        }
    }

    /** 撤回紧急公告；返回错误文案，成功为 null。 */
    suspend fun withdrawNotice(): String? {
        val client = api ?: return s.lifecycleNotConnected
        return try {
            client.withdrawUrgentNotice()
            notice = null
            error = null
            null
        } catch (e: ApiException) {
            e.userMessage().also { error = it }
        } catch (e: Exception) {
            (e.message ?: s.urgentWithdrawFailed).also { error = it }
        }
    }

    // -- WS 旁路帧（`data/RealtimeHub`）-------------------------------------
    //
    // 服务端 `broadcastToAll` 三帧：`server_lifecycle` / `urgent_notice` /
    // `urgent_notice_removed`。以前客户端一个字都没接，全靠前台 15 秒一次的
    // `/server/info`（ETag 304 时还很便宜，但最坏要等 15 秒）。这几条是
    // 「服主刚点下去、全服立刻要知道」的信息，所以帧到了就直接落地。
    // 轮询仍保留：WS 断线窗口里的帧不会重放，那 15 秒兜底还是最终保障。

    /**
     * 用帧里的值覆盖当前关停状态 / 紧急公告（null 表示这一帧没带那部分）。
     *
     * 只改本机状态，不发请求：弹窗宿主在应用根，读的就是这两个属性，改完立刻重画
     * （紧急公告会当场弹出来、关停倒计时立刻生效、`blocksWrites` 立刻变）。
     */
    fun applyRealtime(lifecycle: LifecycleDto? = null, notice: UrgentNoticeDto? = null) {
        if (lifecycle != null) this.lifecycle = lifecycle
        if (notice != null) this.notice = notice
    }

    /**
     * 服主撤回了紧急公告（`urgent_notice_removed`）。
     *
     * 只清**同一个 id** 的那一条：帧可能和一条新公告的 `urgent_notice` 交错到达，
     * 无脑清空会把刚弹出来的新公告一起抹掉。id 缺失（老服务端）时按"撤回了当前那条"。
     */
    fun applyUrgentNoticeRemoved(id: String?) {
        val current = notice ?: return
        if (id.isNullOrBlank() || current.id == id) notice = null
    }
}

// ---------------------------------------------------------------------------
// 弹窗 1：全服紧急公告（红色，只能点「我知道了」，遮罩不可关）
// ---------------------------------------------------------------------------

@Composable
fun UrgentNoticeDialog(
    notice: UrgentNoticeDto,
    onAcknowledge: () -> Unit,
) {
    val s = LocalStrings.current
    AlertDialog(
        // 点遮罩 / 返回键都不关：必须点「我知道了」，避免公告被误关。
        onDismissRequest = {},
        icon = {
            Icon(
                Icons.Filled.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = { Text(s.urgentTitle, color = MaterialTheme.colorScheme.error) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = notice.text,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState()),
                )
                notice.createdAt?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        s.urgentPublishedAt(it),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onAcknowledge) {
                Text(s.urgentAck, color = MaterialTheme.colorScheme.error)
            }
        },
        containerColor = MaterialTheme.colorScheme.errorContainer,
        iconContentColor = MaterialTheme.colorScheme.error,
        titleContentColor = MaterialTheme.colorScheme.error,
        textContentColor = MaterialTheme.colorScheme.onErrorContainer,
    )
}

// ---------------------------------------------------------------------------
// 弹窗 2：关停倒计时（红色，可关闭，同一次关停计划只弹一次）
// ---------------------------------------------------------------------------

@Composable
fun ServerShutdownDialog(
    lifecycle: LifecycleDto,
    nowMillis: Long = System.currentTimeMillis(),
    onViewAnnouncement: () -> Unit,
    onMigrate: () -> Unit,
    onClose: () -> Unit,
) {
    val s = LocalStrings.current
    val days = lifecycle.daysUntilShutdown(nowMillis)
    val title = when {
        lifecycle.isClosed -> s.lifecycleClosedTitle
        days == null -> s.lifecycleSoonTitle
        days <= 0L -> s.lifecycleTodayTitle
        days == 1L -> s.lifecycleInOneDayTitle
        else -> s.lifecycleInDays(days ?: 0L)
    }
    val migrate = lifecycle.migrate?.takeIf { it.isUsable }
    AlertDialog(
        onDismissRequest = {},
        icon = {
            Icon(
                Icons.Filled.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = { Text(title, color = MaterialTheme.colorScheme.error) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                lifecycle.shutdownDateLabel()?.let { date ->
                    Text(
                        s.lifecycleShutdownAtColon(date),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
                if (lifecycle.note.isNotBlank()) {
                    Text(s.lifecycleOwnerNote, style = MaterialTheme.typography.labelMedium)
                    Text(
                        lifecycle.note,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .heightIn(max = 200.dp)
                            .verticalScroll(rememberScrollState()),
                    )
                }
                Text(
                    if (lifecycle.isClosed) {
                        s.lifecycleClosedBody
                    } else {
                        s.lifecyclePendingBody
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                if (migrate != null) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.error.copy(alpha = 0.3f))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            Icons.Filled.SwapHoriz,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                        )
                        Column(Modifier.fillMaxWidth()) {
                            Text(
                                migrate.name.ifBlank { s.lifecycleNewServer },
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                migrate.url,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (migrate != null) {
                TextButton(onClick = onMigrate) {
                    Text(s.lifecycleMigrateAction, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onViewAnnouncement) { Text(s.lifecycleViewAnnouncement) }
                TextButton(onClick = onClose) { Text(s.commonClose) }
            }
        },
        containerColor = MaterialTheme.colorScheme.errorContainer,
        iconContentColor = MaterialTheme.colorScheme.error,
        titleContentColor = MaterialTheme.colorScheme.error,
        textContentColor = MaterialTheme.colorScheme.onErrorContainer,
    )
}

// ---------------------------------------------------------------------------
// 弹窗 3：迁移询问（关停弹窗的二级确认）
// ---------------------------------------------------------------------------

@Composable
fun MigrationConfirmDialog(
    target: MigrateTargetDto,
    onJoin: () -> Unit,
    onNeverAsk: () -> Unit,
) {
    val s = LocalStrings.current
    AlertDialog(
        onDismissRequest = {},
        icon = {
            Icon(
                Icons.Filled.SwapHoriz,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = { Text(s.lifecycleJoinNewServerTitle, color = MaterialTheme.colorScheme.error) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    target.name.ifBlank { s.lifecycleNewServer },
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    target.url,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                target.fingerprint?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        s.lifecycleFingerprintLine(it),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
                Text(
                    s.lifecycleMigrateBody,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onJoin) {
                Text(s.commonJoin, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onNeverAsk) { Text(s.lifecycleNeverAskAgain) } },
        containerColor = MaterialTheme.colorScheme.errorContainer,
        iconContentColor = MaterialTheme.colorScheme.error,
        titleContentColor = MaterialTheme.colorScheme.error,
        textContentColor = MaterialTheme.colorScheme.onErrorContainer,
    )
}

// ---------------------------------------------------------------------------
// 宿主：登录后进主界面时排队弹（同一时刻只一个）
// ---------------------------------------------------------------------------

/**
 * 放在 `HomeScreen` 里（登录成功后才进入的组合树），三个弹窗共用一个宿主：
 *
 * 1. 紧急公告（`noticeId` 去重）→ 点「我知道了」后落到下一个；
 * 2. 关停倒计时（`serverId + 关停计划` 去重）→「关闭」记下来不再弹；
 * 3. 迁移询问：只在关停弹窗里点「迁移到新服务器」后出现，「不再提示」永久静默。
 */
@Composable
fun ServerLifecycleHost() {
    val context = LocalContext.current
    val serverKey = ServerLifecycleCenter.serverKey
    val lifecycle = ServerLifecycleCenter.lifecycle
    val notice = ServerLifecycleCenter.notice

    // 每次换服务器都重新读一遍本地记录（不同服务器各自去重）。
    var seenNoticeId by remember(serverKey) {
        mutableStateOf(ServerLifecyclePrefs.noticeSeen(context, serverKey))
    }
    var dismissedShutdownKey by remember(serverKey) {
        mutableStateOf(ServerLifecyclePrefs.dismissedShutdownKey(context, serverKey))
    }
    var migrateConfirmOpen by remember(serverKey) { mutableStateOf(false) }

    val pendingNotice = notice?.takeIf { it.isUsable }?.takeIf { it.id != seenNoticeId }
    if (pendingNotice != null) {
        UrgentNoticeDialog(
            notice = pendingNotice,
            onAcknowledge = {
                ServerLifecyclePrefs.markNoticeSeen(context, serverKey, pendingNotice.id)
                seenNoticeId = pendingNotice.id
            },
        )
        return
    }

    val shutdown = lifecycle?.takeIf { it.isPending || it.isClosed }
    val shutdownKey = shutdown?.dedupeKey
    if (shutdown != null && shutdownKey != dismissedShutdownKey) {
        val target = shutdown.migrate?.takeIf { it.isUsable }
        if (migrateConfirmOpen && target != null &&
            !ServerLifecyclePrefs.migrateAskMuted(context, serverKey)
        ) {
            MigrationConfirmDialog(
                target = target,
                onJoin = {
                    migrateConfirmOpen = false
                    // 「加入」= 预填到服务器列表并跳到登录，之后关停弹窗自然结束。
                    ServerLifecyclePrefs.markShutdownDismissed(context, serverKey, shutdownKey.orEmpty())
                    dismissedShutdownKey = shutdownKey
                    ServerLifecycleCenter.onMigrateTo?.invoke(target)
                },
                onNeverAsk = {
                    migrateConfirmOpen = false
                    ServerLifecyclePrefs.muteMigrateAsk(context, serverKey)
                    ServerLifecyclePrefs.markShutdownDismissed(context, serverKey, shutdownKey.orEmpty())
                    dismissedShutdownKey = shutdownKey
                },
            )
        } else {
            ServerShutdownDialog(
                lifecycle = shutdown,
                onViewAnnouncement = { ServerLifecycleCenter.onOpenAnnouncement?.invoke() },
                onMigrate = { migrateConfirmOpen = true },
                onClose = {
                    ServerLifecyclePrefs.markShutdownDismissed(context, serverKey, shutdownKey.orEmpty())
                    dismissedShutdownKey = shutdownKey
                },
            )
        }
    }
}

/**
 * 关停期间的一条常驻提示（红色 tonal，只用在必须说明「为什么发不出去」的地方）。
 * 聊天页本身不加常驻文字，写操作被拒时用 [SERVER_CLOSED_MESSAGE] 弹一次 toast。
 */
@Composable
fun ServerClosedBanner(modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                Icons.Filled.Campaign,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
            Text(SERVER_CLOSED_MESSAGE, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

// ---------------------------------------------------------------------------
// 宿主：本机已下线（断线重连失败 / token 失效）
// ---------------------------------------------------------------------------

/**
 * 「本机已下线」弹窗——挂在应用根（`MainActivity.ChatApp` 的 `Surface` 里），
 * 所以不管用户在哪一屏都会出现。
 *
 * 用户反馈（截图已确认）：别的设备登录 / 断线以后，界面一直转「正在重连」，
 * 永远不结束。现在 [OfflineHub] 在重连失败若干次、或服务端明确拒绝这台设备时
 * 把重连循环停下来，这个弹窗负责给一个**确定出口**：
 *  - 普通断线：「重新连接」立刻再来一轮（网络恢复也会自动重试）；
 *  - token 失效：「重新登录」直接进登录页。
 *
 * 文案按用户纠正过的事实写：这是「连接断开 / 已下线」，**不是**「账号已在其他
 * 设备登录」。
 */
@Composable
fun OfflineDialogHost() {
    if (!OfflineHub.dialogVisible) return
    val kind = OfflineHub.kind
    val reason = OfflineHub.reason
    AlertDialog(
        // 点遮罩 / 返回键不关：状态机已经停了，用户必须选「重连」或「稍后」。
        onDismissRequest = {},
        icon = {
            Icon(
                Icons.Filled.WifiOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = {
            Text(
                if (kind == OfflineHub.Kind.Auth) "登录状态已失效" else "连接已断开 · 你已下线",
                color = MaterialTheme.colorScheme.error,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (kind == OfflineHub.Kind.Auth) {
                        "这台设备已经不能再收消息了，需要重新登录才能继续。"
                    } else {
                        "和服务器断开太久，这台设备已经停止重连，暂时收不到新消息。\n" +
                            "检查网络后点「重新连接」再试一次。"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (reason != null && reason.isNotBlank()) {
                    Text(
                        reason,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (kind == OfflineHub.Kind.Auth) {
                        (OfflineHub.onRelogin ?: { OfflineHub.clear() }).invoke()
                    } else {
                        OfflineHub.retryLink()
                    }
                },
            ) {
                Text(
                    if (kind == OfflineHub.Kind.Auth) "重新登录" else "重新连接",
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = { OfflineHub.dismissDialog() }) { Text("稍后") }
        },
    )
}
