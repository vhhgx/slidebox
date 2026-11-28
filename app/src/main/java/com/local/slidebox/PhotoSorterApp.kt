package com.local.slidebox

import android.app.Application
import androidx.room.Room
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.ImageDecoderDecoder
import coil.memory.MemoryCache
import com.local.slidebox.data.AlbumRepository
import com.local.slidebox.data.MediaRepository
import com.local.slidebox.data.SortHistoryRepository
import com.local.slidebox.data.db.AppDatabase
import com.local.slidebox.data.sync.SyncRepository
import com.local.slidebox.data.sync.SyncTrashCleanupScheduler

class PhotoSorterApp : Application(), ImageLoaderFactory {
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
            .addMigrations(
                AppDatabase.MIGRATION_1_2,
                AppDatabase.MIGRATION_2_3,
                AppDatabase.MIGRATION_3_4,
                AppDatabase.MIGRATION_4_5,
                AppDatabase.MIGRATION_5_6,
                AppDatabase.MIGRATION_6_7,
                AppDatabase.MIGRATION_7_8
            )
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
            logDao = database.syncLogDao(),
            trashDao = database.syncTrashDao()
        )
        SyncTrashCleanupScheduler.schedule(this)
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .components {
            add(ImageDecoderDecoder.Factory())
        }
        .memoryCache {
            MemoryCache.Builder(this)
                .maxSizePercent(0.25)
                .build()
        }
        .crossfade(false)
        .build()
}
