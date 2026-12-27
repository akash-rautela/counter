package com.scrollless.focus

import com.scrollless.database.FocusState

enum class FocusLockState {
    NORMAL,
    WARNING,
    PENDING_LOCK,
    FOCUS_LOCK,
    PUZZLE_COOLDOWN,
    PUZZLE_ACTIVE,
    TEMPORARY_UNLOCK,
    EMERGENCY_UNLOCK,
    DAILY_LOCK;

    val isInstagramLocked: Boolean
        get() = this == FOCUS_LOCK ||
            this == PUZZLE_COOLDOWN ||
            this == PUZZLE_ACTIVE ||
            this == DAILY_LOCK

    companion object {
        fun fromName(raw: String?): FocusLockState =
            entries.firstOrNull { it.name == raw } ?: NORMAL
    }
}

data class FocusTickResult(
    val state: FocusState,
    val emitWarning: Boolean = false,
    val lockedNow: Boolean = false,
    val warningBannerText: String? = null
)

enum class ChallengeDifficulty {
    MODERATE,
    HARD
}

enum class ChallengeOutcome {
    SUCCESS,
    FAILURE,
    CANCELLED,
    CANCELLED_USER_LEFT,
    CANCELLED_INTERRUPTED
}

/**
 * Integration contract for the Focus Lock puzzle collection.
 */
interface ChallengeProvider {
    val isRealChallengeAvailable: Boolean
    val isDebugTestProvider: Boolean

    fun startChallenge(
        difficulty: ChallengeDifficulty,
        attemptId: String,
        onResult: (attemptId: String, outcome: ChallengeOutcome) -> Unit
    )
}
