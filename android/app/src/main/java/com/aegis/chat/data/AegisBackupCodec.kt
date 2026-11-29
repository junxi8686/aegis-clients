// ── ANDROID (phase 4 / S4-3) ────────────────────────────────────────────────
// The Android side of `shared/…/data/MigrateClient.kt`'s new `BackupCodec` seam.
//
// `MigrateClient` moved into `shared` (jvmCommonMain); `AegisBackup` did not and
// will not until `javax.crypto` + `e2ee.SecretStore` + the SQLite
// `BackupRepository` are platform seams. So this class is the one place that
// binds them: it holds the `AegisBackup` instance and does exactly what
// `MainActivity`'s two inline lambdas used to do — export the `.aegisbak` bytes,
// and open/merge/restore/verify them into a [MigrateImportReport].
//
// No crypto in here: every operation is a call into `AegisBackup`.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * `AegisBackup` 的 [BackupCodec] 适配器。
 *
 * 签名与 `MainActivity` 里原来那两段 lambda 一一对应：
 *  - [exportMetadata]：打包前要先取一份账号导出元数据（`myExport().summaryForBackup()`），
 *    失败就按"没有元数据"打包（跟原来 `runCatching { … }.getOrNull()` 一致）；
 *  - [accountNickname] / [serverLabel]：写进 `.aegisbak` 头，恢复时用来提示"这是谁、哪台服务器"；
 *  - [onKeysRestored]：解包恢复完身份/房间密钥后调用一次。宿主据此让
 *    `E2eeAccount` 与 `ChatSession` 丢掉内存缓存（换实例才会重新读密钥）。
 */
class AegisBackupCodec(
    private val backup: AegisBackup,
    private val accountNickname: String,
    private val serverLabel: String,
    /** 打包前取元数据；`null` = 没有（打包照样继续）。 */
    private val exportMetadata: suspend () -> String? = { null },
    /** 密钥恢复后的宿主回调（刷 E2EE 缓存）。 */
    private val onKeysRestored: () -> Unit = {},
) : BackupCodec {

    override suspend fun pack(password: String): ByteArray {
        val metadata = runCatching { exportMetadata() }.getOrNull()
        // PBKDF2 很贵，放到 IO 线程；口令是迁移页那 6 位派生出来的那个。
        return withContext(Dispatchers.IO) {
            backup.export(
                AegisBackup.ExportRequest(
                    metadataText = metadata,
                    accountNickname = accountNickname,
                    serverLabel = serverLabel,
                ),
                password,
            ).bytes
        }
    }

    override suspend fun unpack(bytes: ByteArray, password: String): MigrateImportReport {
        val report = withContext(Dispatchers.IO) {
            val bundle = backup.open(bytes, password)
            val merge = backup.merge(bundle)
            // 账号还没建过端到端身份（或包里一个密钥都没有）时 restoreKeys 会拒绝执行；
            // 那不算迁移失败，只是没有密钥可恢复，报告按 0/0 展示，消息照样已经合并进来了。
            val restored = runCatching {
                backup.restoreKeys(bundle, allowOtherAccount = false)
            }.getOrNull()
            val health = restored?.health ?: backup.keyHealth()
            MigrateImportReport(
                identityRestored = restored?.identityRestored == true,
                identityExpected = bundle.identityKeysetBase64 != null,
                roomKeysRestored = restored?.roomKeysRestored ?: 0,
                roomKeysExpected = bundle.roomKeys.size,
                messagesImported = merge.insertedMessages,
                messagesInArchive = bundle.messages.size,
                roomsImported = merge.insertedRooms,
                decryptableMessages = health.decryptableMessages,
                encryptedMessages = health.encryptedMessages,
                roomsWithoutKeys = health.roomsWithoutKeys,
            )
        }
        // 身份/房间密钥换了新的，E2eeAccount 与 ChatSession 缓存在内存里，
        // 必须换实例才会重新读取（和备份恢复后的做法一致）。
        onKeysRestored()
        return report
    }
}
