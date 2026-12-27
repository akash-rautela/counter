package com.scrollless.puzzles.nback

import com.scrollless.puzzles.core.PuzzleDifficulty
import com.scrollless.puzzles.core.PuzzleEngine
import com.scrollless.puzzles.core.PuzzleGame
import com.scrollless.puzzles.core.PuzzleOutcome
import com.scrollless.puzzles.core.PuzzlePhase
import com.scrollless.puzzles.core.PuzzleResult
import com.scrollless.tracking.Clock
import kotlin.random.Random

data class NBackConfig(
    val difficulty: PuzzleDifficulty,
    val n: Int,
    val totalLetters: Int = 30,
    val intervalMs: Long = 2_200L,
    val blankGapMs: Long = 250L,
    val exactMatches: Int = 9,
    val maxErrorsAllowed: Int // e.g. 3 -> 4th error fails
) {
    val visibleMs: Long get() = (intervalMs - blankGapMs).coerceAtLeast(400L)
    val totalDurationMs: Long get() = totalLetters * intervalMs

    companion object {
        val ALPHABET: List<Char> = listOf('B', 'F', 'H', 'J', 'K', 'L', 'M', 'Q', 'R', 'T', 'X', 'Z')

        fun forDifficulty(difficulty: PuzzleDifficulty): NBackConfig = when (difficulty) {
            PuzzleDifficulty.LOW_HIGH -> NBackConfig(difficulty, n = 2, maxErrorsAllowed = 3)
            PuzzleDifficulty.HIGH -> NBackConfig(difficulty, n = 3, maxErrorsAllowed = 4)
        }
    }
}

sealed interface NBackTapFeedback {
    data object Ignored : NBackTapFeedback
    data class HitMatch(val index: Int, val hits: Int, val totalMatches: Int) : NBackTapFeedback
    data class FalseAlarm(val index: Int, val errors: Int, val maxErrorsAllowed: Int, val failed: Boolean) : NBackTapFeedback
}

object NBackGenerator {

    /**
     * Generates a deterministic 30-letter sequence with EXACTLY [config.exactMatches] N-back matches,
     * plus deliberate near-miss traps (repeats at offset N-1 or N+1 that are NOT N-back matches).
     */
    fun generateSequence(config: NBackConfig, rng: Random): List<Char> {
        val len = config.totalLetters
        val n = config.n
        val alpha = NBackConfig.ALPHABET

        val eligibleMatchPositions = (n until len).toList().shuffled(rng)
        val matchPositions = eligibleMatchPositions.take(config.exactMatches).toSet()

        val nonMatchPositions = (n until len).filter { it !in matchPositions }.shuffled(rng)
        val trapPositions = nonMatchPositions.take(6).toSet()

        val out = CharArray(len)
        for (i in 0 until len) {
            if (i < n) {
                // Keep initial window varied.
                val avoid = if (i > 0) setOf(out[i - 1]) else emptySet()
                val pool = alpha.filter { it !in avoid }
                out[i] = pool[rng.nextInt(pool.size)]
            } else if (i in matchPositions) {
                out[i] = out[i - n]
            } else {
                val forbidden = out[i - n]
                val trapCandidate: Char? = if (i in trapPositions) {
                    val candidates = mutableListOf<Char>()
                    if (i - (n - 1) >= 0 && n - 1 > 0 && out[i - (n - 1)] != forbidden) {
                        candidates.add(out[i - (n - 1)])
                    }
                    if (i - (n + 1) >= 0 && out[i - (n + 1)] != forbidden) {
                        candidates.add(out[i - (n + 1)])
                    }
                    if (candidates.isNotEmpty()) candidates[rng.nextInt(candidates.size)] else null
                } else {
                    null
                }
                if (trapCandidate != null) {
                    out[i] = trapCandidate
                } else {
                    val pool = alpha.filter { it != forbidden && it != out[i - 1] }
                    out[i] = pool[rng.nextInt(pool.size)]
                }
            }
        }
        return out.toList()
    }
}

/**
 * Pure Kotlin N-Back engine implementing [PuzzleEngine].
 * Evaluates missed matches monotonically as each interval completes; max 1 response per letter.
 */
