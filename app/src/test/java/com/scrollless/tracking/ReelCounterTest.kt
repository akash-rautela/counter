package com.scrollless.tracking

import com.scrollless.detection.DetectionSignatures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReelCounterTest {

    @Test
    fun defaultDwellIsTwoSeconds() {
        assertEquals(2_000L, DetectionSignatures.MIN_REEL_DWELL_MS)

        val counter = ReelCounter()
        assertTrue(counter.onCandidateReel("r1", nowElapsedMs = 0L))
        assertFalse(counter.confirmPendingReel("r1", nowElapsedMs = 1_900L))
        assertTrue(counter.confirmPendingReel("r1", nowElapsedMs = 2_000L))
    }

    @Test
    fun requiresTwoSecondDwellAndRejectsFastFlick() {
        val counter = ReelCounter(minDwellMs = 2_000L, minCountIntervalMs = 1_000L)

        assertTrue(counter.onCandidateReel("r1", nowElapsedMs = 0L))
        assertFalse(counter.confirmPendingReel("r1", nowElapsedMs = 1_500L))

        // User flicks to r2 at 1.6s -> r1 is cancelled.
        assertTrue(counter.onCandidateReel("r2", nowElapsedMs = 1_600L))
        assertFalse(counter.confirmPendingReel("r1", nowElapsedMs = 3_000L))

        // r2 stays >= 2s (1600 -> 3600).
        assertTrue(counter.confirmPendingReel("r2", nowElapsedMs = 3_600L))
    }

    @Test
    fun blocksDuplicateKeysAndEnforcesOnePerSecondSafeguard() {
        val counter = ReelCounter(minDwellMs = 1_000L, minCountIntervalMs = 1_000L)

        assertTrue(counter.onCandidateReel("r1", nowElapsedMs = 0L))
        assertTrue(counter.confirmPendingReel("r1", nowElapsedMs = 1_000L))

        assertFalse(counter.onCandidateReel("r1", nowElapsedMs = 5_000L))
        assertFalse(counter.confirmPendingReel("r1", nowElapsedMs = 6_000L))

        assertTrue(counter.onCandidateReel("r2", nowElapsedMs = 500L))
        assertFalse(counter.confirmPendingReel("r2", nowElapsedMs = 1_500L))
        assertTrue(counter.confirmPendingReel("r2", nowElapsedMs = 2_000L))
    }

    @Test
    fun resetSessionClearsSeenKeys() {
        val counter = ReelCounter(minDwellMs = 2_000L, minCountIntervalMs = 1_000L)
        assertTrue(counter.onCandidateReel("r1", 0L))
        assertTrue(counter.confirmPendingReel("r1", 2_000L))
        counter.resetSession()

        assertTrue(counter.onCandidateReel("r1", 3_000L))
        assertTrue(counter.confirmPendingReel("r1", 5_000L))
    }
}
