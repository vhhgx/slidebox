package com.local.slidebox.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.local.slidebox.data.MediaRepository
import com.local.slidebox.data.db.SyncLogEntity
import com.local.slidebox.data.sync.SyncAccount
import com.local.slidebox.data.sync.SyncAccountDraft
import com.local.slidebox.data.sync.SyncConnectionTestResult
import com.local.slidebox.data.sync.SyncMode
import com.local.slidebox.data.sync.SyncRepository
import com.local.slidebox.data.sync.SyncPreview
import com.local.slidebox.data.sync.SyncRule
import com.local.slidebox.data.sync.SyncRunResult
import com.local.slidebox.data.sync.SyncRuleDraft
import com.local.slidebox.data.sync.SyncSettingsSnapshot
import com.local.slidebox.data.sync.SyncTarget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SyncSettingsUiState(
    val isLoading: Boolean = true,
    val isTesting: Boolean = false,
    val isSyncing: Boolean = false,
    val syncStatusText: String? = null,
    val accounts: List<SyncAccount> = emptyList(),
    val targets: List<SyncTarget> = emptyList(),
    val rules: List<SyncRule> = emptyList(),
    val recentLogs: List<SyncLogEntity> = emptyList(),
    val selectedSyncTarget: SyncTarget? = null,
    val syncAccounts: List<SyncAccount> = emptyList(),
    val pendingSyncAccountId: String? = null,
    val syncPreview: SyncPreview? = null,
    val lastSyncResult: SyncRunResult? = null,
    val message: String? = null,
    val error: String? = null
)

class SyncSettingsViewModel(
    private val syncRepository: SyncRepository,
    private val mediaRepository: MediaRepository
) : ViewModel() {
    private val albumFlow = MutableStateFlow(emptyList<com.local.slidebox.data.model.AlbumItem>())
    private val _uiState = MutableStateFlow(SyncSettingsUiState())
    val uiState: StateFlow<SyncSettingsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            albumFlow.value = mediaRepository.loadAlbums().getOrDefault(emptyList())
        }
        viewModelScope.launch {
            syncRepository.observeSettingsState(albumFlow).collect { snapshot -> applySnapshot(snapshot) }
        }
        viewModelScope.launch {
            syncRepository.logs.collect { logs ->
                _uiState.update { it.copy(recentLogs = logs) }
            }
        }
    }

    fun refreshAlbums() {
        viewModelScope.launch {
            albumFlow.value = mediaRepository.loadAlbums().getOrDefault(emptyList())
        }
    }

    fun saveAccount(draft: SyncAccountDraft) {
        viewModelScope.launch {
            _uiState.update { it.copy(isTesting = true, error = null, message = null) }
            syncRepository.saveAccountAfterTest(draft)
                .onSuccess { _uiState.update { state -> state.copy(isTesting = false, message = "账号已保存") } }
                .onFailure { error -> _uiState.update { state -> state.copy(isTesting = false, error = error.message ?: "账号连接失败") } }
        }
    }

    fun testAccount(draft: SyncAccountDraft) {
        viewModelScope.launch {
            _uiState.update { it.copy(isTesting = true, error = null, message = null) }
            val result: SyncConnectionTestResult = syncRepository.testConnection(draft)
            _uiState.update {
                it.copy(
                    isTesting = false,
                    message = if (result.success) result.message else null,
                    error = if (result.success) null else result.message
                )
            }
        }
    }

    fun deleteAccount(accountId: String) {
        viewModelScope.launch { syncRepository.deleteAccount(accountId) }
    }

    fun saveRule(accountId: String, target: SyncTarget, remotePath: String, mode: SyncMode, enabled: Boolean) {
        viewModelScope.launch {
            syncRepository.saveRule(SyncRuleDraft(accountId, target, remotePath, mode, enabled))
                .onSuccess { _uiState.update { state -> state.copy(message = "同步规则已保存", error = null) } }
                .onFailure { error -> _uiState.update { state -> state.copy(error = error.message ?: "保存同步规则失败") } }
        }
    }

    fun addDirectoryTarget(name: String, uri: Uri) {
        viewModelScope.launch {
            val target = syncRepository.directoryTarget(name, uri)
            syncRepository.saveTarget(target)
            val account = _uiState.value.accounts.firstOrNull()
            if (account == null) {
                _uiState.update { it.copy(message = "目录已添加，请先添加同步账号再配置规则", error = null) }
            } else {
                syncRepository.saveRule(SyncRuleDraft(account.id, target, account.defaultRemoteRoot ?: "/${target.name}", SyncMode.PHONE_TO_REMOTE_MOVE, enabled = false))
                    .onSuccess { _uiState.update { state -> state.copy(message = "目录已添加", error = null) } }
                    .onFailure { error -> _uiState.update { state -> state.copy(error = error.message ?: "添加目录失败") } }
            }
        }
    }

    fun openSyncChooser(target: SyncTarget) {
        viewModelScope.launch {
            val enabledRules = _uiState.value.rules.filter { it.targetId == target.id && it.enabled }
            val accounts = syncRepository.accounts.first().filter { account -> enabledRules.any { it.accountId == account.id } }
            if (accounts.isEmpty()) {
                _uiState.update { it.copy(error = "该同步对象还没有启用的账号规则") }
            } else {
                _uiState.update { it.copy(selectedSyncTarget = target, syncAccounts = accounts, error = null) }
            }
        }
    }

    fun dismissSyncChooser() {
        _uiState.update { it.copy(selectedSyncTarget = null, syncAccounts = emptyList(), syncPreview = null, pendingSyncAccountId = null) }
    }

    fun previewSelectedTargetSync(accountId: String?) {
        val target = _uiState.value.selectedSyncTarget ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncing = true, syncStatusText = "正在生成同步预览", pendingSyncAccountId = accountId, error = null) }
            val preview = syncRepository.previewTargetSync(target, accountId)
            _uiState.update {
                it.copy(
                    isSyncing = false,
                    syncStatusText = null,
                    syncPreview = preview,
                    error = preview.errors.firstOrNull()
                )
            }
        }
    }

    fun clearSyncPreview() {
        _uiState.update { it.copy(syncPreview = null, pendingSyncAccountId = null) }
    }

    fun syncSelectedTarget() {
        val target = _uiState.value.selectedSyncTarget ?: return
        val accountId = _uiState.value.pendingSyncAccountId
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncing = true, syncStatusText = "正在同步 ${target.name}", error = null) }
            val result = syncRepository.syncTarget(target, accountId)
            _uiState.update {
                it.copy(
                    isSyncing = false,
                    syncStatusText = null,
                    selectedSyncTarget = null,
                    syncAccounts = emptyList(),
                    syncPreview = null,
                    pendingSyncAccountId = null,
                    lastSyncResult = result,
                    error = result.errors.firstOrNull()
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

    fun clearMessages() {
        _uiState.update { it.copy(message = null, error = null) }
    }

    private fun applySnapshot(snapshot: SyncSettingsSnapshot) {
        _uiState.update {
            it.copy(
                isLoading = false,
                accounts = snapshot.accounts,
                targets = snapshot.targets,
                rules = snapshot.rules
            )
        }
    }
}

class SyncSettingsViewModelFactory(
    private val syncRepository: SyncRepository,
    private val mediaRepository: MediaRepository
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        @Suppress("UNCHECKED_CAST")
        return SyncSettingsViewModel(syncRepository, mediaRepository) as T
    }
}
