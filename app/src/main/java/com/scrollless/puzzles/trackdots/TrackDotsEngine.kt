package com.scrollless.puzzles.trackdots

import com.scrollless.puzzles.core.PuzzleDifficulty
import com.scrollless.puzzles.core.PuzzleEngine
import com.scrollless.puzzles.core.PuzzleGame
import com.scrollless.puzzles.core.PuzzleOutcome
import com.scrollless.puzzles.core.PuzzlePhase
import com.scrollless.puzzles.core.PuzzleResult
import com.scrollless.puzzles.core.PuzzleTimer
import com.scrollless.tracking.Clock
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

data class TrackDotsConfig(
    val difficulty: PuzzleDifficulty,
    val dotCount: Int,
    val targetCount: Int,
    val highlightDurationMs: Long = 2_200L,
    val moveDurationMs: Long,
    val speedDpPerSec: Float,
    val answerTimeLimitMs: Long = 10_000L,
    val roundsToPass: Int = 3,
    val maxRounds: Int = 4,
    val maxLostRoundsAllowed: Int = 1 // 2nd lost round fails attempt
) {
    companion object {
        const val MIN_CENTER_SPACING_DP: Float = 40f
        const val DOT_RADIUS_DP: Float = 15f
        const val SIM_STEP_MS: Long = 20L // 50 Hz deterministic simulation

        fun forDifficulty(difficulty: PuzzleDifficulty): TrackDotsConfig = when (difficulty) {
            PuzzleDifficulty.LOW_HIGH -> TrackDotsConfig(
                difficulty = difficulty,
                dotCount = 10,
                targetCount = 3,
                moveDurationMs = 8_000L,
                speedDpPerSec = 60f
            )
            PuzzleDifficulty.HIGH -> TrackDotsConfig(
                difficulty = difficulty,
                dotCount = 12,
                targetCount = 4,
                moveDurationMs = 10_000L,
                speedDpPerSec = 80f
            )
        }
    }
}

enum class TrackDotsSubPhase {
    HIGHLIGHT,
    MOVING,
    SELECT
}

data class DotPos(val xDp: Float, val yDp: Float)

data class TrackDotsRound(
    val widthDp: Float,
    val heightDp: Float,
    val targetIndices: Set<Int>,
    val frames: List<List<DotPos>>,
    val stepMs: Long
) {
    fun positionsAtMoveElapsedMs(moveElapsedMs: Long): List<DotPos> {
        if (frames.isEmpty()) return emptyList()
        if (moveElapsedMs <= 0L) return frames.first()
        val exact = moveElapsedMs.toFloat() / stepMs.toFloat()
        val i0 = exact.toInt().coerceIn(0, frames.lastIndex)
        val i1 = (i0 + 1).coerceAtMost(frames.lastIndex)
        val frac = (exact - i0).coerceIn(0f, 1f)
        if (i0 == i1 || frac == 0f) return frames[i0]
        val f0 = frames[i0]
        val f1 = frames[i1]
        return List(f0.size) { k ->
            DotPos(
                xDp = f0[k].xDp + (f1[k].xDp - f0[k].xDp) * frac,
                yDp = f0[k].yDp + (f1[k].yDp - f0[k].yDp) * frac
            )
        }
    }

    fun finalPositions(): List<DotPos> = frames.lastOrNull() ?: emptyList()
}

object TrackDotsSimulator {

    /**
     * Checks whether the play area can comfortably host [config.dotCount] dots
     * with >= 40dp spacing between centers throughout motion.
     */
    fun isFeasible(widthDp: Float, heightDp: Float, config: TrackDotsConfig): Boolean {
        val margin = TrackDotsConfig.DOT_RADIUS_DP + 4f
        val usableW = widthDp - margin * 2f
        val usableH = heightDp - margin * 2f
        if (usableW < 140f || usableH < 180f) return false
        val cols = (usableW / (TrackDotsConfig.MIN_CENTER_SPACING_DP * 1.15f)).toInt()
        val rows = (usableH / (TrackDotsConfig.MIN_CENTER_SPACING_DP * 1.15f)).toInt()
        return cols * rows >= config.dotCount * 2
    }

