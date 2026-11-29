package com.aegis.chat.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Task-19 (后台保活 + 消息补偿) unit tests — all pure Kotlin, no Android:
 *
 *  - the reconnect schedule (1s → 2s → … → 60s, reset on success, reset when the
 *    network comes back);
 *  - the seq-gap / catch-up arithmetic, including the two traps that make a naive
 *    sync loop hang forever: a page full of deleted seqs, and `lastSeq` jumping
 *    ahead of everything this account can see;
 *  - the OEM auto-start jump table and its app-details fallback;
 *  - when the one-shot "打开自启动" guide appears.
 */
class KeepAliveTest {

    // -- reconnect schedule ---------------------------------------------------

    @Test
    fun backoffDoublesAndCapsAtOneMinute() {
        assertEquals(1_000L, ReconnectBackoff.delayFor(1))
        assertEquals(2_000L, ReconnectBackoff.delayFor(2))
        assertEquals(4_000L, ReconnectBackoff.delayFor(3))
        assertEquals(8_000L, ReconnectBackoff.delayFor(4))
        assertEquals(16_000L, ReconnectBackoff.delayFor(5))
        assertEquals(32_000L, ReconnectBackoff.delayFor(6))
        // 64s would exceed the cap, so the cap wins from attempt 7 on.
        assertEquals(60_000L, ReconnectBackoff.delayFor(7))
        assertEquals(60_000L, ReconnectBackoff.delayFor(8))
        assertEquals(60_000L, ReconnectBackoff.delayFor(5_000))
        // Attempt 0 / negative is "not retrying yet": same as the first attempt,
        // so a caller that forgot to increment still backs off instead of spinning.
        assertEquals(1_000L, ReconnectBackoff.delayFor(0))
    }

    @Test
    fun backoffScheduleIsMonotonicAndNeverGivesUp() {
        val schedule = ReconnectBackoff.schedule(10)
        assertEquals(10, schedule.size)
        schedule.zipWithNext().forEach { (a, b) -> assertTrue("$a -> $b", b >= a) }
        assertTrue(schedule.all { it in 1_000L..60_000L })
    }

    @Test
    fun jitterStaysInsideItsBudget() {
        repeat(1_000) {
            val base = ReconnectBackoff.delayFor(4)
            val delay = ReconnectBackoff.delayWithJitter(4, 1.0)
            assertTrue(delay >= base)
            assertTrue(delay <= base + (base * ReconnectBackoff.JITTER_RATIO).toLong())
        }
        assertEquals(ReconnectBackoff.delayFor(3), ReconnectBackoff.delayWithJitter(3, 0.0))
        // Out-of-range fractions are clamped, not trusted.
        assertEquals(
            ReconnectBackoff.delayFor(3) + (ReconnectBackoff.delayFor(3) * ReconnectBackoff.JITTER_RATIO).toLong(),
            ReconnectBackoff.delayWithJitter(3, 9.0),
        )
    }

    @Test
    fun networkRestoreResetsTheScheduleInsteadOfWaitingForTheCap() {
        assertEquals(1, ReconnectBackoff.nextAttempt(previousAttempt = 0))
        assertEquals(6, ReconnectBackoff.nextAttempt(previousAttempt = 5))
        // Wi-Fi came back: try at once, then start over at 1s.
        assertEquals(1, ReconnectBackoff.nextAttempt(previousAttempt = 6, networkRestored = true))
        assertEquals(
            ReconnectBackoff.INITIAL_DELAY_MS,
            ReconnectBackoff.delayFor(
                ReconnectBackoff.nextAttempt(previousAttempt = 6, networkRestored = true),
            ),
        )
    }

