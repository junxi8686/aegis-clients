package com.aegis.chat.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aegis.chat.i18n.LocalStrings
import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.net.ServerStore
import com.aegis.chat.net.TlsPinning
import com.aegis.chat.net.UserProfileDto
import com.aegis.chat.net.cleanDisplayText
import com.aegis.chat.net.nameText
import com.aegis.chat.net.optText
import com.aegis.chat.net.text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

// ---------------------------------------------------------------------------
// 按人搜索（通讯录搜索框 + 全局搜索页「用户」分组）
//
// 三条查询路径，全部走真实接口：
//   * 昵称/备注        → 本地好友列表过滤（不联网）；
//   * 纯数字           → GET /users/by-uid/:uid（服务端 1.10+ 的顺序数字 ID）；
//   * 昵称精确命中     → GET /users/:nickname。
//
// 客户端 ApiClient 目前没有 by-uid 方法（net/ 由另一路在改，这里不动它），
// 所以按 ID 找人用同一个会话（同一 baseUrl + token、同一证书锁定客户端）直接
// 发一次请求；解析规则与 `/users/:nickname` 完全一致。
// ---------------------------------------------------------------------------

/** 一个人的最小展示信息（本地好友和远程命中都用它）。 */
data class UserHit(
    val id: String,
    val nickname: String,
    /** 注册顺序分配的数字 ID；旧服务器/旧数据为 null，界面自动隐藏 `ID n`。 */
    val uid: Long? = null,
    /** 服务端头像的附件 id（`GET /uploads/:id` 的末段），[UserAvatar] 用它下载 + 缓存。 */
    val avatarId: String? = null,
    val avatarUrl: String? = null,
    val bio: String = "",
    /** 账号已注销（`USER_DELETED` / `deleted: true`）：能查到但不该加。 */
    val deleted: Boolean = false,
) {
    /**
     * 加好友 / 发起私聊时用的目标：**有数字 ID 就一定按 ID**，昵称只是显示文本。
     *
     * 昵称不唯一，所以昵称永远不能当"这个人的唯一标识"；只有旧服务器完全没有
     * uid 时才退回昵称（服务端也必须接受昵称）。
     */
    val key: String get() = uid?.toString() ?: nickname
}

/** 服务端资料 → 列表/确认卡用的 [UserHit]（加好友、发起私聊统一走它）。 */
fun UserProfileDto.toHit(): UserHit = UserHit(
    id = cleanDisplayText(id) ?: "",
    nickname = cleanDisplayText(nickname) ?: "",
    uid = uid,
    avatarId = cleanDisplayText(avatarId),
    avatarUrl = cleanDisplayText(avatarUrl),
    bio = cleanDisplayText(bio) ?: "",
    deleted = deleted,
)

/** 精确查找的结果状态。 */
enum class UserLookupState {
    /** 找到了。 */
    Found,

    /** 没这个人（服务端 404 USER_NOT_FOUND）。 */
    NotFound,

    /** 账号已注销（服务端 404 USER_DELETED）。 */
    Deleted,

    /** 没登录 / 网络不通 / 服务端没这个接口。 */
    Unavailable,
}

data class UserLookup(
    val state: UserLookupState,
    val hits: List<UserHit> = emptyList(),
    /** 失败原因，只在 [UserLookupState.Unavailable] 时有值。 */
    val message: String? = null,
) {
    val first: UserHit? get() = hits.firstOrNull()
}

/**
 * 按人查账号。所有方法都不抛异常：失败返回空列表 / [UserLookupState.Unavailable]，
 * 由界面决定是显示「没有找到这个人」还是网络错误一行。
 */
object UserDirectory {

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    /** baseUrl → 证书锁定客户端（同一地址复用，避免每次请求新建连接池）。 */
    private val clients = mutableMapOf<String, OkHttpClient>()

    private class Session(val baseUrl: String, val token: String)

    /** 上一次活跃的服务器 + 账号令牌；没登录时 null。 */
    private fun session(context: Context): Session? = runCatching {
        val store = ServerStore(context)
        val server = store.lastActiveServerId()?.let(store::find) ?: return null
        val account = server.activeAccount ?: return null
        Session(server.baseUrl, account.token)
    }.getOrNull()

