package com.aegis.chat.call

/**
 * Pure picture-in-picture policy so the "Home during a call" behaviour is
 * unit-testable without an Activity:
 *
 *  - Android 8.0 (API 26) is the first release with PiP;
 *  - video calls use 16:9, voice calls 9:16;
 *  - below API 26 (or when the device rejects PiP) the call keeps a normal
 *    notification instead of crashing.
 */
object CallPipPolicy {

    const val MIN_SDK = 26

    fun canEnter(sdkInt: Int, inCall: Boolean): Boolean = sdkInt >= MIN_SDK && inCall

    fun aspectRatio(video: Boolean): Pair<Int, Int> =
        if (video) 16 to 9 else 9 to 16

    fun fallbackToNotification(sdkInt: Int, inCall: Boolean): Boolean =
        inCall && !canEnter(sdkInt, inCall)

    /** Keep the local self-view hidden while remaining usable in a tiny window. */
    fun showLocalPreviewInPip(video: Boolean): Boolean = video
}
