package com.scrollless.detection

/**
 * Single bundled configuration file for Instagram detection signals and thresholds.
 *
 * View IDs below come strictly from real device inspection:
 * - motorola moto g54 5G | Android 15 (SDK 35) | en-IN | Instagram 461.0.0.0.0 (386700068)
 *
 * Reels vs. Home feed and Reels ViewPager transition events (fromIndex == toIndex)
 * are verified on 461.0.0.0.0. Remaining overlay/non-Reels screens (COMMENTS, SHARE_SHEET,
 * STORIES, EXPLORE, PROFILE, DMS) should be confirmed in a follow-up capture before adding
 * 461.0.0.0.0 to [testedInstagramVersions].
 */
object DetectionSignatures {
    const val INSTAGRAM_PACKAGE: String = "com.instagram.android"
    const val INSTAGRAM_LITE_PACKAGE: String = "com.instagram.lite"
    const val YOUTUBE_PACKAGE: String = "com.google.android.youtube"

    val supportedPackages: Set<String> = setOf(
        INSTAGRAM_PACKAGE,
        INSTAGRAM_LITE_PACKAGE,
        YOUTUBE_PACKAGE
    )

    // YouTube Shorts 21.50.522 (1561322576) — verified from real device capture.
    // Kept out of testedYouTubeVersions until Home feed, comments, and long-form player
    // are also confirmed on device.
    val testedYouTubeVersions: Set<String> = emptySet()
    const val YOUTUBE_SHORTS_RECYCLER_VIEW_ID: String =
        "com.google.android.youtube:id/reel_recycler"
    const val YOUTUBE_SHORTS_RECYCLER_CLASS: String =
        "android.support.v7.widget.RecyclerView"
    const val YOUTUBE_SHORTS_PAGE_CONTAINER_ID: String =
        "com.google.android.youtube:id/reel_player_page_container"
    const val YOUTUBE_SHORTS_TIME_BAR_ID: String =
        "com.google.android.youtube:id/reel_time_bar"
    // Verified from YouTube 21.50.522 capture: Home feed RecyclerView.
    const val YOUTUBE_HOME_FEED_RECYCLER_ID: String =
        "com.google.android.youtube:id/results"
    val youtubeShortsContainerViewIds: Set<String> = setOf(
        YOUTUBE_SHORTS_RECYCLER_VIEW_ID
    )
    val youtubeShortsMarkerViewIds: Set<String> = setOf(
        YOUTUBE_SHORTS_PAGE_CONTAINER_ID,
        YOUTUBE_SHORTS_TIME_BAR_ID
    )
    val youtubeNonShortsScrollViewIds: Set<String> = setOf(
        YOUTUBE_HOME_FEED_RECYCLER_ID
    )

    fun isYouTubeVersionTested(versionName: String?): Boolean =
        !versionName.isNullOrBlank() && versionName in testedYouTubeVersions

    /**
     * Instagram version names fully verified across every Phase 1 screen.
     * Kept empty until COMMENTS, SHARE_SHEET, STORIES, EXPLORE, PROFILE, and DMS are captured.
     */
    val testedInstagramVersions: Set<String> = emptySet()

    // Instagram Lite 543.0.0.6.108 (1137258343) — stripped MainActivity with no view IDs.
    // Reels uses a full-screen vertical RecyclerView containing 1 visible full-screen ViewGroup
    // child and a right-edge vertical stack of clickable action buttons.
    val testedInstagramLiteVersions: Set<String> = emptySet()
    val liteReelsContainerViewIds: Set<String> = emptySet()
    val liteReelsMarkerViewIds: Set<String> = emptySet()
    val liteHomeFeedContainerViewIds: Set<String> = emptySet()
    const val LITE_REELS_LIST_CLASS: String = "androidx.recyclerview.widget.RecyclerView"
    const val LITE_FULL_SCREEN_CHILD_CLASS: String = "android.view.ViewGroup"
    const val LITE_CHILD_FULL_HEIGHT_RATIO: Float = 0.90f
    const val LITE_OTHER_CHILD_MAX_HEIGHT_RATIO: Float = 0.12f
    const val LITE_RIGHT_UFI_MIN_LEFT_RATIO: Float = 0.85f
    const val LITE_RIGHT_UFI_MAX_WIDTH_RATIO: Float = 0.16f
    const val LITE_RIGHT_UFI_MIN_TOP_RATIO: Float = 0.45f
    const val LITE_RIGHT_UFI_MAX_BOTTOM_RATIO: Float = 0.95f
    const val LITE_RIGHT_UFI_MIN_COUNT: Int = 4

