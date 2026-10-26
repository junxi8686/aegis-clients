package com.aegis.chat.data

import androidx.compose.ui.graphics.Color

// ---------------------------------------------------------------------------
// Sample data for the JVM screenshot tests only (ScreenshotTest.kt). The real
// app never seeds any of this: MainActivity starts from ServerStore, which is
// empty on a fresh install and filled by real server registration/login.
// ---------------------------------------------------------------------------

data class Account(
    val id: String,
    val nickname: String,
    val lastUsed: String,
    val unread: Int = 0,
    /** False after an explicit logout: the next tap must ask for the password. */
    val loggedIn: Boolean = true,
)

/** Another account signed in on this device, shown as a floating panel on home. */
data class OtherAccount(
    val serverId: String,
    val accountId: String,
    val serverName: String,
    val nickname: String,
    val unread: Int,
    val color: Color,
    val initial: String,
)

data class AdminMember(
    val id: String,
    val name: String,
    val role: String,
    val color: Color,
    val initial: String,
)

data class ServerEntry(
    val id: String,
    val name: String,
    val address: String,
    val online: Boolean,
    val unread: Int,
    val avatarColor: Color,
    val initial: String,
    val accounts: List<Account>,
    val activeAccountId: String,
    val owner: Boolean,
)

/** One row in the combined home list: channels and direct messages together. */
data class HomeRow(
    val id: String,
    val channel: Boolean,
    val title: String,
    val preview: String,
    val time: String,
    val unread: Int,
    val color: Color,
    val initial: String,
    val announcement: Boolean = false,
    /** Real server room kind: `channel`, `group` or `dm`. Empty for legacy rows. */
    val kind: String = "",
    /** True when this conversation is muted on this device (persisted locally). */
    val muted: Boolean = false,
    /** True when the other side (DM) is currently online (backend presence). */
    val online: Boolean = false,
    /** Epoch millis of the last real message, for "newest first" ordering. */
    val lastMessageAtMillis: Long = 0,
)

data class Friend(
    val id: String,
    val name: String,
    val status: String,
    val color: Color,
    val initial: String,
    val remark: String = "",
    val muted: Boolean = false,
    val blocked: Boolean = false,
    val privateChat: Boolean = false,
    val autoDelete: String = "关闭",
    /** Server `createdAt` of the friendship (0 when unknown); newest friends first. */
    val friendSinceMillis: Long = 0L,
    /** Soft-deleted account (1.6.0): grey row, no chat/call/block actions. */
    val deleted: Boolean = false,
)

/**
 * One chat message.
 *
 * The Telegram-style extras all have defaults so the existing call sites keep
 * working. They are plain copies of the quoted message (instead of a nested
 * object) so that a reply quote still renders after the original is removed.
 */
