// ── SHARED (phase 4 / S4-3) ─────────────────────────────────────────────────
// Capability interface: history paging, send/edit/delete, pin, read receipts,
// drafts. Declarations only — see the header of `RoomsApi.kt` for the rules
// (no default values, signatures copied 1:1, no paths/error codes here).
//
// `MessageCatchUp` (shared, `data/MessageCatchUp.kt`) depends on **this**
// interface, not on `ApiClient`, which is what made moving it possible.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.net

/** 消息能力：历史分页 / 发送 / 编辑 / 删除 / 置顶 / 已读 / 草稿。 */
interface MessagesApi {

    // -- 历史分页 --------------------------------------------------------------

    /** `GET /rooms/:id/messages?afterSeq=&limit=`。 */
    suspend fun messages(roomId: String, afterSeq: Long = 0L, limit: Int = 50): MessagesPage

    /** 同上 + `If-None-Match`（房间没新消息时让轮询几乎零流量）。 */
    suspend fun messagesIfChanged(
        roomId: String,
        afterSeq: Long = 0L,
        limit: Int = 50,
        etag: String?,
    ): Conditional<MessagesPage>

    // -- 发送 / 编辑 / 删除 / 转发 ---------------------------------------------

    /** `POST /rooms/:id/messages`。 */
    suspend fun sendMessage(
        roomId: String,
        text: String,
        clientMsgId: String,
        replyToId: String? = null,
        forwardedFrom: String? = null,
        kind: String? = null,
        attachmentId: String? = null,
        enc: MessageEnc? = null,
        durationMs: Long? = null,
    ): MessageDto

    /** `PATCH /messages/:id`。 */
    suspend fun editMessage(messageId: String, text: String, enc: MessageEnc? = null): MessageDto

    /** `DELETE /messages/:id?scope=me|all`。 */
    suspend fun deleteMessage(messageId: String, scope: String = "me")

    /** `POST /messages/:id/forward`。 */
    suspend fun forwardMessage(messageId: String, roomId: String): MessageDto

    // -- 置顶 ------------------------------------------------------------------

    suspend fun pinMessage(messageId: String)

    suspend fun unpinMessage(messageId: String)

    /** `GET /rooms/:id/pinned`（置顶栏）。 */
    suspend fun pinnedMessages(roomId: String): List<MessageDto>

    // -- 已读 ------------------------------------------------------------------

    /** `POST /rooms/:id/read`。 */
    suspend fun markRead(
        roomId: String,
        lastSeq: Long,
        deviceId: String? = null,
    ): ReadReceiptDto

    /** `GET /rooms/:id/reads`（多设备已读明细）。 */
    suspend fun roomReads(roomId: String): List<ReadStateDto>

    // -- 草稿（服务端同步，跨设备）---------------------------------------------

    /** `GET /rooms/:id/draft`。 */
    suspend fun roomDraft(roomId: String): DraftDto?

    /** `PUT /rooms/:id/draft`。 */
    suspend fun putDraft(roomId: String, text: String): DraftDto?

    /** `DELETE /rooms/:id/draft`。 */
    suspend fun deleteDraft(roomId: String)
}
