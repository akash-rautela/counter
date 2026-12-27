package com.scrollless.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.LocalDate

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "scrollless_settings"
)

data class UserSettings(
    val trackingEnabled: Boolean = true,
    val overlayEnabled: Boolean = true,
    val overlayPosition: Int = 0,
    val dailyLimit: Int = 0,
    val inactivityThresholdSec: Int = 30,
    val themePreference: String = AppPreferences.THEME_SYSTEM,
    val consentVersion: Int = 0,
    val installDate: String = "",
    val lastCleanupDate: String = "",
    val lastKnownWallClockMs: Long = 0L,
    val realityChecksEnabled: Boolean = true,
    val notifPermissionAsked: Boolean = false,
    val focusExcludeYouTube: Boolean = false,
    val customPrimaryColor: Int = AppPreferences.DEFAULT_CUSTOM_PRIMARY,
    val customSecondaryColor: Int = AppPreferences.DEFAULT_CUSTOM_SECONDARY,
    val customTertiaryColor: Int = AppPreferences.DEFAULT_CUSTOM_TERTIARY,
    val bonesLastPose: String = "",
    val bonesVisitCount: Int = 0,
    val puzzleLastStartLineIdx: Int = -1,
    val puzzleLastFailLineIdx: Int = -1
) {
    val hasConsent: Boolean get() = consentVersion >= AppPreferences.CURRENT_CONSENT_VERSION
    val isTrackingEffective: Boolean get() = hasConsent && trackingEnabled
}

/**
 * Single home for all Settings (Jetpack DataStore).
 * Section 7: `realityChecksEnabled` defaults to false.
 */
class AppPreferences(private val context: Context) {

    val settingsFlow: Flow<UserSettings> = context.settingsDataStore.data.map { prefs ->
        UserSettings(
            trackingEnabled = prefs[KEY_TRACKING_ENABLED] ?: true,
            overlayEnabled = prefs[KEY_OVERLAY_ENABLED] ?: true,
            overlayPosition = (prefs[KEY_OVERLAY_POSITION] ?: 0).coerceIn(0, 3),
            dailyLimit = (prefs[KEY_DAILY_LIMIT] ?: 0).coerceAtLeast(0),
            inactivityThresholdSec = (prefs[KEY_INACTIVITY_THRESHOLD_SEC] ?: 30)
                .coerceIn(MIN_INACTIVITY_SEC, MAX_INACTIVITY_SEC),
            themePreference = prefs[KEY_THEME_PREFERENCE] ?: THEME_SYSTEM,
            consentVersion = prefs[KEY_CONSENT_VERSION] ?: 0,
            installDate = prefs[KEY_INSTALL_DATE] ?: "",
            lastCleanupDate = prefs[KEY_LAST_CLEANUP_DATE] ?: "",
            lastKnownWallClockMs = prefs[KEY_LAST_KNOWN_WALL_CLOCK_MS] ?: 0L,
            realityChecksEnabled = prefs[KEY_RC_ENABLED] ?: true,
            notifPermissionAsked = prefs[KEY_NOTIF_PERM_ASKED] ?: false,
            focusExcludeYouTube = prefs[KEY_FOCUS_EXCLUDE_YOUTUBE] ?: false,
            customPrimaryColor = prefs[KEY_CUSTOM_PRIMARY] ?: DEFAULT_CUSTOM_PRIMARY,
            customSecondaryColor = prefs[KEY_CUSTOM_SECONDARY] ?: DEFAULT_CUSTOM_SECONDARY,
            customTertiaryColor = prefs[KEY_CUSTOM_TERTIARY] ?: DEFAULT_CUSTOM_TERTIARY,
            bonesLastPose = prefs[KEY_BONES_LAST_POSE] ?: "",
            bonesVisitCount = prefs[KEY_BONES_VISIT_COUNT] ?: 0,
            puzzleLastStartLineIdx = prefs[KEY_PUZZLE_LAST_START_LINE] ?: -1,
            puzzleLastFailLineIdx = prefs[KEY_PUZZLE_LAST_FAIL_LINE] ?: -1
        )
    }

    suspend fun getSettings(): UserSettings = settingsFlow.first()

    suspend fun ensureInstallDateInitialized(todayIso: String = LocalDate.now().toString()) {
        context.settingsDataStore.edit { prefs ->
            if (prefs[KEY_INSTALL_DATE].isNullOrBlank()) {
                prefs[KEY_INSTALL_DATE] = todayIso
            }
        }
    }

