package com.aegis.chat.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aegis.chat.data.MigrateClient
import com.aegis.chat.data.MigrateImportReport
import com.aegis.chat.data.MigrateOutcome
import com.aegis.chat.data.MigratePhase
import com.aegis.chat.data.MigrateRole
import com.aegis.chat.data.MigrateSnapshot
import com.aegis.chat.data.migrateErrorText
import com.aegis.chat.i18n.LocalStrings
import com.aegis.chat.i18n.Strings
import com.aegis.chat.platform.QR
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI
import java.util.Locale
import kotlin.math.max

/**
 * 我的 → 设备管理 → 「迁移到新手机」。
 *
 * 一页两角色，全部状态都在 [MigrateClient] 的 [MigrateSnapshot] 里，这里只负责
 * 按阶段分支画东西：
 *
 *  旧手机：开始 → 二维码 + 6 位口令（全屏）→ 等接管 → 打包 → 分块上传（可暂停/续传）
 *          → 等 `migrate_done` → 完成
 *  新手机：扫码 / 手输 → accept → 等旧手机传完 → 下载（Range 续传）→ 导入 → 校验报告 → complete
 *
 * 耗时的那串动作跑在 [hostScope]（宿主的 scope），所以退出这一页不会中断上传/下载：
 * 回来时 [MigrateClient.state] 里还是最新的进度，界面直接接着画。
 */
