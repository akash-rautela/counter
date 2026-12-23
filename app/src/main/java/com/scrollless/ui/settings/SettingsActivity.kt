package com.scrollless.ui.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.scrollless.R
import com.scrollless.database.AppDatabase
import com.scrollless.databinding.ActivitySettingsBinding
import com.scrollless.detection.AccessibilityStatusHelper
import com.scrollless.detection.LiveDetectionState
import com.scrollless.notifications.RealityCheckStateStore
import com.scrollless.preferences.AppPreferences
import com.scrollless.ui.ThemeHelper
import com.scrollless.ui.onboarding.OnboardingActivity
import kotlinx.coroutines.launch

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var appPreferences: AppPreferences
    private lateinit var realityCheckStateStore: RealityCheckStateStore
    private var suppressListeners: Boolean = true

    private val themeValues = listOf(
        AppPreferences.THEME_SYSTEM,
        AppPreferences.THEME_LIGHT,
        AppPreferences.THEME_DARK
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        appPreferences = AppPreferences(applicationContext)
        realityCheckStateStore = RealityCheckStateStore(applicationContext)

        binding.backButton.setOnClickListener { finish() }

        val positionLabels = listOf(
            getString(R.string.settings_pos_top_left),
            getString(R.string.settings_pos_top_right),
            getString(R.string.settings_pos_mid_left),
            getString(R.string.settings_pos_lower_left)
        )
        binding.positionSpinner.adapter =
            ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, positionLabels)

        val themeLabels = listOf(
            getString(R.string.settings_theme_system),
            getString(R.string.settings_theme_light),
            getString(R.string.settings_theme_dark)
        )
        binding.themeSpinner.adapter =
            ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, themeLabels)

        lifecycleScope.launch {
            val s = appPreferences.getSettings()
            suppressListeners = true
            binding.trackingSwitch.isChecked = s.trackingEnabled
            binding.overlaySwitch.isChecked = s.overlayEnabled
            binding.positionSpinner.setSelection(s.overlayPosition.coerceIn(0, 3))
            binding.dailyLimitInput.setText(s.dailyLimit.toString())
            val progress = (s.inactivityThresholdSec - AppPreferences.MIN_INACTIVITY_SEC)
                .coerceIn(0, AppPreferences.MAX_INACTIVITY_SEC - AppPreferences.MIN_INACTIVITY_SEC)
            binding.inactivitySeekBar.progress = progress
            binding.inactivityValueText.text =
                getString(R.string.settings_inactivity_value_format, s.inactivityThresholdSec)

            val themeIdx = themeValues.indexOf(s.themePreference).coerceAtLeast(0)
            binding.themeSpinner.setSelection(themeIdx)
            suppressListeners = false
        }

        binding.trackingSwitch.setOnCheckedChangeListener { _, checked ->
            if (!suppressListeners) {
                lifecycleScope.launch { appPreferences.setTrackingEnabled(checked) }
            }
        }

        binding.overlaySwitch.setOnCheckedChangeListener { _, checked ->
            if (!suppressListeners) {
                lifecycleScope.launch { appPreferences.setOverlayEnabled(checked) }
            }
        }

        binding.positionSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (!suppressListeners) {
                    lifecycleScope.launch { appPreferences.setOverlayPosition(position) }
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        binding.saveLimitButton.setOnClickListener {
            val parsed = binding.dailyLimitInput.text.toString().trim().toIntOrNull() ?: 0
            val clamped = parsed.coerceAtLeast(0)
            binding.dailyLimitInput.setText(clamped.toString())
            lifecycleScope.launch {
                appPreferences.setDailyLimit(clamped)
                Toast.makeText(this@SettingsActivity, R.string.settings_daily_limit_saved, Toast.LENGTH_SHORT).show()
            }
        }

        binding.inactivitySeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val seconds = AppPreferences.MIN_INACTIVITY_SEC + progress
                binding.inactivityValueText.text =
                    getString(R.string.settings_inactivity_value_format, seconds)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                val seconds = AppPreferences.MIN_INACTIVITY_SEC + (seekBar?.progress ?: 15)
                lifecycleScope.launch { appPreferences.setInactivityThresholdSec(seconds) }
            }
        })

        binding.themeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (!suppressListeners) {
                    val chosen = themeValues.getOrElse(position) { AppPreferences.THEME_SYSTEM }
                    lifecycleScope.launch {
                        appPreferences.setThemePreference(chosen)
                        ThemeHelper.apply(chosen)
                    }
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        binding.openAccessibilityButton.setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this, R.string.status_settings_error, Toast.LENGTH_SHORT).show()
            }
        }

        binding.privacyInfoButton.setOnClickListener {
            startActivity(
                Intent(this, OnboardingActivity::class.java)
                    .putExtra(OnboardingActivity.EXTRA_REVIEW_ONLY, true)
            )
        }

        binding.termsButton.setOnClickListener {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.settings_terms_url)))
            try {
                startActivity(intent)
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this, R.string.settings_terms_error, Toast.LENGTH_SHORT).show()
            }
        }

        binding.clearHistoryButton.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(R.string.settings_clear_title)
                .setMessage(R.string.settings_clear_message)
                .setPositiveButton(R.string.settings_clear_confirm) { _, _ ->
                    lifecycleScope.launch {
                        AppDatabase.getInstance(applicationContext).statsDao().clearAll()
                        // Section 7: Clear history also clears Reality Check state, keeping the setting.
                        realityCheckStateStore.clearState()
                        Toast.makeText(this@SettingsActivity, R.string.settings_cleared, Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton(R.string.status_cancel, null)
                .show()
        }

        binding.withdrawConsentButton.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(R.string.status_withdraw_confirm_title)
                .setMessage(R.string.status_withdraw_confirm_message)
                .setPositiveButton(R.string.status_withdraw_confirm_yes) { _, _ ->
                    lifecycleScope.launch {
                        appPreferences.withdrawConsent()
                        val intent = Intent(this@SettingsActivity, OnboardingActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                        startActivity(intent)
                        finish()
                    }
                }
                .setNegativeButton(R.string.status_cancel, null)
                .show()
        }
    }

    override fun onResume() {
        super.onResume()
        val enabled = AccessibilityStatusHelper.isServiceEnabledInSettings(this)
        val running = AccessibilityStatusHelper.isServiceRunningInManager(this) ||
            LiveDetectionState.state.value.serviceConnected
        when {
            enabled && running -> {
                binding.permissionStatusText.text = getString(R.string.status_service_connected)
                binding.permissionStatusText.setTextColor(ContextCompat.getColor(this, R.color.sl_status_ok))
            }
            enabled -> {
                binding.permissionStatusText.text = getString(R.string.status_service_not_connected)
                binding.permissionStatusText.setTextColor(ContextCompat.getColor(this, R.color.sl_status_warn))
            }
            else -> {
                binding.permissionStatusText.text = getString(R.string.status_service_disabled)
                binding.permissionStatusText.setTextColor(ContextCompat.getColor(this, R.color.sl_status_warn))
            }
        }
    }
}
