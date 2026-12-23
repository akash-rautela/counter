package com.scrollless.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first

private val Context.recoveryDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "scrollless_recovery"
)

data class RecoveryCheckpoint(
    val sessionActive: Boolean = false,
    val sessionDate: String = "",
    val lastCheckpointWallClock: Long = 0L,
    val lastCheckpointElapsed: Long = 0L
)

/**
 * Event-driven recovery state (Section 4).
 * After a process restart or reboot, any open session is closed at the last saved
 * checkpoint — never estimating or adding the unobserved gap.
 */
class RecoveryState(private val context: Context) {

    suspend fun readCheckpoint(): RecoveryCheckpoint {
        val prefs = context.recoveryDataStore.data.first()
        return RecoveryCheckpoint(
            sessionActive = prefs[KEY_SESSION_ACTIVE] ?: false,
            sessionDate = prefs[KEY_SESSION_DATE] ?: "",
            lastCheckpointWallClock = prefs[KEY_LAST_CHECKPOINT_WALL_CLOCK] ?: 0L,
            lastCheckpointElapsed = prefs[KEY_LAST_CHECKPOINT_ELAPSED] ?: 0L
        )
    }

    suspend fun saveActiveCheckpoint(
        sessionDate: String,
        wallClockMs: Long,
        elapsedMs: Long
    ) {
        context.recoveryDataStore.edit { prefs ->
            prefs[KEY_SESSION_ACTIVE] = true
            prefs[KEY_SESSION_DATE] = sessionDate
            prefs[KEY_LAST_CHECKPOINT_WALL_CLOCK] = wallClockMs
            prefs[KEY_LAST_CHECKPOINT_ELAPSED] = elapsedMs
        }
    }

    suspend fun markSessionClosed(wallClockMs: Long, elapsedMs: Long) {
        context.recoveryDataStore.edit { prefs ->
            prefs[KEY_SESSION_ACTIVE] = false
            prefs[KEY_LAST_CHECKPOINT_WALL_CLOCK] = wallClockMs
            prefs[KEY_LAST_CHECKPOINT_ELAPSED] = elapsedMs
        }
    }

    companion object {
        private val KEY_SESSION_ACTIVE = booleanPreferencesKey("session_active")
        private val KEY_SESSION_DATE = stringPreferencesKey("session_date")
        private val KEY_LAST_CHECKPOINT_WALL_CLOCK = longPreferencesKey("last_checkpoint_wall_clock")
        private val KEY_LAST_CHECKPOINT_ELAPSED = longPreferencesKey("last_checkpoint_elapsed")
    }
}
