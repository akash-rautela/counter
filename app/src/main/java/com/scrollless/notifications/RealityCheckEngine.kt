package com.scrollless.notifications

import java.time.LocalDate
import kotlin.random.Random

enum class RealityCheckCategory(val severity: Int) {
    GENTLE(1),
    REFLECTIVE(2),
    DEEP(3)
}

enum class MilestoneKind {
    REELS,
    ACTIVE_MINUTES
}

data class PendingMilestone(
    val kind: MilestoneKind,
    val value: Int,
    val category: RealityCheckCategory
)

data class RealityCheckState(
    val date: String = "",
    val deliveriesToday: Int = 0,
    val lastDeliveryWallClockMs: Long = 0L,
    val lastDeliveryElapsedMs: Long = 0L,
    val highestUsedReelMilestone: Int = 0,
    val highestUsedTimeMilestone: Int = 0,
    val pendingReelMilestone: Int? = null,
    val pendingTimeMilestone: Int? = null,
    val lastMessageIndexByCategory: Map<String, Int> = emptyMap(),
    val lastTitleIndexByCategory: Map<String, Int> = emptyMap()
)

sealed interface RealityCheckDecision {
    data object None : RealityCheckDecision
    data class Deferred(val delayMs: Long) : RealityCheckDecision
    data class Deliver(
        val milestone: PendingMilestone,
        val titleIndex: Int,
        val messageIndex: Int,
        val category: RealityCheckCategory,
        val showCounterLine: Boolean,
        val showNotification: Boolean
    ) : RealityCheckDecision
}

/**
 * Pure Kotlin Reality Checks milestone & anti-annoyance engine (Sections 3, 4, 5, 7).
 *
 * - Reel milestones: 25, 50 (Gentle); 75, 100, 125, 150 (Reflective); 175+ every 25 (Deep).
 * - Active-time milestones: 15m (Gentle); 30, 45m (Reflective); 60m+ every 15m (Deep).
 * - No daily delivery cap (updated per user request).
 * - Min 25 minutes between deliveries, including across midnight.
 * - Moving the clock or time zone backwards never restores used deliveries and restarts cooldown.
 * - Within one boot uses elapsedRealtime; after reboot falls back to wall clock.
 * - Pending milestones survive PAUSED; discarded milestones on exit/screen-off count as used.
 * - If neither counter line nor notification can be shown, no delivery is counted.
 */
