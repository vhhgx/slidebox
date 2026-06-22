package com.local.slidebox.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.local.slidebox.data.AlbumRepository
import com.local.slidebox.data.MediaRepository
import com.local.slidebox.data.model.AlbumItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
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

    init {
        viewModelScope.launch {
            albumRepository.targetAlbums.collect { targets ->
                _uiState.update { it.copy(targetAlbums = targets) }
            }
        }
    }

    fun refresh(hasPermission: Boolean) {
        _uiState.update { it.copy(hasPermission = hasPermission, error = null) }
        if (!hasPermission) return

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val albumsResult = mediaRepository.loadAlbums()
            val albums = albumsResult.getOrElse { error ->
                _uiState.update { it.copy(isLoading = false, error = error.message ?: "读取相册失败") }
                return@launch
            }
            val targets = albumRepository.targetAlbums.first()
            val targetPaths = targets.map { it.relativePath }.toSet()
            val allCount = mediaRepository.countAllPhotos().getOrDefault(0)
            val recentCount = mediaRepository.countRecentPhotos().getOrDefault(0)
            val unclassifiedCount = mediaRepository.countUncategorizedPhotos(targetPaths).getOrDefault(0)
            val cameraCount = albums.firstOrNull { it.relativePath.equals(CAMERA_ALBUM_ID, ignoreCase = true) }?.photoCount ?: 0
            _uiState.update {
                it.copy(
                    isLoading = false,
                    albums = albums,
                    allPhotoCount = allCount,
                    recentCount = recentCount,
                    uncategorizedCount = unclassifiedCount,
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
