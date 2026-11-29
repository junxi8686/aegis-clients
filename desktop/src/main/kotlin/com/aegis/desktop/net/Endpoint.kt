package com.aegis.desktop.net

/**
 * A self-hosted server address, normalised from whatever the user typed.
 *
 * The M1 backend speaks plain HTTP on a host/port pair, so the client accepts
 * `host`, `host:port`, `http://host` or `https://host:port` and always ends up
 * with an explicit scheme and port. A missing scheme means `http`; a missing
 * port means 8080 for http and 443 for https.
 */
data class Endpoint(
    val scheme: String,
    val host: String,
    val port: Int,
) {
    /** IPv6 literals need brackets when put back into a URL. */
    private val hostPart: String get() = if (host.contains(':')) "[$host]" else host

    /** Base URL with no trailing slash, e.g. `http://192.168.1.5:8080`. */
    val baseUrl: String get() = "$scheme://$hostPart:$port"

    /** WebSocket URL for the same server, e.g. `ws://192.168.1.5:8080/ws`. */
    val wsUrl: String get() = "${if (scheme == "https") "wss" else "ws"}://$hostPart:$port/ws"
}

object EndpointParser {
    const val DEFAULT_HTTP_PORT = 8080
    const val DEFAULT_HTTPS_PORT = 443

    /**
     * Parses user input into an [Endpoint], or returns null when the text is
     * not a usable server address. Paths, queries and fragments are dropped so
     * that a pasted invite URL still resolves to the server root.
     */
    fun parse(raw: String): Endpoint? {
        var input = raw.trim()
        if (input.isEmpty()) return null

        var scheme = "http"
        val schemeMatch = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*)://").find(input)
        if (schemeMatch != null) {
            scheme = schemeMatch.groupValues[1].lowercase()
            input = input.substring(schemeMatch.range.last + 1)
        }
        val normalizedScheme = when (scheme) {
            "http", "ws" -> "http"
            "https", "wss" -> "https"
            else -> return null
        }
        input = input.substringBefore('/').substringBefore('?').substringBefore('#')
        // Drop an optional userinfo prefix (user:pass@host) — unsupported, but
        // pasting one should not corrupt the host.
        input = input.substringAfterLast('@')
        if (input.isEmpty()) return null

        val host: String
        var portPart: String? = null
        if (input.startsWith("[")) {
            // Bracketed IPv6 literal, e.g. [::1]:8080
            val close = input.indexOf(']')
            if (close < 0) return null
            host = input.substring(1, close)
            val rest = input.substring(close + 1)
            when {
                rest.isEmpty() -> Unit
                rest.startsWith(":") -> portPart = rest.substring(1)
                else -> return null
            }
        } else {
            val colon = input.lastIndexOf(':')
            if (colon >= 0) {
                host = input.substring(0, colon)
                portPart = input.substring(colon + 1)
            } else {
                host = input
            }
        }

        if (host.isBlank() || host.any { it.isWhitespace() }) return null
        val isIpv6 = host.contains(':')
        if (!isIpv6 && !host.matches(Regex("^[A-Za-z0-9._-]+$"))) return null
        if (!portPart.isNullOrEmpty() && portPart.any { !it.isDigit() }) return null

        val defaultPort = if (normalizedScheme == "https") DEFAULT_HTTPS_PORT else DEFAULT_HTTP_PORT
        val port = if (portPart.isNullOrEmpty()) defaultPort else portPart.toIntOrNull() ?: return null
        if (port !in 1..65535) return null

        return Endpoint(normalizedScheme, host, port)
    }

    /** Convenience for the store: normalised base URL, or null when invalid. */
    fun normalize(raw: String): String? = parse(raw)?.baseUrl
}
