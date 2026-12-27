package com.scrollless.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [DailyStats::class, FocusState::class],
    version = 4,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun statsDao(): StatsDao
    abstract fun focusStateDao(): FocusStateDao

    companion object {
        private const val DB_NAME = "scrollless.db"

        /**
         * Non-destructive migration v1 -> v2 adding the single-row `focus_state` table.
         * Leaves `daily_stats` completely untouched.
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `focus_state` (
                        `id` INTEGER NOT NULL,
                        `cycleId` INTEGER NOT NULL,
                        `focusLockEnabled` INTEGER NOT NULL,
                        `consentVersion` INTEGER NOT NULL,
                        `consentTimestamp` INTEGER NOT NULL,
                        `configuredAllowance` INTEGER NOT NULL,
                        `pendingAllowance` INTEGER,
                        `pendingEnabledState` INTEGER,
                        `pendingTrackingState` INTEGER,
                        `activeTimeUsed` INTEGER NOT NULL,
                        `currentState` TEXT NOT NULL,
                        `warningShown` INTEGER NOT NULL,
                        `graceRemaining` INTEGER NOT NULL,
                        `graceStartCheckpoint` INTEGER NOT NULL,
                        `puzzleUnlocksUsed` INTEGER NOT NULL,
                        `puzzleFailureCount` INTEGER NOT NULL,
                        `activeAttemptId` TEXT,
                        `cooldownRemaining` INTEGER NOT NULL,
                        `cooldownStartCheckpoint` INTEGER NOT NULL,
                        `lastRewardAttemptId` TEXT,
                        `puzzleBudgetRemaining` INTEGER NOT NULL,
                        `emergencyBudgetRemaining` INTEGER NOT NULL,
                        `emergencyUsed` INTEGER NOT NULL,
                        `lastWallClockCheckpoint` INTEGER NOT NULL,
                        `lastElapsedRealtimeCheckpoint` INTEGER NOT NULL,
                        `lastKnownBootIdentity` INTEGER NOT NULL,
                        `lastAcceptedCycleAnchorWallMs` INTEGER NOT NULL,
                        `clockUnverified` INTEGER NOT NULL,
                        `overlayFallbackActive` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
            }
        }

        /**
         * Non-destructive migration v2 -> v3 adding Puzzle Collection v6 draw persistence
         * and attempt audit metadata columns to `focus_state`.
         */
        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `focus_state` ADD COLUMN `savedGame` TEXT")
                db.execSQL("ALTER TABLE `focus_state` ADD COLUMN `savedDifficulty` TEXT")
                db.execSQL("ALTER TABLE `focus_state` ADD COLUMN `previousGame` TEXT")
                db.execSQL("ALTER TABLE `focus_state` ADD COLUMN `attemptPhase` TEXT")
                db.execSQL("ALTER TABLE `focus_state` ADD COLUMN `lastAttemptSeed` INTEGER")
                db.execSQL("ALTER TABLE `focus_state` ADD COLUMN `lastCancelledReason` TEXT")
            }
        }

        /**
         * Non-destructive migration v3 -> v4 adding deferred "Skip colour games" setting
         * columns for Puzzle Collection v7 Stroop Trap accessibility.
         */
        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `focus_state` ADD COLUMN `skipColorGamesEffective` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `focus_state` ADD COLUMN `pendingSkipColorGames` INTEGER")
            }
        }

        @Volatile
        private var instance: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    DB_NAME
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
