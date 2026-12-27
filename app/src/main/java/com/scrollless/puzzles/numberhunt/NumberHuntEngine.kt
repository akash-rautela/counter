package com.scrollless.puzzles.numberhunt

import com.scrollless.puzzles.core.PuzzleDifficulty
import com.scrollless.puzzles.core.PuzzleEngine
import com.scrollless.puzzles.core.PuzzleGame
import com.scrollless.puzzles.core.PuzzleOutcome
import com.scrollless.puzzles.core.PuzzlePhase
import com.scrollless.puzzles.core.PuzzleResult
import com.scrollless.puzzles.core.PuzzleTimer
import com.scrollless.tracking.Clock
import kotlin.math.hypot

sealed interface NumberHuntTapFeedback {
    data object Ignored : NumberHuntTapFeedback
    data class Correct(val value: Int, val nextTarget: Int, val completed: Boolean) : NumberHuntTapFeedback
    data class Wrong(val tappedValue: Int, val mistakes: Int, val maxMistakes: Int, val failed: Boolean) : NumberHuntTapFeedback
    data object Expired : NumberHuntTapFeedback
}

/**
 * Pure Kotlin Number Hunt game engine.
 *
 * Rules:
 * - Tap 1..N in ascending order among 70 numbers (1..70) on rotating concentric rings.
 * - Nearest rendered center within 20dp on ACTION_DOWN; one touch selects at most one number.
 * - Completed numbers and empty space do nothing.
 * - Tap at or after deadline expires as FAILURE (never produces SUCCESS after deadline).
 * - Guarantees at most one terminal result per attempt.
 */
class NumberHuntEngine(
    override val attemptId: String,
    override val difficulty: PuzzleDifficulty,
    override val seed: Long,
    val config: NumberHuntConfig,
    val layout: NumberHuntLayout,
    val rotationEnabled: Boolean,
    private val clock: Clock
) : PuzzleEngine {

    override val game: PuzzleGame = PuzzleGame.NUMBER_HUNT
    override var phase: PuzzlePhase = PuzzlePhase.INSTRUCTION
        private set

    val timer: PuzzleTimer = PuzzleTimer(clock, config.timeLimitMs)

    var nextTarget: Int = 1
        private set
    var mistakes: Int = 0
        private set
    private val completedValues = HashSet<Int>()
    private var result: PuzzleResult? = null

    fun isCompleted(value: Int): Boolean = value in completedValues

    override fun start(nowElapsedMs: Long) {
        if (phase != PuzzlePhase.INSTRUCTION) return
        phase = PuzzlePhase.PLAYING
        timer.start(nowElapsedMs)
    }

    fun elapsedGameplayMs(nowElapsedMs: Long = clock.elapsedRealtimeMs()): Long =
        timer.elapsedMs(nowElapsedMs)

    fun remainingMs(nowElapsedMs: Long = clock.elapsedRealtimeMs()): Long =
        timer.remainingMs(nowElapsedMs)

    override fun checkExpiry(nowElapsedMs: Long): PuzzleResult? {
        if (phase != PuzzlePhase.PLAYING) return result
        if (timer.isExpired(nowElapsedMs)) {
            return finish(PuzzleOutcome.FAILURE, nowElapsedMs)
        }
        return null
    }

    /**
     * Handles a touch in dp coordinates relative to the puzzle view's top-left corner.
     * Computes exact moving centers at `nowElapsedMs`.
     */
    fun onTapDp(xDp: Float, yDp: Float, nowElapsedMs: Long): NumberHuntTapFeedback {
        if (phase != PuzzlePhase.PLAYING) return NumberHuntTapFeedback.Ignored
        if (timer.isExpired(nowElapsedMs)) {
            finish(PuzzleOutcome.FAILURE, nowElapsedMs)
            return NumberHuntTapFeedback.Expired
        }

        val cx = layout.widthDp / 2f
        val cy = layout.heightDp / 2f
        val elapsed = timer.elapsedMs(nowElapsedMs)

        var nearest: NumberHuntNode? = null
        var nearestDist = NumberHuntConfig.TOUCH_RADIUS_DP + 0.001f

        for (node in layout.nodes) {
            val nx = node.xDpAt(cx, elapsed, config.rotationSpeedDegPerSec, rotationEnabled)
            val ny = node.yDpAt(cy, elapsed, config.rotationSpeedDegPerSec, rotationEnabled)
            val d = hypot(xDp - nx, yDp - ny)
            if (d <= NumberHuntConfig.TOUCH_RADIUS_DP && d < nearestDist) {
                nearestDist = d
                nearest = node
            }
        }

        val hit = nearest ?: return NumberHuntTapFeedback.Ignored
        if (hit.value in completedValues) return NumberHuntTapFeedback.Ignored

        return if (hit.value == nextTarget) {
            completedValues.add(hit.value)
            val reachedGoal = completedValues.size >= config.targetCount
            nextTarget += 1
            if (reachedGoal) {
                finish(PuzzleOutcome.SUCCESS, nowElapsedMs)
                NumberHuntTapFeedback.Correct(hit.value, nextTarget, completed = true)
            } else {
                NumberHuntTapFeedback.Correct(hit.value, nextTarget, completed = false)
            }
        } else {
            mistakes += 1
            val failed = mistakes >= config.maxMistakes
            if (failed) {
                finish(PuzzleOutcome.FAILURE, nowElapsedMs)
            }
            NumberHuntTapFeedback.Wrong(hit.value, mistakes, config.maxMistakes, failed)
        }
    }

    override fun cancel(reason: PuzzleOutcome, nowElapsedMs: Long): PuzzleResult {
        val safeReason = when (reason) {
            PuzzleOutcome.CANCELLED_USER_LEFT -> PuzzleOutcome.CANCELLED_USER_LEFT
            else -> PuzzleOutcome.CANCELLED_INTERRUPTED
        }
        return finish(safeReason, nowElapsedMs)
    }

    override fun terminalResult(): PuzzleResult? = result

    private fun finish(outcome: PuzzleOutcome, nowElapsedMs: Long): PuzzleResult {
        result?.let { return it }
        phase = PuzzlePhase.COMPLETED
        val terminal = PuzzleResult(
            attemptId = attemptId,
            game = game,
            difficulty = difficulty,
            seed = seed,
            outcome = outcome,
            elapsedMs = timer.elapsedMs(nowElapsedMs),
            mistakes = mistakes,
            progress = completedValues.size,
            goal = config.targetCount
        )
        result = terminal
        return terminal
    }
}