    fun isSupportedPackage(packageName: String?): Boolean =
        packageName != null && packageName in supportedPackages

    fun isInstagramLiteVersionTested(versionName: String?): Boolean =
        !versionName.isNullOrBlank() && versionName in testedInstagramLiteVersions

    // Verified from Instagram 461.0.0.0.0 (386700068).
    const val SWIPEABLE_TAB_PAGER_VIEW_ID: String =
        "com.instagram.android:id/swipeable_tab_view_pager"
    const val REELS_VIEW_PAGER_ID: String =
        "com.instagram.android:id/clips_viewer_view_pager"
    const val REELS_TAB_VIEW_ID: String = "com.instagram.android:id/clips_tab"
    const val HOME_FEED_TAB_VIEW_ID: String = "com.instagram.android:id/feed_tab"
    const val REELS_SCRUBBER_VIEW_ID: String = "com.instagram.android:id/scrubber"
    const val REELS_VIEW_PAGER_CLASS: String = "androidx.viewpager.widget.ViewPager"

    val reelsContainerViewIds: Set<String> = setOf(REELS_VIEW_PAGER_ID)

    val reelsMarkerViewIds: Set<String> = setOf(
        "com.instagram.android:id/clips_video_container",
        "com.instagram.android:id/clips_media_component",
        "com.instagram.android:id/clips_ufi_component"
    )

    // Observed in the hidden Home tab of Instagram 461.0.0.0.0.
    val homeFeedContainerViewIds: Set<String> = setOf(
        "com.instagram.android:id/row_feed_profile_header",
        "com.instagram.android:id/row_feed_view_group_buttons",
        "com.instagram.android:id/row_feed_photo_profile_name"
    )

    // PLACEHOLDER — populate only after real device inspection of these screens.
    val storiesContainerViewIds: Set<String> = emptySet()
    val commentsOrShareSheetViewIds: Set<String> = emptySet()

    val pagerClassNames: Set<String> = setOf(
        "androidx.viewpager2.widget.ViewPager2",
        "androidx.viewpager.widget.ViewPager"
    )

    val scrollableContainerClassNames: Set<String> = setOf(
        "androidx.recyclerview.widget.RecyclerView",
        "android.support.v7.widget.RecyclerView",
        "androidx.viewpager2.widget.ViewPager2",
        "androidx.viewpager.widget.ViewPager",
        "android.widget.ListView"
    )

    const val SEEK_BAR_CLASS_NAME: String = "android.widget.SeekBar"
    const val VIEW_CLASS_NAME: String = "android.view.View"

    // Hierarchy traversal safety limits (Section 7).
    const val MAX_TRAVERSAL_DEPTH: Int = 20
    const val MAX_TRAVERSAL_NODES: Int = 250
    const val CONTENT_EVENT_DEBOUNCE_MS: Long = 180L

    // Structural thresholds.
    const val FULL_SCREEN_MIN_WIDTH_RATIO: Float = 0.85f
    const val FULL_SCREEN_MIN_HEIGHT_RATIO: Float = 0.72f
    const val REELS_PAGER_MIN_WIDTH_RATIO: Float = 0.75f
    const val REELS_PAGER_MIN_HEIGHT_RATIO: Float = 0.65f
    const val SHEET_MIN_WIDTH_RATIO: Float = 0.85f
    const val SHEET_MAX_HEIGHT_RATIO: Float = 0.78f
    const val SHEET_MIN_HEIGHT_RATIO: Float = 0.25f
    const val BOTTOM_NAV_TOP_RATIO: Float = 0.82f

    // Counting & session timing constants (Sections 3.1, 3.3, 10).
    // Updated per user request: increment Reel count after 2 seconds dwell.
    const val MIN_REEL_DWELL_MS: Long = 2_000L
    const val MIN_COUNT_INTERVAL_MS: Long = 1_000L
    const val CANDIDATE_TIMEOUT_MS: Long = 2_000L
    const val SESSION_CONTINUE_WINDOW_MS: Long = 60_000L

    fun isInstagramVersionTested(versionName: String?): Boolean {
        return !versionName.isNullOrBlank() && versionName in testedInstagramVersions
    }
}
