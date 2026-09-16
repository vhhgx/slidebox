package com.local.slidebox.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.local.slidebox.data.MediaRepository
import com.local.slidebox.data.db.SyncLogDetailEntity
import com.local.slidebox.data.db.SyncLogEntity
import com.local.slidebox.data.db.SyncTrashRecordEntity
import com.local.slidebox.data.sync.SyncAccount
import com.local.slidebox.data.sync.SyncAccountDraft
import com.local.slidebox.data.sync.SyncConnectionTestResult
import com.local.slidebox.data.sync.SyncDeletionApproval
import com.local.slidebox.data.sync.SyncMode
import com.local.slidebox.data.sync.SyncProgress
import com.local.slidebox.data.sync.SyncRepository
import com.local.slidebox.data.sync.SyncPreview
import com.local.slidebox.data.sync.SyncRule
import com.local.slidebox.data.sync.SyncConflictPolicy
import com.local.slidebox.data.sync.SyncRunResult
import com.local.slidebox.data.sync.SyncRuleDraft
import com.local.slidebox.data.sync.SyncScheduleSettings
import com.local.slidebox.data.sync.SyncSafetySettings
import com.local.slidebox.data.sync.SyncSettingsSnapshot
import com.local.slidebox.data.sync.SyncTarget
import com.local.slidebox.data.sync.SyncTrashPermissionResultHandler
import com.local.slidebox.data.sync.TrashRestoreConflictPolicy
import com.local.slidebox.data.sync.SyncRunStatus
import com.local.slidebox.data.sync.SyncOperationStatus
import com.local.slidebox.data.sync.SyncOperationType
import com.local.slidebox.data.sync.hasBlockingErrors
import com.local.slidebox.data.sync.isReadyToExecute
import com.local.slidebox.data.sync.toDisplayText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

