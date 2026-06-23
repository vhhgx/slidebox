package com.local.slidebox

import android.app.Application
import androidx.room.Room
import com.local.slidebox.data.AlbumRepository
import com.local.slidebox.data.MediaRepository
import com.local.slidebox.data.SortHistoryRepository
import com.local.slidebox.data.db.AppDatabase
import com.local.slidebox.data.sync.SyncRepository

class PhotoSorterApp : Application() {
    lateinit var database: AppDatabase
        private set

    lateinit var mediaRepository: MediaRepository
        private set

    lateinit var albumRepository: AlbumRepository
        private set

    lateinit var sortHistoryRepository: SortHistoryRepository
        private set

    lateinit var syncRepository: SyncRepository
        private set

    override fun onCreate() {
        super.onCreate()
        database = Room.databaseBuilder(this, AppDatabase::class.java, "photo_sorter.db")
            .addMigrations(AppDatabase.MIGRATION_1_2)
            .build()
        mediaRepository = MediaRepository(this)
        albumRepository = AlbumRepository(this)
        sortHistoryRepository = SortHistoryRepository(database.sortActionDao())
        syncRepository = SyncRepository(
            context = this,
            mediaRepository = mediaRepository,
            accountDao = database.syncAccountDao(),
            targetDao = database.syncTargetDao(),
            ruleDao = database.syncRuleDao(),
            fileStateDao = database.syncFileStateDao(),
            logDao = database.syncLogDao()
        )
    }
}
