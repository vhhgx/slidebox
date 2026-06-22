package com.local.slidebox.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [SortActionEntity::class],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun sortActionDao(): SortActionDao
}
