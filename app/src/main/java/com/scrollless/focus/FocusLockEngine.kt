package com.scrollless.focus

import com.scrollless.database.FocusState
import com.scrollless.detection.DetectionSignatures
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID
import kotlin.math.min

/**
 * Pure Kotlin deterministic state machine for ScrollLess Focus Lock.
 *
 * No Android framework imports (unit-testable with injected clocks and time zones).
 * Strictly enforces:
 * - 4:00 AM -> 4:00 AM local cycle (separate from midnight usage history)
 * - 10..180 min allowance in 5-min steps (default 30 min)
 * - 5-min warning once per cycle (higher priority than Reality Checks)
 * - One-time 60s grace period via elapsedRealtime()
 * - 2 puzzle unlocks/cycle (10 min active Reels each; MODERATE then HARD)
 * - Progressive cooldown: min(failedAttempts * 30s, 300s)
 * - 1 emergency unlock/cycle (5 min active Reels)
 * - Conservative clock & reboot recovery (never fabricates usage or unearned resets)
 */
object FocusLockEngine {

    val TARGET_PACKAGES: Set<String> = DetectionSignatures.supportedPackages

    fun targetPackages(excludeYouTube: Boolean = false): Set<String> =
        if (excludeYouTube) {
            TARGET_PACKAGES - DetectionSignatures.YOUTUBE_PACKAGE
        } else {
            TARGET_PACKAGES
        }

    fun isTargetPackage(packageName: String?, excludeYouTube: Boolean = false): Boolean {
        if (excludeYouTube && packageName == DetectionSignatures.YOUTUBE_PACKAGE) {
            return false
        }
        return DetectionSignatures.isSupportedPackage(packageName)
    }

    fun displayNameForPackage(packageName: String?): String = when (packageName) {
        DetectionSignatures.INSTAGRAM_LITE_PACKAGE -> "Instagram Lite"
        DetectionSignatures.YOUTUBE_PACKAGE -> "YouTube"
        else -> "Instagram"
    }

    // Guard tolerances for clock manipulation & timezone shifts.
    const val CLOCK_BACKWARD_TOLERANCE_MS: Long = 60_000L
    const val FORWARD_JUMP_TOLERANCE_MS: Long = 5L * 60_000L
    const val MIN_CYCLE_LENGTH_MS: Long = 20L * 3600_000L // prevents duplicate resets on TZ shifts

    fun computeCooldownMs(failedAttempts: Int): Long {
        if (failedAttempts <= 0) return 0L
        return min(
            failedAttempts.toLong() * FocusState.COOLDOWN_STEP_MS,
            FocusState.MAX_COOLDOWN_MS
        )
    }

    fun computeCycleAnchorWallMs(wallMs: Long, zone: ZoneId): Long {
        val zdt = Instant.ofEpochMilli(wallMs).atZone(zone)
        val resetTime = LocalTime.of(FocusState.CYCLE_RESET_HOUR, 0)
        val resetDate = if (zdt.toLocalTime().isBefore(resetTime)) {
            zdt.toLocalDate().minusDays(1)
        } else {
            zdt.toLocalDate()
        }
        return ZonedDateTime.of(resetDate, resetTime, zone).toInstant().toEpochMilli()
    }

    fun computeNextResetWallMs(wallMs: Long, zone: ZoneId): Long {
        val zdt = Instant.ofEpochMilli(wallMs).atZone(zone)
        val resetTime = LocalTime.of(FocusState.CYCLE_RESET_HOUR, 0)
        val resetDate = if (zdt.toLocalTime().isBefore(resetTime)) {
            zdt.toLocalDate()
        } else {
            zdt.toLocalDate().plusDays(1)
        }
        return ZonedDateTime.of(resetDate, resetTime, zone).toInstant().toEpochMilli()
    }

    fun clampAllowanceMinutes(minutes: Int): Int {
        val clamped = minutes.coerceIn(
            FocusState.MIN_ALLOWANCE_MINUTES,
            FocusState.MAX_ALLOWANCE_MINUTES
        )
        return (clamped / FocusState.ALLOWANCE_STEP_MINUTES) * FocusState.ALLOWANCE_STEP_MINUTES
    }

