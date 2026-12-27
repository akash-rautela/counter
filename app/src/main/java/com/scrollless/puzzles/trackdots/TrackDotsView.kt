package com.scrollless.puzzles.trackdots

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.scrollless.R
import com.scrollless.puzzles.core.PuzzlePhase
import com.scrollless.puzzles.core.PuzzleResult

/**
 * Custom Canvas view for Track the Dots.
 * Marks targets using BOTH outline ring + inner shape marker and accent color (never color alone).
 */
class TrackDotsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var onFeedbackListener: ((TrackDotsTapFeedback) -> Unit)? = null
    var onPhaseListener: ((TrackDotsSubPhase, Int, Int, Int) -> Unit)? = null
    var onTickListener: ((Long) -> Unit)? = null
    var onFinishedListener: ((PuzzleResult) -> Unit)? = null

    private var engine: TrackDotsEngine? = null
    private var currentPositions: List<DotPos> = emptyList()
    private var loopRunning: Boolean = false
    private var lastTickSec: Long = -1L
    private var lastSubPhase: TrackDotsSubPhase? = null
    private var lastRoundIdx: Int = -1

    private val density = resources.displayMetrics.density
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val targetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!loopRunning) return
            val eng = engine ?: return
            val now = SystemClock.elapsedRealtime()
            val exp = eng.checkExpiry(now)
            if (exp != null) {
                loopRunning = false
                invalidate()
                onFinishedListener?.invoke(exp)
                return
            }
            if (eng.phase == PuzzlePhase.PLAYING) {
                currentPositions = eng.updateState(now)
                if (eng.subPhase != lastSubPhase || eng.currentRoundIndex != lastRoundIdx) {
                    lastSubPhase = eng.subPhase
                    lastRoundIdx = eng.currentRoundIndex
                    onPhaseListener?.invoke(eng.subPhase, eng.currentRoundIndex + 1, eng.roundsWon, eng.roundsLost)
                }
                val rem = eng.remainingMs(now)
                val sec = ((rem + 999L) / 1000L).coerceAtLeast(0L)
                if (sec != lastTickSec) {
                    lastTickSec = sec
                    onTickListener?.invoke(rem)
                }
                invalidate()
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    init {
        isClickable = true
        refreshColors()
    }

    private fun refreshColors() {
        dotPaint.color = ContextCompat.getColor(context, R.color.sl_text_secondary)
        targetPaint.color = ContextCompat.getColor(context, R.color.sl_accent)
        ringPaint.color = ContextCompat.getColor(context, R.color.sl_text_primary)
        borderPaint.color = ContextCompat.getColor(context, R.color.sl_card_stroke)
        markerPaint.color = ContextCompat.getColor(context, R.color.sl_on_accent)
    }

    fun attachEngine(newEngine: TrackDotsEngine) {
        refreshColors()
        engine = newEngine
        lastTickSec = -1L
        lastSubPhase = null
        lastRoundIdx = -1
        currentPositions = newEngine.updateState(SystemClock.elapsedRealtime())
        stopFrameLoop()
        loopRunning = true
        Choreographer.getInstance().postFrameCallback(frameCallback)
        invalidate()
    }

    fun stopFrameLoop() {
        loopRunning = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    override fun onDetachedFromWindow() {
        stopFrameLoop()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val eng = engine ?: return
        val r = TrackDotsConfig.DOT_RADIUS_DP * density
        canvas.drawRoundRect(2f * density, 2f * density, width - 2f * density, height - 2f * density, 16f * density, 16f * density, borderPaint)

        val round = eng.currentRound()
        val selected = eng.selectedTargets()
        val showTargets = eng.subPhase == TrackDotsSubPhase.HIGHLIGHT

        for (i in currentPositions.indices) {
            val pos = currentPositions[i]
            val px = pos.xDp * density
            val py = pos.yDp * density
            val isHighlightedTarget = showTargets && i in round.targetIndices
            val isSelectedTarget = i in selected

            when {
                isHighlightedTarget || isSelectedTarget -> {
                    canvas.drawCircle(px, py, r, targetPaint)
                    canvas.drawCircle(px, py, r + 3.5f * density, ringPaint)
                    canvas.drawCircle(px, py, r * 0.34f, markerPaint)
                }
                else -> {
                    canvas.drawCircle(px, py, r, dotPaint)
                }
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_DOWN) return super.onTouchEvent(event)
        val eng = engine ?: return false
        if (eng.phase != PuzzlePhase.PLAYING) return false
        val fb = eng.onTapDp(event.x / density, event.y / density, SystemClock.elapsedRealtime())
        when (fb) {
            is TrackDotsTapFeedback.SelectedTarget -> {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onFeedbackListener?.invoke(fb)
                if (fb.gameWon) {
                    stopFrameLoop()
                    eng.terminalResult()?.let { onFinishedListener?.invoke(it) }
                } else {
                    invalidate()
                }
            }
            is TrackDotsTapFeedback.WrongDot -> {
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                onFeedbackListener?.invoke(fb)
                if (fb.gameFailed) {
                    stopFrameLoop()
                    eng.terminalResult()?.let { onFinishedListener?.invoke(it) }
                } else {
                    invalidate()
                }
            }
            is TrackDotsTapFeedback.RoundTimeout -> {
                onFeedbackListener?.invoke(fb)
                if (fb.gameFailed) {
                    stopFrameLoop()
                    eng.terminalResult()?.let { onFinishedListener?.invoke(it) }
                }
            }
            TrackDotsTapFeedback.Ignored -> Unit
        }
        return true
    }
}
