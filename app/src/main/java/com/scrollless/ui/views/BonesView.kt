package com.scrollless.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.provider.Settings
import android.util.AttributeSet
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.core.graphics.PathParser
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin

enum class BonesMood {
    CALM,
    TIRED,
    RELIEVED
}

enum class BonesPose {
    STAND,
    WAVE,
    SIT,
    LIE,
    SLEEP
}

/**
 * Reusable native Canvas mascot (**Bones**) built from the exact ScrollLess v2 SVG geometry.
 *
 * Coordinate space: x = 0..240, y = -18..240 (height 258, scaled uniformly).
 * Colours (identical in every theme): bone `#F7F6FA`, outline/features `#171522`, accent `#B9A5FF`.
 * Allocates all Paths, Paints, and RectFs once (zero allocations in onDraw).
 */
class BonesView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private enum class Reaction {
        NONE,
        RATTLE,
        DROOP,
        HOP,
        NOD,
        WAKE_WAVE
    }

    private var mood: BonesMood = BonesMood.CALM
    private var pose: BonesPose = BonesPose.STAND
    private var effectiveMoodOverride: BonesMood? = null

    private var loopRunning: Boolean = false
    private var idleStartMs: Long = 0L
    private var lastBlinkStartMs: Long = 0L
    private var nextBlinkAtMs: Long = 0L
    private var lastWaveStartMs: Long = 0L
    private var nextWaveAtMs: Long = 0L
    private var initialWavesLeft: Int = 2

    private var activeReaction: Reaction = Reaction.NONE
    private var reactionStartMs: Long = 0L
    private var reactionOnComplete: (() -> Unit)? = null
    private var animationsEnabled: Boolean = true

    // Per-frame cached transforms.
    private var breathY: Float = 0f
    private var bodyOffsetY: Float = 0f
    private var headOffsetY: Float = 0f
    private var headTiltDeg: Float = 0f
    private var jawDrop: Float = 0f
    private var blinkFactor: Float = 0f
    private var waveAngleDeg: Float = 0f
    private var zPhase: Float = 0f
    private var wakeJoltY: Float = 0f

    // Exact colours (identical across all themes per v2 spec).
    private val bonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = BONE_COLOR
        style = Paint.Style.FILL
    }
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = OUTLINE_COLOR
        style = Paint.Style.STROKE
        strokeWidth = 5f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val limbOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = OUTLINE_COLOR
        style = Paint.Style.STROKE
        strokeWidth = 17f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val limbBonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = BONE_COLOR
        style = Paint.Style.STROKE
        strokeWidth = 8f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val ribPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = OUTLINE_COLOR
        style = Paint.Style.STROKE
        strokeWidth = 4f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val featureFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = OUTLINE_COLOR
        style = Paint.Style.FILL
    }
    private val accentFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ACCENT_COLOR
        style = Paint.Style.FILL
    }
    private val relievedEyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = OUTLINE_COLOR
        style = Paint.Style.STROKE
        strokeWidth = 8f
        strokeCap = Paint.Cap.ROUND
    }
    private val mouthPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = OUTLINE_COLOR
        style = Paint.Style.STROKE
        strokeWidth = 5f
        strokeCap = Paint.Cap.ROUND
    }
    private val zTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ACCENT_COLOR
        textSize = 18f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    // Pre-parsed exact SVG paths (allocated once).
    private val limbsStandPath: Path = parseSvg(
        "M98 172Q76 182 73 201 M142 172Q164 182 167 201 M108 205L104 226 M132 205L136 226"
    )
    private val limbsNoRightArmPath: Path = parseSvg(
        "M98 172Q76 182 73 201 M108 205L104 226 M132 205L136 226"
    )
    private val limbsSitPath: Path = parseSvg(
        "M98 172Q76 182 73 201 M142 172Q164 182 167 201 M106 205L80 218 M134 205L160 218"
    )
    private val bodyPath: Path = parseSvg(
        "M96 160Q120 150 144 160L138 202Q120 212 102 202Z"
    )
    private val ribsPath: Path = parseSvg(
        "M108 172H132 M110 185H130 M120 164V198"
    )
    private val jawPath: Path = parseSvg(
        "M70 130L73 154Q76 166 90 166H150Q164 166 167 154L170 130Z"
    )
    private val skullPath: Path = parseSvg(
        "M120 22C66 22 42 58 44 98C45 120 56 132 70 138Q120 146 170 138C184 132 195 120 196 98C198 58 174 22 120 22Z"
    )
    private val crackPath: Path = parseSvg("M137 25L129 40L140 49L134 60")
    private val nosePath: Path = parseSvg("M120 119L113 130Q120 134 127 130Z")
    private val mouthCalmPath: Path = parseSvg("M103 149Q120 156 137 149")
    private val mouthTiredPath: Path = parseSvg("M106 152H134")
    private val mouthRelievedPath: Path = parseSvg("M100 146Q120 164 140 146")

    private val workPath = Path()
    private val workRect = RectF()
    private val raisedArmPath = Path()

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!loopRunning) return
            stepAnimation(SystemClock.elapsedRealtime())
            invalidate()
            if (shouldKeepAnimating()) {
                Choreographer.getInstance().postFrameCallback(this)
            } else {
                loopRunning = false
            }
        }
    }

    init {
        isClickable = true
        animationsEnabled = checkAnimationsEnabled(context)
        updateContentDescription()
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            if (pose == BonesPose.SLEEP) {
                wakeAndWave()
            } else {
                rattle()
            }
        }
    }

    fun setMood(newMood: BonesMood) {
        mood = newMood
        effectiveMoodOverride = null
        updateContentDescription()
        if (!checkAnimationsEnabled(context)) {
            applyStaticPose()
            invalidate()
        } else {
            ensureAnimating()
        }
    }

    fun setPose(newPose: BonesPose) {
        if (pose == newPose) return
        pose = newPose
        if (newPose == BonesPose.WAVE) {
            initialWavesLeft = 2
            nextWaveAtMs = SystemClock.elapsedRealtime() + 250L
        }
        if (newPose == BonesPose.SLEEP) {
            mood = BonesMood.RELIEVED
        }
        updateContentDescription()
        ensureAnimating()
        invalidate()
    }

    fun currentPose(): BonesPose = pose
    fun currentMood(): BonesMood = mood

    fun rattle() {
        animationsEnabled = checkAnimationsEnabled(context)
        if (!animationsEnabled) {
            applyStaticPose()
            invalidate()
            return
        }
        startReaction(Reaction.RATTLE, null)
    }

    fun droop() {
        mood = BonesMood.TIRED
        updateContentDescription()
        animationsEnabled = checkAnimationsEnabled(context)
        if (!animationsEnabled) {
            effectiveMoodOverride = null
            applyStaticPose()
            invalidate()
            return
        }
        effectiveMoodOverride = BonesMood.CALM
        startReaction(Reaction.DROOP, null)
    }

    fun hop(onComplete: (() -> Unit)? = null) {
        animationsEnabled = checkAnimationsEnabled(context)
        if (!animationsEnabled) {
            applyStaticPose()
            invalidate()
            onComplete?.invoke()
            return
        }
        startReaction(Reaction.HOP, onComplete)
    }

    fun nod() {
        animationsEnabled = checkAnimationsEnabled(context)
        if (!animationsEnabled) {
            applyStaticPose()
            invalidate()
            return
        }
        startReaction(Reaction.NOD, null)
    }

    private fun wakeAndWave() {
        pose = BonesPose.WAVE
        mood = BonesMood.CALM
        effectiveMoodOverride = null
        updateContentDescription()
        animationsEnabled = checkAnimationsEnabled(context)
        if (!animationsEnabled) {
            applyStaticPose()
            invalidate()
            return
        }
        startReaction(Reaction.WAKE_WAVE, null)
    }

    private fun startReaction(reaction: Reaction, onComplete: (() -> Unit)?) {
        val prevCb = reactionOnComplete
        reactionOnComplete = null
        if (activeReaction == Reaction.HOP && reaction != Reaction.HOP) {
            prevCb?.invoke()
        }
        activeReaction = reaction
        reactionStartMs = SystemClock.elapsedRealtime()
        reactionOnComplete = onComplete
        breathY = 0f
        bodyOffsetY = 0f
        headOffsetY = 0f
        jawDrop = 0f
        blinkFactor = 0f
        wakeJoltY = 0f
        waveAngleDeg = 0f
        nextBlinkAtMs = reactionStartMs + BLINK_INTERVAL_MS
        ensureAnimating()
    }

    private fun applyStaticPose() {
        breathY = 0f
        bodyOffsetY = 0f
        headOffsetY = 0f
        jawDrop = 0f
        blinkFactor = 0f
        wakeJoltY = 0f
        waveAngleDeg = 0f
        headTiltDeg = when (mood) {
            BonesMood.CALM -> 0f
            BonesMood.TIRED -> 8f
            BonesMood.RELIEVED -> -5f
        }
    }

    private fun stepAnimation(now: Long) {
        if (idleStartMs == 0L) {
            idleStartMs = now
            nextBlinkAtMs = now + BLINK_INTERVAL_MS
            nextWaveAtMs = now + 250L
        }

        val activeMood = effectiveMoodOverride ?: mood
        val breathPeriod = if (pose == BonesPose.LIE || pose == BonesPose.SLEEP) 4_800L else BREATH_DURATION_MS
        val bPhase = ((now - idleStartMs) % breathPeriod).toFloat() / breathPeriod.toFloat()
        // Move 3 units down and back over 3.6s.
        breathY = ((1.0 - kotlin.math.cos(bPhase * 2.0 * PI)) * 1.5).toFloat()

        zPhase = ((now - idleStartMs) % 2_400L).toFloat() / 2_400f
        bodyOffsetY = 0f
        headOffsetY = 0f
        jawDrop = 0f
        wakeJoltY = 0f
        blinkFactor = 0f
        headTiltDeg = when (activeMood) {
            BonesMood.CALM -> 0f
            BonesMood.TIRED -> 8f
            BonesMood.RELIEVED -> -5f
        }

        // Idle waving when pose == WAVE.
        if (pose == BonesPose.WAVE && activeReaction == Reaction.NONE) {
            if (now >= nextWaveAtMs) {
                lastWaveStartMs = now
                nextWaveAtMs = if (initialWavesLeft > 0) {
                    initialWavesLeft -= 1
                    now + 950L
                } else {
                    now + 4_800L
                }
            }
            val sinceWave = now - lastWaveStartMs
            waveAngleDeg = if (lastWaveStartMs > 0L && sinceWave in 0L..820L) {
                val p = sinceWave / 820f
                (sin(p * 2.0 * PI) * 20.0).toFloat()
            } else {
                0f
            }
        } else if (activeReaction != Reaction.WAKE_WAVE) {
            waveAngleDeg = 0f
        }

        when (activeReaction) {
            Reaction.NONE -> {
                if (activeMood != BonesMood.RELIEVED && pose != BonesPose.SLEEP) {
                    if (now >= nextBlinkAtMs) {
                        lastBlinkStartMs = now
                        nextBlinkAtMs = now + BLINK_INTERVAL_MS
                    }
                    val sinceBlink = now - lastBlinkStartMs
                    if (lastBlinkStartMs > 0L && sinceBlink in 0L..BLINK_DURATION_MS) {
                        blinkFactor = sin((sinceBlink.toFloat() / BLINK_DURATION_MS) * PI).toFloat()
                    }
                }
            }

            Reaction.RATTLE -> {
                val elapsed = (now - reactionStartMs).coerceAtLeast(0L)
                if (elapsed >= RATTLE_TOTAL_MS) {
                    finishReaction()
                } else {
                    // 4 jaw drops of 6 units, 140ms each; head tilt -10° for 800ms.
                    jawDrop = if (elapsed < 560L) {
                        val sub = (elapsed % 140L).toFloat() / 140f
                        (abs(sin(sub * PI)) * 6.0).toFloat()
                    } else {
                        0f
                    }
                    headTiltDeg = -10f * sin((elapsed.toFloat() / RATTLE_TOTAL_MS) * PI).toFloat()
                }
            }

            Reaction.DROOP -> {
                val elapsed = (now - reactionStartMs).coerceAtLeast(0L)
                when {
                    elapsed < 300L -> {
                        effectiveMoodOverride = BonesMood.CALM
                        headTiltDeg = 0f
                    }
                    elapsed < 450L -> {
                        effectiveMoodOverride = BonesMood.CALM
                        blinkFactor = sin(((elapsed - 300L) / 150f) * PI).toFloat()
                    }
                    elapsed < 900L -> {
                        effectiveMoodOverride = BonesMood.CALM
                        headTiltDeg = 0f
                    }
                    elapsed < 1_250L -> {
                        effectiveMoodOverride = BonesMood.TIRED
                        val u = (elapsed - 900L) / 350f
                        headTiltDeg = 8f * u
                    }
                    else -> {
                        effectiveMoodOverride = null
                        finishReaction()
                    }
                }
            }

            Reaction.HOP -> {
                val elapsed = (now - reactionStartMs).coerceAtLeast(0L)
                if (elapsed >= HOP_TOTAL_MS) {
                    finishReaction()
                } else {
                    val p = elapsed.toFloat() / HOP_TOTAL_MS.toFloat()
                    bodyOffsetY = when {
                        p < 0.45f -> (-16.0 * sin((p / 0.45f) * PI)).toFloat()
                        p < 0.72f -> (-4.0 * sin(((p - 0.45f) / 0.27f) * PI)).toFloat()
                        else -> 0f
                    }
                }
            }

            Reaction.NOD -> {
                val elapsed = (now - reactionStartMs).coerceAtLeast(0L)
                if (elapsed >= NOD_TOTAL_MS) {
                    finishReaction()
                } else {
                    headOffsetY = (sin((elapsed.toFloat() / NOD_TOTAL_MS) * PI) * 9.0).toFloat()
                }
            }

            Reaction.WAKE_WAVE -> {
                val elapsed = (now - reactionStartMs).coerceAtLeast(0L)
                if (elapsed >= 900L) {
                    initialWavesLeft = 1
                    nextWaveAtMs = now + 2_000L
                    finishReaction()
                } else {
                    val p = elapsed / 900f
                    wakeJoltY = if (elapsed < 220L) (-10.0 * sin((elapsed / 220f) * PI)).toFloat() else 0f
                    waveAngleDeg = (sin(p * 3.0 * PI) * 24.0).toFloat()
                }
            }
        }
    }

    private fun finishReaction() {
        val cb = reactionOnComplete
        reactionOnComplete = null
        activeReaction = Reaction.NONE
        effectiveMoodOverride = null
        bodyOffsetY = 0f
        headOffsetY = 0f
        jawDrop = 0f
        wakeJoltY = 0f
        nextBlinkAtMs = SystemClock.elapsedRealtime() + BLINK_INTERVAL_MS
        cb?.invoke()
    }

    private fun shouldKeepAnimating(): Boolean {
        return isAttachedToWindow &&
            windowVisibility == VISIBLE &&
            visibility == VISIBLE &&
            animationsEnabled
    }

    private fun ensureAnimating() {
        if (!shouldKeepAnimating()) {
            stopLoop()
            applyStaticPose()
            return
        }
        if (!loopRunning) {
            loopRunning = true
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
    }

    private fun stopLoop() {
        loopRunning = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animationsEnabled = checkAnimationsEnabled(context)
        ensureAnimating()
    }

    override fun onDetachedFromWindow() {
        stopLoop()
        val cb = reactionOnComplete
        reactionOnComplete = null
        if (activeReaction == Reaction.HOP) cb?.invoke()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) {
            animationsEnabled = checkAnimationsEnabled(context)
            ensureAnimating()
        } else {
            stopLoop()
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (isShown) ensureAnimating() else stopLoop()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val defW = (96f * resources.displayMetrics.density).toInt()
        val defH = (defW * (VIEWBOX_H / VIEWBOX_W)).toInt()
        val w = resolveSize(defW, widthMeasureSpec)
        val h = resolveSize(defH, heightMeasureSpec)
        val scale = min(w / VIEWBOX_W, h / VIEWBOX_H)
        setMeasuredDimension(
            (VIEWBOX_W * scale).toInt().coerceAtLeast(1),
            (VIEWBOX_H * scale).toInt().coerceAtLeast(1)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scale = min(width / VIEWBOX_W, height / VIEWBOX_H)
        val dx = (width - VIEWBOX_W * scale) / 2f
        val dy = (height - VIEWBOX_H * scale) / 2f

        canvas.save()
        canvas.translate(dx, dy + 18f * scale) // room for y = -18..240
        canvas.scale(scale, scale)

        // Whole-character pose transform (LIE / SLEEP tilt on his side relaxed).
        if (pose == BonesPose.LIE || pose == BonesPose.SLEEP) {
            canvas.rotate(-72f, 120f, 152f)
            canvas.translate(-26f, 22f)
        }

        canvas.translate(0f, bodyOffsetY + wakeJoltY)

        // 1. Limbs (17-wide outline stroke, then 8-wide bone stroke). Stay still during breathing.
        val limbPath = when (pose) {
            BonesPose.WAVE -> limbsNoRightArmPath
            BonesPose.SIT -> limbsSitPath
            else -> limbsStandPath
        }
        canvas.drawPath(limbPath, limbOutlinePaint)
        canvas.drawPath(limbPath, limbBonePaint)

        // Raised waving right arm for WAVE pose.
        if (pose == BonesPose.WAVE) {
            canvas.save()
            canvas.rotate(waveAngleDeg, 142f, 172f)
            raisedArmPath.reset()
            raisedArmPath.moveTo(142f, 172f)
            raisedArmPath.quadTo(176f, 156f, 186f, 122f)
            canvas.drawPath(raisedArmPath, limbOutlinePaint)
            canvas.drawPath(raisedArmPath, limbBonePaint)
            canvas.restore()
        }

        // Body & head breathe together by 3 units down and back.
        canvas.save()
        canvas.translate(0f, breathY)

        // 2. Body.
        canvas.drawPath(bodyPath, bonePaint)
        canvas.drawPath(bodyPath, outlinePaint)

        // 3. Ribs (width 4).
        canvas.drawPath(ribsPath, ribPaint)

        // Head parts rotate together around (120, 140).
        canvas.save()
        canvas.translate(0f, headOffsetY)
        canvas.rotate(headTiltDeg, 120f, 140f)

        // 4. Jaw (drops during rattle) + mouth on it.
        canvas.save()
        canvas.translate(0f, jawDrop)
        canvas.drawPath(jawPath, bonePaint)
        canvas.drawPath(jawPath, outlinePaint)
        val activeMood = effectiveMoodOverride ?: mood
        val mouthPath = when (activeMood) {
            BonesMood.CALM -> mouthCalmPath
            BonesMood.TIRED -> mouthTiredPath
            BonesMood.RELIEVED -> mouthRelievedPath
        }
        canvas.drawPath(mouthPath, mouthPaint)
        canvas.restore()

        // 5. Skull.
        canvas.drawPath(skullPath, bonePaint)
        canvas.drawPath(skullPath, outlinePaint)

        // 6. Crack.
        canvas.drawPath(crackPath, outlinePaint)

        // 7. Nose (filled).
        canvas.drawPath(nosePath, featureFillPaint)

        // 8. Eyes.
        drawEyes(canvas, if (pose == BonesPose.SLEEP) BonesMood.RELIEVED else activeMood)

        canvas.restore() // head
        canvas.restore() // breath

        // Drifting "z"s while sleeping (unrotated upright near skull).
        if (pose == BonesPose.SLEEP) {
            canvas.restore() // restore before LIE rotation so z floats upward!
            canvas.save()
            canvas.translate(dx, dy + 18f * scale)
            canvas.scale(scale, scale)
            for (i in 0..2) {
                val p = (zPhase + i * 0.33f) % 1f
                zTextPaint.alpha = ((1f - p) * 230).toInt().coerceIn(0, 230)
                zTextPaint.textSize = 15f + p * 8f
                canvas.drawText("z", 156f + p * 18f, 92f - p * 44f, zTextPaint)
            }
        }

        canvas.restore()
    }

    private fun drawEyes(canvas: Canvas, activeMood: BonesMood) {
        val eyeXs = floatArrayOf(86f, 154f)
        when (activeMood) {
            BonesMood.RELIEVED -> {
                // Closed arcs (width 8) from y 108 curving up to control y 84, spanning 19 each side.
                for (ex in eyeXs) {
                    workPath.reset()
                    workPath.moveTo(ex - 19f, 108f)
                    workPath.quadTo(ex, 84f, ex + 19f, 108f)
                    canvas.drawPath(workPath, relievedEyePaint)
                }
                // Accent cheeks radii 12x6 at y 124 (skipped during SLEEP for calm rest).
                if (pose != BonesPose.SLEEP) {
                    for (ex in eyeXs) {
                        workRect.set(ex - 12f, 124f - 6f, ex + 12f, 124f + 6f)
                        canvas.drawOval(workRect, accentFillPaint)
                    }
                }
            }

            BonesMood.TIRED -> {
                val openScale = (1f - blinkFactor * 0.92f).coerceIn(0.08f, 1f)
                for (ex in eyeXs) {
                    canvas.save()
                    canvas.scale(1f, openScale, ex, 108f)
                    // Lower half-eyes, flat top at y 102, spanning 21 each side.
                    workRect.set(ex - 21f, 80f, ex + 21f, 124f)
                    workPath.reset()
                    workPath.arcTo(workRect, 0f, 180f, true)
                    workPath.close()
                    canvas.drawPath(workPath, featureFillPaint)
                    canvas.drawLine(ex - 21f, 102f, ex + 21f, 102f, outlinePaint)
                    if (openScale > 0.35f) {
                        canvas.drawCircle(ex, 112f, 4f, accentFillPaint)
                    }
                    canvas.restore()
                }
            }

            BonesMood.CALM -> {
                val openScale = (1f - blinkFactor * 0.92f).coerceIn(0.08f, 1f)
                for (ex in eyeXs) {
                    canvas.save()
                    canvas.scale(1f, openScale, ex, 100f)
                    workRect.set(ex - 21f, 100f - 24f, ex + 21f, 100f + 24f)
                    canvas.drawOval(workRect, featureFillPaint)
                    if (openScale > 0.35f) {
                        canvas.drawCircle(ex + 6f, 100f - 8f, 7f, accentFillPaint)
                    }
                    canvas.restore()
                }
            }
        }
    }

    private fun updateContentDescription() {
        val moodWord = when (if (pose == BonesPose.SLEEP) BonesMood.RELIEVED else mood) {
            BonesMood.CALM -> "calm"
            BonesMood.TIRED -> "tired"
            BonesMood.RELIEVED -> "relieved"
        }
        contentDescription = "Bones, the ScrollLess mascot, looking $moodWord"
    }

    companion object {
        private const val VIEWBOX_W = 240f
        private const val VIEWBOX_H = 258f // y = -18..240
        private const val BONE_COLOR = 0xFFF7F6FA.toInt()
        private const val OUTLINE_COLOR = 0xFF171522.toInt()
        private const val ACCENT_COLOR = 0xFFB9A5FF.toInt()

        private const val BREATH_DURATION_MS = 3_600L
        private const val BLINK_INTERVAL_MS = 3_800L
        private const val BLINK_DURATION_MS = 150L
        private const val RATTLE_TOTAL_MS = 800L
        private const val HOP_TOTAL_MS = 700L
        private const val NOD_TOTAL_MS = 400L

        private fun parseSvg(data: String): Path = PathParser.createPathFromPathData(data)

        fun checkAnimationsEnabled(context: Context): Boolean {
            return try {
                Settings.Global.getFloat(
                    context.contentResolver,
                    Settings.Global.ANIMATOR_DURATION_SCALE,
                    1f
                ) > 0f
            } catch (_: Exception) {
                true
            }
        }
    }
}