class RealityCheckEngine(
    private val random: Random = Random.Default
) {

    fun evaluate(
        currentState: RealityCheckState,
        enabled: Boolean,
        todayIso: String,
        todayReelsCount: Int,
        todayActiveDurationMs: Long,
        nowElapsedMs: Long,
        nowWallClockMs: Long,
        isReelsActive: Boolean,
        isTrackingEnabled: Boolean,
        canShowCounterLine: Boolean,
        canShowNotification: Boolean
    ): Pair<RealityCheckState, RealityCheckDecision> {
        var state = advanceDateIfForward(currentState, todayIso)

        // Check backward wall-clock jump within the same boot or after reboot.
        val clockMovedBack = state.lastDeliveryWallClockMs > 0L &&
            nowWallClockMs < state.lastDeliveryWallClockMs
        if (clockMovedBack) {
            state = state.copy(
                lastDeliveryWallClockMs = nowWallClockMs,
                lastDeliveryElapsedMs = nowElapsedMs
            )
        }

        if (!enabled || !isTrackingEnabled) {
            return state to RealityCheckDecision.None
        }

        // If neither delivery channel is available, do not count a delivery.
        if (!canShowCounterLine && !canShowNotification) {
            return state to RealityCheckDecision.None
        }

        // Only evaluate and deliver while in REELS_ACTIVE (keep pending during PAUSED).
        if (!isReelsActive) {
            return state to RealityCheckDecision.None
        }

        val activeMinutes = (todayActiveDurationMs / 60_000L).toInt().coerceAtLeast(0)
        val crossedReel = highestCrossedReelMilestone(todayReelsCount)
        val crossedTime = highestCrossedTimeMilestone(activeMinutes)

        val newReel = crossedReel?.takeIf { it > state.highestUsedReelMilestone }
        val newTime = crossedTime?.takeIf { it > state.highestUsedTimeMilestone }

        val pendingReel = listOfNotNull(state.pendingReelMilestone, newReel)
            .filter { it > state.highestUsedReelMilestone }
            .maxOrNull()
        val pendingTime = listOfNotNull(state.pendingTimeMilestone, newTime)
            .filter { it > state.highestUsedTimeMilestone }
            .maxOrNull()

        if (pendingReel == null && pendingTime == null) {
            return state.copy(
                pendingReelMilestone = null,
                pendingTimeMilestone = null
            ) to RealityCheckDecision.None
        }

        state = state.copy(
            pendingReelMilestone = pendingReel,
            pendingTimeMilestone = pendingTime
        )

        val remainingCooldownMs = computeRemainingCooldownMs(
            state = state,
            nowElapsedMs = nowElapsedMs,
            nowWallClockMs = nowWallClockMs,
            clockMovedBack = clockMovedBack
        )

        if (remainingCooldownMs > 0L) {
            return state to RealityCheckDecision.Deferred(remainingCooldownMs)
        }

        // Choose ONLY the most serious pending milestone; Reel wins ties.
        val chosen = pickMostSerious(pendingReel, pendingTime)
            ?: return state to RealityCheckDecision.None

        val catKey = chosen.category.name
        val prevMsgIdx = state.lastMessageIndexByCategory[catKey]
        val nextMsgIdx = pickRandomAvoidingLast(MESSAGES_PER_CATEGORY, prevMsgIdx)

        val prevTitleIdx = state.lastTitleIndexByCategory[catKey]
        val nextTitleIdx = pickRandomAvoidingLast(TITLES_PER_CATEGORY, prevTitleIdx)

        val updatedLastMsgMap = state.lastMessageIndexByCategory.toMutableMap().apply {
            put(catKey, nextMsgIdx)
        }
        val updatedLastTitleMap = state.lastTitleIndexByCategory.toMutableMap().apply {
            put(catKey, nextTitleIdx)
        }

        // Mark EVERY milestone already crossed as used so none is sent later.
        val newHighestReel = maxOf(
            state.highestUsedReelMilestone,
            crossedReel ?: 0,
            pendingReel ?: 0
        )
        val newHighestTime = maxOf(
            state.highestUsedTimeMilestone,
            crossedTime ?: 0,
            pendingTime ?: 0
        )

        val updatedState = state.copy(
            deliveriesToday = state.deliveriesToday + 1,
            lastDeliveryWallClockMs = nowWallClockMs,
            lastDeliveryElapsedMs = nowElapsedMs,
            highestUsedReelMilestone = newHighestReel,
            highestUsedTimeMilestone = newHighestTime,
            pendingReelMilestone = null,
            pendingTimeMilestone = null,
            lastMessageIndexByCategory = updatedLastMsgMap,
            lastTitleIndexByCategory = updatedLastTitleMap
        )

        return updatedState to RealityCheckDecision.Deliver(
            milestone = chosen,
            titleIndex = nextTitleIdx,
            messageIndex = nextMsgIdx,
            category = chosen.category,
            showCounterLine = canShowCounterLine,
            showNotification = canShowNotification
        )
    }

    private fun pickRandomAvoidingLast(poolSize: Int, lastIndex: Int?): Int {
        if (poolSize <= 1) return 0
        val candidates = if (lastIndex != null && lastIndex in 0 until poolSize) {
            (0 until poolSize).filter { it != lastIndex }
        } else {
            (0 until poolSize).toList()
        }
        return candidates[random.nextInt(candidates.size)]
    }

    /**
     * Call on leaving Reels, leaving Instagram, or screen off.
     * Discards pending milestones AND marks them as used so they are not re-triggered later.
     */
    fun discardPendingAsUsed(currentState: RealityCheckState, todayIso: String): RealityCheckState {
        val normalized = advanceDateIfForward(currentState, todayIso)
        val usedReel = maxOf(normalized.highestUsedReelMilestone, normalized.pendingReelMilestone ?: 0)
        val usedTime = maxOf(normalized.highestUsedTimeMilestone, normalized.pendingTimeMilestone ?: 0)
        return normalized.copy(
            highestUsedReelMilestone = usedReel,
            highestUsedTimeMilestone = usedTime,
            pendingReelMilestone = null,
            pendingTimeMilestone = null
        )
    }

    /**
     * Resets daily count, used milestones, and pending milestones ONLY when the calendar date
     * moves strictly forward. Keeps lastDelivery timestamps so the 45-min cooldown spans midnight.
     * Moving the clock/timezone backwards NEVER restores used deliveries or milestones.
     */
    fun advanceDateIfForward(state: RealityCheckState, todayIso: String): RealityCheckState {
        if (state.date.isBlank()) {
            return state.copy(date = todayIso)
        }
        if (state.date == todayIso) {
            return state
        }
        val storedDate = try {
            LocalDate.parse(state.date)
        } catch (_: Exception) {
            return state.copy(date = todayIso)
        }
        val currentDate = try {
            LocalDate.parse(todayIso)
        } catch (_: Exception) {
            return state
        }

        if (currentDate.isBefore(storedDate)) {
            // Clock or timezone moved backward: never restore used deliveries/milestones.
            return state
        }

        return state.copy(
            date = todayIso,
            deliveriesToday = 0,
            highestUsedReelMilestone = 0,
            highestUsedTimeMilestone = 0,
            pendingReelMilestone = null,
            pendingTimeMilestone = null
            // Preserve lastDeliveryWallClockMs, lastDeliveryElapsedMs (cooldown across midnight!)
            // and lastMessageIndexByCategory / lastTitleIndexByCategory (no repeat across days).
        )
    }

    private fun computeRemainingCooldownMs(
        state: RealityCheckState,
        nowElapsedMs: Long,
        nowWallClockMs: Long,
        clockMovedBack: Boolean
    ): Long {
        if (state.lastDeliveryWallClockMs <= 0L) return 0L
        if (clockMovedBack) return COOLDOWN_MS

        val elapsedSinceLast = if (
            state.lastDeliveryElapsedMs > 0L &&
            nowElapsedMs >= state.lastDeliveryElapsedMs
        ) {
            nowElapsedMs - state.lastDeliveryElapsedMs
        } else {
            // Crossed reboot boundary: use wall-clock elapsed time.
            (nowWallClockMs - state.lastDeliveryWallClockMs).coerceAtLeast(0L)
        }
        return (COOLDOWN_MS - elapsedSinceLast).coerceAtLeast(0L)
    }

    private fun pickMostSerious(pendingReel: Int?, pendingTime: Int?): PendingMilestone? {
        val reelItem = pendingReel?.let {
            PendingMilestone(MilestoneKind.REELS, it, categoryForReels(it))
        }
        val timeItem = pendingTime?.let {
            PendingMilestone(MilestoneKind.ACTIVE_MINUTES, it, categoryForActiveMinutes(it))
        }
        return when {
            reelItem == null -> timeItem
            timeItem == null -> reelItem
            reelItem.category.severity >= timeItem.category.severity -> reelItem // Reel wins ties.
            else -> timeItem
        }
    }

    companion object {
        const val COOLDOWN_MS = 25L * 60_000L
        const val COUNTER_LINE_DURATION_MS = 4_000L
        const val TITLES_PER_CATEGORY = 4
        const val MESSAGES_PER_CATEGORY = 6

        fun highestCrossedReelMilestone(reelsCount: Int): Int? {
            if (reelsCount < 25) return null
            return (reelsCount / 25) * 25
        }

        fun highestCrossedTimeMilestone(activeMinutes: Int): Int? {
            if (activeMinutes < 15) return null
            return (activeMinutes / 15) * 15
        }

        fun categoryForReels(reelsMilestone: Int): RealityCheckCategory = when {
            reelsMilestone <= 50 -> RealityCheckCategory.GENTLE
            reelsMilestone <= 150 -> RealityCheckCategory.REFLECTIVE
            else -> RealityCheckCategory.DEEP
        }

        fun categoryForActiveMinutes(minutesMilestone: Int): RealityCheckCategory = when {
            minutesMilestone <= 15 -> RealityCheckCategory.GENTLE
            minutesMilestone <= 45 -> RealityCheckCategory.REFLECTIVE
            else -> RealityCheckCategory.DEEP
        }

        /**
         * Section 5: Dashboard-only Positive Reinforcement check.
         * Returns true when yesterday had strictly fewer Reels than the day before yesterday,
         * and BOTH complete days had tracked use.
         */
        fun shouldShowPositiveReinforcement(
            yesterdayReels: Int?,
            yesterdaySessionMs: Long,
            dayBeforeReels: Int?,
            dayBeforeSessionMs: Long
        ): Boolean {
            if (yesterdayReels == null || dayBeforeReels == null) return false
            val yesterdayHadUse = yesterdayReels > 0 || yesterdaySessionMs > 0L
            val dayBeforeHadUse = dayBeforeReels > 0 || dayBeforeSessionMs > 0L
            if (!yesterdayHadUse || !dayBeforeHadUse) return false
            return yesterdayReels < dayBeforeReels
        }
    }
}
