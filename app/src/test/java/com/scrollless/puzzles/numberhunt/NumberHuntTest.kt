package com.scrollless.puzzles.numberhunt

import com.scrollless.puzzles.core.PuzzleDifficulty
import com.scrollless.puzzles.core.PuzzleOutcome
import com.scrollless.puzzles.core.PuzzlePhase
import com.scrollless.tracking.Clock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

class NumberHuntTest {

    private class FakeClock(
        var elapsed: Long = 1_000L,
        var wall: Long = 1_700_000_000_000L
    ) : Clock {
        override fun elapsedRealtimeMs(): Long = elapsed
        override fun wallClockMs(): Long = wall
        override fun localDate(): LocalDate = LocalDate.of(2026, 12, 28)
        override fun zoneId(): ZoneId = ZoneId.of("Asia/Kolkata")
    }

    @Test
    fun staticLayoutContainsOneToSeventyExactlyOnceAndIsDeterministic() {
        val a = NumberHuntLayoutBuilder.build(seed = 12345L, availableWidthDp = 360f, availableHeightDp = 360f)
        val b = NumberHuntLayoutBuilder.build(seed = 12345L, availableWidthDp = 360f, availableHeightDp = 360f)
        val c = NumberHuntLayoutBuilder.build(seed = 99999L, availableWidthDp = 360f, availableHeightDp = 360f)

        assertEquals(70, a.nodes.size)
        assertEquals((1..70).toSet(), a.nodes.map { it.value }.toSet())
        assertEquals(a.nodes, b.nodes)
        assertNotEquals(a.nodes.map { it.value }, c.nodes.map { it.value })
        // Numbers get smaller toward center and are always >= 14sp.
        val centerFont = a.nodes.first { it.ringIndex == 0 }.fontSizeSp
        val outerFont = a.nodes.first { it.ringIndex == 5 }.fontSizeSp
        assertTrue(centerFont >= 14f)
        assertTrue(outerFont > centerFont)
    }

    @Test
    fun feasibilityPassesOnMotoG54WidthAndRejectsSmallScreenOrHugeFontScale() {
        val cfg = NumberHuntConfig.forDifficulty(PuzzleDifficulty.LOW_HIGH)
        val goodLayout = NumberHuntLayoutBuilder.build(seed = 7L, availableWidthDp = 360f, availableHeightDp = 360f, fontScale = 1.0f)
        val good = NumberHuntFeasibility.check(goodLayout, cfg, rotationEnabled = true)
        assertTrue("Expected feasible on 360dp: ${good.reason}", good.feasible)
        assertTrue(good.minSpacingObservedDp >= 32f)

        val smallLayout = NumberHuntLayoutBuilder.build(seed = 7L, availableWidthDp = 300f, availableHeightDp = 300f, fontScale = 1.0f)
        val small = NumberHuntFeasibility.check(smallLayout, cfg, rotationEnabled = true)
        assertFalse(small.feasible)

        val bigFontLayout = NumberHuntLayoutBuilder.build(seed = 7L, availableWidthDp = 360f, availableHeightDp = 360f, fontScale = 2.5f)
        val bigFont = NumberHuntFeasibility.check(bigFontLayout, cfg, rotationEnabled = true)
        assertFalse(bigFont.feasible)
    }

    @Test
    fun alternatingRotationDirectionsAndSpacingHoldAcrossManySeedsAndTimes() {
        val cfg = NumberHuntConfig.forDifficulty(PuzzleDifficulty.HIGH)
        val sampleTimes = (0..45_000 step 2_500).map { it.toLong() }
        for (seed in 1L..25L) {
            val layout = NumberHuntLayoutBuilder.build(seed, availableWidthDp = 360f, availableHeightDp = 360f)
            val report = NumberHuntFeasibility.check(layout, cfg, rotationEnabled = true, sampleTimesMs = sampleTimes)
            assertTrue("Seed $seed failed feasibility: ${report.reason}", report.feasible)

            // Verify alternating directions from outer (5) clockwise inward.
            assertEquals(1, layout.nodes.first { it.ringIndex == 5 }.ringDirection)
            assertEquals(-1, layout.nodes.first { it.ringIndex == 4 }.ringDirection)
            assertEquals(1, layout.nodes.first { it.ringIndex == 3 }.ringDirection)
            assertEquals(-1, layout.nodes.first { it.ringIndex == 2 }.ringDirection)
            assertEquals(1, layout.nodes.first { it.ringIndex == 1 }.ringDirection)
            assertEquals(0, layout.nodes.first { it.ringIndex == 0 }.ringDirection)
        }
    }

