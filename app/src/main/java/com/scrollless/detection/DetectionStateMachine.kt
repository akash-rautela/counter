package com.scrollless.detection

/**
 * Pure Kotlin implementation of the Section 3.1 detection state machine.
 * Contains no Android framework dependencies so every transition can be unit tested.
 */
enum class DetectionState {
    IDLE,
    INSTAGRAM_ACTIVE,
    REELS_CANDIDATE,
    REELS_ACTIVE,
    PAUSED
}

sealed interface StateEvent {
    data object InstagramOpened : StateEvent
    data object InstagramLeft : StateEvent
    data object ScreenOff : StateEvent
    data object TransientWindow : StateEvent
    data object ConsentRevoked : StateEvent
    data object ReelsSignalDetected : StateEvent
    data object CandidateConfirmed : StateEvent
    data object CandidateRejected : StateEvent
    data object CandidateTimedOut : StateEvent
    data object SheetOpened : StateEvent
    data object SheetClosed : StateEvent
    data object ReelsClosed : StateEvent
}

data class StateTransitionResult(
    val previousState: DetectionState,
    val currentState: DetectionState,
    val changed: Boolean,
    val shouldSubscribeInstagramEvents: Boolean
)

class DetectionStateMachine(
    initialState: DetectionState = DetectionState.IDLE
) {
    var state: DetectionState = initialState
        private set

    fun onEvent(event: StateEvent): StateTransitionResult {
        val prev = state
        val next = when (event) {
            StateEvent.ScreenOff,
            StateEvent.InstagramLeft,
            StateEvent.ConsentRevoked -> DetectionState.IDLE

            StateEvent.TransientWindow -> prev

            StateEvent.InstagramOpened -> when (prev) {
                DetectionState.IDLE -> DetectionState.INSTAGRAM_ACTIVE
                else -> prev
            }

            StateEvent.ReelsSignalDetected -> when (prev) {
                DetectionState.IDLE -> DetectionState.REELS_CANDIDATE
                DetectionState.INSTAGRAM_ACTIVE -> DetectionState.REELS_CANDIDATE
                DetectionState.REELS_CANDIDATE -> DetectionState.REELS_CANDIDATE
                DetectionState.REELS_ACTIVE -> DetectionState.REELS_ACTIVE
                DetectionState.PAUSED -> DetectionState.PAUSED
            }

            StateEvent.CandidateConfirmed -> when (prev) {
                DetectionState.REELS_CANDIDATE -> DetectionState.REELS_ACTIVE
                else -> prev
            }

            StateEvent.CandidateRejected,
            StateEvent.CandidateTimedOut -> when (prev) {
                DetectionState.REELS_CANDIDATE -> DetectionState.INSTAGRAM_ACTIVE
                else -> prev
            }

            StateEvent.SheetOpened -> when (prev) {
                DetectionState.REELS_ACTIVE -> DetectionState.PAUSED
                else -> prev
            }

            StateEvent.SheetClosed -> when (prev) {
                DetectionState.PAUSED -> DetectionState.REELS_ACTIVE
                else -> prev
            }

            StateEvent.ReelsClosed -> when (prev) {
                DetectionState.REELS_CANDIDATE,
                DetectionState.REELS_ACTIVE,
                DetectionState.PAUSED -> DetectionState.INSTAGRAM_ACTIVE
                else -> prev
            }
        }

        state = next
        return StateTransitionResult(
            previousState = prev,
            currentState = next,
            changed = prev != next,
            shouldSubscribeInstagramEvents = next != DetectionState.IDLE
        )
    }

    fun reset() {
        state = DetectionState.IDLE
    }
}
