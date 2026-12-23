package com.scrollless.debug

import com.scrollless.detection.DetectionResult
import com.scrollless.detection.EventSummary
import com.scrollless.detection.NodeSnapshot
import com.scrollless.detection.ScreenMetrics

/**
 * Pure Kotlin formatter for the DEBUG-ONLY hierarchy inspector.
 *
 * All text-bearing fields are replaced with length placeholders before any output
 * string is constructed. Because [NodeSnapshot] itself stores no raw text strings,
 * screen content cannot enter this formatter at all.
 */
object NodeRedactor {

    fun formatSnapshot(
        label: String,
        timestampIso: String,
        deviceModel: String,
        androidSdk: Int,
        locale: String,
        instagramVersion: String,
        screenMetrics: ScreenMetrics,
        triggerEvent: EventSummary?,
        detectionResult: DetectionResult,
        root: NodeSnapshot?
    ): String {
        val sb = StringBuilder()
        sb.appendLine("=== SCROLLLESS DEBUG SNAPSHOT [$label] ===")
        sb.appendLine("time: $timestampIso")
        sb.appendLine("device: $deviceModel | androidSdk: $androidSdk | locale: $locale")
        sb.appendLine("instagram: $instagramVersion")
        sb.appendLine("screen: ${screenMetrics.widthPx}x${screenMetrics.heightPx}")
        sb.appendLine("prototypeResult: ${detectionResult.classification} (${detectionResult.confidence})")
        sb.appendLine("canCount: ${detectionResult.canCount}")
        if (detectionResult.matchedSignals.isNotEmpty()) {
            sb.appendLine("signals: ${detectionResult.matchedSignals.joinToString(" ; ")}")
        }
        if (triggerEvent != null) {
            sb.appendLine("triggerEvent: ${formatEvent(triggerEvent)}")
        }
        sb.appendLine("--- Redacted View Hierarchy ---")
        if (root == null) {
            sb.appendLine("(no root node available)")
        } else {
            appendNode(sb, root)
        }
        sb.appendLine("=== END SNAPSHOT ===")
        return sb.toString()
    }

    fun formatEvent(event: EventSummary): String {
        return buildString {
            append(event.eventTypeName)
            append(" pkg=").append(event.packageName ?: "null")
            append(" cls=").append(event.className ?: "null")
            append(" win=").append(event.windowId)
            if (event.fromIndex >= 0 || event.toIndex >= 0 || event.itemCount >= 0) {
                append(" idx=").append(event.fromIndex).append("..").append(event.toIndex)
                append("/").append(event.itemCount)
            }
            if (event.scrollX != 0 || event.scrollY != 0 || event.scrollDeltaX != 0 || event.scrollDeltaY != 0) {
                append(" scroll=(").append(event.scrollX).append(",").append(event.scrollY).append(")")
                append(" delta=(").append(event.scrollDeltaX).append(",").append(event.scrollDeltaY).append(")")
            }
            if (event.textItemCount > 0) {
                append(" text=[REDACTED_TEXT_ITEMS count=").append(event.textItemCount).append("]")
            }
            if (event.hasContentDescription) {
                append(" desc=[REDACTED_DESC]")
            }
            append(" t=").append(event.eventTimeMs)
        }
    }

    private fun appendNode(sb: StringBuilder, node: NodeSnapshot) {
        val indent = "  ".repeat(node.depth.coerceAtMost(24))
        sb.append(indent)
        sb.append(node.className)
        if (!node.viewId.isNullOrBlank()) {
            sb.append(" id=").append(node.viewId)
        }
        sb.append(" bounds=[")
            .append(node.bounds.left).append(",").append(node.bounds.top)
            .append("][")
            .append(node.bounds.right).append(",").append(node.bounds.bottom)
            .append("]")

        val flags = buildList {
            if (node.isScrollable) add("scroll")
            if (node.isClickable) add("click")
            if (node.isLongClickable) add("longClick")
            if (node.isSelected) add("selected")
            if (node.isFocused) add("focused")
            if (!node.isVisibleToUser) add("hidden")
            if (node.isCheckable) add(if (node.isChecked) "checked" else "unchecked")
            if (!node.isEnabled) add("disabled")
        }
        if (flags.isNotEmpty()) {
            sb.append(" flags=").append(flags.joinToString(","))
        }

        node.collectionInfo?.let { info ->
            sb.append(" coll=").append(info.rowCount).append("x").append(info.columnCount)
            if (info.hierarchical) sb.append("H")
        }

        // Strict placeholders: NO raw text or descriptions are ever emitted.
        if (node.textLength > 0) {
            sb.append(" text=").append(placeholder("TEXT", node.textLength))
        }
        if (node.contentDescriptionLength > 0) {
            sb.append(" desc=").append(placeholder("DESC", node.contentDescriptionLength))
        }
        if (node.hintTextLength > 0) {
            sb.append(" hint=").append(placeholder("HINT", node.hintTextLength))
        }
        if (node.stateDescriptionLength > 0) {
            sb.append(" state=").append(placeholder("STATE", node.stateDescriptionLength))
        }
        if (node.paneTitleLength > 0) {
            sb.append(" pane=").append(placeholder("PANE", node.paneTitleLength))
        }
        if (node.errorLength > 0) {
            sb.append(" error=").append(placeholder("ERROR", node.errorLength))
        }
        if (node.tooltipTextLength > 0) {
            sb.append(" tooltip=").append(placeholder("TOOLTIP", node.tooltipTextLength))
        }

        if (node.reportedChildCount > node.children.size) {
            sb.append(" (truncated children=").append(node.reportedChildCount).append(")")
        }
        sb.appendLine()

        for (child in node.children) {
            appendNode(sb, child)
        }
    }

    private fun placeholder(kind: String, length: Int): String = "[REDACTED_$kind len=$length]"
}
