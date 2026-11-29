// ── SHARED (phase 3 / S3-b) ─────────────────────────────────────────────────
// Moved here from android/app/src/main/java/com/aegis/chat/ui/SearchJump.kt
// verbatim (35 lines, 1 top-level declaration: `object MessageJump` plus its
// nested `Pending` data class). Pure Compose runtime — three `mutableStateOf`
// reads/writes around a two-field holder, no platform type at all.
//
// Package unchanged (`com.aegis.chat.ui`) → `MainActivity`（4 处）、
// `ChatScreens`（3 处：peek / clear）和 `SearchScreen`（2 处：搜索结果点击）keep
// their existing imports (same-package references still resolve).
// ─────────────────────────────────────────────────────────────────────────────

package com.aegis.chat.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * One-shot hand-off from the global search screen to the chat screen.
 *
 * The search result knows *which* message it came from, but the chat is opened
 * by the host through the normal room navigation path, so the message id has to
 * survive until `ChatScreen` composes (and, if the row is outside the loaded
 * history page, until the page arrives). This holder is that channel: the search
 * screen [request]s, `ChatScreen` [peek]s on every list change and [clear]s once
 * it could scroll.
 */
object MessageJump {

    data class Pending(val roomId: String, val messageId: String)

    var pending: Pending? by mutableStateOf(null)
        private set

    /** Remembers the message to reveal once [roomId] is on screen. */
    fun request(roomId: String, messageId: String) {
        pending = Pending(roomId, messageId)
    }

    /** The pending jump when it belongs to [roomId]; does not consume it. */
    fun peek(roomId: String): Pending? = pending?.takeIf { it.roomId == roomId }

    fun clear() {
        pending = null
    }
}
