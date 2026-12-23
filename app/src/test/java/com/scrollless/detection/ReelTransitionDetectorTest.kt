package com.scrollless.detection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReelTransitionDetectorTest {

    private fun scrollEvent(
        cls: String = "androidx.viewpager.widget.ViewPager",
        from: Int,
        to: Int = from,
        itemCount: Int = 24,
        dx: Int = 0,
        dy: Int = 1000
    ) = EventSummary(
        eventType = 4096,
        eventTypeName = "VIEW_SCROLLED",
        packageName = DetectionSignatures.INSTAGRAM_PACKAGE,
        className = cls,
        windowId = 2827,
        fromIndex = from,
        toIndex = to,
        itemCount = itemCount,
        scrollX = 0,
        scrollY = 0,
        scrollDeltaX = dx,
        scrollDeltaY = dy,
        textItemCount = 0,
        hasContentDescription = false,
        eventTimeMs = 1L
    )

    @Test
    fun replayRealInstagram461SequenceTracksNewIgnoresRubberBandAndBackward() {
        val detector = ReelTransitionDetector()

        // First Reel shown on entering Reels viewer.
        val initial = detector.onReelsEntered()
        assertTrue(initial is TransitionSignal.InitialReel)

        // Anchor index at 10 (does not double-count initial Reel).
        assertEquals(
            TransitionSignal.Unchanged,
            detector.onScrollEvent(scrollEvent(from = 10, itemCount = 24, dy = 1437), null)
        )
        // Repeat at 10.
        assertEquals(
            TransitionSignal.Unchanged,
            detector.onScrollEvent(scrollEvent(from = 10, itemCount = 24, dy = 693), null)
        )
        // Forward to 11.
        val s11 = detector.onScrollEvent(scrollEvent(from = 11, itemCount = 24, dy = 958), null)
        assertTrue(s11 is TransitionSignal.NewReel && s11.pagerIndex == 11)

        // Forward to 12 (dynamic pagination grows itemCount 24 -> 25).
        val s12 = detector.onScrollEvent(scrollEvent(from = 12, itemCount = 25, dy = 1056), null)
        assertTrue(s12 is TransitionSignal.NewReel && s12.pagerIndex == 12)

        // Forward to 13.
        val s13 = detector.onScrollEvent(scrollEvent(from = 13, itemCount = 25, dy = 1244), null)
        assertTrue(s13 is TransitionSignal.NewReel && s13.pagerIndex == 13)

        // Rubber-band small drags staying at 13.
        assertEquals(
            TransitionSignal.Unchanged,
            detector.onScrollEvent(scrollEvent(from = 13, itemCount = 26, dy = 42), null)
        )
        assertEquals(
            TransitionSignal.Unchanged,
            detector.onScrollEvent(scrollEvent(from = 13, itemCount = 26, dy = -7), null)
        )

        // Forward to 14.
        val s14 = detector.onScrollEvent(scrollEvent(from = 14, itemCount = 26, dy = 1638), null)
        assertTrue(s14 is TransitionSignal.NewReel && s14.pagerIndex == 14)

        // Swipe back 14 -> 13 (ignored!).
        val back = detector.onScrollEvent(scrollEvent(from = 13, itemCount = 26, dy = -1313), null)
        assertTrue(back is TransitionSignal.BackwardOrSeen && back.pagerIndex == 13)

        // Re-swipe forward 13 -> 14 already seen (ignored!).
        val revisit = detector.onScrollEvent(scrollEvent(from = 14, itemCount = 26, dy = 1200), null)
        assertTrue(revisit is TransitionSignal.BackwardOrSeen && revisit.pagerIndex == 14)

        // Brand-new 15 counts!
        val s15 = detector.onScrollEvent(scrollEvent(from = 15, itemCount = 26, dy = 1200), null)
        assertTrue(s15 is TransitionSignal.NewReel && s15.pagerIndex == 15)
    }

    @Test
    fun ignoresHomeFeedRecyclerViewAndHorizontalTabPager() {
        val detector = ReelTransitionDetector()
        detector.onReelsEntered()

        // Home feed multi-item RecyclerView scroll.
        assertEquals(
            TransitionSignal.Unchanged,
            detector.onScrollEvent(
                scrollEvent(
                    cls = "androidx.recyclerview.widget.RecyclerView",
                    from = 3,
                    to = 7,
                    itemCount = 76
                ),
                sourceViewId = null
            )
        )

        // Horizontal tab swipe (deltaX != 0, deltaY == 0).
        assertEquals(
            TransitionSignal.Unchanged,
            detector.onScrollEvent(
                scrollEvent(from = 1, to = 1, itemCount = 5, dx = 800, dy = 0),
                sourceViewId = null
            )
        )

        // Explicit non-Reels view ID.
        assertEquals(
            TransitionSignal.Unchanged,
            detector.onScrollEvent(
                scrollEvent(from = 1, to = 1, itemCount = 5, dx = 0, dy = 500),
                sourceViewId = DetectionSignatures.SWIPEABLE_TAB_PAGER_VIEW_ID
            )
        )
    }

    @Test
    fun replayRealInstagramLite543RecyclerViewSequence() {
        val detector = ReelTransitionDetector()
        val litePkg = DetectionSignatures.INSTAGRAM_LITE_PACKAGE
        val rv = "androidx.recyclerview.widget.RecyclerView"

        fun liteScroll(from: Int, to: Int, dy: Int = 500) = EventSummary(
            eventType = 4096,
            eventTypeName = "VIEW_SCROLLED",
            packageName = litePkg,
            className = rv,
            windowId = 2995,
            fromIndex = from,
            toIndex = to,
            itemCount = 17,
            scrollX = 0,
            scrollY = 0,
            scrollDeltaX = 0,
            scrollDeltaY = dy,
            textItemCount = 0,
            hasContentDescription = false,
            eventTimeMs = 1L
        )

        // Enter on Reel 0.
        assertTrue(detector.onReelsEntered() is TransitionSignal.InitialReel)

        // Mid-swipe 0 -> 1 ignored, origin 0 remembered.
        assertEquals(TransitionSignal.Unchanged, detector.onScrollEvent(liteScroll(0, 1, 381), null, litePkg))
        assertEquals(TransitionSignal.Unchanged, detector.onScrollEvent(liteScroll(0, 1, 1038), null, litePkg))
        // Landed on Reel 1 -> MUST count as NewReel(1)!
        val r1 = detector.onScrollEvent(liteScroll(1, 1, 108), null, litePkg)
        assertTrue(r1 is TransitionSignal.NewReel && r1.pagerIndex == 1)
        // Duplicate settle at 1 ignored.
        assertEquals(TransitionSignal.Unchanged, detector.onScrollEvent(liteScroll(1, 1, 0), null, litePkg))

        // Slide 1 -> 2 -> land on 2.
        assertEquals(TransitionSignal.Unchanged, detector.onScrollEvent(liteScroll(1, 2, 644), null, litePkg))
        val r2 = detector.onScrollEvent(liteScroll(2, 2, 25), null, litePkg)
        assertTrue(r2 is TransitionSignal.NewReel && r2.pagerIndex == 2)

        // Slide 2 -> 3 -> land on 3.
        assertEquals(TransitionSignal.Unchanged, detector.onScrollEvent(liteScroll(2, 3, 874), null, litePkg))
        val r3 = detector.onScrollEvent(liteScroll(3, 3, 6), null, litePkg)
        assertTrue(r3 is TransitionSignal.NewReel && r3.pagerIndex == 3)

        // Slide 3 -> 4 -> land on 4.
        assertEquals(TransitionSignal.Unchanged, detector.onScrollEvent(liteScroll(3, 4, 755), null, litePkg))
        val r4 = detector.onScrollEvent(liteScroll(4, 4, 23), null, litePkg)
        assertTrue(r4 is TransitionSignal.NewReel && r4.pagerIndex == 4)

        // Swipe back 4 -> 3 ignored.
        val back = detector.onScrollEvent(liteScroll(3, 3, -900), null, litePkg)
        assertTrue(back is TransitionSignal.BackwardOrSeen && back.pagerIndex == 3)

        // Re-swipe forward 3 -> 4 ignored (already seen).
        val revisit = detector.onScrollEvent(liteScroll(4, 4, 900), null, litePkg)
        assertTrue(revisit is TransitionSignal.BackwardOrSeen && revisit.pagerIndex == 4)
    }

    @Test
    fun autoScrollSeekBarDurationChangeCountsWithoutDoubleCountingManualScroll() {
        val detector = ReelTransitionDetector()
        detector.onReelsEntered()

        // First duration anchors without counting.
        assertEquals(TransitionSignal.Unchanged, detector.onSeekBarDurationChanged(18_333, nowElapsedMs = 1_000L))
        // Looping / tiny jitter ignored.
        assertEquals(TransitionSignal.Unchanged, detector.onSeekBarDurationChanged(18_333, nowElapsedMs = 19_000L))
        assertEquals(TransitionSignal.Unchanged, detector.onSeekBarDurationChanged(18_400, nowElapsedMs = 20_000L))

        // Auto-scroll moves to a new Reel (20_010ms) with NO VIEW_SCROLLED event -> counts!
        val auto1 = detector.onSeekBarDurationChanged(20_010, nowElapsedMs = 25_000L)
        assertTrue(auto1 is TransitionSignal.NewReel && auto1.pagerIndex == null)

        // Manual forward scroll at 30_000ms followed by duration change 50ms later -> NOT double counted.
        detector.onScrollEvent(scrollEvent(from = 10, itemCount = 24), null, nowElapsedMs = 30_000L)
        val manual = detector.onScrollEvent(scrollEvent(from = 11, itemCount = 24), null, nowElapsedMs = 35_000L)
        assertTrue(manual is TransitionSignal.NewReel && manual.pagerIndex == 11)
        assertEquals(TransitionSignal.Unchanged, detector.onSeekBarDurationChanged(45_333, nowElapsedMs = 35_100L))

        // Backward swipe at 40_000ms followed by duration change 100ms later -> NOT counted.
        val back = detector.onScrollEvent(scrollEvent(from = 10, itemCount = 24, dy = -1200), null, nowElapsedMs = 40_000L)
        assertTrue(back is TransitionSignal.BackwardOrSeen)
        assertEquals(TransitionSignal.Unchanged, detector.onSeekBarDurationChanged(20_010, nowElapsedMs = 40_100L))
    }

    @Test
    fun replayRealYouTube2150ShortsRecyclerSequence() {
        val detector = ReelTransitionDetector()
        val ytPkg = DetectionSignatures.YOUTUBE_PACKAGE
        val rv = DetectionSignatures.YOUTUBE_SHORTS_RECYCLER_CLASS
        val reelId = DetectionSignatures.YOUTUBE_SHORTS_RECYCLER_VIEW_ID

        fun ytScroll(from: Int, to: Int, itemCount: Int = 9, dx: Int = 0, dy: Int = 400) = EventSummary(
            eventType = 4096,
            eventTypeName = "VIEW_SCROLLED",
            packageName = ytPkg,
            className = rv,
            windowId = 3269,
            fromIndex = from,
            toIndex = to,
            itemCount = itemCount,
            scrollX = 0,
            scrollY = 0,
            scrollDeltaX = dx,
            scrollDeltaY = dy,
            textItemCount = 0,
            hasContentDescription = false,
            eventTimeMs = 1L
        )

        // Enter on Short 0.
        assertTrue(detector.onReelsEntered() is TransitionSignal.InitialReel)

        // Initial event with no indices ignored.
        assertEquals(TransitionSignal.Unchanged, detector.onScrollEvent(ytScroll(-1, -1, -1), reelId, ytPkg))

        // First real range 0..2/9 anchors index 0 (no double count).
        assertEquals(TransitionSignal.Unchanged, detector.onScrollEvent(ytScroll(0, 2, 9, dy = 471), reelId, ytPkg))

        // Scroll to Short 1 (1..3/9 -> settles to 1..4/9).
        val s1 = detector.onScrollEvent(ytScroll(1, 3, 9, dy = 428), reelId, ytPkg)
        assertTrue(s1 is TransitionSignal.NewReel && s1.pagerIndex == 1)
        assertEquals(TransitionSignal.Unchanged, detector.onScrollEvent(ytScroll(1, 3, 9, dy = 219), reelId, ytPkg))
        assertEquals(TransitionSignal.Unchanged, detector.onScrollEvent(ytScroll(1, 4, 9, dy = 69), reelId, ytPkg))
        assertEquals(TransitionSignal.Unchanged, detector.onScrollEvent(ytScroll(1, 4, 9, dy = 3), reelId, ytPkg))
        assertEquals(TransitionSignal.Unchanged, detector.onScrollEvent(ytScroll(1, 4, 9, dy = 500), reelId, ytPkg))

        // Fast fling forward through 2 -> 3 -> 4.
        val s2 = detector.onScrollEvent(ytScroll(2, 5, 9, dy = 887), reelId, ytPkg)
        assertTrue(s2 is TransitionSignal.NewReel && s2.pagerIndex == 2)
        val s3 = detector.onScrollEvent(ytScroll(3, 6, 9, dy = 717), reelId, ytPkg)
        assertTrue(s3 is TransitionSignal.NewReel && s3.pagerIndex == 3)
        val s4 = detector.onScrollEvent(ytScroll(4, 7, 9, dy = 580), reelId, ytPkg)
        assertTrue(s4 is TransitionSignal.NewReel && s4.pagerIndex == 4)

        // Small backward settle staying on fromIndex=4 ignored.
        assertEquals(TransitionSignal.Unchanged, detector.onScrollEvent(ytScroll(4, 7, 9, dy = -89), reelId, ytPkg))
        assertEquals(TransitionSignal.Unchanged, detector.onScrollEvent(ytScroll(4, 6, 9, dy = -390), reelId, ytPkg))

        // Swipe back to 3 (pagination grew itemCount 9 -> 27) ignored.
        val back = detector.onScrollEvent(ytScroll(3, 6, 27, dy = -8), reelId, ytPkg)
        assertTrue(back is TransitionSignal.BackwardOrSeen && back.pagerIndex == 3)

        // Re-swipe forward to 4 (already seen) ignored.
        val revisit = detector.onScrollEvent(ytScroll(4, 7, 27, dy = 600), reelId, ytPkg)
        assertTrue(revisit is TransitionSignal.BackwardOrSeen && revisit.pagerIndex == 4)

        // Brand-new Short 5 counts!
        val s5 = detector.onScrollEvent(ytScroll(5, 8, 27, dy = 600), reelId, ytPkg)
        assertTrue(s5 is TransitionSignal.NewReel && s5.pagerIndex == 5)

        // Home feed RecyclerView source ID (com.google.android.youtube:id/results) & horizontal scroll ignored.
        assertEquals(
            TransitionSignal.Unchanged,
            detector.onScrollEvent(ytScroll(6, 9, 27), DetectionSignatures.YOUTUBE_HOME_FEED_RECYCLER_ID, ytPkg)
        )
        assertEquals(
            TransitionSignal.Unchanged,
            detector.onScrollEvent(ytScroll(6, 9, 27, dx = 500, dy = 0), reelId, ytPkg)
        )
    }

    @Test
    fun youTubeFingerprintFallbackTracksNewShortsIgnoresSeenAndSuppressesDoubleCount() {
        val detector = ReelTransitionDetector()
        val ytPkg = DetectionSignatures.YOUTUBE_PACKAGE
        val rv = DetectionSignatures.YOUTUBE_SHORTS_RECYCLER_CLASS
        val reelId = DetectionSignatures.YOUTUBE_SHORTS_RECYCLER_VIEW_ID

        detector.onReelsEntered()

        // Null loading placeholder ignored.
        assertEquals(TransitionSignal.Unchanged, detector.onYouTubeContentFingerprint(null, 1_000L))

        // First real Short anchors without double-counting InitialReel.
        assertEquals(TransitionSignal.Unchanged, detector.onYouTubeContentFingerprint("ytfp_a", 1_500L))
        // Loop / duplicate update ignored.
        assertEquals(TransitionSignal.Unchanged, detector.onYouTubeContentFingerprint("ytfp_a", 4_000L))

        // Swipe to Short B with NO VIEW_SCROLLED event -> counts!
        val b = detector.onYouTubeContentFingerprint("ytfp_b", 6_000L)
        assertTrue(b is TransitionSignal.NewReel && b.pagerIndex == null)

        // Swipe back to Short A -> BackwardOrSeen (ignored!).
        val backA = detector.onYouTubeContentFingerprint("ytfp_a", 9_000L)
        assertTrue(backA is TransitionSignal.BackwardOrSeen)

        // Revisit Short B -> BackwardOrSeen (ignored!).
        val revisitB = detector.onYouTubeContentFingerprint("ytfp_b", 12_000L)
        assertTrue(revisitB is TransitionSignal.BackwardOrSeen)

        // Scroll event followed by fingerprint change 300ms later -> NOT double counted.
        val scrollEvent = EventSummary(
            eventType = 4096,
            eventTypeName = "VIEW_SCROLLED",
            packageName = ytPkg,
            className = rv,
            windowId = 3269,
            fromIndex = 0,
            toIndex = 2,
            itemCount = 9,
            scrollX = 0,
            scrollY = 0,
            scrollDeltaX = 0,
            scrollDeltaY = 500,
            textItemCount = 0,
            hasContentDescription = false,
            eventTimeMs = 1L
        )
        detector.onScrollEvent(scrollEvent, reelId, ytPkg, nowElapsedMs = 20_000L)
        assertEquals(TransitionSignal.Unchanged, detector.onYouTubeContentFingerprint("ytfp_c", 20_300L))

        // Next Short D after suppression window with no scroll event -> counts!
        val d = detector.onYouTubeContentFingerprint("ytfp_d", 25_000L)
        assertTrue(d is TransitionSignal.NewReel && d.pagerIndex == null)

        // Reset clears in-memory seen set.
        detector.resetViewerState()
        assertEquals(TransitionSignal.Unchanged, detector.onYouTubeContentFingerprint("ytfp_a", 30_000L))
    }
}
