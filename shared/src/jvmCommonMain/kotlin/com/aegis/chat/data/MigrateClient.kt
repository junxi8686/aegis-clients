// ── SHARED (phase 4 / S4-3) ─────────────────────────────────────────────────
// Moved here from `android/app/src/main/java/com/aegis/chat/data/MigrateClient.kt`.
//
// What changed
//  - the source set: `jvmCommonMain`, not `commonMain` — the relay blob is
//    streamed into a real `java.io.File` (Range/append), and `java.net` /
//    `java.security` / `java.time` are JVM-only. Both targets are JVM, so one
//    intermediate source set serves Android and desktop without touching a line
//    of the state machine.
//  - `[BackupCodec]`: the pack/unpack lambdas are now also reachable through a
//    two-method interface, so the host can hand over one object instead of two
//    closures. The lambdas stay as the primary constructor — Android's
//    `MainActivity` and `data/AegisBackupCodec.kt` both keep working.
//  - nothing else: every guard, phase transition, chunk size, timeout and error
//    code is byte-for-byte the Android original.
//
// `AegisBackup` itself still lives in `android/` (it needs
// `javax.crypto`/`SecretStore`/the SQLite repository) — that is exactly why the
// pack/unpack seam exists rather than a direct dependency.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.data

import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.net.ApiException
import com.aegis.chat.net.MigrateApi
import com.aegis.chat.net.MigrateSignalBus
import com.aegis.chat.net.MigrateStartDto
import com.aegis.chat.net.MigrateStatusDto
import com.aegis.chat.net.ServerEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.Locale

/**
 * 打包 / 解包能力（S4-3）。
 *
 * 存在的理由：内容搬运用的是宿主的 `.aegisbak`（`AegisBackup` + 口令），而
 * `AegisBackup` 仍然留在 android（`javax.crypto` + `SecretStore` + SQLite 仓储）。
 * `MigrateClient` 只要这两个动作，所以把它抽成接口，宿主注入一个实现即可——
 * 迁移状态机本身（分块、续传、暂停、校验报告）一行加解密都不写。
 *
 * Android 的实现是 `data/AegisBackupCodec.kt`（包着 `AegisBackup`）；
 * 测试里给个返回固定字节的实现就能跑完整条状态机。
 */
interface BackupCodec {
    /** 打包：口令 → `.aegisbak` 字节。 */
    suspend fun pack(password: String): ByteArray

    /** 解包 + 合并 + 恢复密钥 + 产出校验报告。 */
    suspend fun unpack(bytes: ByteArray, password: String): MigrateImportReport
}

/**
 * 「迁移到新手机」的客户端状态机（0.1.6）。
 *
 * 分工跟服务端 README 一致：
 *  - **内容搬运**用现有的 `.aegisbak`（[AegisBackup] + 口令），本文件一行加解密都不写，
 *    只通过构造参数里的 [pack] / [unpack] 调用宿主注入的现有实现；
 *  - **信令**用服务端的一次性码 + WS `migrate_request` / `migrate_done` / `migrate_cancelled`；
 *  - **中转**用 `PUT/HEAD/GET /devices/migrate/:code/blob`，服务器只存不透明字节。
 *
 * 两端各一条主线：
 *
 * ```
 * 旧设备  start ──► 二维码+口令 ──► 等接管 ──► 打包 ──► 分块上传(可暂停/续传) ──► 等 migrate_done ──► 完成
 * 新设备  扫码/手输 ──► accept ──► 等旧设备传完 ──► 下载(Range 续传) ──► 导入 ──► 校验报告 ──► complete
 * ```
 *
 * 只在协程里跑：本类自己不持有 `CoroutineScope`（没有一个后台 Job 会漏），
 * 每个 suspend 方法跑在调用方的 scope 里，页面退出即取消。
 */
