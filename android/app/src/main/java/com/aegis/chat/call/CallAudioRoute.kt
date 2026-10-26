package com.aegis.chat.call

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build

/**
 * Owns the device audio route for the duration of a call:
 * `MODE_IN_COMMUNICATION`, speaker on/off, and an audio-focus request so music
 * ducks while talking. The previous mode/speaker state is restored on [stop].
 */
class CallAudioRoute(context: Context) {

    private val audioManager: AudioManager? =
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private var savedMode: Int = AudioManager.MODE_NORMAL
    private var savedSpeaker: Boolean = false
    private var started = false
    private var focusRequest: AudioFocusRequest? = null

    private val focusListener = AudioManager.OnAudioFocusChangeListener { }

    fun start(speakerOn: Boolean) {
        val manager = audioManager ?: return
        if (!started) {
            savedMode = manager.mode
            savedSpeaker = manager.isSpeakerphoneOn
            started = true
        }
        @Suppress("DEPRECATION")
        manager.mode = AudioManager.MODE_IN_COMMUNICATION
        @Suppress("DEPRECATION")
        manager.isSpeakerphoneOn = speakerOn
        requestFocus(manager)
    }

    fun setSpeaker(speakerOn: Boolean) {
        @Suppress("DEPRECATION")
        audioManager?.isSpeakerphoneOn = speakerOn
    }

    fun stop() {
        val manager = audioManager
        if (!started || manager == null) {
            started = false
            return
        }
        started = false
        @Suppress("DEPRECATION")
        manager.isSpeakerphoneOn = savedSpeaker
        @Suppress("DEPRECATION")
        manager.mode = savedMode
        abandonFocus(manager)
    }

    private fun requestFocus(manager: AudioManager) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    )
                    .setAcceptsDelayedFocusGain(false)
                    .setOnAudioFocusChangeListener(focusListener)
                    .build()
                focusRequest = request
                manager.requestAudioFocus(request)
            } else {
                @Suppress("DEPRECATION")
                manager.requestAudioFocus(
                    focusListener,
                    AudioManager.STREAM_VOICE_CALL,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
                )
            }
        } catch (_: SecurityException) {
            // Audio focus is best-effort; the call still works without it.
        }
    }

    private fun abandonFocus(manager: AudioManager) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { manager.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                manager.abandonAudioFocus(focusListener)
            }
        } catch (_: SecurityException) {
            // Ignore: the process may be shutting down.
        }
        focusRequest = null
    }
}
