package com.aegis.chat.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Is any Aegis screen actually visible right now?
 *
 * The chat screen already suppresses notifications for the room the user is
 * looking at, but the background poller ([BackgroundPoller]) runs in the service
 * and has no session state. Without this flag a 60-second poll could notify the
 * user about a message that is already rendered on screen.
 */
object AppVisibility {

    private val _foreground = MutableStateFlow(false)
    val foreground: StateFlow<Boolean> = _foreground.asStateFlow()

    val isForeground: Boolean get() = _foreground.value

    fun onResume() {
        _foreground.value = true
    }

    fun onStop() {
        _foreground.value = false
    }
}
