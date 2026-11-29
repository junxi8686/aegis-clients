package com.aegis.desktop.call

import dev.onvoid.webrtc.internal.NativeApi
import dev.onvoid.webrtc.media.MediaDevices
import dev.onvoid.webrtc.media.audio.AudioDevice
import dev.onvoid.webrtc.media.video.VideoDevice

/**
 * Camera / microphone / speaker enumeration for the in-call device dropdowns.
 *
 * Every call is wrapped: the native library is loaded lazily on first use and
 * throws when the platform has no matching `libwebrtc` binary, and a broken
 * PipeWire/ALSA stack must downgrade the UI, not crash it. [nativeAvailable]
 * is the cheap "can we offer calls at all" probe used before dialing.
 */
object CallDevices {

    /** A device as the UI shows it; [descriptor] is the stable key to select it. */
    data class Entry(val descriptor: String, val name: String) {
        val label: String get() = name.ifBlank { descriptor }
    }

    /**
     * Chosen devices. `null` = the system default. Cameras apply immediately
     * (the capture source can be re-pointed mid-call); microphone and speaker
     * are applied when the next call's audio device module is created.
     */
    data class Selection(
        val camera: String? = null,
        val microphone: String? = null,
        val speaker: String? = null,
    )

    /** True when `dev.onvoid.webrtc`'s native library loads on this machine. */
    fun nativeAvailable(): Boolean = runCatching { NativeApi.version() > 0 }.getOrDefault(false)

    fun cameras(): List<Entry> = runCatching {
        MediaDevices.getVideoCaptureDevices().map { Entry(it.descriptor, it.name) }
    }.getOrDefault(emptyList())

    fun microphones(): List<Entry> = runCatching {
        AudioDeviceModuleHolder.captureDevices().map { Entry(it.descriptor, it.name) }
    }.getOrDefault(emptyList())

    fun speakers(): List<Entry> = runCatching {
        AudioDeviceModuleHolder.playoutDevices().map { Entry(it.descriptor, it.name) }
    }.getOrDefault(emptyList())

    /** The native video device behind a descriptor, for [WebRtcEngine.useCamera]. */
    fun camera(descriptor: String?): VideoDevice? {
        if (descriptor.isNullOrBlank()) return null
        return runCatching {
            MediaDevices.getVideoCaptureDevices().firstOrNull { it.descriptor == descriptor }
        }.getOrNull()
    }

    /** A throwaway audio device module just for enumerating the audio devices. */
    private object AudioDeviceModuleHolder {
        fun captureDevices(): List<AudioDevice> = withModule { it.recordingDevices }
        fun playoutDevices(): List<AudioDevice> = withModule { it.playoutDevices }

        private fun <T> withModule(block: (dev.onvoid.webrtc.media.audio.AudioDeviceModule) -> T): T {
            val module = dev.onvoid.webrtc.media.audio.AudioDeviceModule(
                dev.onvoid.webrtc.media.audio.AudioLayer.kPlatformDefaultAudio,
            )
            try {
                return block(module)
            } finally {
                runCatching { module.dispose() }
            }
        }
    }
}
