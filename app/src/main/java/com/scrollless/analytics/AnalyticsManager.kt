package com.scrollless.analytics

import com.scrollless.database.DailyStats
import java.time.LocalDate
import java.time.temporal.ChronoUnit

sealed interface WeekComparison {
    data object NotEnoughData : WeekComparison
    data class Ready(
        val last7Reels: Int,
        val previous7Reels: Int,
        val deltaReels: Int,
        val percentChange: Int? // null when previous7Reels == 0
    ) : WeekComparison
}

data class PeriodSummary(
    val daysIncluded: Int,
    val dailySeries: List<DailyStats>,
    val totalReels: Int,
    val totalActiveMs: Long,
    val totalSessionMs: Long,
    val totalSessions: Int,
    val averageReelsPerDay: Double,
    val averageActiveMsPerDay: Long,
    val highestDay: DailyStats?,
    val weekComparison: WeekComparison
)

/**
 * Pure Kotlin historical analytics engine (Section 3.5).
 * - Keeps 90 calendar days including today ([oldestRetainedDate] = today.minusDays(89)).
 * - Days with no use count as zero.
 * - Days before [installDate] are excluded from averages and comparisons.
 * - Last 7 vs previous 7 days returns [WeekComparison.NotEnoughData] until both exist.
 */
object AnalyticsManager {

    const val RETENTION_CALENDAR_DAYS: Long = 90L

    fun oldestRetainedDate(today: LocalDate): LocalDate =
        today.minusDays(RETENTION_CALENDAR_DAYS - 1L)

    fun shouldSkipCleanupForClockChange(
        lastKnownWallClockMs: Long,
        currentWallClockMs: Long
    ): Boolean {
        if (lastKnownWallClockMs <= 0L) return false
        // Backward jump or large sudden jump (> 3 days) suggests manual clock change.
        val backwardJump = currentWallClockMs < lastKnownWallClockMs - 60_000L
        val largeForwardJump = currentWallClockMs - lastKnownWallClockMs > 3L * 24L * 60L * 60L * 1000L
        return backwardJump || largeForwardJump
    }

    fun summarizePeriod(
        records: List<DailyStats>,
        today: LocalDate,
        installDate: LocalDate,
        periodDays: Int
    ): PeriodSummary {
        val clampedPeriod = periodDays.coerceIn(1, RETENTION_CALENDAR_DAYS.toInt())
        val map = records.associateBy { it.date }

        val periodStart = today.minusDays((clampedPeriod - 1).toLong())
        val retentionStart = oldestRetainedDate(today)
        val effectiveInstall = if (installDate.isAfter(today)) today else installDate
        val effectiveStart = maxDate(maxDate(periodStart, effectiveInstall), retentionStart)

        val series = mutableListOf<DailyStats>()
        var cursor = effectiveStart
        while (!cursor.isAfter(today)) {
            val iso = cursor.toString()
            series.add(map[iso] ?: DailyStats(date = iso))
            cursor = cursor.plusDays(1)
        }

        val totalReels = series.sumOf { it.reelsCount }
        val totalActiveMs = series.sumOf { it.activeDurationMs }
        val totalSessionMs = series.sumOf { it.sessionDurationMs }
        val totalSessions = series.sumOf { it.sessionCount }
        val daysCount = series.size.coerceAtLeast(1)

        val highestDay = series
            .filter { it.reelsCount > 0 || it.sessionDurationMs > 0L }
            .maxByOrNull { it.reelsCount }

        val comparison = computeWeekComparison(map, today, effectiveInstall)

        return PeriodSummary(
            daysIncluded = series.size,
            dailySeries = series,
            totalReels = totalReels,
            totalActiveMs = totalActiveMs,
            totalSessionMs = totalSessionMs,
            totalSessions = totalSessions,
            averageReelsPerDay = totalReels.toDouble() / daysCount,
            averageActiveMsPerDay = totalActiveMs / daysCount,
            highestDay = highestDay,
            weekComparison = comparison
        )
    }

    fun computeWeekComparison(
        recordsByDate: Map<String, DailyStats>,
        today: LocalDate,
        installDate: LocalDate
    ): WeekComparison {
        val daysSinceInstallInclusive = ChronoUnit.DAYS.between(installDate, today) + 1L
        if (daysSinceInstallInclusive < 14L) {
            return WeekComparison.NotEnoughData
        }

        var last7 = 0
        for (i in 0..6) {
            val iso = today.minusDays(i.toLong()).toString()
            last7 += recordsByDate[iso]?.reelsCount ?: 0
        }

        var prev7 = 0
        for (i in 7..13) {
            val iso = today.minusDays(i.toLong()).toString()
            prev7 += recordsByDate[iso]?.reelsCount ?: 0
        }

        val delta = last7 - prev7
        val pct = if (prev7 > 0) ((delta.toDouble() / prev7) * 100.0).toInt() else null
        return WeekComparison.Ready(
            last7Reels = last7,
            previous7Reels = prev7,
            deltaReels = delta,
            percentChange = pct
        )
    }

    private fun maxDate(a: LocalDate, b: LocalDate): LocalDate = if (a.isAfter(b)) a else b
}
