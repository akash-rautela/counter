package com.scrollless.ui

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

object Formatters {

    private val shortDateFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
    private val weekdayFormatter = DateTimeFormatter.ofPattern("EEE", Locale.getDefault())

    fun formatDuration(durationMs: Long): String {
        val totalSeconds = (durationMs / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return when {
            hours > 0L -> "${hours}h ${minutes}m"
            minutes > 0L -> "${minutes}m ${seconds}s"
            else -> "${seconds}s"
        }
    }

    fun formatDurationCompact(durationMs: Long): String {
        val totalSeconds = (durationMs / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        return when {
            hours > 0L -> "${hours}h ${minutes}m"
            minutes > 0L -> "${minutes}m"
            else -> "${totalSeconds}s"
        }
    }

    fun formatAverage(value: Double): String = String.format(Locale.getDefault(), "%.1f", value)

    fun formatShortDate(isoDate: String): String {
        return try {
            LocalDate.parse(isoDate).format(shortDateFormatter)
        } catch (_: Exception) {
            isoDate
        }
    }

    fun formatDayAxisLabel(isoDate: String, totalDays: Int): String {
        return try {
            val date = LocalDate.parse(isoDate)
            if (totalDays <= 7) {
                date.format(weekdayFormatter)
            } else {
                date.dayOfMonth.toString()
            }
        } catch (_: Exception) {
            isoDate.takeLast(2)
        }
    }
}
