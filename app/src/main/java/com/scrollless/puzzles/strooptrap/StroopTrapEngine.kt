package com.scrollless.puzzles.strooptrap

import com.scrollless.puzzles.core.PuzzleDifficulty
import com.scrollless.puzzles.core.PuzzleEngine
import com.scrollless.puzzles.core.PuzzleGame
import com.scrollless.puzzles.core.PuzzleOutcome
import com.scrollless.puzzles.core.PuzzlePhase
import com.scrollless.puzzles.core.PuzzleResult
import com.scrollless.puzzles.core.PuzzleTimer
import com.scrollless.tracking.Clock
import kotlin.random.Random

data class StroopConfig(
    val difficulty: PuzzleDifficulty,
    val totalTrials: Int,
    val timePerTrialMs: Long,
    val switchIntervalRange: IntRange,
    val maxErrorsAllowed: Int = 2 // 3rd error fails
) {
    companion object {
        fun forDifficulty(difficulty: PuzzleDifficulty): StroopConfig = when (difficulty) {
            PuzzleDifficulty.LOW_HIGH -> StroopConfig(
                difficulty = difficulty,
                totalTrials = 25,
                timePerTrialMs = 2_500L,
                switchIntervalRange = 5..8
            )
            PuzzleDifficulty.HIGH -> StroopConfig(
                difficulty = difficulty,
                totalTrials = 35,
                timePerTrialMs = 1_800L,
                switchIntervalRange = 3..5
            )
        }
    }
}

enum class StroopColor(val label: String, val darkArgb: Int, val lightArgb: Int) {
    RED("RED", 0xFFFF5A5F.toInt(), 0xFFD92626.toInt()),
    BLUE("BLUE", 0xFF5B9BFF.toInt(), 0xFF1D4ED8.toInt()),
    GREEN("GREEN", 0xFF34D399.toInt(), 0xFF15803D.toInt()),
    AMBER("AMBER", 0xFFFBBF24.toInt(), 0xFFB45309.toInt())
}

enum class StroopRule(val cueText: String) {
    INK("INK"),
    WORD("WORD")
}

data class StroopTrial(
    val index: Int,
    val rule: StroopRule,
    val wordColor: StroopColor,
    val inkColor: StroopColor
) {
    val correctAnswer: StroopColor
        get() = when (rule) {
            StroopRule.INK -> inkColor
            StroopRule.WORD -> wordColor
        }
}

sealed interface StroopFeedback {
    data object Ignored : StroopFeedback
    data class Correct(val trialsDone: Int, val totalTrials: Int, val completed: Boolean) : StroopFeedback
    data class Wrong(val selected: StroopColor?, val expected: StroopColor, val errors: Int, val failed: Boolean) : StroopFeedback
}

object StroopGenerator {

    fun generateTrials(config: StroopConfig, rng: Random): List<StroopTrial> {
        val colors = StroopColor.entries
        var rule = if (rng.nextBoolean()) StroopRule.INK else StroopRule.WORD
        var trialsUntilSwitch = rng.nextInt(config.switchIntervalRange.first, config.switchIntervalRange.last + 1)
        val out = ArrayList<StroopTrial>(config.totalTrials)

        for (i in 0 until config.totalTrials) {
            if (i > 0 && trialsUntilSwitch <= 0) {
                rule = if (rule == StroopRule.INK) StroopRule.WORD else StroopRule.INK
                trialsUntilSwitch = rng.nextInt(config.switchIntervalRange.first, config.switchIntervalRange.last + 1)
            }
            val word = colors[rng.nextInt(colors.size)]
            // Make ~85% incongruent so the Stroop effect stays genuinely demanding.
            val ink = if (rng.nextInt(100) < 85) {
                val others = colors.filter { it != word }
                others[rng.nextInt(others.size)]
            } else {
                word
            }
            out.add(StroopTrial(i, rule, word, ink))
            trialsUntilSwitch -= 1
        }
        return out
    }
}

/**
 * Pure Kotlin Stroop Trap engine implementing [PuzzleEngine].
 * Fixed per-trial monotonic deadline; timeout counts as 1 error and advances (or fails).
 */
