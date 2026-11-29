package com.aegis.chat.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.aegis.chat.data.AegisBackup
import com.aegis.chat.data.BackupAccountMismatchException
import com.aegis.chat.data.BackupBundle
import com.aegis.chat.data.BackupCrypto
import com.aegis.chat.data.BackupFormatException
import com.aegis.chat.data.BackupKind
import com.aegis.chat.data.BackupPasswordException
import com.aegis.chat.data.BackupScope
import com.aegis.chat.data.CachedRoom
import com.aegis.chat.data.ImportPreview
import com.aegis.chat.data.KeyRestoreReport
import com.aegis.chat.data.MergeReport
import com.aegis.chat.data.PasswordStrength
import com.aegis.chat.data.importPreviewOf
import com.aegis.chat.i18n.LocalStrings
import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 设置页 → 「备份与导出」的宿主钩子。
 *
 * 设置页（ui/SettingsTab.kt）由 ui/Screens.kt 的 HomeScreen 直接组合，而 HomeActions
 * 也定义在 ui/Screens.kt——那个文件不在本功能的写入范围内。所以导航与"当前会话的
 * 数据依赖"通过这个钩子传递，和本项目已有的几个 attach 风格单例
 * （NotificationPrefsStore / RealtimeBackgroundPrefs / CustomChatBackground）一致：
 *
 *  - MainActivity 在登录态就绪后 `attach(...)`（副作用里调用，不参与组合）；
 *  - 设置页那一行只在 [ready] 时出现，点击走 [open]；
 *  - 退出登录 / 切换账号时 attach 新的（或 null），不会拿旧账号的缓存去导出。
 */
object BackupHost {

    /** 打开「备份与导出」页（由宿主的导航提供）。 */
    var opener: (() -> Unit)? by mutableStateOf(null)

    /** 当前账号的备份依赖；null = 还没登录。 */
    var controller: BackupController? by mutableStateOf(null)

    /** 设置页据此决定那一行要不要出现。 */
    val ready: Boolean get() = controller != null && opener != null

    fun open() {
        if (ready) opener?.invoke()
    }

    /** 宿主接线：一次把导航与依赖都交出来。 */
    fun attach(opener: (() -> Unit)?, controller: BackupController?) {
        this.opener = opener
        this.controller = controller
    }

    /** 退出登录时清空，避免设置页拿着失效的缓存句柄。 */
    fun detach() = attach(null, null)
}

/**
 * 备份页需要的四个动作 + 账号信息，构造于 MainActivity（那里才有 ChatCache、
 * SecretStore、ApiClient 和当前服务器），ui/ 只负责调用它们。
 */
class BackupController(
    val accountId: String,
    val accountLabel: String,
    val loadRooms: () -> List<CachedRoom>,
    val export: suspend (AegisBackup.ExportRequest, String) -> AegisBackup.Archive,
    val openArchive: suspend (ByteArray, String) -> BackupBundle,
    val merge: suspend (BackupBundle) -> MergeReport,
    val restoreKeys: suspend (BackupBundle, Boolean) -> KeyRestoreReport,
    val onKeysRestored: () -> Unit,
)

/**
 * 设置 → 备份与导出.
 *
 * Three independent products on one page, because they share the password UI
 * and the same "where does the file go" picker:
 *  1. export (all sessions / selected / keys only) → encrypted `.aegisbak`;
 *  2. import → password → preview → merge into the local cache;
 *  3. keys only → export, plus "恢复密钥" with its "可解 N/M" report.
 *
 * All crypto and merge logic lives in [AegisBackup] (data layer, unit tested);
 * this file owns the state machine and the bytes on disk. Every expensive step
 * (PBKDF2, archive encode/decode, whole-cache scan) runs off the main thread
 * and the banner says what is happening — a 20k-message archive takes a moment.
 */
