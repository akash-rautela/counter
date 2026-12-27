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
import com.scrollless.database.DailyStats
import com.scrollless.ui.Formatters

/**
 * Lightweight native Canvas bar chart (zero charting libraries, no animations).
 * Includes clean horizontal gridlines and right-aligned Y-axis labels matching the app theme.
 */
class BarChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var entries: List<DailyStats> = emptyList()
    private var maxValue: Int = 10

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.sl_accent)
        style = Paint.Style.FILL
    }

    private val zeroBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.sl_divider)
        style = Paint.Style.FILL
    }

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.sl_divider)
        strokeWidth = dp(1f)
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.sl_text_secondary)
        textSize = sp(11f)
        textAlign = Paint.Align.CENTER
    }

    private val yAxisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.sl_text_secondary)
        textSize = sp(10f)
        textAlign = Paint.Align.RIGHT
    }

    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.sl_text_primary)
        textSize = sp(11f)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val rect = RectF()

    fun setData(data: List<DailyStats>) {
        entries = data
        val peak = data.maxOfOrNull { it.reelsCount } ?: 0
        maxValue = niceScaleMax(peak)
        contentDescription = if (data.isEmpty()) {
            context.getString(R.string.chart_empty)
        } else {
            "Daily Reels chart, ${data.size} days, peak $peak Reels"
        }
        invalidate()
    }

    private fun niceScaleMax(peak: Int): Int {
        if (peak <= 0) return 10
        val raw = (peak * 1.2f).toInt().coerceAtLeast(peak + 2)
        val step = when {
            raw <= 10 -> 2
            raw <= 30 -> 10
            raw <= 100 -> 20
            else -> 50
        }
        return ((raw + step - 1) / step) * step
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val topPad = dp(18f)
        val bottomPad = dp(26f)
        val leftPad = dp(4f)
        val rightAxisPad = dp(26f)
        val chartWidth = (w - leftPad - rightAxisPad).coerceAtLeast(10f)
        val chartHeight = (h - topPad - bottomPad).coerceAtLeast(10f)
        val baselineY = topPad + chartHeight
        val midY = topPad + chartHeight / 2f
        val chartRight = leftPad + chartWidth

        // Subtle horizontal gridlines + right-aligned Y-axis labels (0, mid, max).
        val labelOffsetY = (yAxisPaint.descent() + yAxisPaint.ascent()) / 2f
        canvas.drawLine(leftPad, topPad, chartRight, topPad, gridPaint)
        canvas.drawText(maxValue.toString(), w, topPad - labelOffsetY, yAxisPaint)

        canvas.drawLine(leftPad, midY, chartRight, midY, gridPaint)
        canvas.drawText((maxValue / 2).toString(), w, midY - labelOffsetY, yAxisPaint)

        canvas.drawLine(leftPad, baselineY, chartRight, baselineY, gridPaint)
        canvas.drawText("0", w, baselineY - labelOffsetY, yAxisPaint)

        if (entries.isEmpty()) {
            canvas.drawText(
                context.getString(R.string.chart_empty),
                leftPad + chartWidth / 2f,
                midY,
                labelPaint
            )
            return
        }

        val count = entries.size
        val slotWidth = chartWidth / count
        val barWidth = (slotWidth * 0.56f).coerceIn(dp(2f), dp(26f))
        val showValueAboveBar = count <= 7
        val labelStep = when {
            count <= 7 -> 1
            count <= 30 -> 5
            else -> 15
        }
        val corner = dp(5f)

        for (i in entries.indices) {
            val item = entries[i]
            val cx = leftPad + slotWidth * i + slotWidth / 2f
            val ratio = item.reelsCount.toFloat() / maxValue.toFloat()

            if (item.reelsCount > 0) {
                val barHeight = (chartHeight * ratio).coerceAtLeast(dp(4f))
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
                        (baselineY - barHeight - dp(6f)).coerceAtLeast(sp(11f)),
                        valuePaint
                    )
                }
            } else {
                val stubHeight = dp(2f)
                rect.set(cx - barWidth / 2f, baselineY - stubHeight, cx + barWidth / 2f, baselineY)
                canvas.drawRoundRect(rect, dp(1f), dp(1f), zeroBarPaint)
            }

            if (i % labelStep == 0 || i == count - 1) {
                val label = Formatters.formatDayAxisLabel(item.date, count)
                canvas.drawText(label, cx, h - dp(6f), labelPaint)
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