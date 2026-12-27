package com.scrollless.ui.focus

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
import com.scrollless.database.FocusState
import com.scrollless.databinding.ActivityFocusLockBinding
import com.scrollless.focus.ChallengeOutcome
import com.scrollless.focus.ChallengeProviderBridge
import com.scrollless.focus.FocusLockEngine
import com.scrollless.focus.FocusLockManager
import com.scrollless.focus.FocusLockState
import com.scrollless.preferences.AppPreferences
import com.scrollless.puzzles.core.PuzzleGame
import com.scrollless.puzzles.core.PuzzleManager
import com.scrollless.puzzles.core.PuzzleOutcome
import com.scrollless.puzzles.ui.PuzzleHostActivity
import com.scrollless.tracking.SystemClockProvider
import com.scrollless.ui.CustomThemeHelper
import com.scrollless.ui.Formatters
import com.scrollless.ui.settings.SettingsActivity
import com.scrollless.ui.views.BonesMood
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Native ScrollLess Focus Lock screen.
 * Handles:
 * - Locked state view (including after the Home safety fallback).
 * - Unlocked confirmation ("Instagram is available again." + "Open Instagram").
 * - Puzzle challenge trigger via [ChallengeProviderBridge].
 * - Progressive cooldown live countdown while this screen is open (stops on pause).
 * - Emergency access confirmation dialog.
 */
class FocusLockActivity : AppCompatActivity() {

