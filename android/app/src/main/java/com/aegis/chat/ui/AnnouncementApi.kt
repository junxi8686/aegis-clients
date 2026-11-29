package com.aegis.chat.ui

import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.log.AppLog
import com.aegis.chat.net.ApiException
import com.aegis.chat.net.TlsPinning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException

/**
 * 0.1.1 新增接口的极薄封装：全服公告发布设置、群公告板、禁言、群主转让。
 *
 * 为什么不放进 `net/ApiClient.kt`：那一份（以及 `ApiModels.kt`）同一时间由另一
 * 路代理在改，这里保持独立、零耦合，只复用它的两个公共设施 ——
 * [TlsPinning.restClientFor]（证书锁定/明文策略一致）和 [ApiException]
 * （错误码 + `Retry-After` 语义一致），因此 UI 侧的错误处理不用分叉。
 *
 * 所有方法都在 IO 线程执行，非 2xx 一律抛 [ApiException]，
 * `code` 保留后端原值（`READ_ONLY` / `MUTED` / `TOO_LATE` / `TOO_MANY_MENTIONS` …）。
 */
class AnnouncementApi(
    baseUrl: String,
    private val tokenProvider: () -> String?,
    private val client: OkHttpClient = TlsPinning.restClientFor(baseUrl),
) {
    private val apiRoot: String = baseUrl.trim().trimEnd('/') + "/api/v1"

    // -- 全服公告频道 ---------------------------------------------------------

    /**
     * `GET /rooms` 里与 0.1.1 群管理相关的只读字段。
     *
     * 返回 roomId → [RoomMeta]。老后端缺字段时全部走默认值（`canPost = null`），
     * 由 [AnnouncementPolicy.canPost] 决定退化行为。
     */
    suspend fun roomsMeta(): Map<String, RoomMeta> {
        val array = parseArray(call("GET", "/rooms"))
        val result = linkedMapOf<String, RoomMeta>()
        for (index in 0 until array.length()) {
            val json = array.optJSONObject(index) ?: continue
            val id = json.optString("id", "")
            if (id.isBlank()) continue
            val muteUntilByUser = linkedMapOf<String, Long>()
            json.optJSONArray("members")?.let { members ->
                for (m in 0 until members.length()) {
                    val member = members.optJSONObject(m) ?: continue
                    val userId = member.optString("id", member.optString("userId", ""))
                    val until = Mutes.isoToMillis(member.optText("muteUntil")) ?: continue
                    if (userId.isNotBlank()) muteUntilByUser[userId] = until
                }
            }
            result[id] = RoomMeta(
                roomId = id,
                kind = json.optString("kind", ""),
                creatorId = json.optString("creatorId", ""),
                role = json.optString("role", ""),
                pinned = json.optBoolean("pinned", false),
                muteAll = json.optBoolean("muteAll", false),
                muteAllUntil = Mutes.isoToMillis(json.optText("muteAllUntil")),
                canPost = if (json.has("canPost")) json.optBoolean("canPost", false) else null,
                publicRead = json.optBoolean("publicRead", false),
                publicWrite = json.optBoolean("publicWrite", false),
                announcementPosters = json.optJSONArray("announcementPosters")?.toStringList().orEmpty(),
                memberMuteUntil = muteUntilByUser,
            )
        }
        return result
    }

    /** `PUT /admin/announcement/settings {adminPost, posters?}` —— 仅服主。 */
    suspend fun updateAnnouncementSettings(adminPost: Boolean, posters: List<String>? = null) {
        val body = JSONObject().put("adminPost", adminPost)
        if (posters != null) body.put("posters", JSONArray(posters))
        call("PUT", "/admin/announcement/settings", body)
    }

    // -- 群公告板 -------------------------------------------------------------

    /** `GET /rooms/:id/notice` —— 成员可读。 */
    suspend fun notice(roomId: String): RoomNotice =
        RoomNotice.fromJson(parseObject(call("GET", "/rooms/$roomId/notice")))

    /** `PUT /rooms/:id/notice {text}` —— creator/admin；空字符串表示清除。 */
    suspend fun putNotice(roomId: String, text: String): RoomNotice =
        RoomNotice.fromJson(parseObject(call("PUT", "/rooms/$roomId/notice", JSONObject().put("text", text))))

    /** `POST /rooms/:id/notice/read` —— 上报已读，返回最新已读人数。 */
    suspend fun markNoticeRead(roomId: String): RoomNotice? {
        val json = parseObject(call("POST", "/rooms/$roomId/notice/read", JSONObject()))
        val readByCount = json.optInt("readByCount", -1)
        val memberCount = json.optInt("memberCount", -1)
        if (readByCount < 0 && memberCount < 0) return null
        return RoomNotice(
            text = "",
            updatedAt = null,
            updatedBy = null,
            updatedByName = null,
            readByCount = readByCount.coerceAtLeast(0),
            memberCount = memberCount.coerceAtLeast(0),
        )
    }

    // -- 禁言 ----------------------------------------------------------------

    /** `PATCH /rooms/:id {muteAll, muteAllUntil?}` —— creator/admin。 */
    suspend fun setMuteAll(roomId: String, muteAll: Boolean, muteAllUntilIso: String?) {
        val body = JSONObject().put("muteAll", muteAll)
        if (muteAllUntilIso != null) body.put("muteAllUntil", muteAllUntilIso)
        call("PATCH", "/rooms/$roomId", body)
    }

    /** `POST /rooms/:id/members/:userId/mute {durationMinutes}`（0 = 解除）。 */
    suspend fun muteMember(roomId: String, userId: String, durationMinutes: Int): MemberMute {
        val body = JSONObject().put("durationMinutes", durationMinutes)
        val json = parseObject(call("POST", "/rooms/$roomId/members/$userId/mute", body))
        return MemberMute(
            userId = json.optString("userId", userId),
            nickname = json.optString("nickname", ""),
            muted = json.optBoolean("muted", durationMinutes > 0),
            muteUntil = Mutes.isoToMillis(json.optText("muteUntil")),
        )
    }

    // -- 群主转让 -------------------------------------------------------------

    /** `POST /rooms/:id/transfer-owner {userId}` —— 仅当前群主。 */
    suspend fun transferOwner(roomId: String, userId: String): String {
        val json = parseObject(
            call("POST", "/rooms/$roomId/transfer-owner", JSONObject().put("userId", userId)),
        )
        return json.optString("creatorId", "")
    }

    // -- Internals -----------------------------------------------------------

    private suspend fun call(method: String, path: String, body: JSONObject? = null): String =
        withContext(Dispatchers.IO) {
            val builder = Request.Builder()
                .url(buildUrl(path))
                .header("Accept", "application/json")
            tokenProvider()?.takeIf { it.isNotBlank() }?.let {
                builder.header("Authorization", "Bearer $it")
            }
            val requestBody = body?.toString()?.toRequestBody(JSON_MEDIA)
            when (method) {
                "GET" -> builder.get()
                "POST" -> builder.post(requestBody ?: EMPTY.toRequestBody(JSON_MEDIA))
                "PUT" -> builder.put(requestBody ?: EMPTY.toRequestBody(JSON_MEDIA))
                "PATCH" -> builder.patch(requestBody ?: EMPTY.toRequestBody(JSON_MEDIA))
                "DELETE" -> builder.delete()
                else -> throw IllegalArgumentException("unsupported method $method")
            }
            try {
                val started = System.currentTimeMillis()
                client.newCall(builder.build()).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    AppLog.network(method, path, response.code, System.currentTimeMillis() - started)
                    if (!response.isSuccessful) throw parseError(response.code, text)
                    text
                }
            } catch (e: ApiException) {
                throw e
            } catch (e: SocketTimeoutException) {
                throw ApiException.timeout(e)
            } catch (e: IOException) {
                throw ApiException.network(e)
            }
        }

    private fun buildUrl(path: String): okhttp3.HttpUrl {
        val builder = "$apiRoot/".toHttpUrl().newBuilder()
        path.trim('/').split('/').filter { it.isNotEmpty() }.forEach(builder::addPathSegment)
        return builder.build()
    }

    private fun parseObject(text: String): JSONObject = try {
        JSONObject(text)
    } catch (e: JSONException) {
        throw ApiException.badResponse(e)
    }

    private fun parseArray(text: String): JSONArray = try {
        JSONArray(text)
    } catch (e: JSONException) {
        throw ApiException.badResponse(e)
    }

    /**
     * `{"error":{"code","message","retryAfterSeconds"}}` → [ApiException]。
     *
     * `MUTED` 的等待秒数服务端同时放在 body 的 `retryAfterSeconds` 和 `Retry-After`
     * 头里，这里两处都读，界面才能显示「还有 12 分钟」。
     */
    private fun parseError(status: Int, text: String): ApiException {
        var code = "HTTP_$status"
        var message = ""
        var retryAfter = 0
        try {
            val json = JSONObject(text)
            val error = json.optJSONObject("error") ?: json
            code = error.optString("code", code)
            message = error.optString("message", "")
            retryAfter = error.optInt("retryAfterSeconds", 0)
        } catch (_: JSONException) {
            // 非 JSON 错误体：保留 code=HTTP_xxx 与原始文本前 200 字。
            message = text.take(200)
        }
        return ApiException(
            code = code,
            message = message,
            httpStatus = status,
            retryAfterSeconds = retryAfter,
        )
    }

    private companion object {
        val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        const val EMPTY = "{}"
    }
}

