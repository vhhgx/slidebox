package com.local.slidebox.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SortActionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(action: SortActionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(actions: List<SortActionEntity>)

    @Query("SELECT * FROM sort_actions ORDER BY timestamp DESC LIMIT :limit")
    fun recent(limit: Int = 100): Flow<List<SortActionEntity>>
}
