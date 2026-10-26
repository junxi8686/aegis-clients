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
 */
object VersionCompat {

    /** First backend API version that carries the features this client uses. */
    const val REQUIRED_API_VERSION = "1.3"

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

    /** A non-blocking banner text, or null when client and server are compatible. */
    fun warning(clientVersion: String?, apiVersion: String?, minClientVersion: String?): String? = when {
        clientTooOld(clientVersion, minClientVersion) ->
            "服务器要求客户端版本 ≥ $minClientVersion，当前为 $clientVersion，请升级 App"
        serverTooOld(apiVersion) ->
            "服务器版本较旧（apiVersion $apiVersion），部分新功能不可用；建议管理员升级服务器"
        else -> null
    }
}