    @Synchronized
    private fun clientFor(baseUrl: String): OkHttpClient =
        clients.getOrPut(baseUrl) { TlsPinning.restClientFor(baseUrl) }

    private suspend fun request(
        session: Session,
        method: String,
        path: String,
        body: JSONObject? = null,
    ): Pair<Int, String> = withContext(Dispatchers.IO) {
        val url = session.baseUrl.trim().trimEnd('/') + "/api/v1" + path
        val builder = Request.Builder().url(url).header("Accept", "application/json")
        if (session.token.isNotBlank()) {
            builder.header("Authorization", "Bearer ${session.token}")
        }
        val request = when (method) {
            "POST" -> builder.post((body ?: JSONObject()).toString().toRequestBody(jsonMedia)).build()
            else -> builder.get().build()
        }
        clientFor(session.baseUrl).newCall(request).execute().use { response ->
            response.code to response.body?.string().orEmpty()
        }
    }

    /**
     * 头像字节：`GET /api/v1/uploads/:id`（带本机 token，同一套证书锁定客户端）。
     *
     * 为什么放在这里：列表行 / 气泡 / 成员列表都拿不到宿主的 `imageLoader`
     * （那是 MainActivity 的闭包），但头像必须**处处一致**。这里用同一个
     * [ServerStore] 会话自取，解码走 `decodeImageBitmap`（长边 720 采样），
     * 结果由 `UserAvatar` 的 `RemoteAvatarBitmapCache` 缓存，重复请求不会重复下载。
     */
    suspend fun loadAvatar(context: Context, attachmentId: String): ImageBitmap? {
        val id = attachmentId.trim()
        if (id.isEmpty()) return null
        val session = session(context) ?: return null
        val bytes = withContext(Dispatchers.IO) {
            try {
                val url = session.baseUrl.trim().trimEnd('/') + "/api/v1/uploads/" + id
                val builder = Request.Builder().url(url).header("Accept", "image/*")
                if (session.token.isNotBlank()) {
                    builder.header("Authorization", "Bearer ${session.token}")
                }
                clientFor(session.baseUrl).newCall(builder.get().build()).execute().use { response ->
                    if (response.code in 200..299) response.body?.bytes() else null
                }
            } catch (_: Exception) {
                null
            }
        } ?: return null
        return decodeImageBitmap(bytes)
    }

    private fun toHit(json: JSONObject): UserHit = UserHit(
        id = json.nameText("id", json.nameText("userId")),
        // 昵称可能是 JSON null（optString 会给字面量 "null"）：统一走 null 安全读口。
        nickname = json.nameText("nickname", json.nameText("name")),
        uid = if (json.has("uid") && !json.isNull("uid")) {
            json.optLong("uid").takeIf { it > 0L }
        } else {
            null
        },
        avatarId = json.optText("avatarId"),
        avatarUrl = json.optText("avatarUrl"),
        bio = json.text("bio"),
        deleted = json.optBoolean("deleted", false),
    )

    /** `{"error":{"code":…,"message":…}}` → code / message。 */
    private fun errorCode(text: String): String? = runCatching {
        JSONObject(text).optJSONObject("error")?.optString("code")
    }.getOrNull()

    private fun errorMessage(text: String): String? = runCatching {
        JSONObject(text).optJSONObject("error")?.optString("message")?.ifBlank { null }
    }.getOrNull()

    // -- 头像目录（会话列表 / 通讯录 / 聊天页共用） ---------------------------

    /**
     * `userId` → 头像字段（`GET /friends` 的下发带 `avatarId` / `avatarUrl`）。
     *
     * 为什么要有这层：`Friend` / `HomeRow` 这些列表模型没有头像字段，而列表
     * 一秒能滚出几十行——每行各发一次 `/users/:nickname` 会把服务器打死。这里
     * **一次拉全量好友、本进程内缓存 [AVATAR_TTL_MS]**，行头只做一次 map 查找；
     * Compose 读的是 snapshot state，数据到达后自动重组，不用宿主接线。
     */
    private val avatarById = mutableStateMapOf<String, UserHit>()

    /** 昵称（小写）→ userId：私聊会话行只有对方昵称，没有 id。 */
    private val avatarByName = mutableStateMapOf<String, String>()

