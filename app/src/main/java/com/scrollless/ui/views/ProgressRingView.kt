package com.scrollless.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import androidx.core.content.ContextCompat
import com.scrollless.R

/**
 * Lightweight native Canvas circular progress ring used in the Dashboard hero card.
 * Zero animation libraries; respects Light/Dark theme tokens.
 */
class ProgressRingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var progressPct: Int = 0
    private var isLimitReached: Boolean = false

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.sl_divider)
        style = Paint.Style.STROKE
        strokeWidth = dp(6f)
        strokeCap = Paint.Cap.ROUND
    }

    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.sl_accent)
        style = Paint.Style.STROKE
        strokeWidth = dp(6f)
        strokeCap = Paint.Cap.ROUND
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.sl_text_primary)
        textSize = sp(15f)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val oval = RectF()

    fun setProgress(percent: Int, limitReached: Boolean = false) {
        progressPct = percent.coerceIn(0, 100)
        isLimitReached = limitReached
        progressPaint.color = ContextCompat.getColor(
            context,
            if (limitReached) R.color.sl_danger else R.color.sl_accent
        )
        contentDescription = "$progressPct percent of daily limit"
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val stroke = trackPaint.strokeWidth
        val size = minOf(w, h) - stroke
        val left = (w - size) / 2f
        val top = (h - size) / 2f
        oval.set(left, top, left + size, top + size)

        canvas.drawArc(oval, 0f, 360f, false, trackPaint)
        if (progressPct > 0) {
            val sweep = 360f * (progressPct / 100f)
            canvas.drawArc(oval, -90f, sweep, false, progressPaint)
        }

        val label = "$progressPct%"
        val textY = (h / 2f) - ((textPaint.descent() + textPaint.ascent()) / 2f)
        canvas.drawText(label, w / 2f, textY, textPaint)
    }

    private fun dp(value: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value,
        resources.displayMetrics
    )

    private fun sp(value: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        value,
        resources.displayMetrics
    )
}