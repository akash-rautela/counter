package com.scrollless.detection

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class LiveDetectionSnapshot(
    val serviceConnected: Boolean = false,
    val state: DetectionState = DetectionState.IDLE,
    val classification: ScreenClassification = ScreenClassification.NOT_INSTAGRAM,
    val confidence: DetectionConfidence = DetectionConfidence.NONE,
    val matchedSignals: List<String> = emptyList(),
    val lastInteractionSummary: String = "None yet"
)

/**
 * In-memory only live status bridge for Phase 1 testing.
 * Contains no screen content and is never persisted to disk.
 */
object LiveDetectionState {
    private val _state = MutableStateFlow(LiveDetectionSnapshot())
    val state: StateFlow<LiveDetectionSnapshot> = _state.asStateFlow()

    fun updateServiceConnected(connected: Boolean) {
        _state.value = if (connected) {
            _state.value.copy(serviceConnected = true)
        } else {
            LiveDetectionSnapshot(serviceConnected = false)
        }
    }

    fun updateDetection(
        detectionState: DetectionState,
        result: DetectionResult
    ) {
        _state.value = _state.value.copy(
            state = detectionState,
            classification = result.classification,
            confidence = result.confidence,
            matchedSignals = result.matchedSignals
        )
    }

    fun updateInteraction(summary: String) {
        _state.value = _state.value.copy(lastInteractionSummary = summary)
    }

    fun resetToIdle() {
        _state.value = _state.value.copy(
            state = DetectionState.IDLE,
            classification = ScreenClassification.NOT_INSTAGRAM,
            confidence = DetectionConfidence.NONE,
            matchedSignals = emptyList()
        )
    }
}