    /**
     * Reconciles boot identity, elapsedRealtime, wall-clock jumps, timezone shifts,
     * cooldown timers, and 4:00 AM daily cycle rollover conservatively.
     */
    fun reconcileClockAndCycle(
        current: FocusState,
        nowWallMs: Long,
        nowElapsedMs: Long,
        bootId: Int,
        zone: ZoneId
    ): FocusState {
        val newAnchor = computeCycleAnchorWallMs(nowWallMs, zone)

        // First-ever initialization.
        if (current.cycleId == 0L) {
            return current.copy(
                cycleId = 1L,
                lastWallClockCheckpoint = nowWallMs,
                lastElapsedRealtimeCheckpoint = nowElapsedMs,
                lastKnownBootIdentity = bootId,
                lastAcceptedCycleAnchorWallMs = newAnchor,
                clockUnverified = false
            )
        }

        var s = current
        val rebootDetected = (bootId != -1 && s.lastKnownBootIdentity != -1 && bootId != s.lastKnownBootIdentity) ||
            (nowElapsedMs < s.lastElapsedRealtimeCheckpoint)

        if (rebootDetected) {
            // Never fabricate usage during downtime; never skip cooldown; grace is spent after reboot.
            var stateEnum = FocusLockState.fromName(s.currentState)
            var graceRem = s.graceRemaining
            var graceStart = s.graceStartCheckpoint
            var cooldownRem = s.cooldownRemaining
            var cooldownStart = s.cooldownStartCheckpoint
            var attemptId = s.activeAttemptId

            if (stateEnum == FocusLockState.PENDING_LOCK) {
                stateEnum = FocusLockState.FOCUS_LOCK
                graceRem = 0L
                graceStart = 0L
            }
            if (stateEnum == FocusLockState.PUZZLE_ACTIVE) {
                // Unexpected reboot during puzzle must NOT penalize failure count.
                attemptId = null
                stateEnum = lockedFallbackState(s)
            }
            if (stateEnum == FocusLockState.PUZZLE_COOLDOWN) {
                // After reboot, restart the full applicable cooldown.
                cooldownRem = computeCooldownMs(s.puzzleFailureCount)
                cooldownStart = nowElapsedMs
            }

            s = s.copy(
                currentState = stateEnum.name,
                graceRemaining = graceRem,
                graceStartCheckpoint = graceStart,
                cooldownRemaining = cooldownRem,
                cooldownStartCheckpoint = cooldownStart,
                activeAttemptId = attemptId,
                lastElapsedRealtimeCheckpoint = nowElapsedMs,
                lastKnownBootIdentity = bootId
            )
        } else {
            // Same boot: update cooldown elapsed progress strictly from elapsedRealtime.
            s = refreshCooldownSameBoot(s, nowElapsedMs)
        }

        // Check clock backwards.
        val clockMovedBack = nowWallMs + CLOCK_BACKWARD_TOLERANCE_MS < s.lastWallClockCheckpoint ||
            newAnchor + CLOCK_BACKWARD_TOLERANCE_MS < s.lastAcceptedCycleAnchorWallMs

        if (clockMovedBack) {
            return s.copy(
                clockUnverified = true,
                lastElapsedRealtimeCheckpoint = nowElapsedMs,
                lastKnownBootIdentity = bootId
            )
        }

        // Check suspicious forward wall-clock jump within the same boot.
        if (!rebootDetected && s.lastWallClockCheckpoint > 0L) {
            val wallDelta = nowWallMs - s.lastWallClockCheckpoint
            val elapsedDelta = (nowElapsedMs - s.lastElapsedRealtimeCheckpoint).coerceAtLeast(0L)
            if (wallDelta - elapsedDelta > FORWARD_JUMP_TOLERANCE_MS) {
                return s.copy(
                    clockUnverified = true,
                    lastWallClockCheckpoint = nowWallMs,
                    lastElapsedRealtimeCheckpoint = nowElapsedMs,
                    lastKnownBootIdentity = bootId
                )
            }
        }

        // Credible forward cycle boundary (at least MIN_CYCLE_LENGTH_MS after prior anchor
        // so timezone shifts can never trigger duplicate resets).
        val crossedBoundary = newAnchor >= s.lastAcceptedCycleAnchorWallMs + MIN_CYCLE_LENGTH_MS
        if (crossedBoundary) {
            return resetForNewCycle(s, newAnchor, nowWallMs, nowElapsedMs, bootId)
        }

        // Same cycle — update checkpoints cleanly without resetting.
        return s.copy(
            lastWallClockCheckpoint = maxOf(s.lastWallClockCheckpoint, nowWallMs),
            lastElapsedRealtimeCheckpoint = nowElapsedMs,
            lastKnownBootIdentity = bootId,
            clockUnverified = if (!rebootDetected && s.clockUnverified) {
                // Keep warning until a credible cycle boundary clears it.
                true
            } else {
                s.clockUnverified
            }
        )
    }

