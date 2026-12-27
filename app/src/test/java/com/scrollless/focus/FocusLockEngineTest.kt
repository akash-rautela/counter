package com.scrollless.focus

import com.scrollless.database.FocusState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class FocusLockEngineTest {

    private val zone: ZoneId = ZoneId.of("Asia/Kolkata")
    private val baseWallMs: Long = ZonedDateTime.of(2026, 12, 28, 10, 0, 0, 0, zone)
        .toInstant().toEpochMilli()
    private val baseElapsedMs: Long = 100_000L
    private val boot1: Int = 42
    private val boot2: Int = 43

    private fun enabledState(allowanceMinutes: Int = 30): FocusState {
        val raw = FocusState(
            configuredAllowance = allowanceMinutes * 60_000L
        )
        return FocusLockEngine.enableWithConsent(raw, baseWallMs, baseElapsedMs, boot1, zone)
    }

    @Test
    fun warningAppearsOnceAtFiveMinutesRemaining() {
        var s = enabledState(allowanceMinutes = 30)

        // 24 min used (6 min left) -> no warning yet.
        val r1 = FocusLockEngine.onActiveReelsTimeDelta(
            s, 24 * 60_000L, baseWallMs + 24 * 60_000L, baseElapsedMs + 24 * 60_000L, boot1, zone
        )
        s = r1.state
        assertFalse(r1.emitWarning)
        assertEquals(FocusLockState.NORMAL.name, s.currentState)

        // +1 min (25 min used, 5 min left) -> WARNING fires ONCE!
        val r2 = FocusLockEngine.onActiveReelsTimeDelta(
            s, 1 * 60_000L, baseWallMs + 25 * 60_000L, baseElapsedMs + 25 * 60_000L, boot1, zone
        )
        s = r2.state
        assertTrue(r2.emitWarning)
        assertTrue(s.warningShown)
        assertEquals(FocusLockState.WARNING.name, s.currentState)

        // +1 min (26 min used, 4 min left) -> must NOT warn again.
        val r3 = FocusLockEngine.onActiveReelsTimeDelta(
            s, 1 * 60_000L, baseWallMs + 26 * 60_000L, baseElapsedMs + 26 * 60_000L, boot1, zone
        )
        assertFalse(r3.emitWarning)
    }

    @Test
    fun gracePeriodStartsOnceAndEndsOnSwipeTimerOrReboot() {
        var s = enabledState(allowanceMinutes = 10)

        // Exhaust 10 min -> enters PENDING_LOCK with 60s grace.
        val exhausted = FocusLockEngine.onActiveReelsTimeDelta(
            s, 10 * 60_000L, baseWallMs + 10 * 60_000L, baseElapsedMs + 10 * 60_000L, boot1, zone
        )
        s = exhausted.state
        assertEquals(FocusLockState.PENDING_LOCK.name, s.currentState)
        assertEquals(FocusState.GRACE_DURATION_MS, s.graceRemaining)
        assertFalse(FocusLockState.fromName(s.currentState).isInstagramLocked)

        // Early exit / swipe ends grace immediately -> FOCUS_LOCK.
        val afterSwipe = FocusLockEngine.onGraceEndedEarly(s, baseElapsedMs + 10 * 60_000L + 5_000L)
        assertEquals(FocusLockState.FOCUS_LOCK.name, afterSwipe.currentState)
        assertEquals(0L, afterSwipe.graceRemaining)
        assertTrue(FocusLockState.fromName(afterSwipe.currentState).isInstagramLocked)

        // Timer expiry path also locks after 60s.
        val expired = FocusLockEngine.onGraceTimerFired(s, baseElapsedMs + 10 * 60_000L + 60_000L)
        assertEquals(FocusLockState.FOCUS_LOCK.name, expired.currentState)
        assertEquals(0L, expired.graceRemaining)

        // Reboot during PENDING_LOCK treats grace as already spent.
        val afterReboot = FocusLockEngine.reconcileClockAndCycle(
            s, baseWallMs + 12 * 60_000L, 5_000L, boot2, zone
        )
        assertEquals(FocusLockState.FOCUS_LOCK.name, afterReboot.currentState)
        assertEquals(0L, afterReboot.graceRemaining)
    }

    @Test
    fun cooldownIsProgressiveAndCappedAt300Seconds() {
        assertEquals(30_000L, FocusLockEngine.computeCooldownMs(1))
        assertEquals(60_000L, FocusLockEngine.computeCooldownMs(2))
        assertEquals(90_000L, FocusLockEngine.computeCooldownMs(3))
        assertEquals(120_000L, FocusLockEngine.computeCooldownMs(4))
        assertEquals(150_000L, FocusLockEngine.computeCooldownMs(5))
        assertEquals(300_000L, FocusLockEngine.computeCooldownMs(10))
        assertEquals(300_000L, FocusLockEngine.computeCooldownMs(25))
    }

    @Test
    fun puzzleFailureCooldownSurvivesProcessDeathAndRestartsOnReboot() {
        var s = enabledState(10).copy(
            currentState = FocusLockState.FOCUS_LOCK.name,
            activeTimeUsed = 10 * 60_000L,
            graceRemaining = 0L
        )

        val attempt1 = FocusLockEngine.startPuzzleAttempt(s, baseElapsedMs, "a1")!!
        val fail1 = FocusLockEngine.onChallengeResult(attempt1, "a1", ChallengeOutcome.FAILURE, baseElapsedMs + 2_000L)
        assertEquals(1, fail1.puzzleFailureCount)
        assertEquals(30_000L, fail1.cooldownRemaining)
        assertEquals(FocusLockState.PUZZLE_COOLDOWN.name, fail1.currentState)

        // Same boot after 10s -> 20s remaining (cannot skip cooldown on process death).
        val midCooldown = FocusLockEngine.reconcileClockAndCycle(
            fail1, baseWallMs + 12_000L, baseElapsedMs + 12_000L, boot1, zone
        )
        assertEquals(FocusLockState.PUZZLE_COOLDOWN.name, midCooldown.currentState)
        assertEquals(20_000L, midCooldown.cooldownRemaining)

        // Reboot restarts the FULL 30s cooldown.
        val afterReboot = FocusLockEngine.reconcileClockAndCycle(
            midCooldown, baseWallMs + 20_000L, 5_000L, boot2, zone
        )
        assertEquals(FocusLockState.PUZZLE_COOLDOWN.name, afterReboot.currentState)
        assertEquals(30_000L, afterReboot.cooldownRemaining)

        // Waiting full cooldown in same boot unlocks retry.
        val cooldownDone = FocusLockEngine.reconcileClockAndCycle(
            afterReboot, baseWallMs + 50_000L, 35_000L, boot2, zone
        )
        assertEquals(FocusLockState.FOCUS_LOCK.name, cooldownDone.currentState)
        assertEquals(0L, cooldownDone.cooldownRemaining)
    }

    @Test
    fun cancelledOrInterruptedAttemptNeverConsumesUnlockOrIncrementsFailures() {
        val s = enabledState(10).copy(
            currentState = FocusLockState.FOCUS_LOCK.name,
            activeTimeUsed = 10 * 60_000L,
            graceRemaining = 0L
        )

        val started = FocusLockEngine.startPuzzleAttempt(s, baseElapsedMs, "c1")!!
        val cancelled = FocusLockEngine.onChallengeResult(started, "c1", ChallengeOutcome.CANCELLED, baseElapsedMs + 5_000L)
        assertEquals(0, cancelled.puzzleUnlocksUsed)
        assertEquals(0, cancelled.puzzleFailureCount)
        assertNull(cancelled.activeAttemptId)
        assertEquals(FocusLockState.FOCUS_LOCK.name, cancelled.currentState)

        // Unexpected process death / reboot during active challenge -> no failure penalty.
        val started2 = FocusLockEngine.startPuzzleAttempt(cancelled, baseElapsedMs + 6_000L, "c2")!!
        val interrupted = FocusLockEngine.cancelInterruptedAttempt(started2)
        assertEquals(0, interrupted.puzzleUnlocksUsed)
        assertEquals(0, interrupted.puzzleFailureCount)
        assertNull(interrupted.activeAttemptId)
        assertEquals(FocusLockState.FOCUS_LOCK.name, interrupted.currentState)
    }

    @Test
    fun puzzleRewardsAreExactIdempotentProgressiveAndLockAtTwo() {
        var s = enabledState(10).copy(
            currentState = FocusLockState.FOCUS_LOCK.name,
            activeTimeUsed = 10 * 60_000L,
            graceRemaining = 0L,
            puzzleFailureCount = 3
        )

        // First puzzle is MODERATE.
        assertEquals(ChallengeDifficulty.MODERATE, FocusLockEngine.nextPuzzleDifficulty(s))
        val p1Start = FocusLockEngine.startPuzzleAttempt(s, baseElapsedMs, "p1")!!
        s = FocusLockEngine.onChallengeResult(p1Start, "p1", ChallengeOutcome.SUCCESS, baseElapsedMs + 1_000L)
        assertEquals(1, s.puzzleUnlocksUsed)
        assertEquals(0, s.puzzleFailureCount) // success resets failures
        assertEquals(FocusState.PUZZLE_REWARD_MS, s.puzzleBudgetRemaining)
        assertEquals(FocusLockState.TEMPORARY_UNLOCK.name, s.currentState)

        // Duplicate success callback must NOT grant duplicate reward.
        val dup = FocusLockEngine.onChallengeResult(s, "p1", ChallengeOutcome.SUCCESS, baseElapsedMs + 1_500L)
        assertEquals(1, dup.puzzleUnlocksUsed)
        assertEquals(FocusState.PUZZLE_REWARD_MS, dup.puzzleBudgetRemaining)

        // Consume all 10 min active Reels -> locks back into FOCUS_LOCK (second puzzle still available).
        val r1 = FocusLockEngine.onActiveReelsTimeDelta(
            s, 10 * 60_000L, baseWallMs + 10 * 60_000L, baseElapsedMs + 10 * 60_000L, boot1, zone
        )
        s = r1.state
        assertTrue(r1.lockedNow)
        assertEquals(FocusLockState.FOCUS_LOCK.name, s.currentState)

        // Second puzzle is HARD.
        assertEquals(ChallengeDifficulty.HARD, FocusLockEngine.nextPuzzleDifficulty(s))
        val p2Start = FocusLockEngine.startPuzzleAttempt(s, baseElapsedMs + 11 * 60_000L, "p2")!!
        s = FocusLockEngine.onChallengeResult(p2Start, "p2", ChallengeOutcome.SUCCESS, baseElapsedMs + 12 * 60_000L)
        assertEquals(2, s.puzzleUnlocksUsed)
        assertEquals(FocusLockState.TEMPORARY_UNLOCK.name, s.currentState)

        // Exhaust second 10 min -> DAILY_LOCK (no 3rd puzzle allowed!).
        val r2 = FocusLockEngine.onActiveReelsTimeDelta(
            s, 10 * 60_000L, baseWallMs + 22 * 60_000L, baseElapsedMs + 22 * 60_000L, boot1, zone
        )
        s = r2.state
        assertEquals(FocusLockState.DAILY_LOCK.name, s.currentState)
        assertNull(FocusLockEngine.startPuzzleAttempt(s, baseElapsedMs + 23 * 60_000L, "p3"))
    }

    @Test
    fun emergencyAccessGrantsFiveMinutesOnceEvenFromDailyLock() {
        var s = enabledState(10).copy(
            currentState = FocusLockState.DAILY_LOCK.name,
            activeTimeUsed = 10 * 60_000L,
            puzzleUnlocksUsed = 2,
            graceRemaining = 0L
        )

        s = FocusLockEngine.confirmEmergencyAccess(s, baseElapsedMs)
        assertTrue(s.emergencyUsed)
        assertEquals(FocusState.EMERGENCY_REWARD_MS, s.emergencyBudgetRemaining)
        assertEquals(FocusLockState.EMERGENCY_UNLOCK.name, s.currentState)
        assertEquals(2, s.puzzleUnlocksUsed) // never restores puzzles

        // Consume 5 min active Reels -> returns to DAILY_LOCK.
        val done = FocusLockEngine.onActiveReelsTimeDelta(
            s, 5 * 60_000L, baseWallMs + 5 * 60_000L, baseElapsedMs + 5 * 60_000L, boot1, zone
        )
        s = done.state
        assertEquals(FocusLockState.DAILY_LOCK.name, s.currentState)
        assertEquals(0L, s.emergencyBudgetRemaining)

        // Second emergency attempt in same cycle is ignored.
        val retry = FocusLockEngine.confirmEmergencyAccess(s, baseElapsedMs + 6 * 60_000L)
        assertEquals(FocusLockState.DAILY_LOCK.name, retry.currentState)
        assertEquals(0L, retry.emergencyBudgetRemaining)
    }

    @Test
    fun dailyResetAt4AmRestoresAllowancesAndAppliesPendingSettings() {
        var s = enabledState(30).copy(
            currentState = FocusLockState.DAILY_LOCK.name,
            activeTimeUsed = 30 * 60_000L,
            puzzleUnlocksUsed = 2,
            puzzleFailureCount = 4,
            emergencyUsed = true,
            warningShown = true,
            graceRemaining = 0L,
            pendingAllowance = 45 * 60_000L,
            pendingEnabledState = false
        )

        // 19 hours later = next day 5:00 AM (real elapsed time matches wall clock!).
        val delta = 19L * 3600_000L
        val reset = FocusLockEngine.reconcileClockAndCycle(
            s, baseWallMs + delta, baseElapsedMs + delta, boot1, zone
        )
        assertEquals(2L, reset.cycleId)
        assertEquals(0L, reset.activeTimeUsed)
        assertEquals(0, reset.puzzleUnlocksUsed)
        assertEquals(0, reset.puzzleFailureCount)
        assertFalse(reset.emergencyUsed)
        assertFalse(reset.warningShown)
        assertEquals(FocusState.GRACE_DURATION_MS, reset.graceRemaining)
        assertEquals(45 * 60_000L, reset.configuredAllowance)
        assertFalse(reset.focusLockEnabled)
        assertEquals(FocusLockState.NORMAL.name, reset.currentState)
        assertNull(reset.pendingAllowance)
    }

    @Test
    fun clockBackwardOrForwardJumpNeverGrantsUnearnedReset() {
        val locked = enabledState(10).copy(
            currentState = FocusLockState.DAILY_LOCK.name,
            activeTimeUsed = 10 * 60_000L,
            puzzleUnlocksUsed = 2,
            emergencyUsed = true,
            graceRemaining = 0L
        )

        // Clock moved BACKWARDS by 2 days -> must NOT restore rewards or reset cycle.
        val back = FocusLockEngine.reconcileClockAndCycle(
            locked, baseWallMs - 48L * 3600_000L, baseElapsedMs + 60_000L, boot1, zone
        )
        assertEquals(1L, back.cycleId)
        assertEquals(FocusLockState.DAILY_LOCK.name, back.currentState)
        assertTrue(back.emergencyUsed)
        assertTrue(back.clockUnverified)

        // Clock jumped FORWARDS by 2 days while elapsed only moved 1 min -> must NOT grant reset!
        val fwd = FocusLockEngine.reconcileClockAndCycle(
            locked, baseWallMs + 48L * 3600_000L, baseElapsedMs + 60_000L, boot1, zone
        )
        assertEquals(1L, fwd.cycleId)
        assertEquals(FocusLockState.DAILY_LOCK.name, fwd.currentState)
        assertTrue(fwd.emergencyUsed)
        assertTrue(fwd.clockUnverified)
    }

    @Test
    fun settingsChangesAndConsentWithdrawalFollowSection17() {
        var s = enabledState(30)

        // Higher allowance defers to next reset.
        s = FocusLockEngine.requestAllowanceChange(s, 60, baseElapsedMs)
        assertEquals(30 * 60_000L, s.configuredAllowance)
        assertEquals(60 * 60_000L, s.pendingAllowance)

        // Lower allowance applies immediately.
        s = FocusLockEngine.requestAllowanceChange(s, 20, baseElapsedMs)
        assertEquals(20 * 60_000L, s.configuredAllowance)
        assertNull(s.pendingAllowance)

        // Turning Focus Lock off defers.
        s = FocusLockEngine.requestDisableAtNextReset(s)
        assertTrue(s.focusLockEnabled)
        assertEquals(false, s.pendingEnabledState)

        // Withdrawing consent disables IMMEDIATELY.
        s = FocusLockEngine.withdrawConsentImmediately(s)
        assertFalse(s.focusLockEnabled)
        assertEquals(0, s.consentVersion)
        assertEquals(FocusLockState.NORMAL.name, s.currentState)
        assertNull(s.pendingEnabledState)
    }

    @Test
    fun timezoneChangeDoesNotTriggerDuplicateReset() {
        val s = enabledState(30)
        // Switching timezone only 2 hours later (even if local clock crosses 4 AM) must NOT reset!
        val tokyo = ZoneId.of("Asia/Tokyo")
        val shiftedWall = baseWallMs + 2L * 3600_000L
        val shiftedElapsed = baseElapsedMs + 2L * 3600_000L
        val result = FocusLockEngine.reconcileClockAndCycle(s, shiftedWall, shiftedElapsed, boot1, tokyo)
        assertEquals(1L, result.cycleId)
        assertNotNull(result.lastAcceptedCycleAnchorWallMs)
    }

    @Test
    fun userLeftVsInterruptedCancellationCooldownAndSavedDrawRules() {
        val base = enabledState(10).copy(
            currentState = FocusLockState.FOCUS_LOCK.name,
            activeTimeUsed = 10 * 60_000L,
            graceRemaining = 0L,
            savedGame = "PATH_MEMORY",
            savedDifficulty = "HIGH"
        )

        // USER_LEFT starts a flat 30s wait, does NOT increment failure count, and preserves saved draw.
        val a1 = FocusLockEngine.startPuzzleAttempt(base, baseElapsedMs, "u1")!!
        val userLeft = FocusLockEngine.onChallengeResult(a1, "u1", ChallengeOutcome.CANCELLED_USER_LEFT, baseElapsedMs + 2_000L)
        assertEquals(0, userLeft.puzzleFailureCount)
        assertEquals(FocusState.USER_LEFT_COOLDOWN_MS, userLeft.cooldownRemaining)
        assertEquals(FocusLockState.PUZZLE_COOLDOWN.name, userLeft.currentState)
        assertEquals("PATH_MEMORY", userLeft.savedGame)
        assertEquals("HIGH", userLeft.savedDifficulty)
        assertEquals("USER_LEFT", userLeft.lastCancelledReason)

        // Existing LONGER cooldown is preserved when USER_LEFT occurs.
        val longerCooldownState = userLeft.copy(
            currentState = FocusLockState.PUZZLE_ACTIVE.name,
            activeAttemptId = "u2",
            cooldownRemaining = 120_000L,
            cooldownStartCheckpoint = baseElapsedMs + 2_000L
        )
        val afterLeft = FocusLockEngine.onChallengeResult(longerCooldownState, "u2", ChallengeOutcome.CANCELLED_USER_LEFT, baseElapsedMs + 12_000L)
        assertEquals(110_000L, afterLeft.cooldownRemaining)

        // INTERRUPTED gives 0s wait, zero failure penalty, and preserves saved draw.
        val a3 = FocusLockEngine.startPuzzleAttempt(base, baseElapsedMs, "i1")!!
        val interrupted = FocusLockEngine.onChallengeResult(a3, "i1", ChallengeOutcome.CANCELLED_INTERRUPTED, baseElapsedMs + 2_000L)
        assertEquals(0, interrupted.puzzleFailureCount)
        assertEquals(0L, interrupted.cooldownRemaining)
        assertEquals(FocusLockState.FOCUS_LOCK.name, interrupted.currentState)
        assertEquals("PATH_MEMORY", interrupted.savedGame)
        assertEquals("HIGH", interrupted.savedDifficulty)
        assertEquals("INTERRUPTED", interrupted.lastCancelledReason)

        // SUCCESS clears savedGame/savedDifficulty and stores previousGame.
        val a4 = FocusLockEngine.startPuzzleAttempt(interrupted, baseElapsedMs + 3_000L, "s1")!!
        val won = FocusLockEngine.onChallengeResult(a4, "s1", ChallengeOutcome.SUCCESS, baseElapsedMs + 10_000L)
        assertNull(won.savedGame)
        assertNull(won.savedDifficulty)
        assertEquals("PATH_MEMORY", won.previousGame)
    }

    @Test
    fun targetsAllThreeSupportedAppsAndExcludesOtherApps() {
        assertTrue(FocusLockEngine.isTargetPackage("com.instagram.android"))
        assertTrue(FocusLockEngine.isTargetPackage("com.instagram.lite"))
        assertTrue(FocusLockEngine.isTargetPackage("com.google.android.youtube"))
        assertFalse(FocusLockEngine.isTargetPackage("net.one97.paytm"))
        assertFalse(FocusLockEngine.isTargetPackage("com.google.android.apps.nbu.paisa.user"))
        assertFalse(FocusLockEngine.isTargetPackage("com.android.settings"))
        assertFalse(FocusLockEngine.isTargetPackage(null))

        assertEquals("Instagram", FocusLockEngine.displayNameForPackage("com.instagram.android"))
        assertEquals("Instagram Lite", FocusLockEngine.displayNameForPackage("com.instagram.lite"))
        assertEquals("YouTube", FocusLockEngine.displayNameForPackage("com.google.android.youtube"))

        // When "Exclude YouTube from lock" is enabled, only Instagram & Instagram Lite are locked.
        assertTrue(FocusLockEngine.isTargetPackage("com.instagram.android", excludeYouTube = true))
        assertTrue(FocusLockEngine.isTargetPackage("com.instagram.lite", excludeYouTube = true))
        assertFalse(FocusLockEngine.isTargetPackage("com.google.android.youtube", excludeYouTube = true))
        assertEquals(
            setOf("com.instagram.android", "com.instagram.lite"),
            FocusLockEngine.targetPackages(excludeYouTube = true)
        )
    }
}