@Composable
fun BackupScreen(
    controller: BackupController,
    onBack: () -> Unit,
) {
    val accountLabel = controller.accountLabel
    val accountId = controller.accountId
    val onLoadRooms = controller.loadRooms
    val onExport = controller.export
    val onOpenArchive = controller.openArchive
    val onMerge = controller.merge
    val onRestoreKeys = controller.restoreKeys
    val onKeysRestored = controller.onKeysRestored
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val s = LocalStrings.current

    // -- shared ---------------------------------------------------------------
    var busy by remember { mutableStateOf(false) }
    var progressLabel by remember { mutableStateOf<String?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var passwordVisible by remember { mutableStateOf(false) }

    // -- export ---------------------------------------------------------------
    var scopeChoice by remember { mutableStateOf(BackupScope.AllSessions) }
    var rooms by remember { mutableStateOf<List<CachedRoom>>(emptyList()) }
    var selectedRoomIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var password by remember { mutableStateOf("") }
    var passwordConfirm by remember { mutableStateOf("") }
    var exported by remember { mutableStateOf<AegisBackup.Archive?>(null) }

    // -- import ---------------------------------------------------------------
    var importBytes by remember { mutableStateOf<ByteArray?>(null) }
    var importPassword by remember { mutableStateOf("") }
    var importBundle by remember { mutableStateOf<BackupBundle?>(null) }
    var importPreview by remember { mutableStateOf<ImportPreview?>(null) }
    var mergeReport by remember { mutableStateOf<MergeReport?>(null) }

    // -- keys -----------------------------------------------------------------
    var keyPassword by remember { mutableStateOf("") }
    var keyPasswordConfirm by remember { mutableStateOf("") }
    var keyExported by remember { mutableStateOf<AegisBackup.Archive?>(null) }
    var keyRestoreBytes by remember { mutableStateOf<ByteArray?>(null) }
    var keyRestorePassword by remember { mutableStateOf("") }
    var keyReport by remember { mutableStateOf<KeyRestoreReport?>(null) }
    var mismatchBundle by remember { mutableStateOf<BackupBundle?>(null) }

    LaunchedEffect(Unit) {
        rooms = withContext(Dispatchers.IO) {
            runCatching { onLoadRooms() }.getOrDefault(emptyList())
        }
    }

    fun showError(e: Throwable) {
        errorText = when (e) {
            is BackupPasswordException -> s.backupWrongPassword
            is BackupFormatException -> e.message ?: s.backupUnreadable
            else -> e.message ?: s.backupOpFailed
        }
    }

    /** Runs [block] with the busy banner, mapping every failure to [errorText]. */
    fun runBusy(label: String, block: suspend () -> Unit) {
        if (busy) return
        errorText = null
        busy = true
        progressLabel = label
        scope.launch {
            try {
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                showError(e)
            } finally {
                busy = false
                progressLabel = null
            }
        }
    }

    // -- file pickers ---------------------------------------------------------
    var pendingArchive by remember { mutableStateOf<AegisBackup.Archive?>(null) }
    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val archive = pendingArchive
        pendingArchive = null
        if (uri == null || archive == null) return@rememberLauncherForActivityResult
        runBusy(s.backupWritingFile) {
            val failure = runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(archive.bytes)
                        out.flush()
                    } ?: error(s.backupCannotCreateFile)
                }
            }.exceptionOrNull()
            if (failure != null) {
                showError(failure)
            } else if (archive.kind == BackupKind.Keys) {
                keyExported = archive
            } else {
                exported = archive
            }
        }
    }

    var openTarget by remember { mutableStateOf(OpenTarget.Import) }
    val openLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runBusy(s.backupReadingFile) {
            val bytes = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    val data = input.readBytes()
                    if (data.size > MAX_IMPORT_BYTES) error(s.backupFileTooBig)
                    data
                } ?: error(s.backupCannotReadFile)
            }
            when (openTarget) {
                OpenTarget.Import -> {
                    importBytes = bytes
                    importBundle = null
                    importPreview = null
                    mergeReport = null
                }

                OpenTarget.Keys -> {
                    keyRestoreBytes = bytes
                    keyReport = null
                }
            }
        }
    }

    /** Validates the two password fields and starts the sealed-then-save flow. */
    fun beginExport(request: AegisBackup.ExportRequest, pass: String, confirm: String) {
        if (pass != confirm) {
            errorText = s.backupPasswordMismatch
            return
        }
        val problem = BackupCrypto.passwordProblem(pass)
        if (problem != null) {
            errorText = problem
            return
        }
        if (request.scope == BackupScope.Selected && request.selectedRoomIds.isEmpty()) {
            errorText = s.backupSelectAtLeastOne
            return
        }
        runBusy(s.backupEncrypting) {
            val archive = withContext(Dispatchers.Default) { onExport(request, pass) }
            pendingArchive = archive
            saveLauncher.launch(archive.fileName)
        }
    }

    Scaffold(
        topBar = {
            AppTopBar(
                title = s.backupTitle,
                subtitle = s.backupSubtitle,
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
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            InfoCard(
                icon = Icons.Filled.Lock,
                title = s.backupInfoTitle,
                text = s.backupInfoBody,
            )

            if (busy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = progressLabel ?: s.backupProcessing,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            errorText?.let { message ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            // -- 导出 ---------------------------------------------------------
            SectionLabel(s.backupExportSection)
            Text(
                text = s.backupAccountLine(accountLabel.ifBlank { s.backupCurrentAccount }),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BackupScope.entries.forEach { option ->
                    FilterChip(
                        selected = scopeChoice == option,
                        onClick = {
                            scopeChoice = option
                            errorText = null
                        },
                        label = { Text(option.label) },
                    )
                }
            }
            Text(
                text = scopeChoice.hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (scopeChoice == BackupScope.Selected) {
                if (rooms.isEmpty()) {
                    Text(
                        text = s.backupNoCachedRooms,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        rooms.forEach { room ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = room.id in selectedRoomIds,
                                    onCheckedChange = { checked ->
                                        selectedRoomIds = if (checked) {
                                            selectedRoomIds + room.id
                                        } else {
                                            selectedRoomIds - room.id
                                        }
                                    },
                                )
                                Text(
                                    text = room.name.ifBlank { room.id },
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { selectedRoomIds = rooms.map { it.id }.toSet() }) {
                            Text(s.commonSelectAll)
                        }
                        TextButton(onClick = { selectedRoomIds = emptySet() }) { Text(s.commonClear) }
                    }
                }
            }
            if (scopeChoice != BackupScope.KeysOnly) {
                PasswordField(
                    label = s.backupSetPassword,
                    value = password,
                    onValueChange = { password = it },
                    visible = passwordVisible,
                    onToggleVisible = { passwordVisible = !passwordVisible },
                )
                PasswordHint(password)
                PasswordField(
                    label = s.backupRepeatPassword,
                    value = passwordConfirm,
                    onValueChange = { passwordConfirm = it },
                    visible = passwordVisible,
                    onToggleVisible = { passwordVisible = !passwordVisible },
                )
                Button(
                    onClick = {
                        beginExport(
                            AegisBackup.ExportRequest(
                                scope = scopeChoice,
                                selectedRoomIds = selectedRoomIds,
                                accountNickname = accountLabel,
                            ),
                            password,
                            passwordConfirm,
                        )
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Filled.Save, contentDescription = null)
                    Text(s.backupExportAction, modifier = Modifier.padding(start = 8.dp))
                }
            }
            exported?.let { archive ->
                ResultCard(
                    title = s.backupExportedName(archive.fileName),
                    lines = listOf(
                        s.backupSizeEntries(formatSize(archive.sizeBytes), archive.entryCount),
                        s.backupCounts(
                            archive.roomCount,
                            archive.messageCount,
                            archive.roomKeyCount,
                        ) + if (archive.identityIncluded) s.backupWithIdentity else "",
                        s.backupExportLocationNote,
                    ),
                )
            }

            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            // -- 导入 ---------------------------------------------------------
            SectionLabel(s.backupImportSection)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = {
                        openTarget = OpenTarget.Import
                        openLauncher.launch(arrayOf("application/octet-stream", "*/*"))
                    },
                    enabled = !busy,
                ) { Text(s.backupChooseFile) }
                Text(
                    text = importBytes?.let { s.backupSelectedFile(formatSize(it.size.toLong())) }
                        ?: s.backupNoFileSelected,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (importBytes != null) {
                PasswordField(
                    label = s.backupFilePassword,
                    value = importPassword,
                    onValueChange = { importPassword = it },
                    visible = passwordVisible,
                    onToggleVisible = { passwordVisible = !passwordVisible },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val bytes = importBytes ?: return@OutlinedButton
                            runBusy(s.backupVerifying) {
                                val bundle = withContext(Dispatchers.Default) {
                                    onOpenArchive(bytes, importPassword)
                                }
                                importBundle = bundle
                                importPreview = importPreviewOf(bundle, accountId)
                                mergeReport = null
                            }
                        },
                        enabled = !busy && importPassword.isNotEmpty(),
                    ) { Text(s.commonPreview) }
                    if (importPreview != null) {
                        Button(
                            onClick = {
                                runBusy(s.backupMerging) {
                                    val bundle = importBundle
                                        ?: withContext(Dispatchers.Default) {
                                            onOpenArchive(importBytes ?: ByteArray(0), importPassword)
                                        }
                                    mergeReport = withContext(Dispatchers.IO) { onMerge(bundle) }
                                }
                            },
                            enabled = !busy,
                        ) { Text(s.backupConfirmMerge) }
                    }
                }
                importPreview?.let { preview ->
                    ResultCard(
                        title = s.backupWillImport(preview.roomCount, preview.messageCount),
                        lines = buildList {
                            add(
                                s.backupRoomKeys(preview.roomKeyCount) +
                                    if (preview.hasIdentity) s.backupWithIdentityInline else "",
                            )
                            add(
                                s.backupExportedAt(
                                    formatTime(preview.exportedAtMillis),
                                    preview.appVersion.ifBlank { s.backupUnknown },
                                ),
                            )
                            if (preview.kind == BackupKind.Keys) {
                                add(s.backupKeysOnlyNotice)
                            }
                            if (preview.accountMismatch) {
                                add(
                                    s.backupOtherAccountNotice(
                                        preview.accountNickname.ifBlank { preview.accountId },
                                    ),
                                )
                            }
                            add(s.backupMergeRules)
                        },
                    )
                }
                mergeReport?.let { report ->
                    ResultCard(
                        title = if (report.changed) s.backupMergeDone else s.backupMergeNothing,
                        lines = listOf(
                            s.backupMergeCounts(
                                report.insertedRooms,
                                report.insertedMessages,
                                report.updatedMessages,
                            ),
                            s.backupMergeSkipped(report.skippedDuplicates, report.skippedKeptLocal),
                        ),
                    )
                }
            }

            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            // -- 密钥备份 ------------------------------------------------------
            SectionLabel(s.backupKeysSection)
            Text(
                text = s.backupKeysExplainer,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            PasswordField(
                label = s.backupKeysPassword,
                value = keyPassword,
                onValueChange = { keyPassword = it },
                visible = passwordVisible,
                onToggleVisible = { passwordVisible = !passwordVisible },
            )
            PasswordHint(keyPassword)
            PasswordField(
                label = s.backupRepeatPassword,
                value = keyPasswordConfirm,
                onValueChange = { keyPasswordConfirm = it },
                visible = passwordVisible,
                onToggleVisible = { passwordVisible = !passwordVisible },
            )
            Button(
                onClick = {
                    beginExport(
                        AegisBackup.ExportRequest(
                            scope = BackupScope.KeysOnly,
                            accountNickname = accountLabel,
                        ),
                        keyPassword,
                        keyPasswordConfirm,
                    )
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Filled.Key, contentDescription = null)
                Text(s.backupExportKeys, modifier = Modifier.padding(start = 8.dp))
            }
            keyExported?.let { archive ->
                ResultCard(
                    title = s.backupExportedName(archive.fileName),
                    lines = listOf(
                        s.backupKeysExportedCounts(formatSize(archive.sizeBytes), archive.roomKeyCount) +
                            if (archive.identityIncluded) s.backupWithIdentityInline else "",
                        s.backupKeysExportNote,
                    ),
                )
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    openTarget = OpenTarget.Keys
                    openLauncher.launch(arrayOf("application/octet-stream", "*/*"))
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Filled.UploadFile, contentDescription = null)
                Text(s.backupRestoreKeysAction, modifier = Modifier.padding(start = 8.dp))
            }
            if (keyRestoreBytes != null) {
                PasswordField(
                    label = s.backupKeyFilePassword,
                    value = keyRestorePassword,
                    onValueChange = { keyRestorePassword = it },
                    visible = passwordVisible,
                    onToggleVisible = { passwordVisible = !passwordVisible },
                )
                Button(
                    onClick = {
                        val bytes = keyRestoreBytes ?: return@Button
                        runBusy(s.backupRestoringKeys) {
                            val bundle = withContext(Dispatchers.Default) {
                                onOpenArchive(bytes, keyRestorePassword)
                            }
                            try {
                                val report = withContext(Dispatchers.IO) { onRestoreKeys(bundle, false) }
                                keyReport = report
                                onKeysRestored()
                            } catch (e: BackupAccountMismatchException) {
                                mismatchBundle = bundle
                            }
                        }
                    },
                    enabled = !busy && keyRestorePassword.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(s.backupRestoreKeys) }
            }
            keyReport?.let { report ->
                ResultCard(
                    title = s.backupRestoreDone(report.health.ratioLabel),
                    lines = buildList {
                        add(
                            s.backupIdentityLine(
                                if (report.identityRestored) {
                                    s.backupIdentityRestored
                                } else {
                                    s.backupIdentityMissing
                                },
                                report.roomKeysRestored,
                            ),
                        )
                        if (report.health.roomsWithoutKeys.isNotEmpty()) {
                            add(
                                s.backupMissingKeysRooms(
                                    report.health.roomsWithoutKeys.take(8)
                                        .joinToString(s.commonListSeparator),
                                ),
                            )
                        }
                        add(report.health.note)
                    },
                )
            }

            HorizontalDivider(Modifier.padding(vertical = 12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    Icons.Filled.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = s.backupExportNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    // Restoring another account's keys replaces this device's key material, so
    // it always needs an explicit confirmation.
    mismatchBundle?.let { bundle ->
        AlertDialog(
            onDismissRequest = { mismatchBundle = null },
            title = { Text(s.backupMismatchTitle) },
            text = {
                Text(
                    s.backupMismatchBody(bundle.accountNickname.ifBlank { bundle.accountId }),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val pending = bundle
                        mismatchBundle = null
                        runBusy(s.backupRestoringKeys) {
                            val report = withContext(Dispatchers.IO) { onRestoreKeys(pending, true) }
                            keyReport = report
                            onKeysRestored()
                        }
                    },
                ) { Text(s.backupRestoreAnyway) }
            },
            dismissButton = {
                TextButton(onClick = { mismatchBundle = null }) { Text(s.commonCancel) }
            },
        )
    }
}

/** Which section launched the "open file" picker. */
private enum class OpenTarget { Import, Keys }

@Composable
private fun PasswordField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    visible: Boolean,
    onToggleVisible: () -> Unit,
) {
    val s = LocalStrings.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (visible) {
            VisualTransformation.None
        } else {
            PasswordVisualTransformation()
        },
        trailingIcon = {
            IconButton(onClick = onToggleVisible) {
                Icon(
                    Icons.Filled.Lock,
                    contentDescription = if (visible) s.backupHidePassword else s.backupShowPassword,
                )
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

/** "口令强度" line under a password field; hidden while the field is empty. */
@Composable
private fun PasswordHint(password: String) {
    if (password.isEmpty()) return
    val strength = BackupCrypto.strengthOf(password)
    val color = when (strength) {
        PasswordStrength.TooShort, PasswordStrength.Weak -> MaterialTheme.colorScheme.error
        PasswordStrength.Fair -> MaterialTheme.colorScheme.onSurfaceVariant
        PasswordStrength.Strong -> MaterialTheme.colorScheme.primary
    }
    Text(
        text = "${strength.label} · ${strength.hint}",
        style = MaterialTheme.typography.bodySmall,
        color = color,
    )
}

/** Small tonal card for every "here is what happened" summary. */
@Composable
private fun ResultCard(title: String, lines: List<String>) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            lines.filter { it.isNotBlank() }.forEach { line ->
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Refuse absurd files before reading them into memory. */
private const val MAX_IMPORT_BYTES = 256L * 1024 * 1024

private fun formatSize(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f GB", bytes / 1024.0 / 1024 / 1024)
    bytes >= 1024L * 1024 -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024)
    bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}

private fun formatTime(millis: Long, strings: Strings = stringsNow()): String =
    if (millis <= 0) strings.backupUnknownTime
    else SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(millis))
