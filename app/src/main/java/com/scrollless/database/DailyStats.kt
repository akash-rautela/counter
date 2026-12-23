package com.scrollless.database

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "daily_stats")
data class DailyStats(
    @PrimaryKey
    val date: String, // ISO yyyy-MM-dd (local calendar date)
    val reelsCount: Int = 0,
    val activeDurationMs: Long = 0L,
    val sessionDurationMs: Long = 0L,
    val sessionCount: Int = 0
)