    suspend fun setTrackingEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[KEY_TRACKING_ENABLED] = enabled }
    }

    suspend fun setOverlayEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[KEY_OVERLAY_ENABLED] = enabled }
    }

    suspend fun setOverlayPosition(preset: Int) {
        context.settingsDataStore.edit { it[KEY_OVERLAY_POSITION] = preset.coerceIn(0, 3) }
    }

    suspend fun setDailyLimit(limit: Int) {
        context.settingsDataStore.edit { it[KEY_DAILY_LIMIT] = limit.coerceAtLeast(0) }
    }

    suspend fun setInactivityThresholdSec(seconds: Int) {
        context.settingsDataStore.edit {
            it[KEY_INACTIVITY_THRESHOLD_SEC] = seconds.coerceIn(MIN_INACTIVITY_SEC, MAX_INACTIVITY_SEC)
        }
    }

    suspend fun setThemePreference(theme: String) {
        val valid = when (theme) {
            THEME_LIGHT, THEME_DARK, THEME_SYSTEM, THEME_CUSTOM -> theme
            else -> THEME_SYSTEM
        }
        context.settingsDataStore.edit { it[KEY_THEME_PREFERENCE] = valid }
    }

    suspend fun grantConsent() {
        context.settingsDataStore.edit { prefs ->
            prefs[KEY_CONSENT_VERSION] = CURRENT_CONSENT_VERSION
            if (prefs[KEY_INSTALL_DATE].isNullOrBlank()) {
                prefs[KEY_INSTALL_DATE] = LocalDate.now().toString()
            }
        }
    }

    suspend fun withdrawConsent() {
        context.settingsDataStore.edit { it[KEY_CONSENT_VERSION] = 0 }
    }

    suspend fun updateMaintenanceState(cleanupDate: String, wallClockMs: Long) {
        context.settingsDataStore.edit { prefs ->
            prefs[KEY_LAST_CLEANUP_DATE] = cleanupDate
            prefs[KEY_LAST_KNOWN_WALL_CLOCK_MS] = wallClockMs
        }
    }

    suspend fun updateLastKnownWallClock(wallClockMs: Long) {
        context.settingsDataStore.edit { prefs ->
            prefs[KEY_LAST_KNOWN_WALL_CLOCK_MS] = wallClockMs
        }
    }

    suspend fun setRealityChecksEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[KEY_RC_ENABLED] = enabled }
    }

    suspend fun markNotifPermissionAsked() {
        context.settingsDataStore.edit { it[KEY_NOTIF_PERM_ASKED] = true }
    }

    suspend fun setFocusExcludeYouTube(exclude: Boolean) {
        context.settingsDataStore.edit { it[KEY_FOCUS_EXCLUDE_YOUTUBE] = exclude }
    }

    suspend fun setCustomThemeColors(primary: Int, secondary: Int, tertiary: Int) {
        context.settingsDataStore.edit { prefs ->
            prefs[KEY_THEME_PREFERENCE] = THEME_CUSTOM
            prefs[KEY_CUSTOM_PRIMARY] = primary
            prefs[KEY_CUSTOM_SECONDARY] = secondary
            prefs[KEY_CUSTOM_TERTIARY] = tertiary
        }
    }

    suspend fun saveBonesVisitState(poseName: String, visitCount: Int) {
        context.settingsDataStore.edit { prefs ->
            prefs[KEY_BONES_LAST_POSE] = poseName
            prefs[KEY_BONES_VISIT_COUNT] = visitCount
        }
    }

    suspend fun setPuzzleLastStartLineIdx(idx: Int) {
        context.settingsDataStore.edit { it[KEY_PUZZLE_LAST_START_LINE] = idx }
    }

    suspend fun setPuzzleLastFailLineIdx(idx: Int) {
        context.settingsDataStore.edit { it[KEY_PUZZLE_LAST_FAIL_LINE] = idx }
    }

    companion object {
        const val CURRENT_CONSENT_VERSION: Int = 1
        const val MIN_INACTIVITY_SEC: Int = 15
        const val MAX_INACTIVITY_SEC: Int = 180
        const val THEME_SYSTEM: String = "system"
        const val THEME_LIGHT: String = "light"
        const val THEME_DARK: String = "dark"
        const val THEME_CUSTOM: String = "custom"

        const val DEFAULT_CUSTOM_PRIMARY: Int = 0xFF171522.toInt()
        const val DEFAULT_CUSTOM_SECONDARY: Int = 0xFF262238.toInt()
        const val DEFAULT_CUSTOM_TERTIARY: Int = 0xFFB9A5FF.toInt()

        private val KEY_TRACKING_ENABLED = booleanPreferencesKey("tracking_enabled")
        private val KEY_OVERLAY_ENABLED = booleanPreferencesKey("overlay_enabled")
        private val KEY_OVERLAY_POSITION = intPreferencesKey("overlay_position")
        private val KEY_DAILY_LIMIT = intPreferencesKey("daily_limit")
        private val KEY_INACTIVITY_THRESHOLD_SEC = intPreferencesKey("inactivity_threshold_sec")
        private val KEY_THEME_PREFERENCE = stringPreferencesKey("theme_preference")
        private val KEY_CONSENT_VERSION = intPreferencesKey("consent_version")
        private val KEY_INSTALL_DATE = stringPreferencesKey("install_date")
        private val KEY_LAST_CLEANUP_DATE = stringPreferencesKey("last_cleanup_date")
        private val KEY_LAST_KNOWN_WALL_CLOCK_MS = longPreferencesKey("last_known_wall_clock_ms")
        private val KEY_RC_ENABLED = booleanPreferencesKey("rc_enabled")
        private val KEY_NOTIF_PERM_ASKED = booleanPreferencesKey("notif_perm_asked")
        private val KEY_FOCUS_EXCLUDE_YOUTUBE = booleanPreferencesKey("focus_exclude_youtube")
        private val KEY_CUSTOM_PRIMARY = intPreferencesKey("custom_theme_primary")
        private val KEY_CUSTOM_SECONDARY = intPreferencesKey("custom_theme_secondary")
        private val KEY_CUSTOM_TERTIARY = intPreferencesKey("custom_theme_tertiary")
        private val KEY_BONES_LAST_POSE = stringPreferencesKey("bones_last_pose")
        private val KEY_BONES_VISIT_COUNT = intPreferencesKey("bones_visit_count")
        private val KEY_PUZZLE_LAST_START_LINE = intPreferencesKey("puzzle_last_start_line")
        private val KEY_PUZZLE_LAST_FAIL_LINE = intPreferencesKey("puzzle_last_fail_line")
    }
}
