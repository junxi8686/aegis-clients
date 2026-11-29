package com.aegis.chat.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import android.widget.Toast
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aegis.chat.data.Message
import com.aegis.chat.i18n.LocalStrings
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.net.ApiException
import com.aegis.chat.net.RoomDto

/**
 * 私密聊天暂时下线（入口全隐藏）。恢复时改回 true。
 *
 * **功能保留、入口隐藏**：`SecretChatHub` / `ChatSession` 的数据链路一行没动，
 * `e2ee/` 也没动；只是所有**用户可见的入口**都用 `if (SECRET_CHAT_VISIBLE)`
 * 包起来，代码结构原样留着，改回 `true` 就整套回来：
 *  - 好友设置页的「开启私密聊天」开关行（`FriendScreens.kt`）；
 *  - 聊天页 ⋮ 里的「发起私密聊天」「私密聊天信息」（`ChatScreens.kt`）；
 *  - 聊天页头部的「私密聊天」状态标签、首次进入的说明条、
 *    「聊天信息」里的加密说明行（`ChatScreens.kt`）；
 *  - 设置 → 隐私与安全里的「端到端加密」行、说明页（含「在本设备新建密钥」/
 *    房间密钥轮换）（`SettingsTab.kt`）。
 *
 * 已经存在的私密聊天**仍然出现在会话列表里**（会话列表的小锁在 `HomeScreens.kt`，
 * 不归这次改动），打开后是只读：能看历史，不能再发新消息（见 [SecretChatRetiredBar]，
 * 因为此刻已经没有任何地方能新建私密聊天了）。
 */
internal const val SECRET_CHAT_VISIBLE = false

/**
 * 加密（e2ee）相关的**状态文案、提示与角标**一律隐藏。恢复时改回 true。
 *
 * 和 [SECRET_CHAT_VISIBLE] 的分工：那个管「入口」（开关行、⋮ 菜单项、设置行、
 * 说明页），这个只管「自己冒出来的字」——toast、问题弹窗、消息角标。
 *
 * 为什么连这些也要藏：加密功能现在用不了，一条「语音消息已加密发送」或一个
 * 「本设备没有身份密钥」的加密弹窗，只会让人以为功能在跑、然后去找一个根本不存
 * 在的开关。所以失败仍然会让用户看见（`reportChatError` 走普通 toast），
 * 只是不再挂加密的名义。
 *
 * **唯一保留的加密文案**是 设置 → 隐私与安全 里那一行「加密」+ 它的一段解释
 * （刻意可见，用词不含「端到端」，见 `SettingsTab.kt`）——那是状态说明，不是入口。
 */
internal const val E2EE_UI_VISIBLE = false

/**
 * 私密聊天（Telegram 式 Secret Chat）在 UI 层的唯一入口。
 *
 * 为什么是一个全局单例：聊天页/会话列表/好友资料页都是纯展示组件（宿主
 * `MainActivity` 把数据当参数传进来），而这次改动不碰 `MainActivity`，所以由
 * [ChatSession] 在每个房间列表刷新时把「哪些房间是私密聊天」「哪些昵称是好友」
 * 写进这里，界面再从这里读。等宿主愿意直接传参时，这里保持只读即可。
 */
object SecretChatHub {

    private var session: ChatSession? = null

    /** 本机已知的私密聊天 roomId（`RoomDto.encryption == "e2ee"`）。 */
    var secretRoomIds: Set<String> by mutableStateOf<Set<String>>(emptySet())
        private set

    /** 好友昵称（小写）：只有好友之间才能发起私密聊天。 */
    private var friendNicknames: Set<String> by mutableStateOf<Set<String>>(emptySet())

    /** 打开中的私密聊天缺钥匙（聊天页据此显示补发条；普通聊天永远 false）。 */
    var secretKeyMissing: Boolean by mutableStateOf(false)
        private set

    /** 本机没有此账号的身份密钥（提示条按钮换成「在本设备新建密钥」）。 */
    var identityMissing: Boolean by mutableStateOf(false)
        private set

