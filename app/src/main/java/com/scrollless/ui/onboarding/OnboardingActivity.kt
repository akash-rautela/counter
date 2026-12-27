package com.scrollless.ui.onboarding

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.scrollless.R
import com.scrollless.databinding.ActivityOnboardingBinding
import com.scrollless.detection.AccessibilityStatusHelper
import com.scrollless.detection.LiveDetectionState
import com.scrollless.notifications.RealityCheckNotifier
import com.scrollless.preferences.AppPreferences
import com.scrollless.ui.CustomThemeHelper
import com.scrollless.ui.dashboard.DashboardActivity
import kotlinx.coroutines.launch

/**
 * 4-step onboarding:
 * 1. What the app does
 * 2. Privacy explanation & Accessibility disclosure (Agree / Not now)
 * 3. Enable Accessibility service & request optional pop-up notification permission
 * 4. Confirmation that it is working
 */
class OnboardingActivity : AppCompatActivity() {

    private lateinit var binding: ActivityOnboardingBinding
    private lateinit var appPreferences: AppPreferences
    private var currentStep: Int = 1
    private var reviewOnly: Boolean = false
    private var autoPromptedNotif: Boolean = false

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            Toast.makeText(this, R.string.settings_rc_perm_denied_toast, Toast.LENGTH_LONG).show()
        }
        updateStep3NotificationStatus()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityOnboardingBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        appPreferences = AppPreferences(applicationContext)
        RealityCheckNotifier.ensureChannel(this)
        lifecycleScope.launch {
            CustomThemeHelper.applyIfCustom(this@OnboardingActivity, appPreferences.getSettings())
        }
        reviewOnly = intent.getBooleanExtra(EXTRA_REVIEW_ONLY, false)

        if (reviewOnly) {
            showStep(2)
            binding.stepIndicator.visibility = View.GONE
            binding.agreeButton.visibility = View.GONE
            binding.notNowButton.text = getString(android.R.string.ok)
            binding.notNowButton.setOnClickListener { finish() }
            return
        }

        currentStep = savedInstanceState?.getInt(KEY_STEP, 1) ?: 1
        showStep(currentStep)

        binding.step1NextButton.setOnClickListener {
            showStep(2)
        }

        binding.agreeButton.setOnClickListener {
            binding.agreeButton.isEnabled = false
            lifecycleScope.launch {
                appPreferences.grantConsent()
                binding.agreeButton.isEnabled = true
                showStep(3)
                maybeRequestNotificationPermission()
            }
        }

        binding.notNowButton.setOnClickListener {
            binding.declinedNoticeText.visibility = View.VISIBLE
            lifecycleScope.launch {
                appPreferences.withdrawConsent()
            }
        }

        binding.openAccessibilityButton.setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this, R.string.status_settings_error, Toast.LENGTH_SHORT).show()
            }
        }

        binding.allowNotificationsButton.setOnClickListener {
            val state = RealityCheckNotifier.checkPermissionState(this)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                state == RealityCheckNotifier.PermissionState.PERMISSION_DENIED
            ) {
                lifecycleScope.launch { appPreferences.markNotifPermissionAsked() }
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                openAppNotificationSettings()
            }
        }

        binding.step3ContinueButton.setOnClickListener {
            showStep(4)
            updateStep4Message()
        }

        binding.finishOnboardingButton.setOnClickListener {
            startActivity(Intent(this, DashboardActivity::class.java))
            finish()
        }
    }

    override fun onResume() {
        super.onResume()
        if (reviewOnly) return
        val enabled = AccessibilityStatusHelper.isServiceEnabledInSettings(this)
        if (currentStep == 3) {
            updateStep3NotificationStatus()
            if (enabled) {
                showStep(4)
            }
        }
        if (currentStep == 4) {
            updateStep4Message()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_STEP, currentStep)
    }

    private fun showStep(step: Int) {
        currentStep = step
        binding.stepIndicator.text = getString(R.string.onboarding_step_format, step)
        binding.step1Container.visibility = if (step == 1) View.VISIBLE else View.GONE
        binding.step2Container.visibility = if (step == 2) View.VISIBLE else View.GONE
        binding.step3Container.visibility = if (step == 3) View.VISIBLE else View.GONE
        binding.step4Container.visibility = if (step == 4) View.VISIBLE else View.GONE
        if (step == 3) {
            updateStep3NotificationStatus()
        }
    }

    private fun maybeRequestNotificationPermission() {
        if (autoPromptedNotif) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            updateStep3NotificationStatus()
            return
        }
        val state = RealityCheckNotifier.checkPermissionState(this)
        if (state != RealityCheckNotifier.PermissionState.PERMISSION_DENIED) {
            updateStep3NotificationStatus()
            return
        }
        autoPromptedNotif = true
        lifecycleScope.launch {
            val s = appPreferences.getSettings()
            if (!s.notifPermissionAsked) {
                appPreferences.markNotifPermissionAsked()
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun updateStep3NotificationStatus() {
        val state = RealityCheckNotifier.checkPermissionState(this)
        if (state == RealityCheckNotifier.PermissionState.ALLOWED) {
            binding.allowNotificationsButton.visibility = View.GONE
            binding.onboardingNotifStatusText.text = getString(R.string.settings_rc_perm_allowed)
            binding.onboardingNotifStatusText.setTextColor(ContextCompat.getColor(this, R.color.sl_status_ok))
        } else {
            binding.allowNotificationsButton.visibility = View.VISIBLE
            binding.onboardingNotifStatusText.text = getString(R.string.settings_rc_perm_denied)
            binding.onboardingNotifStatusText.setTextColor(ContextCompat.getColor(this, R.color.sl_status_warn))
        }
    }

    private fun openAppNotificationSettings() {
        try {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            }
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.status_settings_error, Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateStep4Message() {
        val enabled = AccessibilityStatusHelper.isServiceEnabledInSettings(this)
        val running = AccessibilityStatusHelper.isServiceRunningInManager(this) ||
            LiveDetectionState.state.value.serviceConnected
        binding.step4StatusBody.text = if (enabled && running) {
            getString(R.string.onboarding_4_ready)
        } else {
            getString(R.string.onboarding_4_pending)
        }
    }

    companion object {
        const val EXTRA_REVIEW_ONLY = "review_only"
        private const val KEY_STEP = "current_step"
    }
}