    private fun refreshCooldownSameBoot(s: FocusState, nowElapsedMs: Long): FocusState {
        if (FocusLockState.fromName(s.currentState) != FocusLockState.PUZZLE_COOLDOWN) {
            return s
        }
        val elapsed = (nowElapsedMs - s.cooldownStartCheckpoint).coerceAtLeast(0L)
        val remaining = (s.cooldownRemaining - elapsed).coerceAtLeast(0L)
        return if (remaining == 0L) {
            s.copy(
                currentState = lockedFallbackState(s).name,
                cooldownRemaining = 0L,
                cooldownStartCheckpoint = 0L
            )
        } else {
            s.copy(
                cooldownRemaining = remaining,
                cooldownStartCheckpoint = nowElapsedMs
            )
        }
    }

    private fun resetForNewCycle(
        s: FocusState,
        newAnchorWallMs: Long,
        nowWallMs: Long,
        nowElapsedMs: Long,
        bootId: Int
    ): FocusState {
        val nextAllowance = s.pendingAllowance ?: s.configuredAllowance
        val nextEnabled = s.pendingEnabledState ?: s.focusLockEnabled
        val nextSkipColor = s.pendingSkipColorGames ?: s.skipColorGamesEffective
        return s.copy(
            cycleId = s.cycleId + 1L,
            focusLockEnabled = nextEnabled,
            configuredAllowance = nextAllowance,
            pendingAllowance = null,
            pendingEnabledState = null,
            pendingTrackingState = null,
            skipColorGamesEffective = nextSkipColor,
            pendingSkipColorGames = null,
            activeTimeUsed = 0L,
            currentState = FocusLockState.NORMAL.name,
            warningShown = false,
            graceRemaining = FocusState.GRACE_DURATION_MS,
            graceStartCheckpoint = 0L,
            puzzleUnlocksUsed = 0,
            puzzleFailureCount = 0,
            activeAttemptId = null,
            cooldownRemaining = 0L,
            cooldownStartCheckpoint = 0L,
            lastRewardAttemptId = null,
            puzzleBudgetRemaining = 0L,
            emergencyBudgetRemaining = 0L,
            emergencyUsed = false,
            lastWallClockCheckpoint = nowWallMs,
            lastElapsedRealtimeCheckpoint = nowElapsedMs,
            lastKnownBootIdentity = bootId,
            lastAcceptedCycleAnchorWallMs = newAnchorWallMs,
            clockUnverified = false,
            overlayFallbackActive = false,
            savedGame = null,
            savedDifficulty = null,
            attemptPhase = null,
            lastAttemptSeed = null,
            lastCancelledReason = null
        )
    }

