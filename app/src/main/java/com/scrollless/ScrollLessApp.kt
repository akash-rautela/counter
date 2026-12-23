package com.scrollless

import android.app.Application
import com.scrollless.preferences.AppPreferences
import com.scrollless.ui.ThemeHelper
import kotlinx.coroutines.runBlocking

class ScrollLessApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Apply persisted Light/Dark/System theme immediately before first Activity renders.
        val theme = try {
            runBlocking { AppPreferences(applicationContext).getSettings().themePreference }
        } catch (_: Exception) {
            AppPreferences.THEME_SYSTEM
        }
        ThemeHelper.apply(theme)
    }
}