    @Test
    fun attemptIsDerivedFromDowntimeForTheLabel() {
        assertEquals(0, ReconnectBackoff.attemptForElapsed(0))
        assertEquals(1, ReconnectBackoff.attemptForElapsed(500))
        assertEquals(1, ReconnectBackoff.attemptForElapsed(999))
        // Exactly on a boundary the retry for that attempt has just fired.
        assertEquals(2, ReconnectBackoff.attemptForElapsed(1_000))
        // 1s + 2s elapsed → the third attempt is due.
        assertEquals(3, ReconnectBackoff.attemptForElapsed(3_000))
        // 1+2+4+8+16+32 = 63s → attempt 7 (the 60s one).
        assertEquals(7, ReconnectBackoff.attemptForElapsed(63_000))
        assertTrue(ReconnectBackoff.describe(7).contains("每分钟"))
        assertTrue(ReconnectBackoff.describe(1).contains("1 秒"))
        assertTrue(ReconnectBackoff.describe(0).isNotEmpty())
    }

    // -- seq gaps / catch-up --------------------------------------------------

    @Test
    fun aFullPageAsksForTheNextOne() {
        val step = SeqGap.step(
            since = 0,
            receivedSeqs = (1L..200L).toList(),
            serverMax = 200,
            pageLimit = SeqGap.PAGE_LIMIT,
        )
        assertEquals(200, step.arrived)
        assertEquals(200L, step.nextSince)
        assertFalse("a full page does not mean we are caught up", step.done)
        assertTrue(step.moreExpected)
        assertTrue(step.skipped.isEmpty())
    }

    @Test
    fun aShortPageFinishesTheCatchUp() {
        val step = SeqGap.step(
            since = 190,
            receivedSeqs = listOf(191L, 192L, 195L),
            serverMax = 195,
            pageLimit = SeqGap.PAGE_LIMIT,
        )
        assertEquals(3, step.arrived)
        assertEquals(195L, step.nextSince)
        assertTrue(step.done)
        // 193, 194 were deleted for everyone / hidden for me: normal, not an error.
        assertEquals(listOf(SeqWindow(192, 194)), step.skipped)
        assertEquals(2, step.skippedCount)
    }

    @Test
    fun anEmptyPageJumpsOverDeletedMessagesInsteadOfStalling() {
        // Every seq between 1 and 300 was deleted; the server answers with an empty
        // list but still reports lastSeq=300. The old loop stopped here and asked
        // for the same dead range after every reconnect.
        val step = SeqGap.step(
            since = 0,
            receivedSeqs = emptyList(),
            serverMax = 300,
            pageLimit = SeqGap.PAGE_LIMIT,
        )
        assertEquals(300L, step.nextSince)
        assertTrue(step.done)
        assertEquals(listOf(SeqWindow(0, 300)), step.skipped)
        assertEquals(300, step.skippedCount)
    }

    @Test
    fun anEmptyPageAtTheHeadDoesNotMoveBackwards() {
        val step = SeqGap.step(
            since = 300,
            receivedSeqs = emptyList(),
            serverMax = 300,
        )
        assertEquals(300L, step.nextSince)
        assertTrue(step.done)
        assertTrue(step.skipped.isEmpty())
    }

    @Test
    fun theCursorNeverMovesBackwards() {
        // A late/duplicate response whose newest row is older than the cursor
        // (slow Wi-Fi + a retried request). The cursor must stay put.
        val step = SeqGap.step(since = 60, receivedSeqs = listOf(55L, 56L), serverMax = 56)
        assertEquals(60L, step.nextSince)
        assertEquals(0, step.arrived)
        assertTrue(step.done)
        assertTrue(step.skipped.isEmpty())
    }

    @Test
    fun thePageBudgetStopsARunWithoutLosingTheCursor() {
        val step = SeqGap.step(
            since = 0,
            receivedSeqs = (1L..200L).toList(),
            serverMax = 4_000,
            pagesFetched = SeqGap.MAX_PAGES,
            maxPages = SeqGap.MAX_PAGES,
        )
        assertTrue(step.done)
        assertFalse(step.moreExpected)
        assertEquals(200L, step.nextSince)
        // No tail holes while more rows are still waiting on the server.
        assertTrue(step.skipped.isEmpty())
    }

