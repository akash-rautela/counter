package com.scrollless.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface StatsDao {

    @Query("SELECT * FROM daily_stats WHERE date = :date LIMIT 1")
    suspend fun getByDate(date: String): DailyStats?

    @Query("SELECT * FROM daily_stats WHERE date = :date LIMIT 1")
    fun observeByDate(date: String): Flow<DailyStats?>

    @Query("SELECT * FROM daily_stats WHERE date >= :fromDate AND date <= :toDate ORDER BY date ASC")
    suspend fun getRange(fromDate: String, toDate: String): List<DailyStats>

    @Query("SELECT * FROM daily_stats WHERE date >= :fromDate AND date <= :toDate ORDER BY date ASC")
    fun observeRange(fromDate: String, toDate: String): Flow<List<DailyStats>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(stats: DailyStats)

    @Query(
        """
        UPDATE daily_stats
        SET reelsCount = reelsCount + :reelsDelta,
            activeDurationMs = activeDurationMs + :activeDeltaMs,
            sessionDurationMs = sessionDurationMs + :sessionDeltaMs,
            sessionCount = sessionCount + :sessionCountDelta
        WHERE date = :date
        """
    )
    suspend fun incrementFields(
        date: String,
        reelsDelta: Int,
        activeDeltaMs: Long,
        sessionDeltaMs: Long,
        sessionCountDelta: Int
    )

    /**
     * Atomically adds deltas to [date], creating the row if absent.
     * Never overwrites existing values if the system clock/timezone moves back.
     */
    @Transaction
    suspend fun addDelta(
        date: String,
        reelsDelta: Int = 0,
        activeDeltaMs: Long = 0L,
        sessionDeltaMs: Long = 0L,
        sessionCountDelta: Int = 0
    ): DailyStats {
        insertIfAbsent(DailyStats(date = date))
        val safeReels = reelsDelta.coerceAtLeast(0)
        val safeActive = activeDeltaMs.coerceAtLeast(0L)
        val safeSession = sessionDeltaMs.coerceAtLeast(0L)
        val safeSessionCount = sessionCountDelta.coerceAtLeast(0)
        if (safeReels > 0 || safeActive > 0L || safeSession > 0L || safeSessionCount > 0) {
            incrementFields(date, safeReels, safeActive, safeSession, safeSessionCount)
        }
        return getByDate(date) ?: DailyStats(date = date)
    }

    @Query("DELETE FROM daily_stats WHERE date < :oldestAllowedDate")
    suspend fun deleteOlderThan(oldestAllowedDate: String): Int

    @Query("DELETE FROM daily_stats")
    suspend fun clearAll()
}
