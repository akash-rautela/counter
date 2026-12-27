package com.scrollless.puzzles.core

import com.scrollless.puzzles.mathchain.MathChainConfig
import com.scrollless.puzzles.nback.NBackConfig
import com.scrollless.puzzles.numberhunt.NumberHuntConfig
import com.scrollless.puzzles.numberhunt.NumberHuntFeasibility
import com.scrollless.puzzles.numberhunt.NumberHuntLayoutBuilder
import com.scrollless.puzzles.pathmemory.PathMemoryConfig
import com.scrollless.puzzles.strooptrap.StroopConfig
import com.scrollless.puzzles.trackdots.TrackDotsConfig
import com.scrollless.puzzles.trackdots.TrackDotsSimulator
import java.util.UUID
import kotlin.random.Random

/**
 * Coordinates metadata, instructions, feasibility checks, saved draw resolution,
 * and fresh attempt/seed generation across all 6 ScrollLess v7 mini-games.
 */
object PuzzleManager {

    private val drawResolver = PuzzleDrawResolver()

    fun displayName(game: PuzzleGame): String = when (game) {
        PuzzleGame.NUMBER_HUNT -> "Number Hunt"
        PuzzleGame.MATH_CHAIN -> "Math Chain"
        PuzzleGame.TRACK_THE_DOTS -> "Track the Dots"
        PuzzleGame.N_BACK -> "N-Back"
        PuzzleGame.STROOP_TRAP -> "Stroop Trap"
        PuzzleGame.PATH_MEMORY -> "Path Memory"
    }

    fun heading(game: PuzzleGame): String = when (game) {
        PuzzleGame.NUMBER_HUNT -> "Find numbers in order"
        PuzzleGame.MATH_CHAIN -> "Follow the math chain"
        PuzzleGame.TRACK_THE_DOTS -> "Track the marked dots"
        PuzzleGame.N_BACK -> "Spot repeats N steps back"
        PuzzleGame.STROOP_TRAP -> "Follow the cue: INK or WORD"
        PuzzleGame.PATH_MEMORY -> "Walk the lit path"
    }

    fun instructionText(game: PuzzleGame, difficulty: PuzzleDifficulty, animationsEnabled: Boolean): String =
        when (game) {
            PuzzleGame.NUMBER_HUNT -> {
                val cfg = NumberHuntConfig.forDifficulty(difficulty)
                "Tap numbers 1 to ${cfg.targetCount} in ascending order.\n" +
                    "70 numbers (1–70) sit on concentric rings" +
                    (if (animationsEnabled) " rotating in alternating directions.\n" else " (stationary).\n") +
                    "Time: ${cfg.timeLimitMs / 1000L}s · Mistakes allowed: ${cfg.maxMistakes}."
            }
            PuzzleGame.MATH_CHAIN -> {
                val cfg = MathChainConfig.forDifficulty(difficulty)
                val ops = if (cfg.allowDivision) "+, −, ×, ÷" else "+, −, ×"
                "Solve ${cfg.chainsRequired} chains of ${cfg.operationCount} operations ($ops).\n" +
                    "Each step shows for ${"%.1f".format(cfg.stepIntervalMs / 1000.0)}s with no replay.\n" +
                    "Enter the final answer within ${cfg.answerTimeLimitMs / 1000L}s. One wrong answer ends it."
            }
            PuzzleGame.TRACK_THE_DOTS -> {
                val cfg = TrackDotsConfig.forDifficulty(difficulty)
                "Memorise ${cfg.targetCount} marked dots among ${cfg.dotCount}.\n" +
                    "Track them for ${cfg.moveDurationMs / 1000L}s, then tap the targets within 10s.\n" +
                    "Pass ${cfg.roundsToPass} of ${cfg.maxRounds} rounds. A 2nd lost round ends it."
            }
            PuzzleGame.N_BACK -> {
                val cfg = NBackConfig.forDifficulty(difficulty)
                "Tap MATCH when the letter equals the one ${cfg.n} steps earlier.\n" +
                    "30 letters · ${cfg.exactMatches} matches · ${cfg.maxErrorsAllowed} errors allowed.\n\n" +
                    if (cfg.n == 2) {
                        "Example (2-Back): B  →  K  →  B  (MATCH!)"
                    } else {
                        "Example (3-Back): B  →  K  →  M  →  B  (MATCH!)"
                    }
            }
            PuzzleGame.STROOP_TRAP -> {
                val cfg = StroopConfig.forDifficulty(difficulty)
                "Read the cue above the word:\n" +
                    "• INK = tap the text colour\n" +
                    "• WORD = tap the word written\n" +
                    "${cfg.totalTrials} trials · ${"%.1f".format(cfg.timePerTrialMs / 1000.0)}s each · ${cfg.maxErrorsAllowed} errors allowed."
            }
            PuzzleGame.PATH_MEMORY -> {
                val cfg = PathMemoryConfig.forDifficulty(difficulty)
                "Watch a ${cfg.pathLength}-step path on a ${cfg.gridSize}×${cfg.gridSize} grid.\n" +
                    "Walk it from S (Start) within ${cfg.recallTimeLimitMs / 1000L}s. No replay.\n" +
                    "A wrong cell returns you to S (timer keeps running). ${cfg.restartsAllowed} restarts allowed."
            }
        }