    /**
     * Advances active Reels consumption for `com.instagram.android` only.
     * Caller must NOT pass feed, stories, DMs, Explore, profile, inactive, screen-off,
     * paused, or other-app durations.
     */
    fun onActiveReelsTimeDelta(
        current: FocusState,
        deltaMs: Long,
        nowWallMs: Long,
        nowElapsedMs: Long,
        bootId: Int,
        zone: ZoneId
    ): FocusTickResult {
        var s = reconcileClockAndCycle(current, nowWallMs, nowElapsedMs, bootId, zone)
        if (!s.focusLockEnabled || s.consentVersion < FocusState.CURRENT_FOCUS_CONSENT_VERSION) {
            return FocusTickResult(state = s)
        }
        val safeDelta = deltaMs.coerceAtLeast(0L)
        if (safeDelta == 0L) return FocusTickResult(state = s)

        val stateEnum = FocusLockState.fromName(s.currentState)
        var emitWarning = false
        var lockedNow = false

        when (stateEnum) {
            FocusLockState.NORMAL, FocusLockState.WARNING -> {
                val newUsed = s.activeTimeUsed + safeDelta
                val remaining = (s.configuredAllowance - newUsed).coerceAtLeast(0L)
                var nextState = stateEnum
                var warnShown = s.warningShown
                var graceRem = s.graceRemaining
                var graceStart = s.graceStartCheckpoint

                if (remaining <= 0L) {
                    if (graceRem > 0L) {
                        nextState = FocusLockState.PENDING_LOCK
                        graceStart = nowElapsedMs
                    } else {
                        nextState = FocusLockState.FOCUS_LOCK
                        lockedNow = true
                    }
                } else if (remaining <= FocusState.WARNING_THRESHOLD_MS && !warnShown) {
                    warnShown = true
                    nextState = FocusLockState.WARNING
                    emitWarning = true
                }

                s = s.copy(
                    activeTimeUsed = newUsed,
                    currentState = nextState.name,
                    warningShown = warnShown,
                    graceRemaining = graceRem,
                    graceStartCheckpoint = graceStart
                )
            }

            FocusLockState.PENDING_LOCK -> {
                val newUsed = s.activeTimeUsed + safeDelta
                val graceElapsed = (nowElapsedMs - s.graceStartCheckpoint).coerceAtLeast(0L)
                if (s.graceRemaining <= 0L || graceElapsed >= s.graceRemaining) {
                    s = s.copy(
                        activeTimeUsed = newUsed,
                        currentState = FocusLockState.FOCUS_LOCK.name,
                        graceRemaining = 0L,
                        graceStartCheckpoint = 0L
                    )
                    lockedNow = true
                } else {
                    s = s.copy(
                        activeTimeUsed = newUsed,
                        graceRemaining = (s.graceRemaining - graceElapsed).coerceAtLeast(0L),
                        graceStartCheckpoint = nowElapsedMs
                    )
                }
            }

            FocusLockState.TEMPORARY_UNLOCK -> {
                val remaining = (s.puzzleBudgetRemaining - safeDelta).coerceAtLeast(0L)
                if (remaining == 0L) {
                    val target = lockedFallbackState(s)
                    s = s.copy(
                        puzzleBudgetRemaining = 0L,
                        currentState = target.name
                    )
                    lockedNow = true
                } else {
                    s = s.copy(puzzleBudgetRemaining = remaining)
                }
            }

            FocusLockState.EMERGENCY_UNLOCK -> {
                val remaining = (s.emergencyBudgetRemaining - safeDelta).coerceAtLeast(0L)
                if (remaining == 0L) {
                    val target = lockedFallbackState(s)
                    s = s.copy(
                        emergencyBudgetRemaining = 0L,
                        currentState = target.name
                    )
                    lockedNow = true
                } else {
                    s = s.copy(emergencyBudgetRemaining = remaining)
                }
            }

            FocusLockState.FOCUS_LOCK,
            FocusLockState.PUZZLE_COOLDOWN,
            FocusLockState.PUZZLE_ACTIVE,
            FocusLockState.DAILY_LOCK -> Unit
        }

        return FocusTickResult(
            state = s.copy(
                lastWallClockCheckpoint = maxOf(s.lastWallClockCheckpoint, nowWallMs),
                lastElapsedRealtimeCheckpoint = nowElapsedMs,
                lastKnownBootIdentity = bootId
            ),
            emitWarning = emitWarning,
            lockedNow = lockedNow
        )
    }

    /**
     * Ends the 60-second grace period immediately on a confirmed swipe or leaving Reels.
     */
    fun onGraceEndedEarly(current: FocusState, nowElapsedMs: Long): FocusState {
        if (!current.focusLockEnabled ||
            FocusLockState.fromName(current.currentState) != FocusLockState.PENDING_LOCK
        ) {
            return current
        }
        return current.copy(
            currentState = FocusLockState.FOCUS_LOCK.name,
            graceRemaining = 0L,
            graceStartCheckpoint = 0L,
            lastElapsedRealtimeCheckpoint = nowElapsedMs
        )
    }

