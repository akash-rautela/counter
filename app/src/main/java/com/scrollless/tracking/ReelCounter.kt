package com.scrollless.tracking

import com.scrollless.detection.DetectionSignatures

/**
 * Pure Kotlin Reel counter implementing Section 3.1 & Section 10 counting rules:
 * - A Reel counts once it stays on screen for at least [minDwellMs] (default 1s).
 * - Only one pending Reel candidate exists at a time; caller schedules one delayed callback.
 * - Never counts more than one Reel per [minCountIntervalMs] (default 1s).
 * - Deduplicates keys in memory only for the active session; discarded on [resetSession].
 */
class ReelCounter(
    private val minDwellMs: Long = DetectionSignatures.MIN_REEL_DWELL_MS,
    private val minCountIntervalMs: Long = DetectionSignatures.MIN_COUNT_INTERVAL_MS
) {
    private var pendingKey: String? = null
    private var pendingStartedElapsedMs: Long = 0L
    private var lastCountElapsedMs: Long = -minCountIntervalMs
    private val countedKeys = HashSet<String>()

    /**
     * Registers a new Reel candidate. Returns true if the caller should schedule
     * a single delayed confirmation callback for [minDwellMs] milliseconds.
     */
    fun onCandidateReel(reelKey: String, nowElapsedMs: Long): Boolean {
        if (reelKey in countedKeys) {
            cancelPending()
            return false
        }
        if (pendingKey == reelKey) {
            return false
        }
        pendingKey = reelKey
        pendingStartedElapsedMs = nowElapsedMs
        return true
    }

    /**
     * Called when the single delayed dwell callback fires.
     * Returns true ONLY if the same Reel is still pending, dwell elapsed, it has not
     * already been counted, and the 1-Reel-per-second safeguard is satisfied.
     */
    fun confirmPendingReel(reelKey: String, nowElapsedMs: Long): Boolean {
        if (pendingKey != reelKey) return false
        if (reelKey in countedKeys) {
            cancelPending()
            return false
        }
        val dwell = nowElapsedMs - pendingStartedElapsedMs
        if (dwell < minDwellMs) {
            return false
        }
        if (nowElapsedMs - lastCountElapsedMs < minCountIntervalMs) {
            return false
        }
        pendingKey = null
        pendingStartedElapsedMs = 0L
        lastCountElapsedMs = nowElapsedMs
        countedKeys.add(reelKey)
        return true
    }

    fun getPendingKey(): String? = pendingKey

    fun cancelPending() {
        pendingKey = null
        pendingStartedElapsedMs = 0L
    }

    fun resetSession() {
        cancelPending()
        countedKeys.clear()
        lastCountElapsedMs = -minCountIntervalMs
    }
}
