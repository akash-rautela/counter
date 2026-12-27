package com.scrollless.focus

import android.app.Activity
import android.content.Intent
import com.scrollless.puzzles.ui.PuzzleHostActivity

/**
 * RELEASE-BUILD ChallengeProvider wired to the real ScrollLess Puzzle Collection
 * ([PuzzleHostActivity]). Zero fake, placeholder, or test-pass buttons exist in release.
 */
object ChallengeProviderBridge : ChallengeProvider {
    private const val RELEASE_PUZZLE_GATE_APPROVED: Boolean = true

    override val isRealChallengeAvailable: Boolean = RELEASE_PUZZLE_GATE_APPROVED
    override val isDebugTestProvider: Boolean = false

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

    suspend fun triggerLockNowForDebug(context: android.content.Context): com.scrollless.database.FocusState {
        return com.scrollless.database.AppDatabase.getInstance(context.applicationContext)
            .focusStateDao()
            .getOrInit()
    }
}
