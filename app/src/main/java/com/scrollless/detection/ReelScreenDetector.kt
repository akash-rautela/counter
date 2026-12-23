package com.scrollless.detection

/**
 * Screen classifier backed by verified Instagram 461.0.0.0.0 signatures with
 * structural fallbacks for Phase 1 debugging.
 *
 * Fail-closed invariant: [DetectionResult.canCount] is true ONLY when a verified
 * visible Reels viewer signature matches onscreen (if an Instagram update breaks the
 * signature, counting stops automatically).
 */
enum class ScreenClassification {
    NOT_INSTAGRAM,
    UNKNOWN,
    POSSIBLE_REELS,
    POSSIBLE_HOME_FEED,
    POSSIBLE_OVERLAY_SHEET
}

enum class DetectionConfidence {
    NONE,
    STRUCTURAL_HEURISTIC,
    VERIFIED_SIGNATURE
}

data class DetectionResult(
    val classification: ScreenClassification,
    val confidence: DetectionConfidence,
    val matchedSignals: List<String>,
    val canCount: Boolean = false
)

class ReelScreenDetector(
    private val signatures: DetectionSignatures = DetectionSignatures
) {
    fun classify(
        root: NodeSnapshot?,
        metrics: ScreenMetrics,
        lastEvent: EventSummary? = null
    ): DetectionResult {
        if (root == null) {
            return DetectionResult(
                classification = ScreenClassification.UNKNOWN,
                confidence = DetectionConfidence.NONE,
                matchedSignals = listOf("No active window root node available."),
                canCount = false
            )
        }

        if (root.packageName != null && !signatures.isSupportedPackage(root.packageName)) {
            return DetectionResult(
                classification = ScreenClassification.NOT_INSTAGRAM,
                confidence = DetectionConfidence.NONE,
                matchedSignals = listOf("Foreground package is not Instagram, Instagram Lite, or YouTube."),
                canCount = false
            )
        }

        if (metrics.widthPx <= 0 || metrics.heightPx <= 0) {
            return DetectionResult(
                classification = ScreenClassification.UNKNOWN,
                confidence = DetectionConfidence.NONE,
                matchedSignals = listOf("Invalid screen metrics."),
                canCount = false
            )
        }

        val allNodes = flatten(root)
        val visibleNodes = allNodes.filter { isVisibleOnScreen(it, metrics) }
        val visibleViewIds = visibleNodes.mapNotNull { it.viewId }.toSet()

        if (root.packageName == signatures.INSTAGRAM_LITE_PACKAGE) {
            return classifyInstagramLite(visibleNodes, visibleViewIds, metrics)
        }
        if (root.packageName == signatures.YOUTUBE_PACKAGE) {
            return classifyYouTube(visibleNodes, visibleViewIds, metrics)
        }

        // 1) Verified comments/share sheet overlay check (placeholder until captured).
        val verifiedSheetMatch = visibleViewIds.intersect(signatures.commentsOrShareSheetViewIds)
        if (verifiedSheetMatch.isNotEmpty()) {
            return DetectionResult(
                classification = ScreenClassification.POSSIBLE_OVERLAY_SHEET,
                confidence = DetectionConfidence.VERIFIED_SIGNATURE,
                matchedSignals = listOf("Verified sheet view IDs: ${verifiedSheetMatch.joinToString()}"),
                canCount = false
            )
        }

        // Bottom-anchored modal sheet heuristic (comments/share covering lower screen).
        val modalSheet = visibleNodes.firstOrNull { node ->
            node.depth in 1..4 &&
                node.bounds.width.toFloat() / metrics.widthPx >= signatures.SHEET_MIN_WIDTH_RATIO &&
                node.bounds.bottom >= (metrics.heightPx * 0.90f).toInt() &&
                (node.bounds.height.toFloat() / metrics.heightPx) in
                signatures.SHEET_MIN_HEIGHT_RATIO..signatures.SHEET_MAX_HEIGHT_RATIO &&
                node.bounds.top > (metrics.heightPx * 0.18f).toInt() &&
                node.children.any { it.isScrollable }
        }
        if (modalSheet != null) {
            return DetectionResult(
                classification = ScreenClassification.POSSIBLE_OVERLAY_SHEET,
                confidence = DetectionConfidence.STRUCTURAL_HEURISTIC,
                matchedSignals = listOf("Bottom-anchored scrollable sheet detected (heuristic)"),
                canCount = false
            )
        }

        // 2) Verified visible Reels viewer signature (Instagram 461.0.0.0.0).
        val visibleReelsPager = visibleNodes.firstOrNull { node ->
            node.viewId in signatures.reelsContainerViewIds &&
                (node.bounds.width.toFloat() / metrics.widthPx) >= signatures.REELS_PAGER_MIN_WIDTH_RATIO &&
                (node.bounds.height.toFloat() / metrics.heightPx) >= signatures.REELS_PAGER_MIN_HEIGHT_RATIO
        }
        if (visibleReelsPager != null) {
            val matchedMarkers = visibleViewIds.intersect(signatures.reelsMarkerViewIds)
            val reelsTabSelected = visibleNodes.any {
                it.viewId == signatures.REELS_TAB_VIEW_ID && it.isSelected
            }
            val signals = buildList {
                add("Visible Reels pager: ${visibleReelsPager.viewId}")
                if (matchedMarkers.isNotEmpty()) {
                    add("Visible Reels markers: ${matchedMarkers.joinToString()}")
                }
                if (reelsTabSelected) {
                    add("Bottom tab clips_tab is selected")
                }
            }
            // Fail closed unless the Reels pager AND at least one marker (or selected tab) match.
            val stronglyConfirmed = matchedMarkers.isNotEmpty() || reelsTabSelected
            return DetectionResult(
                classification = ScreenClassification.POSSIBLE_REELS,
                confidence = if (stronglyConfirmed) {
                    DetectionConfidence.VERIFIED_SIGNATURE
                } else {
                    DetectionConfidence.STRUCTURAL_HEURISTIC
                },
                matchedSignals = signals,
                canCount = stronglyConfirmed
            )
        }

        // 3) Verified visible Home feed check (only when Reels pager is NOT visible onscreen).
        val visibleHomeMatch = visibleViewIds.intersect(signatures.homeFeedContainerViewIds)
        val homeTabSelected = visibleNodes.any {
            it.viewId == signatures.HOME_FEED_TAB_VIEW_ID && it.isSelected
        }
        if (visibleHomeMatch.isNotEmpty() || homeTabSelected) {
            val signals = buildList {
                if (visibleHomeMatch.isNotEmpty()) {
                    add("Visible Home feed IDs: ${visibleHomeMatch.joinToString()}")
                }
                if (homeTabSelected) {
                    add("Bottom tab feed_tab is selected")
                }
            }
            return DetectionResult(
                classification = ScreenClassification.POSSIBLE_HOME_FEED,
                confidence = DetectionConfidence.STRUCTURAL_HEURISTIC,
                matchedSignals = signals,
                canCount = false
            )
        }

        // 4) Fallback structural heuristics (never eligible for counting).
        val signals = mutableListOf<String>()
        val fullScreenScrollables = visibleNodes.filter { node ->
            node.className in signatures.scrollableContainerClassNames &&
                node.viewId != signatures.SWIPEABLE_TAB_PAGER_VIEW_ID &&
                (node.bounds.width.toFloat() / metrics.widthPx) >= signatures.FULL_SCREEN_MIN_WIDTH_RATIO &&
                (node.bounds.height.toFloat() / metrics.heightPx) >= signatures.FULL_SCREEN_MIN_HEIGHT_RATIO
        }

        val hasFullScreenPager = fullScreenScrollables.any { it.className in signatures.pagerClassNames }
        val fullScreenDirectChildCount = fullScreenScrollables
            .flatMap { it.children }
            .count { child ->
                isVisibleOnScreen(child, metrics) &&
                    (child.bounds.width.toFloat() / metrics.widthPx) >= signatures.FULL_SCREEN_MIN_WIDTH_RATIO &&
                    (child.bounds.height.toFloat() / metrics.heightPx) >= signatures.FULL_SCREEN_MIN_HEIGHT_RATIO
            }

        val hasHorizontalScrollableAtTop = visibleNodes.any { node ->
            node.isScrollable &&
                node.bounds.top < (metrics.heightPx * 0.25f).toInt() &&
                node.bounds.height < (metrics.heightPx * 0.25f).toInt() &&
                node.bounds.width >= (metrics.widthPx * 0.70f).toInt()
        }

        val bottomNavTabCount = visibleNodes.count { node ->
            node.isClickable &&
                node.bounds.top >= (metrics.heightPx * signatures.BOTTOM_NAV_TOP_RATIO).toInt() &&
                node.bounds.height <= (metrics.heightPx * 0.14f).toInt() &&
                node.bounds.width in (metrics.widthPx / 10)..(metrics.widthPx / 3)
        }

        val hasVerticalMultipleItems = fullScreenScrollables.any { container ->
            val info = container.collectionInfo
            (info != null && info.rowCount >= 2 && info.columnCount <= 1) ||
                container.children.count {
                    isVisibleOnScreen(it, metrics) && it.bounds.height < (metrics.heightPx * 0.75f).toInt()
                } >= 2
        }

        if (hasFullScreenPager) signals += "Full-screen ViewPager/ViewPager2 container"
        if (fullScreenDirectChildCount >= 1) signals += "Scrollable container has full-screen child ($fullScreenDirectChildCount)"
        if (hasHorizontalScrollableAtTop) signals += "Top horizontal scrollable band (possible Stories tray)"
        if (bottomNavTabCount >= 4) signals += "Bottom clickable tab strip ($bottomNavTabCount items)"
        if (hasVerticalMultipleItems) signals += "Vertical container shows multiple shorter items"
        if (lastEvent != null && lastEvent.itemCount > 0 && lastEvent.fromIndex == lastEvent.toIndex) {
            signals += "Single-item pager scroll index (${lastEvent.fromIndex}/${lastEvent.itemCount})"
        }

        if (hasHorizontalScrollableAtTop && !hasFullScreenPager && fullScreenDirectChildCount == 0) {
            return DetectionResult(
                classification = ScreenClassification.POSSIBLE_HOME_FEED,
                confidence = DetectionConfidence.STRUCTURAL_HEURISTIC,
                matchedSignals = signals,
                canCount = false
            )
        }

        if (hasFullScreenPager || (fullScreenDirectChildCount >= 1 && !hasHorizontalScrollableAtTop)) {
            return DetectionResult(
                classification = ScreenClassification.POSSIBLE_REELS,
                confidence = DetectionConfidence.STRUCTURAL_HEURISTIC,
                matchedSignals = signals,
                canCount = false
            )
        }

        if (hasVerticalMultipleItems && bottomNavTabCount >= 4) {
            return DetectionResult(
                classification = ScreenClassification.POSSIBLE_HOME_FEED,
                confidence = DetectionConfidence.STRUCTURAL_HEURISTIC,
                matchedSignals = signals,
                canCount = false
            )
        }

        return DetectionResult(
            classification = ScreenClassification.UNKNOWN,
            confidence = DetectionConfidence.NONE,
            matchedSignals = if (signals.isEmpty()) {
                listOf("Inconclusive (visibleNodes=${visibleNodes.size}, totalNodes=${allNodes.size}).")
            } else {
                signals
            },
            canCount = false
        )
    }

    private fun classifyInstagramLite(
        visibleNodes: List<NodeSnapshot>,
        visibleViewIds: Set<String>,
        metrics: ScreenMetrics
    ): DetectionResult {
        // Optional explicit ID matches if a future Lite build exposes them.
        val verifiedReelsMatch = visibleViewIds.intersect(signatures.liteReelsContainerViewIds)
        if (verifiedReelsMatch.isNotEmpty()) {
            val markers = visibleViewIds.intersect(signatures.liteReelsMarkerViewIds)
            val confirmed = markers.isNotEmpty()
            return DetectionResult(
                classification = ScreenClassification.POSSIBLE_REELS,
                confidence = if (confirmed) {
                    DetectionConfidence.VERIFIED_SIGNATURE
                } else {
                    DetectionConfidence.STRUCTURAL_HEURISTIC
                },
                matchedSignals = listOf("Instagram Lite Reels IDs: ${verifiedReelsMatch.joinToString()}"),
                canCount = confirmed
            )
        }

        val verifiedHomeMatch = visibleViewIds.intersect(signatures.liteHomeFeedContainerViewIds)
        if (verifiedHomeMatch.isNotEmpty()) {
            return DetectionResult(
                classification = ScreenClassification.POSSIBLE_HOME_FEED,
                confidence = DetectionConfidence.STRUCTURAL_HEURISTIC,
                matchedSignals = listOf("Instagram Lite Home IDs: ${verifiedHomeMatch.joinToString()}"),
                canCount = false
            )
        }

        // Verified structural signature from Instagram Lite 543.0.0.6.108 (1137258343):
        // - Full-screen vertical RecyclerView (width >= 85%, height >= 72% of screen)
        // - Exactly 1 visible full-screen ViewGroup child (>= 90% of RecyclerView height)
        //   and no second visible substantial child (> 12% of screen height)
        // - Right-edge vertical stack of >= 4 clickable action controls (left >= 85% width)
        val fullScreenRecycler = visibleNodes.firstOrNull { node ->
            node.className == signatures.LITE_REELS_LIST_CLASS &&
                node.isScrollable &&
                node.bounds.width.toFloat() / metrics.widthPx >= signatures.FULL_SCREEN_MIN_WIDTH_RATIO &&
                node.bounds.height.toFloat() / metrics.heightPx >= signatures.FULL_SCREEN_MIN_HEIGHT_RATIO
        }

        if (fullScreenRecycler != null) {
            val visibleChildren = fullScreenRecycler.children.filter { isVisibleOnScreen(it, metrics) }
            val fullScreenChildren = visibleChildren.filter { child ->
                child.className == signatures.LITE_FULL_SCREEN_CHILD_CLASS &&
                    child.bounds.width.toFloat() / metrics.widthPx >= signatures.FULL_SCREEN_MIN_WIDTH_RATIO &&
                    child.bounds.height.toFloat() / fullScreenRecycler.bounds.height >= signatures.LITE_CHILD_FULL_HEIGHT_RATIO
            }
            val otherSubstantialChildren = visibleChildren.count { child ->
                child !in fullScreenChildren &&
                    child.bounds.height.toFloat() / metrics.heightPx > signatures.LITE_OTHER_CHILD_MAX_HEIGHT_RATIO
            }

            val rightUfiCount = visibleNodes.count { node ->
                node.isClickable &&
                    node.bounds.left.toFloat() / metrics.widthPx >= signatures.LITE_RIGHT_UFI_MIN_LEFT_RATIO &&
                    node.bounds.width.toFloat() / metrics.widthPx <= signatures.LITE_RIGHT_UFI_MAX_WIDTH_RATIO &&
                    node.bounds.top.toFloat() / metrics.heightPx >= signatures.LITE_RIGHT_UFI_MIN_TOP_RATIO &&
                    node.bounds.bottom.toFloat() / metrics.heightPx <= signatures.LITE_RIGHT_UFI_MAX_BOTTOM_RATIO
            }

            if (fullScreenChildren.size == 1 &&
                otherSubstantialChildren == 0 &&
                rightUfiCount >= signatures.LITE_RIGHT_UFI_MIN_COUNT
            ) {
                return DetectionResult(
                    classification = ScreenClassification.POSSIBLE_REELS,
                    confidence = DetectionConfidence.VERIFIED_SIGNATURE,
                    matchedSignals = listOf(
                        "Lite full-screen RecyclerView with 1 active full-screen Reel child",
                        "Lite right-edge action stack ($rightUfiCount clickable items)"
                    ),
                    canCount = true
                )
            }

            // Multiple shorter visible items inside the RecyclerView indicates Home feed / Explore.
            val shorterVisibleItems = visibleChildren.count { child ->
                child.bounds.height.toFloat() / metrics.heightPx < 0.75f
            }
            if (shorterVisibleItems >= 2 || otherSubstantialChildren >= 1) {
                return DetectionResult(
                    classification = ScreenClassification.POSSIBLE_HOME_FEED,
                    confidence = DetectionConfidence.STRUCTURAL_HEURISTIC,
                    matchedSignals = listOf(
                        "Lite RecyclerView shows multiple visible items (shorter=$shorterVisibleItems, other=$otherSubstantialChildren)"
                    ),
                    canCount = false
                )
            }
        }

        val hasTopHorizontalScrollable = visibleNodes.any { node ->
            node.isScrollable &&
                node.bounds.top < (metrics.heightPx * 0.25f).toInt() &&
                node.bounds.height < (metrics.heightPx * 0.25f).toInt() &&
                node.bounds.width >= (metrics.widthPx * 0.70f).toInt()
        }
        if (hasTopHorizontalScrollable) {
            return DetectionResult(
                classification = ScreenClassification.POSSIBLE_HOME_FEED,
                confidence = DetectionConfidence.STRUCTURAL_HEURISTIC,
                matchedSignals = listOf("Lite top horizontal scrollable band (possible Stories tray)"),
                canCount = false
            )
        }

        return DetectionResult(
            classification = ScreenClassification.UNKNOWN,
            confidence = DetectionConfidence.NONE,
            matchedSignals = listOf(
                "Instagram Lite screen did not match Reels signature (visibleNodes=${visibleNodes.size})."
            ),
            canCount = false
        )
    }

    private fun classifyYouTube(
        visibleNodes: List<NodeSnapshot>,
        visibleViewIds: Set<String>,
        metrics: ScreenMetrics
    ): DetectionResult {
        // 1) Pause on bottom-anchored modal sheets (e.g. Shorts comments/share sheet).
        val modalSheet = visibleNodes.firstOrNull { node ->
            node.depth in 1..4 &&
                node.bounds.width.toFloat() / metrics.widthPx >= signatures.SHEET_MIN_WIDTH_RATIO &&
                node.bounds.bottom >= (metrics.heightPx * 0.90f).toInt() &&
                (node.bounds.height.toFloat() / metrics.heightPx) in
                signatures.SHEET_MIN_HEIGHT_RATIO..signatures.SHEET_MAX_HEIGHT_RATIO &&
                node.bounds.top > (metrics.heightPx * 0.18f).toInt() &&
                node.children.any { it.isScrollable }
        }
        if (modalSheet != null) {
            return DetectionResult(
                classification = ScreenClassification.POSSIBLE_OVERLAY_SHEET,
                confidence = DetectionConfidence.STRUCTURAL_HEURISTIC,
                matchedSignals = listOf("YouTube bottom-anchored scrollable sheet detected (heuristic)"),
                canCount = false
            )
        }

        // 2) Verified Shorts player container (YouTube 21.50.522):
        //    reel_recycler does not always report isScrollable=true, so check visible bounds directly.
        val visibleShortsContainer = visibleNodes.firstOrNull { node ->
            node.viewId in signatures.youtubeShortsContainerViewIds &&
                (node.bounds.width.toFloat() / metrics.widthPx) >= signatures.REELS_PAGER_MIN_WIDTH_RATIO &&
                (node.bounds.height.toFloat() / metrics.heightPx) >= signatures.REELS_PAGER_MIN_HEIGHT_RATIO
        }
        if (visibleShortsContainer != null) {
            val matchedMarkers = visibleViewIds.intersect(signatures.youtubeShortsMarkerViewIds)
            val confirmed = matchedMarkers.isNotEmpty()
            val signals = buildList {
                add("Visible YouTube Shorts container: ${visibleShortsContainer.viewId}")
                if (matchedMarkers.isNotEmpty()) {
                    add("Visible YouTube Shorts markers: ${matchedMarkers.joinToString()}")
                }
            }
            return DetectionResult(
                classification = ScreenClassification.POSSIBLE_REELS,
                confidence = if (confirmed) {
                    DetectionConfidence.VERIFIED_SIGNATURE
                } else {
                    DetectionConfidence.STRUCTURAL_HEURISTIC
                },
                matchedSignals = signals,
                canCount = confirmed
            )
        }

        // 3) If YouTube is onscreen without reel_recycler (Home, Subscriptions, Profile, or regular video),
        //    exit Shorts tracking cleanly so the floating counter hides immediately.
        if (visibleNodes.isNotEmpty()) {
            return DetectionResult(
                classification = ScreenClassification.POSSIBLE_HOME_FEED,
                confidence = DetectionConfidence.STRUCTURAL_HEURISTIC,
                matchedSignals = listOf("YouTube Shorts container not visible onscreen"),
                canCount = false
            )
        }

        return DetectionResult(
            classification = ScreenClassification.UNKNOWN,
            confidence = DetectionConfidence.NONE,
            matchedSignals = listOf("YouTube window had no visible nodes."),
            canCount = false
        )
    }

    /**
     * Extracts an in-memory-only structural fingerprint for the currently visible YouTube Short
     * using ONLY integer lengths (descLength/textLength) and row positions of bottom-left
     * creator/title/sound leaf nodes inside `reel_player_page_container`.
     *
     * Privacy invariant: zero raw text or contentDescription characters are ever read or stored.
     * Excludes right-edge action buttons (Like/Dislike/Comment/Share/Remix), the Subscribe button
     * (3rd item on creator row), and SeekBar ticks so interacting with a Short never alters its key.
     */
    fun extractYouTubeShortFingerprint(
        root: NodeSnapshot?,
        metrics: ScreenMetrics
    ): String? {
        if (root == null || metrics.widthPx <= 0 || metrics.heightPx <= 0) return null
        val allNodes = flatten(root)
        val pageContainer = allNodes.firstOrNull { node ->
            node.viewId == signatures.YOUTUBE_SHORTS_PAGE_CONTAINER_ID &&
                isVisibleOnScreen(node, metrics)
        } ?: return null

        val minTop = (metrics.heightPx * 0.72f).toInt()
        val maxBottom = (metrics.heightPx * 0.96f).toInt()
        val maxLeft = (metrics.widthPx * 0.80f).toInt()

        val metadataNodes = flatten(pageContainer).filter { node ->
            node != pageContainer &&
                node.children.isEmpty() &&
                isVisibleOnScreen(node, metrics) &&
                node.className != signatures.SEEK_BAR_CLASS_NAME &&
                node.bounds.left < maxLeft &&
                node.bounds.top >= minTop &&
                node.bounds.bottom <= maxBottom &&
                (node.contentDescriptionLength > 0 || node.textLength > 0)
        }

        if (metadataNodes.size < 2) return null

        // Group into horizontal rows (~40px tolerance) so row 0 keeps only avatar + handle
        // (dropping the Subscribe button regardless of channel handle width).
        val rows = metadataNodes
            .sortedWith(compareBy<NodeSnapshot> { it.bounds.top }.thenBy { it.bounds.left })
            .fold(mutableListOf<MutableList<NodeSnapshot>>()) { acc, node ->
                val lastRow = acc.lastOrNull()
                if (lastRow != null && kotlin.math.abs(node.bounds.top - lastRow.first().bounds.top) <= 40) {
                    lastRow.add(node)
                } else {
                    acc.add(mutableListOf(node))
                }
                acc
            }

        val keyParts = ArrayList<String>(5)
        rows.forEachIndexed { rowIdx, row ->
            if (rowIdx >= 4) return@forEachIndexed
            val limit = if (rowIdx == 0) 2 else 1
            row.take(limit).forEach { node ->
                keyParts.add("$rowIdx:${node.contentDescriptionLength}:${node.textLength}")
            }
        }
        if (keyParts.size < 2) return null

        val hash = keyParts.joinToString("|").hashCode().toUInt().toString(16)
        return "ytfp_$hash"
    }

    private fun isVisibleOnScreen(node: NodeSnapshot, metrics: ScreenMetrics): Boolean {
        if (!node.isVisibleToUser) return false
        val b = node.bounds
        return b.width > 0 &&
            b.height > 0 &&
            b.right > 0 &&
            b.left < metrics.widthPx &&
            b.bottom > 0 &&
            b.top < metrics.heightPx
    }

    private fun flatten(root: NodeSnapshot): List<NodeSnapshot> {
        val result = ArrayList<NodeSnapshot>()
        val stack = ArrayDeque<NodeSnapshot>()
        stack.addLast(root)
        while (stack.isNotEmpty() && result.size < signatures.MAX_TRAVERSAL_NODES) {
            val node = stack.removeLast()
            result.add(node)
            for (i in node.children.indices.reversed()) {
                stack.addLast(node.children[i])
            }
        }
        return result
    }
}
