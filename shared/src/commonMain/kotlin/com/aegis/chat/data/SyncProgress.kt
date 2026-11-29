package com.aegis.chat.data

import com.aegis.chat.i18n.Strings
import com.aegis.chat.i18n.stringsNow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * "正在同步 N 条消息" — how much of the backlog is still being recovered right now.
 *
 * Written by [MessageCatchUp] (the paging engine) and by [BackgroundPoller] (the
 * 15-minute / 60-second count pass), read by the thin bar at the top of the app
 * (`ui/NotificationGuide.kt#ConnectionStatusBar`). A process-wide object because
 * the sync happens in the service / worker while the label is drawn by the UI.
 *
 * `0` means "nothing in flight", which is the normal state — the bar is then
 * completely invisible.
 */
object SyncProgress {

    private val _pending = MutableStateFlow(0)
    val pending: StateFlow<Int> = _pending.asStateFlow()

    val current: Int get() = _pending.value

    val isSyncing: Boolean get() = _pending.value > 0

    /** Publishes the upper bound of still-unknown messages for the room in flight. */
    fun begin(pendingMessages: Int) {
        _pending.value = pendingMessages.coerceAtLeast(0)
    }

    fun clear() {
        _pending.value = 0
    }

    /** Label for the bar; empty when idle so callers can skip the row entirely. */
    fun describe(strings: Strings = stringsNow()): String {
        val pending = _pending.value
        return when {
            pending <= 0 -> ""
            pending >= SeqGap.PAGE_LIMIT -> strings.bgSyncingAtLeast(SeqGap.PAGE_LIMIT)
            else -> strings.bgSyncingCount(pending)
        }
    }
}
