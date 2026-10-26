package com.aegis.chat.e2ee

import com.aegis.chat.net.ApiClient

/** The caller's wrapped room key for the room's current epoch. */
data class RoomKeyBundle(
    val epoch: Int,
    val keys: Map<String, String>,
)

/**
 * The three server calls the E2EE layer needs: the peer key directory, and the
 * per-recipient wrapped room keys. Abstracted so [E2eeAccount] is unit-testable
 * against a fake server on the JVM.
 */
interface E2eeApi {

    /** `GET /users/:nickname/publicKey` — null when that account has no key. */
    suspend fun publicKey(nickname: String): String?

    /** `GET /rooms/:id/keys` — the caller's own wrapped key for the current epoch. */
    suspend fun roomKeys(roomId: String): RoomKeyBundle

    /** `PUT /rooms/:id/keys` — publish/merge per-member wrapped keys for [epoch]. */
    suspend fun putRoomKeys(roomId: String, epoch: Int, wrapped: Map<String, String>)
}

/** Production adapter over the real REST client. */
class ApiClientE2eeApi(private val api: ApiClient) : E2eeApi {

    override suspend fun publicKey(nickname: String): String? = api.userPublicKey(nickname)

    override suspend fun roomKeys(roomId: String): RoomKeyBundle {
        val dto = api.roomKeys(roomId)
        return RoomKeyBundle(epoch = dto.epoch, keys = dto.keys)
    }

    override suspend fun putRoomKeys(roomId: String, epoch: Int, wrapped: Map<String, String>) {
        api.putRoomKeys(roomId, epoch, wrapped)
    }
}