data class Message(
    val id: String,
    val sender: String? = null,
    val text: String,
    val time: String,
    val mine: Boolean = false,
    val system: Boolean = false,
    val senderColor: Color? = null,
    /** Server id of the sender (null for local-only rows). */
    val senderId: String? = null,
    /** Room this message belongs to (empty for local-only rows). */
    val roomId: String = "",
    // Reply quote: id + sender + text snapshot of the referenced message.
    val replyToId: String? = null,
    val replyToSender: String? = null,
    val replyToText: String? = null,
    // "转发自 X" marker.
    val forwardedFrom: String? = null,
    val pinned: Boolean = false,
    val edited: Boolean = false,
    /** "仅为我删除": kept in state, hidden from the list (local-only delete). */
    val deletedForMe: Boolean = false,
    /** Per-room ordering key returned by the backend (0 for local-only rows). */
    val seq: Long = 0,
    /** Delivery state for messages sent from this device. */
    val status: MessageStatus = MessageStatus.Sent,
    /** Idempotency key reused verbatim when retrying a failed send. */
    val clientMsgId: String? = null,
    /** Backend reason shown under a [MessageStatus.Failed] bubble. */
    val failureReason: String? = null,
    /** `image` for attachment messages, null for plain text. */
    val kind: String? = null,
    /** Server `/uploads` id; null for plain text rows. */
    val attachmentId: String? = null,
    /**
     * Local bytes of an image that is still uploading/sending, so the bubble
     * can show the picture immediately (never sent to the server as such).
     */
    val localImageBytes: ByteArray? = null,
    /** True when this row was decrypted from an E2EE payload (shows a lock). */
    val encrypted: Boolean = false,
    /** True for messages that predate E2EE (no `enc` metadata -> "未加密（旧消息）"). */
    val notEncrypted: Boolean = false,
    /** True when the payload could not be authenticated/decrypted. */
    val decryptFailed: Boolean = false,
    /** True while the epoch key for this message is still being fetched. */
    val decryptionPending: Boolean = false,
    /** Original file name for `kind=file` or an encrypted image caption bubble. */
    val fileName: String? = null,
    val fileMime: String? = null,
    /** Plaintext size in bytes (0 when unknown, e.g. legacy plaintext attachments). */
    val fileSize: Long = 0L,
    /** Local bytes of a file that is still uploading (never sent as such). */
    val localFileBytes: ByteArray? = null,
    /** Epoch metadata of the encrypted attachment blob; null = legacy plaintext. */
    val attachmentEnc: com.aegis.chat.net.AttachmentEnc? = null,
    /** True when the attachment blob could not be decrypted (wrong/missing epoch key). */
    val attachmentFailed: Boolean = false,
    /** True while the encrypted attachment is still uploading. */
    val attachmentUploading: Boolean = false,
    /** Voice-message length in ms (0 for text/image/file rows). */
    val durationMs: Long = 0L,
    /**
     * True when another room member's read cursor already covers this message
     * (backend READ receipts). Own messages show ✓ for submitted, ✓✓ for read.
     */
    val readByOthers: Boolean = false,
    /** True when another member who sent this row is currently online (presence). */
    val senderOnline: Boolean = false,
    /** Server timestamp in epoch millis (0 for local-only rows), for list ordering. */
    val createdAtMillis: Long = 0,
) {
    val hasReply: Boolean get() = replyToId != null

    /** True when the bubble should render an image instead of text. */
    val isImage: Boolean get() = kind == "image" && (attachmentId != null || localImageBytes != null)

    /** True when the bubble should render a file row instead of text. */
    val isFile: Boolean get() = kind == "file" && (attachmentId != null || localFileBytes != null)

    /** True when the bubble should render a voice row (play button + duration). */
    val isVoice: Boolean get() = kind == "voice" && (attachmentId != null || localFileBytes != null)

    /** "0:07" style voice length for the bubble; falls back to the meta duration. */
    val voiceDurationMs: Long get() = if (durationMs > 0) durationMs else (attachmentEnc?.durationMs ?: 0L)

    /** One-line summary used by the pinned banner and reply quote. */
    val summary: String
        get() = when {
            isVoice -> "[语音] ${formatVoiceDuration(voiceDurationMs)}"
            isImage -> if (text.isBlank()) "[图片]" else "[图片] ${text.replace('\n', ' ')}"
            isFile -> "[文件] ${fileName ?: text.ifBlank { "附件" }}"
            else -> text.replace('\n', ' ')
        }.let { if (it.length > 42) it.take(42) + "…" else it }

    /** "1.2 MB" style size label for file bubbles. */
    val fileSizeLabel: String get() = formatFileSize(fileSize)

    /** Display name of the sender: "我" for my own messages. */
    val displaySender: String get() = sender ?: "我"
}

