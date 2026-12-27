package com.scrollless.ui.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.scrollless.R
import com.scrollless.database.AppDatabase
import com.scrollless.database.FocusState
import com.scrollless.databinding.ActivitySettingsBinding
import com.scrollless.detection.AccessibilityStatusHelper
import com.scrollless.detection.LiveDetectionState
import com.scrollless.focus.ChallengeProviderBridge
import com.scrollless.focus.FocusLockEngine
import com.scrollless.focus.FocusLockManager
import com.scrollless.notifications.RealityCheckStateStore
import com.scrollless.preferences.AppPreferences
import com.scrollless.preferences.UserSettings
import com.scrollless.ui.CustomThemeHelper
import com.scrollless.ui.ThemeHelper
import com.scrollless.ui.focus.FocusLockActivity
import com.scrollless.ui.onboarding.OnboardingActivity
import kotlinx.coroutines.launch

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var appPreferences: AppPreferences
    private lateinit var realityCheckStateStore: RealityCheckStateStore
    private lateinit var focusLockManager: FocusLockManager
    private var suppressListeners: Boolean = true
    private var currentSettings: UserSettings = UserSettings()
    private var currentFocusState: FocusState = FocusState()

    private val themeValues = listOf(
        AppPreferences.THEME_SYSTEM,
        AppPreferences.THEME_LIGHT,
        AppPreferences.THEME_DARK,
        AppPreferences.THEME_CUSTOM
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
        focusLockManager = FocusLockManager.getInstance(applicationContext)

        binding.backButton.setOnClickListener { finish() }

        lifecycleScope.launch {
            val s = appPreferences.getSettings()
            currentSettings = s
            val f = focusLockManager.getReconciledState()
            currentFocusState = f
            suppressListeners = true
            binding.trackingSwitch.isChecked = s.trackingEnabled
            binding.overlaySwitch.isChecked = s.overlayEnabled
            binding.focusExcludeYouTubeSwitch.isChecked = s.focusExcludeYouTube
            renderValueLabels(s)
            renderFocusLockState(f)
            CustomThemeHelper.applyIfCustom(this@SettingsActivity, s)
            suppressListeners = false
        }

        binding.trackingSwitch.setOnCheckedChangeListener { _, checked ->
            if (!suppressListeners) {
                if (!checked && currentFocusState.focusLockEnabled) {
                    // Section 17: disabling tracking while Focus Lock is enabled defers to 4:00 AM reset.
                    suppressListeners = true
                    binding.trackingSwitch.isChecked = true
                    suppressListeners = false
                    lifecycleScope.launch {
                        val updated = focusLockManager.requestDisableTrackingAtNextReset()
                        currentFocusState = updated
                        renderFocusLockState(updated)
                        AlertDialog.Builder(this@SettingsActivity)
                            .setTitle(R.string.focus_lock_tracking_deferred_title)
                            .setMessage(R.string.focus_lock_tracking_deferred)
                            .setPositiveButton(android.R.string.ok, null)
                            .show()
                    }
                    return@setOnCheckedChangeListener
                }
                currentSettings = currentSettings.copy(trackingEnabled = checked)
                lifecycleScope.launch { appPreferences.setTrackingEnabled(checked) }
            }
        }

        binding.overlaySwitch.setOnCheckedChangeListener { _, checked ->
            if (!suppressListeners) {
                currentSettings = currentSettings.copy(overlayEnabled = checked)
                lifecycleScope.launch { appPreferences.setOverlayEnabled(checked) }
            }
        }

        binding.focusExcludeYouTubeSwitch.setOnCheckedChangeListener { _, checked ->
            if (!suppressListeners) {
                currentSettings = currentSettings.copy(focusExcludeYouTube = checked)
                lifecycleScope.launch { appPreferences.setFocusExcludeYouTube(checked) }
            }
        }

        binding.focusSkipColorGamesSwitch.setOnCheckedChangeListener { _, checked ->
            if (!suppressListeners) {
                lifecycleScope.launch {
                    val updated = focusLockManager.requestSkipColorGamesChange(checked)
                    currentFocusState = updated
                    renderFocusLockState(updated)
                }
            }
        }

        binding.positionRow.setOnClickListener { showPositionPicker() }
        binding.dailyLimitRow.setOnClickListener { showDailyLimitDialog() }
        binding.inactivityRow.setOnClickListener { showInactivityDialog() }
        binding.themeRow.setOnClickListener { showThemePicker() }

        binding.focusLockSwitch.setOnCheckedChangeListener { _, checked ->
            if (suppressListeners) return@setOnCheckedChangeListener
            if (checked) {
                if (!ChallengeProviderBridge.isRealChallengeAvailable) {
                    suppressListeners = true
                    binding.focusLockSwitch.isChecked = false
                    suppressListeners = false
                    Toast.makeText(
                        this,
                        R.string.focus_lock_release_unavailable,
                        Toast.LENGTH_LONG
                    ).show()
                    return@setOnCheckedChangeListener
                }
                // Revert switch until user explicitly taps Agree in the disclosure dialog.
                suppressListeners = true
                binding.focusLockSwitch.isChecked = false
                suppressListeners = false
                showFocusLockDisclosureDialog()
            } else if (currentFocusState.focusLockEnabled) {
                // Section 17: turning Focus Lock off applies at the next 4:00 AM reset.
                suppressListeners = true
                binding.focusLockSwitch.isChecked = true
                suppressListeners = false
                lifecycleScope.launch {
                    val updated = focusLockManager.requestDisableAtNextReset()
                    currentFocusState = updated
                    renderFocusLockState(updated)
                    AlertDialog.Builder(this@SettingsActivity)
                        .setTitle(R.string.focus_lock_disable_deferred_title)
                        .setMessage(R.string.focus_lock_disable_deferred)
                        .setPositiveButton(R.string.focus_lock_disable_now_btn) { _, _ ->
                            lifecycleScope.launch {
                                val disabled = focusLockManager.withdrawConsentImmediately()
                                currentFocusState = disabled
                                suppressListeners = true
                                binding.focusLockSwitch.isChecked = false
                                suppressListeners = false
                                renderFocusLockState(disabled)
                            }
                        }
                        .setNegativeButton(R.string.focus_lock_wait_reset_btn, null)
                        .show()
                }
            }
        }

        binding.focusAllowanceRow.setOnClickListener { showFocusAllowanceDialog() }
        binding.focusCancelPendingButton.setOnClickListener {
            lifecycleScope.launch {
                val updated = focusLockManager.cancelPendingChanges()
                currentFocusState = updated
                renderFocusLockState(updated)
            }
        }
        binding.openFocusLockRow.setOnClickListener {
            startActivity(Intent(this, FocusLockActivity::class.java))
        }
        if (ChallengeProviderBridge.isDebugTestProvider) {
            binding.focusDebugTriggerButton.visibility = android.view.View.VISIBLE
            binding.focusDebugTriggerButton.setOnClickListener {
                lifecycleScope.launch {
                    val updated = ChallengeProviderBridge.triggerLockNowForDebug(applicationContext)
                    currentFocusState = updated
                    renderFocusLockState(updated)
                    Toast.makeText(
                        this@SettingsActivity,
                        "Focus Lock triggered (debug). Open Instagram, Lite, or YouTube to test.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            binding.debugNumberHuntButton.visibility = android.view.View.VISIBLE
            binding.debugNumberHuntButton.setOnClickListener {
                startActivity(
                    Intent(this, com.scrollless.puzzles.ui.PuzzleHostActivity::class.java)
                        .putExtra(com.scrollless.puzzles.ui.PuzzleHostActivity.EXTRA_DEBUG_STANDALONE, true)
                )
            }
        }
        binding.withdrawFocusConsentButton.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(R.string.focus_lock_withdraw_btn)
                .setMessage(R.string.focus_lock_withdraw_msg)
                .setPositiveButton(R.string.status_withdraw_confirm_yes) { _, _ ->
                    lifecycleScope.launch {
                        val updated = focusLockManager.withdrawConsentImmediately()
                        currentFocusState = updated
                        suppressListeners = true
                        binding.focusLockSwitch.isChecked = false
                        suppressListeners = false
                        renderFocusLockState(updated)
                    }
                }
                .setNegativeButton(R.string.status_cancel, null)
                .show()
        }

        binding.openAccessibilityButton.setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this, R.string.status_settings_error, Toast.LENGTH_SHORT).show()
            }
        }

        binding.troubleRow.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(R.string.settings_trouble_turning_on)
                .setMessage(
                    getString(R.string.status_help_restricted) +
                        "\n\n" +
                        getString(R.string.status_help_adv_protection)
                )
                .setPositiveButton(android.R.string.ok, null)
                .show()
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
                        focusLockManager.withdrawConsentImmediately()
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
                binding.permissionStatusText.setTextColor(ContextCompat.getColor(this, R.color.sl_text_secondary))
                binding.permissionStatusDot.backgroundTintList =
                    ContextCompat.getColorStateList(this, R.color.sl_status_ok)
            }
            enabled -> {
                binding.permissionStatusText.text = getString(R.string.status_service_not_connected)
                binding.permissionStatusText.setTextColor(ContextCompat.getColor(this, R.color.sl_status_warn))
                binding.permissionStatusDot.backgroundTintList =
                    ContextCompat.getColorStateList(this, R.color.sl_status_warn)
            }
            else -> {
                binding.permissionStatusText.text = getString(R.string.status_service_disabled)
                binding.permissionStatusText.setTextColor(ContextCompat.getColor(this, R.color.sl_status_warn))
                binding.permissionStatusDot.backgroundTintList =
                    ContextCompat.getColorStateList(this, R.color.sl_status_warn)
            }
        }
    }

    private fun renderValueLabels(s: UserSettings) {
        val positionLabels = arrayOf(
            getString(R.string.settings_pos_top_left),
            getString(R.string.settings_pos_top_right),
            getString(R.string.settings_pos_mid_left),
            getString(R.string.settings_pos_lower_left)
        )
        binding.positionValueText.text = positionLabels[s.overlayPosition.coerceIn(0, 3)]

        binding.dailyLimitValueText.text = if (s.dailyLimit <= 0) {
            getString(R.string.settings_daily_limit_off)
        } else {
            getString(R.string.settings_daily_limit_value, s.dailyLimit)
        }

        binding.inactivityValueText.text =
            getString(R.string.settings_inactivity_short, s.inactivityThresholdSec)

        val themeLabels = arrayOf(
            getString(R.string.settings_theme_system),
            getString(R.string.settings_theme_light),
            getString(R.string.settings_theme_dark),
            getString(R.string.settings_theme_custom)
        )
        val themeIdx = themeValues.indexOf(s.themePreference).coerceAtLeast(0)
        binding.themeValueText.text = themeLabels[themeIdx]
    }

    private fun showPositionPicker() {
        val labels = arrayOf(
            getString(R.string.settings_pos_top_left),
            getString(R.string.settings_pos_top_right),
            getString(R.string.settings_pos_mid_left),
            getString(R.string.settings_pos_lower_left)
        )
        val current = currentSettings.overlayPosition.coerceIn(0, 3)
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_overlay_position)
            .setSingleChoiceItems(labels, current) { dialog, which ->
                currentSettings = currentSettings.copy(overlayPosition = which)
                renderValueLabels(currentSettings)
                lifecycleScope.launch { appPreferences.setOverlayPosition(which) }
                dialog.dismiss()
            }
            .setNegativeButton(R.string.status_cancel, null)
            .show()
    }

    private fun showDailyLimitDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(20)
            setPadding(pad, dp(12), pad, 0)
        }
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "0"
            setText(currentSettings.dailyLimit.toString())
            setSelection(text.length)
        }
        container.addView(input)

        AlertDialog.Builder(this)
            .setTitle(R.string.settings_daily_limit_dialog_label)
            .setView(container)
            .setPositiveButton(R.string.settings_daily_limit_save) { _, _ ->
                val clamped = (input.text.toString().trim().toIntOrNull() ?: 0).coerceAtLeast(0)
                currentSettings = currentSettings.copy(dailyLimit = clamped)
                renderValueLabels(currentSettings)
                lifecycleScope.launch {
                    appPreferences.setDailyLimit(clamped)
                    Toast.makeText(
                        this@SettingsActivity,
                        R.string.settings_daily_limit_saved,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            .setNegativeButton(R.string.status_cancel, null)
            .show()
    }

    private fun showInactivityDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(20)
            setPadding(pad, dp(12), pad, dp(4))
        }
        val valueText = TextView(this).apply {
            text = getString(R.string.settings_inactivity_value_format, currentSettings.inactivityThresholdSec)
            setTextColor(ContextCompat.getColor(this@SettingsActivity, R.color.sl_accent))
            textSize = 15f
        }
        val seekBar = SeekBar(this).apply {
            max = AppPreferences.MAX_INACTIVITY_SEC - AppPreferences.MIN_INACTIVITY_SEC
            progress = (currentSettings.inactivityThresholdSec - AppPreferences.MIN_INACTIVITY_SEC)
                .coerceIn(0, max)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    valueText.text = getString(
                        R.string.settings_inactivity_value_format,
                        AppPreferences.MIN_INACTIVITY_SEC + p
                    )
                }

                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
        }
        val helpText = TextView(this).apply {
            text = getString(R.string.settings_inactivity_help)
            setTextColor(ContextCompat.getColor(this@SettingsActivity, R.color.sl_text_secondary))
            textSize = 12f
            setPadding(0, dp(8), 0, 0)
        }
        container.addView(valueText)
        container.addView(seekBar)
        container.addView(helpText)

        AlertDialog.Builder(this)
            .setTitle(R.string.settings_inactivity_label)
            .setView(container)
            .setPositiveButton(R.string.settings_daily_limit_save) { _, _ ->
                val sec = AppPreferences.MIN_INACTIVITY_SEC + seekBar.progress
                currentSettings = currentSettings.copy(inactivityThresholdSec = sec)
                renderValueLabels(currentSettings)
                lifecycleScope.launch { appPreferences.setInactivityThresholdSec(sec) }
            }
            .setNegativeButton(R.string.status_cancel, null)
            .show()
    }

    private fun showThemePicker() {
        val labels = arrayOf(
            getString(R.string.settings_theme_system),
            getString(R.string.settings_theme_light),
            getString(R.string.settings_theme_dark),
            getString(R.string.settings_theme_custom)
        )
        val current = themeValues.indexOf(currentSettings.themePreference).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_theme_label)
            .setSingleChoiceItems(labels, current) { dialog, which ->
                val chosen = themeValues.getOrElse(which) { AppPreferences.THEME_SYSTEM }
                dialog.dismiss()
                if (chosen == AppPreferences.THEME_CUSTOM) {
                    showCustomThemeDialog()
                } else {
                    currentSettings = currentSettings.copy(themePreference = chosen)
                    renderValueLabels(currentSettings)
                    lifecycleScope.launch {
                        appPreferences.setThemePreference(chosen)
                        ThemeHelper.apply(chosen)
                        recreate()
                    }
                }
            }
            .setNegativeButton(R.string.status_cancel, null)
            .show()
    }

    private fun showCustomThemeDialog() {
        var primary = currentSettings.customPrimaryColor
        var secondary = currentSettings.customSecondaryColor
        var tertiary = currentSettings.customTertiaryColor

        val presets = CustomThemeHelper.PRESET_COLORS
        val presetNames = presets.map { it.first }.toTypedArray()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(20)
            setPadding(pad, dp(12), pad, dp(4))
        }

        fun makePickerRow(label: String, initial: Int, onPicked: (Int) -> Unit): TextView {
            val row = TextView(this).apply {
                text = "$label: #${String.format("%06X", 0xFFFFFF and initial)}"
                textSize = 15f
                setPadding(dp(14), dp(14), dp(14), dp(14))
                val bg = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setColor(initial)
                    setStroke(dp(1), 0x55888888)
                }
                background = bg
                setTextColor(
                    if (androidx.core.graphics.ColorUtils.calculateLuminance(initial) > 0.5) {
                        0xFF111113.toInt()
                    } else {
                        0xFFFFFFFF.toInt()
                    }
                )
                setOnClickListener {
                    val curHex = String.format("#%06X", 0xFFFFFF and initial)
                    AlertDialog.Builder(this@SettingsActivity)
                        .setTitle("Pick $label")
                        .setItems(presetNames) { _, idx ->
                            val picked = presets[idx].second
                            onPicked(picked)
                            bg.setColor(picked)
                            setTextColor(
                                if (androidx.core.graphics.ColorUtils.calculateLuminance(picked) > 0.5) {
                                    0xFF111113.toInt()
                                } else {
                                    0xFFFFFFFF.toInt()
                                }
                            )
                            text = "$label: ${presets[idx].first} (#${String.format("%06X", 0xFFFFFF and picked)})"
                        }
                        .setNeutralButton("Enter Hex") { _, _ ->
                            val edit = EditText(this@SettingsActivity).apply { setText(curHex) }
                            AlertDialog.Builder(this@SettingsActivity)
                                .setTitle("Hex for $label")
                                .setView(edit)
                                .setPositiveButton("Apply") { _, _ ->
                                    val parsed = try {
                                        android.graphics.Color.parseColor(edit.text.toString().trim())
                                    } catch (_: Exception) {
                                        null
                                    }
                                    if (parsed != null) {
                                        onPicked(parsed)
                                        bg.setColor(parsed)
                                        setTextColor(
                                            if (androidx.core.graphics.ColorUtils.calculateLuminance(parsed) > 0.5) {
                                                0xFF111113.toInt()
                                            } else {
                                                0xFFFFFFFF.toInt()
                                            }
                                        )
                                        text = "$label: #${String.format("%06X", 0xFFFFFF and parsed)}"
                                    } else {
                                        Toast.makeText(this@SettingsActivity, "Invalid hex (use #RRGGBB)", Toast.LENGTH_SHORT).show()
                                    }
                                }
                                .setNegativeButton(R.string.status_cancel, null)
                                .show()
                        }
                        .setNegativeButton(R.string.status_cancel, null)
                        .show()
                }
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
            row.layoutParams = lp
            return row
        }

        root.addView(makePickerRow("Primary (Background)", primary) { primary = it })
        root.addView(makePickerRow("Secondary (Cards)", secondary) { secondary = it })
        root.addView(makePickerRow("Tertiary (Accent)", tertiary) { tertiary = it })

        AlertDialog.Builder(this)
            .setTitle("Custom Theme")
            .setView(root)
            .setPositiveButton("Apply") { _, _ ->
                currentSettings = currentSettings.copy(
                    themePreference = AppPreferences.THEME_CUSTOM,
                    customPrimaryColor = primary,
                    customSecondaryColor = secondary,
                    customTertiaryColor = tertiary
                )
                lifecycleScope.launch {
                    appPreferences.setCustomThemeColors(primary, secondary, tertiary)
                    ThemeHelper.apply(AppPreferences.THEME_CUSTOM, primary)
                    CustomThemeHelper.applyIfCustom(this@SettingsActivity, currentSettings)
                    renderValueLabels(currentSettings)
                }
            }
            .setNegativeButton(R.string.status_cancel, null)
            .show()
    }

    private fun renderFocusLockState(f: FocusState) {
        val available = ChallengeProviderBridge.isRealChallengeAvailable
        suppressListeners = true
        binding.focusLockSwitch.isChecked = f.focusLockEnabled && available
        binding.focusLockSwitch.isEnabled = available || f.focusLockEnabled
        binding.focusSkipColorGamesSwitch.isChecked = f.pendingSkipColorGames ?: f.skipColorGamesEffective
        suppressListeners = false

        binding.focusLockSubtitleText.text = when {
            !available -> getString(R.string.focus_lock_release_unavailable)
            f.overlayFallbackActive -> getString(R.string.focus_lock_fallback_warning)
            f.clockUnverified -> getString(R.string.focus_lock_clock_unverified)
            else -> getString(R.string.focus_lock_setting_subtitle)
        }

        val allowanceMin = (f.configuredAllowance / 60_000L).toInt()
        binding.focusAllowanceValueText.text = getString(R.string.focus_lock_allowance_value, allowanceMin)

        val pendingParts = mutableListOf<String>()
        f.pendingAllowance?.let {
            pendingParts.add("Allowance ${(it / 60_000L)} min")
        }
        if (f.pendingEnabledState == false) {
            pendingParts.add("Turn Focus Lock off")
        }
        if (f.pendingTrackingState == false) {
            pendingParts.add("Turn tracking off")
        }
        f.pendingSkipColorGames?.let {
            pendingParts.add(if (it) "Skip colour games" else "Include colour games")
        }
        if (pendingParts.isNotEmpty()) {
            binding.focusPendingText.text = getString(
                R.string.focus_lock_pending_format,
                pendingParts.joinToString(", ")
            )
            binding.focusPendingContainer.visibility = android.view.View.VISIBLE
        } else {
            binding.focusPendingContainer.visibility = android.view.View.GONE
        }

        binding.openFocusLockRow.visibility =
            if (f.focusLockEnabled) android.view.View.VISIBLE else android.view.View.GONE
        binding.withdrawFocusConsentButton.visibility =
            if (f.focusLockEnabled || f.consentVersion > 0) android.view.View.VISIBLE else android.view.View.GONE
    }

    private fun showFocusLockDisclosureDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.focus_lock_disclosure_title)
            .setMessage(R.string.focus_lock_disclosure_body)
            .setPositiveButton(R.string.disclosure_btn_agree) { _, _ ->
                lifecycleScope.launch {
                    val updated = focusLockManager.enableWithConsent()
                    currentFocusState = updated
                    renderFocusLockState(updated)
                }
            }
            .setNegativeButton(R.string.disclosure_btn_not_now, null)
            .show()
    }

    private fun showFocusAllowanceDialog() {
        val currentMin = (currentFocusState.configuredAllowance / 60_000L).toInt()
        val steps = (FocusState.MIN_ALLOWANCE_MINUTES..FocusState.MAX_ALLOWANCE_MINUTES step FocusState.ALLOWANCE_STEP_MINUTES)
            .toList()
        val labels = steps.map { getString(R.string.focus_lock_allowance_value, it) }.toTypedArray()
        val selectedIdx = steps.indexOf(currentMin).coerceAtLeast(0)

        AlertDialog.Builder(this)
            .setTitle(R.string.focus_lock_allowance_label)
            .setSingleChoiceItems(labels, selectedIdx) { dialog, which ->
                val chosenMin = steps[which]
                lifecycleScope.launch {
                    val updated = focusLockManager.requestAllowanceChange(chosenMin)
                    currentFocusState = updated
                    renderFocusLockState(updated)
                }
                dialog.dismiss()
            }
            .setNegativeButton(R.string.status_cancel, null)
            .show()
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics
    ).toInt()
}