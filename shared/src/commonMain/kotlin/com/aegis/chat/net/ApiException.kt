// ── SHARED (S4 / 第二刀) ─────────────────────────────────────────────────
// Moved here from android/app/src/main/java/com/aegis/chat/net/ApiException.kt
// (109 lines, sha1 41ffff99…); that copy is deleted in the same cut, so the 294
// references in `android/app` now resolve here — same package, **zero import
// changes** at any call site.
//
// Changes for commonMain (only one line of logic):
//   - `cause.javaClass.simpleName` → `cause::class.simpleName` (`javaClass` is
//     JVM-only; `KClass.simpleName` is a common declaration and yields the same
//     string on Android: `SocketTimeoutException`, `UnknownHostException`, …)
//   - the `userMessage()` copy below is still hard-coded Chinese. That is the
//     pre-existing behaviour, deliberately preserved: this cut is a *move*, not
//     an i18n pass. `Strings` (shared) already carries `backup*`/`common*` keys,
//     so a later cut can map these 90-odd codes to `Strings` — see
//     /tmp/NOTES-shared-s4-crypto.md §6.3.
// ─────────────────────────────────────────────────────────────────────────

package com.aegis.chat.net

/**
 * One failed backend call. The backend answers every error as
 * `{"error":{"code":"...","message":"..."}}`, so both fields are preserved for
 * the UI; [httpStatus] is 0 for transport-level failures.
 */
class ApiException(
    val code: String,
    override val message: String,
    val httpStatus: Int = 0,
    /** Server `Retry-After` hint (seconds) for HTTP 429; 0 when absent. */
    val retryAfterSeconds: Int = 0,
    cause: Throwable? = null,
) : Exception(message, cause) {

    /** True when the token is missing/expired and the user must log in again. */
    val isUnauthorized: Boolean
        get() = httpStatus == 401 || code == "UNAUTHORIZED" || code == "AUTH_FAILED"

    /** True when no server answered at all (bad address, offline, timeout). */
    val isTransport: Boolean
        get() = code == "NETWORK" || code == "TIMEOUT" || code == "BAD_RESPONSE"

    /**
     * True when the server simply does not implement this endpoint yet (older
     * backend). Optional features (read receipts, presence, friends, member
     * management) degrade silently instead of showing an error toast.
     */
    val isUnsupportedEndpoint: Boolean
        get() = httpStatus == 404 || httpStatus == 405 || code == "NOT_FOUND" ||
            code == "METHOD_NOT_ALLOWED" || code == "UNSUPPORTED"

    companion object {
        fun network(cause: Throwable): ApiException =
            ApiException(
                "NETWORK",
                "无法连接服务器：${cause.message ?: (cause::class.simpleName ?: "Error")}",
            )

        fun timeout(cause: Throwable): ApiException =
            ApiException("TIMEOUT", "连接服务器超时，请检查地址和网络", cause = cause)

        fun badResponse(cause: Throwable): ApiException =
            ApiException("BAD_RESPONSE", "服务器返回了无法解析的数据", cause = cause)
    }
}

