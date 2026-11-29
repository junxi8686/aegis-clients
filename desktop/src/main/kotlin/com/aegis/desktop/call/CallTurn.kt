package com.aegis.desktop.call

/**
 * STUN/TURN for 1:1 calls.
 *
 * The Android client reads its relay from `BuildConfig.TURN_*` at build time and
 * always uses Google's public STUN server; the desktop client mirrors that
 * default and reads an optional self-hosted relay from the environment, so a
 * packaged build can be pointed at the server's TURN without recompiling:
 *
 * ```
 * AEGIS_TURN_URL=turn:turn.example.com:3478
 * AEGIS_TURN_USER=…
 * AEGIS_TURN_PASSWORD=…
 * ```
 *
 * The server itself only relays SDP/ICE, so there is no per-account TURN config
 * to fetch yet; when `/server/info` grows an `iceServers` field this object is
 * the one place to change.
 */
object CallTurn {

    fun fromEnvironment(): WebRtcEngine.TurnConfig? {
        val url = System.getenv("AEGIS_TURN_URL").orEmpty().trim()
        if (url.isEmpty()) return null
        return WebRtcEngine.TurnConfig(
            url = url,
            username = System.getenv("AEGIS_TURN_USER").orEmpty(),
            password = System.getenv("AEGIS_TURN_PASSWORD").orEmpty(),
        )
    }
}