    fun simulateRound(
        config: TrackDotsConfig,
        widthDp: Float,
        heightDp: Float,
        rng: Random
    ): TrackDotsRound {
        val n = config.dotCount
        val minDist = TrackDotsConfig.MIN_CENTER_SPACING_DP
        val margin = TrackDotsConfig.DOT_RADIUS_DP + 4f
        val minX = margin
        val maxX = (widthDp - margin).coerceAtLeast(minX + 100f)
        val minY = margin
        val maxY = (heightDp - margin).coerceAtLeast(minY + 100f)

        val xs = FloatArray(n)
        val ys = FloatArray(n)
        val vx = FloatArray(n)
        val vy = FloatArray(n)

        // Seeded non-overlapping initial placement (>= 42dp apart).
        for (i in 0 until n) {
            var placed = false
            repeat(200) {
                val cx = minX + rng.nextFloat() * (maxX - minX)
                val cy = minY + rng.nextFloat() * (maxY - minY)
                var ok = true
                for (j in 0 until i) {
                    if (hypot(cx - xs[j], cy - ys[j]) < minDist + 2f) {
                        ok = false
                        break
                    }
                }
                if (ok) {
                    xs[i] = cx
                    ys[i] = cy
                    placed = true
                    return@repeat
                }
            }
            if (!placed) {
                // Deterministic grid fallback.
                val cols = 3
                val col = i % cols
                val row = i / cols
                val stepX = ((maxX - minX) / cols).coerceAtLeast(minDist + 2f)
                val stepY = ((maxY - minY) / ((n + cols - 1) / cols)).coerceAtLeast(minDist + 2f)
                xs[i] = (minX + col * stepX + stepX * 0.5f).coerceIn(minX, maxX)
                ys[i] = (minY + row * stepY + stepY * 0.5f).coerceIn(minY, maxY)
            }

            val angle = rng.nextDouble(0.0, Math.PI * 2.0)
            vx[i] = (cos(angle) * config.speedDpPerSec).toFloat()
            vy[i] = (sin(angle) * config.speedDpPerSec).toFloat()
        }

        val targetIndices = (0 until n).shuffled(rng).take(config.targetCount).toSet()
        val totalSteps = (config.moveDurationMs / TrackDotsConfig.SIM_STEP_MS).toInt()
        val dtSec = TrackDotsConfig.SIM_STEP_MS / 1000f
        val frames = ArrayList<List<DotPos>>(totalSteps + 1)
        frames.add(List(n) { DotPos(xs[it], ys[it]) })

        for (step in 1..totalSteps) {
            for (i in 0 until n) {
                xs[i] += vx[i] * dtSec
                ys[i] += vy[i] * dtSec
                if (xs[i] < minX) {
                    xs[i] = minX
                    vx[i] = kotlin.math.abs(vx[i])
                } else if (xs[i] > maxX) {
                    xs[i] = maxX
                    vx[i] = -kotlin.math.abs(vx[i])
                }
                if (ys[i] < minY) {
                    ys[i] = minY
                    vy[i] = kotlin.math.abs(vy[i])
                } else if (ys[i] > maxY) {
                    ys[i] = maxY
                    vy[i] = -kotlin.math.abs(vy[i])
                }
            }

            // Pairwise elastic repulsion & hard minimum-distance projection (>= 40dp always).
            repeat(3) {
                for (i in 0 until n) {
                    for (j in i + 1 until n) {
                        val dx = xs[j] - xs[i]
                        val dy = ys[j] - ys[i]
                        val d = hypot(dx, dy)
                        if (d < minDist) {
                            val nx = if (d > 0.001f) dx / d else 1f
                            val ny = if (d > 0.001f) dy / d else 0f
                            val overlap = (minDist - d) / 2f + 0.05f
                            xs[i] = (xs[i] - nx * overlap).coerceIn(minX, maxX)
                            ys[i] = (ys[i] - ny * overlap).coerceIn(minY, maxY)
                            xs[j] = (xs[j] + nx * overlap).coerceIn(minX, maxX)
                            ys[j] = (ys[j] + ny * overlap).coerceIn(minY, maxY)

                            // Exchange normal velocity component (elastic bounce).
                            val rvx = vx[j] - vx[i]
                            val rvy = vy[j] - vy[i]
                            val velAlongNormal = rvx * nx + rvy * ny
                            if (velAlongNormal < 0f) {
                                vx[i] += velAlongNormal * nx
                                vy[i] += velAlongNormal * ny
                                vx[j] -= velAlongNormal * nx
                                vy[j] -= velAlongNormal * ny
                            }
                        }
                    }
                }
            }

            frames.add(List(n) { DotPos(xs[it], ys[it]) })
        }

        return TrackDotsRound(
            widthDp = widthDp,
            heightDp = heightDp,
            targetIndices = targetIndices,
            frames = frames,
            stepMs = TrackDotsConfig.SIM_STEP_MS
        )
    }
}