    /**
     * Checks if the 60s grace period has expired (called from single delayed callback).
     */
    fun onGraceTimerFired(current: FocusState, nowElapsedMs: Long): FocusState {
        if (!current.focusLockEnabled ||
            FocusLockState.fromName(current.currentState) != FocusLockState.PENDING_LOCK
        ) {
            return current
        }
        val elapsed = (nowElapsedMs - current.graceStartCheckpoint).coerceAtLeast(0L)
        return if (current.graceRemaining <= 0L || elapsed >= current.graceRemaining) {
            current.copy(
                currentState = FocusLockState.FOCUS_LOCK.name,
                graceRemaining = 0L,
                graceStartCheckpoint = 0L,
                lastElapsedRealtimeCheckpoint = nowElapsedMs
            )
        } else {
            current
        }
    }

    fun canStartPuzzle(current: FocusState, nowElapsedMs: Long): Boolean {
        if (!current.focusLockEnabled) return false
        if (current.puzzleUnlocksUsed >= FocusState.MAX_PUZZLE_UNLOCKS_PER_CYCLE) return false
        if (current.activeAttemptId != null) return false
        val s = refreshCooldownSameBoot(current, nowElapsedMs)
        val stateEnum = FocusLockState.fromName(s.currentState)
        return stateEnum == FocusLockState.FOCUS_LOCK
    }

    fun nextPuzzleDifficulty(current: FocusState): ChallengeDifficulty =
        if (current.puzzleUnlocksUsed == 0) ChallengeDifficulty.MODERATE else ChallengeDifficulty.HARD

    /**
     * Starts a unique puzzle attempt. Returns null if ineligible or already active.
     */
    fun startPuzzleAttempt(
        current: FocusState,
        nowElapsedMs: Long,
        attemptId: String = UUID.randomUUID().toString()
    ): FocusState? {
        val refreshed = refreshCooldownSameBoot(current, nowElapsedMs)
        if (!canStartPuzzle(refreshed, nowElapsedMs)) return null
        return refreshed.copy(
            currentState = FocusLockState.PUZZLE_ACTIVE.name,
            activeAttemptId = attemptId,
            lastElapsedRealtimeCheckpoint = nowElapsedMs
        )
    }

