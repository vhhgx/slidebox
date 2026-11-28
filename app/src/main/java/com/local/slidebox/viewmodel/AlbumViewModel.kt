package com.local.slidebox.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.local.slidebox.data.MediaRepository
import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.data.sync.SyncAccount
import com.local.slidebox.data.sync.SyncConflictPolicy
import com.local.slidebox.data.sync.SyncDeletionApproval
import com.local.slidebox.data.sync.SyncProgress
import com.local.slidebox.data.sync.SyncRepository
import com.local.slidebox.data.sync.SyncPreview
import com.local.slidebox.data.sync.SyncRunResult
import com.local.slidebox.data.sync.SyncOperationStatus
import com.local.slidebox.data.sync.SyncOperationType
import com.local.slidebox.data.sync.SyncTrashPermissionResultHandler
import com.local.slidebox.data.sync.hasBlockingErrors
import com.local.slidebox.data.sync.isReadyToExecute
import com.local.slidebox.data.sync.toDisplayText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

data class AlbumSyncBadgeInfo(
    val configured: Boolean,
    val hasSynced: Boolean,
    val subtitle: String
)

data class AlbumUiState(
    val isLoading: Boolean = false,
    val isSyncing: Boolean = false,
    val syncProgress: SyncProgress? = null,
    val syncStatusText: String? = null,
    val albums: List<AlbumItem> = emptyList(),
    val configuredSyncAlbumIds: Set<String> = emptySet(),
    val albumSyncInfo: Map<String, AlbumSyncBadgeInfo> = emptyMap(),
    val syncingAlbumId: String? = null,
    val syncAccounts: List<SyncAccount> = emptyList(),
    val selectedSyncAlbum: AlbumItem? = null,
    val pendingSyncAccountId: String? = null,
    val syncPreview: SyncPreview? = null,
    val lastSyncResult: SyncRunResult? = null,
    val conflictPolicies: Map<String, SyncConflictPolicy> = emptyMap(),
    val pendingAuthorizationResolutionLogIds: Set<String> = emptySet(),
    val error: String? = null
)