sealed interface TrackDotsTapFeedback {
    data object Ignored : TrackDotsTapFeedback
    data class SelectedTarget(val dotIndex: Int, val selectedCount: Int, val targetCount: Int, val roundWon: Boolean, val gameWon: Boolean) : TrackDotsTapFeedback
    data class WrongDot(val dotIndex: Int, val roundsLost: Int, val gameFailed: Boolean) : TrackDotsTapFeedback
    data class RoundTimeout(val roundsLost: Int, val gameFailed: Boolean) : TrackDotsTapFeedback
}

/**
 * Pure Kotlin Track the Dots engine implementing [PuzzleEngine].
 * Smooth seeded motion >= 40dp apart; 3 of 4 rounds pass; 2nd lost round fails.
 */
class TrackDotsEngine(
    override val attemptId: String,
    override val difficulty: PuzzleDifficulty,
    override val seed: Long,
    val widthDp: Float,
    val heightDp: Float,
    val config: TrackDotsConfig = TrackDotsConfig.forDifficulty(difficulty),
    private val clock: Clock
) : PuzzleEngine {

    override val game: PuzzleGame = PuzzleGame.TRACK_THE_DOTS
    override var phase: PuzzlePhase = PuzzlePhase.INSTRUCTION
        private set

    var subPhase: TrackDotsSubPhase = TrackDotsSubPhase.HIGHLIGHT
        private set

    val rounds: List<TrackDotsRound> = run {
        val rng = Random(seed)
        List(config.maxRounds) { TrackDotsSimulator.simulateRound(config, widthDp, heightDp, rng) }
    }

    var currentRoundIndex: Int = 0
        private set
    var roundsWon: Int = 0
        private set
    var roundsLost: Int = 0
        private set

    private val selectedInRound = HashSet<Int>()
    private var startElapsedMs: Long = 0L
    private var roundStartElapsedMs: Long = 0L
    private var selectTimer: PuzzleTimer = PuzzleTimer(clock, config.answerTimeLimitMs)
    private var result: PuzzleResult? = null

    fun currentRound(): TrackDotsRound = rounds[currentRoundIndex.coerceIn(0, rounds.lastIndex)]
    fun selectedTargets(): Set<Int> = selectedInRound

    override fun start(nowElapsedMs: Long) {
        if (phase != PuzzlePhase.INSTRUCTION) return
        phase = PuzzlePhase.PLAYING
        startElapsedMs = nowElapsedMs
        beginRound(nowElapsedMs)
    }

    private fun beginRound(nowElapsedMs: Long) {
        subPhase = TrackDotsSubPhase.HIGHLIGHT
        roundStartElapsedMs = nowElapsedMs
        selectedInRound.clear()
        selectTimer = PuzzleTimer(clock, config.answerTimeLimitMs)
    }

    fun updateState(nowElapsedMs: Long): List<DotPos> {
        val r = currentRound()
        if (phase != PuzzlePhase.PLAYING) return r.finalPositions()
        val elapsed = (nowElapsedMs - roundStartElapsedMs).coerceAtLeast(0L)
        return when {
            elapsed < config.highlightDurationMs -> {
                subPhase = TrackDotsSubPhase.HIGHLIGHT
                r.frames.first()
            }
            elapsed < config.highlightDurationMs + config.moveDurationMs -> {
                subPhase = TrackDotsSubPhase.MOVING
                r.positionsAtMoveElapsedMs(elapsed - config.highlightDurationMs)
            }
            else -> {
                if (subPhase != TrackDotsSubPhase.SELECT) {
                    subPhase = TrackDotsSubPhase.SELECT
                    selectTimer = PuzzleTimer(clock, config.answerTimeLimitMs)
                        .also { it.start(roundStartElapsedMs + config.highlightDurationMs + config.moveDurationMs) }
                }
                r.finalPositions()
            }
        }
    }

    fun remainingMs(nowElapsedMs: Long = clock.elapsedRealtimeMs()): Long {
        if (phase != PuzzlePhase.PLAYING) return config.answerTimeLimitMs
        updateState(nowElapsedMs)
        return when (subPhase) {
            TrackDotsSubPhase.HIGHLIGHT -> (config.highlightDurationMs - (nowElapsedMs - roundStartElapsedMs)).coerceAtLeast(0L)
            TrackDotsSubPhase.MOVING -> ((config.highlightDurationMs + config.moveDurationMs) - (nowElapsedMs - roundStartElapsedMs)).coerceAtLeast(0L)
            TrackDotsSubPhase.SELECT -> selectTimer.remainingMs(nowElapsedMs)
        }
    }

    override fun checkExpiry(nowElapsedMs: Long): PuzzleResult? {
        if (phase != PuzzlePhase.PLAYING) return result
        updateState(nowElapsedMs)
        if (subPhase == TrackDotsSubPhase.SELECT && selectTimer.isExpired(nowElapsedMs)) {
            onRoundLost(nowElapsedMs)
            return result
        }
        return null
    }

    fun onTapDp(xDp: Float, yDp: Float, nowElapsedMs: Long): TrackDotsTapFeedback {
        if (phase != PuzzlePhase.PLAYING) return TrackDotsTapFeedback.Ignored
        updateState(nowElapsedMs)
        if (subPhase != TrackDotsSubPhase.SELECT) return TrackDotsTapFeedback.Ignored

        if (selectTimer.isExpired(nowElapsedMs)) {
            val lost = onRoundLost(nowElapsedMs)
            return TrackDotsTapFeedback.RoundTimeout(roundsLost, lost)
        }

        val r = currentRound()
        val positions = r.finalPositions()
        var hitIdx = -1
        var bestDist = 26f // generous touch radius while dots are >= 40dp apart
        for (i in positions.indices) {
            val d = hypot(xDp - positions[i].xDp, yDp - positions[i].yDp)
            if (d <= bestDist) {
                bestDist = d
                hitIdx = i
            }
        }
        if (hitIdx < 0 || hitIdx in selectedInRound) return TrackDotsTapFeedback.Ignored

        return if (hitIdx in r.targetIndices) {
            selectedInRound.add(hitIdx)
            if (selectedInRound.size >= r.targetIndices.size) {
                roundsWon += 1
                val gameWon = roundsWon >= config.roundsToPass
                if (gameWon) {
                    finish(PuzzleOutcome.SUCCESS, nowElapsedMs)
                } else {
                    currentRoundIndex += 1
                    beginRound(nowElapsedMs)
                }
                TrackDotsTapFeedback.SelectedTarget(hitIdx, r.targetIndices.size, r.targetIndices.size, roundWon = true, gameWon = gameWon)
            } else {
                TrackDotsTapFeedback.SelectedTarget(hitIdx, selectedInRound.size, r.targetIndices.size, roundWon = false, gameWon = false)
            }
        } else {
            val gameFailed = onRoundLost(nowElapsedMs)
            TrackDotsTapFeedback.WrongDot(hitIdx, roundsLost, gameFailed)
        }
    }

    private fun onRoundLost(nowElapsedMs: Long): Boolean {
        roundsLost += 1
        val failed = roundsLost > config.maxLostRoundsAllowed
        if (failed) {
            finish(PuzzleOutcome.FAILURE, nowElapsedMs)
        } else if (currentRoundIndex + 1 >= config.maxRounds) {
            finish(if (roundsWon >= config.roundsToPass) PuzzleOutcome.SUCCESS else PuzzleOutcome.FAILURE, nowElapsedMs)
            return roundsWon < config.roundsToPass
        } else {
            currentRoundIndex += 1
            beginRound(nowElapsedMs)
        }
        return failed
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
            mistakes = roundsLost,
            progress = roundsWon,
            goal = config.roundsToPass
        )
        result = terminal
        return terminal
    }
}