    /** 60 秒内复用；失败/空结果也记时间，避免离线时每帧重试。 */
    private const val AVATAR_TTL_MS = 60_000L

    /** 两次刷新之间至少隔这么久（滚动/切页会反复触发）。 */
    private const val AVATAR_THROTTLE_MS = 5_000L

    private var avatarsLoadedAt = 0L
    private var avatarsFailedAt = 0L
    private val avatarMutex = Mutex()

    /** 读它就参与重组：`GET /friends` 回来后所有头像行自动换成真头像。 */
    fun avatarFor(userId: String? = null, nickname: String? = null): UserHit? {
        val id = cleanDisplayText(userId)
        if (id != null) avatarById[id]?.let { return it }
        val name = cleanDisplayText(nickname)?.lowercase() ?: return null
        val mapped = avatarByName[name] ?: return null
        return avatarById[mapped]
    }

    /**
     * 刷新头像目录（节流 + 单飞）。
     *
     * - 60 秒内已经拉过就直接返回；
     * - 上一次请求还在这就直接返回（不排队，列表用旧数据渲染）；
     * - 失败只记时间，不抛异常：没有头像最多是首字母，不该让列表报错。
     */
    suspend fun refreshAvatars(context: Context, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force) {
            if (avatarById.isNotEmpty() && now - avatarsLoadedAt < AVATAR_TTL_MS) return
            if (now - avatarsFailedAt < AVATAR_THROTTLE_MS) return
            if (avatarById.isEmpty() && now - avatarsLoadedAt < AVATAR_THROTTLE_MS) return
        }
        if (avatarMutex.isLocked) return
        avatarMutex.lock()
        try {
            val loaded = friends(context)
            if (loaded.isEmpty()) {
                avatarsFailedAt = System.currentTimeMillis()
                return
            }
            loaded.forEach { hit ->
                if (hit.id.isNotBlank()) {
                    avatarById[hit.id] = hit
                    val key = cleanDisplayText(hit.nickname)?.lowercase()
                    if (key != null) avatarByName[key] = hit.id
                }
            }
            avatarsLoadedAt = System.currentTimeMillis()
        } finally {
            avatarMutex.unlock()
        }
    }

    /**
     * 按「昵称或数字 ID」找人，**永远返回候选列表**（可能 0 / 1 / 多条）。
     *
     * 昵称不唯一，所以非数字查询不再假装"精确命中一个人"：
     *   1. 本地目录（好友）里昵称/备注包含关键词的全部命中；
     *   2. 服务器 `GET /users/:nickname` 的那个命中（老后端昵称仍唯一，通常就是它）；
     * 两条合起来按 id 去重、服务器命中排前面，最多 [MAX_CANDIDATES] 条。
     *
     * 纯数字：只走 `GET /users/by-uid/:uid`，那条是**精确**的，列表里只会有一个。
     */
    suspend fun search(
        context: Context,
        rawQuery: String,
        strings: Strings = stringsNow(),
    ): List<UserHit> {
        val query = rawQuery.trim()
        if (query.isEmpty()) return emptyList()
        val numeric = isNumericQuery(query)
        if (numeric) {
            return exact(context, query, strings).hits
        }
        val out = LinkedHashMap<String, UserHit>()
        // 1) 服务器精确命中（老后端昵称唯一 → 这一条就是答案）。
        exact(context, query, strings).first?.let { out[it.id] = it }
        // 2) 本地好友里昵称包含关键词的（重复昵称时这里会出现多条）。
        friends(context)
            .filter { it.nickname.contains(query, ignoreCase = true) }
            .forEach { hit -> if (hit.id !in out) out[hit.id] = hit }
        return out.values.take(MAX_CANDIDATES)
    }

    /** 「昵称或数字 ID」里那个"数字 ID"：1..18 位纯数字。 */
    fun isNumericQuery(query: String): Boolean =
        query.length <= 18 && query.isNotEmpty() && query.all { it in '0'..'9' }

    /** 候选列表最多这么多条（多了用户也选不过来）。 */
    const val MAX_CANDIDATES: Int = 8

    /** `GET /friends` → 本地好友（全局搜索的「用户」分组用）。 */
    suspend fun friends(context: Context): List<UserHit> {
        val session = session(context) ?: return emptyList()
        val (status, body) = try {
            request(session, "GET", "/friends")
        } catch (e: Exception) {
            return emptyList()
        }
        if (status !in 200..299) return emptyList()
        return runCatching {
            val array = JSONArray(body)
            (0 until array.length()).mapNotNull { index ->
                array.optJSONObject(index)?.let { obj -> toHit(obj) }?.takeIf { it.nickname.isNotBlank() }
            }
        }.getOrDefault(emptyList())
    }

    /**
     * 精确查找一个人：纯数字按 ID（`/users/by-uid/:uid`），否则按昵称
     * （`/users/:nickname`，服务端本来就要求昵称唯一，所以是精确命中）。
     */
    suspend fun exact(
        context: Context,
        rawQuery: String,
        strings: Strings = stringsNow(),
    ): UserLookup {
        val query = rawQuery.trim()
        if (query.isEmpty()) return UserLookup(UserLookupState.NotFound)
        val session = session(context)
            ?: return UserLookup(UserLookupState.Unavailable, message = strings.userNoServer)
        val numeric = query.length <= 18 && query.all { it.isDigit() }
        val path = if (numeric) {
            "/users/by-uid/$query"
        } else {
            "/users/${android.net.Uri.encode(query)}"
        }
        val (status, body) = try {
            request(session, "GET", path)
        } catch (e: Exception) {
            return UserLookup(
                UserLookupState.Unavailable,
                message = e.message ?: strings.authCannotConnect,
            )
        }
        if (status in 200..299) {
            val hit = runCatching {
                val root = JSONObject(body)
                toHit(root.optJSONObject("user") ?: root)
            }.getOrNull()
            return if (hit == null || hit.nickname.isBlank()) {
                UserLookup(UserLookupState.NotFound)
            } else {
                UserLookup(UserLookupState.Found, hits = listOf(hit))
            }
        }
        val code = errorCode(body)
        return when {
            code == "USER_DELETED" -> UserLookup(UserLookupState.Deleted)
            code == "USER_NOT_FOUND" || status == 404 -> UserLookup(UserLookupState.NotFound)
            status == 401 -> UserLookup(UserLookupState.Unavailable, message = strings.authSessionExpiredShort)
            code == "NOT_FOUND" || status == 405 -> UserLookup(
                UserLookupState.Unavailable,
                message = strings.userServerTooOld,
            )
            else -> UserLookup(
                UserLookupState.Unavailable,
                message = errorMessage(body) ?: strings.userLookupFailedHttp(status),
            )
        }
    }

    /**
     * 发好友验证申请（`POST /friend-requests`，就是「加好友」页用的那个接口）。
     * 返回 null 表示已发送，否则是要显示给用户的原因。
     *
     * **有 uid 就发 `{uid}`**：昵称不唯一，服务端也支持用 uid 指定收件人
     * （`POST /friend-requests {uid}` / `POST /friend-requests/by-uid/:uid`）。
     * 只有旧服务器/旧数据没有 uid 时才退回 `{nickname}`。
     */
    suspend fun addFriend(
        context: Context,
        hit: UserHit,
        message: String? = null,
        strings: Strings = stringsNow(),
    ): String? {
        val uid = hit.uid
        if (uid == null && hit.nickname.isBlank()) return strings.groupNicknameEmpty
        val session = session(context) ?: return strings.userNoServer
        return try {
            val body = JSONObject()
            if (uid != null) body.put("uid", uid) else body.put("nickname", hit.nickname)
            if (!message.isNullOrBlank()) body.put("message", message)
            val (status, text) = request(session, "POST", "/friend-requests", body)
            if (status in 200..299) {
                null
            } else {
                errorMessage(text) ?: strings.userRequestFailedHttp(status)
            }
        } catch (e: Exception) {
            e.message ?: strings.authCannotConnect
        }
    }

    /** 只有昵称时的旧入口：没有 uid 可用，服务端按昵称找人。 */
    suspend fun addFriend(
        context: Context,
        nickname: String,
        strings: Strings = stringsNow(),
    ): String? {
        if (nickname.isBlank()) return strings.groupNicknameEmpty
        return addFriend(context, UserHit(id = "", nickname = nickname.trim()), strings = strings)
    }
}

