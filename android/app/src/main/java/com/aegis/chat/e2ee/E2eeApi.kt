package com.aegis.chat.e2ee

import com.aegis.chat.net.ApiClient
import com.aegis.chat.net.ApiException
import com.aegis.chat.net.RoomMember

/**
 * 调用者自己在该房间的包裹密钥。
 *
 * [keys] 是向后兼容字段（仅 [epoch] 那一代的 `{userId: blob}`，老后端只给这个）；
 * [keysByEpoch] 是 `{epoch: {userId: blob}}`，覆盖**自己的全部历史 epoch**。
 * 客户端必须两路都读：老后端只有 [keys]，新后端才有 [keysByEpoch]。
 */
data class RoomKeyBundle(
    val epoch: Int,
    val keys: Map<String, String>,
    val keysByEpoch: Map<Int, Map<String, String>> = emptyMap(),
    /**
     * 这台设备是不是服务端认可的席位（`GET /rooms/:id/keys` 的 `deviceBound`）。
     *
     * false = 席位在同账号另一台设备上：服务器不报错、但把 `keys/keysByEpoch`
     * 返回成空的。客户端据此判断"领不到"是暂时还是被服务端明确拒绝，并且**不弹**
     * 任何提示（降级成单条消息占位，可点重试）。null = 老后端没有该字段。
     */
    val deviceBound: Boolean? = null,
) {

    /** 本人在 [targetEpoch] 的包裹密钥（历史映射优先，回退当前 epoch 的旧字段）。 */
    fun ownBlob(userId: String, targetEpoch: Int): String? {
        keysByEpoch[targetEpoch]?.get(userId)?.takeIf { it.isNotBlank() }?.let { return it }
        return if (targetEpoch == epoch) keys[userId]?.takeIf { it.isNotBlank() } else null
    }

    /** 服务器给到的 epoch（升序，至少包含 [epoch] 若 ≥1）。 */
    fun epochs(userId: String): List<Int> {
        val all = linkedSetOf<Int>()
        keysByEpoch.keys.sorted().forEach { if (ownBlob(userId, it) != null) all.add(it) }
        if (epoch >= 1 && ownBlob(userId, epoch) != null) all.add(epoch)
        return all.sorted()
    }
}

/**
 * The server calls the E2EE layer needs: the peer key directory and the
 * per-recipient wrapped room keys.
 *
 * Abstracted so [E2eeAccount] is unit-testable against a fake server on the JVM.
 * The 1.9.1 additions ([putRoomKeysBatch], [missingKeyMembers]) have default
 * implementations that degrade to the old single-epoch contract, so older
 * fakes/tests keep compiling and older backends keep working.
 */
interface E2eeApi {

    /** `GET /users/:nickname/publicKey` — null when that account has no key. */
    suspend fun publicKey(nickname: String): String?

    /** `GET /rooms/:id/keys` — the caller's own wrapped keys (含历史 epoch)。 */
    suspend fun roomKeys(roomId: String): RoomKeyBundle

    /** `PUT /rooms/:id/keys` — publish/merge per-member wrapped keys for [epoch]. */
    suspend fun putRoomKeys(roomId: String, epoch: Int, wrapped: Map<String, String>)

    /**
     * `PUT /rooms/:id/keys` — 一次补发多个 epoch（幂等、同 epoch 按 userId 合并）。
     * 默认逐 epoch 调用 [putRoomKeys]，老实现无需改动。
     */
    suspend fun putRoomKeysBatch(roomId: String, byEpoch: Map<Int, Map<String, String>>) {
        byEpoch.toSortedMap().forEach { (epoch, wrapped) -> putRoomKeys(roomId, epoch, wrapped) }
    }

    /**
     * `GET /rooms/:id/keys/missing` — 当前 epoch 还缺包裹密钥的成员（房主/管理员）。
     * 老后端返回 404：降级为空列表，调用方按“没有缺失”处理。
     */
    suspend fun missingKeyMembers(roomId: String): List<String> = emptyList()

    /**
     * `GET /rooms/:id/members` — 服务器权威的成员快照（补发时解析昵称/公钥用，
     * 本地 room DTO 可能比服务器旧）。默认实现返回调用方给的快照之外的“未知”，
     * 老 fake 不用改。
     */
    suspend fun roomMembers(roomId: String): List<RoomMember> = emptyList()

    /**
     * `POST /rooms/:id/keys/rebind` — 把私密聊天的设备席位**显式**转移给这台设备。
     *
     * 服务端对 `PUT /rooms/:id/keys` 做设备绑定：席位在旧设备上时新设备 `PUT`
     * 直接 `403 E2EE_DEVICE_UNAUTHORIZED`，只靠 `GET` 自动接管需要旧设备离线。
     * 默认实现返回 null（老后端 / fake 没有这个端点），调用方按“拿不到”处理。
     */
    suspend fun rebindRoomKeys(roomId: String): RoomKeyBundle? = null

    /**
     * `PUT /users/me/publicKey` — 发布本机新生成的身份公钥。
     *
     * @return true = 服务端接受了这次发布；false = 服务端没有这个端点
     *   （0.1.11 就是这种情况）或明确拒绝，调用方据此提示“公钥没能上传”。
     *   默认 false，老 fake 不用改。
     */
    suspend fun publishPublicKey(publicKeyBase64: String): Boolean = false
}

/** Production adapter over the real REST client. */
class ApiClientE2eeApi(private val api: ApiClient) : E2eeApi {

    override suspend fun publicKey(nickname: String): String? = api.userPublicKey(nickname)

    override suspend fun roomKeys(roomId: String): RoomKeyBundle {
        val dto = api.roomKeys(roomId)
        return RoomKeyBundle(
            epoch = dto.epoch,
            keys = dto.keys,
            keysByEpoch = dto.keysByEpoch,
            deviceBound = dto.deviceBound,
        )
    }

    override suspend fun putRoomKeys(roomId: String, epoch: Int, wrapped: Map<String, String>) {
        api.putRoomKeys(roomId, epoch, wrapped)
    }

    override suspend fun putRoomKeysBatch(roomId: String, byEpoch: Map<Int, Map<String, String>>) {
        api.putRoomKeysBatch(roomId, byEpoch)
    }

    override suspend fun missingKeyMembers(roomId: String): List<String> = try {
        api.missingRoomKeyMembers(roomId).missing
    } catch (e: ApiException) {
        if (e.isUnsupportedEndpoint || e.httpStatus == 403) emptyList() else throw e
    }

    override suspend fun roomMembers(roomId: String): List<RoomMember> = api.roomMembers(roomId)

    override suspend fun rebindRoomKeys(roomId: String): RoomKeyBundle? = try {
        val dto = api.rebindRoomKeys(roomId)
        RoomKeyBundle(
            epoch = dto.epoch,
            keys = dto.keys,
            keysByEpoch = dto.keysByEpoch,
            deviceBound = dto.deviceBound,
        )
    } catch (e: ApiException) {
        // 老服务端没有 rebind（404 `isUnsupportedEndpoint`）：降级成“拿不到”，
        // 不影响主流程；403 同理（席位抢不过来就按缺钥匙处理）。
        null
    }

    override suspend fun publishPublicKey(publicKeyBase64: String): Boolean = try {
        api.publishMyPublicKey(publicKeyBase64)
        true
    } catch (e: ApiException) {
        // 0.1.11 服务端没有 PUT /users/me/publicKey → 404 NOT_FOUND。
        false
    }
}
