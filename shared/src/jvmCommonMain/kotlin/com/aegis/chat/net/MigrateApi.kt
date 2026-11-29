// ── SHARED (phase 4 / S4-3) ─────────────────────────────────────────────────
// Moved here from `android/app/.../chat/net/ApiClient.kt` (the `interface
// MigrateApi` block at the bottom of that file). Signatures are byte-identical;
// only the package file changed.
//
// **Why `jvmCommonMain` and not `commonMain`**: `migrateDownloadBlob(…, target:
// java.io.File)` takes a real file — the relay download streams into it with
// Range/append semantics, and `shared` has no streaming file abstraction
// (`FileStore` is whole-file `readBytes`/`writeBytes`). Both targets are JVM
// (androidTarget + `jvm("desktop")`), so one intermediate source set sees
// `java.io.File` for both and the signature stays exactly as it was. `MigrateClient`
// lives in that same source set for the same reason.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.net

import java.io.File

/**
 * 迁移页需要的传输层，[com.aegis.chat.net.ApiClient] 实现它。
 * 抽成接口只有一个目的：`data/MigrateClient.kt` 里的状态机（分块、续传、暂停、
 * 校验报告）脱离 Android/OkHttp 也能测，不必起一台真服务器。方法名与
 * `/devices/migrate/…` 一一对应，别在别处再包一层。
 *
 * S4-3：接口本身搬进 `shared`（`jvmCommonMain`），Android 的 `ApiClient` 仍在同一个
 * 包里实现它，所以 `class ApiClient(...) : …, MigrateApi` 一行都不用改。
 */
interface MigrateApi {
    suspend fun migrateStart(): MigrateStartDto

    suspend fun migrateAccept(code: String): MigrateAcceptDto

    suspend fun migrateStatus(code: String): MigrateStatusDto

    suspend fun migrateComplete(code: String): MigrateCompleteDto

    suspend fun migrateCancel(code: String): MigrateCancelDto

    suspend fun migrateBlobHead(code: String): MigrateBlobInfo

    suspend fun migrateUploadBlob(
        code: String,
        offset: Long?,
        bytes: ByteArray,
        onProgress: ((Long, Long) -> Unit)? = null,
    ): MigrateBlobInfo

    suspend fun migrateDownloadBlob(
        code: String,
        resumeFrom: Long,
        target: File,
        onProgress: ((Long, Long) -> Unit)? = null,
    ): Long
}