    /**
     * Applies a ChallengeProvider result atomically and idempotently.
     * - SUCCESS grants exactly 10 min active Reels budget once per unique attemptId.
     * - FAILURE increments failure count and sets progressive cooldown capped at 300s.
     * - CANCELLED never consumes an unlock or increments failure count.
     */
    fun onChallengeResult(
        current: FocusState,
        attemptId: String,
        outcome: ChallengeOutcome,
        nowElapsedMs: Long
    ): FocusState {
        if (attemptId.isBlank()) return current
        if (current.lastRewardAttemptId == attemptId) return current
        if (current.activeAttemptId != attemptId) return current
        if (FocusLockState.fromName(current.currentState) != FocusLockState.PUZZLE_ACTIVE) return current

        return when (outcome) {
            ChallengeOutcome.SUCCESS -> {
                if (current.puzzleUnlocksUsed >= FocusState.MAX_PUZZLE_UNLOCKS_PER_CYCLE) {
                    return current.copy(
                        activeAttemptId = null,
                        attemptPhase = "COMPLETED",
                        currentState = FocusLockState.DAILY_LOCK.name
                    )
                }
                current.copy(
                    puzzleUnlocksUsed = current.puzzleUnlocksUsed + 1,
                    puzzleFailureCount = 0,
                    cooldownRemaining = 0L,
                    cooldownStartCheckpoint = 0L,
                    activeAttemptId = null,
                    lastRewardAttemptId = attemptId,
                    puzzleBudgetRemaining = FocusState.PUZZLE_REWARD_MS,
                    currentState = FocusLockState.TEMPORARY_UNLOCK.name,
                    previousGame = current.savedGame ?: current.previousGame,
                    savedGame = null,
                    savedDifficulty = null,
                    attemptPhase = "COMPLETED",
                    lastCancelledReason = null,
                    lastElapsedRealtimeCheckpoint = nowElapsedMs
                )
            }

            ChallengeOutcome.FAILURE -> {
                val failures = current.puzzleFailureCount + 1
                val cooldown = computeCooldownMs(failures)
                current.copy(
                    puzzleFailureCount = failures,
                    cooldownRemaining = cooldown,
                    cooldownStartCheckpoint = nowElapsedMs,
                    activeAttemptId = null,
                    currentState = FocusLockState.PUZZLE_COOLDOWN.name,
                    previousGame = current.savedGame ?: current.previousGame,
                    savedGame = null,
                    savedDifficulty = null,
                    attemptPhase = "COMPLETED",
                    lastCancelledReason = null,
                    lastElapsedRealtimeCheckpoint = nowElapsedMs
                )
            }

            ChallengeOutcome.CANCELLED_USER_LEFT -> {
                // v6 Section 4: flat 30-second wait, does NOT increment failure counter,
                // keeps any longer active cooldown, and retains savedGame / savedDifficulty!
                val remainingExisting = if (current.cooldownRemaining > 0L && current.cooldownStartCheckpoint > 0L) {
                    val elapsed = (nowElapsedMs - current.cooldownStartCheckpoint).coerceAtLeast(0L)
                    (current.cooldownRemaining - elapsed).coerceAtLeast(0L)
                } else {
                    0L
                }
                val nextCooldown = maxOf(remainingExisting, FocusState.USER_LEFT_COOLDOWN_MS)
                current.copy(
                    activeAttemptId = null,
                    cooldownRemaining = nextCooldown,
                    cooldownStartCheckpoint = nowElapsedMs,
                    currentState = FocusLockState.PUZZLE_COOLDOWN.name,
                    attemptPhase = "COMPLETED",
                    lastCancelledReason = "USER_LEFT",
                    lastElapsedRealtimeCheckpoint = nowElapsedMs
                )
            }

            ChallengeOutcome.CANCELLED,
            ChallengeOutcome.CANCELLED_INTERRUPTED -> {
                // Zero wait, zero failure penalty, retains savedGame / savedDifficulty!
                current.copy(
                    activeAttemptId = null,
                    currentState = lockedFallbackState(current).name,
                    attemptPhase = "COMPLETED",
                    lastCancelledReason = "INTERRUPTED",
                    lastElapsedRealtimeCheckpoint = nowElapsedMs
                )
            }
        }
    }

    /**
     * Grants one-time 5-minute emergency active Reels budget without resetting daily allowance
     * or puzzle unlocks. Works from FOCUS_LOCK, PUZZLE_COOLDOWN, or DAILY_LOCK.
     */
    fun confirmEmergencyAccess(current: FocusState, nowElapsedMs: Long): FocusState {
        if (!current.focusLockEnabled || current.emergencyUsed) return current
        val stateEnum = FocusLockState.fromName(current.currentState)
        if (stateEnum != FocusLockState.FOCUS_LOCK &&
            stateEnum != FocusLockState.PUZZLE_COOLDOWN &&
            stateEnum != FocusLockState.DAILY_LOCK
        ) {
            return current
        }
        return current.copy(
            emergencyUsed = true,
            emergencyBudgetRemaining = FocusState.EMERGENCY_REWARD_MS,
            activeAttemptId = null,
            cooldownRemaining = 0L,
            cooldownStartCheckpoint = 0L,
            currentState = FocusLockState.EMERGENCY_UNLOCK.name,
            lastElapsedRealtimeCheckpoint = nowElapsedMs
        )
    }

    /**
     * Handles unexpected process death during an active puzzle without penalizing failure count.
     */
    fun cancelInterruptedAttempt(current: FocusState): FocusState {
        if (current.activeAttemptId == null &&
            FocusLockState.fromName(current.currentState) != FocusLockState.PUZZLE_ACTIVE
        ) {
            return current
        }
        return current.copy(
            activeAttemptId = null,
            currentState = lockedFallbackState(current).name
        )
    }

