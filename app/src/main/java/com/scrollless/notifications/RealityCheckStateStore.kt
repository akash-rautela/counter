package com.scrollless.notifications

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first

private val Context.realityCheckDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "scrollless_reality_checks"
)

/**
 * Persists all Section 7 Reality Check state in Jetpack DataStore so it survives
 * process restarts and reboots. Cleared by Settings -> Clear history (keeping the setting).
 */
class RealityCheckStateStore(private val context: Context) {

    suspend fun readState(): RealityCheckState {
        val prefs = context.realityCheckDataStore.data.first()
        return RealityCheckState(
            date = prefs[KEY_DATE] ?: "",
            deliveriesToday = prefs[KEY_DELIVERIES_TODAY] ?: 0,
            lastDeliveryWallClockMs = prefs[KEY_LAST_DELIVERY_WALL] ?: 0L,
            lastDeliveryElapsedMs = prefs[KEY_LAST_DELIVERY_ELAPSED] ?: 0L,
            highestUsedReelMilestone = prefs[KEY_HIGHEST_USED_REEL] ?: 0,
            highestUsedTimeMilestone = prefs[KEY_HIGHEST_USED_TIME] ?: 0,
            pendingReelMilestone = prefs[KEY_PENDING_REEL]?.takeIf { it > 0 },
            pendingTimeMilestone = prefs[KEY_PENDING_TIME]?.takeIf { it > 0 },
            lastMessageIndexByCategory = decodeCategoryMap(prefs[KEY_LAST_MSG_MAP]),
            lastTitleIndexByCategory = decodeCategoryMap(prefs[KEY_LAST_TITLE_MAP])
        )
    }

    suspend fun saveState(state: RealityCheckState) {
        context.realityCheckDataStore.edit { prefs ->
            prefs[KEY_DATE] = state.date
            prefs[KEY_DELIVERIES_TODAY] = state.deliveriesToday
            prefs[KEY_LAST_DELIVERY_WALL] = state.lastDeliveryWallClockMs
            prefs[KEY_LAST_DELIVERY_ELAPSED] = state.lastDeliveryElapsedMs
            prefs[KEY_HIGHEST_USED_REEL] = state.highestUsedReelMilestone
            prefs[KEY_HIGHEST_USED_TIME] = state.highestUsedTimeMilestone
            prefs[KEY_PENDING_REEL] = state.pendingReelMilestone ?: 0
            prefs[KEY_PENDING_TIME] = state.pendingTimeMilestone ?: 0
            prefs[KEY_LAST_MSG_MAP] = encodeCategoryMap(state.lastMessageIndexByCategory)
            prefs[KEY_LAST_TITLE_MAP] = encodeCategoryMap(state.lastTitleIndexByCategory)
        }
    }

    suspend fun clearState() {
        context.realityCheckDataStore.edit { prefs ->
            prefs.clear()
        }
    }

    private fun encodeCategoryMap(map: Map<String, Int>): String =
        map.entries.joinToString(";") { "${it.key}=${it.value}" }

    private fun decodeCategoryMap(raw: String?): Map<String, Int> {
        if (raw.isNullOrBlank()) return emptyMap()
        val out = mutableMapOf<String, Int>()
        for (pair in raw.split(";")) {
            val parts = pair.split("=", limit = 2)
            if (parts.size == 2) {
                val key = parts[0].trim()
                val idx = parts[1].trim().toIntOrNull()
                if (key.isNotEmpty() && idx != null) {
                    out[key] = idx
                }
            }
        }
        return out
    }

    companion object {
        private val KEY_DATE = stringPreferencesKey("rc_date")
        private val KEY_DELIVERIES_TODAY = intPreferencesKey("rc_deliveries_today")
        private val KEY_LAST_DELIVERY_WALL = longPreferencesKey("rc_last_delivery_wall")
        private val KEY_LAST_DELIVERY_ELAPSED = longPreferencesKey("rc_last_delivery_elapsed")
        private val KEY_HIGHEST_USED_REEL = intPreferencesKey("rc_highest_used_reel")
        private val KEY_HIGHEST_USED_TIME = intPreferencesKey("rc_highest_used_time")
        private val KEY_PENDING_REEL = intPreferencesKey("rc_pending_reel")
        private val KEY_PENDING_TIME = intPreferencesKey("rc_pending_time")
        private val KEY_LAST_MSG_MAP = stringPreferencesKey("rc_last_msg_idx_map")
        private val KEY_LAST_TITLE_MAP = stringPreferencesKey("rc_last_title_idx_map")
    }
}