class MigrateClient(
    private val api: MigrateApi,
    /** 打包：口令 → `.aegisbak` 字节。宿主用 [AegisBackup.export] 实现。 */
    private val pack: suspend (password: String) -> ByteArray,
    /** 解包 + 合并 + 恢复密钥 + 产出校验报告。宿主用 [AegisBackup] 实现。 */
    private val unpack: suspend (bytes: ByteArray, password: String) -> MigrateImportReport,
    /** 下载中转包落地的目录（宿主给 `context.cacheDir`）。 */
    private val scratchDir: File,
    /** 每块大小：1 MiB 在"断点重传代价"和"请求数"之间比较平衡。 */
    private val chunkBytes: Int = DEFAULT_CHUNK_BYTES,
    /** 迁移信令来源（默认 [MigrateSignalBus]，即 `WsClient` 解析出的三条事件）。 */
    private val signals: Flow<ServerEvent> = MigrateSignalBus.events,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {

    /**
     * 次构造（S4-3）：宿主把打包/解包收进一个 [BackupCodec] 时用这个。
     *
     * 与主构造**完全等价**（`codec::pack` / `codec::unpack` 直接转交），所以两个
     * 构造之间没有行为差异；主构造保留是为了 `MainActivity` 里已有的 lambda 调用
     * 一行都不用改。
     */
    constructor(
        api: MigrateApi,
        codec: BackupCodec,
        scratchDir: File,
        chunkBytes: Int = DEFAULT_CHUNK_BYTES,
        signals: Flow<ServerEvent> = MigrateSignalBus.events,
        clock: () -> Long = { System.currentTimeMillis() },
    ) : this(
        api = api,
        pack = codec::pack,
        unpack = codec::unpack,
        scratchDir = scratchDir,
        chunkBytes = chunkBytes,
        signals = signals,
        clock = clock,
    )

    private val _state = MutableStateFlow(MigrateSnapshot())
    val state: StateFlow<MigrateSnapshot> = _state.asStateFlow()

    /** 暂停标记：上传循环在每一块之间读它，落到 [MigrateSnapshot.paused]。 */
    @Volatile
    private var pauseRequested = false

    // -- 旧设备 ---------------------------------------------------------------

    /**
     * `POST /devices/migrate/start` → 8 位码 + 本机生成的 6 位口令。
     *
     * 口令不经过服务器：它只出现在这块屏幕和二维码里，打包时当 `.aegisbak` 的口令用。
     * 同一台旧设备重新开始会让上一个码在服务端立即作废（`cancelledPrevious`），
     * 所以"重新生成"是安全的。
     */
    suspend fun startOldDevice(passcode: String = newPasscode()): MigrateOutcome {
        _state.value = MigrateSnapshot(
            role = MigrateRole.OldDevice,
            phase = MigratePhase.Starting,
            passcode = passcode,
        )
        val started: MigrateStartDto = try {
            api.migrateStart()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return fail(e)
        }
        if (started.code.isBlank()) return fail("MIGRATE_CODE_INVALID", null)
        val expiresAt = started.expiresAt?.let(::parseIsoMillis)
            ?: (clock() + started.expiresInSeconds * 1000L)
        _state.update {
            it.copy(
                phase = MigratePhase.Waiting,
                code = started.code,
                expiresAtMillis = expiresAt,
                maxBlobBytes = started.blob.maxBytes,
                transferredBytes = 0L,
                totalBytes = 0L,
                errorCode = "",
                errorDetail = null,
            )
        }
        return MigrateOutcome.Waiting(started.code)
    }

    /**
     * 等对方（或服务端的记录）把状态推到下一步。
     *
     * WS 事件和 `GET /devices/migrate/:code` 轮询**同时**在跑，谁先到算谁：
     * 服务端的 WS 事件不落库、不重放，旧设备错过 `migrate_request` 之后只有轮询能救，
     * 而轮询最慢要等一个周期，WS 通的时候就不该让用户白等。
     */
    suspend fun awaitOutcome(
        code: String,
        timeoutMillis: Long = WAIT_TIMEOUT_MILLIS,
        pollMillis: Long = POLL_MILLIS,
    ): MigrateOutcome = coroutineScope {
        val result = CompletableDeferred<MigrateOutcome>()
        val signalJob = launch {
            signals.collect { event ->
                when (event) {
                    is ServerEvent.MigrateRequest ->
                        if (event.code == code) {
                            result.complete(
                                MigrateOutcome.Accepted(
                                    newDeviceName = event.newDeviceName,
                                    newDeviceId = event.newDeviceId,
                                ),
                            )
                        }

                    is ServerEvent.MigrateDone ->
                        if (event.code == code) result.complete(MigrateOutcome.Completed(event.blobBytes))

                    is ServerEvent.MigrateCancelled ->
                        if (event.code == code) result.complete(MigrateOutcome.Cancelled)

                    else -> Unit
                }
            }
        }
        val pollJob = launch {
            while (isActive && !result.isCompleted) {
                delay(pollMillis)
                val status = runCatching { api.migrateStatus(code) }.getOrNull() ?: continue
                when (status.status) {
                    MigrateStatusDto.STATUS_ACCEPTED -> result.complete(
                        MigrateOutcome.Accepted(
                            newDeviceName = status.newDevice?.name.orEmpty(),
                            newDeviceId = status.newDevice?.id.orEmpty(),
                        ),
                    )

                    MigrateStatusDto.STATUS_COMPLETED ->
                        result.complete(MigrateOutcome.Completed(status.blob.receivedBytes))

                    MigrateStatusDto.STATUS_CANCELLED -> result.complete(MigrateOutcome.Cancelled)
                    MigrateStatusDto.STATUS_EXPIRED -> result.complete(MigrateOutcome.Expired)
                }
            }
        }
        val outcome = withTimeoutOrNull(timeoutMillis) { result.await() } ?: MigrateOutcome.Timeout
        signalJob.cancel()
        pollJob.cancel()
        when (outcome) {
            is MigrateOutcome.Accepted -> _state.update {
                it.copy(
                    phase = MigratePhase.Packing,
                    peerDeviceName = outcome.newDeviceName,
                )
            }

            is MigrateOutcome.Completed -> _state.update {
                it.copy(phase = MigratePhase.Done, blobBytes = outcome.blobBytes)
            }

            MigrateOutcome.Cancelled -> _state.update {
                it.copy(phase = MigratePhase.Cancelled, errorCode = "MIGRATE_CANCELLED")
            }

            MigrateOutcome.Expired -> _state.update {
                it.copy(phase = MigratePhase.Failed, errorCode = "MIGRATE_CODE_EXPIRED")
            }

            MigrateOutcome.Timeout -> _state.update {
                it.copy(phase = MigratePhase.Failed, errorCode = "MIGRATE_CODE_EXPIRED")
            }

            is MigrateOutcome.Failed -> _state.update {
                it.copy(phase = MigratePhase.Failed, errorCode = outcome.code, errorDetail = outcome.detail)
            }

            else -> Unit
        }
        outcome
    }

    /** 用户点了「暂停」：当前这一块传完后停在原地（不会丢已传的部分）。 */
    fun pauseUpload() {
        pauseRequested = true
        _state.update { it.copy(paused = true) }
    }

    /** 用户点了「继续」：从 `HEAD` 拿到的真实偏移继续，不重传已收的字节。 */
    fun resumeUpload() {
        pauseRequested = false
        _state.update { it.copy(paused = false) }
    }

    /** 页面要走了/用户取消：让上传循环立刻退出（服务端取消另走 [cancel]）。 */
    fun stopUpload() {
        pauseRequested = false
        _state.update { it.copy(paused = false, phase = MigratePhase.Cancelled) }
    }

    /**
     * 打包 + 分块上传（可暂停、断点续传）。
     *
     * 偏移的真相只有两个：本机的 `offset` 和服务端 `HEAD` 的已收字节。任何一次
     * 失败（断网、超时、进程被杀后重进、用户暂停再继续）都重新 `HEAD` 一次，
     * 从服务端真值继续；只有"服务端说偏移不符"才允许回到 0 重传。
     */
    suspend fun uploadArchive(code: String, passcode: String): MigrateOutcome {
        pauseRequested = false
        _state.update {
            it.copy(
                phase = MigratePhase.Packing,
                code = code,
                passcode = passcode,
                paused = false,
                errorCode = "",
                errorDetail = null,
            )
        }
        val archive = try {
            pack(migratePassword(passcode))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return fail("MIGRATE_PACK_FAILED", e.message)
        }
        val total = archive.size.toLong()
        if (total <= 0L) return fail("MIGRATE_PACK_FAILED", null)
        val max = _state.value.maxBlobBytes
        if (max > 0L && total > max) {
            _state.update { it.copy(totalBytes = total, transferredBytes = 0L) }
            return fail("MIGRATE_BLOB_TOO_LARGE", null)
        }
        _state.update {
            it.copy(phase = MigratePhase.Uploading, totalBytes = total, transferredBytes = 0L)
        }

        var offset = headOffset(code, total)
        var attempt = 0
        while (offset < total) {
            if (!waitWhilePaused()) return MigrateOutcome.Cancelled
            _state.update { it.copy(phase = MigratePhase.Uploading, transferredBytes = offset) }
            val end = minOf(offset + chunkBytes.toLong(), total)
            val chunk = archive.copyOfRange(offset.toInt(), end.toInt())
            val attemptResult = runCatching {
                api.migrateUploadBlob(
                    code = code,
                    offset = offset,
                    bytes = chunk,
                    onProgress = { sent, _ ->
                        _state.update { snapshot ->
                            if (sent > snapshot.transferredBytes) {
                                snapshot.copy(transferredBytes = sent)
                            } else {
                                snapshot
                            }
                        }
                    },
                )
            }
            val info = attemptResult.getOrNull()
            if (info != null) {
                // 服务端回报的已收字节才是真的（可能比我们想的少，见下面失败分支）。
                offset = when {
                    info.receivedBytes in (offset + 1)..total -> info.receivedBytes
                    info.receivedBytes == total -> total
                    else -> end
                }
                _state.update { it.copy(transferredBytes = offset) }
                attempt = 0
                continue
            }
            val error = attemptResult.exceptionOrNull()
            if (error is CancellationException) throw error
            val apiError = error as? ApiException
            val apiCode = apiError?.code
            when {
                // 偏移不符：服务端记的字节跟我们对不上（半块落盘、另一台重传过）。
                // 从服务端真值继续，绝不盲目回 0 重传整个包。
                apiCode == "MIGRATE_BLOB_OFFSET_MISMATCH" -> {
                    offset = headOffset(code, total)
                    attempt += 1
                    if (attempt > MAX_UPLOAD_ATTEMPTS) {
                        return fail(apiCode, apiError?.message)
                    }
                }

                apiError == null || apiError.isTransport || apiError.httpStatus == 429 ||
                    apiError.httpStatus in 500..599 -> {
                    attempt += 1
                    if (attempt > MAX_UPLOAD_ATTEMPTS) {
                        return fail(apiCode ?: "NETWORK", apiError?.message)
                    }
                    delay(retryDelayMillis(attempt))
                    offset = headOffset(code, total)
                }

                else -> return fail(apiCode ?: "UNKNOWN", apiError?.message)
            }
        }
        _state.update {
            it.copy(
                phase = MigratePhase.Uploaded,
                totalBytes = total,
                transferredBytes = total,
                paused = false,
            )
        }
        return MigrateOutcome.Uploaded(total)
    }

    // -- 新设备 ---------------------------------------------------------------

    /**
     * 新设备一条龙：`accept` → 等旧设备把包传完 → 下载（Range 续传）→ 导入 → `complete`。
     *
     * 导入失败不会擅自 `complete`：包留在服务器上，用户可以在旧设备上重试，
     * 或者改用「备份与导出」的离线 `.aegisbak`。
     */
    suspend fun acceptAndImport(code: String, passcode: String): MigrateOutcome {
        _state.value = MigrateSnapshot(
            role = MigrateRole.NewDevice,
            phase = MigratePhase.Accepting,
            code = code,
            passcode = passcode,
        )
        val accepted = try {
            api.migrateAccept(code)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return fail(e)
        }
        _state.update {
            it.copy(
                phase = MigratePhase.Downloading,
                peerDeviceName = accepted.oldDevice?.name.orEmpty(),
                oldDeviceOnline = accepted.oldDevice?.online ?: true,
                maxBlobBytes = accepted.blob.maxBytes,
                totalBytes = accepted.blob.receivedBytes,
                transferredBytes = 0L,
                errorCode = "",
                errorDetail = null,
            )
        }

        val file = scratchFileFor(code)
        val expected = try {
            awaitBlobReady(code)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return fail(e)
        }
        if (expected <= 0L) return fail("MIGRATE_BLOB_NOT_FOUND", null)
        if (_state.value.maxBlobBytes > 0L && expected > _state.value.maxBlobBytes) {
            return fail("MIGRATE_BLOB_TOO_LARGE", null)
        }

        val downloaded = try {
            api.migrateDownloadBlob(
                code = code,
                resumeFrom = if (file.length() <= expected) file.length() else 0L,
                target = file,
                onProgress = { done, total ->
                    _state.update {
                        it.copy(
                            phase = MigratePhase.Downloading,
                            transferredBytes = done,
                            totalBytes = if (total > 0L) total else it.totalBytes,
                        )
                    }
                },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return fail(e)
        }
        if (downloaded <= 0L) return fail("MIGRATE_BLOB_NOT_FOUND", null)

        _state.update { it.copy(phase = MigratePhase.Importing, blobBytes = downloaded) }
        val report = try {
            unpack(file.readBytes(), migratePassword(passcode))
        } catch (e: CancellationException) {
            throw e
        } catch (e: BackupPasswordException) {
            return fail("MIGRATE_PASSCODE_WRONG", e.message)
        } catch (e: BackupAccountMismatchException) {
            return fail("MIGRATE_NOT_OWNER", e.message)
        } catch (e: BackupFormatException) {
            return fail("MIGRATE_ARCHIVE_INVALID", e.message)
        } catch (e: Exception) {
            return fail("MIGRATE_ARCHIVE_INVALID", e.message)
        } finally {
            // 明文只在这一刻的字节数组里；落盘的那份立刻删掉。
            runCatching { file.delete() }
        }
        _state.update {
            it.copy(phase = MigratePhase.Done, report = report, blobBytes = downloaded)
        }
        // 收尾：码失效、中转包在服务端立即删除。失败也不影响本机已经导入的数据。
        runCatching { api.migrateComplete(code) }
        return MigrateOutcome.Imported(report, downloaded)
    }

    /** `DELETE /devices/migrate/:code` —— 双向生效（另一台会收到 `migrate_cancelled`）。 */
    suspend fun cancel(code: String): MigrateOutcome {
        stopUpload()
        val result = runCatching { api.migrateCancel(code) }
        _state.update {
            it.copy(
                phase = MigratePhase.Cancelled,
                errorCode = result.exceptionOrNull()?.let { (it as? ApiException)?.code ?: "NETWORK" }
                    .orEmpty(),
            )
        }
        return result.exceptionOrNull()?.let { fail(it) } ?: MigrateOutcome.Cancelled
    }

    /** 补状态（页面重新可见时调一次）：终态直接落到对应阶段。 */
    suspend fun refreshStatus(code: String): MigrateStatusDto? {
        val status = runCatching { api.migrateStatus(code) }.getOrNull() ?: return null
        val phase = when (status.status) {
            MigrateStatusDto.STATUS_ACCEPTED -> when (_state.value.phase) {
                MigratePhase.Waiting -> MigratePhase.Packing
                else -> _state.value.phase
            }

            MigrateStatusDto.STATUS_COMPLETED -> MigratePhase.Done
            MigrateStatusDto.STATUS_CANCELLED -> MigratePhase.Cancelled
            MigrateStatusDto.STATUS_EXPIRED -> MigratePhase.Failed
            else -> _state.value.phase
        }
        _state.update {
            it.copy(
                phase = phase,
                maxBlobBytes = if (status.blob.maxBytes > 0L) status.blob.maxBytes else it.maxBlobBytes,
                totalBytes = if (status.blob.receivedBytes > 0L) {
                    status.blob.receivedBytes
                } else {
                    it.totalBytes
                },
                peerDeviceName = status.newDevice?.name?.takeIf(String::isNotBlank)
                    ?: it.peerDeviceName,
                oldDeviceOnline = status.oldDevice?.online ?: it.oldDeviceOnline,
                errorCode = when (status.status) {
                    MigrateStatusDto.STATUS_CANCELLED -> "MIGRATE_CANCELLED"
                    MigrateStatusDto.STATUS_EXPIRED -> "MIGRATE_CODE_EXPIRED"
                    else -> it.errorCode
                },
            )
        }
        return status
    }

    /** 回到第一步（选角色），并清掉上一个码的状态。 */
    fun reset() {
        pauseRequested = false
        _state.value = MigrateSnapshot()
    }

    // -- 内部 ----------------------------------------------------------------

    /**
     * 等旧设备把包传完，返回服务端已收的字节数。
     *
     * 服务端**没有"上传完成"这个信号**（没有 total，也没有 done 标记），所以只能按
     * 「字节数连续两次不变」判定它传完了；`0` 表示还没开始传（继续等）。
     */
    private suspend fun awaitBlobReady(code: String): Long {
        var last = -1L
        var stable = 0
        var waited = 0L
        while (waited < BLOB_WAIT_TIMEOUT_MILLIS) {
            if (_state.value.phase == MigratePhase.Cancelled) return 0L
            val head = runCatching { api.migrateBlobHead(code) }.getOrNull()
            val received = head?.receivedBytes ?: 0L
            val maxBytes = head?.maxBytes ?: 0L
            if (maxBytes > 0L) {
                _state.update { it.copy(maxBlobBytes = maxBytes) }
            }
            if (received > 0L) {
                _state.update {
                    it.copy(
                        totalBytes = received,
                        transferredBytes = it.transferredBytes.coerceAtMost(received),
                    )
                }
            }
            if (received > 0L && received == last) {
                stable += 1
                if (stable >= BLOB_STABLE_POLLS) return received
            } else {
                stable = 0
                last = received
            }
            delay(BLOB_POLL_MILLIS)
            waited += BLOB_POLL_MILLIS
        }
        return last.coerceAtLeast(0L)
    }

    /** `HEAD` 拿服务端已收字节；拿不到就当 0（第一次上传，从头发）。 */
    private suspend fun headOffset(code: String, total: Long): Long {
        val received = runCatching { api.migrateBlobHead(code).receivedBytes }.getOrDefault(0L)
        return when {
            received <= 0L -> 0L
            received >= total -> total // 服务端收的比本机包还多：只能整包重传
            else -> received
        }
    }

    /** 暂停时停在这一块之间；返回 false 表示用户已经取消/页面走了。 */
    private suspend fun waitWhilePaused(): Boolean {
        while (pauseRequested) {
            if (_state.value.phase == MigratePhase.Cancelled) return false
            delay(PAUSE_POLL_MILLIS)
        }
        return _state.value.phase != MigratePhase.Cancelled
    }

    private fun scratchFileFor(code: String): File {
        if (!scratchDir.exists()) scratchDir.mkdirs()
        return File(scratchDir, "migrate-$code.aegisbak")
    }

    private fun fail(error: Throwable): MigrateOutcome {
        val code = (error as? ApiException)?.code ?: error.javaClass.simpleName
        return fail(code, error.message)
    }

    private fun fail(code: String, detail: String?): MigrateOutcome {
        _state.update {
            it.copy(phase = MigratePhase.Failed, errorCode = code, errorDetail = detail, paused = false)
        }
        return MigrateOutcome.Failed(code, detail)
    }

    companion object {
        /** 默认块大小 1 MiB。 */
        const val DEFAULT_CHUNK_BYTES = 1024 * 1024

        /** 一次迁移最多重试几次（每块都算一次机会）。 */
        private const val MAX_UPLOAD_ATTEMPTS = 5

        /** 等对方接管的超时（码本身 5 分钟有效，留点余量）。 */
        private const val WAIT_TIMEOUT_MILLIS = 6 * 60_000L

        /** 状态轮询周期。 */
        private const val POLL_MILLIS = 3_000L

        /** 等旧设备把包传完的耐心（打包 + 200MB 上传）。 */
        private const val BLOB_WAIT_TIMEOUT_MILLIS = 10 * 60_000L

        /** 包大小判定稳定的轮询周期与次数。 */
        private const val BLOB_POLL_MILLIS = 1_500L
        private const val BLOB_STABLE_POLLS = 2

        /** 暂停时的轮询周期（只等用户点"继续"）。 */
        private const val PAUSE_POLL_MILLIS = 150L

        /** 第 n 次重试前等多久。 */
        internal fun retryDelayMillis(attempt: Int): Long =
            (500L * attempt).coerceIn(500L, 4_000L)

        /**
         * 迁移包的通行口令 = 6 位口令 + 固定前缀。
         *
         * 为什么不直接把 6 位当密码：[BackupCrypto] 要求新包口令至少 8 位
         * （`MIN_PASSWORD_LENGTH`），6 位会被它当场拒掉；而契约要求屏幕上就摆 6 位。
         * 两端用同一个函数派生，导出和导入拿到的是同一个字符串。前缀把用途限定在迁移
         * 这一个场景，也让 6 位口令不会意外撞开某个用同样几位数字做的普通备份。
         *
         * 注意：口令仍然只有 10^6 种，安全性靠的是"码一次性 + 5 分钟 + 包在服务端
         * 只活一会儿"，不是口令强度——所以文案要求当面给、不要发聊天里。
         */
        fun migratePassword(passcode: String): String = "aegis-migrate:v1:$passcode"

        /** 新口令：6 位数字（[SecureRandom]，不用 `Random`）。 */
        fun newPasscode(random: SecureRandom = SecureRandom()): String {
            val value = 100_000 + random.nextInt(900_000)
            return value.toString()
        }

        /** 口令必须是 6 位数字；返回 null 表示可用。 */
        fun passcodeProblem(passcode: String, strings: Strings = stringsNow()): String? = when {
            passcode.isBlank() -> strings.migratePasscodeRequired
            passcode.length != PASSCODE_LENGTH || passcode.any { !it.isDigit() } ->
                strings.migratePasscodeFormat(PASSCODE_LENGTH)

            else -> null
        }

        /** 码归一化：去空白/连字符、转大写；返回 null 表示格式不对。 */
        fun normalizeCode(raw: String): String? {
            val code = raw.replace(" ", "").replace("-", "").uppercase(Locale.ROOT)
            if (code.length != CODE_LENGTH) return null
            if (code.any { !(it in 'A'..'Z' || it in '0'..'9') }) return null
            return code
        }

        /** 服务端 8 位码（展示时按 4-4 分组更易读）。 */
        const val CODE_LENGTH = 8

        /** 迁移口令位数。 */
        const val PASSCODE_LENGTH = 6

        const val SCHEME = "aegis"
        const val HOST = "migrate"

        /** 展示用：`K7M2P9QX` → `K7M2 P9QX`。 */
        fun formatCode(code: String): String =
            if (code.length == CODE_LENGTH) code.substring(0, 4) + " " + code.substring(4) else code

        /**
         * 二维码内容：`aegis://migrate?code=K7M2P9QX&pass=123456&server=https%3A%2F%2F…`
         *
         * 用自定义 scheme（不是 http）：扫码器/浏览器不会当成网页打开，客户端自己认。
         * `server` 只是给新设备提示"这是哪台服务器的迁移"，接管本身还是要用当前登录的
         * 会话（码绑定账号 + 旧设备）。
         */
        fun buildQrPayload(code: String, passcode: String, serverBaseUrl: String): String =
            "$SCHEME://$HOST" +
                "?code=" + URLEncoder.encode(code, "UTF-8") +
                "&pass=" + URLEncoder.encode(passcode, "UTF-8") +
                "&server=" + URLEncoder.encode(serverBaseUrl, "UTF-8")

        /** 解析扫码/深链内容；不是迁移二维码就返回 null（交给别的流程）。 */
        fun parseQr(raw: String): MigrateInvite? {
            val text = raw.trim()
            if (text.isEmpty()) return null
            val uri = try {
                URI(text)
            } catch (_: Exception) {
                return null
            }
            val scheme = uri.scheme ?: return null
            if (!scheme.equals(SCHEME, ignoreCase = true)) return null
            val host = uri.host ?: uri.authority ?: return null
            if (!host.equals(HOST, ignoreCase = true)) return null
            val params = parseQuery(uri.rawQuery)
            val code = normalizeCode(params["code"].orEmpty()) ?: return null
            val passcode = params["pass"].orEmpty().trim()
            return MigrateInvite(
                code = code,
                passcode = passcode,
                serverBaseUrl = params["server"]?.takeIf { it.isNotBlank() },
            )
        }

        private fun parseQuery(query: String?): Map<String, String> {
            if (query.isNullOrBlank()) return emptyMap()
            val out = LinkedHashMap<String, String>()
            query.split('&').forEach { pair ->
                if (pair.isBlank()) return@forEach
                val index = pair.indexOf('=')
                val key = if (index >= 0) pair.substring(0, index) else pair
                val value = if (index >= 0) pair.substring(index + 1) else ""
                out[URLDecoder.decode(key, "UTF-8")] = URLDecoder.decode(value, "UTF-8")
            }
            return out
        }

        /** `2026-11-28T13:24:00.000Z` → 毫秒（解析不了返回 null）。 */
        internal fun parseIsoMillis(iso: String): Long? = runCatching {
            java.time.Instant.parse(iso).toEpochMilli()
        }.getOrNull()
    }
}

/** 迁移的两种角色。 */
enum class MigrateRole {
    /** 要搬走数据的旧手机。 */
    OldDevice,

    /** 接收数据的新手机。 */
    NewDevice,
}

/** 向导当前的阶段（UI 只按它分支，不自己猜）。 */
enum class MigratePhase {
    /** 还没开始 / 还没选角色。 */
    Idle,

    /** 旧设备：正在 `start`。 */
    Starting,

    /** 旧设备：二维码 + 口令已出，等新设备接管。 */
    Waiting,

    /** 旧设备：正在打包 `.aegisbak`。 */
    Packing,

    /** 旧设备：分块上传中（可能处于暂停）。 */
    Uploading,

    /** 旧设备：已全部上传，等新设备取走 / `complete`。 */
    Uploaded,

    /** 新设备：正在 `accept`。 */
    Accepting,

    /** 新设备：等旧设备传完 + 下载（Range 续传）。 */
    Downloading,

    /** 新设备：解包 + 合并 + 恢复密钥。 */
    Importing,

    /** 任一方：完成。 */
    Done,

    /** 任一方：取消。 */
    Cancelled,

    /** 失败（[MigrateSnapshot.errorCode] 说明原因）。 */
    Failed,
}

/** 向导的完整状态：一次迁移的全部可见信息都在这里。 */
data class MigrateSnapshot(
    val role: MigrateRole? = null,
    val phase: MigratePhase = MigratePhase.Idle,
    /** 服务端 8 位一次性码。 */
    val code: String = "",
    /** 本机生成的 6 位口令（不上传服务器，只当面给对方）。 */
    val passcode: String = "",
    /** 码/接管窗口的到期时刻（epoch millis）。 */
    val expiresAtMillis: Long = 0L,
    /** 服务端收包上限（0 = 还不知道）。 */
    val maxBlobBytes: Long = 0L,
    /** 已传/已下的字节数。 */
    val transferredBytes: Long = 0L,
    /** 总量（上传 = 包大小；下载 = 服务端已收字节）。 */
    val totalBytes: Long = 0L,
    /** 打包/下载中途是否被用户暂停。 */
    val paused: Boolean = false,
    /** 失败时的错误码（`MIGRATE_*` 或传输层错误码），UI 按它选文案。 */
    val errorCode: String = "",
    /** 服务端/异常的原始说明，只在需要兜底时展示。 */
    val errorDetail: String? = null,
    /** 对方设备名（旧设备看到新手机名，新设备看到旧手机名）。 */
    val peerDeviceName: String = "",
    /** 旧设备此刻是否在线（离线时接管照样成功，只是收不到 WS 通知）。 */
    val oldDeviceOnline: Boolean = true,
    /** 中转包字节数（完成页展示）。 */
    val blobBytes: Long = 0L,
    /** 新设备的校验报告。 */
    val report: MigrateImportReport? = null,
) {
    /** 0..1；总量还未知时返回 null（UI 用不确定进度条）。 */
    val progress: Float?
        get() {
            if (totalBytes <= 0L) return null
            return (transferredBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        }

    /** 0..100 的整数百分比（"-" 由 UI 处理 null）。 */
    val percent: Int? get() = progress?.let { (it * 100).toInt() }

    val isBusy: Boolean
        get() = phase == MigratePhase.Starting || phase == MigratePhase.Packing ||
            phase == MigratePhase.Uploading || phase == MigratePhase.Accepting ||
            phase == MigratePhase.Downloading || phase == MigratePhase.Importing
}

/** 一次迁移的结局（页面拿它决定下一屏）。 */
sealed interface MigrateOutcome {
    /** 旧设备：码已生成，等新设备接管。 */
    data class Waiting(val code: String) : MigrateOutcome

    /** 旧设备：有新设备接管了。 */
    data class Accepted(val newDeviceName: String, val newDeviceId: String = "") : MigrateOutcome

    /** 旧设备：包已全部上传（服务端已收 [bytes] 字节）。 */
    data class Uploaded(val bytes: Long) : MigrateOutcome

    /** 新设备：导入完成，[report] 是校验报告。 */
    data class Imported(val report: MigrateImportReport, val blobBytes: Long) : MigrateOutcome

    /** 任一方：迁移完成（收到 `migrate_done` 或状态变成 completed）。 */
    data class Completed(val blobBytes: Long = 0L) : MigrateOutcome

    /** 任一方：取消（自己取消，或对方取消）。 */
    data object Cancelled : MigrateOutcome

    /** 码过期 / 接管窗口过期。 */
    data object Expired : MigrateOutcome

    /** 等太久（WS 和轮询都没结果）。 */
    data object Timeout : MigrateOutcome

    /** 失败，[code] 是 `MIGRATE_*` 或传输层错误码。 */
    data class Failed(val code: String, val detail: String? = null) : MigrateOutcome
}

/**
 * 新设备导入后的校验报告。
 *
 * 数字全部来自现成的 [AegisBackup]（`merge` / `restoreKeys` / `keyHealth`），本类只
 * 负责把它摆成「身份密钥 1/1 · 房间密钥 12/12 · 消息 N 条 · 缺密钥的会话」。
 */
data class MigrateImportReport(
    /** 身份密钥是否恢复成功。 */
    val identityRestored: Boolean,
    /** 包里是否带着身份密钥（用来区分"没带"和"带了解不开"）。 */
    val identityExpected: Boolean,
    /** 恢复成功的房间密钥数 / 包里带的房间密钥数。 */
    val roomKeysRestored: Int,
    val roomKeysExpected: Int,
    /** 本次新插入的消息数 / 包里的消息总数。 */
    val messagesImported: Int,
    val messagesInArchive: Int,
    /** 本次新建的会话数。 */
    val roomsImported: Int,
    /** 这台设备现在能解开的加密消息数 / 加密消息总数（[KeyHealthReport]）。 */
    val decryptableMessages: Int,
    val encryptedMessages: Int,
    /** 缺少密钥的会话名（会话列表里显示的就是它）。 */
    val roomsWithoutKeys: List<String>,
) {
    val identityOk: Boolean get() = identityRestored

    val identityTotal: Int get() = if (identityExpected) 1 else 0
}

/**
 * 二维码/深链里的一笔迁移邀请：`aegis://migrate?code=…&pass=…&server=…`。
 *
 * [serverBaseUrl] 只是提示（新设备据此判断"是不是同一台服务器"），接管本身用的是
 * 当前登录的会话——迁移码绑定「账号 + 旧设备」，换台服务器就毫无意义。
 */
data class MigrateInvite(
    val code: String,
    val passcode: String,
    val serverBaseUrl: String? = null,
) {
    /** 口令不是 6 位数字时（一般是手输错了），UI 只提示、不阻止继续。 */
    val passcodeLooksValid: Boolean
        get() = passcode.length == MigrateClient.PASSCODE_LENGTH && passcode.all { it.isDigit() }
}

/**
 * 迁移失败的文案：按服务端错误码分支，五种语言都在 i18n 里。
 *
 * 这张表是本功能唯一的"错误码 → 用户话术"入口：页面只传 [code]，
 * 不要在 UI 里再写一遍 `when (code)`。
 */
fun migrateErrorText(
    code: String,
    detail: String? = null,
    strings: Strings = stringsNow(),
): String = when (code) {
    "MIGRATE_CODE_EXPIRED" -> strings.migrateErrorExpired
    "MIGRATE_CODE_INVALID" -> strings.migrateErrorCodeInvalid
    "MIGRATE_CODE_USED" -> strings.migrateErrorUsed
    "MIGRATE_NOT_OWNER" -> strings.migrateErrorNotOwner
    "MIGRATE_SAME_DEVICE" -> strings.migrateErrorSameDevice
    "MIGRATE_NOT_ACCEPTED" -> strings.migrateErrorNotAccepted
    "MIGRATE_ALREADY_COMPLETED" -> strings.migrateErrorAlreadyCompleted
    "MIGRATE_BLOB_OFFSET_MISMATCH" -> strings.migrateErrorOffset
    "MIGRATE_BLOB_TOO_LARGE" -> strings.migrateErrorTooLarge
    "MIGRATE_BLOB_INVALID_TYPE" -> strings.migrateErrorInvalidType
    "MIGRATE_BLOB_NOT_FOUND" -> strings.migrateErrorBlobMissing
    "MIGRATE_BLOB_ABORTED" -> strings.migrateErrorAborted
    "MIGRATE_CANCELLED" -> strings.migrateErrorCancelled
    "MIGRATE_PASSCODE_WRONG" -> strings.migrateErrorPasscode
    "MIGRATE_ARCHIVE_INVALID" -> strings.migrateErrorArchive
    "MIGRATE_PACK_FAILED" -> strings.migrateErrorPack
    "NETWORK", "TIMEOUT", "BAD_RESPONSE" -> strings.migrateErrorNetwork
    "UNAUTHORIZED", "AUTH_FAILED" -> strings.migrateErrorSession
    else -> detail?.takeIf { it.isNotBlank() } ?: strings.migrateErrorUnknown(code)
}