    /** 本机有身份密钥，但服务端账号上还是旧公钥（只能本机建房间/接管后可用）。 */
    var identityLocalOnly: Boolean by mutableStateOf(false)
        private set

    /** 由 [ChatSession] 在构造时挂上来；同一个进程里最后活跃的会话生效。 */
    fun attach(session: ChatSession) {
        this.session = session
    }

    /** 会话销毁/切换账号时调用，避免把旧账号的房间当成新账号的。 */
    fun detach(session: ChatSession) {
        if (this.session === session) {
            this.session = null
            secretRoomIds = emptySet()
            friendNicknames = emptySet()
            secretKeyMissing = false
            identityMissing = false
            identityLocalOnly = false
        }
    }

    /** 会话状态变化时同步一次（只写变化的值，避免无意义重组）。 */
    fun publish(
        secretRoomIds: Set<String>,
        friends: Set<String>,
        keyMissing: Boolean = false,
        identityMissing: Boolean = false,
        identityLocalOnly: Boolean = false,
    ) {
        if (this.secretRoomIds != secretRoomIds) this.secretRoomIds = secretRoomIds
        if (this.friendNicknames != friends) this.friendNicknames = friends
        if (this.secretKeyMissing != keyMissing) this.secretKeyMissing = keyMissing
        if (this.identityMissing != identityMissing) this.identityMissing = identityMissing
        if (this.identityLocalOnly != identityLocalOnly) this.identityLocalOnly = identityLocalOnly
    }

    /** 这个房间是不是私密聊天（会话列表的小锁 / 聊天页的私密行为都看它）。 */
    fun isSecretRoom(roomId: String?): Boolean =
        !roomId.isNullOrBlank() && roomId in secretRoomIds

    /** 这个昵称是不是好友（决定「发起私密聊天」是否出现）。 */
    fun isFriend(nickname: String?): Boolean =
        !nickname.isNullOrBlank() && nickname.trim().lowercase() in friendNicknames

    /** 当前有没有可用的会话（没有就整个入口隐藏，不留死按钮）。 */
    fun isAvailable(): Boolean = session != null

    /**
     * 发起私密聊天：`POST /secret-chats/:nickname`，成功后房间带 `encryption:"e2ee"`。
     * 返回 (房间, 错误)，错误直接给调用方 toast/内联显示。
     */
    suspend fun startSecretChat(nickname: String): Pair<RoomDto?, ApiException?> {
        val active = session ?: return null to ApiException("NO_ROOM", stringsNow().secretChatNotLoggedIn)
        return active.startSecretChat(nickname)
    }

    /** 私密聊天「申请补发」：先本地重新同步，再向对方设备广播 `key_request`。 */
    suspend fun requestSecretKeyResend(): ApiException? {
        val active = session ?: return ApiException("NO_ROOM", stringsNow().secretChatNotLoggedIn)
        return active.requestSecretKeyResend()
    }

    /**
     * 「在本设备新建密钥」：给用户的**自助修复入口**。
     *
     * 一次调用做完三件事（不需要用户做别的）：
     *  1. 本机没有身份密钥 → 现场生成并保存（`E2eeAccount.bootstrapIdentity`）；
     *  2. 尝试把公钥发布到服务端（`PUT /users/me/publicKey`，0.1.11 服务端 404）；
     *  3. 把每个私密聊天的房间密钥领一轮（含 `POST /rooms/:id/keys/rebind` 接管席位）。
     *
     * @return null = 现在可以端到端加密；否则是一句可直接展示的原因。
     */
    suspend fun setupEncryptionOnThisDevice(): ApiException? {
        val active = session ?: return ApiException("NO_ROOM", stringsNow().secretChatNotLoggedIn)
        return active.ensureEncryptionReady()
    }

    /** 本机现在有没有可用于私密聊天的身份密钥。 */
    fun hasLocalIdentity(): Boolean = session?.hasLocalIdentity == true