@Composable
fun MigrateScreen(
    client: MigrateClient,
    accountLabel: String,
    serverBaseUrl: String,
    onBack: () -> Unit,
    hostScope: CoroutineScope = rememberCoroutineScope(),
) {
    val s = LocalStrings.current
    val context = LocalContext.current
    val media = rememberMediaController()
    val pageScope = rememberCoroutineScope()
    val snapshot by client.state.collectAsState()

    // 角色：本地先选，snapshot 里已经有就跟着它（退出再进来能恢复）。
    var role by remember { mutableStateOf<MigrateRole?>(null) }
    LaunchedEffect(snapshot.role) {
        snapshot.role?.let { role = it }
    }

    var scanning by remember { mutableStateOf(false) }
    var manualInput by remember { mutableStateOf(false) }
    var codeInput by remember { mutableStateOf("") }
    var passcodeInput by remember { mutableStateOf("") }
    var inputError by remember { mutableStateOf<String?>(null) }
    var scanBusy by remember { mutableStateOf(false) }
    var scanError by remember { mutableStateOf<String?>(null) }
    var confirmCancel by remember { mutableStateOf(false) }
    var nowMillis by remember { mutableStateOf(System.currentTimeMillis()) }

    // 倒计时：只在"等接管"时跳秒。
    LaunchedEffect(snapshot.phase, snapshot.expiresAtMillis) {
        while (snapshot.phase == MigratePhase.Waiting) {
            nowMillis = System.currentTimeMillis()
            delay(1_000)
        }
    }
    LaunchedEffect(snapshot.phase) {
        if (snapshot.phase != MigratePhase.Waiting) nowMillis = System.currentTimeMillis()
    }

    // -- 动作 ----------------------------------------------------------------

    /** 旧手机主线：start → 等接管 → 打包上传 → 等 migrate_done。 */
    fun beginOldDevice() {
        if (snapshot.phase != MigratePhase.Idle && snapshot.phase != MigratePhase.Failed) return
        hostScope.launch {
            val started = client.startOldDevice()
            if (started !is MigrateOutcome.Waiting) return@launch
            val accepted = client.awaitOutcome(started.code)
            if (accepted !is MigrateOutcome.Accepted) return@launch
            val uploaded = client.uploadArchive(started.code, client.state.value.passcode)
            if (uploaded !is MigrateOutcome.Uploaded) return@launch
            // 新手机取走并 complete 之后，服务端会给旧手机推 migrate_done。
            client.awaitOutcome(started.code)
        }
    }

    /** 上传中断（网络/暂停/进程被杀后重进）后的续传：偏移由客户端自己 HEAD 回来。 */
    fun resumeOldDevice() {
        val current = client.state.value
        if (current.code.isBlank()) return
        hostScope.launch {
            val uploaded = client.uploadArchive(current.code, current.passcode)
            if (uploaded is MigrateOutcome.Uploaded) client.awaitOutcome(current.code)
        }
    }

    /** 新手机主线：accept → 下载 → 导入 → 报告 → complete。 */
    fun acceptInvite(code: String, passcode: String) {
        val normalized = MigrateClient.normalizeCode(code)
        if (normalized == null) {
            inputError = s.migrateErrorCodeInvalid
            return
        }
        val passcodeProblem = MigrateClient.passcodeProblem(passcode)
        if (passcodeProblem != null) {
            inputError = passcodeProblem
            return
        }
        inputError = null
        scanning = false
        hostScope.launch { client.acceptAndImport(normalized, passcode) }
    }

    fun handleScannedRaw(raw: String) {
        if (scanBusy) return
        val invite = MigrateClient.parseQr(raw)
        if (invite == null) {
            scanError = s.migrateScanNotOurs
            return
        }
        scanError = null
        val otherServer = invite.serverBaseUrl
        if (otherServer != null && !sameOrigin(otherServer, serverBaseUrl)) {
            scanError = s.migrateServerMismatch(hostOf(otherServer))
            return
        }
        if (!invite.passcodeLooksValid) {
            // 二维码里没有口令（或格式不对）：切到手动输入，码已经填好，只差 6 位数字。
            scanning = false
            manualInput = true
            codeInput = invite.code
            scanError = null
            return
        }
        acceptInvite(invite.code, invite.passcode)
    }

    fun decodeGallery(uri: android.net.Uri) {
        if (scanBusy) return
        scanBusy = true
        scanError = null
        pageScope.launch {
            val bytes = withContext(Dispatchers.IO) { readImageBytes(context, uri) }
            if (bytes == null) {
                scanBusy = false
                scanError = s.uiGalleryUnavailable
                return@launch
            }
            val text = withContext(Dispatchers.Default) { QrDecoder.decodeImageBytes(bytes) }
            scanBusy = false
            if (text.isNullOrBlank()) {
                scanError = s.migrateScanNotOurs
            } else {
                handleScannedRaw(text)
            }
        }
    }

    fun cancelNow() {
        confirmCancel = false
        val code = client.state.value.code
        if (code.isBlank()) {
            client.reset()
            role = null
            return
        }
        hostScope.launch { client.cancel(code) }
    }

    // 重新进入这一页时补一次状态：旧设备可能是在离线期间被接管的，
    // 服务端的 WS 事件不落库、不重放（见 server/README 迁移一节），
    // 只有 GET /devices/migrate/:code 能把它救回来。
    LaunchedEffect(Unit) {
        val current = client.state.value
        if (current.code.isBlank()) return@LaunchedEffect
        if (current.phase != MigratePhase.Waiting && current.phase != MigratePhase.Uploading) {
            return@LaunchedEffect
        }
        val status = client.refreshStatus(current.code) ?: return@LaunchedEffect
        if (status.isAccepted && current.phase == MigratePhase.Waiting) {
            // 已经被接管：可能连 migrate_request 都没收到，直接进入打包上传。
            hostScope.launch {
                val uploaded = client.uploadArchive(current.code, current.passcode)
                if (uploaded is MigrateOutcome.Uploaded) client.awaitOutcome(current.code)
            }
        }
    }

    // -- 扫码页（复用的相机页） ----------------------------------------------
    if (scanning) {
        ScanScreen(
            onBack = {
                scanning = false
                scanError = null
                scanBusy = false
            },
            onDetected = { raw -> handleScannedRaw(raw) },
            onPickGallery = {
                media.pickPhoto { result ->
                    when (result) {
                        is MediaResult.Picked -> decodeGallery(result.uri)
                        is MediaResult.Failed -> scanError = result.reason
                        MediaResult.Cancelled -> Unit
                    }
                }
            },
            busy = scanBusy,
            error = scanError,
            onClearResult = {
                scanError = null
                scanBusy = false
            },
            onOpenManualInput = {
                scanning = false
                scanError = null
                manualInput = true
            },
        )
        return
    }

    Scaffold(
        topBar = {
            AppTopBar(
                title = s.migrateTitle,
                subtitle = s.migrateSubtitle,
                onBack = onBack,
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                // -- 第一屏：选角色 ------------------------------------------
                role == null && snapshot.phase == MigratePhase.Idle -> RolePicker(
                    s = s,
                    accountLabel = accountLabel,
                    onPickOld = {
                        role = MigrateRole.OldDevice
                        beginOldDevice()
                    },
                    onPickNew = {
                        role = MigrateRole.NewDevice
                        manualInput = false
                    },
                )

                role == MigrateRole.OldDevice -> OldDeviceBody(
                    s = s,
                    snapshot = snapshot,
                    nowMillis = nowMillis,
                    serverBaseUrl = serverBaseUrl,
                    onStart = { beginOldDevice() },
                    onResumeUpload = { resumeOldDevice() },
                    onPause = { client.pauseUpload() },
                    onResume = { client.resumeUpload() },
                    onCancel = { confirmCancel = true },
                    onRestart = {
                        client.reset()
                        role = null
                    },
                )

                role == MigrateRole.NewDevice -> NewDeviceBody(
                    s = s,
                    snapshot = snapshot,
                    manualInput = manualInput,
                    codeInput = codeInput,
                    passcodeInput = passcodeInput,
                    inputError = inputError,
                    scanError = scanError,
                    onCodeChange = {
                        codeInput = it
                        inputError = null
                    },
                    onPasscodeChange = {
                        passcodeInput = it
                        inputError = null
                    },
                    onOpenScanner = {
                        manualInput = false
                        scanError = null
                        scanning = true
                    },
                    onToggleManual = {
                        manualInput = !manualInput
                        inputError = null
                        scanError = null
                    },
                    onAccept = { acceptInvite(codeInput, passcodeInput) },
                    onCancel = { confirmCancel = true },
                    onRestart = {
                        client.reset()
                        role = null
                        manualInput = false
                    },
                )

                // 兜底：状态里已经有 role，但本地还没跟上（重组时序），按角色重放一帧。
                else -> {
                    LaunchedEffect(snapshot.role) { snapshot.role?.let { role = it } }
                    InfoCard(
                        icon = Icons.Filled.Devices,
                        title = s.migrateTitle,
                        text = s.migrateIntroBody,
                    )
                }
            }

            Text(
                text = s.migratePasscodeHint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (confirmCancel) {
        AlertDialog(
            onDismissRequest = { confirmCancel = false },
            title = { Text(s.migrateCancelConfirmTitle) },
            text = { Text(s.migrateCancelConfirmBody) },
            confirmButton = {
                TextButton(onClick = { cancelNow() }) {
                    Text(
                        text = s.migrateCancelConfirmAction,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmCancel = false }) { Text(s.commonCancel) }
            },
        )
    }
}

// ---------------------------------------------------------------------------
// 第一屏：这台是旧手机 / 新手机
// ---------------------------------------------------------------------------

@Composable
private fun RolePicker(
    s: Strings,
    accountLabel: String,
    onPickOld: () -> Unit,
    onPickNew: () -> Unit,
) {
    InfoCard(
        icon = Icons.Filled.Lock,
        title = s.migrateIntroTitle,
        text = s.migrateIntroBody,
    )
    Text(
        text = accountLabel,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.QrCode2,
                    contentDescription = null,
                    modifier = Modifier.size(28.dp),
                )
                Text(s.migrateRoleOldTitle, style = MaterialTheme.typography.titleMedium)
            }
            Text(s.migrateRoleOldBody, style = MaterialTheme.typography.bodySmall)
            Button(onClick = onPickOld, modifier = Modifier.fillMaxWidth()) {
                Text(s.migrateStartAction)
            }
        }
    }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.QrCodeScanner,
                    contentDescription = null,
                    modifier = Modifier.size(28.dp),
                )
                Text(s.migrateRoleNewTitle, style = MaterialTheme.typography.titleMedium)
            }
            Text(s.migrateRoleNewBody, style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = onPickNew, modifier = Modifier.fillMaxWidth()) {
                Text(s.migrateScanAction)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 旧手机
// ---------------------------------------------------------------------------

@Composable
private fun OldDeviceBody(
    s: Strings,
    snapshot: MigrateSnapshot,
    nowMillis: Long,
    serverBaseUrl: String,
    onStart: () -> Unit,
    onResumeUpload: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onRestart: () -> Unit,
) {
    when (snapshot.phase) {
        MigratePhase.Idle -> {
            Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) {
                Text(s.migrateStartAction)
            }
            Text(s.migrateRoleOldBody, style = MaterialTheme.typography.bodySmall)
        }

        MigratePhase.Starting -> BusyBlock(
            title = s.migrateWaitingTitle,
            body = s.migratePacking,
            progress = null,
        )

        MigratePhase.Waiting -> {
            val qrPayload = remember(snapshot.code, snapshot.passcode, serverBaseUrl) {
                MigrateClient.buildQrPayload(snapshot.code, snapshot.passcode, serverBaseUrl)
            }
            val qr = remember(qrPayload) { QR.encode(qrPayload, 720) }
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(s.migrateWaitingTitle, style = MaterialTheme.typography.titleMedium)
                Surface(
                    color = Color.White,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f),
                ) {
                    qr?.let { bitmap ->
                        Image(
                            bitmap = bitmap,
                            contentDescription = s.migrateQrHint,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(12.dp),
                        )
                    }
                }
                Text(
                    text = s.migrateQrHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                HorizontalDivider()
                Text(s.migratePasscodeLabel, style = MaterialTheme.typography.labelLarge)
                Text(
                    text = snapshot.passcode,
                    style = MaterialTheme.typography.displaySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 8.sp,
                    ),
                )
                Text(
                    text = s.migrateCodeLabel + " " + MigrateClient.formatCode(snapshot.code),
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 2.sp,
                    ),
                )
                Text(
                    text = s.migratePasscodeHint,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Center,
                )
                if (snapshot.expiresAtMillis > 0L) {
                    val secondsLeft = max(0L, (snapshot.expiresAtMillis - nowMillis) / 1000L)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Timer,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = s.migrateExpiresIn(secondsLeft.toInt()),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Text(
                    text = s.migrateWaitingBody,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                    Text(s.migrateCancelAction)
                }
            }
        }

        MigratePhase.Packing -> BusyBlock(
            title = s.migrateUploadingTitle,
            body = s.migratePacking,
            progress = null,
        )

        MigratePhase.Uploading -> Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BusyBlock(
                title = s.migrateUploadingTitle,
                body = s.migrateProgressLabel(
                    formatMigrateBytes(snapshot.transferredBytes),
                    formatMigrateBytes(snapshot.totalBytes),
                ),
                progress = snapshot.progress,
                percent = snapshot.percent,
            )
            if (snapshot.peerDeviceName.isNotBlank()) {
                Text(
                    text = s.migratePeerLine(snapshot.peerDeviceName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (snapshot.paused) {
                    Button(onClick = onResume, modifier = Modifier.weight(1f)) {
                        Text(s.migrateResumeAction)
                    }
                } else {
                    OutlinedButton(onClick = onPause, modifier = Modifier.weight(1f)) {
                        Text(s.migratePauseAction)
                    }
                }
                OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                    Text(s.migrateCancelAction)
                }
            }
        }

        MigratePhase.Uploaded -> Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            InfoCard(
                icon = Icons.Filled.UploadFile,
                title = s.migrateUploadedTitle,
                text = s.migrateUploadedBody,
            )
            Text(
                text = s.migrateProgressLabel(
                    formatMigrateBytes(snapshot.transferredBytes),
                    formatMigrateBytes(snapshot.totalBytes),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (snapshot.peerDeviceName.isNotBlank()) {
                Text(
                    text = s.migratePeerLine(snapshot.peerDeviceName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                Text(s.migrateCancelAction)
            }
        }

        MigratePhase.Done -> DoneBlockOld(
            s = s,
            snapshot = snapshot,
            onRestart = onRestart,
        )

        MigratePhase.Cancelled -> ErrorBlock(
            s = s,
            message = migrateErrorText("MIGRATE_CANCELLED", null, s),
            onRetry = onStart,
            onRestart = onRestart,
        )

        MigratePhase.Failed -> ErrorBlock(
            s = s,
            message = migrateErrorText(snapshot.errorCode, snapshot.errorDetail, s),
            onRetry = onResumeUpload,
            onRestart = onRestart,
        )

        else -> {
            // 新设备的阶段出现在旧设备分支里（退出重进/状态串了）：给一条重来的路。
            ErrorBlock(
                s = s,
                message = migrateErrorText(snapshot.errorCode, snapshot.errorDetail, s),
                onRetry = onStart,
                onRestart = onRestart,
            )
        }
    }
}

@Composable
private fun DoneBlockOld(
    s: Strings,
    snapshot: MigrateSnapshot,
    onRestart: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        InfoCard(
            icon = Icons.Filled.CheckCircle,
            title = s.migrateDoneTitle,
            text = s.migrateDoneOldBody(formatMigrateBytes(snapshot.blobBytes)),
            container = MaterialTheme.colorScheme.primaryContainer,
            content = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        OutlinedButton(onClick = onRestart, modifier = Modifier.fillMaxWidth()) {
            Text(s.migrateRestartAction)
        }
    }
}

// ---------------------------------------------------------------------------
// 新手机
// ---------------------------------------------------------------------------

@Composable
private fun NewDeviceBody(
    s: Strings,
    snapshot: MigrateSnapshot,
    manualInput: Boolean,
    codeInput: String,
    passcodeInput: String,
    inputError: String?,
    scanError: String?,
    onCodeChange: (String) -> Unit,
    onPasscodeChange: (String) -> Unit,
    onOpenScanner: () -> Unit,
    onToggleManual: () -> Unit,
    onAccept: () -> Unit,
    onCancel: () -> Unit,
    onRestart: () -> Unit,
) {
    when (snapshot.phase) {
        // 还没开始接管：扫码 / 手输
        MigratePhase.Idle, MigratePhase.Accepting, MigratePhase.Failed, MigratePhase.Cancelled -> {
            if (snapshot.phase == MigratePhase.Accepting) {
                BusyBlock(
                    title = s.migrateAccepting,
                    body = s.migrateRoleNewBody,
                    progress = null,
                )
                return
            }
            if (snapshot.phase == MigratePhase.Failed || snapshot.phase == MigratePhase.Cancelled) {
                ErrorBlock(
                    s = s,
                    message = migrateErrorText(snapshot.errorCode, snapshot.errorDetail, s),
                    onRetry = onAccept,
                    onRestart = onRestart,
                )
                return
            }
            InfoCard(
                icon = Icons.Filled.QrCodeScanner,
                title = s.migrateScanTitle,
                text = s.migrateScanHint,
            )
            Button(onClick = onOpenScanner, modifier = Modifier.fillMaxWidth()) {
                Icon(
                    imageVector = Icons.Filled.QrCodeScanner,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.size(8.dp))
                Text(s.migrateScanAction)
            }
            OutlinedButton(onClick = onToggleManual, modifier = Modifier.fillMaxWidth()) {
                Text(s.migrateManualAction)
            }
            if (manualInput) {
                HorizontalDivider()
                OutlinedTextField(
                    value = codeInput,
                    onValueChange = onCodeChange,
                    label = { Text(s.migrateCodeLabel) },
                    placeholder = { Text(s.migrateCodeHint) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = passcodeInput,
                    onValueChange = onPasscodeChange,
                    label = { Text(s.migratePasscodeLabel) },
                    placeholder = { Text(s.migratePasscodeInputHint) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (inputError != null) {
                    Text(
                        text = inputError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Button(onClick = onAccept, modifier = Modifier.fillMaxWidth()) {
                    Text(s.migrateAcceptAction)
                }
            }
            if (scanError != null) {
                Text(
                    text = scanError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        MigratePhase.Downloading -> Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BusyBlock(
                title = s.migrateDownloadingTitle,
                body = s.migrateProgressLabel(
                    formatMigrateBytes(snapshot.transferredBytes),
                    formatMigrateBytes(snapshot.totalBytes),
                ),
                progress = snapshot.progress,
                percent = snapshot.percent,
            )
            if (snapshot.peerDeviceName.isNotBlank()) {
                Text(
                    text = s.migratePeerLine(snapshot.peerDeviceName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!snapshot.oldDeviceOnline) {
                Text(
                    text = s.migrateOldDeviceOffline,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                Text(s.migrateCancelAction)
            }
        }

        MigratePhase.Importing -> BusyBlock(
            title = s.migrateImporting,
            body = s.migrateReportTitle,
            progress = null,
        )

        MigratePhase.Done -> {
            val report = snapshot.report
            if (report == null) {
                InfoCard(
                    icon = Icons.Filled.CheckCircle,
                    title = s.migrateDoneTitle,
                    text = s.migrateDoneNewBody,
                    container = MaterialTheme.colorScheme.primaryContainer,
                    content = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            } else {
                ReportBlock(s = s, report = report)
            }
            OutlinedButton(onClick = onRestart, modifier = Modifier.fillMaxWidth()) {
                Text(s.migrateRestartAction)
            }
        }

        else -> ErrorBlock(
            s = s,
            message = migrateErrorText(snapshot.errorCode, snapshot.errorDetail, s),
            onRetry = onAccept,
            onRestart = onRestart,
        )
    }
}

/** 校验报告：「身份密钥 1/1 · 房间密钥 12/12 · 消息 3204/3204 条 · 缺密钥的会话」。 */
@Composable
private fun ReportBlock(s: Strings, report: MigrateImportReport) {
    InfoCard(
        icon = Icons.Filled.CheckCircle,
        title = s.migrateDoneTitle,
        text = s.migrateDoneNewBody,
        container = MaterialTheme.colorScheme.primaryContainer,
        content = MaterialTheme.colorScheme.onPrimaryContainer,
    )
    SectionLabel(s.migrateReportTitle)
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ReportLine(
                icon = Icons.Filled.Key,
                text = s.migrateReportIdentityLine(
                    ok = if (report.identityRestored) 1 else 0,
                    total = report.identityTotal,
                ),
                highlight = report.identityRestored,
            )
            ReportLine(
                icon = Icons.Filled.Lock,
                text = s.migrateReportRoomKeysLine(
                    ok = report.roomKeysRestored,
                    total = report.roomKeysExpected,
                ),
                highlight = report.roomKeysExpected == 0 || report.roomKeysRestored >= report.roomKeysExpected,
            )
            ReportLine(
                icon = Icons.Filled.FileDownload,
                text = s.migrateReportMessagesLine(
                    imported = report.messagesImported,
                    total = report.messagesInArchive,
                ),
                highlight = true,
            )
            HorizontalDivider()
            Text(s.migrateReportMissingTitle, style = MaterialTheme.typography.titleSmall)
            if (report.roomsWithoutKeys.isEmpty()) {
                Text(
                    text = s.migrateReportMissingNone,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    text = s.migrateReportMissingLine(
                        count = report.roomsWithoutKeys.size,
                        rooms = report.roomsWithoutKeys.joinToString("、"),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun ReportLine(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    highlight: Boolean,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = if (highlight) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

// ---------------------------------------------------------------------------
// 共用小块
// ---------------------------------------------------------------------------

@Composable
private fun BusyBlock(
    title: String,
    body: String,
    progress: Float?,
    percent: Int? = null,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (progress == null) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (percent != null) {
                Text(
                    text = "$percent%",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ErrorBlock(
    s: Strings,
    message: String,
    onRetry: () -> Unit,
    onRestart: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.ErrorOutline,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
            )
            Text(message, style = MaterialTheme.typography.bodyMedium)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onRetry, modifier = Modifier.weight(1f)) {
            Text(s.migrateRetryAction)
        }
        OutlinedButton(onClick = onRestart, modifier = Modifier.weight(1f)) {
            Text(s.migrateRestartAction)
        }
    }
}

// ---------------------------------------------------------------------------
// 小工具
// ---------------------------------------------------------------------------

/** 1024 进制的人类可读大小（迁移页只用来显示进度和完成页的字节数）。 */
internal fun formatMigrateBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f GB", bytes / 1024.0 / 1024 / 1024)
    bytes >= 1024L * 1024 -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024)
    bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}

/** 二维码里的 server 与当前登录的是不是同一台（比 origin，不比路径）。 */
internal fun sameOrigin(a: String, b: String): Boolean {
    val left = originOf(a) ?: return false
    val right = originOf(b) ?: return false
    return left == right
}

private fun originOf(value: String): String? = runCatching {
    val uri = URI(value.trim())
    val host = uri.host ?: return@runCatching null
    val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: "https"
    val port = when {
        uri.port > 0 -> uri.port
        scheme == "http" -> 80
        else -> 443
    }
    "$scheme://$host:$port"
}.getOrNull()

/** 只取主机名用于提示文案（`https://a.example.com:8443` → `a.example.com`）。 */
private fun hostOf(value: String): String = runCatching {
    URI(value.trim()).host ?: value
}.getOrNull() ?: value
