package com.scrollless.puzzles.numberhunt

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.scrollless.R
import com.scrollless.puzzles.core.PuzzlePhase
import com.scrollless.puzzles.core.PuzzleResult

/**
 * Custom Canvas view for Number Hunt.
 *
 * - Concentric rings rotate rigidly using `Choreographer` and elapsed monotonic time.
 * - Numbers stay upright and readable; marked (found) numbers rotate with their ring.
 * - Automatically disables rotation when the system "remove animations" setting is active.
 * - Zero animation libraries; stops frame callbacks immediately when the attempt finishes.
 */
class NumberHuntView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr), Choreographer.FrameCallback {

    var onFeedbackListener: ((NumberHuntTapFeedback) -> Unit)? = null
    var onFinishedListener: ((PuzzleResult) -> Unit)? = null
    var onTickListener: ((remainingMs: Long) -> Unit)? = null

    private var engine: NumberHuntEngine? = null
    private var frameLoopActive: Boolean = false
    private var wrongFlashNodeValue: Int? = null
    private var wrongFlashUntilElapsedMs: Long = 0L

    private val density: Float = resources.displayMetrics.density
    private val fontScale: Float = resources.configuration.fontScale

    private val circleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.sl_surface)
        style = Paint.Style.FILL
    }
    private val circleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.sl_card_stroke)
        style = Paint.Style.STROKE
        strokeWidth = dp(1.2f)
    }
    private val ringGuidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.sl_divider)
        style = Paint.Style.STROKE
        strokeWidth = dp(0.8f)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.sl_text_primary)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
    }
    private val doneFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.sl_accent)
        style = Paint.Style.FILL
        alpha = 46
    }
    private val doneStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.sl_accent)
        style = Paint.Style.STROKE
        strokeWidth = dp(1.4f)
    }
    private val doneTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.sl_accent)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val wrongStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.sl_danger)
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
    }

    fun attachEngine(newEngine: NumberHuntEngine) {
        stopFrameLoop()
        engine = newEngine
        wrongFlashNodeValue = null
        updateContentDescription(newEngine)
        invalidate()
        if (newEngine.phase == PuzzlePhase.PLAYING) {
            startFrameLoop()
        }
    }

    fun startFrameLoop() {
        if (frameLoopActive) return
        frameLoopActive = true
        Choreographer.getInstance().postFrameCallback(this)
    }

    fun stopFrameLoop() {
        if (!frameLoopActive) return
        frameLoopActive = false
        Choreographer.getInstance().removeFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!frameLoopActive) return
        val eng = engine ?: run {
            stopFrameLoop()
            return
        }
        val now = SystemClock.elapsedRealtime()
        val expired = eng.checkExpiry(now)
        if (expired != null) {
            stopFrameLoop()
            invalidate()
            onFinishedListener?.invoke(expired)
            return
        }
        onTickListener?.invoke(eng.remainingMs(now))
        invalidate()
        if (eng.phase == PuzzlePhase.PLAYING) {
            Choreographer.getInstance().postFrameCallback(this)
        } else {
            stopFrameLoop()
        }
    }

    override fun onDetachedFromWindow() {
        stopFrameLoop()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val side = minOf(w, h)
        setMeasuredDimension(side, side)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val eng = engine ?: return
        val layout = eng.layout
        val now = SystemClock.elapsedRealtime()
        val elapsed = if (eng.phase == PuzzlePhase.INSTRUCTION) 0L else eng.elapsedGameplayMs(now)

        val cxPx = width / 2f
        val cyPx = height / 2f
        val radiusPx = minOf(width, height) / 2f - dp(2f)

        // Outer disc and subtle concentric guide rings.
        canvas.drawCircle(cxPx, cyPx, radiusPx, circleFillPaint)
        canvas.drawCircle(cxPx, cyPx, radiusPx, circleStrokePaint)
        for (i in 1 until layout.ringRadiiDp.size) {
            canvas.drawCircle(cxPx, cyPx, dp(layout.ringRadiiDp[i]), ringGuidePaint)
        }

        val scaleX = width.toFloat() / layout.widthDp.coerceAtLeast(1f)
        val scaleY = height.toFloat() / layout.heightDp.coerceAtLeast(1f)
        val layoutCx = layout.widthDp / 2f
        val layoutCy = layout.heightDp / 2f
        val showWrong = wrongFlashNodeValue != null && now < wrongFlashUntilElapsedMs

        for (node in layout.nodes) {
            val xPx = node.xDpAt(layoutCx, elapsed, eng.config.rotationSpeedDegPerSec, eng.rotationEnabled) * scaleX
            val yPx = node.yDpAt(layoutCy, elapsed, eng.config.rotationSpeedDegPerSec, eng.rotationEnabled) * scaleY
            val completed = eng.isCompleted(node.value)
            val isWrongFlash = showWrong && wrongFlashNodeValue == node.value

            val sizePx = sp(node.fontSizeSp)
            val badgeRadius = dp(13.5f)
            if (completed) {
                canvas.drawCircle(xPx, yPx, badgeRadius, doneFillPaint)
                canvas.drawCircle(xPx, yPx, badgeRadius, doneStrokePaint)
                doneTextPaint.textSize = sizePx
                val textY = yPx - (doneTextPaint.descent() + doneTextPaint.ascent()) / 2f
                canvas.drawText(node.value.toString(), xPx, textY, doneTextPaint)
            } else {
                if (isWrongFlash) {
                    canvas.drawCircle(xPx, yPx, badgeRadius + dp(1.5f), wrongStrokePaint)
                }
                textPaint.textSize = sizePx
                val textY = yPx - (textPaint.descent() + textPaint.ascent()) / 2f
                canvas.drawText(node.value.toString(), xPx, textY, textPaint)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_DOWN) return false
        val eng = engine ?: return false
        if (eng.phase != PuzzlePhase.PLAYING) return false

        val now = SystemClock.elapsedRealtime()
        val xDp = event.x / density
        val yDp = event.y / density
        val feedback = eng.onTapDp(xDp, yDp, now)

        when (feedback) {
            NumberHuntTapFeedback.Ignored -> Unit
            is NumberHuntTapFeedback.Correct -> {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                updateContentDescription(eng)
                invalidate()
                onFeedbackListener?.invoke(feedback)
                if (feedback.completed) {
                    stopFrameLoop()
                    eng.terminalResult()?.let { onFinishedListener?.invoke(it) }
                }
            }
            is NumberHuntTapFeedback.Wrong -> {
                wrongFlashNodeValue = feedback.tappedValue
                wrongFlashUntilElapsedMs = now + 350L
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    performHapticFeedback(HapticFeedbackConstants.REJECT)
                } else {
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                }
                updateContentDescription(eng)
                invalidate()
                onFeedbackListener?.invoke(feedback)
                if (feedback.failed) {
                    stopFrameLoop()
                    eng.terminalResult()?.let { onFinishedListener?.invoke(it) }
                }
            }
            NumberHuntTapFeedback.Expired -> {
                stopFrameLoop()
                invalidate()
                onFeedbackListener?.invoke(feedback)
                eng.terminalResult()?.let { onFinishedListener?.invoke(it) }
            }
        }
        return true
    }

    private fun updateContentDescription(eng: NumberHuntEngine) {
        contentDescription = "Number Hunt, ${eng.difficulty.name}. Find ${eng.nextTarget} of ${eng.config.targetCount}. Mistakes ${eng.mistakes} of ${eng.config.maxMistakes}."
    }

    private fun dp(value: Float): Float = value * density

    private fun sp(value: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        value,
        resources.displayMetrics
    )

    companion object {
        fun areSystemAnimationsDisabled(context: Context): Boolean {
            return try {
                val scale = Settings.Global.getFloat(
                    context.contentResolver,
                    Settings.Global.ANIMATOR_DURATION_SCALE,
                    1f
                )
                scale == 0f
            } catch (_: Exception) {
                false
            }
        }
    }
}
