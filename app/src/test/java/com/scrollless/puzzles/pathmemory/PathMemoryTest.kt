package com.scrollless.puzzles.pathmemory

import com.scrollless.puzzles.core.PuzzleDifficulty
import com.scrollless.puzzles.core.PuzzleOutcome
import com.scrollless.puzzles.core.PuzzlePhase
import com.scrollless.tracking.Clock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import kotlin.random.Random

class PathMemoryTest {

    private class FakeClock(var elapsed: Long = 1_000L) : Clock {
        override fun elapsedRealtimeMs(): Long = elapsed
        override fun wallClockMs(): Long = 1_700_000_000_000L + elapsed
        override fun zoneId(): ZoneId = ZoneId.of("UTC")
    }

    @Test
    fun pathsAreStrictlyOrthogonalAndNeverRevisitCells() {
        for (diff in PuzzleDifficulty.entries) {
            val cfg = PathMemoryConfig.forDifficulty(diff)
            repeat(40) { i ->
                val path = PathGenerator.generatePath(cfg.gridSize, cfg.pathLength, Random(800L + i))
                assertEquals(cfg.pathLength, path.size)
                assertEquals(cfg.pathLength, path.toSet().size)
                for (k in 1 until path.size) {
                    assertTrue(path[k].isOrthogonalNeighborOf(path[k - 1]))
                }
            }
        }
    }

    @Test
    fun inputLockedDuringPlaybackRestartResetsProgressAndExceedingRestartsFails() {
        val clock = FakeClock()
        val eng = PathMemoryEngine("pm-1", PuzzleDifficulty.LOW_HIGH, 21L, clock = clock)
        eng.start(clock.elapsed)

        // Input ignored during playback.
        assertEquals(PathTapFeedback.Ignored, eng.onCellTap(eng.startCell, clock.elapsed + 100L))

        val recallStart = clock.elapsed + eng.config.playbackDurationMs
        eng.updatePlaybackState(recallStart)
        assertEquals(PathSubPhase.RECALL, eng.subPhase)

        // One correct step then wrong cell returns to start while timer keeps running.
        assertTrue(eng.onCellTap(eng.path[0], recallStart + 1_000L) is PathTapFeedback.CorrectStep)
        assertEquals(1, eng.nextStepIndex)

        val wrongCell = GridCell((eng.path[1].row + 2) % eng.config.gridSize, eng.path[1].col)
        val fb = eng.onCellTap(wrongCell, recallStart + 2_000L)
        assertTrue(fb is PathTapFeedback.WrongRestart)
        assertEquals(0, eng.nextStepIndex)
        assertEquals(1, eng.restartsUsed)
        assertEquals(43_000L, eng.remainingMs(recallStart + 2_000L)) // timer kept running

        // Completing full path after 1 restart succeeds.
        eng.path.forEachIndexed { idx, cell ->
            eng.onCellTap(cell, recallStart + 3_000L + idx * 400L)
        }
        assertEquals(PuzzlePhase.COMPLETED, eng.phase)
        assertEquals(PuzzleOutcome.SUCCESS, eng.terminalResult()?.outcome)

        // Exceeding restarts (4th wrong tap on Low-High) fails.
        val eng2 = PathMemoryEngine("pm-2", PuzzleDifficulty.LOW_HIGH, 21L, clock = clock)
        eng2.start(clock.elapsed)
        val r2 = clock.elapsed + eng2.config.playbackDurationMs
        val alwaysWrong = GridCell((eng2.startCell.row + 2) % 5, eng2.startCell.col)
        repeat(4) { i ->
            eng2.onCellTap(alwaysWrong, r2 + (i + 1) * 500L)
        }
        assertEquals(PuzzleOutcome.FAILURE, eng2.terminalResult()?.outcome)
    }
}