    /**
     * 身份密钥的一句话状态（"密钥只在本机（服务端账号上还是旧公钥）" 之类）。
     *
     * null = 还没跑过自举。界面用它说**实话**：公钥没上传成功时不能显示"已同步"。
     */
    fun identityStatusLabel(): String? = session?.identityBootstrap?.statusLabel()

    /**
     * 「关闭私密聊天」：销毁**本机**该房间的全部 epoch 密钥（历史密文不可再读）。
     *
     * 返回 null = 已销毁；否则是原因（销毁可能已经发生，原因说明服务端缺口）。
     */
    suspend fun closeSecretChat(roomId: String): ApiException? {
        val active = session ?: return ApiException("NO_ROOM", stringsNow().secretChatNotLoggedIn)
        return active.closeSecretChat(roomId)
    }

    /**
     * 单条「读不到」的消息点一下重试：重新向服务器领这个房间的全部 epoch 密钥。
     *
     * 界面（`ui/ChatScreens.kt` 的气泡）直接调这个，宿主不用接线；返回 null =
     * 已经能读了，否则给一句 toast 文案。
     */
    suspend fun retryLockedMessage(messageId: String): ApiException? {
        val active = session ?: return ApiException("NO_ROOM", stringsNow().secretChatNotLoggedIn)
        return active.retryLockedMessage(messageId)
    }
}

/**
 * 「首次进入私密聊天」提示条是否已经关掉：按 roomId 记在本机
 * （SharedPreferences，重启后也不再出现）。
 */
object SecretChatIntro {

    private const val PREFS = "aegis-secret-chat"
    private const val KEY_PREFIX = "intro-seen:"

    /** 进程内缓存：避免每次重组都读一次磁盘。 */
    private val memory = mutableSetOf<String>()

    fun isSeen(context: Context?, roomId: String): Boolean {
        if (roomId.isBlank()) return true
        if (roomId in memory) return true
        val stored = runCatching {
            context?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                ?.getBoolean(KEY_PREFIX + roomId, false) == true
        }.getOrDefault(false)
        if (stored) memory.add(roomId)
        return stored
    }

    fun markSeen(context: Context?, roomId: String) {
        if (roomId.isBlank()) return
        memory.add(roomId)
        runCatching {
            context?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                ?.edit()
                ?.putBoolean(KEY_PREFIX + roomId, true)
                ?.apply()
        }
    }
}

/**
 * 私密聊天首次进入时顶部那条 **可关闭** 的说明（用户要求：只在这里出现，
 * 关掉后不再出现；其余任何地方都不写加密说明）。
 */
@Composable
fun SecretChatIntroBar(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = LocalStrings.current
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                Icons.Filled.Lock,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = s.secretChatIntroBody,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onDismiss) { Text(s.commonGotIt) }
        }
    }
}

/**
 * 私密聊天缺钥匙时的一条提示 + 「申请补发」（不是常驻说明，只在真的解不开时出现）。
 *
 * 对应场景：换了设备 / 重装后本机没有这个私密聊天的密钥。点了先本地重新同步一次，
 * 仍缺就向对方设备广播 `key_request`。普通聊天永远不出现这块。
 */
