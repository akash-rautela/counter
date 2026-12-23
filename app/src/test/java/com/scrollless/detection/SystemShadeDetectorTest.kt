package com.scrollless.detection

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemShadeDetectorTest {

    private val metrics = ScreenMetrics(widthPx = 1080, heightPx = 2400)

    @Test
    fun detectsExpandedShadeAndQuickSettings() {
        assertTrue(
            SystemShadeDetector.isShadeCoveringScreen(
                packageName = "com.android.systemui",
                bounds = NodeBounds(0, 0, 1080, 2400),
                metrics = metrics
            )
        )
        assertTrue(
            SystemShadeDetector.isShadeCoveringScreen(
                packageName = "com.android.systemui",
                bounds = NodeBounds(0, 0, 1080, 1300),
                metrics = metrics
            )
        )
    }

    @Test
    fun ignoresStatusBarVolumePanelHeadsUpAndInstagram() {
        // Status bar
        assertFalse(
            SystemShadeDetector.isShadeCoveringScreen(
                packageName = "com.android.systemui",
                bounds = NodeBounds(0, 0, 1080, 117),
                metrics = metrics
            )
        )
        // Heads-up notification banner
        assertFalse(
            SystemShadeDetector.isShadeCoveringScreen(
                packageName = "com.android.systemui",
                bounds = NodeBounds(24, 100, 1056, 360),
                metrics = metrics
            )
        )
        // Volume panel
        assertFalse(
            SystemShadeDetector.isShadeCoveringScreen(
                packageName = "com.android.systemui",
                bounds = NodeBounds(940, 700, 1060, 1400),
                metrics = metrics
            )
        )
        // Full-screen Instagram window
        assertFalse(
            SystemShadeDetector.isShadeCoveringScreen(
                packageName = DetectionSignatures.INSTAGRAM_PACKAGE,
                bounds = NodeBounds(0, 0, 1080, 2400),
                metrics = metrics
            )
        )
    }
}
