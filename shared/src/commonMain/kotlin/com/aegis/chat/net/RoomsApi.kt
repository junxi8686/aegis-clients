// ── SHARED (phase 4 / S4-3) ─────────────────────────────────────────────────
// Capability interface: what a room screen needs from the server. Declarations
// only — the implementation is still Android's `net/ApiClient.kt`
// (`class ApiClient(...) : RoomsApi, …`), whose method bodies did not change.
//
// Rules that keep this file honest (see /tmp/NOTES-shared-s4-net.md):
//  1. **默认值只写在这里。** Kotlin 不许 override 重复默认值，所以默认值原先
//     留在 `ApiClient` 的实现上会直接编译失败；修法是把它们搬进接口，再从
//     实现上删掉。override 会继承基类的默认值，因此通过 `ApiClient` 具体类型
//     调用的地方一个字都不用改。
//  2. Signatures are copied 1:1 (names, nullability, return types) from
//     `ApiClient`; only `suspend` stays where it was.
//  3. No request path / error code lives here — that all stays in the
//     implementation.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.net

/**
 * 房间能力：列表、成员、权限/审批、邀请、私密聊天开关、群名片，以及服务器的
 * 公告板（`/posts` 动态墙）。
 *
 * 禁言/权限位本身不是一个独立端点——它跟着 [createRoom] / [updateRoom] 的
 * `defaultPermissions` 和 [RoomPermissions] 走，所以放在这里，而不是另开一个
 * `ModerationApi`。
 */
interface RoomsApi {

    // -- 列表 / 增删改 ---------------------------------------------------------

    /** `GET /rooms?compact=`。 */
    suspend fun rooms(compact: Boolean = false): List<RoomDto>

    /** `GET /rooms?compact=` + `If-None-Match`。 */
    suspend fun roomsIfChanged(etag: String?, compact: Boolean = false): Conditional<List<RoomDto>>

    /** `POST /rooms`。 */
    suspend fun createRoom(
        name: String,
        kind: String = "channel",
        description: String? = null,
        defaultPermissions: RoomPermissions? = null,
        joinApproval: Boolean? = null,
    ): RoomDto

    /** `PATCH /rooms/:id`。 */
    suspend fun updateRoom(
        roomId: String,
        name: String? = null,
        description: String? = null,
        defaultPermissions: RoomPermissions? = null,
        joinApproval: Boolean? = null,
    ): RoomDto

    /** `DELETE /rooms/:id`。 */
    suspend fun deleteRoom(roomId: String)

    /** `POST /rooms/:id/members/:nickname/promote`。 */
    suspend fun promoteMember(roomId: String, nickname: String): RoomDto?

    /** `POST /rooms/:id/members/:nickname/demote`。 */
    suspend fun demoteMember(roomId: String, nickname: String): RoomDto?

    // -- 邀请 / 加入 -----------------------------------------------------------

    /** `POST /rooms/:id/invite`（`reset` 让旧链接立即失效）。 */
    suspend fun createInviteLink(roomId: String, reset: Boolean = false): InviteLinkDto

    /** `GET /join/:code`（未登录也能看的预览）。 */
    suspend fun joinPreview(code: String): JoinPreviewDto

    /** `POST /rooms/join`。 */
    suspend fun joinRoom(code: String): JoinResultDto

    /** `GET /rooms?q=`。 */
    suspend fun searchRooms(query: String): List<RoomSearchDto>

    /** `POST /rooms/:id/members`（按 id 主动加入公开房间）。 */
    suspend fun joinRoomById(roomId: String, message: String? = null): JoinResultDto

    /** `POST /rooms/join` 的"申请审批"分支。 */
    suspend fun requestJoin(code: String, message: String? = null): JoinResultDto

    /** `GET /rooms/:id/join-requests?status=`。 */
    suspend fun joinRequests(roomId: String, status: String = "pending"): List<JoinRequestDto>

    suspend fun approveJoinRequest(roomId: String, requestId: String): JoinRequestDto?

    suspend fun rejectJoinRequest(roomId: String, requestId: String): JoinRequestDto?

    // -- 直聊 / 私密聊天 -------------------------------------------------------

    /** `POST /dms`：拿到（或创建）跟 [nickname] 的 1:1 房间。 */
    suspend fun openDirectMessage(nickname: String): RoomDto

    /** `POST /secret-chats/:nickname`。 */
    suspend fun createSecretChat(nickname: String): RoomDto

    /** `PATCH /rooms/:id`：私密聊天的「禁止截屏与录屏」。 */
    suspend fun setScreenProtected(roomId: String, screenProtected: Boolean): RoomDto?

    // -- 成员 / 在线状态 / 群名片 ----------------------------------------------

    /** `GET /rooms/:id/members`。 */
    suspend fun roomMembers(roomId: String): List<RoomMember>

    /** `POST /rooms/:id/members`。 */
    suspend fun addRoomMember(roomId: String, nickname: String): RoomDto?

    /** `DELETE /rooms/:id/members/:nickname`。 */
    suspend fun removeRoomMember(roomId: String, nickname: String): RoomDto?

    /** `DELETE /rooms/:id/members/me`。 */
    suspend fun leaveRoom(roomId: String)

    /** `GET /rooms/:id/presence`。 */
    suspend fun roomPresence(roomId: String): Set<String>

    /** `GET /presence?ids=`。 */
    suspend fun presenceOf(ids: List<String>): Set<String>

    /** `PUT /rooms/:id/members/me/card`：本人在该群的群名片；`null` = 成功。 */
    suspend fun saveMyCardName(roomId: String, cardName: String): String?

    // -- 公告板（`/posts` 动态墙）----------------------------------------------

    /** `GET /posts?limit=`。 */
    suspend fun posts(limit: Int = 50): List<PostDto>

    /** `POST /posts`。 */
    suspend fun createPost(text: String, attachmentId: String? = null): PostDto

    /** `PATCH /posts/:id`。 */
    suspend fun updatePost(postId: String, text: String? = null, archived: Boolean? = null): PostDto

    /** `DELETE /posts/:id`。 */
    suspend fun deletePost(postId: String)
}
