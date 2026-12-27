package com.scrollless.puzzles.pathmemory

import com.scrollless.puzzles.core.PuzzleDifficulty
import com.scrollless.puzzles.core.PuzzleEngine
import com.scrollless.puzzles.core.PuzzleGame
import com.scrollless.puzzles.core.PuzzleOutcome
import com.scrollless.puzzles.core.PuzzlePhase
import com.scrollless.puzzles.core.PuzzleResult
import com.scrollless.puzzles.core.PuzzleTimer
import com.scrollless.tracking.Clock
import kotlin.random.Random

data class PathMemoryConfig(
    val difficulty: PuzzleDifficulty,
    val gridSize: Int,
    val pathLength: Int,
    val cellDisplayMs: Long,
    val recallTimeLimitMs: Long,
    val restartsAllowed: Int // e.g. 3 -> 4th wrong tap fails
) {
    val playbackDurationMs: Long get() = pathLength * cellDisplayMs

    companion object {
        const val MIN_CELL_DP: Float = 48f
        const val GRID_GAP_DP: Float = 6f
        const val GRID_PAD_DP: Float = 8f

        fun isFeasible(widthDp: Float, heightDp: Float, gridSize: Int): Boolean {
            val usable = minOf(widthDp, heightDp) - GRID_PAD_DP * 2f
            val cellSize = (usable - GRID_GAP_DP * (gridSize - 1)) / gridSize
            return cellSize >= MIN_CELL_DP
        }

        fun forDifficulty(difficulty: PuzzleDifficulty): PathMemoryConfig = when (difficulty) {
            PuzzleDifficulty.LOW_HIGH -> PathMemoryConfig(
                difficulty = difficulty,
                gridSize = 5,
                pathLength = 9,
                cellDisplayMs = 450L,
                recallTimeLimitMs = 45_000L,
                restartsAllowed = 3
            )
            PuzzleDifficulty.HIGH -> PathMemoryConfig(
                difficulty = difficulty,
                gridSize = 6,
                pathLength = 12,
                cellDisplayMs = 400L,
                recallTimeLimitMs = 60_000L,
                restartsAllowed = 2
            )
        }
    }
}

data class GridCell(val row: Int, val col: Int) {
    fun isOrthogonalNeighborOf(other: GridCell): Boolean =
        kotlin.math.abs(row - other.row) + kotlin.math.abs(col - other.col) == 1
}

enum class PathSubPhase {
    PLAYBACK,
    RECALL
}

sealed interface PathTapFeedback {
    data object Ignored : PathTapFeedback
    data class CorrectStep(val cell: GridCell, val stepIndex: Int, val total: Int, val completed: Boolean) : PathTapFeedback
    data class WrongRestart(val tapped: GridCell, val restartsUsed: Int, val restartsAllowed: Int, val failed: Boolean) : PathTapFeedback
    data object Expired : PathTapFeedback
}

object PathGenerator {

    private val dirs = arrayOf(
        -1 to 0,
        1 to 0,
        0 to -1,
        0 to 1
    )

    /**
     * Generates a strictly orthogonal self-avoiding path (never revisits any cell)
     * with bounded seeded backtracking and a guaranteed deterministic snake fallback.
     */
    fun generatePath(gridSize: Int, length: Int, rng: Random): List<GridCell> {
        repeat(60) {
            val start = GridCell(rng.nextInt(gridSize), rng.nextInt(gridSize))
            val visited = HashSet<GridCell>()
            val path = ArrayList<GridCell>(length)
            visited.add(start)
            path.add(start)
            var budget = 200
            if (dfs(gridSize, length, path, visited, rng) { budget-- > 0 }) {
                return path
            }
        }
        // Guaranteed deterministic orthogonal self-avoiding snake fallback.
        val out = ArrayList<GridCell>(length)
        var r = 0
        while (out.size < length && r < gridSize) {
            val cols = if (r % 2 == 0) (0 until gridSize) else (gridSize - 1 downTo 0)
            for (c in cols) {
                if (out.size >= length) break
                out.add(GridCell(r, c))
            }
            r++
        }
        return out
    }

    private fun dfs(
        gridSize: Int,
        targetLen: Int,
        path: MutableList<GridCell>,
        visited: MutableSet<GridCell>,
        rng: Random,
        hasBudget: () -> Boolean
    ): Boolean {
        if (path.size >= targetLen) return true
        if (!hasBudget()) return false
        val cur = path.last()
        val neighbors = dirs.mapNotNull { (dr, dc) ->
            val nr = cur.row + dr
            val nc = cur.col + dc
            if (nr in 0 until gridSize && nc in 0 until gridSize) {
                val cell = GridCell(nr, nc)
                if (cell !in visited) cell else null
            } else null
        }.shuffled(rng)

        for (next in neighbors) {
            visited.add(next)
            path.add(next)
            if (dfs(gridSize, targetLen, path, visited, rng, hasBudget)) return true
            path.removeAt(path.lastIndex)
            visited.remove(next)
        }
        return false
    }
}

