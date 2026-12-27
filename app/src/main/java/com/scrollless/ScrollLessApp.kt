package com.scrollless

import android.app.Application
import com.scrollless.preferences.AppPreferences
import com.scrollless.ui.ThemeHelper
import kotlinx.coroutines.runBlocking

class ScrollLessApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Apply persisted Light/Dark/System/Custom theme immediately before first Activity renders.
        try {
            val s = runBlocking { AppPreferences(applicationContext).getSettings() }
            ThemeHelper.apply(s.themePreference, s.customPrimaryColor)
        } catch (_: Exception) {
            ThemeHelper.apply(AppPreferences.THEME_SYSTEM)
        }
    }
}
