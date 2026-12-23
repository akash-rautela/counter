package com.scrollless.debug

import com.scrollless.detection.DetectionConfidence
import com.scrollless.detection.DetectionResult
import com.scrollless.detection.EventSummary
import com.scrollless.detection.NodeBounds
import com.scrollless.detection.NodeSnapshot
import com.scrollless.detection.ScreenClassification
import com.scrollless.detection.ScreenMetrics
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeRedactorTest {

    @Test
    fun emitsRedactedPlaceholdersForAllTextFields() {
        val root = NodeSnapshot(
            depth = 0,
            className = "android.widget.TextView",
            viewId = "com.example:id/sample",
            packageName = "com.instagram.android",
            bounds = NodeBounds(0, 0, 100, 50),
            isScrollable = false,
            isClickable = true,
            isLongClickable = false,
            isSelected = false,
            isFocused = false,
            isVisibleToUser = true,
            isCheckable = false,
            isChecked = false,
            isEnabled = true,
            textLength = 14,
            contentDescriptionLength = 22,
            hintTextLength = 6,
            stateDescriptionLength = 8,
            paneTitleLength = 10,
            errorLength = 5,
            tooltipTextLength = 9,
            collectionInfo = null,
            reportedChildCount = 0,
            children = emptyList()
        )
        val event = EventSummary(
            eventType = 4096,
            eventTypeName = "VIEW_SCROLLED",
            packageName = "com.instagram.android",
            className = "androidx.recyclerview.widget.RecyclerView",
            windowId = 42,
            fromIndex = 1,
            toIndex = 1,
            itemCount = 10,
            scrollX = 0,
            scrollY = 2400,
            scrollDeltaX = 0,
            scrollDeltaY = 2400,
            textItemCount = 2,
            hasContentDescription = true,
            eventTimeMs = 123456L
        )
        val output = NodeRedactor.formatSnapshot(
            label = "REELS",
            timestampIso = "2026-12-23 12:30:00.000",
            deviceModel = "TestDevice",
            androidSdk = 36,
            locale = "en-US",
            instagramVersion = "0.0.0 (1)",
            screenMetrics = ScreenMetrics(1080, 2400),
            triggerEvent = event,
            detectionResult = DetectionResult(
                classification = ScreenClassification.POSSIBLE_REELS,
                confidence = DetectionConfidence.STRUCTURAL_HEURISTIC,
                matchedSignals = listOf("heuristic signal"),
                canCount = false
            ),
            root = root
        )

        assertTrue(output.contains("[REDACTED_TEXT len=14]"))
        assertTrue(output.contains("[REDACTED_DESC len=22]"))
        assertTrue(output.contains("[REDACTED_HINT len=6]"))
        assertTrue(output.contains("[REDACTED_STATE len=8]"))
        assertTrue(output.contains("[REDACTED_PANE len=10]"))
        assertTrue(output.contains("[REDACTED_ERROR len=5]"))
        assertTrue(output.contains("[REDACTED_TOOLTIP len=9]"))
        assertTrue(output.contains("[REDACTED_TEXT_ITEMS count=2]"))
        assertTrue(output.contains("[REDACTED_DESC]"))
    }
}
