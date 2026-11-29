// ── SHARED (phase 4 / S4-3) ─────────────────────────────────────────────────
// Capability interface: server discovery (`GET /server/info`).
// Declarations only — see `RoomsApi.kt` for the rules.
//
// `ApiClient.lastRtt()` 没有进来：它不是一次请求，是"上一次往返多快"的本地读数
// （`data/DataSaver.kt` 用它调分页大小），没有端点、没有错误码，不属于传输能力。
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.net

/** 服务器自述能力：版本 / 上限 / 是否官方服。 */
interface ServerApi {

    /** `GET /server/info`（未登录可调，登录页用它显示服名）。 */
    suspend fun serverInfo(): ServerInfo

    /** 同上 + `If-None-Match`：`ETag` 没变时 `notModified = true`、没有正文。 */
    suspend fun serverInfoIfChanged(etag: String?): Conditional<ServerInfo>
}
