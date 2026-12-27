package com.scrollless.puzzles.mathchain

import com.scrollless.puzzles.core.PuzzleDifficulty
import com.scrollless.puzzles.core.PuzzleOutcome
import com.scrollless.puzzles.core.PuzzlePhase
import com.scrollless.tracking.Clock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import kotlin.random.Random

class MathChainTest {

    private class FakeClock(var elapsed: Long = 1_000L) : Clock {
        override fun elapsedRealtimeMs(): Long = elapsed
        override fun wallClockMs(): Long = 1_700_000_000_000L + elapsed
        override fun zoneId(): ZoneId = ZoneId.of("UTC")
    }

    @Test
    fun generatedChainsRespectBoundsExactDivisionAndDeterminism() {
        for (diff in PuzzleDifficulty.entries) {
            val cfg = MathChainConfig.forDifficulty(diff)
            val c1 = MathChainGenerator.generateChain(cfg, Random(10L + diff.ordinal))
            val c2 = MathChainGenerator.generateChain(cfg, Random(10L + diff.ordinal))
            assertEquals(c1, c2)

            repeat(50) { i ->
                val chain = MathChainGenerator.generateChain(cfg, Random(500L + i))
                assertEquals(cfg.operationCount + 1, chain.steps.size)
                var cur = chain.startValue
                assertTrue(cur in 0..200)
                for (step in chain.steps.drop(1)) {
                    when (step.op) {
                        MathOp.ADD -> cur += step.operand
                        MathOp.SUB -> cur -= step.operand
                        MathOp.MUL -> {
                            assertTrue(step.operand in 2..5)
                            cur *= step.operand
                        }
                        MathOp.DIV -> {
                            assertTrue(cfg.allowDivision)
                            assertTrue(step.operand in 2..5)
                            assertEquals(0, cur % step.operand)
                            cur /= step.operand
                        }
                        null -> error("Unexpected null op")
                    }
                    assertEquals(cur, step.resultAfter)
                    assertTrue("Intermediate $cur out of 0..200", cur in 0..200)
                }
                assertEquals(cur, chain.finalAnswer)
            }
        }
    }

    @Test
    fun playbackBlankGapTwoChainsSuccessAndWrongAnswerFailure() {
        val clock = FakeClock()
        val eng = MathChainEngine("mc-1", PuzzleDifficulty.LOW_HIGH, 99L, clock = clock)
        eng.start(clock.elapsed)

        // Step 0 visible initially, blank gap at end of step interval.
        assertEquals(eng.currentChain().startValue.toString(), eng.updatePlaybackState(clock.elapsed + 100L).first)
        assertEquals(null, eng.updatePlaybackState(clock.elapsed + eng.config.stepIntervalMs - 50L).first)

        // Complete both chains.
        var t = clock.elapsed
        for (round in 0 until eng.config.chainsRequired) {
            t += eng.config.totalPlaybackMs
            eng.updatePlaybackState(t)
            assertEquals(MathSubPhase.INPUT, eng.subPhase)
            val fb = eng.submitAnswer(eng.currentChain().finalAnswer, t + 2_000L)
            assertTrue(fb is MathChainFeedback.Correct)
            t += 2_000L
        }
        assertEquals(PuzzlePhase.COMPLETED, eng.phase)
        assertEquals(PuzzleOutcome.SUCCESS, eng.terminalResult()?.outcome)

        // Wrong answer fails immediately.
        val eng2 = MathChainEngine("mc-2", PuzzleDifficulty.HIGH, 88L, clock = clock)
        eng2.start(clock.elapsed)
        val inputAt = clock.elapsed + eng2.config.totalPlaybackMs
        eng2.updatePlaybackState(inputAt)
        val wrong = eng2.submitAnswer(eng2.currentChain().finalAnswer + 1, inputAt + 1_000L)
        assertTrue(wrong is MathChainFeedback.Wrong)
        assertEquals(PuzzleOutcome.FAILURE, eng2.terminalResult()?.outcome)
    }
}
