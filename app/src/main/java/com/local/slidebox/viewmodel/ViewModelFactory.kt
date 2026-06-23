package com.local.slidebox.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.local.slidebox.data.AlbumRepository
import com.local.slidebox.data.MediaRepository
import com.local.slidebox.data.SortHistoryRepository
import com.local.slidebox.data.model.PhotoSourceType
import com.local.slidebox.data.sync.SyncRepository

class HomeViewModelFactory(
    private val mediaRepository: MediaRepository,
    private val albumRepository: AlbumRepository
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        @Suppress("UNCHECKED_CAST")
        return HomeViewModel(mediaRepository, albumRepository) as T
    }
}

class SortViewModelFactory(
    private val mediaRepository: MediaRepository,
    private val albumRepository: AlbumRepository,
    private val sortHistoryRepository: SortHistoryRepository,
    private val sourceType: PhotoSourceType,
    private val albumId: String?
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        @Suppress("UNCHECKED_CAST")
        return SortViewModel(mediaRepository, albumRepository, sortHistoryRepository, sourceType, albumId) as T
    }
}

class AlbumViewModelFactory(
    private val mediaRepository: MediaRepository,
    private val syncRepository: SyncRepository? = null
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        @Suppress("UNCHECKED_CAST")
        return AlbumViewModel(mediaRepository, syncRepository) as T
    }
}