data class SyncSettingsUiState(
    val isLoading: Boolean = true,
    val isTesting: Boolean = false,
    val isSyncing: Boolean = false,
    val syncProgress: SyncProgress? = null,
    val syncStatusText: String? = null,
    val accounts: List<SyncAccount> = emptyList(),
    val targets: List<SyncTarget> = emptyList(),
    val rules: List<SyncRule> = emptyList(),
    val recentLogs: List<SyncLogEntity> = emptyList(),
    val pendingAuthorizationLog: SyncLogEntity? = null,
    val pendingAuthorizationResolutionLogIds: Set<String> = emptySet(),
    val selectedSyncTarget: SyncTarget? = null,
    val syncAccounts: List<SyncAccount> = emptyList(),
    val pendingSyncAccountId: String? = null,
    val isReviewingAllTwoWayRules: Boolean = false,
    val syncPreview: SyncPreview? = null,
    val conflictPolicies: Map<String, SyncConflictPolicy> = emptyMap(),
    val lastSyncResult: SyncRunResult? = null,
    val selectedSyncLog: SyncLogEntity? = null,
    val selectedSyncLogDetails: List<SyncLogDetailEntity> = emptyList(),
    val backgroundTwoWaySyncEnabled: Boolean = false,
    val syncScheduleSettings: SyncScheduleSettings = SyncScheduleSettings.DEFAULT,
    val syncSafetySettings: SyncSafetySettings = SyncSafetySettings.DEFAULT,
    val trashRecords: List<SyncTrashRecordEntity> = emptyList(),
    val isTrashActionRunning: Boolean = false,
    val pendingTrashRestoreIntent: android.app.PendingIntent? = null,
    val pendingTrashRestoreRecordIds: Set<String> = emptySet(),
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
    private var previewJob: Job? = null
    private var previewRequestId: Long = 0L

    init {
        viewModelScope.launch {
            syncRepository.recoverInterruptedTrashOperations()
        }
        viewModelScope.launch {
            albumFlow.value = mediaRepository.loadAlbums().getOrDefault(emptyList())
        }
        viewModelScope.launch {
            syncRepository.observeSettingsState(albumFlow).collect { snapshot -> applySnapshot(snapshot) }
        }
        viewModelScope.launch {
            syncRepository.logs.collect { logs ->
                _uiState.update {
                    it.copy(
                        recentLogs = logs,
                        pendingAuthorizationLog = logs.firstOrNull { log ->
                            log.pendingAuthorization > 0 && !log.pendingAuthorizationResolved
                        }
                    )
                }
            }
        }
        viewModelScope.launch {
            syncRepository.syncProgress.collect { progress ->
                _uiState.update {
                    it.copy(
                        syncProgress = progress,
                        syncStatusText = progress?.toDisplayText() ?: it.syncStatusText
                    )
                }
            }
        }
        viewModelScope.launch {
            syncRepository.backgroundTwoWaySyncEnabled.collect { enabled ->
                _uiState.update { it.copy(backgroundTwoWaySyncEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            syncRepository.syncScheduleSettings.collect { settings ->
                _uiState.update { it.copy(syncScheduleSettings = settings) }
            }
        }
        viewModelScope.launch {
            syncRepository.syncSafetySettings.collect { settings ->
                _uiState.update { it.copy(syncSafetySettings = settings) }
            }
        }
        viewModelScope.launch {
            syncRepository.trashRecords.collect { records ->
                _uiState.update { it.copy(trashRecords = records) }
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
        viewModelScope.launch {
            syncRepository.deleteAccount(accountId)
                .onSuccess {
                    _uiState.update { it.copy(message = "同步账号已删除", error = null) }
                }
                .onFailure { error ->
                    _uiState.update { it.copy(error = error.message ?: "删除同步账号失败") }
                }
        }
    }

    fun saveRule(
        accountId: String,
        target: SyncTarget,
        remotePath: String,
        mode: SyncMode,
        conflictPolicy: SyncConflictPolicy,
        enabled: Boolean
    ) {
        viewModelScope.launch {
            syncRepository.saveRule(SyncRuleDraft(accountId, target, remotePath, mode, conflictPolicy, enabled))
                .onSuccess { _uiState.update { state -> state.copy(message = "同步规则已保存", error = null) } }
                .onFailure { error -> _uiState.update { state -> state.copy(error = error.message ?: "保存同步规则失败") } }
        }
    }

    fun setRulesEnabled(targetId: String, enabled: Boolean) {
        viewModelScope.launch {
            syncRepository.setRulesEnabled(targetId, enabled)
                .onSuccess { count ->
                    _uiState.update { state ->
                        state.copy(
                            message = if (enabled) "已批量启用 $count 条规则" else "已批量暂停 $count 条规则",
                            error = null
                        )
                    }
                }
                .onFailure { error ->
                    _uiState.update { state -> state.copy(error = error.message ?: "批量更新规则失败") }
                }
        }
    }

    fun deleteRule(accountId: String, targetId: String) {
        viewModelScope.launch {
            syncRepository.deleteRule(accountId, targetId)
                .onSuccess {
                    _uiState.update { state -> state.copy(message = "同步规则已删除", error = null) }
                }
                .onFailure { error ->
                    _uiState.update { state -> state.copy(error = error.message ?: "删除同步规则失败") }
                }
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
                syncRepository.saveRule(SyncRuleDraft(account.id, target, account.defaultRemoteRoot ?: "/${target.name}", SyncMode.PHONE_TO_REMOTE_BACKUP, enabled = false))
                    .onSuccess { _uiState.update { state -> state.copy(message = "目录已添加", error = null) } }
                    .onFailure { error -> _uiState.update { state -> state.copy(error = error.message ?: "添加目录失败") } }
            }
        }
    }

    fun reportDirectoryPermissionFailure(detail: String) {
        _uiState.update {
            it.copy(
                error = "无法保存目录访问权限：$detail",
                message = null
            )
        }
    }

    fun openSyncChooser(target: SyncTarget) {
        if (_uiState.value.isSyncing) return
        invalidatePreviewRequest()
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
        invalidatePreviewRequest()
        _uiState.update {
            it.copy(
                selectedSyncTarget = null,
                syncAccounts = emptyList(),
                syncPreview = null,
                conflictPolicies = emptyMap(),
                pendingSyncAccountId = null,
                isReviewingAllTwoWayRules = false,
                isSyncing = false,
                syncStatusText = null
            )
        }
    }

    fun previewSelectedTargetSync(accountId: String?) {
        val target = _uiState.value.selectedSyncTarget ?: return
        requestSyncPreview(
            target = target,
            accountId = accountId,
            reviewingAll = false,
            policies = emptyMap()
        )
    }

    fun clearSyncPreview() {
        invalidatePreviewRequest()
        _uiState.update {
            it.copy(
                syncPreview = null,
                conflictPolicies = emptyMap(),
                pendingSyncAccountId = null,
                isReviewingAllTwoWayRules = false,
                isSyncing = false,
                syncStatusText = null
            )
        }
    }

    fun syncSelectedTarget(deletionApproval: SyncDeletionApproval?) {
        val currentState = _uiState.value
        val target = currentState.selectedSyncTarget
        val reviewingAll = currentState.isReviewingAllTwoWayRules
        if (target == null && !reviewingAll) return
        if (currentState.isSyncing) return
        val preview = currentState.syncPreview ?: return
        val accountId = currentState.pendingSyncAccountId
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
                syncStatusText = if (reviewingAll) "正在同步全部后台规则" else "正在同步 ${target?.name}",
                selectedSyncTarget = null,
                syncAccounts = emptyList(),
                syncPreview = null,
                conflictPolicies = emptyMap(),
                pendingSyncAccountId = null,
                isReviewingAllTwoWayRules = false,
                error = null
            )
        }
        viewModelScope.launch {
            val result = if (reviewingAll) {
                syncRepository.syncEnabledTwoWayRules(
                    conflictPolicies = frozenPolicies,
                    deletionApproval = deletionApproval,
                    expectedPlanFingerprint = expectedPlanFingerprint
                )
            } else {
                syncRepository.syncTarget(
                    target = requireNotNull(target),
                    accountId = accountId,
                    conflictPolicies = frozenPolicies,
                    deletionApproval = deletionApproval,
                    expectedPlanFingerprint = expectedPlanFingerprint
                )
            }
            val pendingLogId = if (result.pendingTrashIntent != null || result.pendingTrashCount > 0) {
                syncRepository.latestPendingAuthorizationLog()?.id
            } else {
                null
            }
            _uiState.update {
                it.copy(
                    isSyncing = false,
                    syncStatusText = null,
                    selectedSyncTarget = null,
                    syncAccounts = emptyList(),
                    syncPreview = null,
                    conflictPolicies = emptyMap(),
                    pendingSyncAccountId = null,
                    isReviewingAllTwoWayRules = false,
                    lastSyncResult = result,
                    pendingAuthorizationResolutionLogIds = pendingLogId?.let(::setOf).orEmpty(),
                    error = null
                )
            }
        }
    }

    fun previewAllTwoWayRules() {
        if (_uiState.value.isSyncing) return
        requestSyncPreview(
            target = null,
            accountId = null,
            reviewingAll = true,
            policies = emptyMap()
        )
    }

    fun cancelSync() {
        if (previewJob?.isActive == true) {
            clearSyncPreview()
        } else {
            syncRepository.cancelCurrentSync()
        }
    }

    fun setConflictPolicy(selectionKey: String, policy: SyncConflictPolicy) {
        val state = _uiState.value
        if (state.isSyncing || state.syncPreview == null) return
        val policies = state.conflictPolicies + (selectionKey to policy)
        requestSyncPreview(
            target = state.selectedSyncTarget,
            accountId = state.pendingSyncAccountId,
            reviewingAll = state.isReviewingAllTwoWayRules,
            policies = policies
        )
    }

    private fun requestSyncPreview(
        target: SyncTarget?,
        accountId: String?,
        reviewingAll: Boolean,
        policies: Map<String, SyncConflictPolicy>
    ) {
        if (target == null && !reviewingAll) return
        invalidatePreviewRequest()
        val requestId = previewRequestId
        _uiState.update {
            it.copy(
                isSyncing = true,
                syncStatusText = if (reviewingAll) "正在检查全部后台规则" else "正在生成同步预览",
                selectedSyncTarget = target,
                pendingSyncAccountId = accountId,
                isReviewingAllTwoWayRules = reviewingAll,
                syncPreview = null,
                conflictPolicies = policies,
                error = null
            )
        }
        previewJob = viewModelScope.launch {
            val preview = if (reviewingAll) {
                syncRepository.previewEnabledTwoWayRules(policies)
            } else {
                syncRepository.previewTargetSync(requireNotNull(target), accountId, policies)
            }
            if (requestId != previewRequestId) return@launch
            val state = _uiState.value
            val scopeStillMatches = if (reviewingAll) {
                state.isReviewingAllTwoWayRules && state.selectedSyncTarget == null
            } else {
                state.selectedSyncTarget?.id == target?.id &&
                    state.pendingSyncAccountId == accountId &&
                    !state.isReviewingAllTwoWayRules
            }
            if (!scopeStillMatches) return@launch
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
        val retryPlan = _uiState.value.lastSyncResult?.retryPlan ?: return
        viewModelScope.launch {
            if (retryPlan.isReadyToExecute()) {
                _uiState.update { it.copy(isSyncing = true, syncStatusText = "正在重试失败项", error = null) }
                val result = syncRepository.executeRetryPlan(retryPlan)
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
            val prepared = syncRepository.prepareRetryPlan(retryPlan)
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
            val resolution = syncRepository.resolvePendingMediaTrash(pendingOperationIds, granted)
            val update = state.lastSyncResult?.let {
                SyncTrashPermissionResultHandler.applyResolution(it, resolution)
            }
            val hasRemainingRequests = update?.result?.pendingTrashRequests?.isNotEmpty() == true
            if (!hasRemainingRequests) {
                syncRepository.resolvePendingAuthorizationLogs(state.pendingAuthorizationResolutionLogIds)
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

    fun resumePendingAuthorization(log: SyncLogEntity) {
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncing = true, syncStatusText = "正在核验待授权删除", error = null) }
            val result = syncRepository.resumePendingMediaTrashAuthorization(log.id)
            val stillNeedsAuthorization = result.pendingTrashIntent != null || result.pendingTrashCount > 0
            val resolutionIds = if (stillNeedsAuthorization) {
                setOf(log.id)
            } else {
                syncRepository.resolvePendingAuthorizationLogs(setOf(log.id))
                emptySet()
            }
            _uiState.update {
                it.copy(
                    isSyncing = false,
                    syncStatusText = null,
                    lastSyncResult = result,
                    pendingAuthorizationResolutionLogIds = resolutionIds,
                    error = result.errors.firstOrNull()
                )
            }
        }
    }

    fun clearSyncResult() {
        _uiState.update { it.copy(lastSyncResult = null, error = null) }
    }

    fun openSyncLogDetails(log: SyncLogEntity) {
        viewModelScope.launch {
            val details = syncRepository.logDetailsFor(log.id)
            _uiState.update {
                it.copy(
                    selectedSyncLog = log,
                    selectedSyncLogDetails = details
                )
            }
        }
    }

    fun clearSyncLogDetails() {
        _uiState.update { it.copy(selectedSyncLog = null, selectedSyncLogDetails = emptyList()) }
    }

    fun prepareRetryPlanFromLog(log: SyncLogEntity) {
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncing = true, syncStatusText = "正在检查历史失败项", error = null) }
            val retryPlan = syncRepository.retryPlanForLog(log.id)
            val message = when {
                retryPlan.operations.isNotEmpty() -> "历史记录中有 ${retryPlan.operations.size} 个可检查重试项"
                retryPlan.warnings.isNotEmpty() -> "历史记录没有可直接重试的项目"
                else -> "历史记录没有可重试项目"
            }
            _uiState.update {
                it.copy(
                    isSyncing = false,
                    syncStatusText = null,
                    selectedSyncLog = null,
                    selectedSyncLogDetails = emptyList(),
                    lastSyncResult = SyncRunResult(
                        accountId = log.accountId,
                        targetId = log.targetId,
                        status = SyncRunStatus.FAILED,
                        summary = retryPlan.summary,
                        message = message,
                        errors = retryPlan.warnings,
                        retryPlan = retryPlan
                    ),
                    error = retryPlan.warnings.firstOrNull()
                )
            }
        }
    }

    fun clearMessages() {
        _uiState.update { it.copy(message = null, error = null) }
    }

    fun setBackgroundTwoWaySyncEnabled(enabled: Boolean) {
        viewModelScope.launch {
            runCatching { syncRepository.setBackgroundTwoWaySyncEnabled(enabled) }
                .onSuccess {
                    _uiState.update { state ->
                        state.copy(message = if (enabled) "后台同步与备份已开启" else "后台同步与备份已关闭", error = null)
                    }
                }
                .onFailure { error ->
                    _uiState.update { state -> state.copy(error = error.message ?: "更新后台同步设置失败") }
                }
        }
    }

    fun setSyncSafetySettings(settings: SyncSafetySettings) {
        viewModelScope.launch {
            runCatching { syncRepository.setSyncSafetySettings(settings) }
                .onSuccess {
                    _uiState.update { state -> state.copy(message = "同步安全设置已更新", error = null) }
                }
                .onFailure { error ->
                    _uiState.update { state ->
                        state.copy(error = error.message ?: "更新同步安全设置失败")
                    }
                }
        }
    }

    fun restoreTrashRecord(recordId: String, policy: TrashRestoreConflictPolicy) {
        viewModelScope.launch {
            _uiState.update { it.copy(isTrashActionRunning = true, error = null, message = null) }
            val result = syncRepository.restoreTrashRecord(recordId, policy)
            _uiState.update {
                it.copy(
                    isTrashActionRunning = false,
                    pendingTrashRestoreIntent = result.pendingIntent,
                    pendingTrashRestoreRecordIds = result.pendingRecordIds,
                    message = result.message.takeIf { result.success },
                    error = result.message.takeUnless { result.success }
                )
            }
        }
    }

    fun onTrashRestoreRequestResult(granted: Boolean) {
        viewModelScope.launch {
            val ids = _uiState.value.pendingTrashRestoreRecordIds
            val result = syncRepository.resolvePendingMediaRestore(ids, granted)
            _uiState.update {
                it.copy(
                    pendingTrashRestoreIntent = null,
                    pendingTrashRestoreRecordIds = result.pendingRecordIds,
                    message = result.message.takeIf { result.success },
                    error = result.message.takeUnless { result.success }
                )
            }
        }
    }

    fun purgeTrashRecord(recordId: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isTrashActionRunning = true, error = null, message = null) }
            val result = syncRepository.purgeTrashRecord(recordId)
            _uiState.update {
                it.copy(
                    isTrashActionRunning = false,
                    message = result.message.takeIf { result.success },
                    error = result.message.takeUnless { result.success }
                )
            }
        }
    }

    fun cleanupExpiredTrash() {
        viewModelScope.launch {
            _uiState.update { it.copy(isTrashActionRunning = true, error = null, message = null) }
            val result = syncRepository.cleanupExpiredTrash()
            _uiState.update {
                it.copy(
                    isTrashActionRunning = false,
                    message = if (result.success) "已清理 ${result.purged} 个到期文件" else null,
                    error = result.errors.firstOrNull()
                )
            }
        }
    }

    fun setSyncScheduleSettings(settings: SyncScheduleSettings) {
        viewModelScope.launch {
            runCatching { syncRepository.setSyncScheduleSettings(settings) }
                .onSuccess {
                    _uiState.update { state -> state.copy(message = "后台同步条件已更新", error = null) }
                }
                .onFailure { error ->
                    _uiState.update { state -> state.copy(error = error.message ?: "更新后台同步条件失败") }
                }
        }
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