@Composable
fun SecretChatKeyMissingBar(
    busy: Boolean,
    error: String?,
    onRequest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = LocalStrings.current
    // 0.1.12：这一条不再只是「一句话 + 灰字」——用户要能**自己修好**。
    //  - 本机根本没有身份密钥 → 主按钮是「在本设备新建密钥」（生成 + 发布 + 领密钥）；
    //  - 有了密钥但房间还是缺 → 主按钮是「申请补发」（让对方设备补一份）。
    // 两个动作都直接走 SecretChatHub，宿主（ChatScreens）不需要接线。
    val identityMissing = SecretChatHub.identityMissing
    val identityLocalOnly = SecretChatHub.identityLocalOnly
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var ownBusy by remember(identityMissing) { mutableStateOf(false) }
    var ownError by remember(identityMissing) { mutableStateOf<String?>(null) }
    val anyBusy = busy || ownBusy

    fun run(action: suspend () -> ApiException?) {
        if (anyBusy) return
        scope.launch {
            ownBusy = true
            ownError = null
            val result = runCatching { action() }.getOrElse {
                ApiException("E2EE_UNAVAILABLE", it.message ?: "操作失败")
            }
            ownBusy = false
            ownError = result?.message
            if (result == null) {
                Toast.makeText(
                    context,
                    if (identityMissing) "密钥已在本设备就绪，正在重新领取房间密钥" else "已经向对方申请补发密钥",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    Icons.Filled.Key,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = if (identityMissing) "本设备还没有私密聊天的身份密钥" else s.secretChatKeyMissingTitle,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        if (identityMissing) {
                            run { SecretChatHub.setupEncryptionOnThisDevice() }
                        } else {
                            onRequest()
                        }
                    },
                    enabled = !anyBusy,
                ) {
                    Text(
                        when {
                            anyBusy && identityMissing -> "正在创建…"
                            identityMissing -> "在本设备新建密钥"
                            busy -> s.secretChatKeyMissingApplying
                            else -> s.secretChatKeyMissingApply
                        },
                    )
                }
            }
            Text(
                text = if (identityMissing) {
                    "点上面的按钮会在本机生成密钥并自动领取房间密钥，不需要重新登录"
                } else if (identityLocalOnly) {
                    "本机密钥已就绪；服务端账号上仍是旧公钥，本机创建或接管过的私密聊天可以正常收发"
                } else {
                    s.secretChatKeyMissingBody
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (identityMissing && !anyBusy) {
                TextButton(
                    onClick = { run { SecretChatHub.requestSecretKeyResend() } },
                    enabled = !anyBusy,
                ) { Text(s.secretChatKeyMissingApply) }
            }
            val shown = ownError ?: error
            if (shown != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = shown,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

/**
 * 私密聊天里的消息操作面板：**没有转发**（Secret Chat 的硬规则），
 * 其余与普通会话一致（复制 / 回复 / 编辑 / 置顶 / 删除）。
 *
 * 单独一份而不是给 `MessageActionSheet` 加开关，是因为那个文件这次不在改动范围里。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SecretChatActionSheet(
    message: Message,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onReply: () -> Unit,
    onEdit: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit,
    allowPin: Boolean = true,
) {
    val s = LocalStrings.current
    var confirmClose by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
        ) {
            Text(
                s.msgActions,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            Text(
                text = s.secretChatSummaryLine(message.displaySender, message.summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            Spacer(Modifier.height(8.dp))
            if (!message.isImage || message.text.isNotBlank()) {
                SecretActionRow(s.msgCopy, Icons.Filled.ContentCopy, onCopy)
            }
            SecretActionRow(s.msgReply, Icons.AutoMirrored.Filled.Reply, onReply)
            if (message.mine && !message.system && !message.isImage) {
                SecretActionRow(s.msgEdit, Icons.Filled.Edit, onEdit)
            }
            if (allowPin) {
                SecretActionRow(
                    if (message.pinned) s.msgUnpin else s.msgPin,
                    Icons.Filled.PushPin,
                    onTogglePin,
                )
            }
            SecretActionRow(
                label = s.msgDelete,
                icon = Icons.Filled.Delete,
                onClick = onDelete,
                danger = true,
            )
            // 0.1.12：私密聊天 = 临时聊天。用户要求能**主动关闭**：关掉以后本机
            // 这把房间钥匙销毁，历史密文在这台设备上不可再读（对方设备上的钥匙
            // 服务端 0.1.11 没有对应销毁接口，见 NOTES）。
            if (message.roomId.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                SecretActionRow(
                    label = "关闭私密聊天（销毁本机密钥）",
                    icon = Icons.Filled.Lock,
                    onClick = { confirmClose = true },
                    danger = true,
                )
            }
        }
    }

    if (confirmClose) {
        val scope = rememberCoroutineScope()
        val context = LocalContext.current
        AlertDialog(
            onDismissRequest = { if (!closing) confirmClose = false },
            title = { Text("关闭这个私密聊天？") },
            text = {
                Text(
                    "关闭后会销毁**本机**保存的房间密钥：这台设备上的历史消息将无法再解密，" +
                        "之后的私密聊天需要重新建立。对方的设备不受影响。",
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !closing,
                    onClick = {
                        scope.launch {
                            closing = true
                            val error = runCatching { SecretChatHub.closeSecretChat(message.roomId) }
                                .getOrElse { ApiException("E2EE_UNAVAILABLE", it.message ?: "关闭失败") }
                            closing = false
                            confirmClose = false
                            Toast.makeText(
                                context,
                                error?.message ?: "本机密钥已销毁，这个私密聊天已关闭",
                                Toast.LENGTH_LONG,
                            ).show()
                            onDismiss()
                        }
                    },
                ) { Text(if (closing) "正在关闭…" else "关闭并销毁") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClose = false }, enabled = !closing) { Text("取消") }
            },
        )
    }
}

@Composable
private fun SecretActionRow(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    danger: Boolean = false,
) {
    val tint = if (danger) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint)
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/**
 * 设置页 → 隐私与安全 → 端到端加密 里的**自助修复按钮**（0.1.12）。
 *
 * 0.1.11 那个弹窗只有一行灰字「本设备未启用」，用户没有任何可点的动作，
 * 于是「私密聊天未就绪」永远修不好。这个按钮一次调用做完：
 *   1. 本机没有身份密钥 → 现场生成并写进 Keystore 加密的私有存储；
 *   2. 尝试把公钥发布到服务端（`PUT /users/me/publicKey`，0.1.11 服务端 404，
 *      如实提示「服务端暂不支持，密钥只在本机」）；
 *   3. 把每个私密聊天的房间密钥领一轮（含 `POST /rooms/:id/keys/rebind` 接管席位）。
 *
 * 自包含：只用 [SecretChatHub]，宿主不用接线（所以能塞进只读的设置页）。
 */
@Composable
fun E2eeSetupButton(modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    // 不是 Compose 状态：动作完成后自己刷新一次（标题跟着变「重新领取」）。
    var hasIdentity by remember { mutableStateOf(SecretChatHub.hasLocalIdentity()) }

    Column(modifier = modifier) {
        TextButton(
            enabled = !busy && SecretChatHub.isAvailable(),
            onClick = {
                if (busy) return@TextButton
                scope.launch {
                    busy = true
                    val error = runCatching { SecretChatHub.setupEncryptionOnThisDevice() }
                        .getOrElse { ApiException("E2EE_UNAVAILABLE", it.message ?: "初始化失败") }
                    busy = false
                    hasIdentity = SecretChatHub.hasLocalIdentity()
                    result = error?.message
                        ?: (
                            "已在本机生成密钥并领取房间密钥。回到私密聊天即可收发。" +
                                (SecretChatHub.identityStatusLabel()?.let { "（$it）" } ?: "")
                            )
                }
            },
        ) {
            Text(
                when {
                    busy -> "正在初始化…"
                    hasIdentity -> "重新领取房间密钥"
                    else -> "在本设备新建密钥"
                },
            )
        }
        if (result != null) {
            Text(
                text = result.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = if (hasIdentity) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.error
                },
            )
        }
    }
}

/**
 * 私密聊天下线后，**已经存在的**私密聊天在输入栏位置显示的这一条（只读）。
 *
 * 为什么是「只读」而不是把输入栏留着：入口全隐藏之后已经没有任何地方能新建
 * 私密聊天，老会话只承担「看历史」的作用；留着输入框等于留了一条还能产出新消息
 * 的通道，和「整体下线」的意图相反。这条也不写功能名，避免变成新的功能说明。
 *
 * [SECRET_CHAT_VISIBLE] 改回 `true` 后，`ChatScreens.kt` 不再渲染它，输入栏原样回来。
 */
@Composable
fun SecretChatRetiredBar(modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Text(
            text = "只读会话 · 历史消息可以查看，暂时不能发送新消息",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        )
    }
}
