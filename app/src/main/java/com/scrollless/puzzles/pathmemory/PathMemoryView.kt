package com.scrollless.puzzles.pathmemory

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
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
 * Custom Canvas view for Path Memory (>= 48dp cells).
 * Marks START with "S", highlights active playback cell with border + inner circle + accent fill.
 */
class PathMemoryView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var onFeedbackListener: ((PathTapFeedback) -> Unit)? = null
    var onPhaseListener: ((PathSubPhase) -> Unit)? = null
    var onTickListener: ((Long) -> Unit)? = null
    var onFinishedListener: ((PuzzleResult) -> Unit)? = null

    private var engine: PathMemoryEngine? = null
    private var litCell: GridCell? = null
    private var errorCell: GridCell? = null
    private var errorUntilMs: Long = 0L
    private var loopRunning: Boolean = false
    private var lastSubPhase: PathSubPhase? = null
    private var lastTickSec: Long = -1L

    private val density = resources.displayMetrics.density
    private val cellRect = RectF()
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
    }
    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val activeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
    }
    private val errorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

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
                val active = eng.updatePlaybackState(now)
                if (active != litCell) {
                    litCell = active
                    invalidate()
                }
                if (errorCell != null && now >= errorUntilMs) {
                    errorCell = null
                    invalidate()
                }
                if (eng.subPhase != lastSubPhase) {
                    lastSubPhase = eng.subPhase
                    onPhaseListener?.invoke(eng.subPhase)
                }
                val rem = eng.remainingMs(now)
                val sec = ((rem + 999L) / 1000L).coerceAtLeast(0L)
                if (sec != lastTickSec) {
                    lastTickSec = sec
                    onTickListener?.invoke(rem)
                }
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    init {
        isClickable = true
        refreshColors()
    }

    private fun refreshColors() {
        bgPaint.color = ContextCompat.getColor(context, R.color.sl_surface)
        strokePaint.color = ContextCompat.getColor(context, R.color.sl_card_stroke)
        activePaint.color = ContextCompat.getColor(context, R.color.sl_accent)
        activeBorderPaint.color = ContextCompat.getColor(context, R.color.sl_text_primary)
        errorPaint.color = ContextCompat.getColor(context, R.color.sl_danger)
        labelPaint.color = ContextCompat.getColor(context, R.color.sl_text_primary)
    }

    fun attachEngine(newEngine: PathMemoryEngine) {
        refreshColors()
        engine = newEngine
        litCell = null
        errorCell = null
        lastSubPhase = null
        lastTickSec = -1L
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

    private data class GridMetrics(val n: Int, val cellSize: Float, val gap: Float, val startX: Float, val startY: Float)

    private fun metrics(n: Int): GridMetrics {
        val pad = PathMemoryConfig.GRID_PAD_DP * density
        val gap = PathMemoryConfig.GRID_GAP_DP * density
        val usable = (minOf(width, height) - pad * 2f).coerceAtLeast(100f)
        val cellSize = (usable - gap * (n - 1)) / n
        val total = cellSize * n + gap * (n - 1)
        return GridMetrics(n, cellSize, gap, (width - total) / 2f, (height - total) / 2f)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val eng = engine ?: return
        val m = metrics(eng.config.gridSize)
        val corner = 10f * density
        val walked = eng.walkedCells().toSet()
        val now = SystemClock.elapsedRealtime()
        labelPaint.textSize = (m.cellSize * 0.36f).coerceAtLeast(14f * density)
        val textBaselineOffset = -(labelPaint.descent() + labelPaint.ascent()) / 2f

        for (r in 0 until m.n) {
            for (c in 0 until m.n) {
                val cell = GridCell(r, c)
                val left = m.startX + c * (m.cellSize + m.gap)
                val top = m.startY + r * (m.cellSize + m.gap)
                cellRect.set(left, top, left + m.cellSize, top + m.cellSize)

                val isPlayback = litCell == cell
                val isError = errorCell == cell && now < errorUntilMs
                val isWalked = eng.subPhase == PathSubPhase.RECALL && cell in walked
                val isStart = cell == eng.startCell

                when {
                    isError -> {
                        canvas.drawRoundRect(cellRect, corner, corner, errorPaint)
                        canvas.drawRoundRect(cellRect, corner, corner, activeBorderPaint)
                    }
                    isPlayback || isWalked -> {
                        canvas.drawRoundRect(cellRect, corner, corner, activePaint)
                        canvas.drawRoundRect(cellRect, corner, corner, activeBorderPaint)
                    }
                    else -> {
                        canvas.drawRoundRect(cellRect, corner, corner, bgPaint)
                        canvas.drawRoundRect(cellRect, corner, corner, if (isStart) activeBorderPaint else strokePaint)
                    }
                }

                if (isStart) {
                    labelPaint.color = ContextCompat.getColor(
                        context,
                        if (isPlayback || isWalked || isError) R.color.sl_on_accent else R.color.sl_text_primary
                    )
                    canvas.drawText("S", cellRect.centerX(), cellRect.centerY() + textBaselineOffset, labelPaint)
                }
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_DOWN) return super.onTouchEvent(event)
        val eng = engine ?: return false
        if (eng.phase != PuzzlePhase.PLAYING) return false
        val m = metrics(eng.config.gridSize)
        val col = ((event.x - m.startX) / (m.cellSize + m.gap)).toInt()
        val row = ((event.y - m.startY) / (m.cellSize + m.gap)).toInt()
        if (row !in 0 until m.n || col !in 0 until m.n) return true
        val left = m.startX + col * (m.cellSize + m.gap)
        val top = m.startY + row * (m.cellSize + m.gap)
        if (event.x > left + m.cellSize || event.y > top + m.cellSize) return true

        val now = SystemClock.elapsedRealtime()
        val fb = eng.onCellTap(GridCell(row, col), now)
        when (fb) {
            is PathTapFeedback.CorrectStep -> {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                invalidate()
                onFeedbackListener?.invoke(fb)
                if (fb.completed) {
                    stopFrameLoop()
                    eng.terminalResult()?.let { onFinishedListener?.invoke(it) }
                }
            }
            is PathTapFeedback.WrongRestart -> {
                errorCell = fb.tapped
                errorUntilMs = now + 350L
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                invalidate()
                onFeedbackListener?.invoke(fb)
                if (fb.failed) {
                    stopFrameLoop()
                    eng.terminalResult()?.let { onFinishedListener?.invoke(it) }
                }
            }
            PathTapFeedback.Expired -> {
                stopFrameLoop()
                eng.terminalResult()?.let { onFinishedListener?.invoke(it) }
            }
            PathTapFeedback.Ignored -> Unit
        }
        return true
    }
}
