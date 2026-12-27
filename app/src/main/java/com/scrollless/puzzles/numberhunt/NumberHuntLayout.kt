package com.scrollless.puzzles.numberhunt

import com.scrollless.puzzles.core.PuzzleDifficulty
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

data class NumberHuntConfig(
    val difficulty: PuzzleDifficulty,
    val targetCount: Int,
    val timeLimitMs: Long,
    val maxMistakes: Int,
    val rotationSpeedDegPerSec: Float
) {
    companion object {
        const val TOTAL_NUMBERS: Int = 70
        const val MIN_CENTER_SPACING_DP: Float = 32f
        const val MIN_RING_STEP_DP: Float = 32f
        const val MIN_TEXT_SP: Float = 14f
        const val TOUCH_RADIUS_DP: Float = 20f
        const val OUTER_LABEL_MARGIN_DP: Float = 16f
        const val RING_COUNT: Int = 5 // rings 1..5 plus center (ring 0)

        // Balanced counts summing to exactly 70.
        val RING_COUNTS: IntArray = intArrayOf(1, 5, 10, 14, 18, 22)

        fun forDifficulty(difficulty: PuzzleDifficulty): NumberHuntConfig = when (difficulty) {
            PuzzleDifficulty.LOW_HIGH -> NumberHuntConfig(difficulty, targetCount = 12, timeLimitMs = 42_000L, maxMistakes = 3, rotationSpeedDegPerSec = 8f)
            PuzzleDifficulty.HIGH -> NumberHuntConfig(difficulty, targetCount = 15, timeLimitMs = 45_000L, maxMistakes = 2, rotationSpeedDegPerSec = 10f)
        }
    }
}

data class NumberHuntNode(
    val value: Int,
    val ringIndex: Int,       // 0 = center, 5 = outermost
    val radiusDp: Float,
    val baseAngleRad: Double,
    val fontSizeSp: Float,
    val ringDirection: Int    // +1 clockwise (outer), -1 anticlockwise, 0 center
) {
    fun angleAt(elapsedMs: Long, rotationSpeedDegPerSec: Float, rotationEnabled: Boolean): Double {
        if (!rotationEnabled || ringDirection == 0 || elapsedMs <= 0L) return baseAngleRad
        val deltaDeg = ringDirection * (rotationSpeedDegPerSec.toDouble() * elapsedMs.toDouble() / 1000.0)
        return baseAngleRad + deltaDeg * (PI / 180.0)
    }

    fun xDpAt(centerXDp: Float, elapsedMs: Long, speedDegPerSec: Float, rotationEnabled: Boolean): Float {
        if (radiusDp <= 0f) return centerXDp
        return centerXDp + (radiusDp * cos(angleAt(elapsedMs, speedDegPerSec, rotationEnabled))).toFloat()
    }

    fun yDpAt(centerYDp: Float, elapsedMs: Long, speedDegPerSec: Float, rotationEnabled: Boolean): Float {
        if (radiusDp <= 0f) return centerYDp
        return centerYDp + (radiusDp * sin(angleAt(elapsedMs, speedDegPerSec, rotationEnabled))).toFloat()
    }
}

data class NumberHuntLayout(
    val widthDp: Float,
    val heightDp: Float,
    val circleRadiusDp: Float,
    val ringStepDp: Float,
    val ringRadiiDp: List<Float>,
    val nodes: List<NumberHuntNode>,
    val fontScale: Float
)

data class FeasibilityReport(
    val feasible: Boolean,
    val reason: String? = null,
    val minSpacingObservedDp: Float = 0f,
    val outerDiameterRequiredDp: Float = 0f
)

object NumberHuntLayoutBuilder {

    /**
     * Builds a deterministic seeded layout of exactly 70 unique numbers (1..70)
     * across the center + 5 concentric rings.
     *
     * Rotation directions per spec: outer ring (5) = clockwise (+1), ring 4 = anticlockwise (-1),
     * ring 3 = clockwise (+1), ring 2 = anticlockwise (-1), ring 1 = clockwise (+1), center = 0.
     * Font sizes grow gently outward (>= 14sp at default font scale, smaller toward center).
     */
    fun build(
        seed: Long,
        availableWidthDp: Float,
        availableHeightDp: Float,
        fontScale: Float = 1f
    ): NumberHuntLayout {
        val rng = Random(seed)
        val numbers = (1..NumberHuntConfig.TOTAL_NUMBERS).toMutableList()
        numbers.shuffle(rng)

        val maxRadiusDp = minOf(availableWidthDp, availableHeightDp) / 2f
        val ringStepDp = (maxRadiusDp - NumberHuntConfig.OUTER_LABEL_MARGIN_DP) / NumberHuntConfig.RING_COUNT

        val ringRadii = (0..NumberHuntConfig.RING_COUNT).map { it * ringStepDp }
        val nodes = ArrayList<NumberHuntNode>(NumberHuntConfig.TOTAL_NUMBERS)
        var cursor = 0

        for (ringIdx in 0..NumberHuntConfig.RING_COUNT) {
            val count = NumberHuntConfig.RING_COUNTS[ringIdx]
            val radius = ringRadii[ringIdx]
            val startAngle = if (ringIdx == 0) 0.0 else rng.nextDouble(0.0, 2.0 * PI)
            // Outer ring (5) clockwise (+1), alternating inward.
            val direction = when {
                ringIdx == 0 -> 0
                (NumberHuntConfig.RING_COUNT - ringIdx) % 2 == 0 -> 1
                else -> -1
            }
            // Smaller toward the center, always >= 14sp at default font scale.
            val fontSizeSp = NumberHuntConfig.MIN_TEXT_SP + ringIdx * 0.45f

            for (i in 0 until count) {
                val angle = if (ringIdx == 0) 0.0 else startAngle + (2.0 * PI * i / count)
                nodes.add(
                    NumberHuntNode(
                        value = numbers[cursor++],
                        ringIndex = ringIdx,
                        radiusDp = radius,
                        baseAngleRad = angle,
                        fontSizeSp = fontSizeSp,
                        ringDirection = direction
                    )
                )
            }
        }

        return NumberHuntLayout(
            widthDp = availableWidthDp,
            heightDp = availableHeightDp,
            circleRadiusDp = maxRadiusDp,
            ringStepDp = ringStepDp,
            ringRadiiDp = ringRadii,
            nodes = nodes,
            fontScale = fontScale
        )
    }
}

