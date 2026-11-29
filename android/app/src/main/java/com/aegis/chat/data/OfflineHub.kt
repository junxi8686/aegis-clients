package com.aegis.chat.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 「本机已下线」——全进程的唯一状态源。
 *
 * 用户反馈（截图已确认）：其他设备登录 / 断线以后，界面一直转「正在重连」，
 * 永远不结束。根因是两条独立的循环各自「永不放弃」：
 *  - [com.aegis.chat.net.WsClient] 自己的重连计划（1s → 2s → … 一直加）；
 *  - `ConnectionService` 看门狗 + `ReconnectSignal` 又从外面把 UI 的 socket 拉起来。
 *
 * 现在约定：**重连不是无限的**。连续失败几次（见 `WsClient.MAX_ATTEMPTS_BEFORE_OFFLINE`）、或者服务端明确说
 * 「这个 token 不再有效」（WS 握手 401 / 关闭码 4001·4003·4401·4403）时：
 *  1. 重连循环**停住**（[offline] = true，宿主不再调 `session.listen()`）；
 *  2. 顶上那条「正在重连」的清掉（`LinkStatusStore.reset()`），不再假装还在连；
 *  3. 弹一个明确的弹窗，让用户手动「重新连接」/「重新登录」。
 *
 * 为什么是一个 object：socket 在 UI 层（`ChatSession`）、重连节拍在 Service 层、
 * 弹窗在 Activity 根，三处必须看到同一份状态，否则又会出现「界面还在转圈，其实
 * 早就放弃了」这种中间态。
 */
object OfflineHub {

    /** 下线的理由：文案不同，动作也不同。 */
    enum class Kind {
        /** 普通断线：重连试了几次还是不行 → 用户手动「重新连接」。 */
        Link,

        /** token 失效（401 / 会话被服务端撤销）→ 只能重新登录。 */
        Auth,
    }

    /** True = 重连循环已停止，宿主不要再调 `session.listen()`。 */
    var offline: Boolean by mutableStateOf(false)
        private set

    /** 弹窗现在要不要显示（「稍后」只关弹窗，[offline] 保持 true）。 */
    var dialogVisible: Boolean by mutableStateOf(false)
        private set

    var kind: Kind by mutableStateOf(Kind.Link)
        private set

    /** 给弹窗的一行技术原因（可空；界面有默认文案）。 */
    var reason: String? by mutableStateOf(null)
        private set

    /**
     * 弹窗「重新登录」要做什么：由宿主（`MainActivity`）接线，因为只有它知道
     * 当前是哪台服务器、登录页要怎么预填。null = 宿主还没接（弹窗只留「重新连接」）。
     */
    var onRelogin: (() -> Unit)? = null

    /**
     * 记一次「不行了」。
     *
     * 幂等：已经在 [Auth] 下线状态时，后来的普通断线不会把「请重新登录」降级成
     * 「重新连接」（token 已经无效了，重连没有意义）。
     */
    fun publish(kind: Kind, reason: String? = null) {
        if (this.offline && this.kind == Kind.Auth && kind == Kind.Link) return
        if (this.offline && this.kind == kind && this.reason == reason) {
            // 同一个原因重复上报（两个循环都会报）：只保证弹窗还在。
            dialogVisible = true
            return
        }
        this.kind = kind
        this.reason = reason
        this.offline = true
        this.dialogVisible = true
        // 「正在重连…」必须停：状态机已经放弃了，界面不能继续转圈。
        LinkStatusStore.reset()
    }

    /** 普通断线（WS 连不上 / 重连次数用完）。 */
    fun linkDown(reason: String? = null) = publish(Kind.Link, reason)

    /** token 失效（REST 401 / 服务端说这个会话没了）。 */
    fun authRevoked(reason: String? = null) = publish(Kind.Auth, reason)

    /** 弹窗「稍后」：只收弹窗，不重连（顶上那条连接提示也不再出现）。 */
    fun dismissDialog() {
        dialogVisible = false
    }

    /** 用户点「重新连接」：允许宿主再次 `listen()`，并立刻要一次重连。 */
    fun retryLink() {
        val wasLink = kind == Kind.Link
        offline = false
        dialogVisible = false
        reason = null
        kind = Kind.Link
        LinkStatusStore.reset()
        if (wasLink) ReconnectSignal.requestReconnect()
    }

    /** 用户点「重新登录」/ 重新登录成功 / 换账号：状态整份清掉。 */
    fun clear() {
        offline = false
        dialogVisible = false
        reason = null
        kind = Kind.Link
    }

    /** socket 真的连上了：把上一轮的「下线」结论作废（自动重连成功了就不该再弹）。 */
    fun onConnected() {
        if (!offline) return
        // Auth 下线不在这里自动清：token 失效只能靠重新登录，连上的是旧 socket 也没有意义。
        if (kind == Kind.Link) clear()
    }
}