/**
 * 列表行头用的头像：**远程优先 → 本地文件 → 首字母**。
 *
 * 数据来自 [UserDirectory.avatarFor]（好友目录一次拉取、60 秒缓存），真正的下载
 * 交给 [UserAvatar] 的附件缓存；同一张头像在会话列表 / 通讯录 / 聊天页只下一次。
 * 调用方只要给 id（好友、会话行）或昵称（私聊行没有对方 id）就能显示头像。
 */
@Composable
fun DirectoryAvatar(
    userId: String? = null,
    nickname: String? = null,
    initial: String,
    color: Color,
    size: Dp = 48.dp,
    corner: Dp = 16.dp,
    load: ImageLoader? = null,
    onClick: (() -> Unit)? = null,
) {
    val hit = UserDirectory.avatarFor(userId = userId, nickname = nickname)
    // 宿主没给 loader 时用目录自带的（同一个 token / 证书锁定客户端），
    // 这样**任何**位置都不会因为"忘了接线"退回字母头像。
    val context = LocalContext.current
    val effectiveLoad: ImageLoader = load ?: { key -> UserDirectory.loadAvatar(context, key) }
    UserAvatar(
        path = null,
        text = initial,
        color = color,
        size = size,
        corner = corner,
        onClick = onClick,
        avatarId = hit?.avatarId,
        avatarUrl = hit?.avatarUrl,
        load = effectiveLoad,
    )
}

