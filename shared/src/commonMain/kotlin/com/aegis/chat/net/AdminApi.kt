// ── SHARED (phase 4 / S4-3) ─────────────────────────────────────────────────
// Capability interface: server administration (stats/settings/lifecycle/urgent
// notice/export) plus the account-level operations that sit next to it
// (owner transfer, account deletion, device sessions).
// Declarations only — see `RoomsApi.kt` for the rules.
//
// 日志：`ApiClient` 没有 `GET /admin/logs` 这样的方法（服务端日志只走运维侧），
// 所以这里没有 log 方法；`log/AppLog` 是本地文件，不经过 net 层。
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.net

/** 管理能力：stats / settings / lifecycle / urgent-notice / export / 设备会话。 */
interface AdminApi {

    // -- 统计 / 设置 -----------------------------------------------------------

    suspend fun adminStats(): AdminStats

    suspend fun adminSettings(): AdminSettings

    /** `PATCH /admin/settings`：只带要改的字段。 */
    suspend fun updateAdminSettings(
        name: String? = null,
        memberCap: Int? = null,
        registration: String? = null,
        inviteCode: String? = null,
        retentionDays: Int? = null,
        lowBandwidth: Boolean? = null,
    ): AdminSettings

    // -- 关停 / 迁移生命周期 ---------------------------------------------------

    suspend fun lifecycle(): LifecycleDto?

    suspend fun updateLifecycle(
        state: String,
        shutdownAt: String? = null,
        immediate: Boolean = false,
        note: String? = null,
        migrate: MigrateTargetDto? = null,
    ): LifecycleDto?

    suspend fun cancelLifecycle(): LifecycleDto?

    // -- 紧急公告 --------------------------------------------------------------

    suspend fun urgentNotice(): UrgentNoticeDto?

    suspend fun publishUrgentNotice(text: String, ttlHours: Int? = null): UrgentNoticeDto?

    suspend fun withdrawUrgentNotice()

    // -- 服务器归属 / 账号 -----------------------------------------------------

    /** `POST /admin/transfer-owner`。 */
    suspend fun transferServerOwner(nickname: String): ServerOwnerDto

    /** `DELETE /users/me`（带口令确认）。 */
    suspend fun deleteAccount(password: String)

    // -- 设备会话 --------------------------------------------------------------

    suspend fun devices(): List<DeviceDto>

    suspend fun revokeDevice(deviceId: String)

    suspend fun revokeOtherDevices()

    // -- 数据导出 --------------------------------------------------------------

    /** `GET /users/me/export`（整账号导出，迁移打包也复用它取元数据）。 */
    suspend fun myExport(): AccountExportDto
}
