package com.scrollless.puzzles.core

import com.scrollless.focus.ChallengeDifficulty
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SelectionTest {

    @Test
    fun difficultySelectorMapsUnlockCountAndChallengeDifficulty() {
        val selector = DifficultySelector()
        assertEquals(PuzzleDifficulty.LOW_HIGH, selector.select(unlocksAlreadyUsed = 0))
        assertEquals(PuzzleDifficulty.HIGH, selector.select(unlocksAlreadyUsed = 1))
        assertEquals(PuzzleDifficulty.HIGH, selector.select(unlocksAlreadyUsed = 2))
        assertEquals(PuzzleDifficulty.LOW_HIGH, selector.fromChallengeDifficulty(ChallengeDifficulty.MODERATE))
        assertEquals(PuzzleDifficulty.HIGH, selector.fromChallengeDifficulty(ChallengeDifficulty.HARD))
    }

    @Test
    fun gameSelectorAvoidsImmediateRepeatAcrossAllSixGames() {
        val selector = GameSelector()
        val rng = Random(42L)
        val all = PuzzleGame.entries
        assertEquals(6, all.size)
        repeat(100) {
            val prev = all[rng.nextInt(all.size)]
            val picked = selector.select(all, prev, rng)
            assertNotEquals(prev, picked)
        }
    }

    @Test
    fun drawResolverPreservesSavedDrawAndSwapsOnlyInfeasibleGameKeepingLevel() {
        val resolver = PuzzleDrawResolver()
        val all = PuzzleGame.entries
        val withoutStroop = all.filter { it != PuzzleGame.STROOP_TRAP }

        val kept = resolver.resolve(
            savedGame = PuzzleGame.PATH_MEMORY,
            savedDifficulty = PuzzleDifficulty.HIGH,
            previousGame = PuzzleGame.N_BACK,
            unlocksAlreadyUsed = 0,
            feasibleGames = all,
            random = Random(1L)
        )
        assertEquals(PuzzleGame.PATH_MEMORY, kept.game)
        assertEquals(PuzzleDifficulty.HIGH, kept.difficulty)
        assertFalse(kept.replacedDueToInfeasibility)

        val swapped = resolver.resolve(
            savedGame = PuzzleGame.STROOP_TRAP,
            savedDifficulty = PuzzleDifficulty.HIGH,
            previousGame = PuzzleGame.N_BACK,
            unlocksAlreadyUsed = 0,
            feasibleGames = withoutStroop,
            random = Random(2L)
        )
        assertNotEquals(PuzzleGame.STROOP_TRAP, swapped.game)
        assertNotEquals(PuzzleGame.N_BACK, swapped.game)
        assertEquals(PuzzleDifficulty.HIGH, swapped.difficulty)
        assertTrue(swapped.replacedDueToInfeasibility)
    }

    @Test
    fun skipColorGamesAndNoAnimationsExcludeExpectedGames() {
        val (games, _) = PuzzleManager.feasibleGames(
            availableWidthDp = 380f,
            availableHeightDp = 620f,
            fontScale = 1f,
            animationsEnabled = false,
            skipColorGames = true,
            difficulty = PuzzleDifficulty.HIGH
        )
        assertFalse(PuzzleGame.TRACK_THE_DOTS in games)
        assertFalse(PuzzleGame.STROOP_TRAP in games)
        assertTrue(PuzzleGame.MATH_CHAIN in games)
        assertTrue(PuzzleGame.N_BACK in games)
    }
}
