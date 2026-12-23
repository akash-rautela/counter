package com.scrollless.detection

/**
 * Pure Kotlin helper to distinguish the Android notification shade / Quick Settings panel
 * from small transient system windows (status bar strip, volume panel, heads-up banner).
 *
 * Uses window package and geometry only — never reads notification text or content.
 */
object SystemShadeDetector {
    const val SYSTEM_UI_PACKAGE = "com.android.systemui"
    private const val SHADE_MIN_WIDTH_RATIO = 0.80f
    private const val SHADE_MIN_HEIGHT_RATIO = 0.45f

    fun isShadeCoveringScreen(
        packageName: String?,
        bounds: NodeBounds,
        metrics: ScreenMetrics
    ): Boolean {
        if (packageName != SYSTEM_UI_PACKAGE) return false
        if (metrics.widthPx <= 0 || metrics.heightPx <= 0) return false
        val widthRatio = bounds.width.toFloat() / metrics.widthPx.toFloat()
        val heightRatio = bounds.height.toFloat() / metrics.heightPx.toFloat()
        return widthRatio >= SHADE_MIN_WIDTH_RATIO && heightRatio >= SHADE_MIN_HEIGHT_RATIO
    }
}
