package com.scrollless.puzzles.mathchain

import com.scrollless.puzzles.core.PuzzleDifficulty
import com.scrollless.puzzles.core.PuzzleEngine
import com.scrollless.puzzles.core.PuzzleGame
import com.scrollless.puzzles.core.PuzzleOutcome
import com.scrollless.puzzles.core.PuzzlePhase
import com.scrollless.puzzles.core.PuzzleResult
import com.scrollless.puzzles.core.PuzzleTimer
import com.scrollless.tracking.Clock
import kotlin.random.Random

data class MathChainConfig(
    val difficulty: PuzzleDifficulty,
    val operationCount: Int,
    val allowDivision: Boolean,
    val stepIntervalMs: Long,
    val blankGapMs: Long = 300L,
    val answerTimeLimitMs: Long = 15_000L,
    val chainsRequired: Int = 2
) {
    val visibleStepMs: Long get() = (stepIntervalMs - blankGapMs).coerceAtLeast(400L)
    val totalStepsShown: Int get() = operationCount + 1 // starting number + N operations
    val totalPlaybackMs: Long get() = totalStepsShown * stepIntervalMs

    companion object {
        const val MIN_INTERMEDIATE: Int = 0
        const val MAX_INTERMEDIATE: Int = 200
        const val MIN_MUL_DIV: Int = 2
        const val MAX_MUL_DIV: Int = 5

        fun forDifficulty(difficulty: PuzzleDifficulty): MathChainConfig = when (difficulty) {
            PuzzleDifficulty.LOW_HIGH -> MathChainConfig(
                difficulty = difficulty,
                operationCount = 8,
                allowDivision = false,
                stepIntervalMs = 2_000L
            )
            PuzzleDifficulty.HIGH -> MathChainConfig(
                difficulty = difficulty,
                operationCount = 10,
                allowDivision = true,
                stepIntervalMs = 1_700L
            )
        }
    }
}

enum class MathOp(val symbol: String) {
    ADD("+"),
    SUB("−"),
    MUL("×"),
    DIV("÷")
}

data class MathStep(
    val label: String,
    val op: MathOp?,
    val operand: Int,
    val resultAfter: Int
)

data class MathChainRound(
    val startValue: Int,
    val steps: List<MathStep>,
    val finalAnswer: Int
)

enum class MathSubPhase {
    PLAYBACK,
    INPUT
}

sealed interface MathChainFeedback {
    data object Ignored : MathChainFeedback
    data class Correct(val chainsDone: Int, val totalChains: Int, val completed: Boolean) : MathChainFeedback
    data class Wrong(val entered: Int, val expected: Int) : MathChainFeedback
    data object Expired : MathChainFeedback
}

object MathChainGenerator {

    fun generateChain(config: MathChainConfig, rng: Random): MathChainRound {
        val start = rng.nextInt(12, 46)
        var current = start
        val steps = ArrayList<MathStep>(config.operationCount + 1)
        steps.add(MathStep(label = start.toString(), op = null, operand = start, resultAfter = start))

        val availableOps = if (config.allowDivision) {
            listOf(MathOp.ADD, MathOp.SUB, MathOp.MUL, MathOp.DIV)
        } else {
            listOf(MathOp.ADD, MathOp.SUB, MathOp.MUL)
        }

        for (i in 0 until config.operationCount) {
            val candidates = mutableListOf<Triple<MathOp, Int, Int>>() // (op, operand, nextVal)

            for (op in availableOps) {
                when (op) {
                    MathOp.ADD -> {
                        val maxAdd = (MathChainConfig.MAX_INTERMEDIATE - current).coerceAtMost(29)
                        if (maxAdd >= 3) {
                            val n = rng.nextInt(3, maxAdd + 1)
                            candidates.add(Triple(MathOp.ADD, n, current + n))
                        }
                    }
                    MathOp.SUB -> {
                        val maxSub = (current - MathChainConfig.MIN_INTERMEDIATE).coerceAtMost(29)
                        if (maxSub >= 3) {
                            val n = rng.nextInt(3, maxSub + 1)
                            candidates.add(Triple(MathOp.SUB, n, current - n))
                        }
                    }
                    MathOp.MUL -> {
                        val validFactors = (MathChainConfig.MIN_MUL_DIV..MathChainConfig.MAX_MUL_DIV).filter { f ->
                            current >= 2 && current * f <= MathChainConfig.MAX_INTERMEDIATE
                        }
                        if (validFactors.isNotEmpty()) {
                            val f = validFactors[rng.nextInt(validFactors.size)]
                            candidates.add(Triple(MathOp.MUL, f, current * f))
                        }
                    }
                    MathOp.DIV -> {
                        val validDivisors = (MathChainConfig.MIN_MUL_DIV..MathChainConfig.MAX_MUL_DIV).filter { d ->
                            current >= d && current % d == 0
                        }
                        if (validDivisors.isNotEmpty()) {
                            val d = validDivisors[rng.nextInt(validDivisors.size)]
                            candidates.add(Triple(MathOp.DIV, d, current / d))
                        }
                    }
                }
            }

            // Prefer variety over repeating the same op 3 times, while keeping division/mult present.
            val prevOp = steps.lastOrNull()?.op
            val varied = candidates.filter { it.first != prevOp }.ifEmpty { candidates }
            val chosen = varied[rng.nextInt(varied.size)]
            current = chosen.third
            steps.add(
                MathStep(
                    label = "${chosen.first.symbol}${chosen.second}",
                    op = chosen.first,
                    operand = chosen.second,
                    resultAfter = current
                )
            )
        }

        return MathChainRound(
            startValue = start,
            steps = steps,
            finalAnswer = current
        )
    }
}

