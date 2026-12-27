package com.local.slidebox.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.local.slidebox.data.AlbumRepository
import com.local.slidebox.data.MediaRepository
import com.local.slidebox.data.albumKey
import com.local.slidebox.data.galleryPath
import com.local.slidebox.data.model.AlbumItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

data class AlbumSyncBadgeInfo(val hasSynced: Boolean, val enabled: Boolean)

data class AlbumUiState(
    val isLoading: Boolean = true,
    val albums: List<AlbumItem> = emptyList(),
    val albumSyncInfo: Map<String, AlbumSyncBadgeInfo> = emptyMap(),
    val error: String? = null
)

class AlbumViewModel(
    private val mediaRepository: MediaRepository,
    private val albumRepository: AlbumRepository
) : ViewModel() {
    private val media = MutableStateFlow<List<AlbumItem>?>(null)
    private val error = MutableStateFlow<String?>(null)
    private var albumJob: Job? = null

    // Coalesce rule and MediaStore updates once, away from scroll and layout.
    val uiState = combine(media, albumRepository.library, error) { rows, library, failure ->
        val badges = library.rules.filterNot { it.options.archived }.groupBy { it.galleryPath()?.albumKey() }
            .mapNotNull { (key, rules) ->
                key?.let { it to AlbumSyncBadgeInfo(rules.any { rule -> rule.lastSyncAt != null }, rules.any { rule -> rule.active }) }
            }.toMap()
        AlbumUiState(rows == null, library.merge(rows.orEmpty()), badges, failure)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, AlbumUiState())

    fun refresh(hasPermission: Boolean) {
        albumJob?.cancel()
        error.value = null
        if (!hasPermission) {
            media.value = emptyList()
            return
        }
        albumJob = viewModelScope.launch {
            mediaRepository.loadAlbums().onSuccess { media.value = it }
                .onFailure {
                    if (it is CancellationException) throw it
                    media.value = emptyList()
                    error.value = it.message ?: "无法读取相册"
                }
        }
    }

    fun create(name: String) = change { albumRepository.createAlbum(name).getOrThrow() }

    fun toggleResident(album: AlbumItem) = change { albumRepository.setResident(album.relativePath, !album.resident) }
    fun togglePin(album: AlbumItem) = change { albumRepository.setPinned(album.relativePath, !album.pinned) }

    private fun change(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                error.value = null
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error.value = e.message ?: "无法保存相册选项"
            }
        }
    }
}
