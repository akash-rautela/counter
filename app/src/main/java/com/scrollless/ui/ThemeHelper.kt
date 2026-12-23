package com.scrollless.ui

import androidx.appcompat.app.AppCompatDelegate
import com.scrollless.preferences.AppPreferences

object ThemeHelper {
    fun apply(themePreference: String) {
        val mode = when (themePreference) {
            AppPreferences.THEME_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            AppPreferences.THEME_DARK -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        if (AppCompatDelegate.getDefaultNightMode() != mode) {
            AppCompatDelegate.setDefaultNightMode(mode)
        }
    }
}