    @Test
    fun holesCoverHeadMiddleAndTailOnlyWhenFinished() {
        val middle = SeqGap.holes(10, listOf(11L, 14L, 15L), 20, includeTail = false)
        assertEquals(listOf(SeqWindow(11, 13)), middle)

        val withTail = SeqGap.holes(10, listOf(11L, 14L, 15L), 20, includeTail = true)
        assertEquals(listOf(SeqWindow(11, 13), SeqWindow(15, 20)), withTail)

        val headGap = SeqGap.holes(5, listOf(9L, 10L), 10, includeTail = false)
        assertEquals(listOf(SeqWindow(5, 8)), headGap)
        assertEquals(3L, headGap.single().size)
    }

    @Test
    fun pendingCountDrivesTheSyncingLabel() {
        assertEquals(0, SeqGap.pendingCount(10, 10))
        assertEquals(0, SeqGap.pendingCount(10, 5))
        assertEquals(7, SeqGap.pendingCount(3, 10))
        assertEquals("正在同步 7 条消息…", SeqGap.describePending(3, 10))
        assertEquals(
            "正在同步 ${SeqGap.PAGE_LIMIT}+ 条消息…",
            SeqGap.describePending(0, 1_000),
        )
        assertEquals("", SeqGap.describePending(10, 10))
    }

    @Test
    fun aServerCounterResetIsDetectedInsteadOfTreatedAsHoles() {
        assertTrue(SeqGap.looksLikeCounterReset(since = 500, serverMax = 120))
        assertFalse(SeqGap.looksLikeCounterReset(since = 0, serverMax = 500))
        assertFalse(SeqGap.looksLikeCounterReset(since = 500, serverMax = 500))
    }

    @Test
    fun newlyArrivedIgnoresWhatWeAlreadyHave() {
        assertEquals(listOf(4L, 6L), SeqGap.newlyArrived(setOf(1L, 2L, 3L), listOf(6L, 4L, 3L, 0L)))
        assertTrue(SeqGap.newlyArrived(emptySet(), emptyList()).isEmpty())
    }

    @Test
    fun cursorKeysAreScopedPerServerAccountAndRoom() {
        val a = SeqCursorStore.key("s1", "a1", "r1", "seq")
        val b = SeqCursorStore.key("s1", "a1", "r2", "seq")
        val c = SeqCursorStore.key("s1", "a2", "r1", "seq")
        assertEquals(a, "s1|a1|r1#seq")
        assertTrue(a != b && b != c && a != c)

        assertEquals("s1|a1|", SeqCursorStore.scopePrefix("s1", "a1"))
        assertEquals("s1|", SeqCursorStore.scopePrefix("s1", null))
        assertTrue(a.startsWith(SeqCursorStore.scopePrefix("s1", "a1")))
        assertTrue(a.startsWith(SeqCursorStore.scopePrefix("s1", null)))
        assertFalse(SeqCursorStore.key("s2", "a1", "r1", "seq")
            .startsWith(SeqCursorStore.scopePrefix("s1", null)))
    }

    // -- OEM auto-start jump table --------------------------------------------

    @Test
    fun manufacturerMapsToTheRightRomFamily() {
        assertEquals(RomFamily.Xiaomi, RomAutoStart.familyFor("Xiaomi", "Redmi"))
        assertEquals(RomFamily.Xiaomi, RomAutoStart.familyFor("Xiaomi", "POCO"))
        assertEquals(RomFamily.Huawei, RomAutoStart.familyFor("HUAWEI", "HONOR"))
        assertEquals(RomFamily.Oppo, RomAutoStart.familyFor("OPPO", "realme"))
        assertEquals(RomFamily.Oppo, RomAutoStart.familyFor("OnePlus", null))
        assertEquals(RomFamily.Vivo, RomAutoStart.familyFor("vivo", "iQOO"))
        assertEquals(RomFamily.Meizu, RomAutoStart.familyFor("Meizu", null))
        assertEquals(RomFamily.Samsung, RomAutoStart.familyFor("samsung", null))
        assertEquals(RomFamily.Other, RomAutoStart.familyFor("Google", "Pixel"))
        assertEquals(RomFamily.Other, RomAutoStart.familyFor(null, null))
    }