/**
 * Pure Kotlin Math Chain engine implementing [PuzzleEngine].
 * Fixed monotonic step schedule with brief blank gaps between steps; no replay;
 * 15s fixed answer deadline; one wrong answer fails immediately.
 */
class MathChainEngine(
    override val attemptId: String,
    override val difficulty: PuzzleDifficulty,
    override val seed: Long,
    val config: MathChainConfig = MathChainConfig.forDifficulty(difficulty),
    private val clock: Clock
) : PuzzleEngine {

    override val game: PuzzleGame = PuzzleGame.MATH_CHAIN
    override var phase: PuzzlePhase = PuzzlePhase.INSTRUCTION
        private set

    var subPhase: MathSubPhase = MathSubPhase.PLAYBACK
        private set

    val chains: List<MathChainRound> = run {
        val rng = Random(seed)
        List(config.chainsRequired) { MathChainGenerator.generateChain(config, rng) }
    }

    var currentChainIndex: Int = 0
        private set
    var mistakes: Int = 0
        private set

    private var startElapsedMs: Long = 0L
    private var chainStartElapsedMs: Long = 0L
    private var answerTimer: PuzzleTimer = PuzzleTimer(clock, config.answerTimeLimitMs)
    private var result: PuzzleResult? = null

    fun currentChain(): MathChainRound = chains[currentChainIndex.coerceIn(0, chains.lastIndex)]

    override fun start(nowElapsedMs: Long) {
        if (phase != PuzzlePhase.INSTRUCTION) return
        phase = PuzzlePhase.PLAYING
        startElapsedMs = nowElapsedMs
        beginChainPlayback(nowElapsedMs)
    }

    private fun beginChainPlayback(nowElapsedMs: Long) {
        subPhase = MathSubPhase.PLAYBACK
        chainStartElapsedMs = nowElapsedMs
        answerTimer = PuzzleTimer(clock, config.answerTimeLimitMs)
    }

    /**
     * Returns the visible label during PLAYBACK, or null during the brief blank gap or INPUT.
     * Transitions automatically to INPUT once the full chain playback finishes.
     */
    fun updatePlaybackState(nowElapsedMs: Long): Pair<String?, Int> {
        if (phase != PuzzlePhase.PLAYING) return null to 0
        if (subPhase == MathSubPhase.INPUT) return null to currentChain().steps.size

        val elapsed = (nowElapsedMs - chainStartElapsedMs).coerceAtLeast(0L)
        if (elapsed >= config.totalPlaybackMs) {
            subPhase = MathSubPhase.INPUT
            answerTimer = PuzzleTimer(clock, config.answerTimeLimitMs).also { it.start(nowElapsedMs) }
            return null to currentChain().steps.size
        }

        val stepIdx = (elapsed / config.stepIntervalMs).toInt()
        val withinStep = elapsed % config.stepIntervalMs
        val chain = currentChain()
        val label = if (stepIdx in chain.steps.indices && withinStep < config.visibleStepMs) {
            chain.steps[stepIdx].label
        } else {
            null
        }
        return label to (stepIdx + 1).coerceIn(1, chain.steps.size)
    }

    fun remainingMs(nowElapsedMs: Long = clock.elapsedRealtimeMs()): Long {
        if (phase != PuzzlePhase.PLAYING) return config.answerTimeLimitMs
        if (subPhase == MathSubPhase.PLAYBACK) {
            updatePlaybackState(nowElapsedMs)
            if (subPhase == MathSubPhase.PLAYBACK) return config.answerTimeLimitMs
        }
        return answerTimer.remainingMs(nowElapsedMs)
    }

    override fun checkExpiry(nowElapsedMs: Long): PuzzleResult? {
        if (phase != PuzzlePhase.PLAYING) return result
        if (subPhase == MathSubPhase.PLAYBACK) {
            updatePlaybackState(nowElapsedMs)
            return null
        }
        if (answerTimer.isExpired(nowElapsedMs)) {
            return finish(PuzzleOutcome.FAILURE, nowElapsedMs)
        }
        return null
    }

    fun submitAnswer(value: Int, nowElapsedMs: Long): MathChainFeedback {
        if (phase != PuzzlePhase.PLAYING) return MathChainFeedback.Ignored
        if (subPhase == MathSubPhase.PLAYBACK) {
            updatePlaybackState(nowElapsedMs)
            if (subPhase == MathSubPhase.PLAYBACK) return MathChainFeedback.Ignored
        }
        if (answerTimer.isExpired(nowElapsedMs)) {
            finish(PuzzleOutcome.FAILURE, nowElapsedMs)
            return MathChainFeedback.Expired
        }

        val expected = currentChain().finalAnswer
        return if (value == expected) {
            val done = currentChainIndex + 1
            if (done >= config.chainsRequired) {
                finish(PuzzleOutcome.SUCCESS, nowElapsedMs)
                MathChainFeedback.Correct(done, config.chainsRequired, completed = true)
            } else {
                currentChainIndex += 1
                beginChainPlayback(nowElapsedMs)
                MathChainFeedback.Correct(done, config.chainsRequired, completed = false)
            }
        } else {
            mistakes += 1
            finish(PuzzleOutcome.FAILURE, nowElapsedMs)
            MathChainFeedback.Wrong(value, expected)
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
        val elapsed = if (startElapsedMs > 0L) (nowElapsedMs - startElapsedMs).coerceAtLeast(0L) else 0L
        val solved = if (outcome == PuzzleOutcome.SUCCESS) config.chainsRequired else currentChainIndex
        val terminal = PuzzleResult(
            attemptId = attemptId,
            game = game,
            difficulty = difficulty,
            seed = seed,
            outcome = outcome,
            elapsedMs = elapsed,
            mistakes = mistakes,
            progress = solved,
            goal = config.chainsRequired
        )
        result = terminal
        return terminal
    }
}
