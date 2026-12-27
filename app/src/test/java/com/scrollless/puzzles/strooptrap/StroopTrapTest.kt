package com.scrollless.puzzles.strooptrap

import com.scrollless.puzzles.core.PuzzleDifficulty
import com.scrollless.puzzles.core.PuzzleOutcome
import com.scrollless.puzzles.core.PuzzlePhase
import com.scrollless.tracking.Clock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import kotlin.random.Random

class StroopTrapTest {

    private class FakeClock(var elapsed: Long = 1_000L) : Clock {
        override fun elapsedRealtimeMs(): Long = elapsed
        override fun wallClockMs(): Long = 1_700_000_000_000L + elapsed
        override fun zoneId(): ZoneId = ZoneId.of("UTC")
    }

    @Test
    fun rulesAndCorrectAnswersMatchAndSwitchesRespectIntervals() {
        for (diff in PuzzleDifficulty.entries) {
            val cfg = StroopConfig.forDifficulty(diff)
            val trials = StroopGenerator.generateTrials(cfg, Random(91L + diff.ordinal))
            assertEquals(cfg.totalTrials, trials.size)
            var switches = 0
            for (i in 1 until trials.size) {
                if (trials[i].rule != trials[i - 1].rule) switches++
            }
            assertTrue("Expected rule switches for $diff, got $switches", switches >= 2)
            for (t in trials) {
                val expected = if (t.rule == StroopRule.INK) t.inkColor else t.wordColor
                assertEquals(expected, t.correctAnswer)
            }
        }
    }

    @Test
    fun allCorrectSucceedsAndThreeErrorsOrTimeoutsFail() {
        val clock = FakeClock()
        val eng = StroopTrapEngine("st-1", PuzzleDifficulty.LOW_HIGH, 33L, clock = clock)
        eng.start(clock.elapsed)
        var t = clock.elapsed
        repeat(eng.config.totalTrials) {
            val fb = eng.submitAnswer(eng.currentTrial().correctAnswer, t + 400L)
            assertTrue(fb is StroopFeedback.Correct)
            t += 400L
        }
        assertEquals(PuzzlePhase.COMPLETED, eng.phase)
        assertEquals(PuzzleOutcome.SUCCESS, eng.terminalResult()?.outcome)

        // 3 timeouts fail (maxErrorsAllowed = 2).
        val eng2 = StroopTrapEngine("st-2", PuzzleDifficulty.HIGH, 33L, clock = clock)
        eng2.start(clock.elapsed)
        var t2 = clock.elapsed
        repeat(3) {
            t2 += eng2.config.timePerTrialMs
            eng2.checkExpiry(t2)
        }
        assertEquals(PuzzleOutcome.FAILURE, eng2.terminalResult()?.outcome)
        assertEquals(3, eng2.errors)
    }
}
