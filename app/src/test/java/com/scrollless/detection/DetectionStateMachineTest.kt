package com.scrollless.detection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectionStateMachineTest {

    @Test
    fun startsIdleAndDoesNotSubscribeToInstagramEvents() {
        val sm = DetectionStateMachine()
        assertEquals(DetectionState.IDLE, sm.state)

        val result = sm.onEvent(StateEvent.TransientWindow)
        assertEquals(DetectionState.IDLE, result.currentState)
        assertFalse(result.shouldSubscribeInstagramEvents)
    }

    @Test
    fun followsReelsLifecycleAndPauseResume() {
        val sm = DetectionStateMachine()

        val opened = sm.onEvent(StateEvent.InstagramOpened)
        assertEquals(DetectionState.INSTAGRAM_ACTIVE, opened.currentState)
        assertTrue(opened.changed)
        assertTrue(opened.shouldSubscribeInstagramEvents)

        val candidate = sm.onEvent(StateEvent.ReelsSignalDetected)
        assertEquals(DetectionState.REELS_CANDIDATE, candidate.currentState)

        val active = sm.onEvent(StateEvent.CandidateConfirmed)
        assertEquals(DetectionState.REELS_ACTIVE, active.currentState)

        val transient = sm.onEvent(StateEvent.TransientWindow)
        assertEquals(DetectionState.REELS_ACTIVE, transient.currentState)
        assertFalse(transient.changed)

        val paused = sm.onEvent(StateEvent.SheetOpened)
        assertEquals(DetectionState.PAUSED, paused.currentState)

        val resumed = sm.onEvent(StateEvent.SheetClosed)
        assertEquals(DetectionState.REELS_ACTIVE, resumed.currentState)

        val backToApp = sm.onEvent(StateEvent.ReelsClosed)
        assertEquals(DetectionState.INSTAGRAM_ACTIVE, backToApp.currentState)
    }

    @Test
    fun candidateRejectionAndTimeoutReturnToInstagramActive() {
        val sm = DetectionStateMachine()
        sm.onEvent(StateEvent.InstagramOpened)
        sm.onEvent(StateEvent.ReelsSignalDetected)

        val rejected = sm.onEvent(StateEvent.CandidateRejected)
        assertEquals(DetectionState.INSTAGRAM_ACTIVE, rejected.currentState)

        sm.onEvent(StateEvent.ReelsSignalDetected)
        val timedOut = sm.onEvent(StateEvent.CandidateTimedOut)
        assertEquals(DetectionState.INSTAGRAM_ACTIVE, timedOut.currentState)
    }

    @Test
    fun screenOffInstagramLeftAndConsentRevokedAlwaysReturnIdle() {
        val activeStates = listOf(
            DetectionState.INSTAGRAM_ACTIVE,
            DetectionState.REELS_CANDIDATE,
            DetectionState.REELS_ACTIVE,
            DetectionState.PAUSED
        )
        val resetEvents = listOf(
            StateEvent.ScreenOff,
            StateEvent.InstagramLeft,
            StateEvent.ConsentRevoked
        )

        for (initial in activeStates) {
            for (resetEvent in resetEvents) {
                val sm = DetectionStateMachine(initial)
                val res = sm.onEvent(resetEvent)
                assertEquals(DetectionState.IDLE, res.currentState)
                assertFalse(res.shouldSubscribeInstagramEvents)
            }
        }
    }

    @Test
    fun sheetOpenedOnlyPausesFromReelsActive() {
        val sm = DetectionStateMachine(DetectionState.INSTAGRAM_ACTIVE)
        val res = sm.onEvent(StateEvent.SheetOpened)
        assertEquals(DetectionState.INSTAGRAM_ACTIVE, res.currentState)
        assertFalse(res.changed)
    }
}
