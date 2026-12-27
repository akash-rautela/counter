package com.scrollless.puzzles.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.scrollless.databinding.ActivityPuzzleHostBinding
import com.scrollless.R
import com.scrollless.focus.ChallengeOutcome
import com.scrollless.focus.FocusLockManager
import com.scrollless.preferences.AppPreferences
import com.scrollless.ui.CustomThemeHelper
import com.scrollless.puzzles.core.PuzzleDifficulty
import com.scrollless.puzzles.core.PuzzleEngine
import com.scrollless.puzzles.core.PuzzleGame
import com.scrollless.puzzles.core.PuzzleManager
import com.scrollless.puzzles.core.PuzzleOutcome
import com.scrollless.puzzles.core.PuzzlePhase
import com.scrollless.puzzles.core.PuzzleResult
import com.scrollless.puzzles.mathchain.MathChainEngine
import com.scrollless.puzzles.mathchain.MathChainFeedback
import com.scrollless.puzzles.mathchain.MathSubPhase
import com.scrollless.puzzles.nback.NBackEngine
import com.scrollless.puzzles.nback.NBackTapFeedback
import com.scrollless.puzzles.numberhunt.NumberHuntConfig
import com.scrollless.puzzles.numberhunt.NumberHuntEngine
import com.scrollless.puzzles.numberhunt.NumberHuntFeasibility
import com.scrollless.puzzles.numberhunt.NumberHuntLayoutBuilder
import com.scrollless.puzzles.numberhunt.NumberHuntTapFeedback
import com.scrollless.puzzles.numberhunt.NumberHuntView
import com.scrollless.puzzles.pathmemory.PathMemoryConfig
import com.scrollless.puzzles.pathmemory.PathMemoryEngine
import com.scrollless.puzzles.pathmemory.PathSubPhase
import com.scrollless.puzzles.pathmemory.PathTapFeedback
import com.scrollless.puzzles.strooptrap.StroopColor
import com.scrollless.puzzles.strooptrap.StroopFeedback
import com.scrollless.puzzles.strooptrap.StroopTrapEngine
import com.scrollless.puzzles.trackdots.TrackDotsConfig
import com.scrollless.puzzles.trackdots.TrackDotsEngine
import com.scrollless.puzzles.trackdots.TrackDotsSimulator
import com.scrollless.puzzles.trackdots.TrackDotsSubPhase
import com.scrollless.puzzles.trackdots.TrackDotsTapFeedback
import com.scrollless.tracking.SystemClockProvider
import com.scrollless.ui.views.BonesMood
import kotlinx.coroutines.launch

/**
 * Unified host Activity for all 6 ScrollLess Puzzle Collection v7 mini-games:
 * Number Hunt, Math Chain, Track the Dots, N-Back, Stroop Trap, Path Memory.
 *
 * Two levels only: [PuzzleDifficulty.LOW_HIGH] (1st unlock) and [PuzzleDifficulty.HIGH] (2nd unlock).
 * Does NOT use FLAG_SECURE. Leaving before pressing Start has zero penalty.
 */
class PuzzleHostActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPuzzleHostBinding
    private lateinit var focusLockManager: FocusLockManager
    private lateinit var appPreferences: AppPreferences
    private val clock = SystemClockProvider()
    private val uiHandler = Handler(Looper.getMainLooper())
    private var leavingNotToday: Boolean = false

    private var focusLockMode: Boolean = false
    private var debugStandaloneMode: Boolean = false
    private var selectedGame: PuzzleGame = PuzzleGame.NUMBER_HUNT
    private var selectedDifficulty: PuzzleDifficulty = PuzzleDifficulty.LOW_HIGH

    private var currentAttemptId: String = ""
    private var currentSeed: Long = 0L
    private var currentEngine: PuzzleEngine? = null
    private var terminalDelivered: Boolean = false
    private var mathInputBuffer: String = ""
    private var mathLastSubPhase: MathSubPhase? = null

    private var userPressedBack: Boolean = false
    private var userLeftViaHint: Boolean = false
    private var screenTurnedOff: Boolean = false

    private val tickRunnable = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            when (val eng = currentEngine) {
                is MathChainEngine -> {
                    if (eng.phase != PuzzlePhase.PLAYING) return
                    val exp = eng.checkExpiry(now)
                    if (exp != null) {
                        deliverTerminalResult(exp)
                        return
                    }
                    val (label, stepNum) = eng.updatePlaybackState(now)
                    if (eng.subPhase == MathSubPhase.PLAYBACK) {
                        if (mathLastSubPhase != MathSubPhase.PLAYBACK) {
                            mathLastSubPhase = MathSubPhase.PLAYBACK
                            mathInputBuffer = ""
                            binding.mathKeypad.visibility = View.GONE
                            binding.mathChainStatusLabel.text = "Follow each operation"
                        }
                        binding.hudTargetText.text = "Chain ${eng.currentChainIndex + 1}/${eng.config.chainsRequired} · Step $stepNum/${eng.currentChain().steps.size}"
                        binding.hudMistakesText.text = "No replay"
                        binding.mathChainDisplayText.text = label ?: ""
                        binding.puzzleTimerText.text = "..."
                    } else {
                        if (mathLastSubPhase != MathSubPhase.INPUT) {
                            mathLastSubPhase = MathSubPhase.INPUT
                            mathInputBuffer = ""
                            binding.mathKeypad.visibility = View.VISIBLE
                            binding.mathChainStatusLabel.text = "Enter final answer"
                            binding.mathChainDisplayText.text = "?"
                        }
                        binding.hudTargetText.text = "Chain ${eng.currentChainIndex + 1}/${eng.config.chainsRequired}"
                        binding.hudMistakesText.text = "1 wrong ends"
                        updateTimerLabel(eng.remainingMs(now))
                    }
                    uiHandler.postDelayed(this, 60L)
                }

                is NBackEngine -> {
                    if (eng.phase != PuzzlePhase.PLAYING) return
                    val (visible, pos) = eng.updateState(now)
                    eng.terminalResult()?.let {
                        deliverTerminalResult(it)
                        return
                    }
                    binding.nBackLetterText.text = visible?.toString() ?: ""
                    binding.hudTargetText.text = "Letter $pos/${eng.letters.size} · Hits ${eng.hits}/${eng.matchIndices.size}"
                    binding.hudMistakesText.text = "Errors ${eng.errors}/${eng.config.maxErrorsAllowed}"
                    updateTimerLabel(eng.remainingMs(now))
                    uiHandler.postDelayed(this, 60L)
                }

                is StroopTrapEngine -> {
                    if (eng.phase != PuzzlePhase.PLAYING) return
                    val prevTrial = eng.currentTrialIndex
                    val exp = eng.checkExpiry(now)
                    if (exp != null) {
                        deliverTerminalResult(exp)
                        return
                    }
                    if (eng.currentTrialIndex != prevTrial) {
                        renderStroopTrial(eng)
                    }
                    updateTimerLabel(eng.remainingMs(now))
                    uiHandler.postDelayed(this, 80L)
                }

                else -> Unit
            }
        }
    }

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                screenTurnedOff = true
                cancelIfPlaying(PuzzleOutcome.CANCELLED_USER_LEFT)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPuzzleHostBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        focusLockManager = FocusLockManager.getInstance(applicationContext)
        appPreferences = AppPreferences(applicationContext)
        focusLockMode = intent?.getBooleanExtra(EXTRA_FOCUS_LOCK_MODE, false) == true
        debugStandaloneMode = intent?.getBooleanExtra(EXTRA_DEBUG_STANDALONE, false) == true
        lifecycleScope.launch {
            CustomThemeHelper.applyIfCustom(this@PuzzleHostActivity, appPreferences.getSettings())
        }

        val initialGame = intent?.getStringExtra(EXTRA_GAME)
        selectedGame = PuzzleGame.entries.firstOrNull { it.name == initialGame } ?: PuzzleGame.NUMBER_HUNT
        val initialDiff = intent?.getStringExtra(EXTRA_DIFFICULTY)
        selectedDifficulty = PuzzleDifficulty.entries.firstOrNull { it.name == initialDiff }
            ?: PuzzleDifficulty.LOW_HIGH

        currentAttemptId = intent?.getStringExtra(EXTRA_ATTEMPT_ID)?.takeIf { it.isNotBlank() }
            ?: PuzzleManager.newAttemptId()

        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenOffReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(screenOffReceiver, filter)
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val eng = currentEngine
                if (eng != null && eng.phase == PuzzlePhase.PLAYING) {
                    userPressedBack = true
                    cancelIfPlaying(PuzzleOutcome.CANCELLED_USER_LEFT)
                } else {
                    if (focusLockMode && !terminalDelivered) {
                        setResult(Activity.RESULT_CANCELED)
                    }
                    finish()
                }
            }
        })

        binding.puzzleBackButton.setOnClickListener { onBackPressedDispatcher.onBackPressed() }

        if (debugStandaloneMode && !focusLockMode) {
            binding.debugGameRow1.visibility = View.VISIBLE
            binding.debugGameRow2.visibility = View.VISIBLE
            binding.debugControlsRow.visibility = View.VISIBLE

            binding.gameNumHuntBtn.setOnClickListener { selectDebugGame(PuzzleGame.NUMBER_HUNT) }
            binding.gameMathBtn.setOnClickListener { selectDebugGame(PuzzleGame.MATH_CHAIN) }
            binding.gameDotsBtn.setOnClickListener { selectDebugGame(PuzzleGame.TRACK_THE_DOTS) }
            binding.gameNBackBtn.setOnClickListener { selectDebugGame(PuzzleGame.N_BACK) }
            binding.gameStroopBtn.setOnClickListener { selectDebugGame(PuzzleGame.STROOP_TRAP) }
            binding.gamePathBtn.setOnClickListener { selectDebugGame(PuzzleGame.PATH_MEMORY) }

            binding.diffLowHighBtn.setOnClickListener { selectDebugDifficulty(PuzzleDifficulty.LOW_HIGH) }
            binding.diffHighBtn.setOnClickListener { selectDebugDifficulty(PuzzleDifficulty.HIGH) }
        }

        binding.startPuzzleButton.setOnClickListener { startCurrentAttempt() }
        binding.notTodayButton.setOnClickListener { onNotTodayPressed() }
        binding.resultPlayAgainButton.setOnClickListener { prepareInstructionScreen() }
        binding.resultCloseButton.setOnClickListener { finish() }

        setupAllGameCallbacks()

        binding.root.post {
            if (focusLockMode) {
                prepareFocusLockDraw()
            } else {
                prepareInstructionScreen()
            }
        }
    }

    private fun setupAllGameCallbacks() {
        // 1. Number Hunt
        binding.numberHuntView.onFeedbackListener = { fb ->
            val eng = currentEngine as? NumberHuntEngine
            if (eng != null) {
                binding.hudTargetText.text = "Find: ${eng.nextTarget}  (${eng.nextTarget - 1}/${eng.config.targetCount})"
                binding.hudMistakesText.text = "Mistakes: ${eng.mistakes}/${eng.config.maxMistakes}"
            }
            if (fb is NumberHuntTapFeedback.Wrong && fb.failed) {
                binding.numberHuntView.stopFrameLoop()
            }
        }
        binding.numberHuntView.onTickListener = { updateTimerLabel(it) }
        binding.numberHuntView.onFinishedListener = { deliverTerminalResult(it) }

        // 2. Math Chain keypad
        val digitButtons = listOf(
            binding.key0 to "0", binding.key1 to "1", binding.key2 to "2",
            binding.key3 to "3", binding.key4 to "4", binding.key5 to "5",
            binding.key6 to "6", binding.key7 to "7", binding.key8 to "8",
            binding.key9 to "9"
        )
        for ((btn, d) in digitButtons) {
            btn.setOnClickListener {
                val eng = currentEngine as? MathChainEngine ?: return@setOnClickListener
                if (eng.phase != PuzzlePhase.PLAYING || eng.subPhase != MathSubPhase.INPUT) return@setOnClickListener
                if (mathInputBuffer.length < 4) {
                    mathInputBuffer += d
                    binding.mathChainDisplayText.text = mathInputBuffer
                }
            }
        }
        binding.keyDel.setOnClickListener {
            if (mathInputBuffer.isNotEmpty()) {
                mathInputBuffer = mathInputBuffer.dropLast(1)
                binding.mathChainDisplayText.text = mathInputBuffer.ifEmpty { "?" }
            }
        }
        binding.keySubmit.setOnClickListener {
            val eng = currentEngine as? MathChainEngine ?: return@setOnClickListener
            val value = mathInputBuffer.toIntOrNull() ?: return@setOnClickListener
            val fb = eng.submitAnswer(value, SystemClock.elapsedRealtime())
            when (fb) {
                is MathChainFeedback.Correct -> {
                    if (fb.completed) {
                        stopAllLoops()
                        eng.terminalResult()?.let { deliverTerminalResult(it) }
                    } else {
                        mathInputBuffer = ""
                        mathLastSubPhase = null
                        binding.mathKeypad.visibility = View.GONE
                    }
                }
                is MathChainFeedback.Wrong, MathChainFeedback.Expired -> {
                    stopAllLoops()
                    eng.terminalResult()?.let { deliverTerminalResult(it) }
                }
                MathChainFeedback.Ignored -> Unit
            }
        }

        // 3. Track the Dots
        binding.trackDotsView.onPhaseListener = { subPhase, roundNum, won, lost ->
            val phaseLabel = when (subPhase) {
                TrackDotsSubPhase.HIGHLIGHT -> "Memorise"
                TrackDotsSubPhase.MOVING -> "Track"
                TrackDotsSubPhase.SELECT -> "Select targets"
            }
            binding.hudTargetText.text = "R$roundNum/4 · $phaseLabel"
            binding.hudMistakesText.text = "Won $won/3 · Lost $lost/2"
        }
        binding.trackDotsView.onFeedbackListener = { fb ->
            val eng = currentEngine as? TrackDotsEngine
            if (eng != null) {
                binding.hudMistakesText.text = "Won ${eng.roundsWon}/3 · Lost ${eng.roundsLost}/2"
            }
            if (fb is TrackDotsTapFeedback.SelectedTarget && !fb.roundWon && !fb.gameWon) {
                binding.hudTargetText.text = "Selected ${fb.selectedCount}/${fb.targetCount}"
            }
        }
        binding.trackDotsView.onTickListener = { updateTimerLabel(it) }
        binding.trackDotsView.onFinishedListener = { deliverTerminalResult(it) }

        // 4. N-Back
        binding.nBackMatchButton.setOnClickListener {
            val eng = currentEngine as? NBackEngine ?: return@setOnClickListener
            val fb = eng.onMatchTap(SystemClock.elapsedRealtime())
            when (fb) {
                is NBackTapFeedback.HitMatch -> {
                    binding.nBackFeedbackText.text = "Match recorded (${fb.hits}/${fb.totalMatches})"
                }
                is NBackTapFeedback.FalseAlarm -> {
                    binding.nBackFeedbackText.text = "False match (${fb.errors}/${fb.maxErrorsAllowed} errors)"
                    if (fb.failed) {
                        stopAllLoops()
                        eng.terminalResult()?.let { deliverTerminalResult(it) }
                    }
                }
                NBackTapFeedback.Ignored -> Unit
            }
        }

        // 5. Stroop Trap (fixed neutral-text buttons)
        val stroopBtns = listOf(
            binding.stroopRedBtn to StroopColor.RED,
            binding.stroopBlueBtn to StroopColor.BLUE,
            binding.stroopGreenBtn to StroopColor.GREEN,
            binding.stroopAmberBtn to StroopColor.AMBER
        )
        for ((btn, color) in stroopBtns) {
            btn.setOnClickListener {
                val eng = currentEngine as? StroopTrapEngine ?: return@setOnClickListener
                val fb = eng.submitAnswer(color, SystemClock.elapsedRealtime())
                when (fb) {
                    is StroopFeedback.Correct -> {
                        if (fb.completed) {
                            stopAllLoops()
                            eng.terminalResult()?.let { deliverTerminalResult(it) }
                        } else {
                            renderStroopTrial(eng)
                        }
                    }
                    is StroopFeedback.Wrong -> {
                        if (fb.failed || eng.phase == PuzzlePhase.COMPLETED) {
                            stopAllLoops()
                            eng.terminalResult()?.let { deliverTerminalResult(it) }
                        } else {
                            renderStroopTrial(eng)
                        }
                    }
                    StroopFeedback.Ignored -> Unit
                }
            }
        }

        // 6. Path Memory
        binding.pathMemoryView.onPhaseListener = { subPhase ->
            val eng = currentEngine as? PathMemoryEngine
            if (eng != null) {
                if (subPhase == PathSubPhase.PLAYBACK) {
                    binding.hudTargetText.text = "Watch path (${eng.path.size} steps)"
                    binding.hudMistakesText.text = "Input locked"
                } else {
                    binding.hudTargetText.text = "Walk from S (0/${eng.path.size})"
                    binding.hudMistakesText.text = "Restarts ${eng.restartsUsed}/${eng.config.restartsAllowed}"
                }
            }
        }
        binding.pathMemoryView.onFeedbackListener = { fb ->
            val eng = currentEngine as? PathMemoryEngine
            if (eng != null) {
                when (fb) {
                    is PathTapFeedback.CorrectStep -> {
                        binding.hudTargetText.text = "Step ${fb.stepIndex}/${fb.total}"
                    }
                    is PathTapFeedback.WrongRestart -> {
                        binding.hudTargetText.text = "Wrong cell — back to S"
                        binding.hudMistakesText.text = "Restarts ${fb.restartsUsed}/${fb.restartsAllowed}"
                    }
                    else -> Unit
                }
            }
        }
        binding.pathMemoryView.onTickListener = { updateTimerLabel(it) }
        binding.pathMemoryView.onFinishedListener = { deliverTerminalResult(it) }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        userLeftViaHint = true
    }

    override fun onStop() {
        super.onStop()
        val eng = currentEngine
        if (eng != null && eng.phase == PuzzlePhase.PLAYING && !terminalDelivered) {
            val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val inCall = am != null && (
                am.mode == AudioManager.MODE_IN_CALL ||
                    am.mode == AudioManager.MODE_RINGTONE ||
                    am.mode == AudioManager.MODE_IN_COMMUNICATION
                )
            val reason = when {
                inCall -> PuzzleOutcome.CANCELLED_INTERRUPTED
                userPressedBack || screenTurnedOff || (userLeftViaHint && !isChangingConfigurations) ->
                    PuzzleOutcome.CANCELLED_USER_LEFT
                else -> PuzzleOutcome.CANCELLED_INTERRUPTED
            }
            cancelIfPlaying(reason)
        }
        userLeftViaHint = false
        userPressedBack = false
        screenTurnedOff = false
    }

    override fun onDestroy() {
        stopAllLoops()
        try {
            unregisterReceiver(screenOffReceiver)
        } catch (_: IllegalArgumentException) {
            // Already unregistered.
        }
        super.onDestroy()
    }

    private fun stopAllLoops() {
        binding.numberHuntView.stopFrameLoop()
        binding.trackDotsView.stopFrameLoop()
        binding.pathMemoryView.stopFrameLoop()
        uiHandler.removeCallbacks(tickRunnable)
    }

    private fun measurePlayAreaDp(): Pair<Float, Float> {
        val density = resources.displayMetrics.density
        val wDp = ((binding.root.width - binding.root.paddingLeft - binding.root.paddingRight) / density)
            .coerceAtLeast(240f)
        val hDp = ((binding.root.height - binding.root.paddingTop - binding.root.paddingBottom - 160 * density) / density)
            .coerceAtLeast(240f)
        return wDp to hDp
    }

    private fun prepareFocusLockDraw() {
        lifecycleScope.launch {
            val state = focusLockManager.getReconciledState()
            val (wDp, hDp) = measurePlayAreaDp()
            val animsOn = !NumberHuntView.areSystemAnimationsDisabled(this@PuzzleHostActivity)

            val (resolved, excludedReasons) = PuzzleManager.resolveDraw(
                savedGameName = state.savedGame,
                savedDifficultyName = state.savedDifficulty,
                previousGameName = state.previousGame,
                unlocksAlreadyUsed = state.puzzleUnlocksUsed,
                availableWidthDp = wDp,
                availableHeightDp = hDp,
                fontScale = resources.configuration.fontScale,
                animationsEnabled = animsOn,
                skipColorGames = state.skipColorGamesEffective
            )
            excludedReasons.forEach { Log.w("PuzzleHost", it) }

            selectedGame = resolved.game
            selectedDifficulty = resolved.difficulty
            currentSeed = PuzzleManager.newSeed() // NEVER reuse a cancelled attempt's seed.

            focusLockManager.savePendingDrawAndAttempt(
                gameName = selectedGame.name,
                difficultyName = selectedDifficulty.name,
                attemptId = currentAttemptId,
                seed = currentSeed,
                phaseName = PuzzlePhase.INSTRUCTION.name
            )

            showInstructionUi(animationsEnabled = animsOn, feasibilityNote = null)
        }
    }

    private fun selectDebugGame(game: PuzzleGame) {
        selectedGame = game
        prepareInstructionScreen()
    }

    private fun selectDebugDifficulty(diff: PuzzleDifficulty) {
        selectedDifficulty = diff
        prepareInstructionScreen()
    }

    private fun prepareInstructionScreen() {
        stopAllLoops()
        currentEngine = null
        terminalDelivered = false
        currentAttemptId = PuzzleManager.newAttemptId()
        currentSeed = PuzzleManager.newSeed()

        val (wDp, hDp) = measurePlayAreaDp()
        val animsOn = !NumberHuntView.areSystemAnimationsDisabled(this)
        val note = when (selectedGame) {
            PuzzleGame.NUMBER_HUNT -> {
                val side = minOf(wDp, hDp)
                val layout = NumberHuntLayoutBuilder.build(currentSeed, side, side, resources.configuration.fontScale)
                val r = NumberHuntFeasibility.check(layout, NumberHuntConfig.forDifficulty(selectedDifficulty), animsOn)
                if (!r.feasible) r.reason else null
            }
            PuzzleGame.TRACK_THE_DOTS -> {
                if (!animsOn) "System animations disabled — Track the Dots would be skipped in Focus Lock."
                else if (!TrackDotsSimulator.isFeasible(wDp, hDp, TrackDotsConfig.forDifficulty(selectedDifficulty)))
                    "Play area too small for 40dp dot spacing."
                else null
            }
            PuzzleGame.PATH_MEMORY -> {
                val cfg = PathMemoryConfig.forDifficulty(selectedDifficulty)
                if (!PathMemoryConfig.isFeasible(wDp, hDp, cfg.gridSize))
                    "${cfg.gridSize}×${cfg.gridSize} grid cells would be < 48dp."
                else null
            }
            else -> null
        }

        showInstructionUi(animationsEnabled = animsOn, feasibilityNote = note)
    }

    private fun showInstructionUi(animationsEnabled: Boolean, feasibilityNote: String?) {
        binding.puzzleTitleText.text = PuzzleManager.displayName(selectedGame)
        binding.puzzleSubtitleText.text = selectedDifficulty.displayName
        binding.puzzleTimerText.text = "${PuzzleManager.initialTimerSeconds(selectedGame, selectedDifficulty)}s"
        binding.instructionHeading.text = PuzzleManager.heading(selectedGame)
        binding.instructionBody.text = PuzzleManager.instructionText(selectedGame, selectedDifficulty, animationsEnabled)

        if (feasibilityNote != null) {
            binding.feasibilityText.text = feasibilityNote
            binding.feasibilityText.visibility = View.VISIBLE
            binding.startPuzzleButton.isEnabled = false
        } else {
            binding.feasibilityText.visibility = View.GONE
            binding.startPuzzleButton.isEnabled = true
        }

        binding.instructionPanel.visibility = View.VISIBLE
        binding.hudBar.visibility = View.GONE
        binding.gameContainer.visibility = View.GONE
        binding.resultPanel.visibility = View.GONE
        binding.startBonesView.setMood(BonesMood.CALM)
        lifecycleScope.launch {
            val s = appPreferences.getSettings()
            val startLines = listOf(
                R.string.bones_puzzle_start_1,
                R.string.bones_puzzle_start_2,
                R.string.bones_puzzle_start_3
            )
            val prev = s.puzzleLastStartLineIdx
            val pool = startLines.indices.filter { it != prev }.ifEmpty { startLines.indices.toList() }
            val chosenIdx = pool[kotlin.random.Random.Default.nextInt(pool.size)]
            binding.startBonesLineText.text = getString(startLines[chosenIdx])
            appPreferences.setPuzzleLastStartLineIdx(chosenIdx)
        }
    }

    private fun onNotTodayPressed() {
        if (leavingNotToday) return
        leavingNotToday = true
        binding.startBonesView.setMood(BonesMood.RELIEVED)
        if (focusLockMode && !terminalDelivered) {
            setResult(Activity.RESULT_CANCELED)
        }
        var done = false
        val goHome = Runnable {
            if (!done && !isFinishing && !isDestroyed) {
                done = true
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
        }
        // Hard maximum 700ms hop before going Home with zero penalty.
        uiHandler.postDelayed(goHome, 700L)
        binding.startBonesView.hop {
            uiHandler.removeCallbacks(goHome)
            goHome.run()
        }
    }

    private fun startCurrentAttempt() {
        stopAllLoops()
        terminalDelivered = false
        val now = SystemClock.elapsedRealtime()
        val (wDp, hDp) = measurePlayAreaDp()
        val animsOn = !NumberHuntView.areSystemAnimationsDisabled(this)

        if (focusLockMode) {
            lifecycleScope.launch {
                focusLockManager.updateAttemptPhase(currentAttemptId, PuzzlePhase.PLAYING.name)
            }
        }

        binding.instructionPanel.visibility = View.GONE
        binding.resultPanel.visibility = View.GONE
        binding.hudBar.visibility = View.VISIBLE
        binding.gameContainer.visibility = View.VISIBLE

        binding.numberHuntView.visibility = View.GONE
        binding.mathChainContainer.visibility = View.GONE
        binding.trackDotsView.visibility = View.GONE
        binding.nBackContainer.visibility = View.GONE
        binding.stroopContainer.visibility = View.GONE
        binding.pathMemoryView.visibility = View.GONE

        when (selectedGame) {
            PuzzleGame.NUMBER_HUNT -> {
                val cfg = NumberHuntConfig.forDifficulty(selectedDifficulty)
                val side = minOf(wDp, hDp)
                val layout = NumberHuntLayoutBuilder.build(currentSeed, side, side, resources.configuration.fontScale)
                val report = NumberHuntFeasibility.check(layout, cfg, rotationEnabled = animsOn)
                if (!report.feasible && focusLockMode) {
                    selectedGame = PuzzleGame.MATH_CHAIN
                    startCurrentAttempt()
                    return
                }
                val eng = NumberHuntEngine(currentAttemptId, selectedDifficulty, currentSeed, cfg, layout, animsOn, clock)
                currentEngine = eng
                eng.start(now)
                binding.hudTargetText.text = "Find: 1  (0/${cfg.targetCount})"
                binding.hudMistakesText.text = "Mistakes: 0/${cfg.maxMistakes}"
                binding.numberHuntView.visibility = View.VISIBLE
                binding.numberHuntView.attachEngine(eng)
            }

            PuzzleGame.MATH_CHAIN -> {
                val eng = MathChainEngine(currentAttemptId, selectedDifficulty, currentSeed, clock = clock)
                currentEngine = eng
                mathInputBuffer = ""
                mathLastSubPhase = null
                eng.start(now)
                binding.mathChainContainer.visibility = View.VISIBLE
                binding.mathKeypad.visibility = View.GONE
                uiHandler.post(tickRunnable)
            }

            PuzzleGame.TRACK_THE_DOTS -> {
                val eng = TrackDotsEngine(currentAttemptId, selectedDifficulty, currentSeed, wDp, hDp, clock = clock)
                currentEngine = eng
                eng.start(now)
                binding.trackDotsView.visibility = View.VISIBLE
                binding.trackDotsView.attachEngine(eng)
            }

            PuzzleGame.N_BACK -> {
                val eng = NBackEngine(currentAttemptId, selectedDifficulty, currentSeed, clock = clock)
                currentEngine = eng
                eng.start(now)
                binding.nBackRuleLabel.text = "Tap MATCH when same as ${eng.config.n} steps ago"
                binding.nBackFeedbackText.text = ""
                binding.nBackContainer.visibility = View.VISIBLE
                uiHandler.post(tickRunnable)
            }

            PuzzleGame.STROOP_TRAP -> {
                val eng = StroopTrapEngine(currentAttemptId, selectedDifficulty, currentSeed, clock = clock)
                currentEngine = eng
                eng.start(now)
                binding.stroopContainer.visibility = View.VISIBLE
                renderStroopTrial(eng)
                uiHandler.post(tickRunnable)
            }

            PuzzleGame.PATH_MEMORY -> {
                val eng = PathMemoryEngine(currentAttemptId, selectedDifficulty, currentSeed, clock = clock)
                currentEngine = eng
                eng.start(now)
                binding.pathMemoryView.visibility = View.VISIBLE
                binding.pathMemoryView.attachEngine(eng)
            }
        }
    }

    private fun renderStroopTrial(eng: StroopTrapEngine) {
        val trial = eng.currentTrial()
        val isDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        binding.stroopCueText.text = trial.rule.cueText
        binding.stroopWordText.text = trial.wordColor.label
        binding.stroopWordText.setTextColor(if (isDark) trial.inkColor.darkArgb else trial.inkColor.lightArgb)
        binding.hudTargetText.text = "Trial ${eng.currentTrialIndex + 1}/${eng.config.totalTrials} · ${trial.rule.cueText}"
        binding.hudMistakesText.text = "Errors ${eng.errors}/${eng.config.maxErrorsAllowed}"
        updateTimerLabel(eng.remainingMs(SystemClock.elapsedRealtime()))
    }

    private fun updateTimerLabel(remMs: Long) {
        val sec = ((remMs + 999L) / 1000L).coerceAtLeast(0L)
        binding.puzzleTimerText.text = "${sec}s"
    }

    private fun cancelIfPlaying(reason: PuzzleOutcome) {
        val eng = currentEngine ?: return
        if (eng.phase != PuzzlePhase.PLAYING || terminalDelivered) return
        stopAllLoops()
        val res = eng.cancel(reason, SystemClock.elapsedRealtime())
        deliverTerminalResult(res)
    }

    private fun deliverTerminalResult(result: PuzzleResult) {
        if (terminalDelivered) return
        terminalDelivered = true
        stopAllLoops()

        if (focusLockMode) {
            val mappedOutcome = when (result.outcome) {
                PuzzleOutcome.SUCCESS -> ChallengeOutcome.SUCCESS
                PuzzleOutcome.FAILURE -> ChallengeOutcome.FAILURE
                PuzzleOutcome.CANCELLED_USER_LEFT -> ChallengeOutcome.CANCELLED_USER_LEFT
                PuzzleOutcome.CANCELLED_INTERRUPTED -> ChallengeOutcome.CANCELLED_INTERRUPTED
            }
            val outIntent = Intent().apply {
                putExtra(EXTRA_RESULT_ATTEMPT_ID, result.attemptId)
                putExtra(EXTRA_RESULT_OUTCOME, result.outcome.name)
                putExtra(EXTRA_RESULT_GAME, result.game.name)
                putExtra(EXTRA_RESULT_DIFFICULTY, result.difficulty.name)
                putExtra(EXTRA_RESULT_SEED, result.seed)
            }
            setResult(Activity.RESULT_OK, outIntent)
            lifecycleScope.launch {
                focusLockManager.onChallengeResult(result.attemptId, mappedOutcome)
                finish()
            }
            return
        }

        binding.hudBar.visibility = View.GONE
        binding.gameContainer.visibility = View.GONE
        binding.instructionPanel.visibility = View.GONE
        binding.resultPanel.visibility = View.VISIBLE
        when (result.outcome) {
            PuzzleOutcome.SUCCESS -> {
                binding.resultBonesView.visibility = View.VISIBLE
                binding.resultBonesLineText.visibility = View.GONE
                binding.resultBonesView.setMood(BonesMood.CALM)
                binding.resultBonesView.nod()
            }
            PuzzleOutcome.FAILURE -> {
                binding.resultBonesView.visibility = View.VISIBLE
                binding.resultBonesLineText.visibility = View.VISIBLE
                binding.resultBonesView.setMood(BonesMood.CALM)
                lifecycleScope.launch {
                    val s = appPreferences.getSettings()
                    val failLines = listOf(R.string.bones_puzzle_fail_1, R.string.bones_puzzle_fail_2)
                    val prev = s.puzzleLastFailLineIdx
                    val pool = failLines.indices.filter { it != prev }.ifEmpty { failLines.indices.toList() }
                    val chosenIdx = pool[kotlin.random.Random.Default.nextInt(pool.size)]
                    binding.resultBonesLineText.text = getString(failLines[chosenIdx])
                    appPreferences.setPuzzleLastFailLineIdx(chosenIdx)
                }
            }
            else -> {
                binding.resultBonesView.visibility = View.GONE
                binding.resultBonesLineText.visibility = View.GONE
            }
        }

        val sec = result.elapsedMs / 1000.0
        binding.resultTitleText.text = when (result.outcome) {
            PuzzleOutcome.SUCCESS -> "Completed"
            PuzzleOutcome.FAILURE -> "Attempt failed"
            PuzzleOutcome.CANCELLED_USER_LEFT -> "Cancelled (left screen)"
            PuzzleOutcome.CANCELLED_INTERRUPTED -> "Cancelled (interrupted)"
        }
        binding.resultDetailText.text =
            "Standalone debug preview — does NOT grant Focus Lock time.\n\n" +
                "Game: ${PuzzleManager.displayName(result.game)}\n" +
                "Level: ${result.difficulty.displayName}\n" +
                "Progress: ${result.progress} / ${result.goal}\n" +
                "Mistakes / errors: ${result.mistakes}\n" +
                "Elapsed: ${"%.1f".format(sec)}s\n" +
                "Attempt ID: ${result.attemptId.take(8)}\n" +
                "Seed: ${result.seed}"
    }

    companion object {
        const val EXTRA_FOCUS_LOCK_MODE = "puzzle_focus_lock_mode"
        const val EXTRA_DEBUG_STANDALONE = "puzzle_debug_standalone"
        const val EXTRA_ATTEMPT_ID = "puzzle_attempt_id"
        const val EXTRA_GAME = "puzzle_game"
        const val EXTRA_DIFFICULTY = "puzzle_difficulty"

        const val EXTRA_RESULT_ATTEMPT_ID = "puzzle_result_attempt_id"
        const val EXTRA_RESULT_OUTCOME = "puzzle_result_outcome"
        const val EXTRA_RESULT_GAME = "puzzle_result_game"
        const val EXTRA_RESULT_DIFFICULTY = "puzzle_result_difficulty"
        const val EXTRA_RESULT_SEED = "puzzle_result_seed"
    }
}