class StroopTrapEngine(
    override val attemptId: String,
    override val difficulty: PuzzleDifficulty,
    override val seed: Long,
    val config: StroopConfig = StroopConfig.forDifficulty(difficulty),
    private val clock: Clock
) : PuzzleEngine {

    override val game: PuzzleGame = PuzzleGame.STROOP_TRAP
    override var phase: PuzzlePhase = PuzzlePhase.INSTRUCTION
        private set

    val trials: List<StroopTrial> = StroopGenerator.generateTrials(config, Random(seed))

    var currentTrialIndex: Int = 0
        private set
    var errors: Int = 0
        private set

    private var startElapsedMs: Long = 0L
    private var trialTimer: PuzzleTimer = PuzzleTimer(clock, config.timePerTrialMs)
    private var result: PuzzleResult? = null

    fun currentTrial(): StroopTrial = trials[currentTrialIndex.coerceIn(0, trials.lastIndex)]

    override fun start(nowElapsedMs: Long) {
        if (phase != PuzzlePhase.INSTRUCTION) return
        phase = PuzzlePhase.PLAYING
        startElapsedMs = nowElapsedMs
        trialTimer = PuzzleTimer(clock, config.timePerTrialMs).also { it.start(nowElapsedMs) }
    }

    fun remainingMs(nowElapsedMs: Long = clock.elapsedRealtimeMs()): Long =
        trialTimer.remainingMs(nowElapsedMs)

    override fun checkExpiry(nowElapsedMs: Long): PuzzleResult? {
        if (phase != PuzzlePhase.PLAYING) return result
        if (trialTimer.isExpired(nowElapsedMs)) {
            onTrialError(selected = null, nowElapsedMs = nowElapsedMs)
            return result
        }
        return null
    }

    fun submitAnswer(color: StroopColor, nowElapsedMs: Long): StroopFeedback {
        if (phase != PuzzlePhase.PLAYING) return StroopFeedback.Ignored
        if (trialTimer.isExpired(nowElapsedMs)) {
            return onTrialError(selected = null, nowElapsedMs = nowElapsedMs)
        }
        val trial = currentTrial()
        return if (color == trial.correctAnswer) {
            val done = currentTrialIndex + 1
            if (done >= config.totalTrials) {
                finish(PuzzleOutcome.SUCCESS, nowElapsedMs)
                StroopFeedback.Correct(done, config.totalTrials, completed = true)
            } else {
                currentTrialIndex += 1
                trialTimer = PuzzleTimer(clock, config.timePerTrialMs).also { it.start(nowElapsedMs) }
                StroopFeedback.Correct(done, config.totalTrials, completed = false)
            }
        } else {
            onTrialError(selected = color, nowElapsedMs = nowElapsedMs)
        }
    }

    private fun onTrialError(selected: StroopColor?, nowElapsedMs: Long): StroopFeedback.Wrong {
        val expected = currentTrial().correctAnswer
        errors += 1
        val failed = errors > config.maxErrorsAllowed
        if (failed) {
            finish(PuzzleOutcome.FAILURE, nowElapsedMs)
        } else if (currentTrialIndex + 1 >= config.totalTrials) {
            finish(PuzzleOutcome.SUCCESS, nowElapsedMs)
        } else {
            currentTrialIndex += 1
            trialTimer = PuzzleTimer(clock, config.timePerTrialMs).also { it.start(nowElapsedMs) }
        }
        return StroopFeedback.Wrong(selected, expected, errors, failed)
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
        val elapsed = if (startElapsedMs > 0L) (nowElapsedMs - startElapsedMs).coerceAtLeast(0L) else 0L
        val progress = if (outcome == PuzzleOutcome.SUCCESS) config.totalTrials else currentTrialIndex
        val terminal = PuzzleResult(
            attemptId = attemptId,
            game = game,
            difficulty = difficulty,
            seed = seed,
            outcome = outcome,
            elapsedMs = elapsed,
            mistakes = errors,
            progress = progress,
            goal = config.totalTrials
        )
        result = terminal
        return terminal
    }
}
