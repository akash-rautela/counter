package com.scrollless.debug

import android.content.Context
import android.content.Intent
import com.scrollless.R
import com.scrollless.detection.DetectionResult
import com.scrollless.detection.EventSummary
import com.scrollless.detection.NodeSnapshot
import com.scrollless.detection.ScreenMetrics

/**
 * Debug variant bridge wired to [DebugHierarchyInspector] and [DebugInspectorActivity].
 * Release builds compile the empty no-op stub from src/release/.
 */
object InspectorBridge {
    const val isAvailable: Boolean = true

    fun getButtonLabel(context: Context): String =
        context.getString(R.string.debug_inspector_open)

    fun onInteractionEvent(context: Context, event: EventSummary) {
        DebugHierarchyInspector.recordEvent(context, event)
    }

    fun onTrace(context: Context, tag: String, detail: String) {
        DebugHierarchyInspector.recordTrace(context, tag, detail)
    }

    fun onInstagramEvent(
        context: Context,
        event: EventSummary,
        detectionResult: DetectionResult,
        screenMetrics: ScreenMetrics,
        rootProvider: () -> NodeSnapshot?
    ) {
        DebugHierarchyInspector.onInstagramEvent(
            context = context,
            event = event,
            detectionResult = detectionResult,
            screenMetrics = screenMetrics,
            rootProvider = rootProvider
        )
    }

    fun openInspectorScreen(context: Context) {
        context.startActivity(Intent(context, DebugInspectorActivity::class.java))
    }
}
