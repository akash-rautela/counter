package com.scrollless.focus

import android.content.Context
import android.provider.Settings
import com.scrollless.database.AppDatabase
import com.scrollless.database.FocusState
import com.scrollless.database.FocusStateDao
import com.scrollless.tracking.Clock
import com.scrollless.tracking.SystemClockProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Coordinates transactional Room persistence (`FocusStateDao`) with the pure Kotlin
 * [FocusLockEngine]. Single source of truth across app UI and `ReelAccessibilityService`.
 */
class FocusLockManager(
    private val context: Context,
    private val focusStateDao: FocusStateDao = AppDatabase.getInstance(context).focusStateDao(),
    private val clock: Clock = SystemClockProvider()
) {
    private val mutex = Mutex()

    @Volatile
    var cachedState: FocusState = FocusState()
        private set

    fun observeState(): Flow<FocusState> = focusStateDao.observe().map { row ->
        val state = row ?: FocusState()
        cachedState = state
        state
    }

    suspend fun getReconciledState(): FocusState = mutex.withLock {
        val updated = focusStateDao.update { current ->
            FocusLockEngine.reconcileClockAndCycle(
                current = current,
                nowWallMs = clock.wallClockMs(),
                nowElapsedMs = clock.elapsedRealtimeMs(),
                bootId = readBootCount(),
                zone = clock.zoneId()
            )
        }
        cachedState = updated
        updated
    }

    suspend fun onActiveReelsTimeDelta(deltaMs: Long): FocusTickResult = mutex.withLock {
        var result = FocusTickResult(state = cachedState)
        val updated = focusStateDao.update { current ->
            val r = FocusLockEngine.onActiveReelsTimeDelta(
                current = current,
                deltaMs = deltaMs,
                nowWallMs = clock.wallClockMs(),
                nowElapsedMs = clock.elapsedRealtimeMs(),
                bootId = readBootCount(),
                zone = clock.zoneId()
            )
            result = r
            r.state
        }
        cachedState = updated
        result.copy(state = updated)
    }

    suspend fun onGraceEndedEarly(): FocusState = mutex.withLock {
        val updated = focusStateDao.update { current ->
            FocusLockEngine.onGraceEndedEarly(current, clock.elapsedRealtimeMs())
        }
        cachedState = updated
        updated
    }

    suspend fun onGraceTimerFired(): FocusState = mutex.withLock {
        val updated = focusStateDao.update { current ->
            FocusLockEngine.onGraceTimerFired(current, clock.elapsedRealtimeMs())
        }
        cachedState = updated
        updated
    }

    suspend fun enableWithConsent(): FocusState = mutex.withLock {
        val updated = focusStateDao.update { current ->
            FocusLockEngine.enableWithConsent(
                current = current,
                nowWallMs = clock.wallClockMs(),
                nowElapsedMs = clock.elapsedRealtimeMs(),
                bootId = readBootCount(),
                zone = clock.zoneId()
            )
        }
        cachedState = updated
        updated
    }

    suspend fun withdrawConsentImmediately(): FocusState = mutex.withLock {
        val updated = focusStateDao.update { current ->
            FocusLockEngine.withdrawConsentImmediately(current)
        }
        cachedState = updated
        updated
    }

    suspend fun requestAllowanceChange(newMinutes: Int): FocusState = mutex.withLock {
        val updated = focusStateDao.update { current ->
            FocusLockEngine.requestAllowanceChange(
                current = current,
                newMinutes = newMinutes,
                nowElapsedMs = clock.elapsedRealtimeMs()
            )
        }
        cachedState = updated
        updated
    }

    suspend fun requestDisableAtNextReset(): FocusState = mutex.withLock {
        val updated = focusStateDao.update { current ->
            FocusLockEngine.requestDisableAtNextReset(current)
        }
        cachedState = updated
        updated
    }

    suspend fun requestDisableTrackingAtNextReset(): FocusState = mutex.withLock {
        val updated = focusStateDao.update { current ->
            FocusLockEngine.requestDisableTrackingAtNextReset(current)
        }
        cachedState = updated
        updated
    }

    suspend fun requestSkipColorGamesChange(skip: Boolean): FocusState = mutex.withLock {
        val updated = focusStateDao.update { current ->
            FocusLockEngine.requestSkipColorGamesChange(current, skip)
        }
        cachedState = updated
        updated
    }

    suspend fun cancelPendingChanges(): FocusState = mutex.withLock {
        val updated = focusStateDao.update { current ->
            FocusLockEngine.cancelPendingChanges(current)
        }
        cachedState = updated
        updated
    }

    suspend fun startPuzzleAttempt(): FocusState? = mutex.withLock {
        val nowElapsed = clock.elapsedRealtimeMs()
        var started: FocusState? = null
        val updated = focusStateDao.update { current ->
            val reconciled = FocusLockEngine.reconcileClockAndCycle(
                current = current,
                nowWallMs = clock.wallClockMs(),
                nowElapsedMs = nowElapsed,
                bootId = readBootCount(),
                zone = clock.zoneId()
            )
            val attempt = FocusLockEngine.startPuzzleAttempt(reconciled, nowElapsed)
            started = attempt
            attempt ?: reconciled
        }
        cachedState = updated
        started
    }

    suspend fun onChallengeResult(attemptId: String, outcome: ChallengeOutcome): FocusState = mutex.withLock {
        val updated = focusStateDao.update { current ->
            FocusLockEngine.onChallengeResult(
                current = current,
                attemptId = attemptId,
                outcome = outcome,
                nowElapsedMs = clock.elapsedRealtimeMs()
            )
        }
        cachedState = updated
        updated
    }

    suspend fun confirmEmergencyAccess(): FocusState = mutex.withLock {
        val updated = focusStateDao.update { current ->
            FocusLockEngine.confirmEmergencyAccess(current, clock.elapsedRealtimeMs())
        }
        cachedState = updated
        updated
    }

    suspend fun setOverlayFallbackActive(active: Boolean): FocusState = mutex.withLock {
        val updated = focusStateDao.update { current ->
            current.copy(overlayFallbackActive = active)
        }
        cachedState = updated
        updated
    }

    suspend fun savePendingDrawAndAttempt(
        gameName: String,
        difficultyName: String,
        attemptId: String,
        seed: Long,
        phaseName: String
    ): FocusState = mutex.withLock {
        val updated = focusStateDao.update { current ->
            current.copy(
                savedGame = gameName,
                savedDifficulty = difficultyName,
                activeAttemptId = attemptId,
                lastAttemptSeed = seed,
                attemptPhase = phaseName
            )
        }
        cachedState = updated
        updated
    }

    suspend fun updateAttemptPhase(attemptId: String, phaseName: String): FocusState = mutex.withLock {
        val updated = focusStateDao.update { current ->
            if (current.activeAttemptId == attemptId) {
                current.copy(attemptPhase = phaseName)
            } else {
                current
            }
        }
        cachedState = updated
        updated
    }

    private fun readBootCount(): Int {
        return try {
            Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        } catch (_: Exception) {
            -1
        }
    }

    companion object {
        @Volatile
        private var instance: FocusLockManager? = null

        fun getInstance(context: Context): FocusLockManager {
            return instance ?: synchronized(this) {
                instance ?: FocusLockManager(context.applicationContext).also { instance = it }
            }
        }
    }
}
