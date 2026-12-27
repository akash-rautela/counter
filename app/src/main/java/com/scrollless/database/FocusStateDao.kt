package com.scrollless.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface FocusStateDao {

    @Query("SELECT * FROM focus_state WHERE id = 1 LIMIT 1")
    suspend fun get(): FocusState?

    @Query("SELECT * FROM focus_state WHERE id = 1 LIMIT 1")
    fun observe(): Flow<FocusState?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: FocusState)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(state: FocusState)

    @Transaction
    suspend fun getOrInit(): FocusState {
        val existing = get()
        if (existing != null) return existing
        val initial = FocusState()
        insertIfAbsent(initial)
        return get() ?: initial
    }

    @Transaction
    suspend fun update(transform: (FocusState) -> FocusState): FocusState {
        val current = getOrInit()
        val updated = transform(current).copy(id = FocusState.SINGLE_ROW_ID)
        if (updated != current) {
            upsert(updated)
        }
        return updated
    }
}
