package com.scrollless.tracking

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class TimeDelta(
    val activeMs: Long,
    val sessionMs: Long,
    val startWallMs: Long,
    val endWallMs: Long
)

/**
 * Pure Kotlin event-driven time accountant (Section 3.3).
 *
 * Rules:
 * - Session duration: total time in REELS_ACTIVE or PAUSED.
 * - Active scrolling duration: time in REELS_ACTIVE within [inactivityThresholdMs]
 *   of the last interaction.
 * - No ticking loop: call [flush], [onInteraction], [onPaused], or [onStopped] on events.
 * - Never adds negative time or credits the same interval twice.
 */
class TimeTracker(
    inactivityThresholdSec: Int = 30
) {
    private var inactivityThresholdMs: Long = clampThresholdMs(inactivityThresholdSec)

    private var isRunning: Boolean = false
    private var isPaused: Boolean = false

    private var lastCreditedElapsedMs: Long = 0L
    private var lastCreditedWallMs: Long = 0L
    private var activeCutoffElapsedMs: Long = 0L

    fun setInactivityThresholdSec(seconds: Int) {
        inactivityThresholdMs = clampThresholdMs(seconds)
    }

    fun getInactivityThresholdMs(): Long = inactivityThresholdMs

    /**
     * Enters or resumes active Reels tracking. Entering/resuming counts as an interaction.
     */
    fun onEnteredOrResumedReels(nowElapsedMs: Long, nowWallMs: Long): TimeDelta {
        val delta = if (isRunning) {
            flushInternal(nowElapsedMs, nowWallMs)
        } else {
            zeroDelta(nowWallMs)
        }
        isRunning = true
        isPaused = false
        lastCreditedElapsedMs = nowElapsedMs
        lastCreditedWallMs = nowWallMs
        activeCutoffElapsedMs = nowElapsedMs + inactivityThresholdMs
        return delta
    }

    /**
     * Called on each detected interaction (swipe or click) while in REELS_ACTIVE.
     * Flushes elapsed time up to now/cutoff first, then extends the cutoff.
     */
    fun onInteraction(nowElapsedMs: Long, nowWallMs: Long): TimeDelta {
        if (!isRunning || isPaused) return zeroDelta(nowWallMs)
        val delta = flushInternal(nowElapsedMs, nowWallMs)
        activeCutoffElapsedMs = nowElapsedMs + inactivityThresholdMs
        return delta
    }

    /**
     * Called when moving from REELS_ACTIVE to PAUSED (e.g., comments/share sheet opened).
     * Active time stops accruing while session time continues accruing.
     */
    fun onPaused(nowElapsedMs: Long, nowWallMs: Long): TimeDelta {
        if (!isRunning) return zeroDelta(nowWallMs)
        val delta = flushInternal(nowElapsedMs, nowWallMs)
        isPaused = true
        activeCutoffElapsedMs = nowElapsedMs
        return delta
    }

    /**
     * Flushes elapsed time without changing state (e.g., checkpoint on Reel count).
     */
    fun flush(nowElapsedMs: Long, nowWallMs: Long): TimeDelta {
        if (!isRunning) return zeroDelta(nowWallMs)
        return flushInternal(nowElapsedMs, nowWallMs)
    }

    /**
     * Stops timing completely (leaving Reels, screen off, or closing session).
     */
    fun onStopped(nowElapsedMs: Long, nowWallMs: Long): TimeDelta {
        if (!isRunning) return zeroDelta(nowWallMs)
        val delta = flushInternal(nowElapsedMs, nowWallMs)
        isRunning = false
        isPaused = false
        activeCutoffElapsedMs = 0L
        return delta
    }

    private fun flushInternal(nowElapsedMs: Long, nowWallMs: Long): TimeDelta {
        val prevElapsed = lastCreditedElapsedMs
        val prevWall = lastCreditedWallMs
        val safeNowElapsed = if (nowElapsedMs >= prevElapsed) nowElapsedMs else prevElapsed
        val sessionDelta = (safeNowElapsed - prevElapsed).coerceAtLeast(0L)

        val activeDelta = if (!isPaused) {
            val activeEnd = minOf(safeNowElapsed, activeCutoffElapsedMs)
            (activeEnd - prevElapsed).coerceAtLeast(0L)
        } else {
            0L
        }

        lastCreditedElapsedMs = safeNowElapsed
        lastCreditedWallMs = nowWallMs

        return TimeDelta(
            activeMs = activeDelta,
            sessionMs = sessionDelta,
            startWallMs = prevWall,
            endWallMs = nowWallMs
        )
    }

    private fun zeroDelta(nowWallMs: Long): TimeDelta = TimeDelta(0L, 0L, nowWallMs, nowWallMs)

    companion object {
        const val MIN_THRESHOLD_SEC = 15
        const val MAX_THRESHOLD_SEC = 180

        private fun clampThresholdMs(seconds: Int): Long =
            seconds.coerceIn(MIN_THRESHOLD_SEC, MAX_THRESHOLD_SEC) * 1_000L

        /**
         * Splits [durationMs] across local calendar midnight boundaries using [startWallMs]
         * and [endWallMs]. If wall clock moved backward or didn't advance, assigns all
         * duration safely to the date of [endWallMs] (Sections 3.3 & 3.4).
         */
        fun splitAcrossMidnights(
            startWallMs: Long,
            endWallMs: Long,
            durationMs: Long,
            zoneId: ZoneId
        ): List<Pair<LocalDate, Long>> {
            if (durationMs <= 0L) return emptyList()

            val endDate = Instant.ofEpochMilli(endWallMs).atZone(zoneId).toLocalDate()
            if (endWallMs <= startWallMs) {
                return listOf(endDate to durationMs)
            }

            val startDate = Instant.ofEpochMilli(startWallMs).atZone(zoneId).toLocalDate()
            if (startDate == endDate || endDate.isBefore(startDate)) {
                return listOf(endDate to durationMs)
            }

            val wallSpan = (endWallMs - startWallMs).toDouble()
            val segments = mutableListOf<Pair<LocalDate, Long>>()
            var cursorMs = startWallMs
            var cursorDate = startDate
            var allocated = 0L

            while (cursorDate.isBefore(endDate)) {
                val nextMidnightMs = cursorDate.plusDays(1)
                    .atStartOfDay(zoneId)
                    .toInstant()
                    .toEpochMilli()
                    .coerceAtMost(endWallMs)
                val segWall = (nextMidnightMs - cursorMs).coerceAtLeast(0L)
                val segDuration = ((segWall / wallSpan) * durationMs).toLong()
                    .coerceAtLeast(0L)
                    .coerceAtMost(durationMs - allocated)
                if (segDuration > 0L) {
                    segments.add(cursorDate to segDuration)
                    allocated += segDuration
                }
                cursorMs = nextMidnightMs
                cursorDate = cursorDate.plusDays(1)
            }

            val remainder = (durationMs - allocated).coerceAtLeast(0L)
            if (remainder > 0L) {
                segments.add(endDate to remainder)
            }
            return segments
        }
    }
}