/** `GET /rooms` 里的 0.1.1 只读字段（全服公告 + 禁言）。 */
data class RoomMeta(
    val roomId: String,
    val kind: String = "",
    val creatorId: String = "",
    val role: String = "",
    /** 全服公告固定置顶。 */
    val pinned: Boolean = false,
    val muteAll: Boolean = false,
    val muteAllUntil: Long? = null,
    /** null = 后端没这个字段（老版本），交给 [AnnouncementPolicy] 退化。 */
    val canPost: Boolean? = null,
    val publicRead: Boolean = false,
    val publicWrite: Boolean = false,
    val announcementPosters: List<String> = emptyList(),
    /** 成员 id → 个人禁言到期时间（`members[].muteUntil`）。 */
    val memberMuteUntil: Map<String, Long> = emptyMap(),
) {
    val isAnnouncement: Boolean get() = isAnnouncementRoom(roomId, kind)
}

/** `GET/PUT /rooms/:id/notice` 的返回体。 */
data class RoomNotice(
    val text: String,
    val updatedAt: String?,
    val updatedBy: String?,
    val updatedByName: String?,
    val readByCount: Int = 0,
    val memberCount: Int = 0,
) {
    val hasText: Boolean get() = text.isNotBlank()

    /** 「已读 8/12」；文案随语言变化，调用方传 `stringsNow()`。 */
    fun readLabel(strings: Strings = stringsNow()): String =
        strings.noticeReadCount(readByCount, memberCount)

    companion object {
        fun fromJson(json: JSONObject): RoomNotice = RoomNotice(
            text = json.optString("text", ""),
            updatedAt = json.optText("updatedAt"),
            updatedBy = json.optText("updatedBy"),
            updatedByName = json.optText("updatedByName"),
            readByCount = json.optInt("readByCount", 0),
            memberCount = json.optInt("memberCount", 0),
        )
    }
}

