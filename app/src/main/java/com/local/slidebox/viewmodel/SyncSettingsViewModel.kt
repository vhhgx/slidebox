package com.local.slidebox.viewmodel

import com.local.slidebox.data.AlbumRepository
import com.local.slidebox.data.sync.*
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers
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
    val isSyncing: Boolean = false,
    val syncProgress: SyncProgress? = null,
    val syncStatusText: String? = null,
    val reviewingConfirmedFiles: Boolean = false,
    val accounts: List<SyncAccount> = emptyList(),
    val targets: List<SyncTarget> = emptyList(),
    val rules: List<SyncRule> = emptyList(),
    val recentLogs: List<SyncLogEntity> = emptyList(),
    val failureCounts: Map<String, SyncFailureCount> = emptyMap(),
    val pendingAuthorizationLog: SyncLogEntity? = null,
    val verifyingTrash: Boolean = false,
    val selection: List<SyncRule> = emptyList(),
    val runAt: Long = 0L,
    val previewOnly: Boolean = false,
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
    private val mediaRepository: MediaRepository,
    private val albumRepository: AlbumRepository
) : ViewModel() {
    val liveTransfer = syncRepository.liveTransfer
    private val manual = syncRepository.manualSync
    private val albumFlow = MutableStateFlow(emptyList<com.local.slidebox.data.model.AlbumItem>())
    private val _uiState = MutableStateFlow(SyncSettingsUiState())
    val uiState: StateFlow<SyncSettingsUiState> = _uiState.asStateFlow()
    private var previewJob: Job? = null
    private var previewRequestId: Long = 0L

    // Preparing a hidden tab must not change recovery records or take the sync lock.
    private var recoveryStarted = false

    fun onPageOpened() {
        if (recoveryStarted) return
        recoveryStarted = true
        viewModelScope.launch { syncRepository.recoverInterruptedTrashOperations() }
    }

    init {
        viewModelScope.launch {
            manual.state.collect { stage ->
                _uiState.update { state ->
                    when (stage) {
                        null -> state
                        is ManualState.Running -> state.copy(isSyncing = true, reviewingConfirmedFiles = stage.checking,
                            syncStatusText = when {
                                stage.retrying -> "正在重试失败项"
                                stage.checking -> "正在准备传输"
                                else -> "正在准备同步"
                            }, lastSyncResult = null, syncPreview = null, error = null, message = null)
                        is ManualState.Review -> state.copy(isSyncing = false, reviewingConfirmedFiles = false,
                            runAt = stage.request.runAt, selection = stage.request.rules, syncPreview = stage.preview,
                            previewOnly = false, conflictPolicies = stage.request.policies,
                            syncStatusText = null, lastSyncResult = null)
                        is ManualState.Finished -> state.copy(isSyncing = false, reviewingConfirmedFiles = false,
                            selection = emptyList(), syncStatusText = null, syncPreview = null, conflictPolicies = emptyMap(),
                            lastSyncResult = stage.result, error = null)
                    }
                }
            }
        }
        viewModelScope.launch {
            val available = combine(albumFlow, albumRepository.library) { media, library -> library.merge(media) }
                .flowOn(Dispatchers.Default)
            syncRepository.observeSettingsState(available).collect { snapshot -> applySnapshot(snapshot) }
        }
        viewModelScope.launch {
            combine(syncRepository.logs, syncRepository.failureCounts) { logs, counts -> logs to counts }
                .collect { (logs, counts) ->
                _uiState.update {
                    it.copy(
                        recentLogs = logs,
                        failureCounts = counts,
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

    fun refreshAlbums(hasPermission: Boolean) {
        viewModelScope.launch {
            albumFlow.value = if (hasPermission) mediaRepository.loadAlbums().getOrDefault(emptyList()) else emptyList()
        }
    }

    suspend fun saveAccount(draft: SyncAccountDraft): Result<SyncAccount> =
        syncRepository.saveAccountAfterTest(draft)

    suspend fun testAccount(draft: SyncAccountDraft) = syncRepository.testConnection(draft)

    fun browserAccount(draft: SyncAccountDraft) = syncRepository.browserAccount(draft)

    fun deleteAccount(accountId: String) {
        viewModelScope.launch {
            syncRepository.deleteAccount(accountId)
                .onSuccess { notify("存储账号已删除") }
                .onFailure { fail(it.message ?: "删除存储账号失败") }
        }
    }

    suspend fun saveRule(draft: SyncRuleDraft): Result<SyncRule> = syncRepository.saveRule(draft)

    fun archive(rule: SyncRule, archived: Boolean) {
        viewModelScope.launch {
            val draft = rule.toDraft().copy(enabled = false, options = rule.options.copy(archived = archived))
            saveRule(draft)
                .onSuccess { notify(if (archived) "规则已存档" else "规则已恢复，仍保持暂停") }
                .onFailure { fail(it.message ?: "无法更新规则") }
        }
    }

    fun removeRule(id: String) {
        viewModelScope.launch {
            syncRepository.deleteRuleById(id)
                .onSuccess { notify("已删除规则，文件保持原样") }
                .onFailure { fail(it.message ?: "无法删除规则") }
        }
    }

    fun notify(text: String) = _uiState.update { it.copy(message = text, error = null) }
    fun fail(text: String) = _uiState.update { it.copy(error = text, message = null) }

    fun clearSyncPreview() {
        manual.dismiss()
        invalidatePreviewRequest()
        _uiState.update {
            it.copy(syncPreview = null, selection = emptyList(), previewOnly = false,
                conflictPolicies = emptyMap(), isSyncing = false, syncStatusText = null)
        }
    }

    fun startSync(selection: List<SyncRule>) {
        val rules = selection.map { it.forManualSync() }
        if (_uiState.value.isSyncing) return
        if (rules.isEmpty()) return fail("没有可参与本次同步的规则")
        invalidatePreviewRequest()
        manual.dismiss()
        val now = System.currentTimeMillis()
        _uiState.update {
            it.copy(isSyncing = true, syncStatusText = "正在准备同步", runAt = now, selection = rules,
                syncProgress = null, syncPreview = null, previewOnly = false, lastSyncResult = null,
                conflictPolicies = emptyMap(), reviewingConfirmedFiles = false, error = null, message = null)
        }
        manual.start(ManualRequest(rules, now))
    }

    fun syncAll() = startSync(_uiState.value.rules.batchRules())

    fun previewPhotos(rule: SyncRule, photos: List<com.local.slidebox.data.model.PhotoItem>) {
        val ids = photos.associate { it.displayName to it.id }
        if (ids.isEmpty() || ids.size != photos.size || photos.any { it.relativePath != rule.localRelativePath } ||
            !(rule.movesPhotos || rule.mode == SyncMode.PHONE_TO_REMOTE_BACKUP && rule.targetType == SyncTargetType.ALBUM))
            return fail("照片来源或名称不明确，请在同一相册内重新选择")
        requestPreview(listOf(rule), emptyMap(), false, System.currentTimeMillis(),
            mapOf(rule.id to ReviewedAlbum(ids, selectedOnly = true)))
    }

    fun previewDraft(draft: SyncRuleDraft) {
        val old = uiState.value.rules.find { it.id == draft.id }
        val candidate = draft.asRule(old)
        val rule = if (old != null && candidate.needsNewSnapshot(old)) candidate.copy(id = java.util.UUID.randomUUID().toString()) else candidate
        if (!_uiState.value.isSyncing) requestPreview(listOf(rule), emptyMap(), true, System.currentTimeMillis())
    }

    fun cancelSync() {
        when {
            previewJob?.isActive == true -> clearSyncPreview()
            manual.state.value is ManualState.Running -> manual.cancel()
            else -> syncRepository.cancelCurrentSync()
        }
    }

    fun pauseSync(paused: Boolean) = syncRepository.pauseCurrentSync(paused)

    fun setConflictPolicy(key: String, policy: SyncConflictPolicy) {
        val state = uiState.value
        if (state.isSyncing || state.syncPreview == null) return
        requestPreview(state.selection, state.conflictPolicies + (key to policy), state.previewOnly, state.runAt, state.syncPreview.reviewedAlbums.filterValues { it.selectedOnly })
    }

    private fun requestPreview(
        rules: List<SyncRule>, policies: Map<String, SyncConflictPolicy>,
        previewOnly: Boolean, runAt: Long, scope: Map<String, ReviewedAlbum> = emptyMap()
    ) {
        invalidatePreviewRequest()
        manual.dismiss()
        val id = previewRequestId
        _uiState.update {
            it.copy(isSyncing = true, syncStatusText = "正在检查规则", runAt = runAt, selection = rules,
                syncProgress = null, syncPreview = if (policies.isEmpty()) null else it.syncPreview, previewOnly = previewOnly, lastSyncResult = null,
                conflictPolicies = policies, error = null)
        }
        previewJob = viewModelScope.launch {
            val preview = syncRepository.previewSelection(rules, policies, runAt, scope)
            if (id != previewRequestId) return@launch
            previewJob = null
            _uiState.update { it.copy(syncPreview = preview, isSyncing = false, syncStatusText = null) }
        }
    }

    fun syncSelectedTarget(approval: SyncDeletionApproval?) {
        val state = uiState.value
        if (state.isSyncing || state.previewOnly || state.selection.isEmpty()) return
        val preview = state.syncPreview ?: return
        if (preview.hasBlockingErrors()) return fail(preview.errors.firstOrNull() ?: "同步预检未通过")
        if (!preview.deletionGuard.isApprovedBy(approval)) return fail("请先确认批量回收")
        invalidatePreviewRequest()
        _uiState.update {
            it.copy(isSyncing = true, reviewingConfirmedFiles = true, syncProgress = null,
                syncStatusText = "正在准备传输", syncPreview = null, error = null, message = null)
        }
        manual.start(ManualRequest(state.selection, state.runAt, state.conflictPolicies, preview, approval))
    }

    private fun invalidatePreviewRequest() {
        previewRequestId++
        previewJob?.cancel()
        previewJob = null
    }

    fun recheckSelection() {
        val state = uiState.value
        val ids = state.lastSyncResult?.recheckRuleIds.orEmpty()
        if (state.isSyncing || ids.isEmpty()) return
        val rules = state.rules.filter { it.id in ids && !it.options.archived && !it.options.invalid }
        clearSyncResult()
        if (rules.size != ids.size) fail("有规则已删除、已存档或不可用，请检查同步规则")
        else startSync(rules)
    }

    fun syncRemaining(plan: SyncRetryPlan) {
        val ids = plan.operations.mapTo(hashSetOf()) { it.ruleId }
        val rules = _uiState.value.rules.filter { it.id in ids && !it.options.archived && !it.options.invalid }
        clearSyncResult()
        if (rules.isEmpty() || ids.size != rules.size) fail("相关规则已删除或存档，请检查同步规则")
        else startSync(rules)
    }

    fun prepareRetryPlan() {
        val retryPlan = _uiState.value.lastSyncResult?.retryPlan ?: return
        if (retryPlan.needsFreshPreview(_uiState.value.rules)) {
            syncRemaining(retryPlan)
            return
        }
        if (retryPlan.isReadyToExecute()) {
            val ids = retryPlan.operations.mapTo(hashSetOf()) { it.ruleId }
            val rules = uiState.value.rules.filter { it.id in ids }
            manual.start(ManualRequest(rules, System.currentTimeMillis(), retry = retryPlan))
            return
        }
        viewModelScope.launch {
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
        val state = _uiState.value
        val result = state.lastSyncResult ?: return
        if (state.verifyingTrash || result.pendingTrashIntent == null) return
        val ids = result.pendingTrashRequests.firstOrNull()?.operationIds ?: result.operationResults
            .filter { it.operation.type == SyncOperationType.TRASH_LOCAL && it.status == SyncOperationStatus.PENDING_AUTHORIZATION }
            .mapTo(mutableSetOf()) { it.operation.id }
        verifyTrash(result) {
            val logId = syncRepository.authorizationLogId(result)
            val resolution = syncRepository.resolvePendingMediaTrash(ids, granted)
            val updated = kotlinx.coroutines.withContext(Dispatchers.Default) {
                SyncTrashPermissionResultHandler.applyResolution(result, resolution).result
            }
            saveAuthorization(logId, updated)
        }
    }

    fun resumePendingAuthorization(log: SyncLogEntity) {
        if (_uiState.value.isSyncing) return
        verifyTrash(null) {
            saveAuthorization(log.id, syncRepository.resumePendingMediaTrashAuthorization(log.id))
        }
    }

    private suspend fun saveAuthorization(logId: String?, result: SyncRunResult): SyncRunResult {
        return try {
            syncRepository.updateAuthorizationLog(logId, result)
            result
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            result.copy(errors = result.errors + "同步记录更新失败，请稍后重新核验")
        }
    }

    private fun verifyTrash(previous: SyncRunResult?, check: suspend () -> SyncRunResult) {
        manual.dismiss()
        _uiState.update { it.copy(isSyncing = true, verifyingTrash = true, syncStatusText = "正在核验原图回收状态",
            syncProgress = null, lastSyncResult = null, error = null) }
        viewModelScope.launch {
            val result = try {
                check()
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                val message = "暂时无法核验原图回收状态，请在同步记录中继续检查"
                (previous ?: SyncRunResult(null, null, SyncRunStatus.FAILED)).copy(
                    status = SyncRunStatus.FAILED, message = message, errors = listOf(message),
                    pendingTrashIntent = null, pendingTrashRequests = emptyList(), retryPlan = null
                )
            }
            _uiState.update { it.copy(isSyncing = false, verifyingTrash = false, syncStatusText = null,
                lastSyncResult = result, error = null) }
            if (previous != null) manual.publish(result)
        }
    }

    fun clearSyncResult() {
        manual.dismiss()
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
                rules = snapshot.rules.map { rule -> rule.forManualSync() }
            )
        }
    }
}

class SyncSettingsViewModelFactory(
    private val syncRepository: SyncRepository,
    private val mediaRepository: MediaRepository,
    private val albumRepository: AlbumRepository
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        @Suppress("UNCHECKED_CAST")
        return SyncSettingsViewModel(syncRepository, mediaRepository, albumRepository) as T
    }
}
