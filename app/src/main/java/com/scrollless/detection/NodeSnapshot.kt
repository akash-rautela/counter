package com.scrollless.detection

/**
 * Pure Kotlin structural representation of an accessibility node.
 *
 * Privacy invariant: this model intentionally has NO fields for raw text,
 * contentDescription, hintText, stateDescription, paneTitle, error, or tooltipText.
 * Only lengths and presence flags are represented so screen content cannot be retained or logged.
 */
data class NodeBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
}

data class NodeCollectionInfo(
    val rowCount: Int,
    val columnCount: Int,
    val hierarchical: Boolean
)

data class NodeSnapshot(
    val depth: Int,
    val className: String,
    val viewId: String?,
    val packageName: String?,
    val bounds: NodeBounds,
    val isScrollable: Boolean,
    val isClickable: Boolean,
    val isLongClickable: Boolean,
    val isSelected: Boolean,
    val isFocused: Boolean,
    val isVisibleToUser: Boolean,
    val isCheckable: Boolean,
    val isChecked: Boolean,
    val isEnabled: Boolean,
    val textLength: Int,
    val contentDescriptionLength: Int,
    val hintTextLength: Int,
    val stateDescriptionLength: Int,
    val paneTitleLength: Int,
    val errorLength: Int,
    val tooltipTextLength: Int,
    val collectionInfo: NodeCollectionInfo?,
    val reportedChildCount: Int,
    val children: List<NodeSnapshot>
)

data class ScreenMetrics(
    val widthPx: Int,
    val heightPx: Int
)

/**
 * Redacted summary of a single AccessibilityEvent for detection and Phase 1 debugging.
 */
data class EventSummary(
    val eventType: Int,
    val eventTypeName: String,
    val packageName: String?,
    val className: String?,
    val windowId: Int,
    val fromIndex: Int,
    val toIndex: Int,
    val itemCount: Int,
    val scrollX: Int,
    val scrollY: Int,
    val scrollDeltaX: Int,
    val scrollDeltaY: Int,
    val textItemCount: Int,
    val hasContentDescription: Boolean,
    val eventTimeMs: Long
)
