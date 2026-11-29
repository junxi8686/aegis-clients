// ── SHARED (phase 4 / S4) ────────────────────────────────────────────────────
// Moved from android/app/src/main/java/com/aegis/chat/data/ — package unchanged.
//
// The one edit: `System.currentTimeMillis()` → `CommonTime.currentTimeMillis()`
// (`System` is JVM-only; `CommonTime` is this module's expect object for exactly
// this). Same value, same wall clock, and the injectable `clock` hook tests use
// is untouched.
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.data

import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow
import com.aegis.chat.platform.CommonTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where the long-lived chat socket currently is. */
enum class LinkPhase {
    /** Nothing to show yet (no session / first frame). */
    Unknown,

    /** Socket open and handshaken. */
    Online,

    /** Dropped, the retry loop is running. */
    Reconnecting,

    /** Waiting for a network (airplane mode, no signal). */
    WaitingForNetwork,
}

/**
 * One snapshot of the keep-alive connection, read by the thin bar at the top of
 * the app (see `ui/NotificationGuide.kt#ConnectionStatusBar`) and by
 * [com.aegis.chat.service.ConnectionService]'s watchdog.
 *
 * [sinceMillis] is the wall clock of the last phase change; the bar renders
 * "已断开 12 秒" from it, so the label cannot drift from what the user sees.
 */
data class LinkStatus(
    val phase: LinkPhase = LinkPhase.Unknown,
    val sinceMillis: Long = 0L,
    val attempt: Int = 0,
    val everConnected: Boolean = false,
) {
    /** Only an actual problem deserves a bar; a fresh app start stays clean. */
    val showBanner: Boolean
        get() = phase == LinkPhase.Reconnecting || phase == LinkPhase.WaitingForNetwork

    /** Short label for the bar; empty when there is nothing to say. */
    fun label(nowMillis: Long, strings: Strings = stringsNow()): String = when (phase) {
        LinkPhase.Unknown, LinkPhase.Online -> ""
        LinkPhase.WaitingForNetwork -> strings.bgDisconnectedReconnect
        LinkPhase.Reconnecting -> {
            val seconds = ((nowMillis - sinceMillis).coerceAtLeast(0L)) / 1_000L
            if (seconds < 2L) {
                strings.bgReconnectingEllipsis
            } else {
                strings.bgReconnectingSeconds(seconds.toInt())
            }
        }
    }
}

/**
 * Process-wide, observable link state. Deliberately a plain object: the socket
 * lives in the UI layer, the watchdog lives in the service, and both need the
 * same snapshot without an Android binder round trip.
 */
object LinkStatusStore {

    private val _state = MutableStateFlow(LinkStatus())
    val state: StateFlow<LinkStatus> = _state.asStateFlow()

    /** Clock indirection so tests can pin time if they ever need to. */
    private var clock: () -> Long = { CommonTime.currentTimeMillis() }

    fun setClockForTest(clock: () -> Long) {
        this.clock = clock
    }

    fun snapshot(): LinkStatus = _state.value

    /** Socket opened: clear the bar, remember that this session did connect. */
    fun onConnected() {
        _state.value = LinkStatus(
            phase = LinkPhase.Online,
            sinceMillis = clock(),
            attempt = 0,
            everConnected = true,
        )
    }

    /** Socket dropped; [hasNetwork] false means we are waiting for a bearer. */
    fun onDropped(hasNetwork: Boolean, attempt: Int = 0) {
        val previous = _state.value
        val phase = if (hasNetwork) LinkPhase.Reconnecting else LinkPhase.WaitingForNetwork
        _state.value = LinkStatus(
            phase = phase,
            sinceMillis = clock(),
            attempt = attempt,
            everConnected = previous.everConnected,
        )
    }

    /** The retry loop advanced without a phase change (attempt ticker). */
    fun onAttempt(attempt: Int) {
        val previous = _state.value
        if (previous.phase != LinkPhase.Reconnecting && previous.phase != LinkPhase.WaitingForNetwork) {
            return
        }
        _state.value = previous.copy(attempt = attempt)
    }

    /** Network came back while we were waiting: now we are reconnecting. */
    fun onNetworkAvailable() {
        val previous = _state.value
        if (previous.phase != LinkPhase.WaitingForNetwork) return
        _state.value = previous.copy(phase = LinkPhase.Reconnecting, sinceMillis = clock())
    }

    /** Logout / session switch: forget the state so the next login starts clean. */
    fun reset() {
        _state.value = LinkStatus()
    }
}
