// ── SHARED (phase 4 / S4-3) ─────────────────────────────────────────────────
// Capability interface: room-key distribution for end-to-end encrypted rooms.
// Declarations only — see `RoomsApi.kt` for the rules.
//
// 这一层只搬"键怎么在服务器上放/取"，不碰 Tink：包裹、解包、epoch 推进仍在
// `crypto/`（`Epochs`/`Aead` 在 shared，Tink 引擎两端各自 actual）。
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.net

/**
 * E2EE 能力：房间密钥的读取 / 单代发布 / 批量发布 / 缺键成员。
 *
 * 注意别和 `com.aegis.chat.e2ee.E2eeApi` 搞混：那个是**E2EE 账户层**的端口
 * （`RoomKeyBundle` / `publicKey` / 降级语义，`E2eeAccount` 用它，测试里有一堆 fake），
 * 这个是**REST 能力**（`ApiClient` 实现，原样搬方法签名）。两层都留着：
 * 前者决定"怎么用密钥"，后者决定"密钥放在服务器哪里"。合并它们会把
 * `E2eeAccount` 的 fake 全部拉进 rest 形状，S5 之前不做。
 */
interface E2eeApi {

    /** `GET /rooms/:id/keys`。 */
    suspend fun roomKeys(roomId: String): RoomKeysDto

    /** `PUT /rooms/:id/keys` 单代；返回服务端写入的成员数。 */
    suspend fun putRoomKeys(roomId: String, epoch: Int, wrapped: Map<String, String>): Int

    /** `PUT /rooms/:id/keys` 多代一起（重连后补发）；返回写入条数。 */
    suspend fun putRoomKeysBatch(roomId: String, byEpoch: Map<Int, Map<String, String>>): Int

    /** `GET /rooms/:id/keys/missing?epoch=`。 */
    suspend fun missingRoomKeyMembers(roomId: String, epoch: Int? = null): MissingRoomKeysDto
}
