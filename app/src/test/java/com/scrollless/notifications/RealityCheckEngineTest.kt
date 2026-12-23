package com.scrollless.notifications

import com.scrollless.tracking.Clock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class RealityCheckEngineTest {

    private class FakeClock(
        var elapsed: Long = 0L,
        var wall: Long = 1_700_000_000_000L,
        var date: LocalDate = LocalDate.of(2026, 12, 23),
        var zone: ZoneId = ZoneId.of("Asia/Kolkata")
    ) : Clock {
        override fun elapsedRealtimeMs(): Long = elapsed
        override fun wallClockMs(): Long = wall
        override fun zoneId(): ZoneId = zone
        override fun localDate(): LocalDate = date
    }

    private val engine = RealityCheckEngine()
    private val minMs = 60_000L

    @Test
    fun categorizesMilestonesAndPrefersReelOnEqualSeverity() {
        assertEquals(RealityCheckCategory.GENTLE, RealityCheckEngine.categoryForReels(25))
        assertEquals(RealityCheckCategory.GENTLE, RealityCheckEngine.categoryForReels(50))
        assertEquals(RealityCheckCategory.REFLECTIVE, RealityCheckEngine.categoryForReels(75))
        assertEquals(RealityCheckCategory.REFLECTIVE, RealityCheckEngine.categoryForReels(150))
        assertEquals(RealityCheckCategory.DEEP, RealityCheckEngine.categoryForReels(175))
        assertEquals(RealityCheckCategory.DEEP, RealityCheckEngine.categoryForReels(225))

        assertEquals(RealityCheckCategory.GENTLE, RealityCheckEngine.categoryForActiveMinutes(15))
        assertEquals(RealityCheckCategory.REFLECTIVE, RealityCheckEngine.categoryForActiveMinutes(30))
        assertEquals(RealityCheckCategory.REFLECTIVE, RealityCheckEngine.categoryForActiveMinutes(45))
        assertEquals(RealityCheckCategory.DEEP, RealityCheckEngine.categoryForActiveMinutes(60))
        assertEquals(RealityCheckCategory.DEEP, RealityCheckEngine.categoryForActiveMinutes(75))

        // Both REFLECTIVE -> Reel wins tie!
        val clock = FakeClock()
        val (_, tieDecision) = engine.evaluate(
            currentState = RealityCheckState(date = clock.localDate().toString()),
            enabled = true,
            todayIso = clock.localDate().toString(),
            todayReelsCount = 75,
            todayActiveDurationMs = 30 * minMs,
            nowElapsedMs = clock.elapsedRealtimeMs(),
            nowWallClockMs = clock.wallClockMs(),
            isReelsActive = true,
            isTrackingEnabled = true,
            canShowCounterLine = true,
            canShowNotification = true
        )
        val deliver = tieDecision as RealityCheckDecision.Deliver
        assertEquals(MilestoneKind.REELS, deliver.milestone.kind)
        assertEquals(75, deliver.milestone.value)
        assertEquals(RealityCheckCategory.REFLECTIVE, deliver.category)
    }

    @Test
    fun picksMoreSeriousTimeMilestoneAndMarksAllCrossedUsed() {
        val clock = FakeClock()
        val (after, decision) = engine.evaluate(
            currentState = RealityCheckState(date = clock.localDate().toString()),
            enabled = true,
            todayIso = clock.localDate().toString(),
            todayReelsCount = 50, // Gentle
            todayActiveDurationMs = 60 * minMs, // Deep -> more serious!
            nowElapsedMs = clock.elapsedRealtimeMs(),
            nowWallClockMs = clock.wallClockMs(),
            isReelsActive = true,
            isTrackingEnabled = true,
            canShowCounterLine = true,
            canShowNotification = true
        )
        val deliver = decision as RealityCheckDecision.Deliver
        assertEquals(MilestoneKind.ACTIVE_MINUTES, deliver.milestone.kind)
        assertEquals(60, deliver.milestone.value)
        assertEquals(50, after.highestUsedReelMilestone)
        assertEquals(60, after.highestUsedTimeMilestone)
        assertNull(after.pendingReelMilestone)
        assertNull(after.pendingTimeMilestone)

        // Advance past cooldown without new milestones -> nothing fires again.
        clock.elapsed += 60 * minMs
        clock.wall += 60 * minMs
        val (_, noneDecision) = engine.evaluate(
            currentState = after,
            enabled = true,
            todayIso = clock.localDate().toString(),
            todayReelsCount = 50,
            todayActiveDurationMs = 60 * minMs,
            nowElapsedMs = clock.elapsedRealtimeMs(),
            nowWallClockMs = clock.wallClockMs(),
            isReelsActive = true,
            isTrackingEnabled = true,
            canShowCounterLine = true,
            canShowNotification = true
        )
        assertEquals(RealityCheckDecision.None, noneDecision)
    }

    @Test
    fun cooldownDailyCapAndRandomNonRepeatingSelectionWorkAsSpecified() {
        val clock = FakeClock(elapsed = 10 * minMs, wall = 100 * minMs)
        var state = RealityCheckState(date = clock.localDate().toString())

        // Delivery 1: 25 Reels (GENTLE)
        val (s1, d1) = engine.evaluate(
            state, true, clock.localDate().toString(),
            25, 0L, clock.elapsed, clock.wall,
            true, true, true, true
        )
        val del1 = d1 as RealityCheckDecision.Deliver
        state = s1

        // During cooldown (10m later), cross 50 Reels and 15m -> deferred 15m, keeps highest pending.
        clock.elapsed += 10 * minMs
        clock.wall += 10 * minMs
        val (s2, d2) = engine.evaluate(
            state, true, clock.localDate().toString(),
            50, 15 * minMs, clock.elapsed, clock.wall,
            true, true, true, true
        )
        assertTrue(d2 is RealityCheckDecision.Deferred)
        assertEquals(15 * minMs, (d2 as RealityCheckDecision.Deferred).delayMs)
        assertEquals(50, s2.pendingReelMilestone)
        assertEquals(15, s2.pendingTimeMilestone)
        state = s2

        // Delivery 2 after cooldown: 50 Reels (GENTLE) -> must NOT repeat title or message from delivery 1.
        clock.elapsed += 15 * minMs
        clock.wall += 15 * minMs
        val (s3, d3) = engine.evaluate(
            state, true, clock.localDate().toString(),
            50, 15 * minMs, clock.elapsed, clock.wall,
            true, true, true, true
        )
        val del2 = d3 as RealityCheckDecision.Deliver
        assertTrue(del2.messageIndex != del1.messageIndex)
        assertTrue(del2.titleIndex != del1.titleIndex)
        assertEquals(2, s3.deliveriesToday)
        state = s3

        // Delivery 3: 75 Reels
        clock.elapsed += 50 * minMs
        clock.wall += 50 * minMs
        val (s4, d4) = engine.evaluate(
            state, true, clock.localDate().toString(),
            75, 15 * minMs, clock.elapsed, clock.wall,
            true, true, true, true
        )
        assertTrue(d4 is RealityCheckDecision.Deliver)
        assertEquals(3, s4.deliveriesToday)
        state = s4

        // Delivery 4: 100 Reels
        clock.elapsed += 50 * minMs
        clock.wall += 50 * minMs
        val (s5, d5) = engine.evaluate(
            state, true, clock.localDate().toString(),
            100, 30 * minMs, clock.elapsed, clock.wall,
            true, true, true, true
        )
        assertTrue(d5 is RealityCheckDecision.Deliver)
        assertEquals(4, s5.deliveriesToday)

        // 5th delivery IS allowed after cooldown (no daily cap).
        clock.elapsed += 60 * minMs
        clock.wall += 60 * minMs
        val (s6, d6) = engine.evaluate(
            s5, true, clock.localDate().toString(),
            175, 60 * minMs, clock.elapsed, clock.wall,
            true, true, true, true
        )
        assertTrue(d6 is RealityCheckDecision.Deliver)
        assertEquals(5, s6.deliveriesToday)
    }

    @Test
    fun randomSelectionNeverRepeatsImmediatelyAcrossManyDays() {
        val seeded = RealityCheckEngine(kotlin.random.Random(42))
        val clock = FakeClock(elapsed = 10 * minMs, wall = 100 * minMs)
        var state = RealityCheckState(date = clock.localDate().toString())
        var prevMsgIdx: Int? = null
        var prevTitleIdx: Int? = null
        val seenMsgIndices = mutableSetOf<Int>()

        for (dayOffset in 0 until 20) {
            clock.date = LocalDate.of(2026, 12, 23).plusDays(dayOffset.toLong())
            clock.elapsed += 60 * minMs
            clock.wall += 24L * 60 * minMs
            val (nextState, decision) = seeded.evaluate(
                state, true, clock.localDate().toString(),
                25, 0L, clock.elapsed, clock.wall,
                true, true, true, true
            )
            val deliver = decision as RealityCheckDecision.Deliver
            if (prevMsgIdx != null) {
                assertTrue(deliver.messageIndex != prevMsgIdx)
                assertTrue(deliver.titleIndex != prevTitleIdx)
            }
            seenMsgIndices.add(deliver.messageIndex)
            prevMsgIdx = deliver.messageIndex
            prevTitleIdx = deliver.titleIndex
            state = nextState
        }
        // Should cover multiple varied indices randomly across 20 runs.
        assertTrue(seenMsgIndices.size >= 4)
    }

    @Test
    fun keepsPendingDuringPausedAndDiscardsAsUsedOnExit() {
        val clock = FakeClock(elapsed = 10 * minMs, wall = 100 * minMs)
        val initial = RealityCheckState(
            date = clock.localDate().toString(),
            deliveriesToday = 1,
            lastDeliveryElapsedMs = 10 * minMs,
            lastDeliveryWallClockMs = 100 * minMs,
            highestUsedReelMilestone = 25,
            pendingReelMilestone = 50,
            pendingTimeMilestone = 15
        )

        // PAUSED retains pending milestones.
        val (whilePaused, dPaused) = engine.evaluate(
            initial, true, clock.localDate().toString(),
            50, 15 * minMs, 20 * minMs, 110 * minMs,
            isReelsActive = false, isTrackingEnabled = true,
            canShowCounterLine = true, canShowNotification = true
        )
        assertEquals(RealityCheckDecision.None, dPaused)
        assertEquals(50, whilePaused.pendingReelMilestone)
        assertEquals(15, whilePaused.pendingTimeMilestone)

        // Leaving Reels discards pending AND marks them as used!
        val afterExit = engine.discardPendingAsUsed(whilePaused, clock.localDate().toString())
        assertNull(afterExit.pendingReelMilestone)
        assertNull(afterExit.pendingTimeMilestone)
        assertEquals(50, afterExit.highestUsedReelMilestone)
        assertEquals(15, afterExit.highestUsedTimeMilestone)
    }

    @Test
    fun doesNotCountDeliveryWhenBothChannelsUnavailable() {
        val clock = FakeClock()
        val (after, decision) = engine.evaluate(
            RealityCheckState(date = clock.localDate().toString()),
            enabled = true,
            todayIso = clock.localDate().toString(),
            todayReelsCount = 50,
            todayActiveDurationMs = 20 * minMs,
            nowElapsedMs = clock.elapsed,
            nowWallClockMs = clock.wall,
            isReelsActive = true,
            isTrackingEnabled = true,
            canShowCounterLine = false,
            canShowNotification = false
        )
        assertEquals(RealityCheckDecision.None, decision)
        assertEquals(0, after.deliveriesToday)
        assertEquals(0, after.highestUsedReelMilestone)
    }

    @Test
    fun cooldownSpansMidnightAndBackwardClockNeverRestoresDeliveries() {
        val day1 = LocalDate.of(2026, 12, 23)
        val day2 = LocalDate.of(2026, 12, 24)
        val clock = FakeClock(elapsed = 100 * minMs, wall = 1000 * minMs, date = day1)

        val day1State = RealityCheckState(
            date = day1.toString(),
            deliveriesToday = 4,
            lastDeliveryElapsedMs = 100 * minMs,
            lastDeliveryWallClockMs = 1000 * minMs,
            highestUsedReelMilestone = 175
        )

        // Moving clock backward to day0 must NOT restore deliveriesToday or used milestones,
        // and restarts the full 25-min cooldown.
        val day0 = day1.minusDays(1)
        val (backwardState, backwardDecision) = engine.evaluate(
            day1State, true, day0.toString(),
            200, 0L, 105 * minMs, 950 * minMs,
            true, true, true, true
        )
        assertTrue(backwardDecision is RealityCheckDecision.Deferred)
        assertEquals(25 * minMs, (backwardDecision as RealityCheckDecision.Deferred).delayMs)
        assertEquals(4, backwardState.deliveriesToday)
        assertEquals(175, backwardState.highestUsedReelMilestone)

        // Moving forward to day2 resets deliveries & milestones, BUT keeps 25-min cooldown!
        val (midnightDeferredState, midnightDeferred) = engine.evaluate(
            day1State, true, day2.toString(),
            25, 0L, 115 * minMs, 1015 * minMs,
            true, true, true, true
        )
        assertTrue(midnightDeferred is RealityCheckDecision.Deferred)
        assertEquals(10 * minMs, (midnightDeferred as RealityCheckDecision.Deferred).delayMs)
        assertEquals(0, midnightDeferredState.deliveriesToday)
        assertEquals(0, midnightDeferredState.highestUsedReelMilestone)

        // Simulate reboot + backward wall clock -> restarts full 25-minute cooldown!
        val (_, rebootBackClock) = engine.evaluate(
            midnightDeferredState, true, day2.toString(),
            25, 0L, 2 * minMs, 900 * minMs,
            true, true, true, true
        )
        assertTrue(rebootBackClock is RealityCheckDecision.Deferred)
        assertEquals(25 * minMs, (rebootBackClock as RealityCheckDecision.Deferred).delayMs)
    }

    @Test
    fun positiveReinforcementRequiresBothCompleteDaysWithUseAndLowerYesterday() {
        assertTrue(RealityCheckEngine.shouldShowPositiveReinforcement(40, 1000L, 60, 1000L))
        assertFalse(RealityCheckEngine.shouldShowPositiveReinforcement(60, 1000L, 40, 1000L))
        assertFalse(RealityCheckEngine.shouldShowPositiveReinforcement(40, 1000L, 40, 1000L))
        assertFalse(RealityCheckEngine.shouldShowPositiveReinforcement(0, 0L, 60, 1000L))
        assertFalse(RealityCheckEngine.shouldShowPositiveReinforcement(null, 0L, 60, 1000L))
        assertFalse(RealityCheckEngine.shouldShowPositiveReinforcement(40, 1000L, 0, 0L))
    }
}