object NumberHuntFeasibility {

    /**
     * Verifies that all 70 numbers fit cleanly inside the circle with:
     * - Ring radius step >= 32dp
     * - Center-to-center spacing >= 32dp at start AND across sampled rotation times
     * - Font scale does not inflate labels into overlap (checks effective text box height/width)
     * - All labels stay completely inside the available circle bounds
     */
    fun check(
        layout: NumberHuntLayout,
        config: NumberHuntConfig,
        rotationEnabled: Boolean = true,
        sampleTimesMs: List<Long> = listOf(0L, 2_500L, 5_000L, 10_000L, 20_000L, 30_000L, config.timeLimitMs)
    ): FeasibilityReport {
        val minRequiredDiameter = (NumberHuntConfig.RING_COUNT * NumberHuntConfig.MIN_RING_STEP_DP +
            NumberHuntConfig.OUTER_LABEL_MARGIN_DP) * 2f

        if (layout.nodes.size != NumberHuntConfig.TOTAL_NUMBERS) {
            return FeasibilityReport(
                feasible = false,
                reason = "Expected 70 numbers, got ${layout.nodes.size}.",
                outerDiameterRequiredDp = minRequiredDiameter
            )
        }

        val uniqueCount = layout.nodes.map { it.value }.toSet().size
        if (uniqueCount != NumberHuntConfig.TOTAL_NUMBERS) {
            return FeasibilityReport(
                feasible = false,
                reason = "Duplicate or missing numbers detected ($uniqueCount unique).",
                outerDiameterRequiredDp = minRequiredDiameter
            )
        }

        if (layout.ringStepDp < NumberHuntConfig.MIN_RING_STEP_DP) {
            return FeasibilityReport(
                feasible = false,
                reason = "Available screen too small: ring step ${"%.1f".format(layout.ringStepDp)}dp < 32dp (need >= ${minRequiredDiameter.toInt()}dp diameter).",
                outerDiameterRequiredDp = minRequiredDiameter
            )
        }

        // Guard against extreme font scaling causing adjacent 2-digit labels to overlap.
        val maxLabelWidthDp = layout.nodes.maxOf { it.fontSizeSp * layout.fontScale * 1.35f }
        if (maxLabelWidthDp > layout.ringStepDp * 1.05f) {
            return FeasibilityReport(
                feasible = false,
                reason = "Font scale ${"%.2f".format(layout.fontScale)} makes labels too large for ring spacing (${"%.1f".format(layout.ringStepDp)}dp).",
                outerDiameterRequiredDp = minRequiredDiameter
            )
        }

        val cx = layout.widthDp / 2f
        val cy = layout.heightDp / 2f
        var minDist = Float.MAX_VALUE

        val times = if (rotationEnabled) sampleTimesMs else listOf(0L)
        for (t in times) {
            val xs = FloatArray(layout.nodes.size)
            val ys = FloatArray(layout.nodes.size)
            for (i in layout.nodes.indices) {
                val n = layout.nodes[i]
                val x = n.xDpAt(cx, t, config.rotationSpeedDegPerSec, rotationEnabled)
                val y = n.yDpAt(cy, t, config.rotationSpeedDegPerSec, rotationEnabled)
                xs[i] = x
                ys[i] = y

                val distFromCenter = hypot(x - cx, y - cy)
                if (distFromCenter + NumberHuntConfig.OUTER_LABEL_MARGIN_DP > layout.circleRadiusDp + 0.5f) {
                    return FeasibilityReport(
                        feasible = false,
                        reason = "Number ${n.value} exceeds circle bounds at t=${t}ms.",
                        outerDiameterRequiredDp = minRequiredDiameter
                    )
                }
            }

            for (i in layout.nodes.indices) {
                for (j in i + 1 until layout.nodes.size) {
                    val d = hypot(xs[i] - xs[j], ys[i] - ys[j])
                    if (d < minDist) minDist = d
                    if (d < NumberHuntConfig.MIN_CENTER_SPACING_DP - 0.05f) {
                        return FeasibilityReport(
                            feasible = false,
                            reason = "Spacing ${"%.1f".format(d)}dp < 32dp between ${layout.nodes[i].value} and ${layout.nodes[j].value} at t=${t}ms.",
                            minSpacingObservedDp = d,
                            outerDiameterRequiredDp = minRequiredDiameter
                        )
                    }
                }
            }
        }

        return FeasibilityReport(
            feasible = true,
            minSpacingObservedDp = minDist,
            outerDiameterRequiredDp = minRequiredDiameter
        )
    }
}
