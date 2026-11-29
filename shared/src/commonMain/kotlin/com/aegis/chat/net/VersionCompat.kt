// ── SHARED (phase 3 / S3-c) ─────────────────────────────────────────────────
// Moved here from android/app/src/main/java/com/aegis/chat/net/VersionCompat.kt
// verbatim (273 lines, 1 top-level declaration: `object VersionCompat` + its
// nested `Status`/`Assessment` types and `NAMED_FEATURES`/`CLIENT_FEATURES`).
//
// 客户端/服务端版本协商：解析 `a.b.c`、比较、列出缺失的特性、给出提示文案键。
// 纯 Kotlin 字符串与整数运算，零 `android.*`、零 `BuildConfig`（版本号是**参数**，
// 不是读 `BuildConfig.VERSION_NAME`，所以不需要 `PlatformInfo.appVersion` 兜底）。
// 同包的 `VersionMismatchDialog`（同批搬进 shared）是它唯一的界面消费者。
//
// 包名不变（`com.aegis.chat.net`）→ `ApiClient`/`ChatSession`/`MainActivity`/
// `SettingsTab` 里 `VersionCompat.xxx` 的引用继续解析。
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.net

/**
 * Pure client/server version negotiation (backend `/server/info` 1.7+).
 *
 * Rules (tolerant of old servers that only send `version`):
 *  - a server that requires a newer client (`minClientVersion` > app version)
 *    shows a "请升级 App" banner;
 *  - an older server (`apiVersion` below our feature baseline, or a missing
 *    features list) shows a soft "部分功能不可用" banner instead of crashing;
 *  - unknown/newer fields and unparsable versions are ignored.
 *
 * 0.1.9 adds the piece the banners could not express: [assess] turns the raw
 * fields into one of four verdicts ([Status]) that the Android UI renders as
 * either a blocking dialog ("服务器要 0.1.7，你是 0.1") or a non-blocking one
 * ("服务器已升级 / 服务器较旧") that names the features behind the difference.
 * Everything here is pure Kotlin so it stays unit-testable without Android.
 */
object VersionCompat {

    /** First backend API version that carries the features this client uses. */
    const val REQUIRED_API_VERSION = "1.3"

    /**
     * Backend protocol version this build speaks, sent as `clientApiVersion`.
     *
     * 1.9 is what backend 0.1.9 advertises; reporting it (instead of the 1.3
     * floor) is what makes the server say "your client is too old for nothing"
     * and lets `426 CLIENT_UPGRADE_REQUIRED` only fire for genuinely old
     * builds. A client below 1.3 keeps read access and is blocked on writes.
     */
    const val CLIENT_API_VERSION = "1.9"

    /**
     * Feature ids this build can tell apart (`/server/info.features`).
     *
     * Mirrors backend 0.1.9's `SERVER_FEATURES`. A feature the server advertises
     * but this list does not contain is a *newer* server ("查看差异" lists it);
     * an id here that the server does not advertise is an entry that is simply
     * not available on that server ("被禁用的入口" derives from it).
     */
    val CLIENT_FEATURES: List<String> = listOf(
        "voice",
        "friend_ws",
        "transfer_owner",
        "room_search",
        "server_avatar",
        "upload_stream",
        "join_by_room_id",
        "read_receipts",
        "presence",
        "group_management",
        "call_signaling",
        "account_deletion",
        "https",
        "user_profile",
        "announcement_channel",
        "room_notice",
        "room_mute",
        "recall_window",
        "mentions_all",
        "room_owner_transfer",
        "server_side_keys",
        "secret_chat",
        "e2ee_device_binding",
        "encryption_immutable",
        "server_lifecycle",
        "urgent_notice",
        "lifecycle_announcement",
        "user_uid",
        "user_lookup_by_uid",
        "multi_device",
        "device_scoped_ws",
        "read_fold_max",
        "draft_sync",
        "device_migration",
        "migrate_blob",
        "migrate_resumable",
        "login_by_uid",
        "key_request_relay",
        "screen_protected",
        "screen_capture_notice",
        "http_gzip",
        "etag_304",
        "compact_room_list",
        "ws_coalesce",
        "bandwidth_stats",
        "version_fields",
        "client_version_warnings",
        "client_upgrade_426",
        // 0.1.9 低带宽模式（会话列表 compact / 分页 30 / 200ms 推送合并）
        "low_bandwidth_mode",
    )

    /**
     * The subset of [CLIENT_FEATURES] with a user-facing name, ordered by how
     * much the user misses when the server lacks it.
     *
     * Used for the "服务器较旧 → 这些入口不可用" list: an entry the user cannot
     * name ("screen_capture_notice") is noise, an entry they can ("私密聊天") is
     * the answer to "哪里不一样".
     */
    val NAMED_FEATURES: List<String> = listOf(
        "low_bandwidth_mode",
        "secret_chat",
        "announcement_channel",
        "device_migration",
        "call_signaling",
        "multi_device",
        "draft_sync",
        "user_uid",
        "login_by_uid",
        "read_receipts",
        "recall_window",
        "room_mute",
        "mentions_all",
        "room_owner_transfer",
        "transfer_owner",
        "account_deletion",
        "room_search",
        "user_profile",
        "voice",
        "server_lifecycle",
        "urgent_notice",
    )

    /** Which of the three mismatches the installed client is facing. */
    enum class Status {
        /** `minClientVersion` > installed client: must upgrade before use. */
        CLIENT_TOO_OLD,

        /** Server is newer but usable: some new features are invisible. */
        SERVER_AHEAD,

        /** Server is older: some entries of this client do not work here. */
        SERVER_BEHIND,

        /** Same (or incomparable) versions: nothing to say. */
        COMPATIBLE,
    }

