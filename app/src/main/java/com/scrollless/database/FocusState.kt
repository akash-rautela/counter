package com.scrollless.database

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Single-row source of truth for Focus Lock (id = 1).
 * Kept strictly separate from `daily_stats` so clearing usage history never resets Focus Lock.
 */
@Entity(tableName = "focus_state")
data class FocusState(
    @PrimaryKey
    val id: Int = SINGLE_ROW_ID,

    // Monotonic 4:00 AM - 4:00 AM cycle identifier (never decrements when clock moves back).
    val cycleId: Long = 0L,

    // Feature toggle & separate consent record (disabled by default until explicit consent).
    val focusLockEnabled: Boolean = false,
    val consentVersion: Int = 0,
    val consentTimestamp: Long = 0L,

    // Allowance in milliseconds (default 30 min; range 10..180 min in 5-min increments).
    val configuredAllowance: Long = DEFAULT_ALLOWANCE_MS,
    val pendingAllowance: Long? = null,
    val pendingEnabledState: Boolean? = null,
    val pendingTrackingState: Boolean? = null,

    // Active Reels/Shorts time consumed in the current 4 AM cycle (ms).
    val activeTimeUsed: Long = 0L,

    // Persisted FocusLockState enum name.
    val currentState: String = "NORMAL",

    // Warning & 60s grace period (once per cycle).
    val warningShown: Boolean = false,
    val graceRemaining: Long = GRACE_DURATION_MS,
    val graceStartCheckpoint: Long = 0L,

    // Puzzle unlocks & progressive cooldown (max 2 unlocks/cycle; cooldown capped at 300s).
    val puzzleUnlocksUsed: Int = 0,
    val puzzleFailureCount: Int = 0,
    val activeAttemptId: String? = null,
    val cooldownRemaining: Long = 0L,
    val cooldownStartCheckpoint: Long = 0L,
    val lastRewardAttemptId: String? = null,

    // Reward budgets (ACTIVE REELS/SHORTS TIME in ms, never ordinary clock timers).
    val puzzleBudgetRemaining: Long = 0L,
    val emergencyBudgetRemaining: Long = 0L,
    val emergencyUsed: Boolean = false,

    // Clock / reboot verification checkpoints.
    val lastWallClockCheckpoint: Long = 0L,
    val lastElapsedRealtimeCheckpoint: Long = 0L,
    val lastKnownBootIdentity: Int = -1,
    val lastAcceptedCycleAnchorWallMs: Long = 0L,
    val clockUnverified: Boolean = false,
    val overlayFallbackActive: Boolean = false,

    // v3 (Puzzle Collection v6/v7): persisted draw & attempt audit metadata.
    // savedGame / savedDifficulty survive cancellation, process death, and reboot until
    // SUCCESS, FAILURE, or the 4:00 AM reset. Every new attempt receives a NEW attemptId & seed.
    val savedGame: String? = null,
    val savedDifficulty: String? = null,
    val previousGame: String? = null,
    val attemptPhase: String? = null,
    val lastAttemptSeed: Long? = null,
    val lastCancelledReason: String? = null,

    // v4 (Puzzle Collection v7): "Skip colour games" applies from the next 4:00 AM reset.
    val skipColorGamesEffective: Boolean = false,
    val pendingSkipColorGames: Boolean? = null
) {
    companion object {
        const val SINGLE_ROW_ID: Int = 1
        const val CURRENT_FOCUS_CONSENT_VERSION: Int = 1

        const val MIN_ALLOWANCE_MINUTES: Int = 10
        const val MAX_ALLOWANCE_MINUTES: Int = 180
        const val ALLOWANCE_STEP_MINUTES: Int = 5
        const val DEFAULT_ALLOWANCE_MINUTES: Int = 30
        const val DEFAULT_ALLOWANCE_MS: Long = DEFAULT_ALLOWANCE_MINUTES * 60_000L

        const val WARNING_THRESHOLD_MS: Long = 5L * 60_000L
        const val GRACE_DURATION_MS: Long = 60_000L
        const val MAX_PUZZLE_UNLOCKS_PER_CYCLE: Int = 2
        const val PUZZLE_REWARD_MS: Long = 10L * 60_000L
        const val EMERGENCY_REWARD_MS: Long = 5L * 60_000L
        const val COOLDOWN_STEP_MS: Long = 30_000L
        const val USER_LEFT_COOLDOWN_MS: Long = 30_000L
        const val MAX_COOLDOWN_MS: Long = 300_000L
        const val CYCLE_RESET_HOUR: Int = 4
    }
}
