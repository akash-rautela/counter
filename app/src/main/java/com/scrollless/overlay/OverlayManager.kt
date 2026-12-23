package com.scrollless.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager

/**
 * Manages the non-interactive TYPE_ACCESSIBILITY_OVERLAY floating Reel counter.
 *
 * - Uses FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE so ALL touches reach Instagram.
 * - Sized to WRAP_CONTENT.
 * - Needs no "Display over other apps" permission.
 * - Four presets avoid Instagram's action buttons (right side) and bottom captions,
 *   and respect display cutouts and system bars.
 */
class OverlayManager(private val serviceContext: Context) {

    private val windowManager =
        serviceContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var overlayView: CounterOverlay? = null
    private var isShowing: Boolean = false
    private var isTemporarilyHidden: Boolean = false
    private var currentPositionPreset: Int = -1
    private var lastCount: Int = 0
    private var lastDailyLimit: Int = 0
    private var lastRealityCheckLine: String? = null

    fun showOrUpdate(
        count: Int,
        dailyLimit: Int,
        positionPreset: Int,
        realityCheckLine: String? = lastRealityCheckLine
    ) {
        val view = overlayView ?: CounterOverlay(serviceContext).also { overlayView = it }
        view.render(count, dailyLimit, realityCheckLine)

        lastCount = count
        lastDailyLimit = dailyLimit
        lastRealityCheckLine = realityCheckLine

        val params = buildLayoutParams(positionPreset)
        if (!isShowing) {
            try {
                view.visibility = if (isTemporarilyHidden) android.view.View.GONE else android.view.View.VISIBLE
                windowManager.addView(view, params)
                isShowing = true
                currentPositionPreset = positionPreset
            } catch (_: Exception) {
                isShowing = false
            }
        } else if (positionPreset != currentPositionPreset) {
            try {
                windowManager.updateViewLayout(view, params)
                currentPositionPreset = positionPreset
            } catch (_: Exception) {
                // View may have been detached by system.
            }
        }
    }

    /**
     * Temporarily hides/restores the counter using View visibility instead of removing/re-adding
     * the WindowManager view — prevents flickering and unnecessary layout churn when the
     * notification shade or Quick Settings panel opens and closes.
     */
    fun setTemporarilyHidden(hidden: Boolean) {
        if (isTemporarilyHidden == hidden) return
        isTemporarilyHidden = hidden
        val view = overlayView ?: return
        if (isShowing) {
            view.visibility = if (hidden) android.view.View.GONE else android.view.View.VISIBLE
        }
    }

    fun setRealityCheckLine(line: String?) {
        lastRealityCheckLine = line
        if (isShowing) {
            overlayView?.render(lastCount, lastDailyLimit, line)
        }
    }

    fun updatePositionIfShowing(positionPreset: Int) {
        if (!isShowing) return
        val view = overlayView ?: return
        val params = buildLayoutParams(positionPreset)
        try {
            windowManager.updateViewLayout(view, params)
            currentPositionPreset = positionPreset
        } catch (_: Exception) {
            // Safe ignore if detached.
        }
    }

    fun repositionForConfigurationChange() {
        if (!isShowing) return
        val preset = if (currentPositionPreset in 0..3) currentPositionPreset else 0
        val view = overlayView ?: return
        try {
            windowManager.updateViewLayout(view, buildLayoutParams(preset))
        } catch (_: Exception) {
            // Safe ignore if detached.
        }
    }

    fun hide() {
        lastRealityCheckLine = null
        isTemporarilyHidden = false
        if (!isShowing) return
        val view = overlayView
        isShowing = false
        currentPositionPreset = -1
        if (view != null) {
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
                // Already removed.
            }
        }
    }

    fun destroy() {
        hide()
        overlayView = null
    }

    private fun buildLayoutParams(preset: Int): WindowManager.LayoutParams {
        val (safeTop, safeBottom, safeLeft, safeRight) = readSafeInsets()
        val marginH = dp(12)
        val marginV = dp(12)

        // Offset past Instagram's Reels top title bar / right UFI column / bottom captions.
        val gravity: Int
        val x: Int
        val y: Int

        when (preset.coerceIn(0, 3)) {
            0 -> { // Top-left (below Reels title bar)
                gravity = Gravity.TOP or Gravity.START
                x = safeLeft + marginH
                y = safeTop + dp(56)
            }
            1 -> { // Top-right (above right action column)
                gravity = Gravity.TOP or Gravity.END
                x = safeRight + marginH
                y = safeTop + dp(56)
            }
            2 -> { // Middle-left (above captions, away from right buttons)
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                x = safeLeft + marginH
                y = -dp(48)
            }
            else -> { // Lower-left (above Instagram author/caption block)
                gravity = Gravity.BOTTOM or Gravity.START
                x = safeLeft + marginH
                y = safeBottom + dp(168) + marginV
            }
        }

        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            this.gravity = gravity
            this.x = x
            this.y = y
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun readSafeInsets(): Quad {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val insets = windowManager.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.statusBars() or
                    WindowInsets.Type.navigationBars() or
                    WindowInsets.Type.displayCutout()
            )
            Quad(insets.top, insets.bottom, insets.left, insets.right)
        } else {
            // Sensible safe fallback on Android 8–10 (minSdk 26..29).
            Quad(dp(28), dp(48), 0, 0)
        }
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        serviceContext.resources.displayMetrics
    ).toInt()

    private data class Quad(val top: Int, val bottom: Int, val left: Int, val right: Int)
}
