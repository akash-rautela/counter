package com.scrollless.analytics

import com.scrollless.database.DailyStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class AnalyticsManagerTest {

    @Test
    fun retainsExactly90CalendarDaysIncludingToday() {
        val today = LocalDate.of(2026, 12, 23)
        val oldest = AnalyticsManager.oldestRetainedDate(today)
        // Inclusive span from oldest to today must be 90 days.
        assertEquals(89L, java.time.temporal.ChronoUnit.DAYS.between(oldest, today))
    }

    @Test
    fun excludesDaysBeforeInstallAndCountsUnusedDaysAsZero() {
        val today = LocalDate.of(2026, 12, 23)
        val install = today.minusDays(2) // 3 days inclusive
        val records = listOf(
            DailyStats(date = today.minusDays(2).toString(), reelsCount = 30),
            DailyStats(date = today.toString(), reelsCount = 0)
        )
        val summary = AnalyticsManager.summarizePeriod(records, today, install, periodDays = 7)
        assertEquals(3, summary.daysIncluded)
        assertEquals(30, summary.totalReels)
        assertEquals(10.0, summary.averageReelsPerDay, 0.001)
        assertEquals(WeekComparison.NotEnoughData, summary.weekComparison)
    }

    @Test
    fun computesWeekComparisonOnlyWhen14DaysExist() {
        val today = LocalDate.of(2026, 12, 23)
        val install = today.minusDays(13) // exactly 14 days inclusive
        val records = mutableListOf<DailyStats>()
        for (i in 0..6) {
            records.add(DailyStats(date = today.minusDays(i.toLong()).toString(), reelsCount = 10))
        }
        for (i in 7..13) {
            records.add(DailyStats(date = today.minusDays(i.toLong()).toString(), reelsCount = 20))
        }
        val summary = AnalyticsManager.summarizePeriod(records, today, install, periodDays = 30)
        val comp = summary.weekComparison as WeekComparison.Ready
        assertEquals(70, comp.last7Reels)
        assertEquals(140, comp.previous7Reels)
        assertEquals(-70, comp.deltaReels)
        assertEquals(-50, comp.percentChange)
    }

    @Test
    fun detectsManualClockChangesForCleanupGuard() {
        val now = 1_700_000_000_000L
        assertFalse(AnalyticsManager.shouldSkipCleanupForClockChange(now - 3_600_000L, now))
        assertTrue(AnalyticsManager.shouldSkipCleanupForClockChange(now + 3_600_000L, now)) // moved back 1h
        assertTrue(AnalyticsManager.shouldSkipCleanupForClockChange(now - 10L * 86_400_000L, now)) // jumped +10d
    }
}
