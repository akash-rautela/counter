package com.scrollless.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import androidx.core.content.ContextCompat
import com.scrollless.R
import com.scrollless.database.DailyStats
import com.scrollless.ui.Formatters

/**
 * Lightweight native Canvas bar chart (zero charting libraries, no animations).
 * Adapts cleanly to 7, 30, and 90 day views, Light/Dark themes, and font scaling.
 */
class BarChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var entries: List<DailyStats> = emptyList()
    private var maxValue: Int = 1

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.sl_accent)
        style = Paint.Style.FILL
    }

    private val zeroBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.sl_divider)
        style = Paint.Style.FILL
    }

    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.sl_divider)
        strokeWidth = dp(1f)
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.sl_text_secondary)
        textSize = sp(11f)
        textAlign = Paint.Align.CENTER
    }

    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.sl_text_primary)
        textSize = sp(10f)
        textAlign = Paint.Align.CENTER
    }

    private val rect = RectF()

    fun setData(data: List<DailyStats>) {
        entries = data
        maxValue = (data.maxOfOrNull { it.reelsCount } ?: 0).coerceAtLeast(1)
        contentDescription = if (data.isEmpty()) {
            context.getString(R.string.chart_empty)
        } else {
            "Daily Reels chart, ${data.size} days, peak $maxValue Reels"
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val topPad = dp(20f)
        val bottomPad = dp(26f)
        val sidePad = dp(6f)
        val chartHeight = (h - topPad - bottomPad).coerceAtLeast(10f)
        val baselineY = topPad + chartHeight

        canvas.drawLine(sidePad, baselineY, w - sidePad, baselineY, axisPaint)

        if (entries.isEmpty()) {
            canvas.drawText(
                context.getString(R.string.chart_empty),
                w / 2f,
                topPad + chartHeight / 2f,
                labelPaint
            )
            return
        }

        val count = entries.size
        val slotWidth = (w - sidePad * 2f) / count
        val barWidth = (slotWidth * 0.62f).coerceIn(dp(2f), dp(28f))
        val showValueAboveBar = count <= 7
        val labelStep = when {
            count <= 7 -> 1
            count <= 30 -> 5
            else -> 15
        }
        val corner = dp(3f)

        for (i in entries.indices) {
            val item = entries[i]
            val cx = sidePad + slotWidth * i + slotWidth / 2f
            val ratio = item.reelsCount.toFloat() / maxValue.toFloat()

            if (item.reelsCount > 0) {
                val barHeight = (chartHeight * ratio).coerceAtLeast(dp(3f))
                rect.set(
                    cx - barWidth / 2f,
                    baselineY - barHeight,
                    cx + barWidth / 2f,
                    baselineY
                )
                canvas.drawRoundRect(rect, corner, corner, barPaint)
                if (showValueAboveBar) {
                    canvas.drawText(
                        item.reelsCount.toString(),
                        cx,
                        (baselineY - barHeight - dp(5f)).coerceAtLeast(sp(11f)),
                        valuePaint
                    )
                }
            } else {
                val stubHeight = dp(2f)
                rect.set(cx - barWidth / 2f, baselineY - stubHeight, cx + barWidth / 2f, baselineY)
                canvas.drawRect(rect, zeroBarPaint)
            }

            if (i % labelStep == 0 || i == count - 1) {
                val label = Formatters.formatDayAxisLabel(item.date, count)
                canvas.drawText(label, cx, h - dp(8f), labelPaint)
            }
        }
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
