package com.scrollless

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.scrollless.preferences.AppPreferences
import com.scrollless.ui.dashboard.DashboardActivity
import com.scrollless.ui.onboarding.OnboardingActivity
import kotlinx.coroutines.launch

/**
 * Entry point router. Shows onboarding/disclosure until consent is granted,
 * then opens the Dashboard.
 */
class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val appPreferences = AppPreferences(applicationContext)
        lifecycleScope.launch {
            appPreferences.ensureInstallDateInitialized()
            val destination = if (appPreferences.getSettings().hasConsent) {
                DashboardActivity::class.java
            } else {
                OnboardingActivity::class.java
            }
            startActivity(Intent(this@MainActivity, destination))
            finish()
        }
    }
}
