package com.scrollless.puzzles.trackdots

import com.scrollless.puzzles.core.PuzzleDifficulty
import com.scrollless.puzzles.core.PuzzleOutcome
import com.scrollless.puzzles.core.PuzzlePhase
import com.scrollless.tracking.Clock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import kotlin.math.hypot
import kotlin.random.Random

class TrackDotsTest {

    private class FakeClock(var elapsed: Long = 1_000L) : Clock {
        override fun elapsedRealtimeMs(): Long = elapsed
        override fun wallClockMs(): Long = 1_700_000_000_000L + elapsed
        override fun zoneId(): ZoneId = ZoneId.of("UTC")
    }

    @Test
    fun spacingStaysAtLeast40DpThroughoutMotionAcrossSeeds() {
        for (diff in PuzzleDifficulty.entries) {
            val cfg = TrackDotsConfig.forDifficulty(diff)
            repeat(8) { s ->
                val round = TrackDotsSimulator.simulateRound(cfg, 360f, 520f, Random(700L + diff.ordinal * 20 + s))
                assertEquals(cfg.targetCount, round.targetIndices.size)
                // Sample frames throughout motion.
                for (f in round.frames.indices step 5) {
                    val pts = round.frames[f]
                    for (i in pts.indices) {
                        assertTrue(pts[i].xDp in 0f..360f && pts[i].yDp in 0f..520f)
                        for (j in i + 1 until pts.size) {
                            val d = hypot(pts[i].xDp - pts[j].xDp, pts[i].yDp - pts[j].yDp)
                            assertTrue("Spacing $d < 40dp at frame $f ($diff seed=$s)", d >= 39.8f)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun winningThreeRoundsSucceedsAndTwoLostRoundsFails() {
        val clock = FakeClock()
        val eng = TrackDotsEngine("td-1", PuzzleDifficulty.LOW_HIGH, 42L, 360f, 520f, clock = clock)
        eng.start(clock.elapsed)
        var t = clock.elapsed

        repeat(3) {
            t += eng.config.highlightDurationMs + eng.config.moveDurationMs
            val r = eng.currentRound()
            val pos = r.finalPositions()
            for (idx in r.targetIndices) {
                val fb = eng.onTapDp(pos[idx].xDp, pos[idx].yDp, t + 500L)
                assertTrue(fb is TrackDotsTapFeedback.SelectedTarget)
            }
            t += 600L
        }
        assertEquals(PuzzlePhase.COMPLETED, eng.phase)
        assertEquals(PuzzleOutcome.SUCCESS, eng.terminalResult()?.outcome)

        // Two lost rounds fail.
        val eng2 = TrackDotsEngine("td-2", PuzzleDifficulty.HIGH, 55L, 360f, 520f, clock = clock)
        eng2.start(clock.elapsed)
        var t2 = clock.elapsed
        repeat(2) {
            t2 += eng2.config.highlightDurationMs + eng2.config.moveDurationMs
            val r = eng2.currentRound()
            val wrongIdx = (0 until eng2.config.dotCount).first { it !in r.targetIndices }
            val p = r.finalPositions()[wrongIdx]
            eng2.onTapDp(p.xDp, p.yDp, t2 + 500L)
            t2 += 600L
        }
        assertEquals(PuzzleOutcome.FAILURE, eng2.terminalResult()?.outcome)
    }
}