/** 通讯录顶部的常驻搜索框（左右 16dp 由调用方给）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactsSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
) {
    val s = LocalStrings.current
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        placeholder = { Text(placeholder ?: s.userSearchHint) },
        singleLine = true,
        shape = CircleShape,
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Filled.Close, contentDescription = s.userSearchClear)
                }
            }
        },
        modifier = modifier.fillMaxWidth(),
    )
}

/**
 * 一条精确查找结果：头像 + 昵称 + `ID n` + 「加好友」。
 *
 * `uid` 为 null（旧服务器）时不显示 `ID n`，卡片本身照常可用。
 */
@Composable
fun UserHitCard(
    hit: UserHit,
    modifier: Modifier = Modifier,
    busy: Boolean = false,
    addEnabled: Boolean = true,
    addLabel: String? = null,
    onAdd: (() -> Unit)? = null,
    /** 宿主提供的图片加载器（聊天页那个）；null 时只显示首字母。 */
    load: ImageLoader? = null,
) {
    val s = LocalStrings.current
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 头像：远程 → 本地 → 首字母。命中人没有头像时就是首字母，和以前一致。
            DirectoryAvatar(
                userId = hit.id,
                nickname = hit.nickname,
                initial = hit.nickname.take(1).ifBlank { "?" },
                color = MaterialTheme.colorScheme.primary,
                size = 44.dp,
                corner = 14.dp,
                load = load,
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = hit.nickname,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val uid = hit.uid
                Text(
                    text = when {
                        uid != null -> "ID $uid"
                        hit.bio.isNotBlank() -> hit.bio
                        else -> s.userSameServerMember
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (onAdd != null) {
                Button(onClick = onAdd, enabled = !busy && addEnabled) {
                    if (busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Text(addLabel ?: s.scrAddFriend)
                    }
                }
            }
        }
    }
}

/** 「没有找到这个人 · 按 ID 精确查找」——搜不到时的唯一提示，不弹窗。 */
@Composable
fun UserSearchEmptyHint(modifier: Modifier = Modifier) {
    Text(
        text = LocalStrings.current.userSearchEmptyHint,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 12.dp),
    )
}

/**
 * 200 ms 防抖：停止输入后才更新 [value]，避免每敲一个字就查一次。
 * 清空输入立刻生效（关掉搜索框时不该还停在旧结果上）。
 */
@Composable
fun rememberDebouncedValue(value: String, delayMillis: Long = 200L): String {
    var debounced by remember { mutableStateOf(value) }
    LaunchedEffect(value) {
        if (value.isEmpty()) {
            debounced = value
            return@LaunchedEffect
        }
        delay(delayMillis)
        debounced = value
    }
    return debounced
}