    private lateinit var binding: ActivityFocusLockBinding
    private lateinit var focusLockManager: FocusLockManager
    private lateinit var appPreferences: AppPreferences
    private val clock = SystemClockProvider()
    private val uiHandler = Handler(Looper.getMainLooper())
    private val timeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())

    private var currentState: FocusState = FocusState()
    private var initialActionHandled: Boolean = false
    private var targetPackage: String? = null
    private var excludeYouTube: Boolean = false
    private var pendingAttemptId: String? = null
    private var droopPlayed: Boolean = false
    private var navigatingHome: Boolean = false

    private val puzzleLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val fallbackId = pendingAttemptId
        pendingAttemptId = null
        val data = res.data
        val attemptId = data?.getStringExtra(PuzzleHostActivity.EXTRA_RESULT_ATTEMPT_ID)
            ?: fallbackId
            ?: return@registerForActivityResult
        val rawOutcome = data?.getStringExtra(PuzzleHostActivity.EXTRA_RESULT_OUTCOME)
        val outcome = when (PuzzleOutcome.entries.firstOrNull { it.name == rawOutcome }) {
            PuzzleOutcome.SUCCESS -> ChallengeOutcome.SUCCESS
            PuzzleOutcome.FAILURE -> ChallengeOutcome.FAILURE
            PuzzleOutcome.CANCELLED_USER_LEFT -> ChallengeOutcome.CANCELLED_USER_LEFT
            PuzzleOutcome.CANCELLED_INTERRUPTED -> ChallengeOutcome.CANCELLED_INTERRUPTED
            null -> ChallengeOutcome.CANCELLED_INTERRUPTED
        }
        lifecycleScope.launch {
            val updated = focusLockManager.onChallengeResult(attemptId, outcome)
            render(updated)
        }
    }

    private val cooldownTickRunnable: Runnable = object : Runnable {
        override fun run() {
            val self = this
            if (FocusLockState.fromName(currentState.currentState) == FocusLockState.PUZZLE_COOLDOWN) {
                lifecycleScope.launch {
                    val refreshed = focusLockManager.getReconciledState()
                    render(refreshed)
                    if (FocusLockState.fromName(refreshed.currentState) == FocusLockState.PUZZLE_COOLDOWN) {
                        uiHandler.postDelayed(self, 1_000L)
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFocusLockBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        focusLockManager = FocusLockManager.getInstance(applicationContext)
        appPreferences = AppPreferences(applicationContext)
        targetPackage = intent?.getStringExtra(EXTRA_TARGET_PACKAGE)
        pendingAttemptId = savedInstanceState?.getString(KEY_PENDING_ATTEMPT_ID)
        droopPlayed = savedInstanceState?.getBoolean(KEY_DROOP_PLAYED, false) == true

        binding.settingsLinkButton.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        binding.earnButton.setOnClickListener {
            launchPuzzleIfEligible()
        }

        binding.emergencyButton.setOnClickListener {
            showEmergencyConfirmationDialog()
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                val settings = appPreferences.getSettings()
                CustomThemeHelper.applyIfCustom(this@FocusLockActivity, settings)
                excludeYouTube = settings.focusExcludeYouTube
                var reconciled = focusLockManager.getReconciledState()
                // If an earlier puzzle attempt was orphaned by unexpected process death while
                // we are NOT currently waiting for puzzleLauncher, close it as INTERRUPTED
                // (zero failure penalty, preserves saved draw).
                if (pendingAttemptId == null && reconciled.activeAttemptId != null) {
                    reconciled = focusLockManager.onChallengeResult(
                        reconciled.activeAttemptId!!,
                        ChallengeOutcome.CANCELLED_INTERRUPTED
                    )
                }
                render(reconciled)
                maybeHandleIntentAction(reconciled)
                focusLockManager.observeState().collect { state ->
                    excludeYouTube = appPreferences.getSettings().focusExcludeYouTube
                    render(state)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        uiHandler.removeCallbacks(cooldownTickRunnable)
        lifecycleScope.launch {
            val refreshed = focusLockManager.getReconciledState()
            render(refreshed)
            if (FocusLockState.fromName(refreshed.currentState) == FocusLockState.PUZZLE_COOLDOWN) {
                uiHandler.postDelayed(cooldownTickRunnable, 1_000L)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(EXTRA_TARGET_PACKAGE)?.let { targetPackage = it }
        initialActionHandled = false
        maybeHandleIntentAction(currentState)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_PENDING_ATTEMPT_ID, pendingAttemptId)
        outState.putBoolean(KEY_DROOP_PLAYED, droopPlayed)
    }

    override fun onPause() {
        uiHandler.removeCallbacks(cooldownTickRunnable)
        super.onPause()
    }

    private fun maybeHandleIntentAction(state: FocusState) {
        if (initialActionHandled) return
        initialActionHandled = true
        when (intent?.getStringExtra(EXTRA_ACTION)) {
            ACTION_START_PUZZLE -> {
                if (FocusLockEngine.canStartPuzzle(state, clock.elapsedRealtimeMs()) &&
                    ChallengeProviderBridge.isRealChallengeAvailable
                ) {
                    launchPuzzleIfEligible()
                }
            }
            ACTION_REQUEST_EMERGENCY -> {
                if (!state.emergencyUsed) {
                    showEmergencyConfirmationDialog()
                }
            }
        }
    }

    private fun render(state: FocusState) {
        currentState = state
        val stateEnum = FocusLockState.fromName(state.currentState)
        val zone = ZoneId.systemDefault()
        val nextResetWall = FocusLockEngine.computeNextResetWallMs(clock.wallClockMs(), zone)
        val nextResetStr = Instant.ofEpochMilli(nextResetWall).atZone(zone).format(timeFormatter)

        binding.nextResetText.text = getString(R.string.focus_lock_next_reset_format, nextResetStr)

        val puzzlesLeft = (FocusState.MAX_PUZZLE_UNLOCKS_PER_CYCLE - state.puzzleUnlocksUsed)
            .coerceAtLeast(0)
        val savedGameEnum = PuzzleGame.entries.firstOrNull { it.name == state.savedGame }
        binding.puzzlesLeftText.text = getString(
            R.string.focus_lock_puzzles_left_format,
            puzzlesLeft,
            FocusState.MAX_PUZZLE_UNLOCKS_PER_CYCLE
        )
        binding.emergencyAvailabilityText.text = if (state.emergencyUsed) {
            getString(R.string.focus_lock_emergency_used)
        } else {
            getString(R.string.focus_lock_emergency_available)
        }

        // Honest warnings (fallback / unverified clock).
        val warnings = mutableListOf<String>()
        if (state.overlayFallbackActive) warnings.add(getString(R.string.focus_lock_fallback_warning))
        if (state.clockUnverified) warnings.add(getString(R.string.focus_lock_clock_unverified))
        if (warnings.isNotEmpty()) {
            binding.lockWarningBanner.text = warnings.joinToString("\n")
            binding.lockWarningBanner.visibility = View.VISIBLE
        } else {
            binding.lockWarningBanner.visibility = View.GONE
        }

        when {
            stateEnum == FocusLockState.TEMPORARY_UNLOCK || stateEnum == FocusLockState.EMERGENCY_UNLOCK -> {
                val budget = if (stateEnum == FocusLockState.TEMPORARY_UNLOCK) {
                    state.puzzleBudgetRemaining
                } else {
                    state.emergencyBudgetRemaining
                }
                binding.lockTitleText.text = getString(R.string.focus_lock_unlocked_title)
                binding.lockDescText.text = getString(
                    R.string.focus_lock_unlocked_desc,
                    Formatters.formatDuration(budget)
                )
                binding.lockStatusText.visibility = View.GONE
                binding.cooldownText.visibility = View.GONE
                binding.primaryActionButton.text = getString(
                    R.string.focus_lock_btn_open_app_format,
                    FocusLockEngine.displayNameForPackage(resolveLaunchPackage())
                )
                binding.primaryActionButton.setOnClickListener { openTargetApp() }
                binding.focusLockBonesView.setMood(BonesMood.RELIEVED)
                binding.puzzleGamesCard.visibility = View.GONE
                binding.earnButton.visibility = View.GONE
                binding.emergencyButton.visibility = View.GONE
            }

            stateEnum.isInstagramLocked -> {
                binding.lockTitleText.text = getString(R.string.focus_lock_title)
                binding.lockDescText.text = getString(R.string.focus_lock_description)
                binding.lockStatusText.visibility = View.VISIBLE
                binding.lockStatusText.text = if (targetPackage != null) {
                    getString(
                        R.string.focus_lock_status_locked_format,
                        FocusLockEngine.displayNameForPackage(targetPackage)
                    )
                } else if (excludeYouTube) {
                    getString(R.string.focus_lock_status_locked_ig_only)
                } else {
                    getString(R.string.focus_lock_status_locked_all)
                }
                binding.primaryActionButton.text = getString(R.string.focus_lock_btn_done)
                binding.primaryActionButton.setOnClickListener { navigateHomeWithBonesHop() }
                if (!droopPlayed && !navigatingHome) {
                    droopPlayed = true
                    binding.focusLockBonesView.droop()
                }

                val canOfferPuzzle = ChallengeProviderBridge.isRealChallengeAvailable && puzzlesLeft > 0
                binding.puzzleGamesCard.visibility = if (canOfferPuzzle) View.VISIBLE else View.GONE
                binding.earnButton.visibility = if (canOfferPuzzle) View.VISIBLE else View.GONE
                binding.earnButton.isEnabled = stateEnum == FocusLockState.FOCUS_LOCK

                if (canOfferPuzzle) {
                    updateGameChips(savedGameEnum)
                    if (savedGameEnum != null && state.savedDifficulty != null) {
                        binding.puzzleCardTitle.text = "Resume ${PuzzleManager.displayName(savedGameEnum)}"
                        binding.puzzleCardSubtitle.text =
                            "Difficulty: ${state.savedDifficulty} · Complete it to unlock 10 active minutes."
                        binding.earnButton.text = "Resume ${PuzzleManager.displayName(savedGameEnum)} (+10 min)"
                    } else {
                        binding.puzzleCardTitle.text = "Unlock 10 minutes with a game"
                        binding.puzzleCardSubtitle.text =
                            "One random challenge is drawn per unlock."
                        binding.earnButton.text = "Play challenge (+10 min)"
                    }
                }

                if (stateEnum == FocusLockState.PUZZLE_COOLDOWN && state.cooldownRemaining > 0L) {
                    val sec = ((state.cooldownRemaining + 999L) / 1000L).coerceAtLeast(1L)
                    binding.cooldownText.text = getString(R.string.focus_lock_cooldown_format, sec)
                    binding.cooldownText.visibility = View.VISIBLE
                    uiHandler.removeCallbacks(cooldownTickRunnable)
                    uiHandler.postDelayed(cooldownTickRunnable, 1_000L)
                } else {
                    binding.cooldownText.visibility = View.GONE
                }

                binding.emergencyButton.visibility = if (!state.emergencyUsed) View.VISIBLE else View.GONE
            }

            else -> {
                val rem = (state.configuredAllowance - state.activeTimeUsed).coerceAtLeast(0L)
                binding.lockTitleText.text = getString(R.string.focus_lock_unlocked_title)
                binding.lockDescText.text = getString(
                    R.string.focus_lock_not_locked_status,
                    Formatters.formatDuration(rem)
                )
                binding.lockStatusText.visibility = View.GONE
                binding.cooldownText.visibility = View.GONE
                binding.primaryActionButton.text = getString(
                    R.string.focus_lock_btn_open_app_format,
                    FocusLockEngine.displayNameForPackage(resolveLaunchPackage())
                )
                binding.primaryActionButton.setOnClickListener { openTargetApp() }
                binding.focusLockBonesView.setMood(BonesMood.CALM)
                binding.puzzleGamesCard.visibility = View.GONE
                binding.earnButton.visibility = View.GONE
                binding.emergencyButton.visibility = View.GONE
            }
        }
    }

    private fun updateGameChips(savedGame: PuzzleGame?) {
        val accentBg = ContextCompat.getColorStateList(this, R.color.sl_accent)
        val neutralBg = ContextCompat.getColorStateList(this, R.color.sl_icon_bg)
        val onAccent = ContextCompat.getColor(this, R.color.sl_on_accent)
        val primaryText = ContextCompat.getColor(this, R.color.sl_text_primary)
        val secondaryText = ContextCompat.getColor(this, R.color.sl_text_secondary)

        val chips = listOf(
            PuzzleGame.NUMBER_HUNT to binding.gameChipNumberHunt,
            PuzzleGame.MATH_CHAIN to binding.gameChipMathChain,
            PuzzleGame.TRACK_THE_DOTS to binding.gameChipTrackDots,
            PuzzleGame.N_BACK to binding.gameChipNBack,
            PuzzleGame.STROOP_TRAP to binding.gameChipStroopTrap,
            PuzzleGame.PATH_MEMORY to binding.gameChipPathMemory
        )
        for ((game, view) in chips) {
            val isSelected = savedGame == game
            when {
                isSelected -> {
                    view.backgroundTintList = accentBg
                    view.setTextColor(onAccent)
                }
                savedGame != null -> {
                    view.backgroundTintList = neutralBg
                    view.setTextColor(secondaryText)
                }
                else -> {
                    view.backgroundTintList = neutralBg
                    view.setTextColor(primaryText)
                }
            }
        }
    }

    private fun launchPuzzleIfEligible() {
        if (!ChallengeProviderBridge.isRealChallengeAvailable) {
            Toast.makeText(this, R.string.focus_lock_release_unavailable, Toast.LENGTH_LONG).show()
            return
        }
        lifecycleScope.launch {
            val started = focusLockManager.startPuzzleAttempt() ?: return@launch
            val attemptId = started.activeAttemptId ?: return@launch
            pendingAttemptId = attemptId
            val launchIntent = ChallengeProviderBridge.createChallengeIntent(
                activity = this@FocusLockActivity,
                attemptId = attemptId
            )
            puzzleLauncher.launch(launchIntent)
        }
    }

    private fun showEmergencyConfirmationDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.focus_lock_emergency_title)
            .setMessage(R.string.focus_lock_emergency_message)
            .setPositiveButton(R.string.focus_lock_emergency_confirm) { _, _ ->
                lifecycleScope.launch {
                    val updated = focusLockManager.confirmEmergencyAccess()
                    render(updated)
                }
            }
            .setNegativeButton(R.string.status_cancel, null)
            .show()
    }

    private fun resolveLaunchPackage(): String {
        val preferred = targetPackage
        val allowed = FocusLockEngine.targetPackages(excludeYouTube)
        if (preferred != null && preferred in allowed &&
            packageManager.getLaunchIntentForPackage(preferred) != null
        ) {
            return preferred
        }
        for (pkg in allowed) {
            if (packageManager.getLaunchIntentForPackage(pkg) != null) {
                return pkg
            }
        }
        return preferred ?: "com.instagram.android"
    }

    private fun openTargetApp() {
        val pkg = resolveLaunchPackage()
        val launchIntent = packageManager.getLaunchIntentForPackage(pkg)
        if (launchIntent == null) {
            Toast.makeText(
                this,
                getString(R.string.focus_lock_open_app_error_format, FocusLockEngine.displayNameForPackage(pkg)),
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        try {
            startActivity(launchIntent)
            finish()
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(
                this,
                getString(R.string.focus_lock_open_app_error_format, FocusLockEngine.displayNameForPackage(pkg)),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun navigateHomeWithBonesHop() {
        if (navigatingHome) return
        navigatingHome = true
        binding.focusLockBonesView.setMood(BonesMood.RELIEVED)
        var done = false
        val goHome = Runnable {
            if (!done && !isFinishing && !isDestroyed) {
                done = true
                navigateHome()
            }
        }
        // Hard maximum 700ms transition so navigation can never hang.
        uiHandler.postDelayed(goHome, 700L)
        binding.focusLockBonesView.hop {
            uiHandler.removeCallbacks(goHome)
            goHome.run()
        }
    }

    private fun navigateHome() {
        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        try {
            startActivity(homeIntent)
        } catch (_: ActivityNotFoundException) {
            // Safe ignore.
        }
        finish()
    }

    companion object {
        private const val KEY_PENDING_ATTEMPT_ID: String = "pending_attempt_id"
        private const val KEY_DROOP_PLAYED: String = "bones_droop_played"
        const val EXTRA_ACTION: String = "focus_action"
        const val EXTRA_TARGET_PACKAGE: String = "focus_target_package"
        const val ACTION_START_PUZZLE: String = "start_puzzle"
        const val ACTION_REQUEST_EMERGENCY: String = "request_emergency"
    }
}
