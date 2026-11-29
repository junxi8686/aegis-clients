// ── SHARED (phase 4 / S4-3) ─────────────────────────────────────────────────
// Capability interface: friends, blocks, friend requests, user lookup/profile.
// Declarations only — see `RoomsApi.kt` for the rules.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.net

/** 社交能力：好友 / 拉黑 / 好友申请 / 用户搜索与资料。 */
interface SocialApi {

    // -- 好友 ------------------------------------------------------------------

    /** `GET /friends`。 */
    suspend fun friends(): List<FriendDto>

    /** `GET /friend-requests?direction=in|out`。 */
    suspend fun friendRequests(direction: String = "in"): List<FriendRequestDto>

    /** `POST /friend-requests`。 */
    suspend fun sendFriendRequest(nickname: String, message: String? = null): FriendRequestDto

    suspend fun acceptFriendRequest(requestId: String)

    suspend fun rejectFriendRequest(requestId: String)

    /** `DELETE /friends/:nickname`。 */
    suspend fun deleteFriend(nickname: String)

    /** `PATCH /friends/:nickname`。 */
    suspend fun updateFriendRemark(nickname: String, remark: String?): FriendDto

    // -- 拉黑 ------------------------------------------------------------------

    /** `GET /blocks`（`FriendDto` 的同一个形状，服务端就是那么回的）。 */
    suspend fun blocks(): List<FriendDto>

    suspend fun blockUser(nickname: String)

    suspend fun unblockUser(nickname: String)

    // -- 搜索 / 资料 -----------------------------------------------------------

    /** `GET /users/:nickname`（昵称或 uid 前缀，服务端决定匹配规则）。 */
    suspend fun findUser(query: String): UserProfileDto?

    suspend fun getUserProfile(nickname: String): UserProfileDto

    suspend fun getUserByUid(uid: Long): UserProfileDto?

    /** `PATCH /users/me`（简介 / 头像）。 */
    suspend fun updateMyProfile(bio: String? = null, avatarId: String? = null): UserProfileDto

    /** `PATCH /users/me`（改昵称，返回会话里的 [UserInfo]）。 */
    suspend fun patchNickname(nickname: String): UserInfo

    /** `GET /users/:nickname/publicKey`（E2EE 包裹房间密钥要用）。 */
    suspend fun userPublicKey(nickname: String): String?
}
