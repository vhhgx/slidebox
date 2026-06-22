package com.local.slidebox

import android.app.Application
import androidx.room.Room
import com.local.slidebox.data.AlbumRepository
import com.local.slidebox.data.MediaRepository
import com.local.slidebox.data.SortHistoryRepository
import com.local.slidebox.data.db.AppDatabase

class PhotoSorterApp : Application() {
    lateinit var database: AppDatabase
        private set

    lateinit var mediaRepository: MediaRepository
        private set

    lateinit var albumRepository: AlbumRepository
        private set

    lateinit var sortHistoryRepository: SortHistoryRepository
        private set

    override fun onCreate() {
        super.onCreate()
        database = Room.databaseBuilder(this, AppDatabase::class.java, "photo_sorter.db").build()
        mediaRepository = MediaRepository(this)
        albumRepository = AlbumRepository(this)
        sortHistoryRepository = SortHistoryRepository(database.sortActionDao())
    }
}
