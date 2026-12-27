package com.scrollless.puzzles.core

import com.scrollless.tracking.Clock

enum class PuzzleGame {
    NUMBER_HUNT,
    MATH_CHAIN,
    TRACK_THE_DOTS,
    N_BACK,
    STROOP_TRAP,
    PATH_MEMORY
}

/**
 * Puzzle Collection v7 has ONLY two levels:
 * - [LOW_HIGH]: first unlock (maps from ChallengeDifficulty.MODERATE)
 * - [HIGH]: second unlock (maps from ChallengeDifficulty.HARD)
 */
enum class PuzzleDifficulty {
    LOW_HIGH,
    HIGH;

    val displayName: String
        get() = when (this) {
            LOW_HIGH -> "Low-High"
            HIGH -> "High"
        }
}

enum class PuzzlePhase {
    INSTRUCTION,
    PLAYING,
    COMPLETED
}

enum class PuzzleOutcome {
    SUCCESS,
    FAILURE,
    CANCELLED_USER_LEFT,
    CANCELLED_INTERRUPTED
}

data class PuzzleResult(
    val attemptId: String,
    val game: PuzzleGame,
    val difficulty: PuzzleDifficulty,
    val seed: Long,
    val outcome: PuzzleOutcome,
    val elapsedMs: Long,
    val mistakes: Int,
    val progress: Int,
    val goal: Int
)

/**
 * Shared monotonic fixed-deadline timer using an injected [Clock].
 * Zero polling threads or duplicate timers.
 */
class PuzzleTimer(
    private val clock: Clock,
    val durationMs: Long
) {
    private var started: Boolean = false
    private var startElapsedMs: Long = 0L
    private var deadlineElapsedMs: Long = 0L

    fun start(nowElapsedMs: Long = clock.elapsedRealtimeMs()) {
        if (started) return
        started = true
        startElapsedMs = nowElapsedMs
        deadlineElapsedMs = nowElapsedMs + durationMs.coerceAtLeast(0L)
    }

    fun isStarted(): Boolean = started

    fun elapsedMs(nowElapsedMs: Long = clock.elapsedRealtimeMs()): Long {
        if (!started) return 0L
        return (nowElapsedMs - startElapsedMs).coerceAtLeast(0L)
    }

    fun remainingMs(nowElapsedMs: Long = clock.elapsedRealtimeMs()): Long {
        if (!started) return durationMs
        return (deadlineElapsedMs - nowElapsedMs).coerceAtLeast(0L)
    }

    fun isExpired(nowElapsedMs: Long = clock.elapsedRealtimeMs()): Boolean {
        if (!started) return false
        return nowElapsedMs >= deadlineElapsedMs
    }

    fun deadlineElapsedMs(): Long = deadlineElapsedMs
}

/**
 * Common pure-Kotlin engine contract for all ScrollLess v7 puzzles.
 * Puzzle engines never unlock apps or touch Android APIs directly.
 */
interface PuzzleEngine {
    val attemptId: String
    val game: PuzzleGame
    val difficulty: PuzzleDifficulty
    val seed: Long
    val phase: PuzzlePhase

    fun start(nowElapsedMs: Long)
    fun checkExpiry(nowElapsedMs: Long): PuzzleResult?
    fun cancel(reason: PuzzleOutcome, nowElapsedMs: Long): PuzzleResult
    fun terminalResult(): PuzzleResult?
}