    @Test
    fun everyRomChainEndsWithTheAppDetailsPage() {
        RomFamily.values().forEach { family ->
            val chain = RomAutoStart.candidates(family)
            assertTrue("$family chain is empty", chain.isNotEmpty())
            assertTrue("$family has no app-details fallback", chain.last().isFallback)
            assertEquals(RomAutoStart.ACTION_APP_DETAILS, chain.last().action)
            // Component targets must be well-formed, otherwise the jump is a no-op.
            chain.filter { it.kind == JumpKind.Component }.forEach { target ->
                assertNotNull(target.packageName)
                assertNotNull(target.className)
            }
        }
        // The vendor pages come first: app details is the last resort, never first.
        val xiaomi = RomAutoStart.candidates(RomFamily.Xiaomi)
        assertTrue(xiaomi.first().kind == JumpKind.Component)
        assertEquals("com.miui.securitycenter", xiaomi.first().packageName)
    }

    @Test
    fun pickWalksTheChainInOrderAndFallsBackToAppDetails() {
        val chain = RomAutoStart.candidates(RomFamily.Huawei)
        val vendor = chain.first()
        // First vendor activity resolves: we take it, not the fallback.
        assertEquals(vendor, RomAutoStart.pick(chain) { it == vendor })
        // Only the second one resolves.
        assertEquals(chain[1], RomAutoStart.pick(chain) { it == chain[1] })
        // Nothing resolves: the app-details page is still returned so the caller
        // can make one blind attempt instead of showing "no idea".
        val fallback = RomAutoStart.pick(chain) { false }
        assertNotNull(fallback)
        assertTrue(fallback!!.isFallback)
        assertNull(RomAutoStart.pick(emptyList()) { true })
    }

    @Test
    fun manualGuidanceIsNeverEmpty() {
        RomFamily.values().forEach { family ->
            val steps = RomAutoStart.guidance(family)
            assertTrue("$family has no manual steps", steps.isNotEmpty())
            assertTrue(steps.all { it.isNotBlank() })
        }
        assertTrue(RomFamily.Xiaomi.isDomestic)
        assertFalse(RomFamily.Samsung.isDomestic)
        assertFalse(RomFamily.Other.isDomestic)
    }

    // -- one-shot guide + link plan -------------------------------------------

    @Test
    fun theGuideAppearsOnceAndOnlyWhenItCanHelp() {
        // First login on a domestic ROM: show it.
        assertTrue(
            GuidePrompts.decide(
                alreadyShown = false,
                loggedIn = true,
                notificationsAllowed = true,
                ignoringBatteryOptimizations = true,
                domesticRom = true,
            ).shouldShow,
        )
        // Notifications blocked: definitely show it.
        val blocked = GuidePrompts.decide(
            alreadyShown = false,
            loggedIn = true,
            notificationsAllowed = false,
            ignoringBatteryOptimizations = true,
            domesticRom = false,
        )
        assertTrue(blocked.shouldShow)
        assertTrue(blocked.notificationsBlocked)
        // Battery restriction alone is enough.
        assertTrue(
            GuidePrompts.decide(
                alreadyShown = false,
                loggedIn = true,
                notificationsAllowed = true,
                ignoringBatteryOptimizations = false,
                domesticRom = false,
            ).batteryRestricted,
        )
        // Already shown, or not logged in: stay quiet. A clean AOSP device with
        // notifications and battery both fine has nothing to nag about.
        assertFalse(
            GuidePrompts.decide(
                alreadyShown = true,
                loggedIn = true,
                notificationsAllowed = true,
                ignoringBatteryOptimizations = true,
                domesticRom = true,
            ).shouldShow,
        )
        assertFalse(
            GuidePrompts.decide(
                alreadyShown = false,
                loggedIn = false,
                notificationsAllowed = true,
                ignoringBatteryOptimizations = false,
                domesticRom = true,
            ).shouldShow,
        )
        assertFalse(
            GuidePrompts.decide(
                alreadyShown = false,
                loggedIn = true,
                notificationsAllowed = true,
                ignoringBatteryOptimizations = true,
                domesticRom = false,
            ).shouldShow,
        )
    }

