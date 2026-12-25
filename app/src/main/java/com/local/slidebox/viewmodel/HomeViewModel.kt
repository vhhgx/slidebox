package com.local.slidebox.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.local.slidebox.data.AlbumRepository
import com.local.slidebox.data.MediaRepository
import com.local.slidebox.data.model.AlbumItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.local.slidebox.data.uncategorizedCount
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val CAMERA_ALBUM_ID = "DCIM/Camera/"

data class HomeUiState(
    val isLoading: Boolean = false,
    val albums: List<AlbumItem> = emptyList(),
    val targetAlbums: List<AlbumItem> = emptyList(),
    val recentCount: Int = 0,
    val allPhotoCount: Int = 0,
    val uncategorizedCount: Int = 0,
    val cameraCount: Int = 0,
    val hasPermission: Boolean = false,
    val error: String? = null
)

class HomeViewModel(
    private val mediaRepository: MediaRepository,
    private val albumRepository: AlbumRepository
) : ViewModel() {
    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private var loading: Job? = null

    init {
        viewModelScope.launch {
            albumRepository.targetAlbums.collect { targets ->
                _uiState.update { it.copy(targetAlbums = targets, uncategorizedCount = it.albums.uncategorizedCount(targets.map { album -> album.relativePath }.toSet())) }
            }
        }
    }

    fun refresh(hasPermission: Boolean) {
        loading?.cancel()
        if (!hasPermission) {
            _uiState.update { HomeUiState(targetAlbums = it.targetAlbums) }
            return
        }
        loading = viewModelScope.launch {
            _uiState.update { it.copy(hasPermission = true, isLoading = it.albums.isEmpty(), error = null) }
            val albumsResult = mediaRepository.loadAlbums()
            val albums = albumsResult.getOrElse { error ->
                _uiState.update { it.copy(isLoading = false, error = error.message ?: "读取相册失败") }
                return@launch
            }
            val allCount = albums.sumOf { it.photoCount }
            val recentCount = minOf(allCount, MediaRepository.RECENT_LIMIT)
            val cameraCount = albums.firstOrNull { it.relativePath.equals(CAMERA_ALBUM_ID, ignoreCase = true) }?.photoCount ?: 0
            _uiState.update {
                it.copy(
                    isLoading = false,
                    albums = albums,
                    allPhotoCount = allCount,
                    recentCount = recentCount,
                    uncategorizedCount = albums.uncategorizedCount(it.targetAlbums.map { album -> album.relativePath }.toSet()),
                    cameraCount = cameraCount,
                    error = null
                )
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }
}