/** Translates backend codes into a message a normal user can act on. */
fun ApiException.userMessage(): String = when (code) {
    "NETWORK" -> "无法连接服务器，请检查地址、端口和网络后重试"
    "TIMEOUT" -> "连接服务器超时，请检查地址和网络后重试"
    "BAD_RESPONSE" -> "服务器返回了无法解析的数据，确认这是 ChatUI M1 服务器吗？"
    "UNAUTHORIZED" -> "登录状态已失效，请重新登录"
    "AUTH_FAILED" -> "昵称或密码错误"
    "NICKNAME_TAKEN" -> "昵称已被占用，换一个昵称试试"
    "INVALID_NICKNAME" -> message.ifBlank { "昵称不合法（最长 32 个字符）" }
    "INVALID_PARAMETER" -> message.ifBlank { "请求参数不合法" }
    "PASSWORD_TOO_SHORT" -> "密码至少 6 位"
    "REGISTRATION_CLOSED" -> "服务器已关闭注册，请联系服务器管理员"
    "REGISTRATION_INVITE_REQUIRED", "INVITE_REQUIRED" -> "服务器仅限邀请注册，需要管理员提供邀请码"
    "INVITE_INVALID" -> "邀请码不正确，请向服务器管理员确认"
    "MEMBER_LIMIT_REACHED" -> "服务器成员人数已达上限，请联系管理员调整"
    "NOT_FOUND" -> "服务器接口不存在，请确认地址是否正确（需要 ChatUI 自托管服务器）"
    "USER_NOT_FOUND" -> "找不到这个昵称的账号，请确认对方已在本服务器注册"
    "ROOM_NOT_FOUND" -> "这个会话已不存在，请刷新会话列表"
    "MESSAGE_NOT_FOUND" -> "消息已不存在，可能已被删除"
    "MESSAGE_DELETED" -> "消息已被删除，无法再编辑"
    "NOT_MEMBER" -> "你不是这个会话的成员，无法查看或发送消息"
    "NOT_FRIENDS" -> "你们还不是好友，请先在通讯录发送好友申请，对方接受后即可私聊"
    "ALREADY_FRIENDS" -> "你们已经是好友了"
    "FRIEND_REQUEST_EXISTS" -> "已经发过好友申请，请等待对方处理"
    // "REQUEST_PENDING" is shared by friend requests and room join requests, so
    // always prefer the backend message (加入申请/好友申请语境不同).
    "REQUEST_PENDING" -> message.ifBlank { "已有待处理的申请" }
    "FRIEND_REQUEST_NOT_FOUND" -> "这条好友申请已不存在"
    "REQUEST_NOT_PENDING" -> "这条好友申请已经处理过了"
    "BLOCKED" -> "对方已将你拉黑，或你已拉黑对方，无法发送消息"
    "ALREADY_MEMBER" -> message.ifBlank { "你已经是这个会话的成员" }
    "ROOM_FULL" -> "房间成员已满，无法继续邀请"
    "ROOM_NAME_TAKEN", "ROOM_NAME_EXISTS", "NAME_TAKEN" ->
        message.ifBlank { "这个名称已被占用，换一个名称试试" }
    // Account deletion / tombstone (backend 1.6.0).
    "OWNER_MUST_TRANSFER" ->
        message.ifBlank { "你是服务器 owner，请先在服务器管理里转让服主，再注销账号" }
    "USER_DELETED" -> message.ifBlank { "该账号已注销" }
    "ACCOUNT_DELETED" -> message.ifBlank { "该账号已注销" }
    "PASSWORD_REQUIRED" -> message.ifBlank { "请输入密码确认" }
    "INVALID_PASSWORD" -> message.ifBlank { "密码不正确" }
    "MEMBER_NOT_FOUND" -> "这个成员已不在会话中"
    "CANNOT_REMOVE_SELF" -> "不能移除自己，请使用“退出会话”"
    "NOT_ROOM_ADMIN" -> "只有会话创建者可以管理成员"
    "INVALID_REPLY" -> "被回复的消息已不存在，请重新选择要回复的消息"
    "MESSAGE_TOO_LONG" -> "消息太长了，请分段发送"
    "INVALID_SCOPE" -> "删除方式不合法"
    "INVALID_ATTACHMENT" -> "附件无效或已过期，请重新选择图片"
    "UPLOAD_NOT_FOUND" -> "附件已不存在，无法下载或预览"
    "POST_NOT_FOUND" -> "这条动态已不存在，可能已被删除"
    "DEVICE_NOT_FOUND" -> "这台设备已不存在，请刷新设备列表"
    "FILE_TOO_LARGE" -> "图片太大了，请重新选择或压缩后再发"
    "FORBIDDEN" -> message.ifBlank { "没有权限执行此操作" }
    "CONFLICT" -> message.ifBlank { "操作冲突，请刷新后重试" }
    "CERT_PIN_MISMATCH" ->
        "服务器证书校验失败：与 App 内置证书不匹配，连接已拒绝（可能被中间人劫持，或服务器证书已轮换需升级 App）"
    "TLS_ERROR" -> "无法验证服务器的 TLS 证书（自签名证书需要先内置到 App）"
    "PAYLOAD_TOO_LARGE" -> "内容太大了，服务器拒绝接收"
    else -> when {
        httpStatus >= 500 -> "服务器内部错误（HTTP $httpStatus）"
        message.isNotBlank() -> message
        else -> "请求失败（$code）"
    }
}
