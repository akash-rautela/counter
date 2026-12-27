package com.scrollless.ui.dashboard

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.scrollless.R
import com.scrollless.analytics.AnalyticsManager
import com.scrollless.database.AppDatabase
import com.scrollless.database.DailyStats
import com.scrollless.databinding.ActivityDashboardBinding
import com.scrollless.debug.InspectorBridge
import com.scrollless.detection.AccessibilityStatusHelper
import com.scrollless.detection.InstagramVersionHelper
import com.scrollless.detection.LiveDetectionState
import com.scrollless.focus.FocusLockManager
import com.scrollless.focus.FocusLockState
import com.scrollless.database.FocusState
import com.scrollless.notifications.RealityCheckEngine
import com.scrollless.notifications.RealityCheckNotifier
import com.scrollless.preferences.AppPreferences
import com.scrollless.preferences.UserSettings
import com.scrollless.ui.CustomThemeHelper
import com.scrollless.ui.Formatters
import com.scrollless.ui.history.HistoryActivity
import com.scrollless.ui.onboarding.OnboardingActivity
import com.scrollless.ui.settings.SettingsActivity
import com.scrollless.ui.views.BonesMood
import com.scrollless.ui.views.BonesPose
import kotlin.random.Random
import kotlinx.coroutines.launch
import java.time.LocalDate

class DashboardActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDashboardBinding
    private lateinit var appPreferences: AppPreferences
    private lateinit var statsDao: com.scrollless.database.StatsDao

    private var currentSettings: UserSettings = UserSettings()
    private var todayStats: DailyStats = DailyStats(date = LocalDate.now().toString())
    private var suppressRcSwitchListener: Boolean = false
    private var autoPromptedNotifOnOpen: Boolean = false
    private var bonesPoseSelected: Boolean = false
    private var sessionBonesPose: BonesPose? = null
    private var sessionBonesBubble: String? = null

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            Toast.makeText(this, R.string.settings_rc_perm_denied_toast, Toast.LENGTH_LONG).show()
        }
        refreshRealityCheckPermissionStatus()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDashboardBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        appPreferences = AppPreferences(applicationContext)
        statsDao = AppDatabase.getInstance(applicationContext).statsDao()
        RealityCheckNotifier.ensureChannel(this)

        if (savedInstanceState != null) {
            sessionBonesPose = savedInstanceState.getString(KEY_BONES_POSE)
                ?.let { name -> BonesPose.entries.firstOrNull { it.name == name } }
            sessionBonesBubble = savedInstanceState.getString(KEY_BONES_BUBBLE)
            if (sessionBonesPose != null) {
                bonesPoseSelected = true
                applyBigBonesPoseAndBubble(sessionBonesPose!!, sessionBonesBubble)
            }
        }

        binding.settingsButton.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        binding.historyButton.setOnClickListener {
            startActivity(Intent(this, HistoryActivity::class.java))
        }

        binding.fixServiceButton.setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this, R.string.status_settings_error, Toast.LENGTH_SHORT).show()
            }
        }

        binding.realityChecksSwitch.setOnCheckedChangeListener { _, checked ->
            if (suppressRcSwitchListener) return@setOnCheckedChangeListener
            lifecycleScope.launch {
                appPreferences.setRealityChecksEnabled(checked)
            }
            if (checked) {
                val permState = RealityCheckNotifier.checkPermissionState(this)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    permState == RealityCheckNotifier.PermissionState.PERMISSION_DENIED &&
                    !currentSettings.notifPermissionAsked
                ) {
                    showNotificationExplanationDialog()
                }
            }
            refreshRealityCheckPermissionStatus()
        }

        binding.rcNotificationActionButton.setOnClickListener {
            val permState = RealityCheckNotifier.checkPermissionState(this)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                permState == RealityCheckNotifier.PermissionState.PERMISSION_DENIED &&
                !currentSettings.notifPermissionAsked
            ) {
                showNotificationExplanationDialog()
            } else {
                openAppNotificationSettings()
            }
        }

        if (InspectorBridge.isAvailable) {
            binding.openInspectorButton.visibility = View.VISIBLE
            binding.openInspectorButton.text = InspectorBridge.getButtonLabel(this)
            binding.openInspectorButton.setOnClickListener {
                InspectorBridge.openInspectorScreen(this)
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    appPreferences.settingsFlow.collect { settings ->
                        if (!settings.hasConsent) {
                            startActivity(Intent(this@DashboardActivity, OnboardingActivity::class.java))
                            finish()
                            return@collect
                        }
                        currentSettings = settings
                        CustomThemeHelper.applyIfCustom(this@DashboardActivity, settings)
                        initBigBonesPoseOnce(settings)
                        suppressRcSwitchListener = true
                        binding.realityChecksSwitch.isChecked = settings.realityChecksEnabled
                        suppressRcSwitchListener = false
                        binding.trackingPausedBanner.visibility =
                            if (settings.trackingEnabled) View.GONE else View.VISIBLE
                        renderTodayAndLimit()
                        refreshRealityCheckPermissionStatus()
                        maybePromptNotificationPermissionOnOpen(settings)
                    }
                }
                launch {
                    FocusLockManager.getInstance(applicationContext).observeState().collect { fState ->
                        val lowRemaining = fState.focusLockEnabled &&
                            (FocusLockState.fromName(fState.currentState).isInstagramLocked ||
                                (fState.configuredAllowance - fState.activeTimeUsed) <= FocusState.WARNING_THRESHOLD_MS)
                        binding.dashboardBonesView.setMood(
                            if (lowRemaining) BonesMood.TIRED else BonesMood.CALM
                        )
                    }
                }
                launch {
                    val today = LocalDate.now()
                    val from = today.minusDays(6).toString()
                    val to = today.toString()
                    statsDao.observeRange(from, to).collect { rows ->
                        val nowToday = LocalDate.now()
                        todayStats = rows.firstOrNull { it.date == nowToday.toString() }
                            ?: DailyStats(date = nowToday.toString())
                        renderTodayAndLimit()
                        val install = parseInstallDate(currentSettings.installDate, nowToday)
                        val summary = AnalyticsManager.summarizePeriod(
                            records = rows,
                            today = nowToday,
                            installDate = install,
                            periodDays = 7
                        )
                        binding.sevenDayChart.setData(summary.dailySeries)
                        renderPositiveReinforcement(rows, nowToday)
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_BONES_POSE, sessionBonesPose?.name)
        outState.putString(KEY_BONES_BUBBLE, sessionBonesBubble)
    }

    private fun initBigBonesPoseOnce(settings: UserSettings) {
        if (bonesPoseSelected) return
        bonesPoseSelected = true
        val visitCount = settings.bonesVisitCount + 1
        val chosen = if (visitCount == 1) {
            BonesPose.WAVE
        } else {
            val allPoses = listOf(BonesPose.WAVE, BonesPose.SIT, BonesPose.LIE, BonesPose.SLEEP)
            val prev = BonesPose.entries.firstOrNull { it.name == settings.bonesLastPose }
            val pool = allPoses.filter { it != prev }.ifEmpty { allPoses }
            pool[Random.Default.nextInt(pool.size)]
        }
        val bubble = when {
            chosen == BonesPose.SLEEP -> null
            visitCount <= 3 -> getString(R.string.bones_hi_full)
            Random.Default.nextBoolean() -> getString(R.string.bones_hi_short)
            else -> null
        }
        sessionBonesPose = chosen
        sessionBonesBubble = bubble
        applyBigBonesPoseAndBubble(chosen, bubble)
        lifecycleScope.launch {
            appPreferences.saveBonesVisitState(chosen.name, visitCount)
        }
    }

    private fun applyBigBonesPoseAndBubble(pose: BonesPose, bubbleText: String?) {
        binding.dashboardBonesView.setPose(pose)
        if (!bubbleText.isNullOrBlank()) {
            binding.bonesSpeechBubble.text = bubbleText
            binding.bonesSpeechBubble.visibility = View.VISIBLE
        } else {
            binding.bonesSpeechBubble.visibility = View.GONE
        }
    }

    override fun onResume() {
        super.onResume()
        refreshServiceAndInstagramStatus()
        refreshRealityCheckPermissionStatus()
    }

    private fun maybePromptNotificationPermissionOnOpen(settings: UserSettings) {
        if (autoPromptedNotifOnOpen) return
        if (!settings.realityChecksEnabled || settings.notifPermissionAsked) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val permState = RealityCheckNotifier.checkPermissionState(this)
        if (permState != RealityCheckNotifier.PermissionState.PERMISSION_DENIED) return

        autoPromptedNotifOnOpen = true
        lifecycleScope.launch {
            appPreferences.markNotifPermissionAsked()
        }
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun showNotificationExplanationDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_rc_perm_dialog_title)
            .setMessage(R.string.settings_rc_perm_dialog_message)
            .setPositiveButton(R.string.settings_rc_perm_dialog_continue) { _, _ ->
                lifecycleScope.launch {
                    appPreferences.markNotifPermissionAsked()
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            .setNegativeButton(R.string.status_cancel, null)
            .show()
    }

    private fun refreshRealityCheckPermissionStatus() {
        if (!currentSettings.realityChecksEnabled) {
            binding.rcPermissionStatusText.visibility = View.GONE
            binding.rcNotificationActionButton.visibility = View.GONE
            return
        }

        binding.rcPermissionStatusText.visibility = View.VISIBLE
        val state = RealityCheckNotifier.checkPermissionState(this)
        when (state) {
            RealityCheckNotifier.PermissionState.ALLOWED -> {
                binding.rcPermissionStatusText.visibility = View.GONE
                binding.rcNotificationActionButton.visibility = View.GONE
            }
            RealityCheckNotifier.PermissionState.PERMISSION_DENIED -> {
                binding.rcPermissionStatusText.text = getString(R.string.settings_rc_perm_denied)
                binding.rcPermissionStatusText.setTextColor(ContextCompat.getColor(this, R.color.sl_status_warn))
                binding.rcNotificationActionButton.visibility = View.VISIBLE
                binding.rcNotificationActionButton.text = if (!currentSettings.notifPermissionAsked) {
                    getString(R.string.settings_rc_allow_notif)
                } else {
                    getString(R.string.settings_rc_open_notif_settings)
                }
            }
            RealityCheckNotifier.PermissionState.NOTIFICATIONS_DISABLED -> {
                binding.rcPermissionStatusText.text = getString(R.string.settings_rc_perm_disabled)
                binding.rcPermissionStatusText.setTextColor(ContextCompat.getColor(this, R.color.sl_status_warn))
                binding.rcNotificationActionButton.visibility = View.VISIBLE
                binding.rcNotificationActionButton.text = getString(R.string.settings_rc_open_notif_settings)
            }
            RealityCheckNotifier.PermissionState.CHANNEL_BLOCKED -> {
                binding.rcPermissionStatusText.text = getString(R.string.settings_rc_perm_channel_blocked)
                binding.rcPermissionStatusText.setTextColor(ContextCompat.getColor(this, R.color.sl_status_warn))
                binding.rcNotificationActionButton.visibility = View.VISIBLE
                binding.rcNotificationActionButton.text = getString(R.string.settings_rc_open_notif_settings)
            }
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

    private fun refreshServiceAndInstagramStatus() {
        val enabled = AccessibilityStatusHelper.isServiceEnabledInSettings(this)
        val running = AccessibilityStatusHelper.isServiceRunningInManager(this) ||
            LiveDetectionState.state.value.serviceConnected

        when {
            enabled && running -> {
                binding.serviceStatusText.text = getString(R.string.dashboard_tracking_apps_ready)
                binding.serviceStatusText.setTextColor(ContextCompat.getColor(this, R.color.sl_text_secondary))
                binding.serviceStatusDot.backgroundTintList =
                    ContextCompat.getColorStateList(this, R.color.sl_status_ok)
                binding.serviceStatusCard.visibility = View.GONE
                binding.fixServiceButton.visibility = View.GONE
            }
            enabled -> {
                binding.serviceStatusText.text = getString(R.string.status_service_not_connected)
                binding.serviceStatusText.setTextColor(ContextCompat.getColor(this, R.color.sl_status_warn))
                binding.serviceStatusDot.backgroundTintList =
                    ContextCompat.getColorStateList(this, R.color.sl_status_warn)
                binding.serviceStatusCard.visibility = View.VISIBLE
                binding.fixServiceButton.visibility = View.VISIBLE
            }
            else -> {
                binding.serviceStatusText.text = getString(R.string.status_service_disabled)
                binding.serviceStatusText.setTextColor(ContextCompat.getColor(this, R.color.sl_status_warn))
                binding.serviceStatusDot.backgroundTintList =
                    ContextCompat.getColorStateList(this, R.color.sl_status_warn)
                binding.serviceStatusCard.visibility = View.VISIBLE
                binding.fixServiceButton.visibility = View.VISIBLE
            }
        }

        val igInfo = InstagramVersionHelper.getInstalledVersion(this)
        val liteInfo = InstagramVersionHelper.getInstalledLiteVersion(this)
        val ytInfo = InstagramVersionHelper.getInstalledYouTubeVersion(this)
        val lines = mutableListOf<String>()

        if (igInfo.isInstalled) {
            val ver = getString(
                R.string.status_instagram_format,
                igInfo.versionName ?: "unknown",
                igInfo.versionCode?.toString() ?: "?"
            )
            val badge = if (igInfo.isTested) {
                getString(R.string.status_instagram_tested)
            } else {
                getString(R.string.status_instagram_untested)
            }
            lines.add("$ver · $badge")
        }

        if (liteInfo.isInstalled) {
            val ver = "Instagram Lite ${liteInfo.versionName ?: "unknown"} (${liteInfo.versionCode ?: "?"})"
            val badge = if (liteInfo.isTested) {
                getString(R.string.status_instagram_tested)
            } else {
                "Reels v543 layout active; remaining screens pending verification"
            }
            lines.add("$ver · $badge")
        }

        if (ytInfo.isInstalled) {
            val ver = "YouTube ${ytInfo.versionName ?: "unknown"} (${ytInfo.versionCode ?: "?"})"
            val badge = if (ytInfo.isTested) {
                getString(R.string.status_instagram_tested)
            } else {
                "Shorts v21.50 layout active; remaining screens pending verification"
            }
            lines.add("$ver · $badge")
        }

        binding.instagramVersionText.text = if (lines.isEmpty()) {
            getString(R.string.status_instagram_not_installed)
        } else {
            lines.joinToString("\n")
        }
    }

    private fun renderTodayAndLimit() {
        binding.todayReelsCount.text = todayStats.reelsCount.toString()
        binding.todayActiveTime.text = Formatters.formatDuration(todayStats.activeDurationMs)
        binding.todaySessionTime.text = Formatters.formatDuration(todayStats.sessionDurationMs)
        binding.todaySessionCount.text = todayStats.sessionCount.toString()

        val hasActivity = todayStats.reelsCount > 0 || todayStats.sessionDurationMs > 0L
        binding.emptyStateText.visibility = if (hasActivity) View.GONE else View.VISIBLE

        val limit = currentSettings.dailyLimit
        if (limit <= 0) {
            binding.todayReelsSuffix.text = getString(R.string.dashboard_reels_unit)
            binding.limitSection.visibility = View.GONE
            binding.limitProgressRing.visibility = View.GONE
        } else {
            val pct = ((todayStats.reelsCount.toFloat() / limit.toFloat()) * 100f)
                .toInt()
                .coerceIn(0, 100)
            val reached = todayStats.reelsCount >= limit
            binding.todayReelsSuffix.text = getString(R.string.dashboard_of_limit_format, limit)
            binding.limitSection.visibility = View.VISIBLE
            binding.limitProgressRing.visibility = View.VISIBLE
            binding.limitProgressRing.setProgress(pct, limitReached = reached)
            binding.limitProgressBar.progress = pct
            binding.limitProgressBar.progressTintList = ContextCompat.getColorStateList(
                this,
                if (reached) R.color.sl_danger else R.color.sl_accent
            )
            if (reached) {
                binding.limitStatusText.text = getString(
                    R.string.dashboard_limit_over_format,
                    todayStats.reelsCount,
                    limit
                )
                binding.limitStatusText.setTextColor(ContextCompat.getColor(this, R.color.sl_danger))
            } else {
                val leftCount = (limit - todayStats.reelsCount).coerceAtLeast(0)
                val remainingPct = (100 - pct).coerceIn(0, 100)
                binding.limitStatusText.text = getString(
                    R.string.dashboard_limit_remaining_format,
                    leftCount,
                    remainingPct
                )
                binding.limitStatusText.setTextColor(ContextCompat.getColor(this, R.color.sl_text_secondary))
            }
        }
    }

    private fun renderPositiveReinforcement(rows: List<DailyStats>, today: LocalDate) {
        val yesterday = rows.firstOrNull { it.date == today.minusDays(1).toString() }
        val dayBefore = rows.firstOrNull { it.date == today.minusDays(2).toString() }
        val shouldShow = RealityCheckEngine.shouldShowPositiveReinforcement(
            yesterdayReels = yesterday?.reelsCount,
            yesterdaySessionMs = yesterday?.sessionDurationMs ?: 0L,
            dayBeforeReels = dayBefore?.reelsCount,
            dayBeforeSessionMs = dayBefore?.sessionDurationMs ?: 0L
        )
        if (shouldShow) {
            val msgRes = if (today.dayOfYear % 2 == 0) R.string.rc_positive_1 else R.string.rc_positive_2
            binding.positiveReinforcementBanner.text = getString(msgRes)
            binding.positiveReinforcementBanner.visibility = View.VISIBLE
        } else {
            binding.positiveReinforcementBanner.visibility = View.GONE
        }
    }

    private fun parseInstallDate(raw: String, fallback: LocalDate): LocalDate {
        return try {
            if (raw.isBlank()) fallback else LocalDate.parse(raw)
        } catch (_: Exception) {
            fallback
        }
    }

    companion object {
        private const val KEY_BONES_POSE = "dashboard_bones_pose"
        private const val KEY_BONES_BUBBLE = "dashboard_bones_bubble"
    }
}
