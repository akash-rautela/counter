package com.scrollless.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.scrollless.R

/**
 * Compact, slightly transparent, non-interactive floating Reel counter view.
 * No animations. Keeps daily-limit color & label unchanged.
 * Optionally shows one short Reality Check milestone line for 4 seconds.
 */
class CounterOverlay(context: Context) : LinearLayout(context) {

    private val countText: TextView
    private val limitLabel: TextView
    private val realityCheckLineView: TextView
    private val backgroundDrawable: GradientDrawable

    private var lastCount: Int = -1
    private var lastLimitReached: Boolean? = null
    private var lastRealityCheckLine: String? = null

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        alpha = 0.90f

        val padH = dp(12)
        val padV = dp(6)
        setPadding(padH, padV, padH, padV)

        backgroundDrawable = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(ContextCompat.getColor(context, R.color.sl_overlay_bg))
            setStroke(dp(1), ContextCompat.getColor(context, R.color.sl_overlay_stroke))
        }
        background = backgroundDrawable

        countText = TextView(context).apply {
            setTextColor(ContextCompat.getColor(context, R.color.sl_overlay_text))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            includeFontPadding = false
        }

        limitLabel = TextView(context).apply {
            setTextColor(ContextCompat.getColor(context, R.color.sl_overlay_limit_text))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            text = context.getString(R.string.overlay_limit_reached)
            visibility = GONE
            includeFontPadding = false
        }

        realityCheckLineView = TextView(context).apply {
            setTextColor(ContextCompat.getColor(context, R.color.sl_overlay_rc_text))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            visibility = GONE
            includeFontPadding = false
            setPadding(0, dp(2), 0, 0)
        }

        addView(countText)
        addView(limitLabel)
        addView(realityCheckLineView)
    }

    /**
     * Updates view content ONLY when count, limit state, or Reality Check line changes.
     */
    fun render(todayCount: Int, dailyLimit: Int, realityCheckLine: String?) {
        val limitReached = dailyLimit > 0 && todayCount >= dailyLimit
        if (todayCount == lastCount &&
            limitReached == lastLimitReached &&
            realityCheckLine == lastRealityCheckLine
        ) {
            return
        }

        lastCount = todayCount
        lastLimitReached = limitReached
        lastRealityCheckLine = realityCheckLine

        countText.text = context.resources.getQuantityString(
            R.plurals.overlay_reels_count,
            todayCount,
            todayCount
        )

        if (limitReached) {
            backgroundDrawable.setColor(ContextCompat.getColor(context, R.color.sl_overlay_limit_bg))
            backgroundDrawable.setStroke(dp(1), ContextCompat.getColor(context, R.color.sl_overlay_limit_stroke))
            countText.setTextColor(Color.WHITE)
            limitLabel.visibility = VISIBLE
            realityCheckLineView.setTextColor(Color.WHITE)
        } else {
            backgroundDrawable.setColor(ContextCompat.getColor(context, R.color.sl_overlay_bg))
            backgroundDrawable.setStroke(dp(1), ContextCompat.getColor(context, R.color.sl_overlay_stroke))
            countText.setTextColor(ContextCompat.getColor(context, R.color.sl_overlay_text))
            limitLabel.visibility = GONE
            realityCheckLineView.setTextColor(ContextCompat.getColor(context, R.color.sl_overlay_rc_text))
        }

        if (!realityCheckLine.isNullOrBlank()) {
            realityCheckLineView.text = realityCheckLine
            realityCheckLineView.visibility = VISIBLE
        } else {
            realityCheckLineView.text = ""
            realityCheckLineView.visibility = GONE
        }
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics
    ).toInt()
}
