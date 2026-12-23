package com.scrollless.tracking

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class TimeTrackerTest {

    @Test
    fun section33ExampleLeaveAt20SecondsAdds20Active() {
        val tracker = TimeTracker(inactivityThresholdSec = 30)
        tracker.onEnteredOrResumedReels(nowElapsedMs = 0L, nowWallMs = 1_000L)
        val delta = tracker.onStopped(nowElapsedMs = 20_000L, nowWallMs = 21_000L)
        assertEquals(20_000L, delta.activeMs)
        assertEquals(20_000L, delta.sessionMs)
    }

    @Test
    fun section33ExampleLeaveAt2MinutesAdds30ActiveAnd120Session() {
        val tracker = TimeTracker(inactivityThresholdSec = 30)
        tracker.onEnteredOrResumedReels(nowElapsedMs = 0L, nowWallMs = 1_000L)
        val delta = tracker.onStopped(nowElapsedMs = 120_000L, nowWallMs = 121_000L)
        assertEquals(30_000L, delta.activeMs)
        assertEquals(120_000L, delta.sessionMs)
    }

    @Test
    fun pausedTimeCountsAsSessionButNotActive() {
        val tracker = TimeTracker(inactivityThresholdSec = 30)
        tracker.onEnteredOrResumedReels(nowElapsedMs = 0L, nowWallMs = 0L)
        val d1 = tracker.onPaused(nowElapsedMs = 10_000L, nowWallMs = 10_000L)
        assertEquals(10_000L, d1.activeMs)
        assertEquals(10_000L, d1.sessionMs)

        // 25s in comments sheet.
        val d2 = tracker.onEnteredOrResumedReels(nowElapsedMs = 35_000L, nowWallMs = 35_000L)
        assertEquals(0L, d2.activeMs)
        assertEquals(25_000L, d2.sessionMs)

        // Active again for 5s.
        val d3 = tracker.onStopped(nowElapsedMs = 40_000L, nowWallMs = 40_000L)
        assertEquals(5_000L, d3.activeMs)
        assertEquals(5_000L, d3.sessionMs)
    }

    @Test
    fun neverDoubleCountsOrReturnsNegativeOnClockSkew() {
        val tracker = TimeTracker(inactivityThresholdSec = 30)
        tracker.onEnteredOrResumedReels(nowElapsedMs = 10_000L, nowWallMs = 10_000L)
        val d1 = tracker.flush(nowElapsedMs = 15_000L, nowWallMs = 15_000L)
        assertEquals(5_000L, d1.activeMs)
        val d2 = tracker.flush(nowElapsedMs = 15_000L, nowWallMs = 15_000L)
        assertEquals(0L, d2.activeMs)
        assertEquals(0L, d2.sessionMs)
        val d3 = tracker.flush(nowElapsedMs = 12_000L, nowWallMs = 12_000L)
        assertEquals(0L, d3.activeMs)
        assertEquals(0L, d3.sessionMs)
    }

    @Test
    fun splitsSessionCrossingLocalMidnight() {
        val zone = ZoneId.of("UTC")
        val day1 = LocalDate.of(2026, 12, 23)
        val day2 = LocalDate.of(2026, 12, 24)
        val midnight = day2.atStartOfDay(zone).toInstant().toEpochMilli()
        val start = midnight - 60_000L // 1 minute before midnight
        val end = midnight + 120_000L // 2 minutes after midnight

        val segments = TimeTracker.splitAcrossMidnights(start, end, 180_000L, zone)
        assertEquals(2, segments.size)
        assertEquals(day1 to 60_000L, segments[0])
        assertEquals(day2 to 120_000L, segments[1])
    }
}
