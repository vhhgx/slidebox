package com.local.slidebox.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.local.slidebox.data.MediaRepository
import com.local.slidebox.data.model.AlbumItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AlbumUiState(
    val isLoading: Boolean = false,
    val albums: List<AlbumItem> = emptyList(),
    val error: String? = null
)

class AlbumViewModel(
    private val mediaRepository: MediaRepository
) : ViewModel() {
    private val _uiState = MutableStateFlow(AlbumUiState())
    val uiState: StateFlow<AlbumUiState> = _uiState.asStateFlow()

    fun refresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            mediaRepository.loadAlbums()
                .onSuccess { albums -> _uiState.update { it.copy(isLoading = false, albums = albums) } }
                .onFailure { error -> _uiState.update { it.copy(isLoading = false, error = error.message ?: "读取相册失败") } }
        }
    }
}
