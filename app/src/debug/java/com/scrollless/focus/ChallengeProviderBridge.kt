package com.scrollless.focus

import android.app.Activity
import android.content.Intent
import com.scrollless.database.AppDatabase
import com.scrollless.database.FocusState
import com.scrollless.puzzles.ui.PuzzleHostActivity

/**
 * DEBUG-ONLY ChallengeProvider routing to the real ScrollLess Puzzle Collection
 * ([PuzzleHostActivity] in Focus Lock mode). No fake Pass/Fail dialog remains.
 * Keeps `triggerLockNowForDebug` strictly in `src/debug/` for fast on-device testing.
 */
object ChallengeProviderBridge : ChallengeProvider {
    override val isRealChallengeAvailable: Boolean = true
    override val isDebugTestProvider: Boolean = true

    override fun startChallenge(
        difficulty: ChallengeDifficulty,
        attemptId: String,
        onResult: (attemptId: String, outcome: ChallengeOutcome) -> Unit
    ) {
        onResult(attemptId, ChallengeOutcome.CANCELLED_INTERRUPTED)
    }

    fun createChallengeIntent(
        activity: Activity,
        attemptId: String
    ): Intent {
        return Intent(activity, PuzzleHostActivity::class.java)
            .putExtra(PuzzleHostActivity.EXTRA_FOCUS_LOCK_MODE, true)
            .putExtra(PuzzleHostActivity.EXTRA_ATTEMPT_ID, attemptId)
    }

    /**
     * DEBUG-ONLY helper to enter FOCUS_LOCK immediately without watching 10 minutes of Reels.
     */
    suspend fun triggerLockNowForDebug(context: android.content.Context): FocusState {
        val dao = AppDatabase.getInstance(context.applicationContext).focusStateDao()
        val nowWall = System.currentTimeMillis()
        val nowElapsed = android.os.SystemClock.elapsedRealtime()
        return dao.update { current ->
            val enabled = FocusLockEngine.enableWithConsent(
                current = current,
                nowWallMs = nowWall,
                nowElapsedMs = nowElapsed,
                bootId = current.lastKnownBootIdentity,
                zone = java.time.ZoneId.systemDefault()
            )
            enabled.copy(
                activeTimeUsed = enabled.configuredAllowance,
                warningShown = true,
                graceRemaining = 0L,
                graceStartCheckpoint = 0L,
                currentState = FocusLockState.FOCUS_LOCK.name
            )
        }
    }
}
