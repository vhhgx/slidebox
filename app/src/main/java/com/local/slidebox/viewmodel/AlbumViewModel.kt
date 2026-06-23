package com.local.slidebox.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.local.slidebox.data.MediaRepository
import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.data.sync.SyncAccount
import com.local.slidebox.data.sync.SyncRepository
import com.local.slidebox.data.sync.SyncPreview
import com.local.slidebox.data.sync.SyncRunResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AlbumUiState(
    val isLoading: Boolean = false,
    val isSyncing: Boolean = false,
    val albums: List<AlbumItem> = emptyList(),
    val syncAccounts: List<SyncAccount> = emptyList(),
    val selectedSyncAlbum: AlbumItem? = null,
    val pendingSyncAccountId: String? = null,
    val syncPreview: SyncPreview? = null,
    val lastSyncResult: SyncRunResult? = null,
    val error: String? = null
)

class AlbumViewModel(
    private val mediaRepository: MediaRepository,
    private val syncRepository: SyncRepository? = null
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

    fun openSyncChooser(album: AlbumItem) {
        val repository = syncRepository ?: run {
            _uiState.update { it.copy(error = "同步模块不可用") }
            return
        }
        viewModelScope.launch {
            val rules = repository.rulesForAlbum(album)
            val accounts = repository.accounts.first().filter { account -> rules.any { it.accountId == account.id } }
            if (accounts.isEmpty()) {
                _uiState.update { it.copy(error = "该相册还没有同步配置，请先到同步设置中配置") }
            } else {
                _uiState.update { it.copy(selectedSyncAlbum = album, syncAccounts = accounts, error = null) }
            }
        }
    }

    fun dismissSyncChooser() {
        _uiState.update { it.copy(selectedSyncAlbum = null, syncAccounts = emptyList(), syncPreview = null, pendingSyncAccountId = null) }
    }

    fun previewSelectedAlbumSync(accountId: String?) {
        val album = uiState.value.selectedSyncAlbum ?: return
        val repository = syncRepository ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncing = true, pendingSyncAccountId = accountId, error = null) }
            val preview = repository.previewAlbumSync(album, accountId)
            _uiState.update {
                it.copy(
                    isSyncing = false,
                    syncPreview = preview,
                    error = preview.errors.firstOrNull()
                )
            }
        }
    }

    fun clearSyncPreview() {
        _uiState.update { it.copy(syncPreview = null, pendingSyncAccountId = null) }
    }

    fun syncSelectedAlbum() {
        val album = uiState.value.selectedSyncAlbum ?: return
        val accountId = uiState.value.pendingSyncAccountId
        val repository = syncRepository ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncing = true, error = null) }
            val result = repository.syncAlbum(album, accountId)
            _uiState.update {
                it.copy(
                    isSyncing = false,
                    selectedSyncAlbum = null,
                    syncAccounts = emptyList(),
                    syncPreview = null,
                    pendingSyncAccountId = null,
                    lastSyncResult = result,
                    error = if (result.errors.isNotEmpty()) result.errors.first() else null
                )
            }
        }
    }

    fun onTrashRequestResult(granted: Boolean) {
        _uiState.update { state ->
            state.copy(
                lastSyncResult = state.lastSyncResult?.copy(
                    message = if (granted) "同步完成，已按系统确认移入回收站" else "同步完成，但回收站操作已取消",
                    pendingTrashIntent = null
                ),
                error = if (granted) null else "回收站操作已取消"
            )
        }
    }

    fun clearSyncResult() {
        _uiState.update { it.copy(lastSyncResult = null, error = null) }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }
}