    @Test
    fun theThreeFailureScenariosHaveConcretePlans() {
        // Process killed: the service is gone, but the worker is always armed and a
        // reboot re-arms the service only when the user opted in.
        val killed = BackgroundPolicy.linkPlan(
            realtimeEnabled = true,
            loggedIn = true,
            hasNetwork = true,
            batteryOptimized = true,
        )
        assertTrue(killed.keepForegroundService)
        assertTrue(killed.openSocket)
        assertTrue(killed.relyOnPeriodicWork)
        assertNotNull("a battery-restricted device must be warned", killed.warning)

        // Network lost: keep the socket intent, but retry only when the bearer is back.
        val offline = BackgroundPolicy.linkPlan(
            realtimeEnabled = true,
            loggedIn = true,
            hasNetwork = false,
            batteryOptimized = false,
        )
        assertFalse(offline.openSocket)
        assertTrue(offline.retryWhenNetworkReturns)
        assertEquals("网络已断开，恢复后立即重连", offline.warning)

        // Background restricted (battery optimization on) with the switch off: the
        // app still works, messages are just late — say so instead of failing.
        val restricted = BackgroundPolicy.linkPlan(
            realtimeEnabled = false,
            loggedIn = true,
            hasNetwork = true,
            batteryOptimized = true,
        )
        assertFalse(restricted.keepForegroundService)
        assertTrue(restricted.relyOnPeriodicWork)
        assertTrue(restricted.warning!!.contains("电池优化"))

        // Everything fine: no warning at all.
        val healthy = BackgroundPolicy.linkPlan(
            realtimeEnabled = true,
            loggedIn = true,
            hasNetwork = true,
            batteryOptimized = false,
        )
        assertNull(healthy.warning)
        // Logged out: nothing to warn about either.
        assertNull(
            BackgroundPolicy.linkPlan(
                realtimeEnabled = false,
                loggedIn = false,
                hasNetwork = true,
                batteryOptimized = false,
            ).warning,
        )
    }

    @Test
    fun bootRestoresTheServiceAndRunsOneImmediateCheck() {
        val on = BackgroundPolicy.restoreOnBoot(realtimeEnabled = true)
        assertTrue(on.startForegroundService)
        assertTrue(on.schedulePeriodic)
        assertTrue("the first check after a reboot must not wait 15 minutes", on.runImmediateSync)
        val off = BackgroundPolicy.restoreOnBoot(realtimeEnabled = false)
        assertFalse(off.startForegroundService)
        assertTrue(off.schedulePeriodic)
    }

    @Test
    fun manualChecksAreDebounced() {
        val now = 1_000_000_000L
        assertTrue(BackgroundPolicy.canManualCheckNow(lastCheckAtMillis = 0L, nowMillis = now))
        assertTrue(
            BackgroundPolicy.canManualCheckNow(
                lastCheckAtMillis = now - BackgroundPolicy.MIN_MANUAL_CHECK_GAP_MS,
                nowMillis = now,
            ),
        )
        assertFalse(
            BackgroundPolicy.canManualCheckNow(
                lastCheckAtMillis = now - 1_000L,
                nowMillis = now,
            ),
        )
    }
}