    @Test
    fun staticGameplayOrderCompletedIgnoreEmptySpaceAndSuccess() {
        val clock = FakeClock(elapsed = 10_000L)
        val cfg = NumberHuntConfig.forDifficulty(PuzzleDifficulty.LOW_HIGH)
        val layout = NumberHuntLayoutBuilder.build(42L, 360f, 360f)
        val engine = NumberHuntEngine("id1", PuzzleDifficulty.LOW_HIGH, 42L, cfg, layout, rotationEnabled = false, clock = clock)

        assertEquals(PuzzlePhase.INSTRUCTION, engine.phase)
        engine.start(10_000L)
        assertEquals(PuzzlePhase.PLAYING, engine.phase)

        // Tap far outside circle -> ignored.
        assertEquals(NumberHuntTapFeedback.Ignored, engine.onTapDp(5f, 5f, 10_500L))

        val cx = layout.widthDp / 2f
        val cy = layout.heightDp / 2f
        for (target in 1..cfg.targetCount) {
            val node = layout.nodes.first { it.value == target }
            val fb = engine.onTapDp(node.xDpAt(cx, 0L, 0f, false), node.yDpAt(cy, 0L, 0f, false), 11_000L + target * 500L)
            assertTrue(fb is NumberHuntTapFeedback.Correct)
            if (target == 1) {
                // Re-tapping completed number 1 does nothing.
                val repeat = engine.onTapDp(node.xDpAt(cx, 0L, 0f, false), node.yDpAt(cy, 0L, 0f, false), 12_000L)
                assertEquals(NumberHuntTapFeedback.Ignored, repeat)
            }
        }

        assertEquals(PuzzlePhase.COMPLETED, engine.phase)
        assertEquals(PuzzleOutcome.SUCCESS, engine.terminalResult()?.outcome)
    }

    @Test
    fun movingHitDetectionMistakeLimitAndDeadlineExpiry() {
        val clock = FakeClock(elapsed = 1_000L)
        val cfg = NumberHuntConfig.forDifficulty(PuzzleDifficulty.HIGH) // maxMistakes = 2, 10 deg/s
        val layout = NumberHuntLayoutBuilder.build(99L, 360f, 360f)
        val engine = NumberHuntEngine("id2", PuzzleDifficulty.HIGH, 99L, cfg, layout, rotationEnabled = true, clock = clock)
        engine.start(1_000L)

        val cx = layout.widthDp / 2f
        val cy = layout.heightDp / 2f
        val n1 = layout.nodes.first { it.value == 1 && it.ringIndex >= 0 }
        val elapsedAtTap = 15_000L
        // Ensure moving node actually moved if not center.
        val movingNode = layout.nodes.first { it.ringIndex == 5 }
        val oldX = movingNode.xDpAt(cx, 0L, cfg.rotationSpeedDegPerSec, true)
        val newX = movingNode.xDpAt(cx, elapsedAtTap, cfg.rotationSpeedDegPerSec, true)
        assertTrue(abs(newX - oldX) > 1f)

        // Tap exact moving position of number 1 at t = 15s.
        val ok = engine.onTapDp(
            n1.xDpAt(cx, elapsedAtTap, cfg.rotationSpeedDegPerSec, true),
            n1.yDpAt(cy, elapsedAtTap, cfg.rotationSpeedDegPerSec, true),
            1_000L + elapsedAtTap
        )
        assertTrue(ok is NumberHuntTapFeedback.Correct)

        // Wrong tap #1 (not failed yet, Expert allows 2 mistakes -> fails on 2nd).
        val wrongNode = layout.nodes.first { it.value == 70 }
        val w1 = engine.onTapDp(
            wrongNode.xDpAt(cx, 16_000L, cfg.rotationSpeedDegPerSec, true),
            wrongNode.yDpAt(cy, 16_000L, cfg.rotationSpeedDegPerSec, true),
            17_000L
        )
        assertTrue(w1 is NumberHuntTapFeedback.Wrong && !w1.failed)

        // Wrong tap #2 -> FAILURE!
        val w2 = engine.onTapDp(
            wrongNode.xDpAt(cx, 17_000L, cfg.rotationSpeedDegPerSec, true),
            wrongNode.yDpAt(cy, 17_000L, cfg.rotationSpeedDegPerSec, true),
            18_000L
        )
        assertTrue(w2 is NumberHuntTapFeedback.Wrong && w2.failed)
        assertEquals(PuzzleOutcome.FAILURE, engine.terminalResult()?.outcome)

        // Deadline expiry test: tap at exact deadline never produces SUCCESS.
        val e2 = NumberHuntEngine("id3", PuzzleDifficulty.LOW_HIGH, 99L, NumberHuntConfig.forDifficulty(PuzzleDifficulty.LOW_HIGH), layout, true, clock)
        e2.start(10_000L)
        val target1 = layout.nodes.first { it.value == 1 }
        val atDeadline = e2.onTapDp(
            target1.xDpAt(cx, 42_000L, 8f, true),
            target1.yDpAt(cy, 42_000L, 8f, true),
            52_000L
        )
        assertEquals(NumberHuntTapFeedback.Expired, atDeadline)
        assertEquals(PuzzleOutcome.FAILURE, e2.terminalResult()?.outcome)
    }

    @Test
    fun cancellationReturnsSingleTerminalResultAndNeverDuplicates() {
        val clock = FakeClock(elapsed = 5_000L)
        val cfg = NumberHuntConfig.forDifficulty(PuzzleDifficulty.LOW_HIGH)
        val layout = NumberHuntLayoutBuilder.build(55L, 360f, 360f)
        val engine = NumberHuntEngine("id4", PuzzleDifficulty.LOW_HIGH, 55L, cfg, layout, true, clock)
        engine.start(5_000L)
        val first = engine.cancel(PuzzleOutcome.CANCELLED_USER_LEFT, 9_000L)
        val second = engine.cancel(PuzzleOutcome.CANCELLED_INTERRUPTED, 12_000L)
        assertEquals(PuzzleOutcome.CANCELLED_USER_LEFT, first.outcome)
        assertEquals(first, second)
    }
}
