package com.aegis.chat.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aegis.chat.e2ee.KeySweepReason
import com.aegis.chat.i18n.LocalStrings

/**
 * 密钥自愈/补发相关的进程内状态（私密聊天专用）。
 *
 * 为什么是全局单例：[SecretChatInfoScreen]（`ui/SecretChatPrivacy.kt`）和将来的
 * 设置页都是纯展示组件，宿主 `MainActivity` 把数据当参数传进来；这次改动不碰
 * 宿主，所以由 [ChatSession] 把「自动帮别人补发密钥」这个开关挂在这里，界面
 * 读它、点它，宿主一行都不用改。
 *
 * 普通聊天不涉及这里：它们的密钥由服务器保管，没有「补发」这回事。
 */
object KeyHealthHub {

    private var session: ChatSession? = null

    /** 「自动帮别人补发密钥」：收到对方的 `key_request` 时自动补发（默认开）。 */
    private var autoResendKeysState: Boolean by mutableStateOf(true)

    /**
     * 只读视图。写入口是 [setAutoResendKeys]：属性若保留 `private set`，它的
     * setter 会和方法名撞成同一个 JVM 签名（`setAutoResendKeys(Z)V`）。
     */
    val autoResendKeys: Boolean get() = autoResendKeysState

    /** 最近一次自愈的时机（诊断用，空串 = 还没跑过）。 */
    var lastSweepReason: String by mutableStateOf("")
        private set

    /** 由 [ChatSession] 在构造时挂上来；同一个进程里最后活跃的会话生效。 */
    fun attach(session: ChatSession) {
        this.session = session
    }

    /** 会话销毁/切换账号时调用。 */
    fun detach(session: ChatSession) {
        if (this.session === session) {
            this.session = null
            autoResendKeysState = true
            lastSweepReason = ""
        }
    }

    /** 会话状态变化时同步一次（只写变化的值，避免无意义重组）。 */
    fun publish(autoResend: Boolean, reason: String?) {
        if (autoResendKeysState != autoResend) autoResendKeysState = autoResend
        if (reason != null && lastSweepReason != reason) lastSweepReason = reason
    }

    /** 用户点了开关：乐观更新 + 交给会话落盘（本机设置，不上传服务器）。 */
    fun setAutoResendKeys(enabled: Boolean) {
        if (autoResendKeysState != enabled) autoResendKeysState = enabled
        session?.setAutoResendKeysToOthers(enabled)
    }

    /** 手动跑一轮自愈（忽略次数/节流限制）。 */
    fun sweepNow() {
        lastSweepReason = KeySweepReason.Manual.wire
        session?.requestKeyHealthSweep()
    }

    /** 当前有没有可用的会话（没有就整个区块隐藏，不留死开关）。 */
    fun isAvailable(): Boolean = session != null
}

/**
 * 私密聊天信息页里的「密钥」区块：**自动帮别人补发密钥**。
 *
 * 只在私密聊天里出现（普通聊天由服务器保管密钥，没有补发这回事）；文案只描述
 * 真实行为，不承诺「绝对安全」。
 */
@Composable
fun SecretKeyAutoResendRow(modifier: Modifier = Modifier) {
    val s = LocalStrings.current
    if (!KeyHealthHub.isAvailable()) return
    val enabled = KeyHealthHub.autoResendKeys
    Column(modifier.fillMaxWidth()) {
        SectionLabel(s.secretChatKeySection)
        SettingRow(
            icon = Icons.Filled.Key,
            title = s.secretChatAutoResendTitle,
            subtitle = if (enabled) s.secretChatAutoResendOn else s.secretChatAutoResendOff,
            onClick = { KeyHealthHub.setAutoResendKeys(!enabled) },
            trailing = {
                Switch(
                    checked = enabled,
                    onCheckedChange = { value -> KeyHealthHub.setAutoResendKeys(value) },
                )
            },
        )
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.Key,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = s.secretChatAutoResendNote,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 8.dp),
            )
        }
        TextButton(
            onClick = { KeyHealthHub.sweepNow() },
            modifier = Modifier.padding(start = 8.dp),
        ) {
            Text(s.secretChatSweepNow)
        }
    }
}
