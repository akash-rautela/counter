package com.scrollless.detection

import kotlin.math.abs

/**
 * Pure Kotlin Reel transition detector backed by real-device findings:
 *
 * - Instagram (`com.instagram.android` 461.0.0.0.0):
 *   `clips_viewer_view_pager` (`androidx.viewpager.widget.ViewPager`) emits VIEW_SCROLLED
 *   with `fromIndex == toIndex` and `itemCount > 0`.
 *
 * - Instagram Lite (`com.instagram.lite` 543.0.0.6.108):
 *   Full-screen `androidx.recyclerview.widget.RecyclerView` emits `fromIndex != toIndex`
 *   while mid-swipe (e.g. `0..1`, `1..2`, `2..3`, `3..4`) and snaps to `fromIndex == toIndex`
 *   when a Reel lands (e.g. `1..1`, `2..2`, `3..3`, `4..4`).
 *
 * - YouTube Shorts (`com.google.android.youtube` 21.50.522):
 *   `reel_recycler` (`android.support.v7.widget.RecyclerView`) prefetches adjacent Shorts,
 *   so VIEW_SCROLLED emits index ranges like `0..2/9`, `1..3/9`, `1..4/9`, `2..5/9`, `3..6/27`.
 *   `fromIndex` tracks the active Short reliably across forward flings and backward swipes.
 *
 * - Auto-scroll fallback (Instagram `SeekBar` duration change):
 *   When Instagram's built-in auto-scroll advances without emitting VIEW_SCROLLED, the
 *   video `SeekBar` `itemCount` (duration in ms) changes by >= 500ms. Ignored when looping
 *   (same duration) or immediately after a manual scroll / backward swipe (no double count).
 *
 * All in-memory indices and durations are cleared when the Reels viewer session ends.
 */
sealed interface TransitionSignal {
    data object Unchanged : TransitionSignal
    data class InitialReel(val reelKey: String, val pagerIndex: Int?) : TransitionSignal
    data class NewReel(val reelKey: String, val pagerIndex: Int?) : TransitionSignal
    data class BackwardOrSeen(val pagerIndex: Int) : TransitionSignal
}