class AlbumViewModel(
    private val mediaRepository: MediaRepository,
    private val syncRepository: SyncRepository? = null
) : ViewModel() {
    private val _uiState = MutableStateFlow(AlbumUiState())
    val uiState: StateFlow<AlbumUiState> = _uiState.asStateFlow()
    private var previewJob: Job? = null
    private var previewRequestId: Long = 0L

    init {
        syncRepository?.let { repository ->
            viewModelScope.launch {
                combine(repository.rules, repository.accounts) { rules, accounts ->
                    val accountsById = accounts.associateBy { it.id }
                    val albumRules = rules.filter { it.enabled && it.targetId.startsWith("album:") }
                    val configuredIds = albumRules
                        .map { it.targetId.removePrefix("album:") }
                        .toSet()
                    val infoMap = albumRules
                        .groupBy { it.targetId.removePrefix("album:") }
                        .mapValues { (_, grouped) ->
                            val primary = grouped.first()
                            val account = accountsById[primary.accountId]
                            val prefix = account?.protocol?.name ?: "SYNC"
                            val pathLabel = primary.remotePath.ifBlank { primary.targetName }
                            AlbumSyncBadgeInfo(
                                configured = true,
                                hasSynced = grouped.any { it.lastSyncAt != null },
                                subtitle = "$prefix · $pathLabel"
                            )
                        }
                    configuredIds to infoMap
                }.collect { (configuredIds, infoMap) ->
                    _uiState.update { state ->
                        state.copy(
                            configuredSyncAlbumIds = configuredIds,
                            albumSyncInfo = infoMap
                        )
                    }
                }
            }
            viewModelScope.launch {
                repository.syncProgress.collect { progress ->
                    _uiState.update {
                        it.copy(
                            syncProgress = progress,
                            syncStatusText = progress?.toDisplayText() ?: it.syncStatusText
                        )
                    }
                }
            }
        }
    }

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
        if (_uiState.value.isSyncing) return
        invalidatePreviewRequest()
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
        invalidatePreviewRequest()
        _uiState.update {
            it.copy(
                selectedSyncAlbum = null,
                syncAccounts = emptyList(),
                syncPreview = null,
                conflictPolicies = emptyMap(),
                pendingSyncAccountId = null,
                isSyncing = false,
                syncStatusText = null
            )
        }
    }

    fun previewSelectedAlbumSync(accountId: String?) {
        val album = uiState.value.selectedSyncAlbum ?: return
        val repository = syncRepository ?: return
        requestAlbumPreview(repository, album, accountId, emptyMap())
    }

    fun clearSyncPreview() {
        invalidatePreviewRequest()
        _uiState.update {
            it.copy(
                syncPreview = null,
                conflictPolicies = emptyMap(),
                pendingSyncAccountId = null,
                isSyncing = false,
                syncStatusText = null
            )
        }
    }

    fun syncSelectedAlbum(deletionApproval: SyncDeletionApproval?) {
        val currentState = uiState.value
        if (currentState.isSyncing) return
        val album = currentState.selectedSyncAlbum ?: return
        val accountId = currentState.pendingSyncAccountId
        val repository = syncRepository ?: return
        val preview = currentState.syncPreview ?: return
        preview.takeIf { it.hasBlockingErrors() }?.let {
            _uiState.update { it.copy(error = preview.errors.firstOrNull() ?: "同步预检未通过") }
            return
        }
        val frozenPolicies = currentState.conflictPolicies.toMap()
        val expectedPlanFingerprint = preview.planFingerprint
        invalidatePreviewRequest()
        _uiState.update {
            it.copy(
                isSyncing = true,
                syncingAlbumId = album.id,
                selectedSyncAlbum = null,
                syncAccounts = emptyList(),
                syncPreview = null,
                conflictPolicies = emptyMap(),
                pendingSyncAccountId = null,
                error = null
            )
        }
        viewModelScope.launch {
            val result = repository.syncAlbum(
                album,
                accountId,
                frozenPolicies,
                deletionApproval,
                expectedPlanFingerprint
            )
            val pendingLogId = if (result.pendingTrashIntent != null || result.pendingTrashCount > 0) {
                repository.latestPendingAuthorizationLog()?.id
            } else {
                null
            }
            _uiState.update {
                it.copy(
                    isSyncing = false,
                    syncingAlbumId = null,
                    selectedSyncAlbum = null,
                    syncAccounts = emptyList(),
                    syncPreview = null,
                    conflictPolicies = emptyMap(),
                    pendingSyncAccountId = null,
                    lastSyncResult = result,
                    pendingAuthorizationResolutionLogIds = pendingLogId?.let(::setOf).orEmpty(),
                    error = null
                )
            }
        }
    }

    fun cancelSync() {
        if (previewJob?.isActive == true) {
            clearSyncPreview()
        } else {
            syncRepository?.cancelCurrentSync()
        }
    }

    fun setConflictPolicy(selectionKey: String, policy: SyncConflictPolicy) {
        val state = _uiState.value
        val repository = syncRepository ?: return
        val album = state.selectedSyncAlbum ?: return
        if (state.isSyncing || state.syncPreview == null) return
        requestAlbumPreview(
            repository = repository,
            album = album,
            accountId = state.pendingSyncAccountId,
            policies = state.conflictPolicies + (selectionKey to policy)
        )
    }

    private fun requestAlbumPreview(
        repository: SyncRepository,
        album: AlbumItem,
        accountId: String?,
        policies: Map<String, SyncConflictPolicy>
    ) {
        invalidatePreviewRequest()
        val requestId = previewRequestId
        _uiState.update {
            it.copy(
                isSyncing = true,
                syncStatusText = "正在生成同步预览",
                selectedSyncAlbum = album,
                pendingSyncAccountId = accountId,
                syncPreview = null,
                conflictPolicies = policies,
                error = null
            )
        }
        previewJob = viewModelScope.launch {
            val preview = repository.previewAlbumSync(album, accountId, policies)
            if (requestId != previewRequestId) return@launch
            val state = _uiState.value
            if (state.selectedSyncAlbum?.id != album.id || state.pendingSyncAccountId != accountId) {
                return@launch
            }
            val resolvedPolicies = preview.conflictItems.associate { item ->
                item.selectionKey to (policies[item.selectionKey] ?: item.policy)
            }
            _uiState.update {
                it.copy(
                    isSyncing = false,
                    syncStatusText = null,
                    syncPreview = preview,
                    conflictPolicies = resolvedPolicies,
                    error = null
                )
            }
            previewJob = null
        }
    }

    private fun invalidatePreviewRequest() {
        previewRequestId++
        previewJob?.cancel()
        previewJob = null
    }

    fun prepareRetryPlan() {
        val repository = syncRepository ?: return
        val retryPlan = _uiState.value.lastSyncResult?.retryPlan ?: return
        viewModelScope.launch {
            if (retryPlan.isReadyToExecute()) {
                _uiState.update { it.copy(isSyncing = true, syncStatusText = "正在重试失败项", error = null) }
                val result = repository.executeRetryPlan(retryPlan)
                _uiState.update { state ->
                    state.copy(
                        isSyncing = false,
                        syncStatusText = null,
                        lastSyncResult = result,
                        error = result.errors.firstOrNull()
                    )
                }
                return@launch
            }
            _uiState.update { it.copy(isSyncing = true, syncStatusText = "正在检查可重试项", error = null) }
            val prepared = repository.prepareRetryPlan(retryPlan)
            val message = if (prepared.operations.isEmpty()) {
                "重试预检未通过，没有可安全重试的项目"
            } else {
                "重试预检完成，可执行重试 ${prepared.operations.size} 项"
            }
            _uiState.update { state ->
                state.copy(
                    isSyncing = false,
                    syncStatusText = null,
                    lastSyncResult = state.lastSyncResult?.copy(
                        message = message,
                        retryPlan = prepared
                    ),
                    error = prepared.warnings.firstOrNull()
                )
            }
        }
    }

    fun onTrashRequestResult(granted: Boolean) {
        val repository = syncRepository ?: return
        viewModelScope.launch {
            val state = _uiState.value
            val currentRequest = state.lastSyncResult?.pendingTrashRequests?.firstOrNull()
            val pendingOperationIds = currentRequest?.operationIds ?: state.lastSyncResult
                ?.operationResults
                ?.filter {
                    it.operation.type == SyncOperationType.TRASH_LOCAL &&
                        it.status == SyncOperationStatus.PENDING_AUTHORIZATION
                }
                ?.map { it.operation.id }
                ?.toSet()
                .orEmpty()
            val resolution = repository.resolvePendingMediaTrash(pendingOperationIds, granted)
            val update = state.lastSyncResult?.let {
                SyncTrashPermissionResultHandler.applyResolution(it, resolution)
            }
            val hasRemainingRequests = update?.result?.pendingTrashRequests?.isNotEmpty() == true
            if (!hasRemainingRequests) {
                repository.resolvePendingAuthorizationLogs(state.pendingAuthorizationResolutionLogIds)
            }
            _uiState.update {
                it.copy(
                    lastSyncResult = update?.result,
                    pendingAuthorizationResolutionLogIds = if (hasRemainingRequests) {
                        state.pendingAuthorizationResolutionLogIds
                    } else {
                        emptySet()
                    },
                    error = update?.error
                )
            }
        }
    }

    fun clearSyncResult() {
        _uiState.update { it.copy(lastSyncResult = null, error = null) }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }
}
