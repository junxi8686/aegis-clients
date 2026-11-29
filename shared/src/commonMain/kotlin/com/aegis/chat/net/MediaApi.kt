// ── SHARED (phase 4 / S4-3) ─────────────────────────────────────────────────
// Capability interface: binary upload/download against `/uploads`.
// Declarations only — see `RoomsApi.kt` for the rules.
//
// 附件（群文件）分页与统计在 [RoomFilesApi] 里，不在这儿：那条路径是
// `GET /rooms/:id/files`（带 cursor/type 的列表），跟上传/按 id 取回的
// `/uploads` 不是一个能力。Range 续传只在迁移中转包上用到（[MigrateApi]）。
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.net

/** 媒体能力：上传（带进度）/ 按 id 取回。 */
interface MediaApi {

    /**
     * `POST /uploads`（`multipart/form-data`）。
     *
     * [onProgress] 传 0f…1f 的整体进度，在 OkHttp 的写线程上回调。
     */
    suspend fun upload(
        filename: String,
        mime: String,
        bytes: ByteArray,
        onProgress: ((Float) -> Unit)? = null,
    ): UploadDto

    /** `GET /uploads/:id/raw`。 */
    suspend fun downloadUpload(uploadId: String): ByteArray
}