    /**
     * Updates allowance per Section 17:
     * - Lower allowance applies immediately.
     * - Higher allowance is deferred to the next 4:00 AM reset.
     */
    fun requestAllowanceChange(
        current: FocusState,
        newMinutes: Int,
        nowElapsedMs: Long
    ): FocusState {
        val newAllowanceMs = clampAllowanceMinutes(newMinutes) * 60_000L
        return if (newAllowanceMs <= current.configuredAllowance) {
            var s = current.copy(
                configuredAllowance = newAllowanceMs,
                pendingAllowance = null
            )
            val stateEnum = FocusLockState.fromName(s.currentState)
            if (s.focusLockEnabled &&
                (stateEnum == FocusLockState.NORMAL || stateEnum == FocusLockState.WARNING)
            ) {
                val remaining = (newAllowanceMs - s.activeTimeUsed).coerceAtLeast(0L)
                if (remaining <= 0L) {
                    s = s.copy(
                        currentState = if (s.graceRemaining > 0L) {
                            FocusLockState.PENDING_LOCK.name
                        } else {
                            FocusLockState.FOCUS_LOCK.name
                        },
                        graceStartCheckpoint = if (s.graceRemaining > 0L) nowElapsedMs else 0L
                    )
                } else if (remaining <= FocusState.WARNING_THRESHOLD_MS) {
                    s = s.copy(currentState = FocusLockState.WARNING.name)
                }
            }
            s
        } else {
            current.copy(pendingAllowance = newAllowanceMs)
        }
    }

    /**
     * Turning Focus Lock OFF applies at the next 4:00 AM reset (consent withdrawal is immediate).
     */
    fun requestDisableAtNextReset(current: FocusState): FocusState {
        if (!current.focusLockEnabled) return current
        return current.copy(pendingEnabledState = false)
    }

    fun requestDisableTrackingAtNextReset(current: FocusState): FocusState {
        if (!current.focusLockEnabled) return current
        return current.copy(pendingTrackingState = false)
    }

    fun requestSkipColorGamesChange(current: FocusState, skip: Boolean): FocusState {
        // Per v7 Section 9: applies from the next 4:00 AM reset.
        if (skip == current.skipColorGamesEffective) {
            return current.copy(pendingSkipColorGames = null)
        }
        return current.copy(pendingSkipColorGames = skip)
    }

    fun cancelPendingChanges(current: FocusState): FocusState {
        return current.copy(
            pendingAllowance = null,
            pendingEnabledState = null,
            pendingTrackingState = null,
            pendingSkipColorGames = null
        )
    }

    fun enableWithConsent(
        current: FocusState,
        nowWallMs: Long,
        nowElapsedMs: Long,
        bootId: Int,
        zone: ZoneId
    ): FocusState {
        val anchor = if (current.lastAcceptedCycleAnchorWallMs > 0L) {
            current.lastAcceptedCycleAnchorWallMs
        } else {
            computeCycleAnchorWallMs(nowWallMs, zone)
        }
        return current.copy(
            cycleId = if (current.cycleId == 0L) 1L else current.cycleId,
            focusLockEnabled = true,
            consentVersion = FocusState.CURRENT_FOCUS_CONSENT_VERSION,
            consentTimestamp = nowWallMs,
            pendingEnabledState = null,
            lastWallClockCheckpoint = maxOf(current.lastWallClockCheckpoint, nowWallMs),
            lastElapsedRealtimeCheckpoint = nowElapsedMs,
            lastKnownBootIdentity = bootId,
            lastAcceptedCycleAnchorWallMs = anchor
        )
    }

    /**
     * Section 5 & 17: Withdrawing consent disables Focus Lock IMMEDIATELY,
     * removes restrictions, and cancels pending changes/attempts.
     */
    fun withdrawConsentImmediately(current: FocusState): FocusState {
        return current.copy(
            focusLockEnabled = false,
            consentVersion = 0,
            consentTimestamp = 0L,
            pendingAllowance = null,
            pendingEnabledState = null,
            pendingTrackingState = null,
            activeAttemptId = null,
            cooldownRemaining = 0L,
            cooldownStartCheckpoint = 0L,
            puzzleBudgetRemaining = 0L,
            emergencyBudgetRemaining = 0L,
            currentState = FocusLockState.NORMAL.name,
            overlayFallbackActive = false
        )
    }

    fun lockedFallbackState(s: FocusState): FocusLockState {
        return if (s.puzzleUnlocksUsed >= FocusState.MAX_PUZZLE_UNLOCKS_PER_CYCLE) {
            FocusLockState.DAILY_LOCK
        } else {
            FocusLockState.FOCUS_LOCK
        }
    }
}
