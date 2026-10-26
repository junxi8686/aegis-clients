package com.aegis.chat.data

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import java.io.File

/**
 * Tiny AAC voice recorder used by the chat composer.
 *
 * Records MPEG-4/AAC (`audio/mp4`, `.m4a`) so the same file plays in every
 * Android player and can be sealed+uploaded like any other attachment. All
 * MediaRecorder failures are caught: a broken recorder returns null/false
 * instead of crashing the chat screen.
 */
class VoiceRecorder(private val context: Context) {

    data class Recording(val bytes: ByteArray, val durationMs: Long)

    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var startedAt = 0L

    val isRecording: Boolean get() = recorder != null

    /** Starts recording; false when the recorder could not be created/started. */
    fun start(): Boolean {
        if (recorder != null) return false
        val output = runCatching {
            File.createTempFile("voice-", ".m4a", context.cacheDir)
        }.getOrNull() ?: return false
        val created = runCatching {
            val mediaRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            mediaRecorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(44_100)
                setAudioEncodingBitRate(64_000)
                setOutputFile(output.absolutePath)
                prepare()
                start()
            }
        }.getOrElse { error ->
            output.delete()
            throw error
        }
        return runCatching {
            recorder = created
            file = output
            startedAt = System.currentTimeMillis()
            true
        }.getOrElse {
            runCatching { created.release() }
            RecorderLog.warn("voice recorder start failed", it)
            output.delete()
            false
        }
    }

    /** Stops and returns the recorded AAC bytes + real elapsed duration. */
    fun stop(): Recording? {
        val active = recorder ?: return null
        recorder = null
        val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
        val output = file
        file = null
        return try {
            runCatching { active.stop() }
            active.release()
            val bytes = output?.takeIf { it.isFile }?.readBytes() ?: ByteArray(0)
            output?.delete()
            if (bytes.isEmpty()) null else Recording(bytes, elapsed)
        } catch (e: Exception) {
            runCatching { active.release() }
            output?.delete()
            RecorderLog.warn("voice recorder stop failed", e)
            null
        }
    }

    fun cancel() {
        val active = recorder
        recorder = null
        val output = file
        file = null
        active?.let {
            runCatching { it.stop() }
            runCatching { it.release() }
        }
        output?.delete()
    }

    /** Live elapsed time for the recording dialog. */
    fun elapsedMillis(): Long =
        if (recorder == null) 0L else (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
}

/** Keeps the release build quiet without pulling in a logging framework. */
internal object RecorderLog {
    fun warn(message: String, error: Throwable) {
        if (android.util.Log.isLoggable("VoiceRecorder", android.util.Log.WARN)) {
            android.util.Log.w("VoiceRecorder", "$message: ${error.message}")
        }
    }
}