    /**
     * The verdict for one (client, server) pair, with the feature diffs already
     * resolved so the UI layer never re-implements the comparison.
     */
    data class Assessment(
        val status: Status,
        /** Installed client version (`BuildConfig.VERSION_NAME`). */
        val clientVersion: String,
        /** `serverVersion` / `version` from the server; null on 1.6-era servers. */
        val serverVersion: String?,
        val minClientVersion: String?,
        val apiVersion: String?,
        val recommendedClientVersion: String? = null,
        /** Server features this build does not know yet ("查看差异"). */
        val newFeatures: List<String> = emptyList(),
        /** Entries of this client the server cannot serve ("不可用"). */
        val missingFeatures: List<String> = emptyList(),
    ) {
        /** True when the client must upgrade before talking to this server. */
        val isBlocking: Boolean get() = status == Status.CLIENT_TOO_OLD

        /** True when there is anything worth showing the user at all. */
        val isMismatch: Boolean get() = status != Status.COMPATIBLE
    }

    fun parseVersion(raw: String?): List<Int>? {
        val text = raw?.trim()?.removePrefix("v") ?: return null
        if (text.isEmpty()) return null
        val parts = text.split('.')
        if (parts.isEmpty() || parts.size > 4) return null
        val numbers = parts.map { part ->
            part.takeWhile { it.isDigit() }.toIntOrNull() ?: return null
        }
        return numbers
    }

    /** Compares dotted versions; missing segments count as 0. */
    fun compare(left: String?, right: String?): Int? {
        val a = parseVersion(left) ?: return null
        val b = parseVersion(right) ?: return null
        val size = maxOf(a.size, b.size)
        for (index in 0 until size) {
            val av = a.getOrElse(index) { 0 }
            val bv = b.getOrElse(index) { 0 }
            if (av != bv) return av.compareTo(bv)
        }
        return 0
    }

    /** True when the installed client is older than the server minimum. */
    fun clientTooOld(clientVersion: String?, minClientVersion: String?): Boolean {
        if (minClientVersion.isNullOrBlank()) return false
        val cmp = compare(clientVersion, minClientVersion) ?: return false
        return cmp < 0
    }

    /** True when the server predates the API this client needs. */
    fun serverTooOld(apiVersion: String?): Boolean {
        if (apiVersion.isNullOrBlank()) return false
        val cmp = compare(apiVersion, REQUIRED_API_VERSION) ?: return false
        return cmp < 0
    }

    /**
     * One verdict for the whole version conversation.
     *
     * Order matters: a server that *requires* a newer client is blocking even if
     * it is also older by version (an admin can raise `minClientVersion` on a
     * build that is otherwise behind). Unparsable versions never block — an old
     * server that sends `version:"dev"` must stay usable.
     */
    fun assess(
        clientVersion: String?,
        serverVersion: String?,
        minClientVersion: String? = null,
        apiVersion: String? = null,
        recommendedClientVersion: String? = null,
        features: Collection<String> = emptyList(),
    ): Assessment {
        val client = clientVersion?.trim().orEmpty()
        val advertised = features.filter { it.isNotBlank() }.toSet()
        val newFeatures = advertised.filterNot { it in CLIENT_FEATURES }
        val missing = NAMED_FEATURES.filterNot { it in advertised }
        val vsServer = compare(client, serverVersion)
        val vsApi = compare(apiVersion, REQUIRED_API_VERSION)
        val status = when {
            clientTooOld(client, minClientVersion) -> Status.CLIENT_TOO_OLD
            vsServer != null && vsServer < 0 -> Status.SERVER_AHEAD
            vsServer != null && vsServer > 0 -> Status.SERVER_BEHIND
            // No usable `serverVersion` (1.6-era server) but an apiVersion below
            // our floor: still an old server, still worth the soft dialog.
            vsServer == null && vsApi != null && vsApi < 0 -> Status.SERVER_BEHIND
            else -> Status.COMPATIBLE
        }
        return Assessment(
            status = status,
            clientVersion = client,
            serverVersion = serverVersion?.takeIf { it.isNotBlank() },
            minClientVersion = minClientVersion?.takeIf { it.isNotBlank() },
            apiVersion = apiVersion?.takeIf { it.isNotBlank() },
            recommendedClientVersion = recommendedClientVersion?.takeIf { it.isNotBlank() },
            newFeatures = newFeatures,
            missingFeatures = missing,
        )
    }

    /** Convenience overload for the two places that have a parsed [ServerInfo]. */
    fun assess(clientVersion: String?, info: ServerInfo): Assessment = assess(
        clientVersion = clientVersion,
        serverVersion = info.serverVersion ?: info.version,
        minClientVersion = info.minClientVersion,
        apiVersion = info.apiVersion,
        recommendedClientVersion = info.recommendedClientVersion,
        features = info.features,
    )

    /**
     * Dedupe key for "one dialog per mismatch": the same server showing the same
     * versions on the same client build is one prompt, not one per refresh.
     */
    fun promptKey(serverId: String?, serverVersion: String?, clientVersion: String?): String =
        listOf(serverId.orEmpty(), serverVersion.orEmpty(), clientVersion.orEmpty()).joinToString("|")

    /** A non-blocking banner text, or null when client and server are compatible. */
    fun warning(clientVersion: String?, apiVersion: String?, minClientVersion: String?): String? = when {
        clientTooOld(clientVersion, minClientVersion) ->
            "服务器要求客户端版本 ≥ $minClientVersion，当前为 $clientVersion，请升级 App"
        serverTooOld(apiVersion) ->
            "服务器版本较旧（apiVersion $apiVersion），部分新功能不可用；建议管理员升级服务器"
        else -> null
    }
}
