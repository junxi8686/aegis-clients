// ── SHARED (phase 4 / S4-3) ─────────────────────────────────────────────────
// Capability interface: group polls (0.1.10).
// Declarations only — see `RoomsApi.kt` for the rules.
//
// 写接口（create/vote/close）返回 `null` = 成功、非空字符串 = 给用户看的错误
// 文案，跟 `ApiClient` 里那三条方法的既有约定一致。语义没改，只是签名搬了家。
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.net

import com.aegis.chat.data.RoomPoll

/** 群投票能力。 */
interface PollsApi {

    /** `POST /rooms/:id/polls`；返回投票 id，`null` 表示失败（错误文案在实现里转成字符串）。 */
    suspend fun createPoll(
        roomId: String,
        question: String,
        options: List<String>,
        multiple: Boolean = false,
        anonymous: Boolean = false,
        durationHours: Int? = null,
    ): String?

    /** `GET /rooms/:id/polls?status=`。 */
    suspend fun roomPolls(roomId: String, status: String? = null): List<RoomPoll>

    /** `POST /rooms/:id/polls/:pollId/vote`。 */
    suspend fun votePoll(roomId: String, pollId: String, optionIds: List<String>): String?

    /** `POST /rooms/:id/polls/:pollId/close`。 */
    suspend fun closePoll(roomId: String, pollId: String): String?
}