class ReelTransitionDetector(
    private val signatures: DetectionSignatures = DetectionSignatures
) {
    private var maxSeenPagerIndex: Int = -1
    private var lastSeenPagerIndex: Int = -1
    private var sawSlideFromIndex: Int = -1
    private var initialEmitted: Boolean = false
    private var viewerEpoch: Long = 0L

    // Auto-scroll fallback state (in-memory only, cleared on exit).
    private var lastSeekBarDurationMs: Int = -1
    private var lastScrollEventElapsedMs: Long = -10_000L
    private var autoScrollSeq: Int = 0

    // YouTube Shorts metadata-length fallback state (in-memory only, cleared on exit).
    private var lastYouTubeFingerprint: String? = null
    private val seenYouTubeFingerprints = LinkedHashSet<String>()
    private var ytFingerprintSeq: Int = 0

    fun onReelsEntered(): TransitionSignal {
        if (initialEmitted) return TransitionSignal.Unchanged
        initialEmitted = true
        viewerEpoch += 1L
        val key = if (lastSeenPagerIndex >= 0) {
            "epoch_${viewerEpoch}_idx_$lastSeenPagerIndex"
        } else {
            "epoch_${viewerEpoch}_initial"
        }
        return TransitionSignal.InitialReel(
            reelKey = key,
            pagerIndex = lastSeenPagerIndex.takeIf { it >= 0 }
        )
    }

    fun onScrollEvent(
        event: EventSummary,
        sourceViewId: String?,
        activePackage: String = signatures.INSTAGRAM_PACKAGE,
        nowElapsedMs: Long = 0L
    ): TransitionSignal {
        if (event.eventTypeName != "VIEW_SCROLLED") return TransitionSignal.Unchanged

        val isLite = activePackage == signatures.INSTAGRAM_LITE_PACKAGE
        val isYouTube = activePackage == signatures.YOUTUBE_PACKAGE

        if (isLite) {
            if (event.className != signatures.LITE_REELS_LIST_CLASS) {
                return TransitionSignal.Unchanged
            }
            if (event.itemCount <= 0) return TransitionSignal.Unchanged

            if (event.scrollDeltaX != 0 && event.scrollDeltaY == 0) {
                return TransitionSignal.Unchanged
            }

            if (event.fromIndex >= 0 && event.toIndex > event.fromIndex) {
                if (lastSeenPagerIndex < 0 && sawSlideFromIndex < 0) {
                    sawSlideFromIndex = event.fromIndex
                }
                return TransitionSignal.Unchanged
            }

            if (event.fromIndex < 0 || event.fromIndex != event.toIndex) {
                return TransitionSignal.Unchanged
            }
        } else if (isYouTube) {
            if (event.className != signatures.YOUTUBE_SHORTS_RECYCLER_CLASS) {
                return TransitionSignal.Unchanged
            }
            if (sourceViewId != null && sourceViewId in signatures.youtubeNonShortsScrollViewIds) {
                return TransitionSignal.Unchanged
            }
            if (event.itemCount <= 0 || event.fromIndex < 0 || event.toIndex < event.fromIndex) {
                return TransitionSignal.Unchanged
            }
            if (event.scrollDeltaX != 0 && event.scrollDeltaY == 0) {
                return TransitionSignal.Unchanged
            }
        } else {
            if (sourceViewId != null && sourceViewId != signatures.REELS_VIEW_PAGER_ID) {
                return TransitionSignal.Unchanged
            }

            val isPagerClass = event.className in signatures.pagerClassNames
            val isSingleItemPager =
                event.fromIndex >= 0 && event.fromIndex == event.toIndex && event.itemCount > 0
            if (!isPagerClass || !isSingleItemPager) return TransitionSignal.Unchanged

            val isHorizontalOnly = event.scrollDeltaX != 0 && event.scrollDeltaY == 0
            if (sourceViewId == null && isHorizontalOnly) return TransitionSignal.Unchanged
        }

        val idx = event.fromIndex

        if (lastSeenPagerIndex < 0) {
            val slidFromEarlier = sawSlideFromIndex in 0 until idx
            sawSlideFromIndex = -1
            lastSeenPagerIndex = idx
            maxSeenPagerIndex = idx
            if (nowElapsedMs > 0L) lastScrollEventElapsedMs = nowElapsedMs

            if (slidFromEarlier) {
                if (!initialEmitted) {
                    initialEmitted = true
                    viewerEpoch += 1L
                }
                return TransitionSignal.NewReel(
                    reelKey = "epoch_${viewerEpoch}_idx_$idx",
                    pagerIndex = idx
                )
            }

            if (!initialEmitted) {
                initialEmitted = true
                viewerEpoch += 1L
                return TransitionSignal.InitialReel(
                    reelKey = "epoch_${viewerEpoch}_idx_$idx",
                    pagerIndex = idx
                )
            }
            return TransitionSignal.Unchanged
        }

        if (idx == lastSeenPagerIndex) {
            return TransitionSignal.Unchanged
        }

        if (nowElapsedMs > 0L) lastScrollEventElapsedMs = nowElapsedMs

        if (idx < lastSeenPagerIndex || idx <= maxSeenPagerIndex) {
            lastSeenPagerIndex = idx
            return TransitionSignal.BackwardOrSeen(idx)
        }

        lastSeenPagerIndex = idx
        maxSeenPagerIndex = idx
        return TransitionSignal.NewReel(
            reelKey = "epoch_${viewerEpoch}_idx_$idx",
            pagerIndex = idx
        )
    }

    /**
     * Secondary transition detector for Instagram's built-in Auto-scroll feature.
     * Fires only when the SeekBar video duration changes meaningfully (>= 500ms) with
     * no recent VIEW_SCROLLED transition or backward swipe (within 2 seconds).
     */
    fun onSeekBarDurationChanged(durationMs: Int, nowElapsedMs: Long): TransitionSignal {
        if (durationMs <= 0) return TransitionSignal.Unchanged

        val prev = lastSeekBarDurationMs
        if (prev < 0) {
            lastSeekBarDurationMs = durationMs
            return TransitionSignal.Unchanged
        }

        if (abs(durationMs - prev) < MIN_DURATION_DELTA_MS) {
            return TransitionSignal.Unchanged
        }

        lastSeekBarDurationMs = durationMs

        // If a manual scroll/swipe-back just happened, the pager index already handled it.
        if (nowElapsedMs >= 0L &&
            lastScrollEventElapsedMs >= 0L &&
            nowElapsedMs - lastScrollEventElapsedMs < SCROLL_SUPPRESSION_WINDOW_MS
        ) {
            return TransitionSignal.Unchanged
        }

        autoScrollSeq += 1
        return TransitionSignal.NewReel(
            reelKey = "epoch_${viewerEpoch}_auto_${autoScrollSeq}_dur_$durationMs",
            pagerIndex = null
        )
    }

    /**
     * Secondary transition detector for YouTube Shorts when `reel_recycler` omits VIEW_SCROLLED.
     * Uses an in-memory-only hash of bottom-left metadata lengths (never raw text).
     * Anchors the first observed fingerprint without double-counting [InitialReel], suppresses
     * transitions within 2s of a manual VIEW_SCROLLED, and ignores loops/swipes back to seen Shorts.
     */
    fun onYouTubeContentFingerprint(
        fingerprint: String?,
        nowElapsedMs: Long
    ): TransitionSignal {
        if (fingerprint == null) return TransitionSignal.Unchanged

        val prev = lastYouTubeFingerprint
        if (prev == null) {
            lastYouTubeFingerprint = fingerprint
            rememberYouTubeFingerprint(fingerprint)
            return TransitionSignal.Unchanged
        }

        if (fingerprint == prev) {
            return TransitionSignal.Unchanged
        }

        val alreadySeen = fingerprint in seenYouTubeFingerprints
        lastYouTubeFingerprint = fingerprint
        rememberYouTubeFingerprint(fingerprint)

        if (alreadySeen) {
            return TransitionSignal.BackwardOrSeen(-1)
        }

        if (nowElapsedMs >= 0L &&
            lastScrollEventElapsedMs >= 0L &&
            nowElapsedMs - lastScrollEventElapsedMs < SCROLL_SUPPRESSION_WINDOW_MS
        ) {
            return TransitionSignal.Unchanged
        }

        ytFingerprintSeq += 1
        return TransitionSignal.NewReel(
            reelKey = "epoch_${viewerEpoch}_ytfp_${ytFingerprintSeq}_$fingerprint",
            pagerIndex = null
        )
    }

    private fun rememberYouTubeFingerprint(fingerprint: String) {
        if (fingerprint in seenYouTubeFingerprints) return
        if (seenYouTubeFingerprints.size >= MAX_SEEN_YT_FINGERPRINTS) {
            val iterator = seenYouTubeFingerprints.iterator()
            if (iterator.hasNext()) {
                iterator.next()
                iterator.remove()
            }
        }
        seenYouTubeFingerprints.add(fingerprint)
    }

    fun resetViewerState() {
        maxSeenPagerIndex = -1
        lastSeenPagerIndex = -1
        sawSlideFromIndex = -1
        initialEmitted = false
        lastSeekBarDurationMs = -1
        lastScrollEventElapsedMs = -10_000L
        autoScrollSeq = 0
        lastYouTubeFingerprint = null
        seenYouTubeFingerprints.clear()
        ytFingerprintSeq = 0
    }

    companion object {
        const val MIN_DURATION_DELTA_MS = 500
        const val SCROLL_SUPPRESSION_WINDOW_MS = 2_000L
        const val MAX_SEEN_YT_FINGERPRINTS = 64
    }
}
