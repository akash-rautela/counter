package com.scrollless.debug

import android.content.Context
import com.scrollless.detection.DetectionResult
import com.scrollless.detection.EventSummary
import com.scrollless.detection.NodeSnapshot
import com.scrollless.detection.ScreenMetrics

/**
 * Release variant no-op stub.
 * Guarantees the debug hierarchy inspector does not exist in release builds.
 */
object InspectorBridge {
    const val isAvailable: Boolean = false

    fun getButtonLabel(context: Context): String = ""

    fun onInteractionEvent(context: Context, event: EventSummary) = Unit

    fun onTrace(context: Context, tag: String, detail: String) = Unit

    fun onInstagramEvent(
        context: Context,
        event: EventSummary,
        detectionResult: DetectionResult,
        screenMetrics: ScreenMetrics,
        rootProvider: () -> NodeSnapshot?
    ) = Unit

    fun openInspectorScreen(context: Context) = Unit
}
