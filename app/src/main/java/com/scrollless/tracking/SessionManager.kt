package com.scrollless.tracking

import com.scrollless.analytics.AnalyticsManager
import com.scrollless.database.StatsDao
import com.scrollless.detection.DetectionSignatures
import com.scrollless.preferences.AppPreferences
import com.scrollless.preferences.RecoveryState
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant

/**
 * Coordinates Room persistence, DataStore recovery checkpoints, midnight splitting,
 * 60-second session continuation, 90-day retention cleanup, and the pure-Kotlin
 * [ReelCounter] + [TimeTracker].
 *
 * All writes are strictly event-driven (no polling / no periodic heartbeat).
 */
class SessionManager(
    private val statsDao: StatsDao,
    private val appPreferences: AppPreferences,
    private val recoveryState: RecoveryState,
    private val clock: Clock = SystemClockProvider(),
    private val onActiveTimeFlushed: ((activeDeltaMs: Long) -> Unit)? = null
) {
    private val mutex = Mutex()
    private val timeTracker = TimeTracker()
    private val reelCounter = ReelCounter()

    private var sessionOpen: Boolean = false
    private var inReelsActive: Boolean = false
    private var inPaused: Boolean = false
    private var lastExitElapsedMs: Long = -DetectionSignatures.SESSION_CONTINUE_WINDOW_MS - 1L
    private var lastKnownDateIso: String = ""

    @Volatile
    var cachedTodayCount: Int = 0
        private set

    @Volatile
    var cachedTodayActiveMs: Long = 0L
        private set

    fun setInactivityThresholdSec(seconds: Int) {
        timeTracker.setInactivityThresholdSec(seconds)
    }

    suspend fun getTodaySnapshot(): Pair<Int, Long> = mutex.withLock {
        val todayIso = clock.localDate().toString()
        val row = statsDao.getByDate(todayIso)
        val count = row?.reelsCount ?: 0
        val activeMs = row?.activeDurationMs ?: 0L
        cachedTodayCount = count
        cachedTodayActiveMs = activeMs
        lastKnownDateIso = todayIso
        count to activeMs
    }

    /**
     * Called once on service startup. Closes any open session left behind by a
     * process kill or reboot at its last saved checkpoint — never estimating the gap.
     */
    suspend fun recoverAfterRestart() = mutex.withLock {
        val nowWall = clock.wallClockMs()
        val nowElapsed = clock.elapsedRealtimeMs()
        val today = clock.localDate()
        val todayIso = today.toString()

        appPreferences.ensureInstallDateInitialized(todayIso)

        val checkpoint = recoveryState.readCheckpoint()
        if (checkpoint.sessionActive) {
            recoveryState.markSessionClosed(
                wallClockMs = checkpoint.lastCheckpointWallClock,
                elapsedMs = checkpoint.lastCheckpointElapsed
            )
        }

        runRetentionCleanupIfNeeded(todayIso, nowWall)
        val todayRow = statsDao.getByDate(todayIso)
        cachedTodayCount = todayRow?.reelsCount ?: 0
        cachedTodayActiveMs = todayRow?.activeDurationMs ?: 0L
        lastKnownDateIso = todayIso
        sessionOpen = false
        inReelsActive = false
        inPaused = false
        reelCounter.resetSession()
        timeTracker.onStopped(nowElapsed, nowWall)
    }

    suspend fun refreshTodayCount(): Int = mutex.withLock {
        val todayIso = clock.localDate().toString()
        val count = statsDao.getByDate(todayIso)?.reelsCount ?: 0
        cachedTodayCount = count
        lastKnownDateIso = todayIso
        count
    }

    suspend fun onEnteredReels() = mutex.withLock {
        val nowElapsed = clock.elapsedRealtimeMs()
        val nowWall = clock.wallClockMs()
        val todayIso = clock.localDate().toString()

        val timeSinceLastExit = nowElapsed - lastExitElapsedMs
        val isContinuing = sessionOpen &&
            lastExitElapsedMs >= 0L &&
            timeSinceLastExit in 0L..DetectionSignatures.SESSION_CONTINUE_WINDOW_MS

        val delta = timeTracker.onEnteredOrResumedReels(nowElapsed, nowWall)
        persistTimeDelta(delta)

        val sessionCountDelta = if (!isContinuing) {
            sessionOpen = true
            1
        } else {
            0
        }

        inReelsActive = true
        inPaused = false

        runRetentionCleanupIfNeeded(todayIso, nowWall)

        val todayRow = statsDao.addDelta(
            date = todayIso,
            sessionCountDelta = sessionCountDelta
        )
        cachedTodayCount = todayRow.reelsCount
        cachedTodayActiveMs = todayRow.activeDurationMs
        lastKnownDateIso = todayIso
        recoveryState.saveActiveCheckpoint(todayIso, nowWall, nowElapsed)
    }

    suspend fun onResumedFromPause() = mutex.withLock {
        if (!sessionOpen) return@withLock
        val nowElapsed = clock.elapsedRealtimeMs()
        val nowWall = clock.wallClockMs()
        val delta = timeTracker.onEnteredOrResumedReels(nowElapsed, nowWall)
        persistTimeDelta(delta)
        inReelsActive = true
        inPaused = false
        val todayIso = clock.localDate().toString()
        val row = statsDao.getByDate(todayIso)
        cachedTodayCount = row?.reelsCount ?: 0
        cachedTodayActiveMs = row?.activeDurationMs ?: 0L
        lastKnownDateIso = todayIso
        recoveryState.saveActiveCheckpoint(todayIso, nowWall, nowElapsed)
    }

    suspend fun onInteraction() = mutex.withLock {
        if (!inReelsActive || inPaused) return@withLock
        val nowElapsed = clock.elapsedRealtimeMs()
        val nowWall = clock.wallClockMs()
        val delta = timeTracker.onInteraction(nowElapsed, nowWall)
        if (delta.activeMs > 0L || delta.sessionMs > 0L) {
            persistTimeDelta(delta)
        }
        val todayIso = clock.localDate().toString()
        if (todayIso != lastKnownDateIso) {
            runRetentionCleanupIfNeeded(todayIso, nowWall)
            lastKnownDateIso = todayIso
        }
        val row = statsDao.getByDate(todayIso)
        cachedTodayCount = row?.reelsCount ?: 0
        cachedTodayActiveMs = row?.activeDurationMs ?: 0L
    }

    suspend fun onPausedForSheet() = mutex.withLock {
        if (!inReelsActive && !sessionOpen) return@withLock
        reelCounter.cancelPending()
        val nowElapsed = clock.elapsedRealtimeMs()
        val nowWall = clock.wallClockMs()
        val delta = timeTracker.onPaused(nowElapsed, nowWall)
        persistTimeDelta(delta)
        inReelsActive = false
        inPaused = true
        recoveryState.saveActiveCheckpoint(clock.localDate().toString(), nowWall, nowElapsed)
    }

    /**
     * Stops active/session timing when leaving Reels (stays eligible to continue session
     * if the user returns within 60 seconds).
     */
    suspend fun onLeftReels() = mutex.withLock {
        reelCounter.cancelPending()
        if (!inReelsActive && !inPaused) return@withLock
        val nowElapsed = clock.elapsedRealtimeMs()
        val nowWall = clock.wallClockMs()
        val delta = timeTracker.onStopped(nowElapsed, nowWall)
        persistTimeDelta(delta)
        inReelsActive = false
        inPaused = false
        lastExitElapsedMs = nowElapsed
        recoveryState.markSessionClosed(nowWall, nowElapsed)
    }

    /**
     * Hard close when Instagram exits, screen turns off, or consent is withdrawn.
     */
    suspend fun onSessionHardClose() = mutex.withLock {
        reelCounter.cancelPending()
        val nowElapsed = clock.elapsedRealtimeMs()
        val nowWall = clock.wallClockMs()
        if (inReelsActive || inPaused) {
            val delta = timeTracker.onStopped(nowElapsed, nowWall)
            persistTimeDelta(delta)
            lastExitElapsedMs = nowElapsed
        }
        inReelsActive = false
        inPaused = false
        sessionOpen = false
        reelCounter.resetSession()
        recoveryState.markSessionClosed(nowWall, nowElapsed)
    }

    fun registerReelCandidate(reelKey: String): Boolean {
        return reelCounter.onCandidateReel(reelKey, clock.elapsedRealtimeMs())
    }

    fun cancelPendingReel() {
        reelCounter.cancelPending()
    }

    /**
     * Confirms a pending Reel candidate after the 1-second dwell callback fires.
     * Returns the updated today's count if incremented, or null if not counted.
     */
    suspend fun confirmReelCandidate(reelKey: String): Int? = mutex.withLock {
        if (!inReelsActive || inPaused) {
            reelCounter.cancelPending()
            return@withLock null
        }
        val nowElapsed = clock.elapsedRealtimeMs()
        val confirmed = reelCounter.confirmPendingReel(reelKey, nowElapsed)
        if (!confirmed) return@withLock null

        val nowWall = clock.wallClockMs()
        val delta = timeTracker.flush(nowElapsed, nowWall)
        persistTimeDelta(delta)

        val todayIso = clock.localDate().toString()
        runRetentionCleanupIfNeeded(todayIso, nowWall)

        val updated = statsDao.addDelta(date = todayIso, reelsDelta = 1)
        cachedTodayCount = updated.reelsCount
        cachedTodayActiveMs = updated.activeDurationMs
        lastKnownDateIso = todayIso
        recoveryState.saveActiveCheckpoint(todayIso, nowWall, nowElapsed)
        updated.reelsCount
    }

    private suspend fun persistTimeDelta(delta: TimeDelta) {
        if (delta.activeMs <= 0L && delta.sessionMs <= 0L) return
        val zone = clock.zoneId()
        val activeSegments = TimeTracker.splitAcrossMidnights(
            delta.startWallMs, delta.endWallMs, delta.activeMs, zone
        ).toMap()
        val sessionSegments = TimeTracker.splitAcrossMidnights(
            delta.startWallMs, delta.endWallMs, delta.sessionMs, zone
        ).toMap()

        val allDates = (activeSegments.keys + sessionSegments.keys).sorted()
        for (date in allDates) {
            statsDao.addDelta(
                date = date.toString(),
                activeDeltaMs = activeSegments[date] ?: 0L,
                sessionDeltaMs = sessionSegments[date] ?: 0L
            )
        }
        if (delta.activeMs > 0L) {
            onActiveTimeFlushed?.invoke(delta.activeMs)
        }
    }

    private suspend fun runRetentionCleanupIfNeeded(todayIso: String, nowWallMs: Long) {
        val settings = appPreferences.getSettings()
        if (settings.lastCleanupDate == todayIso) return

        val skipCleanup = AnalyticsManager.shouldSkipCleanupForClockChange(
            lastKnownWallClockMs = settings.lastKnownWallClockMs,
            currentWallClockMs = nowWallMs
        )
        if (!skipCleanup) {
            val todayDate = Instant.ofEpochMilli(nowWallMs).atZone(clock.zoneId()).toLocalDate()
            val oldest = AnalyticsManager.oldestRetainedDate(todayDate).toString()
            statsDao.deleteOlderThan(oldest)
            appPreferences.updateMaintenanceState(cleanupDate = todayIso, wallClockMs = nowWallMs)
        } else {
            // Skip deletion today so a manual clock error cannot wipe history.
            appPreferences.updateLastKnownWallClock(nowWallMs)
        }
    }
}
