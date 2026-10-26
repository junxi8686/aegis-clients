package com.aegis.chat.net

import java.net.URI
import java.net.URLDecoder

/**
 * What a scanned QR code means for the app.
 *
 * The scanner decodes arbitrary text, so the payload is classified before any
 * navigation happens: a server link opens the add-server flow, a `chatui://user`
 * link starts a direct message, and anything else is shown back to the user
 * instead of being silently treated as a server address.
 */
sealed class ScanPayload {
    /** A plain `http(s)://host:port` link (or a server invite link). */
    data class ServerLink(val baseUrl: String, val raw: String) : ScanPayload()

    /** A `chatui://user?...` contact code. */
    data class AccountLink(
        val nickname: String,
        val userId: String?,
        val serverBaseUrl: String?,
        val raw: String,
    ) : ScanPayload()

    /**
     * A group/channel invite: either the server's `http(s)://host/api/v1/join/<code>`
     * link or `chatui://group?server=...&code=...`. [serverBaseUrl] is null when
     * the code belongs to the server currently logged in.
     */
    data class GroupInvite(
        val code: String,
        val serverBaseUrl: String?,
        val raw: String,
    ) : ScanPayload()

    /** A readable QR code that is not one of ours. */
    data class PlainText(val text: String) : ScanPayload()

    /** Something we cannot use at all (empty payload, broken link). */
    data class Unsupported(val reason: String) : ScanPayload()
}

object ScanPayloadParser {

    /** Classifies [raw] (the decoded QR text). Never throws. */
    fun parse(raw: String): ScanPayload {
        val text = raw.trim()
        if (text.isEmpty()) return ScanPayload.Unsupported("二维码内容为空")

        val lower = text.lowercase()
        return when {
            lower.startsWith("chatui://") -> parseChatUiLink(text)
            lower.startsWith("http://") || lower.startsWith("https://") -> parseHttpLink(text)
            else -> ScanPayload.PlainText(text)
        }
    }

    private fun parseHttpLink(text: String): ScanPayload {
        // The backend shares group invites as `<origin>/api/v1/join/<code>`.
        val uri = try {
            URI(text)
        } catch (_: Exception) {
            null
        }
        if (uri != null) {
            val code = groupInviteCode(uri.path)
            if (code != null) {
                val authority = uri.rawAuthority
                val base = if (authority.isNullOrBlank()) {
                    null
                } else {
                    EndpointParser.normalize("${uri.scheme}://$authority")
                }
                return ScanPayload.GroupInvite(code, base, text)
            }
        }
        val normalized = EndpointParser.normalize(text)
            ?: return ScanPayload.Unsupported("这个网址格式不对：$text")
        return ScanPayload.ServerLink(normalized, text)
    }

    /** Extracts `<code>` from a `/join/<code>` path; null for other URLs. */
    private fun groupInviteCode(path: String?): String? {
        if (path.isNullOrBlank()) return null
        val segments = path.trim('/').split('/').filter { it.isNotEmpty() }
        val joinIndex = segments.indexOfLast {
            it.equals("join", ignoreCase = true) || it.equals("join-request", ignoreCase = true)
        }
        if (joinIndex < 0) return null
        return segments.getOrNull(joinIndex + 1)?.takeIf { it.isNotBlank() }
    }

    private fun parseChatUiLink(text: String): ScanPayload {
        val uri = try {
            URI(text)
        } catch (_: Exception) {
            return ScanPayload.Unsupported("链接格式不对：$text")
        }
        val params = parseQuery(uri.rawQuery)
        return when (uri.host?.lowercase()) {
            "join" -> {
                val server = params["server"]?.takeIf { it.isNotBlank() }
                    ?: return ScanPayload.Unsupported("服务器邀请码里没有服务器地址")
                val normalized = EndpointParser.normalize(server)
                    ?: return ScanPayload.Unsupported("邀请码里的服务器地址无法识别：$server")
                ScanPayload.ServerLink(normalized, text)
            }

            "group" -> {
                val code = params["code"]?.takeIf { it.isNotBlank() }
                    ?: return ScanPayload.Unsupported("群邀请链接里没有邀请码")
                val server = params["server"]?.takeIf { it.isNotBlank() }?.let(EndpointParser::normalize)
                ScanPayload.GroupInvite(code, server, text)
            }

            "user" -> {
                val nickname = params["name"]?.takeIf { it.isNotBlank() }
                    ?: return ScanPayload.Unsupported("好友二维码里没有昵称")
                val server = params["server"]?.takeIf { it.isNotBlank() }?.let(EndpointParser::normalize)
                ScanPayload.AccountLink(
                    nickname = nickname,
                    userId = params["id"]?.takeIf { it.isNotBlank() },
                    serverBaseUrl = server,
                    raw = text,
                )
            }

            else -> ScanPayload.Unsupported("不认识的二维码链接：$text")
        }
    }

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val result = linkedMapOf<String, String>()
        rawQuery.split('&').forEach { pair ->
            if (pair.isEmpty()) return@forEach
            val key = pair.substringBefore('=')
            val value = if (pair.contains('=')) pair.substringAfter('=') else ""
            result[decode(key)] = decode(value)
        }
        return result
    }

    private fun decode(value: String): String = try {
        URLDecoder.decode(value, "UTF-8")
    } catch (_: Exception) {
        value
    }
}
