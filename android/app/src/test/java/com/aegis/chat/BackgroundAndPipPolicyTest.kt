package com.aegis.chat

import com.aegis.chat.call.CallPipPolicy
import com.aegis.chat.data.BackgroundPolicy
import com.aegis.chat.data.NavigationPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Background/PiP policy for the call+keepalive feature (task-33): default is no
 * foreground service (no persistent notification); the 15-minute worker is
 * always armed; PiP needs API 26 and degrades to a notification.
 */
class BackgroundAndPipPolicyTest {

    @Test
    fun realtimeForegroundServiceIsOptInOnly() {
        assertFalse(BackgroundPolicy.shouldRunForegroundService(realtimeEnabled = false, loggedIn = true))
        assertFalse(BackgroundPolicy.shouldRunForegroundService(realtimeEnabled = true, loggedIn = false))
        assertTrue(BackgroundPolicy.shouldRunForegroundService(realtimeEnabled = true, loggedIn = true))
    }

    @Test
    fun periodicWorkIsAlwaysArmed() {
        assertTrue(BackgroundPolicy.shouldSchedulePeriodicWork())
        assertEquals(15L, BackgroundPolicy.PERIODIC_INTERVAL_MINUTES)
    }

    @Test
    fun bootRestoresFgsOnlyWhenTheUserOptedIn() {
        val off = BackgroundPolicy.restoreOnBoot(realtimeEnabled = false)
        assertFalse(off.startForegroundService)
        assertTrue(off.schedulePeriodic)

        val on = BackgroundPolicy.restoreOnBoot(realtimeEnabled = true)
        assertTrue(on.startForegroundService)
        assertTrue(on.schedulePeriodic)
    }

    @Test
    fun foregroundServiceKeepsAUserVisibleNotificationByAndroidRules() {
        assertTrue(BackgroundPolicy.FGS_NOTIFICATION_UNAVAILABLE_HINT.contains("无法完全隐藏"))
    }

    @Test
    fun pipNeedsApi26AndOnlyWhileInACall() {
        assertFalse(CallPipPolicy.canEnter(sdkInt = 25, inCall = true))
        assertFalse(CallPipPolicy.canEnter(sdkInt = 33, inCall = false))
        assertTrue(CallPipPolicy.canEnter(sdkInt = 26, inCall = true))
        assertTrue(CallPipPolicy.fallbackToNotification(sdkInt = 25, inCall = true))
    }

    @Test
    fun pipAspectRatioMatchesTheCallKind() {
        assertEquals(16 to 9, CallPipPolicy.aspectRatio(video = true))
        assertEquals(9 to 16, CallPipPolicy.aspectRatio(video = false))
        assertTrue(CallPipPolicy.showLocalPreviewInPip(video = true))
    }

    @Test
    fun homeBackPolicyStillGoesToServers() {
        assertEquals(com.aegis.chat.data.BackAction.ShowServers, NavigationPolicy.backAction(atServers = false, backStackSize = 0))
    }
}