/**
 * Pure Kotlin Path Memory engine implementing [PuzzleEngine].
 * Wrong cell resets progress to START while recall timer keeps running; exceeding restarts fails.
 */
class PathMemoryEngine(
    override val attemptId: String,
    override val difficulty: PuzzleDifficulty,
    override val seed: Long,
    val config: PathMemoryConfig = PathMemoryConfig.forDifficulty(difficulty),
    private val clock: Clock
) : PuzzleEngine {

    override val game: PuzzleGame = PuzzleGame.PATH_MEMORY
    override var phase: PuzzlePhase = PuzzlePhase.INSTRUCTION
        private set

    var subPhase: PathSubPhase = PathSubPhase.PLAYBACK
        private set

    val path: List<GridCell> = PathGenerator.generatePath(config.gridSize, config.pathLength, Random(seed))
    val startCell: GridCell get() = path.first()

    var nextStepIndex: Int = 0
        private set
    var restartsUsed: Int = 0
        private set

    private var startElapsedMs: Long = 0L
    private var recallTimer: PuzzleTimer = PuzzleTimer(clock, config.recallTimeLimitMs)
    private var result: PuzzleResult? = null

    fun walkedCells(): List<GridCell> = path.take(nextStepIndex)

    override fun start(nowElapsedMs: Long) {
        if (phase != PuzzlePhase.INSTRUCTION) return
        phase = PuzzlePhase.PLAYING
        subPhase = PathSubPhase.PLAYBACK
        startElapsedMs = nowElapsedMs
    }

    /**
     * Advances playback -> recall from monotonic time.
     * Returns currently lit cell index during PLAYBACK, or null during RECALL.
     */
    fun updatePlaybackState(nowElapsedMs: Long): GridCell? {
        if (phase != PuzzlePhase.PLAYING) return null
        if (subPhase == PathSubPhase.RECALL) return null

        val elapsed = (nowElapsedMs - startElapsedMs).coerceAtLeast(0L)
        if (elapsed >= config.playbackDurationMs) {
            subPhase = PathSubPhase.RECALL
            recallTimer = PuzzleTimer(clock, config.recallTimeLimitMs)
                .also { it.start(startElapsedMs + config.playbackDurationMs) }
            return null
        }

        val idx = (elapsed / config.cellDisplayMs).toInt().coerceIn(0, path.lastIndex)
        return path[idx]
    }

    fun remainingMs(nowElapsedMs: Long = clock.elapsedRealtimeMs()): Long {
        if (phase != PuzzlePhase.PLAYING) return config.recallTimeLimitMs
        if (subPhase == PathSubPhase.PLAYBACK) {
            updatePlaybackState(nowElapsedMs)
            if (subPhase == PathSubPhase.PLAYBACK) return config.recallTimeLimitMs
        }
        return recallTimer.remainingMs(nowElapsedMs)
    }

    override fun checkExpiry(nowElapsedMs: Long): PuzzleResult? {
        if (phase != PuzzlePhase.PLAYING) return result
        if (subPhase == PathSubPhase.PLAYBACK) {
            updatePlaybackState(nowElapsedMs)
            return null
        }
        if (recallTimer.isExpired(nowElapsedMs)) {
            return finish(PuzzleOutcome.FAILURE, nowElapsedMs)
        }
        return null
    }

    fun onCellTap(cell: GridCell, nowElapsedMs: Long): PathTapFeedback {
        if (phase != PuzzlePhase.PLAYING) return PathTapFeedback.Ignored
        if (subPhase == PathSubPhase.PLAYBACK) {
            updatePlaybackState(nowElapsedMs)
            if (subPhase == PathSubPhase.PLAYBACK) return PathTapFeedback.Ignored
        }
        if (recallTimer.isExpired(nowElapsedMs)) {
            finish(PuzzleOutcome.FAILURE, nowElapsedMs)
            return PathTapFeedback.Expired
        }

        val expected = path[nextStepIndex]
        return if (cell == expected) {
            nextStepIndex += 1
            if (nextStepIndex >= path.size) {
                finish(PuzzleOutcome.SUCCESS, nowElapsedMs)
                PathTapFeedback.CorrectStep(cell, nextStepIndex, path.size, completed = true)
            } else {
                PathTapFeedback.CorrectStep(cell, nextStepIndex, path.size, completed = false)
            }
        } else {
            restartsUsed += 1
            nextStepIndex = 0 // return to START while recall timer keeps running!
            val failed = restartsUsed > config.restartsAllowed
            if (failed) {
                finish(PuzzleOutcome.FAILURE, nowElapsedMs)
            }
            PathTapFeedback.WrongRestart(cell, restartsUsed, config.restartsAllowed, failed)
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
            mistakes = restartsUsed,
            progress = nextStepIndex,
            goal = path.size
        )
        result = terminal
        return terminal
    }
}
