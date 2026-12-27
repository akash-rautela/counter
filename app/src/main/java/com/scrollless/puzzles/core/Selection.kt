package com.scrollless.puzzles.core

import com.scrollless.focus.ChallengeDifficulty
import kotlin.random.Random

/**
 * Puzzle Collection v7 deterministic difficulty selector:
 * - First unlock (`unlocksAlreadyUsed == 0`) -> [PuzzleDifficulty.LOW_HIGH]
 * - Second unlock (`unlocksAlreadyUsed >= 1`) -> [PuzzleDifficulty.HIGH]
 * Never lowers difficulty after failures or attempts.
 */
class DifficultySelector {
    fun select(unlocksAlreadyUsed: Int): PuzzleDifficulty =
        if (unlocksAlreadyUsed <= 0) PuzzleDifficulty.LOW_HIGH else PuzzleDifficulty.HIGH

    fun fromChallengeDifficulty(difficulty: ChallengeDifficulty): PuzzleDifficulty =
        when (difficulty) {
            ChallengeDifficulty.MODERATE -> PuzzleDifficulty.LOW_HIGH
            ChallengeDifficulty.HARD -> PuzzleDifficulty.HIGH
        }
}

/**
 * Uniform game selector among currently feasible games.
 * Never repeats [previousGame] when another feasible game exists.
 */
class GameSelector {
    fun select(
        feasibleGames: List<PuzzleGame>,
        previousGame: PuzzleGame?,
        random: Random
    ): PuzzleGame {
        require(feasibleGames.isNotEmpty()) { "At least one feasible game is required" }
        val pool = if (feasibleGames.size > 1 && previousGame != null) {
            feasibleGames.filter { it != previousGame }.ifEmpty { feasibleGames }
        } else {
            feasibleGames
        }
        return pool[random.nextInt(pool.size)]
    }
}

data class ResolvedPuzzleDraw(
    val game: PuzzleGame,
    val difficulty: PuzzleDifficulty,
    val replacedDueToInfeasibility: Boolean
)

/**
 * Resolves the draw for a Focus Lock attempt:
 * - Keeps saved (game, difficulty) across cancellation, restart, and reboot.
 * - If a saved game is no longer feasible on the current screen/accessibility config, picks
 *   another feasible game while preserving the EXACT same difficulty.
 * - Never reuses a cancelled attempt's seed (caller always generates a fresh seed per attempt).
 */
class PuzzleDrawResolver(
    private val difficultySelector: DifficultySelector = DifficultySelector(),
    private val gameSelector: GameSelector = GameSelector()
) {
    fun resolve(
        savedGame: PuzzleGame?,
        savedDifficulty: PuzzleDifficulty?,
        previousGame: PuzzleGame?,
        unlocksAlreadyUsed: Int,
        feasibleGames: List<PuzzleGame>,
        random: Random
    ): ResolvedPuzzleDraw {
        val difficulty = savedDifficulty ?: difficultySelector.select(unlocksAlreadyUsed)
        if (savedGame != null && savedGame in feasibleGames) {
            return ResolvedPuzzleDraw(
                game = savedGame,
                difficulty = difficulty,
                replacedDueToInfeasibility = false
            )
        }
        val game = gameSelector.select(feasibleGames, previousGame, random)
        return ResolvedPuzzleDraw(
            game = game,
            difficulty = difficulty,
            replacedDueToInfeasibility = savedGame != null
        )
    }
}
