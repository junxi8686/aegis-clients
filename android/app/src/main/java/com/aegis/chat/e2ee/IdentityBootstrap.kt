package com.aegis.chat.e2ee

/**
 * 本机身份密钥「能不能用来做私密聊天」的真实状态。
 *
 * 0.1.11 的问题：身份密钥只在 `POST /auth/register` 时生成并随注册上传，
 * **登录**（换设备 / 重装 / 从备份恢复失败）进来的账号本机没有身份密钥，
 * 于是一路 `skipped=no-identity`：不领房间密钥、不发消息、界面只有一句
 * 「私密聊天未就绪」。这里把“有没有 / 有没有发布上去”拆成可判断的枚举，
 * 界面据此决定给用户哪个按钮。
 */
enum class IdentityState {
    /** 本机没有身份密钥（历史行为；0.1.11 之前登录后就是这个状态）。 */
    Missing,

    /**
     * 本机有身份密钥，但**服务端账号上挂的公钥不是它**。
     *
     * 服务端 0.1.11 只有注册时能写 `publicKey`（没有 `PUT /users/me/publicKey`，
     * `PATCH /users/me` 也不接受该字段）。所以新设备生成的密钥是本地的：
     * 房主自己可以靠“新建一代 epoch、只用自己的公钥包裹自己”把房间救回来，
     * 非房主则要等对端补发（而对端只会按账号上的老公钥包裹）。
     */
    LocalOnly,

    /** 本机有身份密钥，并且服务端账号上的公钥就是它（注册时上传的，或发布成功）。 */
    Published,
}

/**
 * 一次「确保本机有可用于私密聊天的身份密钥」的结果。
 *
 * @param state 见 [IdentityState]。
 * @param created 这次调用**刚刚生成**了新的身份密钥（false = 本来就有）。
 * @param publishAttempted 有没有向服务端发起公钥发布（已发布的不再重复发）。
 * @param serverAcceptedPublish 服务端是否接受了公钥发布（false = 没有该端点 / 被拒）。
 * @param error 失败时的原因（给日志/界面用，可为空）。
 */
data class IdentityBootstrapResult(
    val state: IdentityState,
    val created: Boolean = false,
    val publishAttempted: Boolean = false,
    val serverAcceptedPublish: Boolean = false,
    val error: String? = null,
) {
    /** 本机现在能不能参与端到端加密（能加解密，不代表对端认得出这台设备）。 */
    val usable: Boolean get() = state != IdentityState.Missing

    /** 服务端账号上的公钥是不是本机这一把。 */
    val verifiedByServer: Boolean get() = state == IdentityState.Published

    /** 一句话状态，给设置页 / 私密聊天提示条用。 */
    fun statusLabel(): String = when (state) {
        IdentityState.Missing -> "本设备还没有身份密钥"
        IdentityState.LocalOnly -> "密钥只在本机（服务端账号上还是旧公钥）"
        IdentityState.Published -> "密钥在本机 · 已同步到服务器"
    }
}