class NBackEngine(
    override val attemptId: String,
    override val difficulty: PuzzleDifficulty,
    override val seed: Long,
    val config: NBackConfig = NBackConfig.forDifficulty(difficulty),
    private val clock: Clock
) : PuzzleEngine {

    override val game: PuzzleGame = PuzzleGame.N_BACK
    override var phase: PuzzlePhase = PuzzlePhase.INSTRUCTION
        private set

    val letters: List<Char> = NBackGenerator.generateSequence(config, Random(seed))
    val matchIndices: Set<Int> = letters.indices.filter { i ->
        i >= config.n && letters[i] == letters[i - config.n]
    }.toSet()

    private val responded = BooleanArray(letters.size)
    private val gradedMiss = BooleanArray(letters.size)

    var currentIndex: Int = 0
        private set
    var hits: Int = 0
        private set
    var errors: Int = 0
        private set

    private var startElapsedMs: Long = 0L
    private var result: PuzzleResult? = null

    override fun start(nowElapsedMs: Long) {
        if (phase != PuzzlePhase.INSTRUCTION) return
        phase = PuzzlePhase.PLAYING
        startElapsedMs = nowElapsedMs
    }

    /**
     * Advances letter index and grades any passed un-responded match indices as missed errors.
     * Returns visible letter (or null during blank gap / finished) and 1-based position.
     */
    fun updateState(nowElapsedMs: Long): Pair<Char?, Int> {
        if (phase != PuzzlePhase.PLAYING) return null to letters.size
        val elapsed = (nowElapsedMs - startElapsedMs).coerceAtLeast(0L)
        val rawIdx = (elapsed / config.intervalMs).toInt()
        val passedUpTo = rawIdx.coerceAtMost(letters.size)

        // Grade every index strictly before rawIdx that was a match with no response.
        for (i in 0 until passedUpTo) {
            if (!gradedMiss[i] && i in matchIndices && !responded[i]) {
                gradedMiss[i] = true
                errors += 1
                if (errors > config.maxErrorsAllowed) {
                    finish(PuzzleOutcome.FAILURE, nowElapsedMs)
                    return null to (i + 1)
                }
            }
        }

        if (rawIdx >= letters.size) {
            finish(PuzzleOutcome.SUCCESS, nowElapsedMs)
            return null to letters.size
        }

        currentIndex = rawIdx
        val withinInterval = elapsed % config.intervalMs
        val visible = if (withinInterval < config.visibleMs) letters[rawIdx] else null
        return visible to (rawIdx + 1)
    }

    fun remainingMs(nowElapsedMs: Long = clock.elapsedRealtimeMs()): Long {
        if (phase != PuzzlePhase.PLAYING) return config.totalDurationMs
        return (config.totalDurationMs - (nowElapsedMs - startElapsedMs)).coerceAtLeast(0L)
    }

    override fun checkExpiry(nowElapsedMs: Long): PuzzleResult? {
        if (phase != PuzzlePhase.PLAYING) return result
        updateState(nowElapsedMs)
        return result
    }

    fun onMatchTap(nowElapsedMs: Long): NBackTapFeedback {
        if (phase != PuzzlePhase.PLAYING) return NBackTapFeedback.Ignored
        updateState(nowElapsedMs)
        if (phase != PuzzlePhase.PLAYING) return NBackTapFeedback.Ignored

        val idx = currentIndex
        if (idx !in letters.indices || responded[idx]) return NBackTapFeedback.Ignored
        responded[idx] = true

        return if (idx in matchIndices) {
            hits += 1
            NBackTapFeedback.HitMatch(idx, hits, matchIndices.size)
        } else {
            errors += 1
            val failed = errors > config.maxErrorsAllowed
            if (failed) {
                finish(PuzzleOutcome.FAILURE, nowElapsedMs)
            }
            NBackTapFeedback.FalseAlarm(idx, errors, config.maxErrorsAllowed, failed)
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
        val terminal = PuzzleResult(
            attemptId = attemptId,
            game = game,
            difficulty = difficulty,
            seed = seed,
            outcome = outcome,
            elapsedMs = elapsed,
            mistakes = errors,
            progress = if (outcome == PuzzleOutcome.SUCCESS) letters.size else currentIndex,
            goal = letters.size
        )
        result = terminal
        return terminal
    }
}