/** `POST /rooms/:id/members/:userId/mute` 的返回体。 */
data class MemberMute(
    val userId: String,
    val nickname: String,
    val muted: Boolean,
    val muteUntil: Long?,
)

/**
 * 后端没给 `message` 时的兜底文案（新错误码都在这里）。
 *
 * 只换了文案来源：错误码到语义的映射（`READ_ONLY` / `MUTED` / `TOO_LATE` /
 * `TOO_MANY_MENTIONS`）与原来完全一致，`MUTED` 仍按 `Retry-After` 是否大于 0
 * 分成「有倒计时」和「暂时不能发言」两种。
 */
fun announcementErrorMessage(
    e: ApiException,
    strings: Strings = stringsNow(),
): String = when (e.code) {
    "READ_ONLY" -> strings.announceReadOnly
    "MUTED" -> if (e.retryAfterSeconds > 0) {
        strings.muteCountdownRemaining(
            strings.muteDurationMinutes((e.retryAfterSeconds + 59) / 60L),
        )
    } else {
        strings.announceMutedBlocked
    }
    "TOO_LATE" -> strings.recallTooLate
    "TOO_MANY_MENTIONS" -> strings.mentionTooMany
    else -> e.message.ifBlank { strings.announceFailed(e.code) }
}

/** `JSONArray` → `List<String>`（`announcementPosters`）。 */
private fun JSONArray.toStringList(): List<String> = (0 until length()).mapNotNull { index ->
    optString(index, "").takeIf { it.isNotBlank() }
}

/** `optString` 但把 JSON 的 `null` 当成真的 null（`muteUntil`/`updatedAt`）。 */
private fun JSONObject.optText(key: String): String? {
    if (!has(key) || isNull(key)) return null
    return optString(key, "").takeIf { it.isNotBlank() }
}
