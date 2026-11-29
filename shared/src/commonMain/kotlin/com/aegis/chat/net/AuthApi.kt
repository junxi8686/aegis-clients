// ── SHARED (phase 4 / S4-3) ─────────────────────────────────────────────────
// Capability interface: register / login. Declarations + default values.
// See `RoomsApi.kt` for the rules (默认值写在接口里，实现不再重复)。
//
// 为什么单独开一个接口而不塞进 [SocialApi]：这两个方法**不需要 token**
// （`authenticated = false`），是登录页唯一能用的两个端点；登录页把它们之后要
// 用的东西（`AuthResult.token` / `deviceId`）交给宿主的会话层，跟好友/资料不是
// 同一条链路。
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.net

import com.aegis.chat.platform.PlatformInfo

/** 认证能力：注册 / 登录（都要带客户端版本头，实现里已经加好）。 */
interface AuthApi {

    suspend fun register(
        nickname: String,
        password: String,
        invite: String? = null,
        deviceId: String? = null,
        deviceName: String? = null,
        publicKey: String? = null,
        clientVersion: String = PlatformInfo.appVersion,
        clientApiVersion: String = VersionCompat.CLIENT_API_VERSION,
    ): AuthResult

    suspend fun login(
        nickname: String,
        password: String,
        deviceId: String? = null,
        deviceName: String? = null,
        identifier: String? = null,
        clientVersion: String = PlatformInfo.appVersion,
        clientApiVersion: String = VersionCompat.CLIENT_API_VERSION,
    ): AuthResult
}
