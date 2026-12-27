package com.scrollless.puzzles.nback

import com.scrollless.puzzles.core.PuzzleDifficulty
import com.scrollless.puzzles.core.PuzzleOutcome
import com.scrollless.puzzles.core.PuzzlePhase
import com.scrollless.tracking.Clock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import kotlin.random.Random

class NBackTest {

    private class FakeClock(var elapsed: Long = 1_000L) : Clock {
        override fun elapsedRealtimeMs(): Long = elapsed
        override fun wallClockMs(): Long = 1_700_000_000_000L + elapsed
        override fun zoneId(): ZoneId = ZoneId.of("UTC")
    }

    @Test
    fun sequenceAlwaysHasExactMatchCountAndDeterminism() {
        for (diff in PuzzleDifficulty.entries) {
            val cfg = NBackConfig.forDifficulty(diff)
            val s1 = NBackGenerator.generateSequence(cfg, Random(11L + diff.ordinal))
            val s2 = NBackGenerator.generateSequence(cfg, Random(11L + diff.ordinal))
            assertEquals(s1, s2)

            repeat(40) { i ->
                val seq = NBackGenerator.generateSequence(cfg, Random(300L + i))
                assertEquals(30, seq.size)
                val matches = (cfg.n until seq.size).count { seq[it] == seq[it - cfg.n] }
                assertEquals("Expected exact ${cfg.exactMatches} matches for $diff seed=$i", cfg.exactMatches, matches)
            }
        }
    }

    @Test
    fun hittingMatchesSucceedsAndMissedOrFalseResponsesCountAsErrors() {
        val clock = FakeClock()
        val eng = NBackEngine("nb-1", PuzzleDifficulty.LOW_HIGH, 77L, clock = clock)
        eng.start(clock.elapsed)

        for (i in eng.letters.indices) {
            val t = clock.elapsed + i * eng.config.intervalMs + 300L
            eng.updateState(t)
            if (i in eng.matchIndices) {
                val fb = eng.onMatchTap(t)
                assertTrue(fb is NBackTapFeedback.HitMatch)
                // Second tap on same letter ignored.
                assertEquals(NBackTapFeedback.Ignored, eng.onMatchTap(t + 100L))
            }
        }
        eng.updateState(clock.elapsed + eng.config.totalDurationMs)
        assertEquals(PuzzlePhase.COMPLETED, eng.phase)
        assertEquals(PuzzleOutcome.SUCCESS, eng.terminalResult()?.outcome)
        assertEquals(0, eng.errors)

        // Missing > 3 matches fails Low-High.
        val eng2 = NBackEngine("nb-2", PuzzleDifficulty.LOW_HIGH, 77L, clock = clock)
        eng2.start(clock.elapsed)
        eng2.updateState(clock.elapsed + eng2.config.totalDurationMs)
        assertEquals(PuzzleOutcome.FAILURE, eng2.terminalResult()?.outcome)
        assertTrue(eng2.errors > eng2.config.maxErrorsAllowed)
    }
}