    fun initialTimerSeconds(game: PuzzleGame, difficulty: PuzzleDifficulty): Long = when (game) {
        PuzzleGame.NUMBER_HUNT -> NumberHuntConfig.forDifficulty(difficulty).timeLimitMs / 1000L
        PuzzleGame.MATH_CHAIN -> MathChainConfig.forDifficulty(difficulty).answerTimeLimitMs / 1000L
        PuzzleGame.TRACK_THE_DOTS -> TrackDotsConfig.forDifficulty(difficulty).answerTimeLimitMs / 1000L
        PuzzleGame.N_BACK -> NBackConfig.forDifficulty(difficulty).totalDurationMs / 1000L
        PuzzleGame.STROOP_TRAP -> (StroopConfig.forDifficulty(difficulty).timePerTrialMs + 999L) / 1000L
        PuzzleGame.PATH_MEMORY -> PathMemoryConfig.forDifficulty(difficulty).recallTimeLimitMs / 1000L
    }

    /**
     * Evaluates which of the 6 games are feasible on the current screen, font scale,
     * animation setting, and "Skip colour games" preference.
     */
    fun feasibleGames(
        availableWidthDp: Float,
        availableHeightDp: Float,
        fontScale: Float,
        animationsEnabled: Boolean,
        skipColorGames: Boolean,
        difficulty: PuzzleDifficulty,
        probeSeed: Long = 12345L
    ): Pair<List<PuzzleGame>, List<String>> {
        val list = mutableListOf(PuzzleGame.MATH_CHAIN, PuzzleGame.N_BACK)
        val reasons = mutableListOf<String>()

        // Number Hunt: actual geometry + rotation spacing + font scale check.
        val sideDp = minOf(availableWidthDp, availableHeightDp)
        val nhLayout = NumberHuntLayoutBuilder.build(
            seed = probeSeed,
            availableWidthDp = sideDp,
            availableHeightDp = sideDp,
            fontScale = fontScale
        )
        val nhReport = NumberHuntFeasibility.check(
            layout = nhLayout,
            config = NumberHuntConfig.forDifficulty(difficulty),
            rotationEnabled = animationsEnabled
        )
        if (nhReport.feasible) {
            list.add(PuzzleGame.NUMBER_HUNT)
        } else {
            reasons.add("Number Hunt excluded: ${nhReport.reason}")
        }

        // Track the Dots: excluded if system animations are removed or play area too small.
        if (!animationsEnabled) {
            reasons.add("Track the Dots excluded: system animations removed")
        } else if (!TrackDotsSimulator.isFeasible(availableWidthDp, availableHeightDp, TrackDotsConfig.forDifficulty(difficulty))) {
            reasons.add("Track the Dots excluded: play area too small for 40dp dot spacing")
        } else {
            list.add(PuzzleGame.TRACK_THE_DOTS)
        }

        // Stroop Trap: excluded when user enabled "Skip colour games" (effective from 4 AM reset).
        if (skipColorGames) {
            reasons.add("Stroop Trap excluded: skip colour games enabled")
        } else {
            list.add(PuzzleGame.STROOP_TRAP)
        }

        // Path Memory: cells must be >= 48dp.
        val pmCfg = PathMemoryConfig.forDifficulty(difficulty)
        if (PathMemoryConfig.isFeasible(availableWidthDp, availableHeightDp, pmCfg.gridSize)) {
            list.add(PuzzleGame.PATH_MEMORY)
        } else {
            reasons.add("Path Memory excluded: ${pmCfg.gridSize}×${pmCfg.gridSize} grid cells < 48dp")
        }

        return list to reasons
    }

    fun resolveDraw(
        savedGameName: String?,
        savedDifficultyName: String?,
        previousGameName: String?,
        unlocksAlreadyUsed: Int,
        availableWidthDp: Float,
        availableHeightDp: Float,
        fontScale: Float,
        animationsEnabled: Boolean,
        skipColorGames: Boolean,
        random: Random = Random.Default
    ): Pair<ResolvedPuzzleDraw, List<String>> {
        val savedDifficulty = PuzzleDifficulty.entries.firstOrNull { it.name == savedDifficultyName }
            ?: DifficultySelector().select(unlocksAlreadyUsed)
        val (feasible, reasons) = feasibleGames(
            availableWidthDp = availableWidthDp,
            availableHeightDp = availableHeightDp,
            fontScale = fontScale,
            animationsEnabled = animationsEnabled,
            skipColorGames = skipColorGames,
            difficulty = savedDifficulty
        )
        val savedGame = PuzzleGame.entries.firstOrNull { it.name == savedGameName }
        val previousGame = PuzzleGame.entries.firstOrNull { it.name == previousGameName }
        return drawResolver.resolve(
            savedGame = savedGame,
            savedDifficulty = savedDifficulty,
            previousGame = previousGame,
            unlocksAlreadyUsed = unlocksAlreadyUsed,
            feasibleGames = feasible,
            random = random
        ) to reasons
    }

    fun newAttemptId(): String = UUID.randomUUID().toString()
    fun newSeed(random: Random = Random.Default): Long = random.nextLong()
}
