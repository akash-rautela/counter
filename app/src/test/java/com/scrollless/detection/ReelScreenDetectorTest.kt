package com.scrollless.detection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReelScreenDetectorTest {

    private val detector = ReelScreenDetector()
    private val phoneMetrics = ScreenMetrics(widthPx = 1080, heightPx = 2400)

    private fun node(
        depth: Int = 0,
        className: String = "android.widget.FrameLayout",
        viewId: String? = null,
        pkg: String? = DetectionSignatures.INSTAGRAM_PACKAGE,
        bounds: NodeBounds = NodeBounds(0, 0, 1080, 2400),
        isScrollable: Boolean = false,
        isClickable: Boolean = false,
        isSelected: Boolean = false,
        isVisibleToUser: Boolean = true,
        textLength: Int = 0,
        contentDescriptionLength: Int = 0,
        collectionInfo: NodeCollectionInfo? = null,
        children: List<NodeSnapshot> = emptyList()
    ): NodeSnapshot = NodeSnapshot(
        depth = depth,
        className = className,
        viewId = viewId,
        packageName = pkg,
        bounds = bounds,
        isScrollable = isScrollable,
        isClickable = isClickable,
        isLongClickable = false,
        isSelected = isSelected,
        isFocused = false,
        isVisibleToUser = isVisibleToUser,
        isCheckable = false,
        isChecked = false,
        isEnabled = true,
        textLength = textLength,
        contentDescriptionLength = contentDescriptionLength,
        hintTextLength = 0,
        stateDescriptionLength = 0,
        paneTitleLength = 0,
        errorLength = 0,
        tooltipTextLength = 0,
        collectionInfo = collectionInfo,
        reportedChildCount = children.size,
        children = children
    )

    @Test
    fun returnsNotInstagramForOtherPackage() {
        val root = node(pkg = "com.example.other")
        val result = detector.classify(root, phoneMetrics)
        assertEquals(ScreenClassification.NOT_INSTAGRAM, result.classification)
        assertFalse(result.canCount)
    }

    @Test
    fun detectsPossibleReelsFromFullScreenPagerHeuristic() {
        val reelPage = node(depth = 2, className = "android.widget.FrameLayout")
        val pager = node(
            depth = 1,
            className = "androidx.viewpager2.widget.ViewPager2",
            isScrollable = true,
            children = listOf(reelPage)
        )
        val root = node(depth = 0, children = listOf(pager))

        val result = detector.classify(root, phoneMetrics)
        assertEquals(ScreenClassification.POSSIBLE_REELS, result.classification)
        assertEquals(DetectionConfidence.STRUCTURAL_HEURISTIC, result.confidence)
        assertFalse(result.canCount)
    }

    @Test
    fun detectsPossibleHomeFeedFromStoriesTrayAndFeedItems() {
        val storiesTray = node(
            depth = 2,
            className = "androidx.recyclerview.widget.RecyclerView",
            bounds = NodeBounds(0, 180, 1080, 460),
            isScrollable = true
        )
        val feedPost1 = node(depth = 2, bounds = NodeBounds(0, 460, 1080, 1400))
        val feedPost2 = node(depth = 2, bounds = NodeBounds(0, 1400, 1080, 2200))
        val feedList = node(
            depth = 1,
            className = "androidx.recyclerview.widget.RecyclerView",
            isScrollable = true,
            collectionInfo = NodeCollectionInfo(rowCount = 5, columnCount = 1, hierarchical = false),
            children = listOf(storiesTray, feedPost1, feedPost2)
        )
        val bottomTabs = (0 until 5).map { idx ->
            node(
                depth = 1,
                className = "android.widget.ImageView",
                bounds = NodeBounds(idx * 216, 2200, (idx + 1) * 216, 2380),
                isClickable = true
            )
        }
        val root = node(depth = 0, children = listOf(feedList) + bottomTabs)

        val result = detector.classify(root, phoneMetrics)
        assertEquals(ScreenClassification.POSSIBLE_HOME_FEED, result.classification)
        assertEquals(DetectionConfidence.STRUCTURAL_HEURISTIC, result.confidence)
        assertFalse(result.canCount)
    }

    @Test
    fun detectsPossibleOverlaySheetForBottomCommentsSheet() {
        val commentsList = node(
            depth = 2,
            className = "androidx.recyclerview.widget.RecyclerView",
            bounds = NodeBounds(0, 1000, 1080, 2300),
            isScrollable = true
        )
        val sheet = node(
            depth = 1,
            className = "android.widget.FrameLayout",
            bounds = NodeBounds(0, 900, 1080, 2400),
            children = listOf(commentsList)
        )
        val root = node(depth = 0, children = listOf(sheet))

        val result = detector.classify(root, phoneMetrics)
        assertEquals(ScreenClassification.POSSIBLE_OVERLAY_SHEET, result.classification)
        assertFalse(result.canCount)
    }

    @Test
    fun returnsUnknownWhenNoSignalsMatch() {
        val root = node(depth = 0)
        val result = detector.classify(root, phoneMetrics)
        assertEquals(ScreenClassification.UNKNOWN, result.classification)
        assertEquals(DetectionConfidence.NONE, result.confidence)
        assertFalse(result.canCount)
    }

    @Test
    fun replayInstagram461DualTabReelsVisibleHomeHidden() {
        // Models real capture: motorola moto g54 5G | SDK 35 | Instagram 461.0.0.0.0 (386700068)
        val hiddenHomeFeed = node(
            depth = 2,
            className = "android.widget.FrameLayout",
            bounds = NodeBounds(0, 117, 0, 2247),
            isVisibleToUser = false,
            children = listOf(
                node(
                    depth = 3,
                    viewId = "com.instagram.android:id/row_feed_profile_header",
                    bounds = NodeBounds(0, 515, 0, 626),
                    isVisibleToUser = false
                )
            )
        )
        val visibleReels = node(
            depth = 2,
            className = "android.widget.FrameLayout",
            bounds = NodeBounds(0, 117, 1080, 2247),
            children = listOf(
                node(
                    depth = 3,
                    className = "androidx.viewpager.widget.ViewPager",
                    viewId = "com.instagram.android:id/clips_viewer_view_pager",
                    bounds = NodeBounds(0, 117, 1080, 2247),
                    isScrollable = true,
                    collectionInfo = NodeCollectionInfo(rowCount = 7, columnCount = 1, hierarchical = false),
                    children = listOf(
                        node(
                            depth = 4,
                            viewId = "com.instagram.android:id/clips_video_container",
                            bounds = NodeBounds(0, 117, 1080, 2247)
                        )
                    )
                )
            )
        )
        val tabPager = node(
            depth = 1,
            className = "androidx.viewpager.widget.ViewPager",
            viewId = "com.instagram.android:id/swipeable_tab_view_pager",
            bounds = NodeBounds(0, 117, 1080, 2247),
            isScrollable = true,
            children = listOf(hiddenHomeFeed, visibleReels)
        )
        val clipsTab = node(
            depth = 1,
            viewId = "com.instagram.android:id/clips_tab",
            bounds = NodeBounds(216, 2247, 432, 2349),
            isClickable = true,
            isSelected = true
        )
        val root = node(depth = 0, children = listOf(tabPager, clipsTab))

        val result = detector.classify(root, phoneMetrics)
        assertEquals(ScreenClassification.POSSIBLE_REELS, result.classification)
        assertEquals(DetectionConfidence.VERIFIED_SIGNATURE, result.confidence)
        assertTrue(result.canCount)
    }

    @Test
    fun replayInstagram461DualTabHomeVisibleReelsHidden() {
        val visibleHomeFeed = node(
            depth = 2,
            className = "android.widget.FrameLayout",
            bounds = NodeBounds(0, 117, 1080, 2247),
            children = listOf(
                node(
                    depth = 3,
                    viewId = "com.instagram.android:id/row_feed_profile_header",
                    bounds = NodeBounds(0, 515, 1080, 626)
                )
            )
        )
        val hiddenReels = node(
            depth = 2,
            className = "android.widget.FrameLayout",
            bounds = NodeBounds(1080, 117, 1080, 2247),
            isVisibleToUser = false,
            children = listOf(
                node(
                    depth = 3,
                    className = "androidx.viewpager.widget.ViewPager",
                    viewId = "com.instagram.android:id/clips_viewer_view_pager",
                    bounds = NodeBounds(1080, 117, 1080, 2247),
                    isScrollable = true,
                    isVisibleToUser = false
                )
            )
        )
        val tabPager = node(
            depth = 1,
            className = "androidx.viewpager.widget.ViewPager",
            viewId = "com.instagram.android:id/swipeable_tab_view_pager",
            bounds = NodeBounds(0, 117, 1080, 2247),
            isScrollable = true,
            children = listOf(visibleHomeFeed, hiddenReels)
        )
        val feedTab = node(
            depth = 1,
            viewId = "com.instagram.android:id/feed_tab",
            bounds = NodeBounds(0, 2247, 216, 2349),
            isClickable = true,
            isSelected = true
        )
        val root = node(depth = 0, children = listOf(tabPager, feedTab))

        val result = detector.classify(root, phoneMetrics)
        assertEquals(ScreenClassification.POSSIBLE_HOME_FEED, result.classification)
        assertFalse(result.canCount)
    }

    @Test
    fun replayInstagramLite543ReelsHierarchyCountsAndHomeDoesNot() {
        // Real capture: com.instagram.lite 543.0.0.6.108 (1137258343) on motorola moto g54 5G
        val rightButtons = listOf(1383, 1477, 1522, 1661, 1800, 1939, 2033).map { top ->
            node(
                depth = 3,
                pkg = DetectionSignatures.INSTAGRAM_LITE_PACKAGE,
                className = "android.view.ViewGroup",
                bounds = NodeBounds(978, top, 1076, top + 90),
                isClickable = true
            )
        }
        val activeReelChild = node(
            depth = 2,
            pkg = DetectionSignatures.INSTAGRAM_LITE_PACKAGE,
            className = "android.view.ViewGroup",
            bounds = NodeBounds(0, 117, 1080, 2247),
            children = rightButtons
        )
        val hiddenNextReel = node(
            depth = 2,
            pkg = DetectionSignatures.INSTAGRAM_LITE_PACKAGE,
            className = "android.view.ViewGroup",
            bounds = NodeBounds(0, 2247, 1080, 2247),
            isVisibleToUser = false
        )
        val recycler = node(
            depth = 1,
            pkg = DetectionSignatures.INSTAGRAM_LITE_PACKAGE,
            className = "androidx.recyclerview.widget.RecyclerView",
            bounds = NodeBounds(0, 117, 1080, 2247),
            isScrollable = true,
            children = listOf(activeReelChild, hiddenNextReel)
        )
        val reelsRoot = node(
            depth = 0,
            pkg = DetectionSignatures.INSTAGRAM_LITE_PACKAGE,
            children = listOf(recycler)
        )

        val reelsResult = detector.classify(reelsRoot, phoneMetrics)
        assertEquals(ScreenClassification.POSSIBLE_REELS, reelsResult.classification)
        assertEquals(DetectionConfidence.VERIFIED_SIGNATURE, reelsResult.confidence)
        assertTrue(reelsResult.canCount)

        // Home feed style (multiple shorter visible children) must NOT count.
        val feedRoot = node(
            depth = 0,
            pkg = DetectionSignatures.INSTAGRAM_LITE_PACKAGE,
            children = listOf(
                node(
                    depth = 1,
                    pkg = DetectionSignatures.INSTAGRAM_LITE_PACKAGE,
                    className = "androidx.recyclerview.widget.RecyclerView",
                    bounds = NodeBounds(0, 117, 1080, 2247),
                    isScrollable = true,
                    children = listOf(
                        node(
                            depth = 2,
                            pkg = DetectionSignatures.INSTAGRAM_LITE_PACKAGE,
                            className = "android.view.ViewGroup",
                            bounds = NodeBounds(0, 117, 1080, 900)
                        ),
                        node(
                            depth = 2,
                            pkg = DetectionSignatures.INSTAGRAM_LITE_PACKAGE,
                            className = "android.view.ViewGroup",
                            bounds = NodeBounds(0, 900, 1080, 1800)
                        )
                    )
                )
            )
        )
        val feedResult = detector.classify(feedRoot, phoneMetrics)
        assertEquals(ScreenClassification.POSSIBLE_HOME_FEED, feedResult.classification)
        assertFalse(feedResult.canCount)
    }

    @Test
    fun instagramLiteFailsClosedWhenFullInstagramIdsOrUnknownLayoutAppear() {
        val root = node(
            depth = 0,
            pkg = DetectionSignatures.INSTAGRAM_LITE_PACKAGE,
            children = listOf(
                node(
                    depth = 1,
                    pkg = DetectionSignatures.INSTAGRAM_LITE_PACKAGE,
                    className = "androidx.viewpager.widget.ViewPager",
                    viewId = "com.instagram.android:id/clips_viewer_view_pager",
                    isScrollable = true
                )
            )
        )
        val result = detector.classify(root, phoneMetrics)
        assertEquals(ScreenClassification.UNKNOWN, result.classification)
        assertFalse(result.canCount)
    }

    @Test
    fun replayYouTube2150ShortsHierarchyCounts() {
        // Real capture: com.google.android.youtube 21.50.522 (1561322576) on motorola moto g54 5G
        val yt = DetectionSignatures.YOUTUBE_PACKAGE
        val pageContainer = node(
            depth = 7,
            pkg = yt,
            className = "android.widget.FrameLayout",
            viewId = DetectionSignatures.YOUTUBE_SHORTS_PAGE_CONTAINER_ID,
            bounds = NodeBounds(0, 117, 1080, 2247)
        )
        val reelRecycler = node(
            depth = 6,
            pkg = yt,
            className = DetectionSignatures.YOUTUBE_SHORTS_RECYCLER_CLASS,
            viewId = DetectionSignatures.YOUTUBE_SHORTS_RECYCLER_VIEW_ID,
            bounds = NodeBounds(0, 117, 1080, 2247),
            isScrollable = false, // Capture showed scrollables=0 on reel_recycler
            children = listOf(pageContainer)
        )
        val timeBar = node(
            depth = 1,
            pkg = yt,
            className = "android.view.ViewGroup",
            viewId = DetectionSignatures.YOUTUBE_SHORTS_TIME_BAR_ID,
            bounds = NodeBounds(0, 0, 1080, 2400),
            children = listOf(
                node(
                    depth = 2,
                    pkg = yt,
                    className = "android.widget.SeekBar",
                    bounds = NodeBounds(0, 2195, 1080, 2297),
                    isClickable = true
                )
            )
        )
        val root = node(
            depth = 0,
            pkg = yt,
            children = listOf(reelRecycler, timeBar)
        )

        val result = detector.classify(root, phoneMetrics)
        assertEquals(ScreenClassification.POSSIBLE_REELS, result.classification)
        assertEquals(DetectionConfidence.VERIFIED_SIGNATURE, result.confidence)
        assertTrue(result.canCount)
    }

    @Test
    fun youTubeHomeFeedAndNonShortsDoNotCount() {
        val yt = DetectionSignatures.YOUTUBE_PACKAGE
        val root = node(
            depth = 0,
            pkg = yt,
            children = listOf(
                node(
                    depth = 1,
                    pkg = yt,
                    className = "androidx.viewpager.widget.ViewPager",
                    viewId = "com.instagram.android:id/clips_viewer_view_pager",
                    isScrollable = true
                )
            )
        )
        val result = detector.classify(root, phoneMetrics)
        assertEquals(ScreenClassification.POSSIBLE_HOME_FEED, result.classification)
        assertFalse(result.canCount)
    }

    @Test
    fun youTubeShortsContainerWithoutMarkersCannotCount() {
        val yt = DetectionSignatures.YOUTUBE_PACKAGE
        val root = node(
            depth = 0,
            pkg = yt,
            children = listOf(
                node(
                    depth = 1,
                    pkg = yt,
                    className = DetectionSignatures.YOUTUBE_SHORTS_RECYCLER_CLASS,
                    viewId = DetectionSignatures.YOUTUBE_SHORTS_RECYCLER_VIEW_ID,
                    bounds = NodeBounds(0, 117, 1080, 2247)
                )
            )
        )
        val result = detector.classify(root, phoneMetrics)
        assertEquals(ScreenClassification.POSSIBLE_REELS, result.classification)
        assertEquals(DetectionConfidence.STRUCTURAL_HEURISTIC, result.confidence)
        assertFalse(result.canCount)
    }

    @Test
    fun extractYouTubeShortFingerprintIgnoresLikeSubscribeAndLoadingOverlay() {
        val yt = DetectionSignatures.YOUTUBE_PACKAGE

        fun buildShortsRoot(
            avatarLen: Int,
            handleLen: Int,
            subscribeLen: Int,
            titleLen: Int,
            soundLen: Int,
            likeLen: Int
        ) = node(
            depth = 0,
            pkg = yt,
            children = listOf(
                node(
                    depth = 1,
                    pkg = yt,
                    viewId = DetectionSignatures.YOUTUBE_SHORTS_PAGE_CONTAINER_ID,
                    bounds = NodeBounds(7, 137, 1073, 2239),
                    children = listOf(
                        node(
                            depth = 2,
                            pkg = yt,
                            className = "android.view.ViewGroup",
                            bounds = NodeBounds(7, 1472, 1073, 2239),
                            children = listOf(
                                node(depth = 3, pkg = yt, className = "android.widget.Button", bounds = NodeBounds(41, 2005, 108, 2072), isClickable = true, contentDescriptionLength = avatarLen),
                                node(depth = 3, pkg = yt, className = "android.widget.Button", bounds = NodeBounds(125, 2005, 328, 2072), isClickable = true, contentDescriptionLength = handleLen),
                                node(depth = 3, pkg = yt, className = "android.widget.Button", bounds = NodeBounds(328, 2005, 495, 2072), isClickable = true, contentDescriptionLength = subscribeLen),
                                node(depth = 3, pkg = yt, className = "android.view.View", bounds = NodeBounds(41, 2090, 939, 2128), isClickable = true, contentDescriptionLength = titleLen),
                                node(depth = 3, pkg = yt, className = "android.widget.Button", bounds = NodeBounds(41, 2150, 131, 2200), contentDescriptionLength = soundLen),
                                node(depth = 3, pkg = yt, className = "android.widget.RadioButton", bounds = NodeBounds(939, 1472, 1073, 1598), isClickable = true, contentDescriptionLength = likeLen)
                            )
                        )
                    )
                )
            )
        )

        val shortA = detector.extractYouTubeShortFingerprint(
            buildShortsRoot(avatarLen = 24, handleLen = 10, subscribeLen = 24, titleLen = 18, soundLen = 3, likeLen = 44),
            phoneMetrics
        )
        val shortAAfterLikeAndSubscribe = detector.extractYouTubeShortFingerprint(
            buildShortsRoot(avatarLen = 24, handleLen = 10, subscribeLen = 31, titleLen = 18, soundLen = 3, likeLen = 50),
            phoneMetrics
        )
        val shortB = detector.extractYouTubeShortFingerprint(
            buildShortsRoot(avatarLen = 19, handleLen = 14, subscribeLen = 24, titleLen = 32, soundLen = 5, likeLen = 44),
            phoneMetrics
        )

        // Capture 3 loading overlay (only 1 non-metadata child) returns null.
        val loadingRoot = node(
            depth = 0,
            pkg = yt,
            children = listOf(
                node(
                    depth = 1,
                    pkg = yt,
                    viewId = DetectionSignatures.YOUTUBE_SHORTS_PAGE_CONTAINER_ID,
                    bounds = NodeBounds(0, 117, 1080, 2247),
                    children = listOf(
                        node(depth = 2, pkg = yt, className = "android.view.ViewGroup", bounds = NodeBounds(0, 117, 1080, 2247), textLength = 4, contentDescriptionLength = 4)
                    )
                )
            )
        )

        assertTrue(shortA != null)
        assertEquals(shortA, shortAAfterLikeAndSubscribe)
        assertTrue(shortA != shortB)
        assertEquals(null, detector.extractYouTubeShortFingerprint(loadingRoot, phoneMetrics))
    }
}