/** Human-readable byte size (e.g. `1.2 MB`); shared by file bubbles/preview. */
fun formatFileSize(bytes: Long): String = when {
    bytes <= 0L -> ""
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> String.format("%.1f KB", bytes / 1024.0)
    bytes < 1024L * 1024L * 1024L -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    else -> String.format("%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
}

/** "0:07" / "1:23" voice-message length label. */
fun formatVoiceDuration(durationMs: Long): String {
    val totalSeconds = ((durationMs + 500) / 1000).coerceAtLeast(0)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}

data class DeviceItem(
    val id: String,
    val name: String,
    val detail: String,
    val role: String,
    val phone: Boolean,
    val revoked: Boolean = false,
    /** True for the device whose token this app is currently using. */
    val current: Boolean = false,
)

/** A profile post ("动态") shown on the me tab or a friend's profile. */
data class Post(
    val id: String,
    val text: String,
    val time: String,
    val imageColor: Color? = null,
    val archived: Boolean = false,
    /** Server author of the post (`/posts.authorId`). */
    val authorId: String = "",
    val authorName: String = "",
    /** `/uploads` id of the attached picture, null for text-only posts. */
    val attachmentId: String? = null,
) {
    /** True when the current account wrote this post (archive/delete allowed). */
    fun isMine(myId: String, myNickname: String): Boolean =
        (authorId.isNotBlank() && authorId == myId) ||
            (authorId.isBlank() && authorName.isNotBlank() && authorName == myNickname)
}

/** Read-only server health numbers for the owner dashboard. */
data class ServerStats(
    val cpuPercent: Int,
    val memoryPercent: Int,
    val uptime: String,
    val dau: Int,
    val mau: Int,
    val totalUsers: Int,
    val newUsersToday: Int,
    val storageUsedGb: Double,
    val storageTotalGb: Double,
    val messageCount: String,
    val channels: Int,
    val groups: Int,
    val dms: Int,
)

/** An entry in the server owner's management panel. */
data class AdminRoom(
    val id: String,
    val kind: String,
    val name: String,
    val detail: String,
    val members: Int,
    val created: String,
)

object DemoData {
    const val serverName = "小明的服务器"
    const val serverAddress = "chat.example.com:443"
    const val retentionDays = 30
    const val meName = "阿澈"
    const val meId = "u_8f3a…c21"
    const val inviteCode = "X7K-2Q9"
    const val pairCode = "482 915"
    const val memberCount = 5
    const val onlineCount = 3
    const val typingName = "阿澈"

    const val inviteLink =
        "chatui://join?server=chat.example.com%3A443" +
            "&name=%E5%B0%8F%E6%98%8E%E7%9A%84%E6%9C%8D%E5%8A%A1%E5%99%A8" +
            "&fp=A39F2C471E8B55D06A3F9C12E8745B01CC7D315A9E0B864FD219C760EE832A5D"

    const val personalQrLink =
        "chatui://user?server=chat.example.com%3A443" +
            "&name=%E9%98%BF%E6%BE%88&id=u_8f3a"

    val adminMembers = listOf(
        AdminMember("m1", "阿澈", "服主 · 管理员", Color(0xFF006A67), "阿"),
        AdminMember("m2", "小林", "管理员", Color(0xFF7D5260), "林"),
        AdminMember("m3", "路人甲", "成员", Color(0xFF4B607C), "路"),
        AdminMember("m4", "白露", "成员", Color(0xFF4B607C), "白"),
        AdminMember("m5", "韩梅", "成员", Color(0xFF006A67), "韩"),
        AdminMember("m6", "张伟", "成员", Color(0xFF7D5260), "张"),
    )

    const val fingerprint =
        "A3:9F:2C:47:1E:8B:55:D0:6A:3F:9C:12:E8:74:5B:01:" +
            "CC:7D:31:5A:9E:0B:86:4F:D2:19:C7:60:EE:83:2A:5D"

    val servers = listOf(        ServerEntry(
            id = "s1",
            name = serverName,
            address = serverAddress,
            online = true,
            unread = 7,
            avatarColor = Color(0xFF006A67),
            initial = "小",
            accounts = listOf(
                Account("a1", "阿澈", "当前"),
                Account("a2", "阿澈的小号", "3 天前"),
            ),
            activeAccountId = "a1",
            owner = true,
        ),
        ServerEntry(
            id = "s2",
            name = "摸鱼基地",
            address = "192.168.1.20:8443",
            online = false,
            unread = 0,
            avatarColor = Color(0xFF4B607C),
            initial = "摸",
            accounts = listOf(Account("a3", "摸鱼王", "昨天", unread = 1)),
            activeAccountId = "a3",
            owner = false,
        ),
        ServerEntry(
            id = "s3",
            name = "开黑小队",
            address = "game.example.net:8443",
            online = true,
            unread = 12,
            avatarColor = Color(0xFF7D5260),
            initial = "开",
            accounts = listOf(
                Account("a4", "开黑侠", "当前"),
                Account("a5", "打野位", "上周", unread = 3),
            ),
            activeAccountId = "a4",
            owner = false,
        ),
    )

    val homeRows = listOf(
        HomeRow("c1", true, "综合", "阿澈：默认 30 天，服主能改", "21:32", 3, Color(0xFF006A67), "综"),
        HomeRow("d1", false, "阿澈", "那服务器保留多久？", "21:31", 2, Color(0xFF006A67), "阿"),
        HomeRow("c3", true, "开黑组队", "小林：三缺一，来不来", "21:28", 12, Color(0xFF7D5260), "开"),
        HomeRow("d2", false, "小林", "明天开黑？", "20:40", 0, Color(0xFF7D5260), "林"),
        HomeRow("c4", true, "技术交流", "阿澈：MLS 组又涨 epoch 了", "20:15", 0, Color(0xFF4B607C), "技"),
        HomeRow("c5", true, "闲聊灌水", "路人甲：哈哈哈哈", "19:02", 0, Color(0xFF7D5260), "闲"),
        HomeRow("d3", false, "路人甲", "好的，收到", "18:12", 0, Color(0xFF4B607C), "路"),
        HomeRow("c2", true, "公告", "服主：本周六维护 10 分钟", "昨天", 0, Color(0xFF006A67), "公", announcement = true),
    )

    /** Enough friends to show off A–Z section headers in the contacts tab. */
    val friends = listOf(
        Friend("f01", "阿澈", "最近上线于 昨天 16:29", Color(0xFF006A67), "阿"),
        Friend("f02", "白露", "在线", Color(0xFF4B607C), "白"),
        Friend("f03", "陈晨", "离线", Color(0xFF7D5260), "陈"),
        Friend("f04", "韩梅", "在线", Color(0xFF006A67), "韩"),
        Friend("f05", "李雷", "离线", Color(0xFF4B607C), "李"),
        Friend("f06", "林小满", "在线", Color(0xFF7D5260), "林"),
        Friend("f07", "路人甲", "离线", Color(0xFF4B607C), "路"),
        Friend("f08", "王芳", "14:20 在线", Color(0xFF006A67), "王"),
        Friend("f09", "小林", "在线", Color(0xFF7D5260), "小"),
        Friend("f10", "张伟", "离线", Color(0xFF4B607C), "张"),
        Friend("f11", "周舟", "在线", Color(0xFF006A67), "周"),
        Friend("f12", "赵敏", "离线", Color(0xFF7D5260), "赵"),
    )

    /** Mock posts per friend, shown on the friend profile's 动态 tab. */
    val friendPosts: Map<String, List<Post>> = mapOf(
        "f01" to listOf(
            Post("fp101", "今天服务器又稳了一天 🎉", "昨天 18:20", imageColor = Color(0xFF9CF1EA)),
            Post("fp102", "把频道目录重新整理了一遍", "10-20"),
        ),
        "f02" to listOf(
            Post("fp201", "周末去山里拍的照片", "前天", imageColor = Color(0xFFB8F397)),
        ),
        "f09" to listOf(
            Post("fp901", "三缺一，有没有开黑的", "21:20"),
        ),
        "f07" to listOf(
            Post("fp701", "今天学了个新菜", "昨天", imageColor = Color(0xFFFFDCBE)),
        ),
    )

    val serverStats = ServerStats(
        cpuPercent = 23,
        memoryPercent = 41,
        uptime = "12 天 6 小时 18 分",
        dau = 87,
        mau = 1240,
        totalUsers = 1584,
        newUsersToday = 6,
        storageUsedGb = 3.4,
        storageTotalGb = 40.0,
        messageCount = "1,284,690",
        channels = 4,
        groups = 3,
        dms = 3,
    )

    val adminRooms = listOf(
        AdminRoom("r1", "channel", "综合", "公开频道", 124, "2026-06-01"),
        AdminRoom("r2", "channel", "公告", "公开频道", 124, "2026-06-01"),
        AdminRoom("r3", "channel", "技术交流", "公开频道", 87, "2026-06-12"),
        AdminRoom("r4", "channel", "闲聊灌水", "公开频道", 103, "2026-07-02"),
        AdminRoom("g1", "group", "开黑群", "私密群 · 管理员 阿澈", 8, "2026-08-15"),
        AdminRoom("g2", "group", "摸鱼群", "私密群 · 管理员 小林", 12, "2026-08-20"),
        AdminRoom("g3", "group", "项目组", "私密群 · 管理员 阿澈", 5, "2026-09-01"),
        AdminRoom("p1", "dm", "阿澈 ↔ 小林", "私聊", 2, "2026-09-10"),
        AdminRoom("p2", "dm", "阿澈 ↔ 路人甲", "私聊", 2, "2026-09-12"),
        AdminRoom("p3", "dm", "小林 ↔ 路人甲", "私聊", 2, "2026-09-15"),
    )

    val messages = listOf(
        Message("m0", text = "你加入之前的消息无法查看", time = "", system = true),
        Message("m2", "阿澈", "新来的？先看置顶规则 👋", "21:26", senderColor = Color(0xFF006A67)),
        Message("m3", "阿澈", "这服是我自己搭的，放心聊", "21:27", senderColor = Color(0xFF006A67)),
        Message("m4", text = "爽，那服务器保留多久？", time = "21:29", mine = true),
        Message("m5", "阿澈", "默认 30 天，服主能改", "21:30", senderColor = Color(0xFF006A67), pinned = true),
        Message("m6", text = "理解，那我重要内容自己存一份", time = "21:31", mine = true, edited = true),
        Message("m7", text = "对了，电脑端怎么登录？", time = "21:31", mine = true),
        Message(
            "m8",
            "阿澈",
            "手机扫电脑上的二维码，确认一下就行",
            "21:32",
            senderColor = Color(0xFF006A67),
            replyToId = "m7",
            replyToSender = "我",
            replyToText = "对了，电脑端怎么登录？",
        ),
        Message("m9", "小林", "我也刚扫码登录了，挺顺的", "21:33", senderColor = Color(0xFF7D5260)),
        Message(
            "m10",
            "阿澈",
            "这个备份脚本挺好用，回头整理一份",
            "21:34",
            senderColor = Color(0xFF006A67),
            forwardedFrom = "小林",
        ),
    )

    val devices = listOf(
        DeviceItem("v1", "本机 · Pixel 8", "Android 16 · 当前设备", "主设备", phone = true),
        DeviceItem("v2", "小明-PC", "Windows 11 · 21:20 在线", "已授权", phone = false),
        DeviceItem("v3", "旧手机 · 红米 Note", "2026-09-12 已撤销", "已撤销", phone = true, revoked = true),
    )

    val recoveryWords = listOf(
        "dragon", "silver", "forest", "puzzle",
        "harbor", "lantern", "meadow", "thunder",
        "crystal", "velvet", "shadow", "orange",
        "planet", "garden", "engine", "wonder",
        "copper", "island", "rocket", "gather",
        "honey", "marble", "summer", "tunnel",
    )
}
