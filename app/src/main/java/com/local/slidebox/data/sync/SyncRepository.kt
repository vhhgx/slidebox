package com.local.slidebox.data.sync

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.documentfile.provider.DocumentFile
import com.local.slidebox.data.MediaRepository
import com.local.slidebox.data.MediaTrashState
import com.local.slidebox.data.model.MediaOperationResult
import com.local.slidebox.data.db.SyncAccountDao
import com.local.slidebox.data.db.SyncFileStateDao
import com.local.slidebox.data.db.SyncLogDao
import com.local.slidebox.data.db.SyncFileStateEntity
import com.local.slidebox.data.db.SyncLogDetailEntity
import com.local.slidebox.data.db.SyncLogEntity
import com.local.slidebox.data.db.SyncRuleDao
import com.local.slidebox.data.db.SyncRuleEntity
import com.local.slidebox.data.db.SyncTargetDao
import com.local.slidebox.data.db.SyncTrashDao
import com.local.slidebox.data.db.SyncTrashRecordEntity
import com.local.slidebox.data.db.toEntity
import com.local.slidebox.data.db.toLogDetailEntities
import com.local.slidebox.data.db.toModel
import com.local.slidebox.data.db.toOperationResult
import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.data.model.PhotoItem
import com.local.slidebox.data.screenshots.ScreenshotStore
import com.local.slidebox.data.syncKey
import com.local.slidebox.data.sync.remote.RemoteClientFactory
import com.local.slidebox.data.sync.remote.RemoteClientProvider
import com.local.slidebox.data.sync.remote.RemoteFileClient
import com.local.slidebox.data.sync.remote.RemoteFileEntry
import com.local.slidebox.data.sync.remote.childRemotePath
import com.local.slidebox.data.sync.remote.hasUnsafeRemotePathSegments
import com.local.slidebox.data.sync.remote.normalizeRemotePath
import com.local.slidebox.data.sync.remote.remoteSyncFilePathSafetyError
import com.local.slidebox.data.sync.security.PasswordCipher
import com.local.slidebox.util.MediaStoreHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.io.FilterInputStream
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

class SyncRepository(
    private val context: Context,
    private val mediaRepository: MediaRepository,
    private val accountDao: SyncAccountDao,
    private val targetDao: SyncTargetDao,
    private val ruleDao: SyncRuleDao,
    private val fileStateDao: SyncFileStateDao,
    private val logDao: SyncLogDao,
    private val trashDao: SyncTrashDao,
    private val passwordCipher: PasswordCipher = PasswordCipher(),
    private val remoteClientFactory: RemoteClientProvider = RemoteClientFactory(),
    private val screenshotDao: com.local.slidebox.data.db.ScreenshotDao? = null,
    private val screenshotEnabled: () -> Boolean = {
        ScreenshotStore(context).current().enabled
    }
) {
    internal val manualSync by lazy { ManualSync(context.applicationContext as com.local.slidebox.PhotoSorterApp, this) }
    private val transfers = TransferMonitor()
    val liveTransfer = transfers.state
    fun pauseCurrentSync(paused: Boolean) = transfers.pause(paused)

    private val cancelRequested = AtomicBoolean(false)
    private val syncInProgress = AtomicBoolean(false)
    // Serialize account writes with the final target check and save in ScreenshotStore.
    internal val accountMutationMutex = Mutex()
    private val mediaRestores = MediaRestoreRecovery(
        getById = trashDao::getById,
        save = trashDao::upsert,
        query = { path -> mediaRepository.queryTrashState(Uri.parse(path)) }
    )
    private val _syncProgress = MutableStateFlow<SyncProgress?>(null)
    private val accountNamesById = mutableMapOf<String, String>()
    private val remoteFileCache = SyncRemoteFileCache()
    val syncProgress: StateFlow<SyncProgress?> = _syncProgress.asStateFlow()

    val accounts: Flow<List<SyncAccount>> = accountDao.observeAccounts().map { rows ->
        rows.map { it.toModel(passwordCipher.decrypt(it.encryptedPassword)) }
    }.flowOn(Dispatchers.IO)

    internal suspend fun accountById(id: String): SyncAccount? =
        accountDao.getAccount(id)?.let { it.toModel(passwordCipher.decrypt(it.encryptedPassword)) }

    val storedTargets: Flow<List<SyncTarget>> = targetDao.observeTargets().map { rows -> rows.map { it.toModel() } }
    val rules: Flow<List<SyncRule>> = ruleDao.observeRules().map { rows -> rows.map { it.toModel() } }

    val logs: Flow<List<SyncLogEntity>> = logDao.observeLogs()
    val failureCounts = logDao.observeFailureCounts().map { rows -> rows.associateBy { it.logId } }
    val trashRecords: Flow<List<SyncTrashRecordEntity>> = trashDao.observeAll()
    val activeTrashRecords: Flow<List<SyncTrashRecordEntity>> = trashDao.observeActive()
    val backgroundTwoWaySyncEnabled: Flow<Boolean> = SyncScheduler.observeEnabled(context)
    val syncScheduleSettings: Flow<SyncScheduleSettings> = SyncScheduler.observeScheduleSettings(context)
    val syncSafetySettings: Flow<SyncSafetySettings> = SyncSafetyPreferences.observe(context)

    suspend fun setBackgroundTwoWaySyncEnabled(enabled: Boolean) {
        SyncScheduler.setEnabled(context, enabled)
    }

    suspend fun setSyncScheduleSettings(settings: SyncScheduleSettings) {
        SyncScheduler.setScheduleSettings(context, settings)
    }

    suspend fun setSyncSafetySettings(settings: SyncSafetySettings) {
        check(syncInProgress.compareAndSet(false, true)) {
            "已有同步、恢复或清理任务正在运行"
        }
        try {
            val normalized = settings.normalized()
            SyncSafetyPreferences.set(context, normalized)
            trashDao.updateActiveRetention(
                normalized.trashRetention.days.toLong() * 24L * 60L * 60L * 1_000L
            )
        } finally {
            syncInProgress.set(false)
        }
    }

    fun cancelCurrentSync() {
        cancelRequested.set(true)
        transfers.cancel()
        _syncProgress.value = _syncProgress.value?.copy(
            phase = SyncProgressPhase.CANCELLED,
            currentFileName = "正在取消",
            canCancel = false
        )
    }

    fun observeSettingsState(albums: Flow<List<AlbumItem>>): Flow<SyncSettingsSnapshot> = combine(
        accounts,
        storedTargets,
        rules,
        albums
    ) { accounts, storedTargets, rules, albums ->
        val albumTargets = albums.map { it.toSyncTarget() }
        val savedAlbums = rules.filter { it.targetType == SyncTargetType.ALBUM }.map {
            SyncTarget(it.targetId, it.targetType, it.targetName, it.albumId, it.localRelativePath, null, 0L)
        }
        val directories = storedTargets.filter { it.type == SyncTargetType.LOCAL_DIRECTORY }
        SyncSettingsSnapshot(
            accounts = accounts,
            targets = (albumTargets + savedAlbums + directories).distinctBy { it.id }
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }),
            rules = rules
        )
    }.flowOn(Dispatchers.Default)

    fun browserAccount(draft: SyncAccountDraft): Result<SyncAccount> = runCatching {
        validateAccountDraft(draft)?.let { error(it) }
        draft.toAccount(System.currentTimeMillis())
    }

    suspend fun testConnection(draft: SyncAccountDraft): SyncConnectionTestResult {
        val validation = validateAccountDraft(draft)
        if (validation != null) return SyncConnectionTestResult(false, validation)
        val now = System.currentTimeMillis()
        val account = draft.toAccount(now)
        val result = remoteClientFactory.create(account).testConnection()
        return result.fold(
            onSuccess = { SyncConnectionTestResult(true, "连接成功") },
            onFailure = { SyncConnectionTestResult(false, it.message ?: "连接失败") }
        )
    }

    suspend fun saveAccountAfterTest(draft: SyncAccountDraft): Result<SyncAccount> = withContext(Dispatchers.IO) {
        val test = testConnection(draft)
        if (!test.success) return@withContext Result.failure(IllegalStateException(test.message))
        if (!syncInProgress.compareAndSet(false, true)) {
            return@withContext Result.failure(IllegalStateException("已有同步、恢复或清理任务正在运行"))
        }
        try {
            val now = System.currentTimeMillis()
            val existingRow = draft.id?.let { accountDao.getAccount(it) }
            val account = draft.toAccount(now, existingRow?.createdAt ?: now)
            accountMutationMutex.withLock {
                val screenshotId = ScreenshotStore(context).current().remoteIds.firstOrNull { it == existingRow?.id }
                val reason = if (existingRow != null) {
                    val existing = existingRow.toModel(passwordCipher.decrypt(existingRow.encryptedPassword))
                    SyncAccountMutationPolicy.blockingReason(
                        existing = existing,
                        proposed = account,
                        rules = ruleDao.getRulesForAccount(existing.id).map { it.toModel() },
                        protectedRemoteTrashCount = trashDao.countProtectedRemoteTrash(existing.id),
                        screenshotAccountId = screenshotId
                    )
                } else {
                    SyncAccountMutationPolicy.screenshotBlockingReason(account.id, screenshotId)
                }
                if (reason != null) return@withContext Result.failure(IllegalStateException(reason))
                accountDao.upsert(account.toEntity(passwordCipher.encrypt(account.password)))
            }
            remoteFileCache.invalidateAccount(account.id)
            Result.success(account)
        } finally {
            syncInProgress.set(false)
        }
    }

    suspend fun deleteAccount(accountId: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!syncInProgress.compareAndSet(false, true)) {
            return@withContext Result.failure(IllegalStateException("已有同步、恢复或清理任务正在运行"))
        }
        try {
            val protectedRemoteTrash = trashDao.countProtectedRemoteTrash(accountId)
            if (protectedRemoteTrash > 0) {
                return@withContext Result.failure(
                    IllegalStateException("该账号还有 $protectedRemoteTrash 个 NAS 回收项目，请先恢复或永久清理")
                )
            }
            accountDao.getAccount(accountId)
                ?: return@withContext Result.failure(IllegalArgumentException("同步账号不存在"))
            accountMutationMutex.withLock {
                val screenshotId = ScreenshotStore(context).current().remoteIds.firstOrNull { it == accountId }
                SyncAccountMutationPolicy.screenshotBlockingReason(accountId, screenshotId)?.let { reason ->
                    return@withContext Result.failure(IllegalStateException(reason))
                }
                accountDao.deleteCascade(accountId)
            }
            remoteFileCache.invalidateAccount(accountId)
            Result.success(Unit)
        } finally {
            syncInProgress.set(false)
        }
    }

    suspend fun saveTarget(target: SyncTarget) = withContext(Dispatchers.IO) {
        check(syncInProgress.compareAndSet(false, true)) {
            "已有同步、恢复或清理任务正在运行"
        }
        try {
            targetDao.upsert(target.toEntity())
        } finally {
            syncInProgress.set(false)
        }
    }

    internal suspend fun exclusiveConfiguration(action: suspend () -> Unit) {
        check(syncInProgress.compareAndSet(false, true)) { "已有同步、恢复或清理任务正在运行" }
        try {
            action()
        } finally {
            remoteFileCache.clear()
            syncInProgress.set(false)
        }
    }

    suspend fun saveRule(draft: SyncRuleDraft): Result<SyncRule> = withContext(Dispatchers.IO) {
        SyncRuleRemotePathValidator.validate(draft.remotePath)?.let { message ->
            return@withContext Result.failure(IllegalArgumentException(message))
        }
        if (!syncInProgress.compareAndSet(false, true)) {
            return@withContext Result.failure(IllegalStateException("已有同步、恢复或清理任务正在运行"))
        }
        try {
            val old = draft.id?.let { ruleDao.getRuleById(it)?.toModel() }
            if (draft.id != null && old == null) {
                return@withContext Result.failure(IllegalArgumentException("原规则已被删除，请刷新"))
            }
            val rule = draft.asRule(old)
            rule.validateOptions()?.let { return@withContext Result.failure(IllegalArgumentException(it)) }
            if (accountDao.getAccount(rule.accountId) == null) {
                return@withContext Result.failure(IllegalArgumentException("请先选择存储账号"))
            }
            val duplicates = ruleDao.getRulesForAccount(rule.accountId).any {
                it.id != rule.id && rule.sameLocation(it.toModel()) && !it.toModel().options.archived
            }
            if (duplicates && !rule.options.archived) {
                return@withContext Result.failure(IllegalArgumentException("相同路径的规则已存在，请更换远端目录"))
            }
            val reset = old != null && rule.needsNewSnapshot(old)
            val saved = if (reset) rule.copy(lastSyncAt = null) else rule
            targetDao.upsert(draft.target.toEntity())
            ruleDao.upsertResettingState(saved.toEntity(), reset)
            remoteFileCache.invalidateAccount(saved.accountId)
            Result.success(saved)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            syncInProgress.set(false)
        }
    }

    suspend fun deleteRuleById(id: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!syncInProgress.compareAndSet(false, true)) {
            return@withContext Result.failure(IllegalStateException("已有同步、恢复或清理任务正在运行"))
        }
        try {
            val rule = ruleDao.getRuleById(id)
                ?: return@withContext Result.failure(IllegalArgumentException("同步规则不存在"))
            ruleDao.deleteAndClear(rule)
            remoteFileCache.invalidateAccount(rule.accountId)
            Result.success(Unit)
        } finally {
            syncInProgress.set(false)
        }
    }

    suspend fun setRulesEnabled(targetId: String, enabled: Boolean): Result<Int> = withContext(Dispatchers.IO) {
        if (targetId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("同步对象不能为空"))
        }
        if (!syncInProgress.compareAndSet(false, true)) {
            return@withContext Result.failure(IllegalStateException("已有同步、恢复或清理任务正在运行"))
        }
        try {
            Result.success(ruleDao.setEnabledForTarget(targetId, enabled))
        } finally {
            syncInProgress.set(false)
        }
    }

    suspend fun deleteRule(accountId: String, targetId: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!syncInProgress.compareAndSet(false, true)) {
            return@withContext Result.failure(IllegalStateException("已有同步、恢复或清理任务正在运行"))
        }
        try {
            val rule = ruleDao.getRule(accountId, targetId)
                ?: return@withContext Result.failure(IllegalArgumentException("同步规则不存在"))
            fileStateDao.clearForRules(listOf(rule.id))
            ruleDao.delete(rule)
            remoteFileCache.invalidateAccount(accountId)
            Result.success(Unit)
        } finally {
            syncInProgress.set(false)
        }
    }

    suspend fun rulesForAlbum(album: AlbumItem): List<SyncRule> = withContext(Dispatchers.IO) {
        ruleDao.getEnabledRulesForTarget(album.toSyncTarget().id).map { it.toModel() }
    }

    suspend fun syncAlbum(
        album: AlbumItem,
        accountId: String?,
        conflictPolicies: Map<String, SyncConflictPolicy> = emptyMap(),
        deletionApproval: SyncDeletionApproval? = null,
        expectedPlanFingerprint: String? = null
    ): SyncRunResult = withContext(Dispatchers.IO) {
        val target = album.toSyncTarget()
        val rules = ruleDao.getEnabledRulesForTarget(target.id).map { it.toModel() }
            .filter { accountId == null || it.accountId == accountId }
        if (rules.isEmpty()) {
            val message = "该相册没有可用同步配置"
            updateNoRuleFailureProgress(target.name, message)
            return@withContext SyncRunResult(accountId, target.id, SyncRunStatus.FAILED, message = message, errors = listOf(message))
        }
        return@withContext try {
            syncRules(rules, conflictPolicies, deletionApproval, expectedPlanFingerprint)
        } finally {
            remoteFileCache.clear()
        }
    }

    suspend fun previewAlbumSync(
        album: AlbumItem,
        accountId: String?,
        conflictPolicies: Map<String, SyncConflictPolicy> = emptyMap()
    ): SyncPreview = withContext(Dispatchers.IO) {
        val target = album.toSyncTarget()
        val rules = ruleDao.getEnabledRulesForTarget(target.id).map { it.toModel() }
            .filter { accountId == null || it.accountId == accountId }
        if (rules.isEmpty()) {
            return@withContext SyncPreview(accountId, target.id, errors = listOf("该相册没有可用同步配置"))
        }
        previewRules(rules, conflictPolicies)
    }

    suspend fun syncTarget(
        target: SyncTarget,
        accountId: String?,
        conflictPolicies: Map<String, SyncConflictPolicy> = emptyMap(),
        deletionApproval: SyncDeletionApproval? = null,
        expectedPlanFingerprint: String? = null
    ): SyncRunResult = withContext(Dispatchers.IO) {
        val rules = ruleDao.getEnabledRulesForTarget(target.id).map { it.toModel() }
            .filter { accountId == null || it.accountId == accountId }
        if (rules.isEmpty()) {
            val message = "该同步对象没有可用同步配置"
            updateNoRuleFailureProgress(target.name, message)
            return@withContext SyncRunResult(accountId, target.id, SyncRunStatus.FAILED, message = message, errors = listOf(message))
        }
        return@withContext try {
            syncRules(rules, conflictPolicies, deletionApproval, expectedPlanFingerprint)
        } finally {
            remoteFileCache.clear()
        }
    }

    suspend fun previewTargetSync(
        target: SyncTarget,
        accountId: String?,
        conflictPolicies: Map<String, SyncConflictPolicy> = emptyMap()
    ): SyncPreview = withContext(Dispatchers.IO) {
        val rules = ruleDao.getEnabledRulesForTarget(target.id).map { it.toModel() }
            .filter { accountId == null || it.accountId == accountId }
        if (rules.isEmpty()) {
            return@withContext SyncPreview(accountId, target.id, errors = listOf("该同步对象没有可用同步配置"))
        }
        previewRules(rules, conflictPolicies)
    }

    suspend fun previewSelection(
        selection: List<SyncRule>,
        policies: Map<String, SyncConflictPolicy>,
        runAt: Long,
        scope: Map<String, ReviewedAlbum> = emptyMap()
    ): SyncPreview = withContext(Dispatchers.IO) {
        if (selection.isEmpty()) return@withContext SyncPreviewBuilder.failed(selection, "没有参与本次同步的规则")
        remoteFileCache.clear()
        previewRules(selection, policies, runAt, scope)
    }

    suspend fun executeSelection(
        selection: List<SyncRule>,
        policies: Map<String, SyncConflictPolicy> = emptyMap(),
        approval: SyncDeletionApproval? = null,
        fingerprint: String? = null,
        runAt: Long = System.currentTimeMillis(),
        reviewedAlbums: Map<String, ReviewedAlbum> = emptyMap()
    ): SyncRunResult = withContext(Dispatchers.IO) {
        require(reviewedAlbums.isEmpty() || !fingerprint.isNullOrEmpty())
        if (selection.isEmpty() || selection.any { it.options.archived || it.options.invalid }) {
            return@withContext notStarted(selection, "规则不可用，请刷新", updateBanner = false)
        }
        try {
            val started = System.nanoTime()
            val result = syncRules(selection, policies, approval, fingerprint, runAt, reviewedAlbums)
            recordFeedback(selection, result, started)
            result
        } finally {
            remoteFileCache.clear()
        }
    }

    private suspend fun recordFeedback(selection: List<SyncRule>, result: SyncRunResult, started: Long) {
        try {
            SyncFeedback.record(context, selection, result, (System.nanoTime() - started) / 1_000_000)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // Reporting is optional, never retry file operations because it was unavailable.
        }
    }

    internal suspend fun runManual(request: ManualRequest): ManualState.Outcome = withContext(Dispatchers.IO) {
        require(request.rules.isNotEmpty() && request.retry == null)
        val confirmed = request.confirmed
        if (confirmed != null) {
            require(confirmed.planFingerprint.isNotEmpty() && !confirmed.hasBlockingErrors() &&
                confirmed.deletionGuard.isApprovedBy(request.approval))
        }
        val started = System.nanoTime()
        try {
            val outcome = runRules(request.rules, request.policies, request.approval, confirmed?.planFingerprint,
                request.runAt, confirmed?.reviewedAlbums.orEmpty(), manual = request)
            if (outcome is ManualState.Finished) recordFeedback(request.rules, outcome.result, started)
            outcome
        } finally {
            remoteFileCache.clear()
        }
    }

    suspend fun syncRule(rule: SyncRule): SyncRunResult = try {
        syncRules(listOf(rule))
    } finally {
        remoteFileCache.clear()
    }

    suspend fun previewEnabledTwoWayRules(
        conflictPolicies: Map<String, SyncConflictPolicy> = emptyMap()
    ): SyncPreview = withContext(Dispatchers.IO) {
        val enabledRules = rules.first().filter { it.enabled && it.mode.runsInBackground() }
        if (enabledRules.isEmpty()) {
            return@withContext SyncPreview(
                accountId = null,
                targetId = null,
                errors = listOf("没有启用的后台同步或备份规则")
            )
        }
        previewRules(enabledRules, conflictPolicies)
    }

    suspend fun syncEnabledTwoWayRules(
        conflictPolicies: Map<String, SyncConflictPolicy> = emptyMap(),
        deletionApproval: SyncDeletionApproval? = null,
        expectedPlanFingerprint: String? = null
    ): SyncRunResult = withContext(Dispatchers.IO) {
        val enabledRules = rules.first().filter { it.enabled && it.mode.runsInBackground() }
        if (enabledRules.isEmpty()) {
            return@withContext SyncRunResult(
                accountId = null,
                targetId = null,
                status = SyncRunStatus.COMPLETED,
                message = "没有启用的后台同步或备份规则"
            )
        }
        try {
            syncRules(
                inputRules = enabledRules,
                conflictPolicies = conflictPolicies,
                deletionApproval = deletionApproval,
                expectedPlanFingerprint = expectedPlanFingerprint
            )
        } finally {
            remoteFileCache.clear()
        }
    }

    suspend fun logDetailsFor(logId: String): List<SyncLogDetailEntity> = withContext(Dispatchers.IO) {
        logDao.getDetailsForLog(logId)
    }

    suspend fun authorizationLogId(result: SyncRunResult): String? = withContext(Dispatchers.IO) {
        val pending = result.operationResults.firstOrNull {
            it.operation.type == SyncOperationType.TRASH_LOCAL && it.status == SyncOperationStatus.PENDING_AUTHORIZATION
        } ?: return@withContext null
        trashDao.getByOperationId(pending.operation.id)?.logId
    }

    // Reconcile only the operations returned by MediaStore for this run. A failed query must
    // stay resumable, and re-delivery of the same result must not increase localTrash twice.
    suspend fun updateAuthorizationLog(logId: String?, result: SyncRunResult) = withContext(Dispatchers.IO) {
        if (logId == null) return@withContext
        val log = logDao.getLog(logId)?.takeIf { it.pendingAuthorization > 0 } ?: return@withContext
        val byId = result.operationResults.filter { it.operation.type == SyncOperationType.TRASH_LOCAL }
            .associateBy { it.operation.id }
        val details = logDao.getDetailsForLog(logId)
        val changes = details.mapNotNull { detail ->
            if (detail.status != SyncOperationStatus.PENDING_AUTHORIZATION.name ||
                detail.operationType != SyncOperationType.TRASH_LOCAL.name) return@mapNotNull null
            val item = byId[detail.operationId] ?: return@mapNotNull null
            if (item.status == SyncOperationStatus.PENDING_AUTHORIZATION) return@mapNotNull null
            detail.copy(status = item.status.name, message = item.message)
        }
        if (changes.isEmpty()) return@withContext
        val pending = (log.pendingAuthorization - changes.size).coerceAtLeast(0)
        val confirmed = changes.count { it.status == SyncOperationStatus.SUCCESS.name }
        val previousFailure = details.any {
            it.status == SyncOperationStatus.FAILED.name ||
                (it.status == SyncOperationStatus.SKIPPED.name && it.operationType != SyncOperationType.WRITE_SNAPSHOT.name) ||
                (it.status == SyncOperationStatus.CANCELLED.name && it.operationType != SyncOperationType.TRASH_LOCAL.name)
        }
        val previousKept = details.any {
            it.status == SyncOperationStatus.CANCELLED.name && it.operationType == SyncOperationType.TRASH_LOCAL.name
        }
        val status = when {
            pending > 0 || previousFailure || result.status == SyncRunStatus.FAILED -> SyncRunStatus.FAILED
            previousKept -> SyncRunStatus.ORIGINALS_KEPT
            else -> result.status
        }
        val transferFailure = details.asSequence().filter { it.status == SyncOperationStatus.FAILED.name }
            .mapNotNull { it.toOperationResult() }.toList().failureCount()
        val message = when {
            pending > 0 -> "还有 $pending 个文件待核验，可在此继续检查"
            transferFailure != null -> transferFailure.summary(log.uploads, log.downloads, log.localTrash + log.remoteTrash + confirmed) +
                " · " + transferFailure.hint
            previousFailure -> "已核验系统回收状态，部分操作未完成"
            previousKept -> "部分手机原图已保留"
            else -> result.message
        }
        logDao.saveAuthorizationResult(log.copy(
            pendingAuthorization = pending,
            pendingAuthorizationResolved = pending == 0,
            localTrash = log.localTrash + confirmed,
            status = status.name,
            message = message
        ), changes)
    }

    suspend fun resumePendingMediaTrashAuthorization(logId: String): SyncRunResult = withContext(Dispatchers.IO) {
        if (!syncInProgress.compareAndSet(false, true)) {
            val message = "已有同步、恢复或清理任务正在运行"
            return@withContext SyncRunResult(null, null, SyncRunStatus.FAILED, message = message, errors = listOf(message))
        }
        try {
            val records = trashRecords.first().filter { record ->
                record.logId == logId && record.statusValue() == SyncTrashStatus.PENDING_AUTHORIZATION
            }
            if (records.isEmpty()) {
                return@withContext SyncRunResult(
                    accountId = null,
                    targetId = null,
                    status = SyncRunStatus.COMPLETED,
                    message = "该批系统回收操作已经处理完成"
                )
            }
            val originalLog = logDao.getLog(logId)
            val detailsByOperationId = logDao.getDetailsForLog(logId)
                .groupBy { it.operationId }
                .mapNotNull { (id, rows) -> rows.singleOrNull()?.toOperationResult()?.let { id to it } }
                .toMap()
            val now = System.currentTimeMillis()
            val visibleRecords = mutableListOf<SyncTrashRecordEntity>()
            val verifiedRecords = mutableListOf<SyncTrashRecordEntity>()
            val unresolvedRecords = mutableListOf<SyncTrashRecordEntity>()
            val errors = mutableListOf<String>()
            val confirmedOperationIds = mutableSetOf<String>()
            val failedOperationMessages = mutableMapOf<String, String>()
            var confirmedCount = 0
            records.forEach { record ->
                val uri = record.trashPath
                    ?.takeIf { it.isNotBlank() }
                    ?.let(Uri::parse)
                if (uri == null) {
                    val message = "系统回收 URI 不存在：${record.displayName}"
                    errors += message
                    failedOperationMessages[record.operationId] = message
                    trashDao.upsert(
                        record.copy(
                            status = SyncTrashStatus.FAILED.name,
                            updatedAt = now,
                            lastError = message
                        )
                    )
                    return@forEach
                }
                mediaRepository.queryTrashState(uri).fold(
                    onSuccess = { state ->
                        when (state) {
                            MediaTrashState.TRASHED -> {
                                confirmedCount++
                                confirmedOperationIds += record.operationId
                                trashDao.upsert(
                                    record.copy(
                                        status = SyncTrashStatus.AVAILABLE.name,
                                        trashedAt = record.trashedAt ?: now,
                                        updatedAt = now,
                                        lastError = null
                                    )
                                )
                            }
                            MediaTrashState.VISIBLE -> visibleRecords += record
                            MediaTrashState.MISSING -> {
                                val message = "照片已不存在，无法继续系统回收：${record.displayName}"
                                errors += message
                                failedOperationMessages[record.operationId] = message
                                trashDao.upsert(
                                    record.copy(
                                        status = SyncTrashStatus.MISSING.name,
                                        updatedAt = now,
                                        lastError = message
                                    )
                                )
                            }
                        }
                    },
                    onFailure = { error ->
                        val message = "无法核验系统回收状态：${error.message ?: record.displayName}"
                        errors += message
                        unresolvedRecords += record
                        trashDao.upsert(record.copy(updatedAt = now, lastError = message))
                    }
                )
            }

            val pendingRequests = mutableListOf<SyncPendingTrashRequest>()
            visibleRecords
                .groupBy { it.authorizationBatchId ?: it.id }
                .forEach { (batchId, candidates) ->
                    suspend fun reject(record: SyncTrashRecordEntity, reason: String) {
                        val message = "$reason，已停止回收：${record.displayName}"
                        errors += message
                        failedOperationMessages[record.operationId] = message
                        trashDao.upsert(record.copy(
                            status = SyncTrashStatus.FAILED.name,
                            updatedAt = System.currentTimeMillis(),
                            lastError = message
                        ))
                    }
                    // Finish network I/O before the final read of the originals.
                    val batchRecords = candidates.filter { record ->
                        val failure = pendingTransferFailure(record, detailsByOperationId)
                        if (failure != null) reject(record, failure)
                        failure == null
                    }.filter { record ->
                        val failure = pendingSourceFailure(record)
                        if (failure != null) reject(record, failure)
                        failure == null
                    }
                    if (batchRecords.isEmpty()) return@forEach
                    verifiedRecords += batchRecords
                    val uris = batchRecords.map { Uri.parse(requireNotNull(it.trashPath)) }
                    when (val request = mediaRepository.createTrashRequestForUris(uris)) {
                        is MediaOperationResult.PermissionRequired -> pendingRequests += SyncPendingTrashRequest(
                            batchId = batchId,
                            pendingIntent = request.pendingIntent,
                            operationIds = batchRecords.map { it.operationId }.toSet()
                        )
                        is MediaOperationResult.Failed -> errors += request.message
                        MediaOperationResult.Success -> errors += "系统未返回回收授权请求"
                    }
                }

            val pendingRecords = verifiedRecords + unresolvedRecords
            val refreshed = records.mapNotNull { record ->
                val historical = detailsByOperationId[record.operationId] ?: return@mapNotNull null
                when {
                    record in pendingRecords -> historical.copy(
                        status = SyncOperationStatus.PENDING_AUTHORIZATION,
                        message = record.lastError ?: "等待系统回收站确认"
                    )
                    record.operationId in confirmedOperationIds -> historical.copy(
                        status = SyncOperationStatus.SUCCESS,
                        message = "已核验照片位于系统回收站"
                    )
                    else -> historical.copy(
                        status = SyncOperationStatus.FAILED,
                        message = failedOperationMessages[record.operationId] ?: record.lastError
                    )
                }
            }
            // Restoring a pending MediaStore prompt must not hide an earlier upload
            // failure or count previously confirmed photos as newly trashed.
            val changes = refreshed.associateBy { it.operation.id }
            val operationResults = detailsByOperationId.map { (id, prior) -> changes[id] ?: prior }
            val failures = operationResults.failureCount()
            errors += operationResults.filter { it.status == SyncOperationStatus.FAILED }.mapNotNull { it.message }
            val uploads = originalLog?.uploads ?: 0
            val downloads = originalLog?.downloads ?: 0
            val localTrash = (originalLog?.localTrash ?: 0) + confirmedCount
            val remoteTrash = originalLog?.remoteTrash ?: 0
            val pendingCount = pendingRecords.size
            val message = when {
                pendingRequests.isNotEmpty() && failedOperationMessages.isNotEmpty() ->
                    "还有 $pendingCount 个文件等待系统回收站确认。${failedOperationMessages.values.first()}"
                pendingRequests.isNotEmpty() -> "还有 $pendingCount 个文件等待系统回收站确认"
                pendingCount > 0 -> "仍有 $pendingCount 个文件无法重建系统回收请求"
                failures != null -> failures.summary(uploads, downloads, localTrash + remoteTrash) + " · " + failures.hint
                errors.isNotEmpty() -> errors.first()
                else -> "系统回收状态核验完成"
            }
            SyncRunResult(
                accountId = records.map { it.accountId }.distinct().singleOrNull(),
                targetId = records.map { it.targetId }.distinct().singleOrNull(),
                logId = logId,
                status = if (pendingCount == 0 && errors.isEmpty() && failures == null) SyncRunStatus.COMPLETED else SyncRunStatus.FAILED,
                summary = SyncPlanSummary(
                    uploads = uploads, downloads = downloads, localTrash = localTrash, remoteTrash = remoteTrash,
                    deletes = originalLog?.deletes ?: 0, conflicts = originalLog?.conflicts ?: 0,
                    skipped = originalLog?.skipped ?: 0, pendingAuthorization = pendingCount
                ),
                message = message,
                errors = errors.distinct(),
                pendingTrashIntent = pendingRequests.firstOrNull()?.pendingIntent,
                pendingTrashCount = pendingCount,
                pendingTrashRequests = pendingRequests,
                operationResults = operationResults
            )
        } finally {
            syncInProgress.set(false)
        }
    }

    private fun currentMediaPhoto(uri: Uri): PhotoItem? =
        context.contentResolver.query(uri, MediaStoreHelper.imageProjection, null, null, null)?.use { cursor ->
            if (cursor.count != 1 || !cursor.moveToFirst()) return@use null
            MediaStoreHelper.photoFromCursor(cursor).takeIf { it.uri == uri }
        }

    private fun mediaOriginalPath(photo: PhotoItem): String =
        listOfNotNull(photo.relativePath?.trim('/')?.takeIf { it.isNotBlank() }, photo.displayName)
            .joinToString("/")

    // Log details lack MediaStore timestamps. Persist them with the source digest.
    private fun mediaSourceFingerprint(photo: PhotoItem, hash: String): String =
        "media-v1:${photo.id}:${photo.dateAdded}:${photo.dateModified}:$hash"

    private fun pendingSourceFailure(record: SyncTrashRecordEntity): String? {
        val photo = try {
            currentMediaPhoto(Uri.parse(requireNotNull(record.trashPath)))
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        } ?: return "无法核验原图身份"
        if (photo.displayName != record.displayName || mediaOriginalPath(photo) != record.originalPath ||
            photo.size != record.size || photo.size <= 0
        ) return "原图位置或大小已变化"
        val hash = photoHash(photo) ?: return "无法读取原图内容"
        return if (mediaSourceFingerprint(photo, hash) == record.contentHash) null
        else "原图身份、修改时间或内容已变化"
    }

    private suspend fun pendingTransferFailure(
        record: SyncTrashRecordEntity,
        details: Map<String, SyncOperationResult>
    ): String? {
        val result = details[record.operationId] ?: return "缺少有效的回收日志"
        val trash = result.operation
        if (record.sideValue() != SyncTrashSide.LOCAL_MEDIA ||
            result.status != SyncOperationStatus.PENDING_AUTHORIZATION ||
            trash.type != SyncOperationType.TRASH_LOCAL || trash.riskType != SyncRiskType.SOURCE_TRASH ||
            trash.ruleId != record.ruleId || trash.accountId != record.accountId || trash.targetId != record.targetId ||
            trash.sourcePath != record.displayName || trash.displayName != record.displayName || trash.size != record.size
        ) return "回收日志与原图记录不符"
        val fingerprint = record.contentHash?.takeIf { it.startsWith("media-v1:") }
            ?: return "缺少原图校验信息，请重新同步"
        val transfers = trash.prerequisiteOperationIds.map { id ->
            details[id]?.takeIf { it.status == SyncOperationStatus.SUCCESS }?.operation
                ?: return "缺少已成功的传输记录"
        }
        if (transfers.none { it.ruleId == trash.ruleId && it.accountId == trash.accountId }) {
            return "无法确认对应的传输副本"
        }
        for (transfer in transfers) {
            try {
                val failure = verifyPendingTransfer(record, transfer, fingerprint.substringAfterLast(':'))
                if (failure != null) return failure
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                return "传输目标不可访问，无法核验副本"
            }
        }
        return null
    }

    private suspend fun verifyPendingTransfer(
        record: SyncTrashRecordEntity,
        transfer: SyncOperation,
        originalHash: String
    ): String? {
        val rule = ruleDao.getRuleById(transfer.ruleId)?.toModel() ?: return "传输规则不存在"
        if (!rule.enabled || rule.targetType != SyncTargetType.ALBUM || rule.targetId != record.targetId ||
            rule.accountId != transfer.accountId || transfer.targetId != record.targetId ||
            transfer.riskType != SyncRiskType.COPY
        ) return "传输目标已变化"
        val remotePath = when (transfer.type) {
            SyncOperationType.UPLOAD_LOCAL_TO_REMOTE -> {
                if (rule.mode != SyncMode.PHONE_TO_REMOTE_MOVE || transfer.sourcePath != record.displayName ||
                    transfer.size != record.size || transfer.destinationPath != childRemotePath(rule.remotePath, record.displayName)
                ) return "上传记录与原图或目标不符"
                transfer.destinationPath
            }
            SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL -> {
                if (rule.mode != SyncMode.TWO_WAY || rule.id != record.ruleId ||
                    transfer.sourcePath != childRemotePath(rule.remotePath, transfer.displayName)
                ) return "下载记录与传输目标不符"
                transfer.sourcePath
            }
            else -> return "无法确认传输类型"
        } ?: return "缺少传输路径"
        if (remoteSyncFilePathSafetyError(remotePath) != null) return "传输路径无效"
        val account = accountDao.getAccount(transfer.accountId) ?: return "传输账号不存在"
        val client = remoteClientFactory.create(account.toModel(passwordCipher.decrypt(account.encryptedPassword)))
        val remoteHash = MoveRemoteFile(client, remotePath).hash(transfer.size)
            ?: return "无法核验远端文件内容"
        if (transfer.type == SyncOperationType.UPLOAD_LOCAL_TO_REMOTE) {
            return if (remoteHash == originalHash) null else "远端备份内容已变化"
        }
        val albumId = rule.albumId ?: return "下载目标相册不存在"
        val copy = mediaRepository.scanAlbumForSync(albumId).getOrThrow().singleOrNull {
            it.uri.toString() != record.trashPath && it.displayName == transfer.destinationPath && it.size == transfer.size
        } ?: return "下载副本缺失或已变化"
        return if (photoHash(copy) == remoteHash) null else "无法确认下载副本内容"
    }

    suspend fun retryPlanForLog(logId: String): SyncRetryPlan = withContext(Dispatchers.IO) {
        val operationResults = logDao.getDetailsForLog(logId)
            .mapNotNull { it.toOperationResult() }
        val operations = operationResults
            .map { it.operation }
            .distinct()
        val ruleModesById = operations
            .map { it.ruleId }
            .distinct()
            .mapNotNull { ruleId -> ruleDao.getRuleById(ruleId)?.toModel()?.let { it.id to it.mode } }
            .toMap()
        SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(
                operations = operations,
                ruleModesById = ruleModesById
            ),
            operationResults = operationResults
        )
    }

    suspend fun verifyRetryPlan(retryPlan: SyncRetryPlan): SyncRetryPreflightResult = withContext(Dispatchers.IO) {
        val retryOperationsById = retryPlan.operations.associateBy { it.id }
        SyncRetryPreflight.verify(
            retryPlan = retryPlan,
            remoteClientForAccount = { accountId ->
                val accountRow = accountDao.getAccount(accountId)
                if (accountRow == null) {
                    null
                } else {
                    val account = accountRow.toModel(passwordCipher.decrypt(accountRow.encryptedPassword))
                    rememberAccountName(account)
                    remoteClientFactory.create(account)
                }
            },
            localTargetMatches = { requirement ->
                val retryOperation = retryOperationsById[requirement.retryOperationId]
                val rule = retryOperation?.let { ruleDao.getRuleById(it.ruleId)?.toModel() }
                if (rule == null) false else verifyRetryLocalTarget(rule, requirement)
            }
        )
    }

    suspend fun prepareRetryPlan(retryPlan: SyncRetryPlan): SyncRetryPlan = withContext(Dispatchers.IO) {
        SyncRetryPlanner.applyPreflight(retryPlan, verifyRetryPlan(retryPlan))
    }

    suspend fun executeRetryPlan(
        retryPlan: SyncRetryPlan,
        deletionApproval: SyncDeletionApproval? = null
    ): SyncRunResult {
        if (!syncInProgress.compareAndSet(false, true)) {
            val message = "已有同步、恢复或清理任务正在运行"
            return SyncRunResult(
                accountId = retryPlan.operations.map { it.accountId }.distinct().singleOrNull(),
                targetId = retryPlan.operations.map { it.targetId }.distinct().singleOrNull(),
                status = SyncRunStatus.FAILED,
                message = message,
                errors = listOf(message)
            )
        }
        return try {
            executeRetryPlanLocked(retryPlan, deletionApproval)
        } finally {
            transfers.close()
            syncInProgress.set(false)
            remoteFileCache.clear()
        }
    }

    private suspend fun executeRetryPlanLocked(
        retryPlan: SyncRetryPlan,
        deletionApproval: SyncDeletionApproval?
    ): SyncRunResult = withContext(Dispatchers.IO) {
        cancelRequested.set(false)
        recoverInterruptedTrashOperationsLocked()
        pendingInProgressTrashRecord()?.let { record ->
            val message = "${record.displayName} 的回收站操作尚未完成，暂不能重试同步"
            return@withContext SyncRunResult(
                accountId = retryPlan.operations.map { it.accountId }.distinct().singleOrNull(),
                targetId = retryPlan.operations.map { it.targetId }.distinct().singleOrNull(),
                status = SyncRunStatus.FAILED,
                message = message,
                errors = listOf(message)
            )
        }
        val preparedPlan = prepareRetryPlan(retryPlan)
        val retryRules = retryRulesFor(preparedPlan)
        val retryRuleById = retryRules.associateBy { it.id }
        if (preparedPlan.needsFreshPreview(retryRules)) {
            val message = "这组操作需要重新检查规则，请核对文件后再执行"
            return@withContext SyncRunResult(null, null, SyncRunStatus.FAILED,
                message = message, errors = listOf(message), retryPlan = preparedPlan)
        }
        if (preparedPlan.operations.isNotEmpty()) {
            // A history entry is not evidence that a file still has the same identity.
            // Require each ordinary retry to be an exact copy in today's plan as well.
            remoteFileCache.clear()
            val latest = buildExecutionPlan(retryRules)
            if (latest.errors.isNotEmpty() || !preparedPlan.matchesCopies(latest)) {
                val message = latest.errors.firstOrNull()?.format() ?: "文件或规则已变化，请检查后再同步"
                return@withContext SyncRunResult(null, null, SyncRunStatus.FAILED,
                    message = message, errors = listOf(message))
            }
        }
        val compatibilityErrors = SyncPlanSafety.unsupportedLocalMediaTrashErrors(
            operations = preparedPlan.operations,
            ruleById = retryRuleById,
            supportsRecoverableLocalMediaTrash = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        )
        if (compatibilityErrors.isNotEmpty()) {
            val formattedErrors = compatibilityErrors.map { it.format() }
            return@withContext SyncRunResult(
                accountId = retryRules.map { it.accountId }.distinct().singleOrNull(),
                targetId = retryRules.map { it.targetId }.distinct().singleOrNull(),
                status = SyncRunStatus.FAILED,
                message = formattedErrors.first(),
                errors = formattedErrors,
                retryPlan = preparedPlan
            )
        }
        val protectedCounts = mutableMapOf<String, Int>()
        retryRules.forEach { rule ->
            val localCount = localPreviewMap(rule).fold(
                onSuccess = { it.size },
                onFailure = { error ->
                    val message = formatRuleError(
                        rule,
                        error.message ?: "重试前无法完整扫描本地照片或目录"
                    )
                    return@withContext SyncRunResult(
                        accountId = retryRules.map { it.accountId }.distinct().singleOrNull(),
                        targetId = retryRules.map { it.targetId }.distinct().singleOrNull(),
                        status = SyncRunStatus.FAILED,
                        message = message,
                        errors = listOf(message),
                        retryPlan = preparedPlan
                    )
                }
            )
            protectedCounts[rule.id] = maxOf(
                fileStateDao.getStatesForRule(rule.id).size,
                localCount
            )
        }
        val executionPlan = SyncExecutionPlan(
            operations = preparedPlan.operations,
            warnings = preparedPlan.warnings,
            ruleModesById = retryRuleById.mapValues { it.value.mode },
            protectedItemCount = protectedCounts.values.sum(),
            protectedItemCountsByRule = protectedCounts
        )
        val operationResults = mutableListOf<SyncOperationResult>()
        val errors = mutableListOf<String>()
        updateProgress(
            phase = SyncProgressPhase.PLANNING,
            rules = retryRules,
            completedOps = 0,
            totalOps = preparedPlan.operations.size,
            completedBytes = 0L,
            totalBytes = preparedPlan.operations.sumOf { it.size },
            currentFileName = "准备重试"
        )

        if (retryRules.isEmpty() && preparedPlan.operations.isNotEmpty()) {
            errors += "重试规则不存在，无法执行"
        }
        errors += SyncRetryRuleHealthGate.blockingErrors(
            retryPlan = preparedPlan,
            rules = retryRules,
            accountName = { accountId -> accountDisplayName(accountId) },
            hasPersistedLocalTreePermission = { treeUri -> hasPersistedLocalTreePermission(treeUri) }
        )
        errors += SyncBackupPolicy.destructiveOperationErrors(executionPlan).map { it.format() }

        val deletionGuard = SyncDeletionGuard.evaluate(
            executionPlan,
            SyncSafetyPreferences.get(context)
        )
        if (!deletionGuard.isApprovedBy(deletionApproval)) {
            val message = deletionGuard.warningText()
                ?: "删除重试已暂停，请返回同步规则检查后重试"
            val blockedResults = SyncDeletionGuard.blockedOperationResults(executionPlan, message)
            val logError = tryLogSyncResult(
                rules = retryRules,
                status = SyncRunStatus.AWAITING_DELETION_APPROVAL,
                summary = executionPlan.summary,
                message = message,
                errors = listOf(message),
                operationResults = blockedResults
            )
            val resultErrors = if (logError == null) listOf(message) else listOf(message, logError)
            updateProgress(
                phase = SyncProgressPhase.FAILED,
                rules = retryRules,
                completedOps = 0,
                totalOps = preparedPlan.operations.size,
                completedBytes = 0L,
                totalBytes = preparedPlan.operations.sumOf { it.size },
                currentFileName = message,
                canCancel = false
            )
            return@withContext SyncRunResult(
                accountId = preparedPlan.operations.map { it.accountId }.distinct().singleOrNull(),
                targetId = preparedPlan.operations.map { it.targetId }.distinct().singleOrNull(),
                status = SyncRunStatus.AWAITING_DELETION_APPROVAL,
                summary = executionPlan.summary,
                message = message,
                errors = resultErrors,
                operationResults = blockedResults,
                deletionGuard = deletionGuard
            )
        }

        if (errors.isEmpty() && preparedPlan.isReadyToExecute()) {
            transfers.start(executionPlan)
            val rulesById = retryRules.associateBy { it.id }
            while (!cancelRequested.get()) {
                SyncRetryExecutionPlanner.skippedByFailedPrerequisites(preparedPlan, operationResults)
                    .forEach { appendOperationResult(executionPlan, operationResults, it) }
                val nextOperations = SyncRetryExecutionPlanner.nextRunnableOperations(preparedPlan, operationResults)
                if (nextOperations.isEmpty()) break
                val completedBefore = operationResults.map { it.operation }.toSet()
                nextOperations.forEach { operation ->
                    if (isCancellationRequested(errors)) return@forEach
                    executeRetryOperation(
                        operation = operation,
                        rulesById = rulesById,
                        plan = executionPlan,
                        operationResults = operationResults,
                        errors = errors
                    )
                }
                nextOperations
                    .filter { operation ->
                        operation !in operationResults.map { it.operation }.toSet() &&
                            operation !in completedBefore
                    }
                    .forEach { operation ->
                        recordRetryOperationResult(
                            executionPlan,
                            operationResults,
                            operation,
                            SyncOperationStatus.FAILED,
                            "重试操作没有返回结果"
                        )
                    }
            }
        }

        for (rule in retryRules.filter { it.mode.isBackupMode() }) {
            commitBackupSnapshot(rule, executionPlan, operationResults, errors, partial = true)
        }
        val directErrors = (preparedPlan.warnings + errors).distinct()
        val finalizationBeforeLog = SyncRetryRunFinalizer.finalize(
            retryPlan = preparedPlan,
            operationResults = operationResults,
            directErrors = directErrors,
            cancelled = cancelRequested.get()
        )
        val logError = tryLogSyncResult(
            rules = retryRules,
            status = finalizationBeforeLog.audit.status,
            summary = finalizationBeforeLog.audit.summary,
            message = finalizationBeforeLog.audit.message,
            errors = finalizationBeforeLog.audit.errors,
            operationResults = finalizationBeforeLog.operationResults
        )
        val finalization = SyncRetryRunFinalizer.finalize(
            retryPlan = preparedPlan,
            operationResults = operationResults,
            directErrors = directErrors,
            cancelled = cancelRequested.get(),
            logError = logError
        )
        updateProgress(
            phase = if (finalization.audit.status == SyncRunStatus.COMPLETED) SyncProgressPhase.COMPLETED else if (cancelRequested.get()) SyncProgressPhase.CANCELLED else SyncProgressPhase.FAILED,
            rules = retryRules,
            completedOps = SyncProgressCalculator.completedOps(finalization.operationResults),
            totalOps = preparedPlan.operations.size,
            completedBytes = SyncProgressCalculator.completedBytes(finalization.operationResults),
            totalBytes = preparedPlan.operations.sumOf { it.size },
            currentFileName = finalization.audit.message,
            canCancel = false
        )
        val nextRetryPlan = if (finalization.audit.status == SyncRunStatus.FAILED) {
            SyncRetryPlanner.fromPreviousRun(executionPlan, finalization.operationResults)
                .takeIf { it.hasFeedback() }
        } else {
            null
        }
        SyncRunResult(
            accountId = if (preparedPlan.operations.map { it.accountId }.distinct().size == 1) preparedPlan.operations.firstOrNull()?.accountId else null,
            targetId = if (preparedPlan.operations.map { it.targetId }.distinct().size == 1) preparedPlan.operations.firstOrNull()?.targetId else null,
            status = finalization.audit.status,
            summary = finalization.audit.summary,
            message = finalization.audit.message,
            errors = finalization.audit.errors,
            operationResults = finalization.operationResults,
            retryPlan = nextRetryPlan
        )
    }

    private suspend fun retryRulesFor(retryPlan: SyncRetryPlan): List<SyncRule> {
        val rules = retryPlan.operations
            .map { it.ruleId }
            .distinct()
            .mapNotNull { ruleId -> ruleDao.getRuleById(ruleId)?.toModel()?.forManualSync() }
        return rules.map { rule ->
            val accountRow = accountDao.getAccount(rule.accountId)
            if (accountRow == null) {
                rule
            } else {
                val account = accountRow.toModel(passwordCipher.decrypt(accountRow.encryptedPassword))
                rememberAccountName(account)
                val historicalRemotePath = retryPlan.operations
                    .asSequence()
                    .filter { it.ruleId == rule.id }
                    .mapNotNull { operation -> operation.destinationPath ?: operation.sourcePath }
                    .firstOrNull()
                val historicalDate = historicalRemotePath?.let {
                    SyncRemotePathTemplate.inferDate(rule.remotePath, rule.targetName, account.name, it)
                } ?: LocalDate.now()
                SyncRemotePathTemplate.resolve(rule.remotePath, rule.targetName, account.name, historicalDate)
                    .getOrNull()
                    ?.let { rule.copy(remotePath = it) }
                    ?: rule
            }
        }
    }

    private suspend fun executeRetryOperation(
        operation: SyncOperation,
        rulesById: Map<String, SyncRule>,
        plan: SyncExecutionPlan,
        operationResults: MutableList<SyncOperationResult>,
        errors: MutableList<String>
    ) {
        val rule = rulesById[operation.ruleId]
        if (rule == null) {
            recordRetryOperationResult(plan, operationResults, operation, SyncOperationStatus.FAILED, "同步规则不存在，无法重试")
            return
        }
        SyncRetryOperationSafety.pathSafetyError(operation, rule.remotePath)?.let { message ->
            errors += message
            recordRetryOperationResult(plan, operationResults, operation, SyncOperationStatus.FAILED, message)
            return
        }
        if (!SyncOperationExecutor.canRun(
                operation,
                operationResults.associateBy { it.operation.id },
                plan.operations.associateBy { it.id }
            )
        ) {
            appendOperationResult(plan, operationResults, SyncOperationExecutor.skipBecausePrerequisiteFailed(operation))
            return
        }
        runCatching {
            when (operation.type) {
                SyncOperationType.UPLOAD_LOCAL_TO_REMOTE -> retryUpload(operation, rule, plan, operationResults, errors)
                SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL -> retryDownload(operation, rule, plan, operationResults, errors)
                SyncOperationType.TRASH_LOCAL -> retryLocalTrash(operation, rule, plan, operationResults, errors)
                SyncOperationType.TRASH_REMOTE -> retryRemoteTrash(operation, rule, plan, operationResults, errors)
                SyncOperationType.WRITE_SNAPSHOT -> commitCurrentSnapshot(rule, plan, operationResults, errors)
                SyncOperationType.CONFLICT_COPY -> recordRetryOperationResult(
                    plan,
                    operationResults,
                    operation,
                    SyncOperationStatus.SKIPPED,
                    "冲突副本需要重新检查规则后处理"
                )
            }
        }.onFailure { error ->
            if (error is CancellationException) throw error
            val message = "重试执行失败：${error.message ?: error::class.java.simpleName}"
            errors += message
            recordRetryOperationResult(plan, operationResults, operation, SyncOperationStatus.FAILED, message)
        }
    }

    private suspend fun retryUpload(
        operation: SyncOperation,
        rule: SyncRule,
        plan: SyncExecutionPlan,
        operationResults: MutableList<SyncOperationResult>,
        errors: MutableList<String>
    ) {
        val remotePath = operation.destinationPath
        if (remotePath.isNullOrBlank()) {
            recordRetryOperationResult(plan, operationResults, operation, SyncOperationStatus.FAILED, "缺少远程目标路径，无法重试上传")
            return
        }
        val client = remoteClientForRetry(operation.accountId, errors) ?: run {
            recordRetryOperationResult(plan, operationResults, operation, SyncOperationStatus.FAILED, "账号不可用，无法重试上传")
            return
        }
        if (verifyRemoteFile(client, remotePath, rule.storedSize(operation.size))) {
            recordRetryOperationResult(plan, operationResults, operation, SyncOperationStatus.FAILED, "远端目标已存在，请检查后重试")
            return
        }
        when (rule.targetType) {
            SyncTargetType.ALBUM -> {
                val photo = retryAlbumPhoto(rule, operation.sourcePath, operation.displayName)
                if (photo == null) {
                    recordRetryOperationResult(plan, operationResults, operation, SyncOperationStatus.FAILED, "本地照片不存在，无法重试上传")
                    return
                }
                check(photo.displayName == operation.sourcePath && photo.size == operation.size &&
                    photo.dateModified == operation.sourceModifiedAt) { "本地照片已变更，请检查后重试" }
                uploadPhotoToRemote(rule, client, photo, remotePath, errors, plan, operationResults)
            }
            SyncTargetType.LOCAL_DIRECTORY -> {
                val localClient = retryLocalClient(rule, operation, plan, operationResults) ?: return
                val entry = localClient.scanFiles().getOrThrow()
                    .firstOrNull { it.relativePath == operation.sourcePath }
                if (entry == null) {
                    recordRetryOperationResult(plan, operationResults, operation, SyncOperationStatus.FAILED, "本地文件不存在，无法重试上传")
                    return
                }
                check(entry.size == operation.size && entry.modifiedAt == operation.sourceModifiedAt) {
                    "本地文件已变更，请检查后重试"
                }
                uploadLocalDirectoryEntry(rule, client, localClient, entry, remotePath, errors, plan, operationResults)
            }
        }
    }

    private suspend fun retryDownload(
        operation: SyncOperation,
        rule: SyncRule,
        plan: SyncExecutionPlan,
        operationResults: MutableList<SyncOperationResult>,
        errors: MutableList<String>
    ) {
        val remotePath = operation.sourcePath
        val localPath = operation.destinationPath
        if (remotePath.isNullOrBlank() || localPath.isNullOrBlank()) {
            recordRetryOperationResult(plan, operationResults, operation, SyncOperationStatus.FAILED, "缺少下载路径，无法重试")
            return
        }
        if (retryLocalTargetMatches(rule, localPath, operation.size)) {
            recordRetryOperationResult(plan, operationResults, operation, SyncOperationStatus.FAILED, "手机目标已存在，请检查后重试")
            return
        }
        val client = remoteClientForRetry(operation.accountId, errors) ?: run {
            recordRetryOperationResult(plan, operationResults, operation, SyncOperationStatus.FAILED, "账号不可用，无法重试下载")
            return
        }
        val remote = SyncTransferVerifier.verifiedFile(client, remotePath, operation.size)
        check(remote != null && remote.modifiedAt == operation.sourceModifiedAt) { "远端文件已变更，请检查后重试" }
        when (rule.targetType) {
            SyncTargetType.ALBUM -> downloadRemoteToAlbum(rule, client, remote, localPath, errors, plan, operationResults)
            SyncTargetType.LOCAL_DIRECTORY -> {
                val localClient = retryLocalClient(rule, operation, plan, operationResults) ?: return
                downloadRemoteToLocalDirectory(rule, client, localClient, remote, localPath, overwrite = false, errors, plan, operationResults)
            }
        }
    }

    private suspend fun retryLocalTrash(
        operation: SyncOperation,
        rule: SyncRule,
        plan: SyncExecutionPlan,
        operationResults: MutableList<SyncOperationResult>,
        errors: MutableList<String>
    ) {
        val decision = SyncSourceTrashGate.evaluate(
            operation = operation,
            resultsById = operationResults.associateBy { it.operation.id },
            cancelled = cancelRequested.get(),
            missingPlanMessage = "本地回收计划不存在：${operation.displayName}",
            expectedOperationsById = plan.operations.associateBy { it.id }
        )
        decision.operationResult?.let { appendOperationResult(plan, operationResults, it) }
        decision.errorMessage?.let { errors += it }
        if (!decision.canTrash) return
        when (rule.targetType) {
            SyncTargetType.ALBUM -> {
                val photo = retryAlbumPhoto(rule, operation.sourcePath, operation.displayName)
                if (photo == null) {
                    recordRetryOperationResult(plan, operationResults, operation, SyncOperationStatus.FAILED, "本地照片不存在，无法移入回收站")
                    return
                }
                val message = "请在同步记录中检查手机原图回收状态"
                errors += message
                recordRetryOperationResult(
                    plan,
                    operationResults,
                    operation,
                    SyncOperationStatus.FAILED,
                    message
                )
            }
            SyncTargetType.LOCAL_DIRECTORY -> {
                val localClient = retryLocalClient(rule, operation, plan, operationResults) ?: return
                val entry = localClient.scanFiles().getOrThrow()
                    .firstOrNull { it.relativePath == operation.sourcePath }
                if (entry == null) {
                    val result = SyncLocalTrashResult.forDirectoryEntry(
                        operation = operation,
                        path = operation.sourcePath ?: operation.displayName,
                        entryExists = false,
                        movedToTrash = false
                    )
                    result.message?.let { errors += it }
                    appendOperationResult(plan, operationResults, result)
                } else {
                    // Preflight may have removed already successful uploads from the retry plan.
                    val copies = if (rule.mode == SyncMode.PHONE_TO_REMOTE_MOVE) {
                        val targets = ruleDao.getEnabledRulesForTarget(rule.targetId)
                            .map { it.toModel() }.filter { it.mode == SyncMode.PHONE_TO_REMOTE_MOVE }
                        check(targets.any { it.id == rule.id }) { "移动规则已变化，已保留源文件" }
                        resolveRulesForExecution(targets).map { target ->
                            val remote = remoteClientForRetry(target.accountId, errors)
                                ?: error("无法核验远端副本，已保留源文件")
                            MoveRemoteFile(remote, childRemotePath(target.remotePath, entry.relativePath))
                        }
                    } else emptyList()
                    val result = moveLocalTreeToTrash(operation, rule, localClient, entry, copies = copies)
                    result.message?.let { errors += it }
                    appendOperationResult(plan, operationResults, result)
                }
            }
        }
    }

    private suspend fun retryRemoteTrash(
        operation: SyncOperation,
        rule: SyncRule,
        plan: SyncExecutionPlan,
        operationResults: MutableList<SyncOperationResult>,
        errors: MutableList<String>
    ) {
        val remotePath = operation.sourcePath
        if (remotePath.isNullOrBlank()) {
            recordRetryOperationResult(plan, operationResults, operation, SyncOperationStatus.FAILED, "缺少远程源路径，无法重试回收")
            return
        }
        val decision = SyncSourceTrashGate.evaluate(
            operation = operation,
            resultsById = operationResults.associateBy { it.operation.id },
            cancelled = cancelRequested.get(),
            missingPlanMessage = formatRuleError(rule, "远程回收计划不存在：$remotePath"),
            expectedOperationsById = plan.operations.associateBy { it.id }
        )
        decision.operationResult?.let { appendOperationResult(plan, operationResults, it) }
        decision.errorMessage?.let { errors += it }
        if (!decision.canTrash) return
        val client = remoteClientForRetry(operation.accountId, errors) ?: run {
            recordRetryOperationResult(plan, operationResults, operation, SyncOperationStatus.FAILED, "账号不可用，无法重试远程回收")
            return
        }
        if (rule.mode == SyncMode.REMOTE_TO_PHONE_MOVE) {
            val source = MoveRemoteFile(client, remotePath)
            val path = relativeRemotePath(rule, remotePath).ifBlank { operation.displayName }
            val matches = when (rule.targetType) {
                SyncTargetType.ALBUM -> {
                    val photo = mediaRepository.scanAlbumForSync(requireNotNull(rule.albumId)).getOrThrow()
                        .singleOrNull { it.displayName == path.substringAfterLast('/') }
                    photo != null && matchesMovedPhoto(source, operation.size, photo)
                }
                SyncTargetType.LOCAL_DIRECTORY -> matchesMovedTreeFile(
                    source, operation.size, LocalTreeFileClient(context, requireNotNull(rule.localTreeUri)), path
                )
            }
            check(matches && !cancelRequested.get()) { "无法确认本地副本内容一致，已保留远端源文件：$remotePath" }
        }
        appendRemoteTrashResult(plan, operationResults, operation, remotePath, client, errors)
    }

    private suspend fun remoteClientForRetry(accountId: String, errors: MutableList<String>): RemoteFileClient? {
        val accountRow = accountDao.getAccount(accountId)
        if (accountRow == null) {
            errors += "账号不存在：$accountId"
            return null
        }
        val account = accountRow.toModel(passwordCipher.decrypt(accountRow.encryptedPassword))
        rememberAccountName(account)
        return remoteClientFactory.create(account)
    }

    private fun retryLocalClient(
        rule: SyncRule,
        operation: SyncOperation,
        plan: SyncExecutionPlan,
        operationResults: MutableList<SyncOperationResult>
    ): LocalTreeFileClient? {
        val treeUri = rule.localTreeUri
        if (treeUri.isNullOrBlank()) {
            recordRetryOperationResult(plan, operationResults, operation, SyncOperationStatus.FAILED, "本地目录授权不存在")
            return null
        }
        return LocalTreeFileClient(context, treeUri)
    }

    private suspend fun retryAlbumPhoto(rule: SyncRule, sourcePath: String?, displayName: String): PhotoItem? {
        val albumId = rule.albumId ?: return null
        return mediaRepository.scanAlbumForSync(albumId)
            .getOrThrow()
            .firstOrNull { it.displayName == sourcePath || it.displayName == displayName }
    }

    private suspend fun retryLocalTargetMatches(rule: SyncRule, destinationPath: String, size: Long): Boolean {
        return when (rule.targetType) {
            SyncTargetType.ALBUM -> {
                val target = localPreviewMap(rule).getOrThrow()[destinationPath]?.photo
                SyncLocalTransferVerifier.albumPhotoMatches(target, destinationPath, size)
            }
            SyncTargetType.LOCAL_DIRECTORY -> {
                val treeUri = rule.localTreeUri ?: return false
                verifyLocalTreeFile(LocalTreeFileClient(context, treeUri), destinationPath, size)
            }
        }
    }

    private fun recordRetryOperationResult(
        plan: SyncExecutionPlan,
        operationResults: MutableList<SyncOperationResult>,
        operation: SyncOperation,
        status: SyncOperationStatus,
        message: String? = null
    ) {
        appendOperationResult(plan, operationResults, SyncOperationResult(operation, status, message))
    }


    private suspend fun previewRules(
        rules: List<SyncRule>,
        conflictPolicies: Map<String, SyncConflictPolicy> = emptyMap(),
        runAt: Long = System.currentTimeMillis(),
        scope: Map<String, ReviewedAlbum> = emptyMap()
    ): SyncPreview {
        return try {
            val executionRules = resolveRulesForExecution(rules)
            SyncPreviewBuilder.fromPlan(
                rules = rules,
                plan = buildExecutionPlan(executionRules, conflictPolicies, runAt, scope),
                safetySettings = SyncSafetyPreferences.get(context),
                conflictPolicies = conflictPolicies
            )
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            SyncPreviewBuilder.failed(rules, unexpectedErrorMessage("生成同步预览失败", error))
        }
    }

    private suspend fun resolveRulesForExecution(rules: List<SyncRule>): List<SyncRule> = rules.map { rule ->
        val accountRow = accountDao.getAccount(rule.accountId) ?: return@map rule
        val account = accountRow.toModel(passwordCipher.decrypt(accountRow.encryptedPassword))
        rememberAccountName(account)
        SyncRemotePathTemplate.resolve(
            template = rule.remotePath,
            albumName = rule.targetName,
            accountName = account.name
        ).getOrNull()?.let { resolvedPath -> rule.copy(remotePath = resolvedPath) } ?: rule
    }

    private suspend fun buildExecutionPlan(
        rules: List<SyncRule>,
        conflictPolicies: Map<String, SyncConflictPolicy> = emptyMap(),
        runAt: Long = System.currentTimeMillis(),
        reviewedAlbums: Map<String, ReviewedAlbum> = emptyMap(),
        retryPhotos: FailedPhotoUploads? = null,
        snapshotGuards: MutableMap<String, TwoWaySnapshotGuard> = mutableMapOf()
    ): SyncExecutionPlan {
        val albumBatches = mutableMapOf<String, ReviewedAlbum>()
        val deferredPhotos = mutableSetOf<Long>()
        val skipped = mutableListOf<SyncSkipItem>()
        val pendingScreenshots = hashSetOf<Long>()
        val conflicts = mutableListOf<SyncConflictItem>()
        val ignoredTwoWayKeys = mutableMapOf<String, MutableSet<String>>()
        val operations = mutableListOf<SyncOperation>()
        val warnings = mutableListOf<String>()
        val errors = mutableListOf<SyncPlanError>()
        val uploadOperationsByRule = mutableMapOf<String, List<SyncOperation>>()
        val ruleById = rules.associateBy { it.id }
        val plannedRules = mutableListOf<SyncRule>()
        val protectedItemCountsByRule = mutableMapOf<String, Int>()

        rules.forEach { rule ->
            val operationStartIndex = operations.size
            val configError = rule.validateOptions() ?: if (rule.options.encryptionKey.isNotEmpty() &&
                !com.local.slidebox.data.sync.security.EncryptedCopy.validKey(passwordCipher.decrypt(rule.options.encryptionKey))) {
                "恢复密钥不可用，请在高级选项中重新填写"
            } else null
            if (configError != null) {
                errors += SyncPlanError(rule.accountId, rule.targetId, rule.id, null, null, configError,
                    targetName = rule.targetName)
                return@forEach
            }
            val accountRow = accountDao.getAccount(rule.accountId)
            if (accountRow == null) {
                errors += SyncPlanError(
                    accountId = rule.accountId,
                    targetId = rule.targetId,
                    ruleId = rule.id,
                    operationType = null,
                    fileName = null,
                    message = "账号不存在：${rule.accountId}",
                    targetName = rule.targetName
                )
                return@forEach
            }
            val account = accountRow.toModel(passwordCipher.decrypt(accountRow.encryptedPassword))
            rememberAccountName(account)
            val healthCheck = SyncRuleHealthChecker.check(
                rule = rule,
                accountName = account.name,
                hasPersistedLocalTreePermission = hasPersistedLocalTreePermission(rule.localTreeUri)
            )
            warnings += healthCheck.warnings
            if (healthCheck.errors.isNotEmpty()) {
                errors += healthCheck.errors
                return@forEach
            }
            val localScan = localPreviewMap(rule, retryPhotos?.files?.keys)
            if (localScan.isFailure) {
                errors += SyncPlanError(
                    accountId = rule.accountId,
                    targetId = rule.targetId,
                    ruleId = rule.id,
                    operationType = null,
                    fileName = rule.targetName,
                    message = localScan.exceptionOrNull()?.message ?: "本地照片或目录扫描失败",
                    accountName = account.name,
                    targetName = rule.targetName
                )
                return@forEach
            }
            val allLocal = localScan.getOrThrow()
            val scanned = if (retryPhotos == null) allLocal else retryPhotos.files.mapValues { (name, row) ->
                val current = allLocal[name]
                check(current != null && current.size == row.size && current.modifiedAt == row.sourceModifiedAt &&
                    current.photo != null && current.photo.dateAdded <= retryPhotos.failedAt / 1000L) {
                    "上次失败的照片已移走或发生变化，未上传或回收"
                }
                current
            }
            val local = if (rule.targetType == SyncTargetType.ALBUM &&
                (rule.mode == SyncMode.PHONE_TO_REMOTE_MOVE || rule.mode == SyncMode.PHONE_TO_REMOTE_BACKUP)) {
                val currentIds = scanned.mapValues { requireNotNull(it.value.photo).id }
                val batch = reviewedAlbums[rule.id]
                albumBatches[rule.id] = batch ?: ReviewedAlbum(currentIds)
                if (batch == null) scanned else {
                    if (!batch.matches(currentIds)) {
                        errors += SyncPlanError(rule.accountId, rule.targetId, rule.id, null, null,
                            "本次同步的照片已移走、改名或被替换，请检查后重试", account.name, rule.targetName)
                        return@forEach
                    }
                    // Exclude new captures before filters, collision naming and trash planning. Rebuild
                    // in the same order so additions cannot change a reviewed destination name.
                    if (!batch.selectedOnly) currentIds.forEach { (name, id) -> if (name !in batch.idsByName) deferredPhotos += id }
                    batch.idsByName.keys.associateWith { scanned.getValue(it) }
                }
            } else scanned
            if (hasUnsafeRemotePathSegments(rule.remotePath)) {
                errors += SyncPlanError(
                    accountId = rule.accountId,
                    targetId = rule.targetId,
                    ruleId = rule.id,
                    operationType = null,
                    fileName = rule.remotePath,
                    message = "远程路径不能包含 . 或 .. 相对路径段",
                    accountName = account.name,
                    targetName = rule.targetName
                )
                return@forEach
            }
            if (RemoteTrashPath.isTrashPath(rule.remotePath)) {
                errors += SyncPlanError(
                    accountId = rule.accountId,
                    targetId = rule.targetId,
                    ruleId = rule.id,
                    operationType = null,
                    fileName = rule.remotePath,
                    message = "远程路径不能位于 .slidebox_trash 回收目录",
                    accountName = account.name,
                    targetName = rule.targetName
                )
                return@forEach
            }
            val filter = rule.options.filter
            val aiEnabled = rule.options.aiOnly && screenshotEnabled()
            val decisions = if (aiEnabled) {
                screenshotDao?.classifications().orEmpty().associateBy { it.mediaId }
            } else emptyMap()
            fun skip(path: String, size: Long, reason: String) {
                skipped += SyncSkipItem(rule.id, path, size, reason)
            }
            fun localExclusion(item: LocalPreviewEntry): String? {
                if (rule.options.aiOnly) {
                    val photo = item.photo ?: return "非截图文件"
                    ScreenshotSelection.skipReason(aiEnabled, decisions[photo.id], photo.dateAdded) {
                        photoHash(photo)
                    }?.let { return it }
                }
                return filter.exclusionReason(item.key, item.size, item.modifiedAt, runAt)
            }
            fun remoteExclusion(file: RemoteFileEntry): String? {
                if (rule.targetType == SyncTargetType.ALBUM && FileKind.of(file.name) != FileKind.IMAGE) {
                    return "相册只接收图片"
                }
                return filter.exclusionReason(relativeRemotePath(rule, file.path), file.size, file.modifiedAt, runAt)
            }
            val localSources = if (rule.mode.inbound || rule.mode == SyncMode.TWO_WAY) local.values else {
                local.values.filter { item ->
                    val reason = localExclusion(item)
                    if (reason != null) skip(item.key, item.size, reason)
                    reason == null
                }
            }
            fun remoteKey(item: LocalPreviewEntry): String {
                val path = rule.options.archive.target(item.key, item.modifiedAt, captureTime(rule, item), runAt)
                return if (rule.options.encryptionKey.isNotEmpty()) "$path.sbx" else path
            }
            val outbound = rule.mode == SyncMode.PHONE_TO_REMOTE_MOVE || rule.mode == SyncMode.PHONE_TO_REMOTE_BACKUP
            val previousStates = if (rule.mode.moving) emptyList() else fileStateDao.getStatesForRule(rule.id)
                .filter { SyncPathRules.isRemotePathUnderRoot(rule.remotePath, it.remotePath) }
            val previous = previousStates.associateBy { it.localKey ?: relativeRemotePath(rule, it.remotePath) }
            val uploadNames = if (!outbound) emptyMap() else localSources.associate { entry ->
                val decision = entry.photo?.let { decisions[it.id] }
                entry.key to (ScreenshotSelection.existingName(rule, decision) ?: remoteKey(entry))
            }
            val candidates = linkedSetOf<String>()
            if (outbound) {
                uploadNames.forEach { (key, name) ->
                    val destination = childRemotePath(rule.remotePath, name)
                    retryPhotos?.checkDestination(key, destination)
                    candidates += destination
                    previous[key]?.let { candidates += it.remotePath }
                }
            }
            if (retryPhotos != null) check(uploadNames.keys == retryPhotos.files.keys) {
                "失败照片已不符合当前筛选条件，未上传或回收"
            }
            val client = remoteClientFactory.create(account)
            if (!outbound || candidates.isNotEmpty()) {
                SyncRemoteDirectoryPreflight.verifyAvailable(client, rule, account.name)?.let { error ->
                    errors += error
                    return@forEach
                }
            }
            val remoteFilesResult = if (!outbound) remoteFilesForRule(rule, client) else runCatching {
                SyncRemoteFileScanner.destinations(client, rule.remotePath, candidates) { done, total ->
                    if (cancelRequested.get() && syncInProgress.get()) error("同步已取消")
                    updateRuleProgress(SyncProgressPhase.PLANNING, rule, 0, "检查上传目标 $done / $total")
                }
            }
            if (remoteFilesResult.isFailure) {
                remoteFilesResult.exceptionOrNull()?.let { if (it is CancellationException) throw it }
                errors += SyncPlanError(
                    accountId = rule.accountId,
                    targetId = rule.targetId,
                    ruleId = rule.id,
                    operationType = null,
                    fileName = rule.remotePath,
                    message = remoteFilesResult.exceptionOrNull()?.message ?: "远程目录扫描失败",
                    accountName = account.name,
                    targetName = rule.targetName
                )
                return@forEach
            }
            val remoteFiles = remoteFilesResult.getOrDefault(emptyList())
            if (retryPhotos != null) check(remoteFiles.isEmpty()) {
                "上次上传的目标已存在，未重复上传或回收原图。请检查目标文件"
            }
            val remoteByKey = if (rule.mode == SyncMode.TWO_WAY) {
                SyncPairing.remoteByLocalKey(rule.remotePath, rule.targetType == SyncTargetType.ALBUM,
                    remoteFiles, local.keys, previous.map { (key, state) -> state.remotePath to key }.toMap())
            } else remoteFiles.associateBy { relativeRemotePath(rule, it.path) }
            val remoteSources = if (!rule.mode.inbound) remoteFiles else remoteFiles.filter { file ->
                val reason = remoteExclusion(file)
                if (reason != null) skip(relativeRemotePath(rule, file.path), file.size, reason)
                reason == null
            }
            fun localKey(file: RemoteFileEntry): String {
                val path = relativeRemotePath(rule, file.path).ifBlank { file.name }
                return rule.options.archive.target(path, file.modifiedAt, null, runAt)
            }
            protectedItemCountsByRule[rule.id] = when (rule.mode) {
                SyncMode.PHONE_TO_REMOTE_BACKUP -> local.size
                SyncMode.REMOTE_TO_PHONE_BACKUP -> remoteFiles.size
                SyncMode.PHONE_TO_REMOTE_MOVE -> local.size
                SyncMode.REMOTE_TO_PHONE_MOVE -> remoteFiles.size
                SyncMode.TWO_WAY -> maxOf(previous.size, remoteFiles.size, local.size)
            }
            when (rule.mode) {
                SyncMode.PHONE_TO_REMOTE_BACKUP, SyncMode.PHONE_TO_REMOTE_MOVE -> {
                    val destinations = OneWayDestinations(rule,
                        remoteByKey.mapValues { (key, file) -> SourceFile(key, file.size, file.modifiedAt) },
                        conflictPolicies, account.name, conflicts, skipped)
                    val byPath = remoteFiles.associateBy { normalizeRemotePath(it.path) }
                    val uploads = mutableListOf<SyncOperation>()
                    for (entry in localSources) {
                        val decision = entry.photo?.let { decisions[it.id] }
                        if (decision?.status == com.local.slidebox.data.db.ScreenshotItem.PENDING) {
                            pendingScreenshots.add(decision.mediaId)
                        }
                        val archived = ScreenshotSelection.existingName(rule, decision)
                        if (archived != null) {
                            val saved = remoteByKey[archived]
                            if (saved != null && saved.size == entry.size) {
                                val pending = decision?.status == com.local.slidebox.data.db.ScreenshotItem.PENDING
                                skip(entry.key, entry.size, if (pending) "已归档 · 待确认回收" else "已归档 · 保留原图")
                                continue
                            }
                            if (saved == null && rule.options.ignoreRemoved) {
                                skip(entry.key, entry.size, "目标已删除，不补传")
                                continue
                            }
                        }
                        val old = previous[entry.key]
                        val counterpart = old?.let { byPath[normalizeRemotePath(it.remotePath)] }
                        val unchanged = old != null && old.size == entry.size && old.modifiedAt == entry.modifiedAt
                        val complete = counterpart != null && counterpart.size == rule.storedSize(entry.size) &&
                            (old.remoteModifiedAt == null || counterpart.modifiedAt == old.remoteModifiedAt)
                        if (!rule.mode.moving && rule.options.archive != ArchiveMode.RUN && unchanged &&
                            (complete || (counterpart == null && rule.options.ignoreRemoved))) {
                            skip(entry.key, entry.size, if (complete) "已备份" else "目标已删除，不补传")
                            continue
                        }
                        if (rule.movesPhotos) {
                            val path = childRemotePath(rule.remotePath, uploadNames.getValue(entry.key))
                            val prior = byPath[normalizeRemotePath(path)]
                            if (prior != null) {
                                if (cancelRequested.get() && syncInProgress.get()) error("同步已取消")
                                val photo = requireNotNull(entry.photo)
                                val digest = if (prior.size == entry.size) MoveContentCheck(
                                    listOf(MoveRemoteFile(client, path)), entry.size
                                ) { context.contentResolver.openInputStream(photo.uri) }.verifiedHash() else null
                                if (digest == null) {
                                    conflicts += SyncConflictItem(rule.id, rule.accountId, account.name, rule.targetId,
                                        rule.targetName, entry.displayName, entry.key, SyncConflictPolicy.SKIP)
                                    skip(entry.key, entry.size, "同名冲突或无法校验，双方原件均已保留")
                                } else {
                                    uploads += planUpload(rule, entry, path).copy(matchingRemoteHash = digest,
                                        destinationSize = prior.size, destinationModifiedAt = prior.modifiedAt,
                                        previewUri = photo.uri.toString())
                                }
                                continue
                            }
                        }
                        val source = SourceFile(entry.key, entry.size, entry.modifiedAt, entry.takenAt)
                        val dest = destinations.allocateUpload(source, uploadNames.getValue(entry.key)) { spare ->
                            val candidate = childRemotePath(rule.remotePath, spare)
                            if (candidate in candidates) candidate in byPath
                            else SyncRemoteFileScanner.destinations(client, rule.remotePath, listOf(candidate)).isNotEmpty()
                        } ?: continue
                        uploads += planUpload(rule, entry, childRemotePath(rule.remotePath, dest.path)).copy(
                            conflictPath = dest.conflict, destinationSize = dest.replaced?.size,
                            destinationModifiedAt = dest.replaced?.modified, previewUri = entry.photo?.uri?.toString())
                    }
                    if (rule.mode.moving) uploadOperationsByRule[rule.id] = uploads
                    operations += uploads
                }
                SyncMode.REMOTE_TO_PHONE_BACKUP, SyncMode.REMOTE_TO_PHONE_MOVE -> {
                    val destinations = OneWayDestinations(rule,
                        local.mapValues { (key, file) -> SourceFile(key, file.size, file.modifiedAt) },
                        conflictPolicies, account.name, conflicts, skipped)
                    val byPath = previousStates.associateBy { normalizeRemotePath(it.remotePath) }
                    for (remote in remoteSources) {
                        val old = byPath[normalizeRemotePath(remote.path)]
                        val here = old?.localKey?.let(local::get)
                        val complete = here != null && here.size == remote.size &&
                            (old?.remoteModifiedAt == null || here.modifiedAt == old.modifiedAt)
                        // Older inbound backups only recorded the source time in modifiedAt.
                        val unchanged = old != null && old.size == remote.size &&
                            (old.remoteModifiedAt ?: old.modifiedAt) == remote.modifiedAt
                        if (!rule.mode.moving && rule.options.archive != ArchiveMode.RUN && unchanged &&
                            (complete || (here == null && rule.options.ignoreRemoved))) {
                            skip(remote.name, remote.size, if (complete) "已备份" else "目标已删除，不补传")
                            continue
                        }
                        val source = SourceFile(relativeRemotePath(rule, remote.path), remote.size, remote.modifiedAt)
                        val dest = destinations.allocate(source, localKey(remote)) ?: continue
                        val previousPhoto = dest.replaced?.takeIf { rule.targetType == SyncTargetType.ALBUM }
                        val download = planDownload(rule, remote, dest.path).copy(
                            conflictPath = dest.conflict, replacedAlbumKey = previousPhoto?.key,
                            destinationSize = dest.replaced?.takeIf { previousPhoto == null }?.size,
                            destinationModifiedAt = dest.replaced?.takeIf { previousPhoto == null }?.modified)
                        operations += download
                        if (previousPhoto != null) {
                            operations += planLocalTrash(rule, previousPhoto.key, previousPhoto.key.substringAfterLast('/'),
                                previousPhoto.size, previousPhoto.modified, setOf(download.id)).copy(riskType = SyncRiskType.CONFLICT)
                        }
                        if (rule.mode.moving) operations += planRemoteTrash(rule, remote, setOf(download.id))
                    }
                }
                SyncMode.TWO_WAY -> {
                    val guard = TwoWaySnapshotGuard(rule.targetType)
                    snapshotGuards[rule.id] = guard
                    val occupied = (local.keys + remoteByKey.keys).toMutableSet()
                    val legacyLocal = if (previous.values.any { it.remoteModifiedAt == null }) {
                        rule.localTreeUri?.let { LocalTreeFileClient(context, it) }
                    } else null
                    val legacyPhotos = if (rule.targetType == SyncTargetType.ALBUM &&
                        previous.values.any { it.remoteModifiedAt == null }) {
                        mediaRepository.scanAlbumForSync(checkNotNull(rule.albumId)).getOrThrow().associateBy { it.displayName }
                    } else emptyMap()
                    var conflictsForRule = 0
                    for (key in (local.keys + remoteByKey.keys).sorted()) {
                        val here = local[key]
                        val there = remoteByKey[key]
                        val old = previous[key]
                        // Always test both sides of a pair before interpreting absence as deletion.
                        val excluded = here?.let(::localExclusion) ?: there?.let(::remoteExclusion)
                        if (excluded != null) {
                            ignoredTwoWayKeys.getOrPut(rule.id) { mutableSetOf() }.add(key)
                            skip(key, here?.size ?: there?.size ?: 0, excluded)
                            continue
                        }
                        if (here == null && there != null) {
                            if (rule.options.propagate && old != null && SyncPairing.unchanged(there.size, there.modifiedAt, old.size, old.remoteModifiedAt)) {
                                operations += planRemoteTrash(rule, there)
                            } else {
                                if (old != null) warnings += "本地删除与远程修改冲突，保留远程版本：$key"
                                operations += planDownload(rule, there, key)
                            }
                            continue
                        }
                        if (there == null && here != null) {
                            if (rule.options.propagate && old?.remoteModifiedAt != null && SyncPairing.unchanged(here.size, here.modifiedAt, old.size, old.modifiedAt)) {
                                operations += planLocalTrash(rule, key, here.displayName, here.size, sourceModifiedAt = here.modifiedAt)
                            } else {
                                if (old != null) warnings += "远程删除与本地修改冲突，保留本地版本：$key"
                                operations += planUpload(rule, here, old?.remotePath ?: childRemotePath(rule.remotePath, key))
                            }
                            continue
                        }
                        if (here == null || there == null) continue
                        // v8 used a single mixed clock. Establish a new baseline only for equal content.
                        if (old != null && old.remoteModifiedAt == null && here.size == there.size) {
                            val localHash = legacyLocal?.contentHash(key) ?: legacyPhotos[key]?.let(::photoHash)
                            val remoteHash = client.download(there.path).getOrThrow().use(SyncContentHasher::sha256)
                            if (localHash == remoteHash) {
                                guard.remember(key, here.size, here.modifiedAt, there)
                                continue
                            }
                        }
                        val decision = guard.planFile(key, here.size, here.modifiedAt,
                            there, old?.size, old?.modifiedAt, old?.remoteModifiedAt)
                        val resolution = when (decision) {
                            SyncChangeDecision.NONE -> { skip(key, here.size, "两端相同"); continue }
                            SyncChangeDecision.UPLOAD_LOCAL -> SyncConflictResolution.PREFER_LOCAL
                            SyncChangeDecision.DOWNLOAD_REMOTE, SyncChangeDecision.DOWNLOAD_REMOTE_AND_TRASH_LOCAL ->
                                SyncConflictResolution.PREFER_REMOTE
                            SyncChangeDecision.DOWNLOAD_CONFLICT_COPY -> {
                                conflictsForRule++
                                operations += planConflict(rule, key)
                                conflictPolicyFor(rule, key, conflictPolicies).toResolution()
                            }
                        }
                        val stamp = maxOf(here.modifiedAt, there.modifiedAt)
                        fun reserve(name: String) = SyncPathRules.uniquePath(name) { it in occupied }.also { occupied += it }
                        when (resolution) {
                            SyncConflictResolution.KEEP_BOTH -> {
                                val copy = reserve(SyncPathRules.conflictPath(key, "remote", stamp))
                                val uploaded = reserve(SyncPathRules.conflictPath(key, "local", stamp))
                                operations += planDownload(rule, there, copy)
                                operations += planUpload(rule, here, childRemotePath(rule.remotePath, uploaded))
                            }
                            SyncConflictResolution.PREFER_LOCAL ->
                                operations += planUpload(rule, here, there.path).copy(
                                    destinationSize = there.size, destinationModifiedAt = there.modifiedAt)
                            SyncConflictResolution.PREFER_REMOTE -> {
                                if (rule.targetType == SyncTargetType.ALBUM) {
                                    val download = planDownload(rule, there, reserve(key))
                                    operations += download
                                    operations += planLocalTrash(rule, key, here.displayName, here.size,
                                        sourceModifiedAt = here.modifiedAt, prerequisites = setOf(download.id))
                                } else {
                                    operations += planDownload(rule, there, key).copy(
                                        destinationSize = here.size, destinationModifiedAt = here.modifiedAt)
                                }
                            }
                            SyncConflictResolution.SKIP -> Unit
                        }
                    }
                    if (conflictsForRule > 0) {
                        warnings += conflictPolicyWarning(rule, conflictsForRule, conflictPolicies)
                    }
                }
            }
            SyncRemoteDirectoryPreflight.requiredWriteDirectories(operations.drop(operationStartIndex)).forEach { target ->
                SyncRemoteDirectoryPreflight.verifyWritable(client, target)?.let { error ->
                    errors += error
                }
            }
            SyncRemoteTrashPreflight.requiredTrashDirectories(operations.drop(operationStartIndex)).forEach { target ->
                SyncRemoteTrashPreflight.verifyWritable(client, target)?.let { error ->
                    errors += error
                }
            }
            plannedRules += rule
        }

        operations += SyncPlanSafety.localTrashOperationsAfterAllUploads(uploadOperationsByRule, ruleById)
        operations += plannedRules.map { planSnapshot(it) }
        errors += SyncPlanSafety.duplicateOperationIdErrors(operations)
        errors += SyncPlanSafety.duplicateCopyDestinationErrors(operations)
        errors += SyncPlanSafety.localPathOperationErrors(operations)
        errors += SyncPlanSafety.remoteFilePathOperationErrors(operations)
        errors += SyncPlanSafety.remoteUnsafePathOperationErrors(operations)
        errors += SyncPlanSafety.remoteTrashPathOperationErrors(operations)
        errors += SyncPlanSafety.singleDirectionTrashPrerequisiteErrors(operations, ruleById)
        errors += SyncBackupPolicy.destructiveOperationErrors(
            SyncExecutionPlan(
                operations = operations,
                ruleModesById = ruleById.mapValues { it.value.mode }
            )
        )
        errors += SyncPlanSafety.unsupportedLocalMediaTrashErrors(
            operations = operations,
            ruleById = ruleById,
            supportsRecoverableLocalMediaTrash = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        )
        return SyncExecutionPlan(
            operations = operations,
            warnings = warnings,
            errors = errors,
            ruleModesById = ruleById.mapValues { it.value.mode },
            protectedItemCount = protectedItemCountsByRule.values.sum(),
            protectedItemCountsByRule = protectedItemCountsByRule,
            skippedFiles = skipped,
            ignoredTwoWayKeys = ignoredTwoWayKeys,
            oneWayConflicts = conflicts,
            screenshotsToReview = pendingScreenshots.size,
            reviewedAlbums = albumBatches,
            deferredPhotos = deferredPhotos.size
        )
    }

    private fun updateNoRuleFailureProgress(targetName: String, message: String) {
        _syncProgress.value = SyncProgress(
            currentTargetName = targetName,
            phase = SyncProgressPhase.FAILED,
            completedOps = 0,
            totalOps = 0,
            completedBytes = 0L,
            totalBytes = 0L,
            currentFileName = message,
            canCancel = false
        )
    }

    private fun unexpectedErrorMessage(prefix: String, error: Throwable): String =
        "$prefix：${error.message ?: error::class.java.simpleName}"

    private fun rememberAccountName(account: SyncAccount) {
        accountNamesById[account.id] = account.name
    }

    private fun accountDisplayName(accountId: String): String =
        SyncProgressIdentity.accountDisplayName(accountId, accountNamesById)

    private fun formatRuleError(rule: SyncRule, message: String): String =
        SyncRuleErrorFormatter.format(rule, accountNamesById, message)

    private fun conflictPolicyWarning(
        rule: SyncRule,
        count: Int,
        conflictPolicies: Map<String, SyncConflictPolicy>
    ): String = if (conflictPolicies.keys.any { it.startsWith("${rule.id}\u0000") }) {
        "检测到 $count 个双端变化冲突，已为本次同步应用逐文件选择"
    } else {
        "检测到 $count 个双端变化冲突，处理策略：${rule.conflictPolicy.toDisplayLabel()}"
    }

    private fun conflictPolicyFor(
        rule: SyncRule,
        relativePath: String,
        conflictPolicies: Map<String, SyncConflictPolicy>
    ): SyncConflictPolicy = SyncConflictSelection.resolve(
        ruleId = rule.id,
        relativePath = relativePath,
        defaultPolicy = rule.conflictPolicy,
        selections = conflictPolicies
    )

    private fun updateProgress(
        phase: SyncProgressPhase,
        rules: List<SyncRule>,
        completedOps: Int,
        totalOps: Int,
        completedBytes: Long,
        totalBytes: Long,
        currentFileName: String?,
        canCancel: Boolean = true
    ) {
        val first = rules.firstOrNull()
        _syncProgress.value = SyncProgress(
            currentTargetName = if (rules.map { it.targetName }.distinct().size == 1) first?.targetName else null,
            currentAccountName = null,
            phase = phase,
            completedOps = completedOps,
            totalOps = totalOps,
            completedBytes = completedBytes,
            totalBytes = totalBytes,
            currentFileName = currentFileName,
            canCancel = canCancel
        )
    }

    private fun updateRuleProgress(
        phase: SyncProgressPhase,
        rule: SyncRule,
        completedOps: Int,
        currentFileName: String?
    ) {
        val current = _syncProgress.value
        _syncProgress.value = (current ?: SyncProgress()).copy(
            currentTargetName = rule.targetName,
            currentAccountName = SyncProgressIdentity.accountDisplayName(rule.accountId, accountNamesById),
            phase = phase,
            completedOps = completedOps,
            currentFileName = currentFileName,
            canCancel = true
        )
    }

    private fun isCancellationRequested(errors: MutableList<String>): Boolean {
        transfers.awaitResume()
        if (!cancelRequested.get()) return false
        if ("同步已取消" !in errors) errors += "同步已取消"
        return true
    }

    private fun findPlanOperation(
        plan: SyncExecutionPlan,
        rule: SyncRule,
        type: SyncOperationType,
        sourcePath: String?,
        destinationPath: String?
    ): SyncOperation? = SyncOperationMatcher.find(
        operations = plan.operations,
        ruleId = rule.id,
        targetId = null,
        type = type,
        sourcePath = sourcePath,
        destinationPath = destinationPath
    )

    private fun findTargetPlanOperation(
        plan: SyncExecutionPlan,
        targetId: String,
        type: SyncOperationType,
        sourcePath: String?,
        destinationPath: String?
    ): SyncOperation? = plan.operations.firstOrNull { operation ->
        operation.targetId == targetId &&
            operation.type == type &&
            (sourcePath == null || operation.sourcePath == sourcePath) &&
            (destinationPath == null || operation.destinationPath == destinationPath)
    }

    private fun recordOperationResult(
        plan: SyncExecutionPlan,
        operationResults: MutableList<SyncOperationResult>,
        rule: SyncRule,
        type: SyncOperationType,
        sourcePath: String?,
        destinationPath: String?,
        status: SyncOperationStatus,
        message: String? = null,
        verifiedDestinationTime: Long? = null
    ) {
        val operation = findPlanOperation(plan, rule, type, sourcePath, destinationPath) ?: return
        appendOperationResult(plan, operationResults, SyncOperationResult(operation, status, message, verifiedDestinationTime))
    }

    private fun appendOperationResult(
        plan: SyncExecutionPlan,
        operationResults: MutableList<SyncOperationResult>,
        result: SyncOperationResult
    ) {
        if (operationResults is TransferBuffer) {
            operationResults.add(result)
            return
        }
        if (result.operation !in plan.operations) return
        if (!SyncOperationResultMerger.addOrReplace(operationResults, result)) return
        transfers.complete(result)
        val current = _syncProgress.value
        if (current != null) {
            _syncProgress.value = current.copy(
                completedOps = SyncProgressCalculator.completedOps(operationResults),
                completedBytes = SyncProgressCalculator.completedBytes(operationResults),
                totalOps = plan.operations.size,
                totalBytes = plan.operations.sumOf { it.size }
            )
        }
    }

    private suspend fun uploadChecked(
        rule: SyncRule, client: RemoteFileClient, remotePath: String,
        input: java.io.InputStream, size: Long, expected: RemoteFileEntry?
    ): Result<Unit> {
        val secret = rule.options.encryptionKey
        if (secret.isEmpty()) {
            return if (expected == null) client.upload(remotePath, input, size)
            else client.uploadReplacing(expected, input, size)
        }
        check(rule.mode == SyncMode.PHONE_TO_REMOTE_BACKUP)
        val key = passwordCipher.decrypt(secret)
        check(key.isNotBlank()) { "恢复密钥不可用，已停止上传" }
        return com.local.slidebox.data.sync.security.EncryptedCopy.encrypt(input, key).use {
            if (expected == null) client.upload(remotePath, it, rule.storedSize(size))
            else client.uploadReplacing(expected, it, rule.storedSize(size))
        }
    }

    private suspend fun uploadLocalDirectoryEntry(
        rule: SyncRule,
        client: RemoteFileClient,
        localClient: LocalTreeFileClient,
        entry: LocalTreeFileEntry,
        remotePath: String,
        errors: MutableList<String>,
        plan: SyncExecutionPlan,
        operationResults: MutableList<SyncOperationResult>,
        expected: RemoteFileEntry? = null
    ): Boolean {
        if (isCancellationRequested(errors)) return false
        updateRuleProgress(SyncProgressPhase.UPLOADING, rule, _syncProgress.value?.completedOps ?: 0, entry.relativePath)
        val input = localClient.openInput(entry)
        if (input == null) {
            val message = "无法读取：${entry.relativePath}"
            errors += message
            recordOperationResult(plan, operationResults, rule, SyncOperationType.UPLOAD_LOCAL_TO_REMOTE, entry.relativePath, remotePath, SyncOperationStatus.FAILED, message)
            return false
        }
        val operation = findPlanOperation(plan, rule, SyncOperationType.UPLOAD_LOCAL_TO_REMOTE, entry.relativePath, remotePath)
        val upload = transfers.track(input, operation).use {
            uploadChecked(rule, client, remotePath, it, entry.size, expected)
        }
        val saved = if (upload.isSuccess) SyncTransferVerifier.verifiedFile(client, remotePath, rule.storedSize(entry.size)) else null
        return if (saved != null) {
            recordOperationResult(plan, operationResults, rule, SyncOperationType.UPLOAD_LOCAL_TO_REMOTE,
                entry.relativePath, remotePath, SyncOperationStatus.SUCCESS, verifiedDestinationTime = saved.modifiedAt)
            true
        } else {
            val message = upload.exceptionOrNull()?.message ?: "上传校验失败：${entry.relativePath}"
            errors += message
            recordOperationResult(plan, operationResults, rule, SyncOperationType.UPLOAD_LOCAL_TO_REMOTE, entry.relativePath, remotePath, SyncOperationStatus.FAILED, message)
            false
        }
    }

    private suspend fun downloadRemoteToLocalDirectory(
        rule: SyncRule,
        client: RemoteFileClient,
        localClient: LocalTreeFileClient,
        remote: RemoteFileEntry,
        localPath: String,
        overwrite: Boolean,
        errors: MutableList<String>,
        plan: SyncExecutionPlan,
        operationResults: MutableList<SyncOperationResult>
    ): String? {
        if (isCancellationRequested(errors)) return null
        updateRuleProgress(SyncProgressPhase.DOWNLOADING, rule, _syncProgress.value?.completedOps ?: 0, remote.name)
        val operation = findPlanOperation(plan, rule, SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL, remote.path, localPath)
        val input = client.download(remote.path) { transfers.trackDownload(it, operation) }.getOrNull()
        if (input == null) {
            val message = "下载失败：${remote.path}"
            errors += message
            recordOperationResult(plan, operationResults, rule, SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL, remote.path, localPath, SyncOperationStatus.FAILED, message)
            return null
        }
        val writtenPath = transfers.guardImport(input).use {
            if (operation == null || (overwrite && operation.destinationSize == null)) null
            else if (localClient.writePlannedFile(localPath, it, remote.size, operation.destinationSize,
                    operation.destinationModifiedAt)) localPath else null
        }
        val saved = writtenPath?.let { path ->
            localClient.scanFiles().getOrNull()?.firstOrNull {
                SyncLocalTransferVerifier.localTreeEntryMatches(it.relativePath, it.size, path, remote.size)
            }
        }
        return if (saved != null) {
            recordOperationResult(plan, operationResults, rule, SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL,
                remote.path, writtenPath, SyncOperationStatus.SUCCESS, verifiedDestinationTime = saved.modifiedAt)
            writtenPath
        } else {
            val message = "写入本地目录校验失败：$localPath"
            errors += message
            recordOperationResult(plan, operationResults, rule, SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL, remote.path, localPath, SyncOperationStatus.FAILED, message)
            null
        }
    }

    private suspend fun trashLocalDirectoryEntry(
        rule: SyncRule,
        localClient: LocalTreeFileClient,
        entry: LocalTreeFileEntry,
        errors: MutableList<String>,
        plan: SyncExecutionPlan,
        operationResults: MutableList<SyncOperationResult>
    ): Boolean {
        if (isCancellationRequested(errors)) return false
        val operation = findPlanOperation(plan, rule, SyncOperationType.TRASH_LOCAL, entry.relativePath, null)
        val trashDecision = SyncSourceTrashGate.evaluate(
            operation = operation,
            resultsById = operationResults.associateBy { it.operation.id },
            cancelled = false,
            missingPlanMessage = formatRuleError(rule, "本地回收计划不存在：${entry.relativePath}"),
            expectedOperationsById = plan.operations.associateBy { it.id }
        )
        trashDecision.errorMessage?.let { errors += it }
        trashDecision.operationResult?.let { appendOperationResult(plan, operationResults, it) }
        if (!trashDecision.canTrash || operation == null) return false
        updateRuleProgress(SyncProgressPhase.TRASHING_LOCAL, rule, _syncProgress.value?.completedOps ?: 0, entry.relativePath)
        val result = moveLocalTreeToTrash(operation, rule, localClient, entry)
        result.message?.let { errors += it }
        appendOperationResult(plan, operationResults, result)
        return result.status == SyncOperationStatus.SUCCESS
    }

    private suspend fun trashRemoteEntry(
        rule: SyncRule,
        client: RemoteFileClient,
        remote: RemoteFileEntry,
        errors: MutableList<String>,
        plan: SyncExecutionPlan,
        operationResults: MutableList<SyncOperationResult>
    ): Boolean {
        if (isCancellationRequested(errors)) return false
        val operation = findPlanOperation(plan, rule, SyncOperationType.TRASH_REMOTE, remote.path, null)
        val trashDecision = SyncSourceTrashGate.evaluate(
            operation = operation,
            resultsById = operationResults.associateBy { it.operation.id },
            cancelled = false,
            missingPlanMessage = formatRuleError(rule, "远程回收计划不存在：${remote.path}"),
            expectedOperationsById = plan.operations.associateBy { it.id }
        )
        trashDecision.errorMessage?.let { errors += it }
        trashDecision.operationResult?.let { appendOperationResult(plan, operationResults, it) }
        if (!trashDecision.canTrash || operation == null) return false
        updateRuleProgress(SyncProgressPhase.TRASHING_REMOTE, rule, _syncProgress.value?.completedOps ?: 0, remote.name)
        val result = moveRemoteToTrash(operation, client, remote.path)
        result.message?.let { errors += it }
        appendOperationResult(plan, operationResults, result)
        return result.status == SyncOperationStatus.SUCCESS
    }

    private suspend fun appendRemoteTrashResult(
        plan: SyncExecutionPlan,
        operationResults: MutableList<SyncOperationResult>,
        operation: SyncOperation,
        remotePath: String,
        client: RemoteFileClient,
        errors: MutableList<String>
    ): SyncOperationResult {
        val result = moveRemoteToTrash(operation, client, remotePath)
        result.message?.let { errors += it }
        appendOperationResult(plan, operationResults, result)
        return result
    }

    private suspend fun moveRemoteToTrash(
        operation: SyncOperation,
        client: RemoteFileClient,
        remotePath: String
    ): SyncOperationResult {
        val current = client.fileEntry(remotePath).getOrNull()?.takeIf { it.path == remotePath && !it.isDirectory }
        if (current == null || current.size != operation.size || current.modifiedAt != operation.sourceModifiedAt) {
            return SyncOperationResult(operation, SyncOperationStatus.FAILED, "远程源文件版本无法确认，请检查后重试：$remotePath")
        }
        val record = prepareTrashRecord(
            operation = operation,
            side = SyncTrashSide.REMOTE,
            originalPath = remotePath,
            treeUri = null
        ).getOrElse { error ->
            return SyncOperationResult(
                operation,
                SyncOperationStatus.FAILED,
                "无法登记远程回收操作，源文件已保留：${error.message ?: remotePath}"
            )
        }
        if (record.statusValue() == SyncTrashStatus.AVAILABLE && !record.trashPath.isNullOrBlank()) {
            return SyncOperationResult(operation, SyncOperationStatus.SUCCESS)
        }
        val move = client.moveToTrashTracked(remotePath)
        val moved = move.getOrNull()
        if (moved == null) {
            markTrashRecordFailed(record, move.exceptionOrNull()?.message ?: "远程回收失败")
            return SyncRemoteTrashResult.forRemoteEntry(operation, remotePath, movedToTrash = false)
        }
        val completed = completeTrashRecord(record, moved.trashPath, moved.size, moved.hash)
        if (completed.isSuccess) {
            return SyncRemoteTrashResult.forRemoteEntry(operation, remotePath, movedToTrash = true)
        }
        val recordError = completed.exceptionOrNull()?.message ?: moved.trashPath
        val rollback = client.restoreFromTrash(
            trashPath = moved.trashPath,
            destinationPath = remotePath,
            conflictPolicy = TrashRestoreConflictPolicy.KEEP_BOTH
        )
        markTrashRecordFailed(
            record,
            if (rollback.isSuccess) "回收记录失败，已恢复源文件：$recordError" else "回收记录及回滚均失败：$recordError"
        )
        return SyncOperationResult(
            operation,
            SyncOperationStatus.FAILED,
            if (rollback.isSuccess) {
                "远程回收记录失败，源文件已恢复：$recordError"
            } else {
                "远程文件已移入回收目录，但记录和回滚均失败：$recordError"
            }
        )
    }

    private suspend fun moveLocalTreeToTrash(
        operation: SyncOperation,
        rule: SyncRule,
        client: LocalTreeFileClient,
        entry: LocalTreeFileEntry,
        expectedHash: String? = null,
        copies: List<MoveRemoteFile> = emptyList()
    ): SyncOperationResult {
        val verifiedHash = if (rule.mode == SyncMode.PHONE_TO_REMOTE_MOVE) {
            val hash = MoveContentCheck(copies, operation.size) { client.openInput(entry) }.verifiedHash()
            if (hash == null || (expectedHash != null && hash != expectedHash) || cancelRequested.get()) {
                return SyncOperationResult(operation, SyncOperationStatus.FAILED, "无法核验远端副本内容，已保留原文件：${entry.relativePath}")
            }
            hash
        } else expectedHash
        if (operation.size != entry.size || operation.sourceModifiedAt != entry.modifiedAt) {
            return SyncOperationResult(operation, SyncOperationStatus.FAILED, "源文件版本已变化或无法确认，请检查后重试：${entry.relativePath}")
        }
        val record = prepareTrashRecord(
            operation = operation,
            side = SyncTrashSide.LOCAL_TREE,
            originalPath = entry.relativePath,
            treeUri = rule.localTreeUri
        ).getOrElse { error ->
            return SyncOperationResult(
                operation,
                SyncOperationStatus.FAILED,
                "无法登记本地回收操作，源文件已保留：${error.message ?: entry.relativePath}"
            )
        }
        if (record.statusValue() == SyncTrashStatus.AVAILABLE && !record.trashPath.isNullOrBlank()) {
            return SyncOperationResult(operation, SyncOperationStatus.SUCCESS)
        }
        val move = client.moveToTrashTracked(entry, verifiedHash)
        val moved = move.getOrNull()
        if (moved == null) {
            markTrashRecordFailed(record, move.exceptionOrNull()?.message ?: "本地回收失败")
            return SyncLocalTrashResult.forDirectoryEntry(
                operation = operation,
                path = entry.relativePath,
                entryExists = true,
                movedToTrash = false
            )
        }
        val completed = completeTrashRecord(record, moved.trashPath, moved.size, moved.hash)
        if (completed.isSuccess) {
            return SyncLocalTrashResult.forDirectoryEntry(
                operation = operation,
                path = entry.relativePath,
                entryExists = true,
                movedToTrash = true
            )
        }
        val recordError = completed.exceptionOrNull()?.message ?: moved.trashPath
        val rollback = client.restoreFromTrash(
            trashPath = moved.trashPath,
            destinationPath = entry.relativePath,
            conflictPolicy = TrashRestoreConflictPolicy.KEEP_BOTH
        )
        markTrashRecordFailed(
            record,
            if (rollback.isSuccess) "回收记录失败，已恢复源文件：$recordError" else "回收记录及回滚均失败：$recordError"
        )
        return SyncOperationResult(
            operation,
            SyncOperationStatus.FAILED,
            if (rollback.isSuccess) {
                "本地回收记录失败，源文件已恢复：$recordError"
            } else {
                "本地文件已移入回收目录，但记录和回滚均失败：$recordError"
            }
        )
    }

    private suspend fun prepareTrashRecord(
        operation: SyncOperation, side: SyncTrashSide, originalPath: String, treeUri: String?
    ): Result<SyncTrashRecordEntity> = runCatching {
        val existing = trashDao.getByOperationId(operation.id)
        val record = trashRecord(existing, operation, side, originalPath, treeUri)
        if (record !== existing) trashDao.upsert(record)
        record
    }

    private suspend fun trashRecordsByOperation(ids: Collection<String>) =
        ids.chunked(400).flatMap { trashDao.getByOperationIds(it) }.associateBy { it.operationId }

    private fun trashRecord(
        existing: SyncTrashRecordEntity?,
        operation: SyncOperation,
        side: SyncTrashSide,
        originalPath: String,
        treeUri: String?,
        trashPath: String? = null,
        authorizationBatchId: String? = null,
        initialStatus: SyncTrashStatus = SyncTrashStatus.MOVING
    ): SyncTrashRecordEntity {
        if (existing?.statusValue() in setOf(SyncTrashStatus.RESTORED, SyncTrashStatus.PURGED)) {
            error("旧回收操作已经结束，拒绝再次执行")
        }
        if (existing?.statusValue() == SyncTrashStatus.AVAILABLE && !existing.trashPath.isNullOrBlank()) {
            return existing
        }
        val now = System.currentTimeMillis()
        return SyncTrashRecordEntity(
            id = existing?.id ?: operation.id,
            operationId = operation.id,
            authorizationBatchId = authorizationBatchId,
            logId = if (authorizationBatchId != null) null else existing?.logId,
            side = side.name,
            accountId = operation.accountId,
            accountName = operation.accountName,
            ruleId = operation.ruleId,
            ruleName = operation.targetName,
            targetId = operation.targetId,
            targetName = operation.targetName,
            treeUri = treeUri,
            originalPath = originalPath,
            trashPath = trashPath,
            restoredPath = null,
            displayName = operation.displayName,
            size = operation.size,
            contentHash = null,
            status = initialStatus.name,
            createdAt = existing?.createdAt ?: now,
            trashedAt = null,
            expiresAt = null,
            restoredAt = null,
            purgedAt = null,
            updatedAt = now,
            lastError = null
        )
    }

    private suspend fun completeTrashRecord(
        record: SyncTrashRecordEntity,
        trashPath: String,
        size: Long,
        hash: String
    ): Result<SyncTrashRecordEntity> = runCatching {
        val now = System.currentTimeMillis()
        val settings = SyncSafetyPreferences.get(context)
        val completed = record.copy(
            trashPath = trashPath,
            size = size,
            contentHash = hash,
            status = SyncTrashStatus.AVAILABLE.name,
            trashedAt = now,
            expiresAt = if (record.sideValue() == SyncTrashSide.LOCAL_MEDIA) null else retentionExpiry(now, settings),
            updatedAt = now,
            lastError = null
        )
        trashDao.upsert(completed)
        completed
    }

    private suspend fun markTrashRecordFailed(record: SyncTrashRecordEntity, message: String) {
        runCatching {
            trashDao.upsert(
                record.copy(
                    status = SyncTrashStatus.FAILED.name,
                    updatedAt = System.currentTimeMillis(),
                    lastError = message
                )
            )
        }
    }

    private suspend fun prepareMediaTrashBatch(
        rule: SyncRule,
        photos: List<PhotoItem>,
        operationsByPhoto: Map<PhotoItem, SyncOperation>,
        verifiedHashes: Map<PhotoItem, String>? = null
    ): Result<MediaTrashBatchTracking> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return Result.failure(
                UnsupportedOperationException("Android 10 不支持可恢复的相册同步回收")
            )
        }
        val authorizationBatchId = UUID.randomUUID().toString()
        return try {
            val existing = trashRecordsByOperation(operationsByPhoto.values.map { it.id })
            check(existing.values.none { it.statusValue() == SyncTrashStatus.PENDING_AUTHORIZATION }) {
                "原批次仍在等待核验，请先处理原批次"
            }
            val current = mediaRepository.scanAlbumForSync(checkNotNull(rule.albumId), rule.localRelativePath.takeIf { rule.mode.inbound })
                .getOrThrow().associateBy { it.id }
            val records = photos.map { photo ->
                val operation = operationsByPhoto[photo] ?: error("系统回收计划不存在：${photo.displayName}")
                check(current[photo.id] == photo && operation.sourceModifiedAt == photo.dateModified &&
                    operation.size == photo.size) { "回收前照片已变化，请检查后重试" }
                val hash = photoHash(photo) ?: error("无法读取原图：${photo.displayName}")
                check(rule.mode != SyncMode.PHONE_TO_REMOTE_MOVE || verifiedHashes?.get(photo) == hash) {
                    "远端未核验或原图已变化：${photo.displayName}"
                }
                trashRecord(
                    existing = existing[operation.id],
                    operation = operation,
                    side = SyncTrashSide.LOCAL_MEDIA,
                    originalPath = mediaOriginalPath(photo),
                    treeUri = null,
                    trashPath = photo.uri.toString(),
                    authorizationBatchId = authorizationBatchId,
                    initialStatus = SyncTrashStatus.PENDING_AUTHORIZATION
                ).copy(contentHash = mediaSourceFingerprint(photo, hash)).also { check(it.authorizationBatchId == authorizationBatchId) { "原图已处理，请检查后重试" } }
            }
            // Validate every item before a single Room transaction. A rejected batch leaves no
            // partial pending records, and observers won't redraw the entire log for each photo.
            check(!cancelRequested.get()) { "已取消回收" }
            trashDao.upsertAll(records)
            Result.success(MediaTrashBatchTracking(authorizationBatchId, records))
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    private suspend fun markMediaTrashPermanentlyDeleted(records: List<SyncTrashRecordEntity>) {
        val now = System.currentTimeMillis()
        records.forEach { record ->
            runCatching {
                trashDao.upsert(
                    record.copy(
                        status = SyncTrashStatus.PURGED.name,
                        trashedAt = now,
                        purgedAt = now,
                        updatedAt = now,
                        lastError = null
                    )
                )
            }
        }
    }

    suspend fun resolvePendingMediaTrash(
        operationIds: Set<String>,
        granted: Boolean
    ): SyncMediaTrashResolution = withContext(Dispatchers.IO) {
        if (operationIds.isEmpty()) return@withContext SyncMediaTrashResolution()
        val now = System.currentTimeMillis()
        val confirmed = mutableSetOf<String>()
        val kept = mutableSetOf<String>()
        val failed = mutableMapOf<String, String>()
        val unresolved = mutableMapOf<String, String>()
        val records = trashRecordsByOperation(operationIds)
        val uris = records.values.filter { it.statusValue() == SyncTrashStatus.PENDING_AUTHORIZATION }
            .mapNotNull { it.trashPath?.takeIf(String::isNotBlank)?.let(Uri::parse) }
        val known = mediaRepository.knownTrashStates(uris)
        val changes = mutableListOf<SyncTrashRecordEntity>()
        for (operationId in operationIds) {
            val record = records[operationId]
            if (record == null) {
                failed[operationId] = "系统回收记录不存在，无法核验操作结果"
                continue
            }
            when (record.statusValue()) {
                SyncTrashStatus.AVAILABLE -> confirmed += operationId
                SyncTrashStatus.CANCELLED, SyncTrashStatus.FAILED, SyncTrashStatus.MISSING ->
                    failed[operationId] = record.lastError ?: "系统回收操作未完成：${record.displayName}"
                SyncTrashStatus.PENDING_AUTHORIZATION -> {
                    fun failure(message: String, status: SyncTrashStatus = SyncTrashStatus.FAILED) {
                        failed[operationId] = message
                        changes += record.copy(status = status.name, updatedAt = now, lastError = message)
                    }
                    val uri = record.trashPath?.takeIf(String::isNotBlank)?.let(Uri::parse)
                    if (uri == null) {
                        failure("系统回收 URI 不存在：${record.displayName}")
                        continue
                    }
                    val state = known[uri] ?: mediaRepository.queryTrashState(uri).getOrElse { error ->
                        val message = "无法核验系统回收状态：${error.message ?: record.displayName}"
                        unresolved[operationId] = message
                        changes += record.copy(updatedAt = now, lastError = message)
                        null
                    }
                    when (state) {
                        MediaTrashState.TRASHED -> {
                            confirmed += operationId
                            changes += record.copy(status = SyncTrashStatus.AVAILABLE.name,
                                trashedAt = record.trashedAt ?: now, updatedAt = now, lastError = null)
                        }
                        MediaTrashState.VISIBLE -> if (granted) {
                            failure("系统返回确认，但照片仍未进入回收站：${record.displayName}")
                        } else {
                            kept += operationId
                            changes += record.copy(status = SyncTrashStatus.CANCELLED.name, updatedAt = now,
                                lastError = "用户取消了系统回收站操作：${record.displayName}")
                        }
                        MediaTrashState.MISSING -> failure("照片已不存在，无法确认系统回收状态：${record.displayName}",
                            SyncTrashStatus.MISSING)
                        null -> Unit
                    }
                }
                else -> unresolved[operationId] = "回收操作状态尚未稳定：${record.displayName}"
            }
        }
        if (changes.isNotEmpty()) trashDao.upsertAll(changes)
        SyncMediaTrashResolution(
            confirmedOperationIds = confirmed,
            keptOperationIds = kept,
            failedOperationMessages = failed,
            unresolvedOperationMessages = unresolved
        )
    }

    suspend fun restoreTrashRecord(
        recordId: String,
        conflictPolicy: TrashRestoreConflictPolicy
    ): SyncTrashActionResult = withContext(Dispatchers.IO) {
        if (!syncInProgress.compareAndSet(false, true)) {
            return@withContext SyncTrashActionResult(false, "已有同步、恢复或清理任务正在运行")
        }
        try {
            val record = trashDao.getById(recordId)
                ?: return@withContext SyncTrashActionResult(false, "回收记录不存在")
            if (record.statusValue() == SyncTrashStatus.PENDING_RESTORE_AUTHORIZATION) {
                return@withContext mediaRestores.resolve(setOf(record.id))
            }
            pendingInProgressTrashRecord()?.let { pending ->
                return@withContext SyncTrashActionResult(
                    false,
                    "${pending.displayName} 的回收站操作尚未完成"
                )
            }
            if (record.statusValue() != SyncTrashStatus.AVAILABLE) {
                return@withContext SyncTrashActionResult(false, "该项目当前不可恢复")
            }
            if (
                trashDao.compareAndSetStatus(
                    id = record.id,
                    expectedStatus = SyncTrashStatus.AVAILABLE.name,
                    newStatus = SyncTrashStatus.RESTORING.name,
                    updatedAt = System.currentTimeMillis()
                ) != 1
            ) {
                return@withContext SyncTrashActionResult(false, "回收项目状态已变化，请刷新后重试")
            }
            when (record.sideValue()) {
                SyncTrashSide.REMOTE -> restoreRemoteTrashRecord(record, conflictPolicy)
                SyncTrashSide.LOCAL_TREE -> restoreLocalTreeTrashRecord(record, conflictPolicy)
                SyncTrashSide.LOCAL_MEDIA -> restoreMediaTrashRecord(record)
                null -> resetTrashRecordAvailable(record, "未知的回收位置：${record.side}")
            }
        } finally {
            syncInProgress.set(false)
            remoteFileCache.clear()
        }
    }

    suspend fun resolvePendingMediaRestore(
        recordIds: Set<String>,
        granted: Boolean
    ): SyncTrashActionResult =
        withContext(Dispatchers.IO) {
            mediaRestores.resolve(recordIds, granted)
        }

    internal class MediaRestoreRecovery(
        private val getById: suspend (String) -> SyncTrashRecordEntity?,
        private val save: suspend (SyncTrashRecordEntity) -> Unit,
        private val query: suspend (String) -> Result<MediaTrashState>
    ) {
        private val mutex = Mutex()

        // Only the current process can still have a live system dialog.
        @Volatile private var activeRequestId: String? = null

        fun requested(id: String) {
            activeRequestId = id
        }

        suspend fun recover(records: List<SyncTrashRecordEntity>, now: Long, staleAfterMillis: Long) {
            val pending = records.filter {
                it.statusValue() == SyncTrashStatus.PENDING_RESTORE_AUTHORIZATION &&
                    (it.id != activeRequestId || it.updatedAt <= now - staleAfterMillis)
            }
            if (pending.isNotEmpty()) resolve(pending.map { it.id }.toSet(), now = now)
        }

        suspend fun resolve(
            recordIds: Set<String>,
            granted: Boolean? = null,
            now: Long = System.currentTimeMillis()
        ): SyncTrashActionResult = mutex.withLock {
            if (recordIds.isEmpty()) {
                return@withLock SyncTrashActionResult(false, "没有等待核验的系统恢复操作")
            }
            val retryIds = mutableSetOf<String>()
            var restoredCount = 0
            val errors = mutableListOf<String>()
            recordIds.forEach { id ->
                if (activeRequestId == id) activeRequestId = null
                val record = getById(id) ?: return@forEach
                if (record.statusValue() != SyncTrashStatus.PENDING_RESTORE_AUTHORIZATION) return@forEach
                val uri = record.trashPath?.takeIf { it.isNotBlank() }
                if (uri == null) {
                    val message = "系统回收站 URI 不存在：${record.displayName}"
                    errors += message
                    save(
                        record.copy(
                            status = SyncTrashStatus.FAILED.name,
                            updatedAt = now,
                            lastError = message
                        )
                    )
                    return@forEach
                }
                query(uri).fold(
                    onSuccess = { state ->
                        when (state) {
                            MediaTrashState.VISIBLE -> {
                                restoredCount++
                                save(
                                    record.copy(
                                        status = SyncTrashStatus.RESTORED.name,
                                        restoredPath = record.originalPath,
                                        restoredAt = now,
                                        updatedAt = now,
                                        lastError = null
                                    )
                                )
                            }
                            MediaTrashState.TRASHED -> {
                                val message = when (granted) {
                                    true -> "系统返回确认，但照片仍在回收站：${record.displayName}"
                                    false -> "用户取消了系统回收站恢复：${record.displayName}"
                                    null -> "照片仍在回收站，可重新申请恢复：${record.displayName}"
                                }
                                errors += message
                                save(
                                    record.copy(
                                        status = SyncTrashStatus.AVAILABLE.name,
                                        updatedAt = now,
                                        lastError = message
                                    )
                                )
                            }
                            MediaTrashState.MISSING -> {
                                val message = "系统回收项目已不存在：${record.displayName}"
                                errors += message
                                save(
                                    record.copy(
                                        status = SyncTrashStatus.MISSING.name,
                                        updatedAt = now,
                                        lastError = message
                                    )
                                )
                            }
                        }
                    },
                    onFailure = { error ->
                        if (error is CancellationException) throw error
                        val message = "无法核验系统恢复状态，请重新核验：${error.message ?: record.displayName}"
                        errors += message
                        retryIds += id
                        save(record.copy(updatedAt = now, lastError = message))
                    }
                )
            }
            SyncTrashActionResult(
                success = errors.isEmpty() && restoredCount > 0,
                message = when {
                    errors.isNotEmpty() -> errors.first()
                    restoredCount > 0 -> "已核验恢复 $restoredCount 个文件"
                    else -> "系统恢复状态没有变化"
                },
                pendingRecordIds = retryIds
            )
        }
    }

    suspend fun purgeTrashRecord(recordId: String): SyncTrashActionResult = withContext(Dispatchers.IO) {
        if (!syncInProgress.compareAndSet(false, true)) {
            return@withContext SyncTrashActionResult(false, "已有同步、恢复或清理任务正在运行")
        }
        try {
            pendingInProgressTrashRecord()?.let { pending ->
                return@withContext SyncTrashActionResult(
                    false,
                    "${pending.displayName} 的回收站操作尚未完成"
                )
            }
            val record = trashDao.getById(recordId)
                ?: return@withContext SyncTrashActionResult(false, "回收记录不存在")
            purgeTrashRecordUnlocked(record)
        } finally {
            syncInProgress.set(false)
            remoteFileCache.clear()
        }
    }

    suspend fun cleanupExpiredTrash(now: Long = System.currentTimeMillis()): SyncTrashCleanupResult =
        withContext(Dispatchers.IO) {
            if (!syncInProgress.compareAndSet(false, true)) {
                return@withContext SyncTrashCleanupResult(
                    failed = 1,
                    errors = listOf("已有同步、恢复或清理任务正在运行"),
                    deferred = true
                )
            }
            try {
                recoverInterruptedTrashOperationsLocked(now)
                val retention = SyncSafetyPreferences.get(context).trashRetention
                trashDao.updateActiveRetention(
                    retention.days.toLong() * 24L * 60L * 60L * 1_000L
                )
                pendingInProgressTrashRecord()?.let { pending ->
                    return@withContext SyncTrashCleanupResult(
                        failed = 1,
                        errors = listOf("${pending.displayName} 的回收站操作尚未完成"),
                        deferred = true
                    )
                }
                var purged = 0
                val errors = mutableListOf<String>()
                var afterExpiresAt = Long.MIN_VALUE
                var afterId = ""
                while (true) {
                    val batch = trashDao.getExpiredAvailableAfter(
                        now = now,
                        afterExpiresAt = afterExpiresAt,
                        afterId = afterId
                    )
                    if (batch.isEmpty()) break
                    batch.forEach { record ->
                        // Old rows cannot authenticate an automatic permanent deletion.
                        if (record.contentHash.isNullOrBlank()) return@forEach
                        val result = purgeTrashRecordUnlocked(record)
                        if (result.success) purged++ else errors += result.message
                    }
                    val last = batch.last()
                    afterExpiresAt = last.expiresAt ?: afterExpiresAt
                    afterId = last.id
                }
                SyncTrashCleanupResult(
                    purged = purged,
                    failed = errors.size,
                    errors = errors
                )
            } finally {
                syncInProgress.set(false)
                remoteFileCache.clear()
            }
        }

    suspend fun recoverInterruptedTrashOperations(
        now: Long = System.currentTimeMillis(),
        staleAfterMillis: Long = 10L * 60L * 1_000L
    ) = withContext(Dispatchers.IO) {
        if (!syncInProgress.compareAndSet(false, true)) return@withContext
        try {
            recoverInterruptedTrashOperationsLocked(now, staleAfterMillis)
        } finally {
            syncInProgress.set(false)
        }
    }

    private suspend fun recoverUnlinkedMediaTrash() {
        // Invoked under the sync lock. Never issue a fresh delete request during recovery.
        // A query failure leaves the durable batch pending for the next startup.
        val orphanIds = trashDao.unlinkedMediaOperationIds()
        if (orphanIds.isNotEmpty()) resolvePendingMediaTrash(orphanIds.toSet(), granted = false)
    }

    private suspend fun recoverInterruptedTrashOperationsLocked(
        now: Long = System.currentTimeMillis(),
        staleAfterMillis: Long = 10L * 60L * 1_000L
    ) {
        recoverUnlinkedMediaTrash()
        val records = activeTrashRecords.first()
        mediaRestores.recover(records, now, staleAfterMillis)
        records
            .filter { record ->
                record.updatedAt <= now - staleAfterMillis &&
                    record.statusValue() in setOf(
                        SyncTrashStatus.MOVING,
                        SyncTrashStatus.RESTORING,
                        SyncTrashStatus.PURGING
                    )
            }
            .forEach { record ->
                val interruptedStatus = record.statusValue()
                trashDao.upsert(
                    record.copy(
                        status = if (interruptedStatus == SyncTrashStatus.MOVING) {
                            SyncTrashStatus.FAILED.name
                        } else {
                            SyncTrashStatus.AVAILABLE.name
                        },
                        updatedAt = now,
                        lastError = "上次${trashInterruptedActionLabel(interruptedStatus)}被系统中断，请检查后重试"
                    )
                )
            }
    }

    private fun trashInterruptedActionLabel(status: SyncTrashStatus?): String = when (status) {
        SyncTrashStatus.MOVING -> "回收"
        SyncTrashStatus.RESTORING -> "恢复"
        SyncTrashStatus.PURGING -> "清理"
        else -> "操作"
    }

    private suspend fun pendingInProgressTrashRecord(): SyncTrashRecordEntity? =
        activeTrashRecords.first().firstOrNull { it.blocksSyncForTrash() }

    private suspend fun restoreRemoteTrashRecord(
        record: SyncTrashRecordEntity,
        conflictPolicy: TrashRestoreConflictPolicy
    ): SyncTrashActionResult {
        val trashPath = record.trashPath
            ?: return resetTrashRecordAvailable(record, "远程回收路径不存在")
        val accountRow = accountDao.getAccount(record.accountId)
            ?: return resetTrashRecordAvailable(record, "同步账号已删除，无法连接 NAS 恢复")
        val account = accountRow.toModel(passwordCipher.decrypt(accountRow.encryptedPassword))
        val restore = remoteClientFactory.create(account).restoreFromTrash(
            trashPath = trashPath,
            destinationPath = record.originalPath,
            conflictPolicy = conflictPolicy
        )
        val restored = restore.getOrNull()
            ?: return resetTrashRecordAvailable(
                record,
                restore.exceptionOrNull()?.message ?: "NAS 恢复失败"
            )
        if (restored.status == TrashRestoreStatus.SKIPPED) {
            return resetTrashRecordAvailable(record, "目标位置已有同名文件，本次恢复已跳过", success = true)
        }
        restored.replacement?.let { replaced ->
            registerReplacementTrash(record, replaced.trashPath, replaced.size, replaced.hash)
        }
        markTrashRecordRestored(record, restored.restoredPath ?: record.originalPath)
        return SyncTrashActionResult(true, "已恢复 ${record.displayName}")
    }

    private suspend fun restoreLocalTreeTrashRecord(
        record: SyncTrashRecordEntity,
        conflictPolicy: TrashRestoreConflictPolicy
    ): SyncTrashActionResult {
        val treeUri = record.treeUri
            ?: return resetTrashRecordAvailable(record, "本地目录授权信息不存在")
        if (!hasPersistedLocalTreePermission(treeUri)) {
            return resetTrashRecordAvailable(record, "本地目录授权已失效")
        }
        val trashPath = record.trashPath
            ?: return resetTrashRecordAvailable(record, "本地回收路径不存在")
        val restore = LocalTreeFileClient(context, treeUri).restoreFromTrash(
            trashPath = trashPath,
            destinationPath = record.originalPath,
            conflictPolicy = conflictPolicy
        )
        val restored = restore.getOrNull()
            ?: return resetTrashRecordAvailable(
                record,
                restore.exceptionOrNull()?.message ?: "本地目录恢复失败"
            )
        if (restored.status == TrashRestoreStatus.SKIPPED) {
            return resetTrashRecordAvailable(record, "目标位置已有同名文件，本次恢复已跳过", success = true)
        }
        restored.replacement?.let { replaced ->
            registerReplacementTrash(record, replaced.trashPath, replaced.size, replaced.hash)
        }
        markTrashRecordRestored(record, restored.restoredPath ?: record.originalPath)
        return SyncTrashActionResult(true, "已恢复 ${record.displayName}")
    }

    private suspend fun restoreMediaTrashRecord(record: SyncTrashRecordEntity): SyncTrashActionResult {
        val uri = record.trashPath?.let(Uri::parse)
            ?: return resetTrashRecordAvailable(record, "系统回收站 URI 不存在")
        return when (val request = mediaRepository.createBatchRestoreRequest(listOf(uri))) {
            MediaOperationResult.Success -> {
                markTrashRecordRestored(record, record.originalPath)
                SyncTrashActionResult(true, "已恢复 ${record.displayName}")
            }
            is MediaOperationResult.PermissionRequired -> SyncTrashActionResult(
                success = trashDao.compareAndSetStatus(
                    id = record.id,
                    expectedStatus = SyncTrashStatus.RESTORING.name,
                    newStatus = SyncTrashStatus.PENDING_RESTORE_AUTHORIZATION.name,
                    updatedAt = System.currentTimeMillis()
                ) == 1,
                message = "请在系统回收站中确认恢复",
                pendingIntent = request.pendingIntent,
                pendingRecordIds = setOf(record.id)
            ).takeIf { it.success }?.also { mediaRestores.requested(record.id) }
                ?: resetTrashRecordAvailable(record, "恢复授权状态已变化，请刷新后重试")
            is MediaOperationResult.Failed -> resetTrashRecordAvailable(record, request.message)
        }
    }

    private suspend fun purgeTrashRecordUnlocked(record: SyncTrashRecordEntity): SyncTrashActionResult {
        if (record.statusValue() != SyncTrashStatus.AVAILABLE) {
            return SyncTrashActionResult(false, "该项目当前不可永久清理")
        }
        if (record.sideValue() == SyncTrashSide.LOCAL_MEDIA) {
            return SyncTrashActionResult(false, "手机相册回收期限由 Android 系统管理")
        }
        if (
            trashDao.compareAndSetStatus(
                id = record.id,
                expectedStatus = SyncTrashStatus.AVAILABLE.name,
                newStatus = SyncTrashStatus.PURGING.name,
                updatedAt = System.currentTimeMillis()
            ) != 1
        ) {
            return SyncTrashActionResult(false, "回收项目状态已变化，请刷新后重试")
        }
        val trashPath = record.trashPath
            ?: return resetTrashRecordAvailable(record, "回收路径不存在")
        val purge = when (record.sideValue()) {
            SyncTrashSide.REMOTE -> {
                val accountRow = accountDao.getAccount(record.accountId)
                    ?: return resetTrashRecordAvailable(record, "同步账号已删除，无法连接 NAS 清理")
                val account = accountRow.toModel(passwordCipher.decrypt(accountRow.encryptedPassword))
                remoteClientFactory.create(account).purgeTrash(
                    trashPath,
                    SyncTrashFileExpectation(size = record.size, hash = record.contentHash)
                )
            }
            SyncTrashSide.LOCAL_TREE -> {
                val treeUri = record.treeUri
                    ?: return resetTrashRecordAvailable(record, "本地目录授权信息不存在")
                if (!hasPersistedLocalTreePermission(treeUri)) {
                    return resetTrashRecordAvailable(record, "本地目录授权已失效")
                }
                LocalTreeFileClient(context, treeUri).purgeTrash(
                    trashPath,
                    SyncTrashFileExpectation(size = record.size, hash = record.contentHash)
                )
            }
            SyncTrashSide.LOCAL_MEDIA,
            null -> return resetTrashRecordAvailable(record, "未知或不支持的回收位置")
        }
        val error = purge.exceptionOrNull()
        if (error != null) {
            return resetTrashRecordAvailable(record, error.message ?: "永久清理失败")
        }
        val now = System.currentTimeMillis()
        trashDao.upsert(
            record.copy(
                status = SyncTrashStatus.PURGED.name,
                purgedAt = now,
                updatedAt = now,
                lastError = null
            )
        )
        return SyncTrashActionResult(true, "已永久清理 ${record.displayName}")
    }

    private suspend fun markTrashRecordRestored(record: SyncTrashRecordEntity, restoredPath: String) {
        val now = System.currentTimeMillis()
        trashDao.upsert(
            record.copy(
                status = SyncTrashStatus.RESTORED.name,
                restoredPath = restoredPath,
                restoredAt = now,
                updatedAt = now,
                lastError = null
            )
        )
    }

    private suspend fun registerReplacementTrash(
        sourceRecord: SyncTrashRecordEntity,
        replacementTrashPath: String,
        size: Long,
        hash: String
    ) {
        val now = System.currentTimeMillis()
        val settings = SyncSafetyPreferences.get(context)
        val id = UUID.randomUUID().toString()
        trashDao.upsert(
            sourceRecord.copy(
                id = id,
                operationId = "restore-replacement:$id",
                authorizationBatchId = null,
                logId = null,
                originalPath = sourceRecord.originalPath,
                trashPath = replacementTrashPath,
                restoredPath = null,
                size = size,
                contentHash = hash,
                status = SyncTrashStatus.AVAILABLE.name,
                createdAt = now,
                trashedAt = now,
                expiresAt = retentionExpiry(now, settings),
                restoredAt = null,
                purgedAt = null,
                updatedAt = now,
                lastError = null
            )
        )
    }

    private suspend fun resetTrashRecordAvailable(
        record: SyncTrashRecordEntity,
        message: String,
        success: Boolean = false
    ): SyncTrashActionResult {
        trashDao.upsert(
            record.copy(
                status = SyncTrashStatus.AVAILABLE.name,
                updatedAt = System.currentTimeMillis(),
                lastError = message
            )
        )
        return SyncTrashActionResult(success, message)
    }

    private suspend fun uploadPhotoToRemote(
        rule: SyncRule,
        client: RemoteFileClient,
        photo: PhotoItem,
        remotePath: String,
        errors: MutableList<String>,
        plan: SyncExecutionPlan,
        operationResults: MutableList<SyncOperationResult>,
        expected: RemoteFileEntry? = null
    ): Boolean {
        if (isCancellationRequested(errors)) return false
        updateRuleProgress(SyncProgressPhase.UPLOADING, rule, _syncProgress.value?.completedOps ?: 0, photo.displayName)
        val operation = findPlanOperation(plan, rule, SyncOperationType.UPLOAD_LOCAL_TO_REMOTE, photo.displayName, remotePath)
        suspend fun send(): Result<Unit> {
            val input = context.contentResolver.openInputStream(photo.uri)
                ?: return Result.failure(java.io.IOException("无法读取：${photo.displayName}"))
            return transfers.track(input, operation).use {
                uploadChecked(rule, client, remotePath, it, photo.size, expected)
            }
        }

        var upload = send()
        // One reconnect for a new, reviewed album copy only. A lost reply can mean the
        // server already committed it. Never replay an overwrite or assume a copy is ours.
        if (expected == null && operation?.riskType == SyncRiskType.COPY &&
            (rule.mode == SyncMode.PHONE_TO_REMOTE_MOVE || rule.mode == SyncMode.PHONE_TO_REMOTE_BACKUP) &&
            plan.reviewedAlbums[rule.id]?.idsByName?.get(photo.displayName) == photo.id &&
            upload.exceptionOrNull()?.isInterruptedUpload() == true && !cancelRequested.get()) {
            delay(400)
            if (isCancellationRequested(errors)) return false
            val target = client.fileEntry(remotePath)
            if (target.isSuccess && target.getOrNull() == null && mediaRepository.unchangedForUpload(photo)) {
                if (isCancellationRequested(errors)) return false
                upload = send()
            }
        }
        val verification = if (upload.isSuccess)
            SyncTransferVerifier.checkedFile(client, remotePath, rule.storedSize(photo.size)) else null
        val saved = verification?.getOrNull()
        return if (saved != null) {
            recordOperationResult(plan, operationResults, rule, SyncOperationType.UPLOAD_LOCAL_TO_REMOTE,
                photo.displayName, remotePath, SyncOperationStatus.SUCCESS, verifiedDestinationTime = saved.modifiedAt)
            true
        } else {
            val message = upload.exceptionOrNull()?.message ?: verification?.exceptionOrNull()?.message
                ?: "上传校验失败：${photo.displayName}"
            errors += message
            recordOperationResult(plan, operationResults, rule, SyncOperationType.UPLOAD_LOCAL_TO_REMOTE, photo.displayName, remotePath, SyncOperationStatus.FAILED, message)
            false
        }
    }

    private suspend fun downloadRemoteToAlbum(
        rule: SyncRule,
        client: RemoteFileClient,
        remote: RemoteFileEntry,
        displayName: String,
        errors: MutableList<String>,
        plan: SyncExecutionPlan,
        operationResults: MutableList<SyncOperationResult>
    ): PhotoItem? {
        if (isCancellationRequested(errors)) return null
        updateRuleProgress(SyncProgressPhase.DOWNLOADING, rule, _syncProgress.value?.completedOps ?: 0, displayName)
        val operation = findPlanOperation(plan, rule, SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL, remote.path, displayName)
        val input = client.download(remote.path) { transfers.trackDownload(it, operation) }.getOrNull()
        if (input == null) {
            val message = "下载失败：${remote.path}"
            errors += message
            recordOperationResult(plan, operationResults, rule, SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL, remote.path, displayName, SyncOperationStatus.FAILED, message)
            return null
        }
        val root = rule.localRelativePath ?: "Pictures/${rule.targetName}/"
        val folder = displayName.substringBeforeLast('/', "")
        val path = listOf(root.trimEnd('/'), folder).filter { it.isNotEmpty() }.joinToString("/", postfix = "/")
        val inserted = transfers.guardImport(input).use {
            mediaRepository.insertImage(path, displayName.substringAfterLast('/'), it, remote.size)
        }
        val insertedPhoto = inserted.getOrNull()
        return if (SyncLocalTransferVerifier.albumPhotoMatches(insertedPhoto, displayName, remote.size)) {
            recordOperationResult(plan, operationResults, rule, SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL,
                remote.path, displayName, SyncOperationStatus.SUCCESS, verifiedDestinationTime = insertedPhoto?.dateModified)
            insertedPhoto
        } else {
            val message = inserted.exceptionOrNull()?.message ?: "写入手机相册校验失败：$displayName"
            errors += message
            recordOperationResult(plan, operationResults, rule, SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL, remote.path, displayName, SyncOperationStatus.FAILED, message)
            null
        }
    }

    private suspend fun logSyncResult(
        rules: List<SyncRule>,
        status: SyncRunStatus,
        summary: SyncPlanSummary,
        message: String?,
        errors: List<String>,
        operationResults: List<SyncOperationResult> = emptyList(),
        logId: String
    ) {
        val log = SyncLogEntity(
            id = logId,
            accountId = if (rules.map { it.accountId }.distinct().size == 1) rules.firstOrNull()?.accountId else null,
            targetId = if (rules.map { it.targetId }.distinct().size == 1) rules.firstOrNull()?.targetId else null,
            status = status.name,
            uploads = summary.uploads,
            downloads = summary.downloads,
            localTrash = summary.localTrash,
            remoteTrash = summary.remoteTrash,
            deletes = summary.deletes,
            conflicts = summary.conflicts,
            skipped = summary.skipped,
            pendingAuthorization = summary.pendingAuthorization,
            message = summary.toDetailedLogMessage(
                primaryMessage = message,
                errors = errors,
                operationResults = operationResults
            ),
            createdAt = System.currentTimeMillis()
        )
        val trashOperationIds = operationResults
            .asSequence()
            .filter {
                it.operation.type == SyncOperationType.TRASH_LOCAL ||
                    it.operation.type == SyncOperationType.TRASH_REMOTE
            }
            .map { it.operation.id }
            .distinct()
            .toList()
        logDao.insertRun(log, operationResults.toLogDetailEntities(logId), trashOperationIds)
    }

    private suspend fun tryLogSyncResult(
        rules: List<SyncRule>,
        status: SyncRunStatus,
        summary: SyncPlanSummary,
        message: String?,
        errors: List<String>,
        operationResults: List<SyncOperationResult> = emptyList(),
        logId: String = UUID.randomUUID().toString()
    ): String? = try {
        logSyncResult(rules, status, summary, message, errors, operationResults, logId)
        null
    } catch (error: Throwable) {
        if (error is CancellationException) throw error
        unexpectedErrorMessage("写入同步日志失败", error)
    }

    /** A requested sync can fail during preflight, before it has any file operations. */
    internal suspend fun notStarted(
        rules: List<SyncRule>, reason: String, updateBanner: Boolean = true, otherErrors: List<String> = emptyList()
    ): SyncRunResult = withContext(Dispatchers.IO) {
        val summary = SyncPlanSummary()
        val message = "同步未开始 · $reason"
        val logId = UUID.randomUUID().toString()
        val errors = (listOf(message) + otherErrors).distinct()
        val logError = tryLogSyncResult(rules, SyncRunStatus.FAILED, summary, message, errors, logId = logId)
        if (updateBanner) updateProgress(SyncProgressPhase.FAILED, rules, 0, 0, 0L, 0L, message, canCancel = false)
        SyncRunResult(
            accountId = rules.map { it.accountId }.distinct().singleOrNull(),
            targetId = rules.map { it.targetId }.distinct().singleOrNull(),
            status = SyncRunStatus.FAILED,
            message = message,
            logId = logId.takeIf { logError == null },
            errors = errors + listOfNotNull(logError),
            recheckRuleIds = rules.mapTo(linkedSetOf()) { it.id }
        )
    }

    private suspend fun syncRules(
        inputRules: List<SyncRule>,
        conflictPolicies: Map<String, SyncConflictPolicy> = emptyMap(),
        deletionApproval: SyncDeletionApproval? = null,
        expectedPlanFingerprint: String? = null,
        runAt: Long = System.currentTimeMillis(),
        reviewedAlbums: Map<String, ReviewedAlbum> = emptyMap()
    ): SyncRunResult {
        val outcome = runRules(inputRules, conflictPolicies, deletionApproval, expectedPlanFingerprint, runAt, reviewedAlbums)
        check(outcome is ManualState.Finished)
        return outcome.result
    }

    /** Decide and transfer under one lock. Only a decision that actually needs user input
     * leaves the lock, in which case confirmation still requires a matching plan fingerprint. */
    private suspend fun runRules(
        inputRules: List<SyncRule>,
        conflictPolicies: Map<String, SyncConflictPolicy>,
        deletionApproval: SyncDeletionApproval? = null,
        expectedPlanFingerprint: String? = null,
        runAt: Long,
        reviewedAlbums: Map<String, ReviewedAlbum> = emptyMap(),
        manual: ManualRequest? = null
    ): ManualState.Outcome {
        suspend fun stop(reason: String, updateBanner: Boolean = true, more: List<String> = emptyList()): ManualState.Finished {
            val failure = notStarted(inputRules, reason, updateBanner, more)
            // A failed scoped retry must never expose an unscoped "retry" action.
            return ManualState.Finished(if (manual?.failedUploadLogId == null && reviewedAlbums.values.none { it.selectedOnly }) failure
                else failure.copy(recheckRuleIds = emptySet()))
        }
        if (!syncInProgress.compareAndSet(false, true)) {
            return stop("已有同步任务正在运行", updateBanner = false)
        }
        return try {
            withContext(Dispatchers.IO) {
                cancelRequested.set(false)
                fun cancelled() = ManualState.Finished(SyncRunResult(inputRules.singleOrNull()?.accountId,
                    inputRules.singleOrNull()?.targetId, SyncRunStatus.FAILED, message = "同步已取消"))
                if (manual != null && manualSync.cancelled) return@withContext cancelled()
                remoteFileCache.clear()
                // Recheck under the same lock used by rule editing. Paused rules can still be
                // run manually, but a queued request cannot outlive an edit, deletion or archive.
                val current = ruleDao.allRules().associateBy { it.id }
                if (inputRules.any { rule ->
                    val saved = current[rule.id]?.toModel()
                    rule.options.archived || rule.options.invalid ||
                        (saved != rule && (manual == null || saved?.forManualSync() != rule))
                }) {
                    return@withContext stop("规则已更新，请检查规则后再同步")
                }
                recoverInterruptedTrashOperationsLocked()
                val pendingTrashAction = pendingInProgressTrashRecord()
                if (pendingTrashAction != null) {
                    return@withContext stop("上次回收未完成，请先到同步记录中处理系统授权")
                }
                val rules = resolveRulesForExecution(inputRules)
                updateProgress(
                    phase = SyncProgressPhase.PLANNING,
                    rules = rules,
                    completedOps = 0,
                    totalOps = 0,
                    completedBytes = 0L,
                    totalBytes = 0L,
                    currentFileName = "正在生成同步计划"
                )
                val snapshotGuards = mutableMapOf<String, TwoWaySnapshotGuard>()
                val plan = try {
                    val retryPhotos = manual?.failedUploadLogId?.let { id ->
                        val rule = rules.single()
                        val log = logDao.getLog(id)
                        check(manual.moveRuleId == rule.id && log != null && log.failedRun &&
                            log.targetId == rule.targetId && log.accountId == rule.accountId) { "失败记录与当前规则不匹配" }
                        FailedPhotoUploads(rule, logDao.failedUploads(id), log.createdAt)
                    }
                    val prepared = manual?.preparedUploads
                    if (prepared != null && expectedPlanFingerprint != null && prepared.canReuseUploads(rules)) {
                        check(inputRules == rules) { "目标路径已变化，请重新扫描" }
                        prepared
                    } else buildExecutionPlan(rules, conflictPolicies, runAt, reviewedAlbums, retryPhotos, snapshotGuards)
                } catch (error: Throwable) {
                    if (error is CancellationException) throw error
                    if (cancelRequested.get()) return@withContext cancelled()
                    return@withContext stop(unexpectedErrorMessage("检查文件失败", error))
                }
                if (cancelRequested.get()) return@withContext cancelled()
                if (expectedPlanFingerprint != null) {
                    // Report the actual scan/permission failure before falling back to a change of scope.
                    plan.errors.firstOrNull()?.let { return@withContext stop(it.format()) }
                    if (expectedPlanFingerprint != SyncPlanFingerprint.from(plan)) {
                        return@withContext stop("文件或目标已变化，请检查规则后再同步")
                    }
                }
                val planErrors = plan.errors.map { it.format() }
                if (manual != null && planErrors.isNotEmpty()) return@withContext stop(planErrors.first(), more = planErrors.drop(1))
                val safety = SyncSafetyPreferences.get(context)
                val explicitMove = manual?.moveRuleId != null && rules.singleOrNull()?.let {
                    it.id == manual.moveRuleId && plan.matchesPhotoMove(it)
                } == true
                if (manual?.failedUploadLogId != null && !explicitMove) return@withContext stop("无法确认上次失败的照片，原图已保留")
                if (manual != null && manual.confirmed == null && !explicitMove && plan.needsDecision()) {
                    val preview = SyncPreviewBuilder.fromPlan(rules, plan, safety, conflictPolicies)
                    val uploads = plan.takeIf { rules == inputRules && it.canReuseUploads(rules) }
                    return@withContext ManualState.Review(manual.copy(preparedUploads = uploads), preview)
                }
                ManualState.Finished(executePlan(rules, conflictPolicies, deletionApproval, plan, safety, explicitMove, snapshotGuards))
            }
        } finally {
            transfers.close()
            syncInProgress.set(false)
        }
    }

    private suspend fun executePlan(
        rules: List<SyncRule>,
        conflictPolicies: Map<String, SyncConflictPolicy>,
        deletionApproval: SyncDeletionApproval?,
        plan: SyncExecutionPlan,
        safety: SyncSafetySettings,
        explicitMove: Boolean,
        snapshotGuards: Map<String, TwoWaySnapshotGuard>
    ): SyncRunResult {
        val planErrors = plan.errors.map { it.format() }
        if (planErrors.isNotEmpty()) {
            val skippedResults = SyncRunCompletion.skippedAfterPlanErrors(plan)
            val auditBeforeLog = SyncRunAuditor.audit(
                operationResults = skippedResults,
                directErrors = planErrors,
                fallbackSummary = SyncPlanSummary(),
                cancelled = false
            )
            val logError = tryLogSyncResult(
                rules,
                auditBeforeLog.status,
                auditBeforeLog.summary,
                auditBeforeLog.message,
                auditBeforeLog.errors,
                skippedResults
            )
            val audit = SyncRunFinalizer.finalize(
                operationResults = skippedResults,
                directErrors = planErrors,
                fallbackSummary = SyncPlanSummary(),
                cancelled = false,
                logError = logError
            )
            updateProgress(
                phase = SyncProgressPhase.FAILED,
                rules = rules,
                completedOps = SyncProgressCalculator.completedOps(skippedResults),
                totalOps = plan.operations.size,
                completedBytes = 0L,
                totalBytes = plan.operations.sumOf { it.size },
                currentFileName = audit.message,
                canCancel = false
            )
            return SyncRunResult(
                accountId = if (rules.map { it.accountId }.distinct().size == 1) rules.first().accountId else null,
                targetId = if (rules.map { it.targetId }.distinct().size == 1) rules.first().targetId else null,
                status = audit.status,
                summary = audit.summary,
                message = audit.message,
                errors = audit.errors,
                operationResults = skippedResults
            )
        }
        val deletionGuard = SyncDeletionGuard.evaluate(plan, safety)
        if (!explicitMove && !deletionGuard.isApprovedBy(deletionApproval)) {
            val message = deletionGuard.warningText()
                ?: "批量删除保护已暂停本次同步，请打开应用检查并确认"
            val errors = listOf(message)
            val blockedResults = SyncDeletionGuard.blockedOperationResults(plan, message)
            val logError = tryLogSyncResult(
                rules = rules,
                status = SyncRunStatus.AWAITING_DELETION_APPROVAL,
                summary = SyncPlanSummary(),
                message = message,
                errors = errors,
                operationResults = blockedResults
            )
            val resultErrors = if (logError == null) errors else errors + logError
            updateProgress(
                phase = SyncProgressPhase.FAILED,
                rules = rules,
                completedOps = 0,
                totalOps = plan.operations.size,
                completedBytes = 0L,
                totalBytes = plan.operations.sumOf { it.size },
                currentFileName = message,
                canCancel = false
            )
            return SyncRunResult(
                accountId = rules.map { it.accountId }.distinct().singleOrNull(),
                targetId = rules.map { it.targetId }.distinct().singleOrNull(),
                status = SyncRunStatus.AWAITING_DELETION_APPROVAL,
                summary = SyncPlanSummary(),
                message = message,
                errors = resultErrors,
                operationResults = blockedResults,
                deletionGuard = deletionGuard
            )
        }
        updateProgress(
            phase = SyncProgressPhase.PLANNING,
            rules = rules,
            completedOps = 0,
            totalOps = plan.operations.size,
            completedBytes = 0L,
            totalBytes = plan.operations.sumOf { it.size },
            currentFileName = "准备同步计划"
        )
        transfers.start(plan)
        var uploads = 0
        var downloads = 0
        var localTrash = 0
        var remoteTrash = 0
        var conflicts = 0
        val pendingTrashRequests = mutableListOf<SyncPendingTrashRequest>()
        val errors = mutableListOf<String>()
        val operationResults = mutableListOf<SyncOperationResult>()
        val phoneMoveExpectedByTarget = rules
            .filter { it.mode == SyncMode.PHONE_TO_REMOTE_MOVE }
            .groupingBy { it.targetId }
            .eachCount()
        val phoneMoveResults = mutableListOf<PhoneMoveUploadResult>()
        val pendingPhoneMoveCommitRules = mutableListOf<SyncRule>()
        try {
            rules.forEach { rule ->
                if (isCancellationRequested(errors)) return@forEach
                val errorsBeforeRule = errors.size
                val accountRow = accountDao.getAccount(rule.accountId)
                if (accountRow == null) {
                    errors += formatRuleError(rule, "账号不存在：${rule.accountId}")
                    return@forEach
                }
                val account = accountRow.toModel(passwordCipher.decrypt(accountRow.encryptedPassword))
                rememberAccountName(account)
                val client = remoteClientFactory.create(account)
                val noUpload = (rule.mode == SyncMode.PHONE_TO_REMOTE_MOVE || rule.mode == SyncMode.PHONE_TO_REMOTE_BACKUP) &&
                    plan.operations.none { it.ruleId == rule.id && it.type == SyncOperationType.UPLOAD_LOCAL_TO_REMOTE }
                val ensure = if (noUpload) Result.success(Unit) else client.ensureDirectory(rule.remotePath)
                if (ensure.isFailure) {
                    errors += formatRuleError(rule, ensure.exceptionOrNull()?.message ?: "远程目录不可用：${rule.remotePath}")
                    return@forEach
                }
                when (rule.mode) {
                    SyncMode.PHONE_TO_REMOTE_BACKUP,
                    SyncMode.REMOTE_TO_PHONE_BACKUP -> {
                        val result = syncOneWayCopies(rule, client, errors, plan, operationResults)
                        uploads += result.uploads
                        downloads += result.downloads
                    }
                    SyncMode.PHONE_TO_REMOTE_MOVE -> {
                        val result = syncPhoneToRemoteMove(rule, client, errors, plan, operationResults)
                        uploads += result.summary.uploads
                        phoneMoveResults += result
                    }
                    SyncMode.REMOTE_TO_PHONE_MOVE -> {
                        val result = syncRemoteToPhoneMove(rule, client, errors, plan, operationResults)
                        downloads += result.downloads
                        remoteTrash += result.remoteTrash
                    }
                    SyncMode.TWO_WAY -> {
                        val result = syncTwoWay(rule, client, errors, plan, operationResults, conflictPolicies, snapshotGuards.getValue(rule.id))
                        uploads += result.summary.uploads
                        downloads += result.summary.downloads
                        localTrash += result.summary.localTrash
                        remoteTrash += result.summary.remoteTrash
                        conflicts += result.summary.conflicts
                        pendingTrashRequests += result.pendingTrashRequests
                    }
                }
                val now = System.currentTimeMillis()
                if (rule.mode.isBackupMode() && (errors.size != errorsBeforeRule || cancelRequested.get())) {
                    // Successful, verified copies remain useful after cancelling the rest of a batch.
                    // Do not advance the rule sync time or mark the complete snapshot as successful.
                    commitBackupSnapshot(rule, plan, operationResults, errors, partial = true)
                }
                if (errors.size == errorsBeforeRule) {
                    when (rule.mode) {
                        SyncMode.PHONE_TO_REMOTE_BACKUP,
                        SyncMode.REMOTE_TO_PHONE_BACKUP -> {
                            if (
                                SyncRuleCommitPolicy.canCommitSingleDirectionRule(rule, plan, operationResults, cancelled = cancelRequested.get()) &&
                                commitBackupSnapshot(rule, plan, operationResults, errors)
                            ) {
                                ruleDao.markSynced(rule.id, now)
                            }
                        }
                        SyncMode.PHONE_TO_REMOTE_MOVE -> pendingPhoneMoveCommitRules += rule
                        SyncMode.REMOTE_TO_PHONE_MOVE -> {
                            if (
                                SyncRuleCommitPolicy.canCommitSingleDirectionRule(rule, plan, operationResults, cancelled = cancelRequested.get()) &&
                                commitCurrentSnapshot(rule, plan, operationResults, errors)
                            ) {
                                ruleDao.markSynced(rule.id, now)
                            }
                        }
                        SyncMode.TWO_WAY -> {
                            if (SyncRuleCommitPolicy.canCommitTwoWayRule(rule, plan, operationResults, cancelled = cancelRequested.get())) {
                                ruleDao.markSynced(rule.id, now)
                            }
                        }
                    }
                }
                if (rule.mode.inbound && rule.targetType == SyncTargetType.ALBUM &&
                    errors.size == errorsBeforeRule && !isCancellationRequested(errors)) {
                    queueReplacedPhotos(rule, plan, operationResults, pendingTrashRequests, errors)
                }
            }
            if (!isCancellationRequested(errors)) {
                val trashResult = applyPhoneMoveLocalTrash(phoneMoveResults, phoneMoveExpectedByTarget, errors, plan, operationResults)
                localTrash += trashResult.summary.localTrash
                pendingTrashRequests += trashResult.pendingTrashRequests
            }
            val now = System.currentTimeMillis()
            pendingPhoneMoveCommitRules.forEach { rule ->
                if (isCancellationRequested(errors)) return@forEach
                if (
                    SyncRuleCommitPolicy.canCommitSingleDirectionRule(rule, plan, operationResults, cancelled = cancelRequested.get()) &&
                    commitCurrentSnapshot(rule, plan, operationResults, errors)
                ) {
                    ruleDao.markSynced(rule.id, now)
                }
            }
            SyncRunCompletion.skippedAfterRegularExit(
                plan = plan,
                operationResults = operationResults,
                directErrors = errors,
                cancelled = cancelRequested.get()
            ).forEach { result ->
                appendOperationResult(plan, operationResults, result)
            }
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            val message = unexpectedErrorMessage("同步执行失败", error)
            if (message !in errors) errors += message
            SyncRunCompletion.skippedAfterExecutionFailure(plan, operationResults).forEach { result ->
                appendOperationResult(plan, operationResults, result)
            }
        }
        val fallbackSummary = SyncPlanSummary(
            uploads = uploads,
            downloads = downloads,
            localTrash = localTrash,
            remoteTrash = remoteTrash,
            conflicts = conflicts + plan.oneWayConflicts.size,
            skipped = plan.skippedFiles.size
        )
        val auditBeforeLog = SyncRunAuditor.audit(
            operationResults = operationResults,
            directErrors = errors,
            fallbackSummary = fallbackSummary,
            cancelled = cancelRequested.get()
        ).withFileCounts(plan, operationResults)
        val logId = UUID.randomUUID().toString()
        val logError = tryLogSyncResult(
            rules,
            auditBeforeLog.status,
            auditBeforeLog.summary,
            auditBeforeLog.message,
            auditBeforeLog.errors,
            operationResults,
            logId
        )
        if (logError != null && pendingTrashRequests.isNotEmpty()) {
            pendingTrashRequests.clear()
            try {
                recoverUnlinkedMediaTrash()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // The next startup retries reconciliation from the persisted batch.
            }
        }
        val audit = SyncRunFinalizer.finalize(
            operationResults = operationResults,
            directErrors = errors,
            fallbackSummary = fallbackSummary,
            cancelled = cancelRequested.get(),
            logError = logError
        ).withFileCounts(plan, operationResults)
        updateProgress(
            phase = if (audit.status == SyncRunStatus.COMPLETED) SyncProgressPhase.COMPLETED else if (cancelRequested.get()) SyncProgressPhase.CANCELLED else SyncProgressPhase.FAILED,
            rules = rules,
            completedOps = SyncProgressCalculator.completedOps(operationResults),
            totalOps = plan.operations.size,
            completedBytes = SyncProgressCalculator.completedBytes(operationResults),
            totalBytes = plan.operations.sumOf { it.size },
            currentFileName = audit.message,
            canCancel = false
        )
        val retryPlan = if (audit.status == SyncRunStatus.FAILED) {
            SyncRetryPlanner.fromPreviousRun(plan, operationResults)
                .takeIf { it.hasFeedback() }
        } else {
            null
        }
        return SyncRunResult(
            accountId = if (rules.map { it.accountId }.distinct().size == 1) rules.first().accountId else null,
            targetId = if (rules.map { it.targetId }.distinct().size == 1) rules.first().targetId else null,
            status = audit.status,
            summary = audit.summary,
            message = audit.message,
            errors = audit.errors,
            pendingTrashIntent = pendingTrashRequests.firstOrNull()?.pendingIntent,
            pendingTrashCount = pendingTrashRequests.sumOf { it.count },
            pendingTrashRequests = pendingTrashRequests.toList(),
            operationResults = operationResults.toList(),
            screenshotsToReview = plan.screenshotsToReview,
            deferredPhotos = plan.deferredPhotos,
            logId = logId.takeIf { logError == null },
            retryPlan = retryPlan
        )
    }


    private suspend fun queueReplacedPhotos(
        rule: SyncRule, plan: SyncExecutionPlan, results: MutableList<SyncOperationResult>,
        requests: MutableList<SyncPendingTrashRequest>, errors: MutableList<String>
    ) {
        val retiring = plan.operations.filter { it.ruleId == rule.id && it.type == SyncOperationType.TRASH_LOCAL }
        if (retiring.isEmpty()) return
        val byId = plan.operations.associateBy { it.id }
        val success = results.filter { it.status == SyncOperationStatus.SUCCESS }.associateBy { it.operation.id }
        val current = localPreviewMap(rule).getOrThrow()
        val batch = linkedMapOf<PhotoItem, SyncOperation>()
        for (op in retiring) {
            check(SyncBackupPolicy.destinationReplacement(op, byId)) { "无法验证目标替换计划" }
            val copied = success[op.prerequisiteOperationIds.single()]?.operation
            val original = current[op.sourcePath]?.photo
            val saved = current[copied?.destinationPath]?.photo
            check(original != null && saved != null && copied != null && saved.size == copied.size &&
                saved.id != original.id && original.dateModified == op.sourceModifiedAt && original.size == op.size) {
                "目标文件在同步期间发生变化，已保留原照片"
            }
            batch[original] = op
        }
        if (isCancellationRequested(errors)) return
        val tracked = prepareMediaTrashBatch(rule, batch.keys.toList(), batch).getOrThrow()
        val pending = mediaRepository.createBatchTrashRequest(batch.keys.toList())
        if (pending is MediaOperationResult.PermissionRequired) {
            requests += tracked.toPendingRequest(pending.pendingIntent)
            val message = "等待系统回收站确认：${batch.size} 个文件"
            errors += message
            for (op in batch.values) appendOperationResult(plan, results,
                SyncOperationResult(op, SyncOperationStatus.PENDING_AUTHORIZATION, message))
        } else {
            val message = "无法请求系统确认，已保留原照片"
            errors += message
            tracked.records.forEach { markTrashRecordFailed(it, message) }
            for (op in batch.values) appendOperationResult(plan, results, SyncOperationResult(op, SyncOperationStatus.FAILED, message))
        }
    }


    private suspend fun syncOneWayCopies(
        rule: SyncRule,
        client: RemoteFileClient,
        errors: MutableList<String>,
        plan: SyncExecutionPlan,
        operationResults: MutableList<SyncOperationResult>,
        onUploadedPhoto: ((PhotoItem) -> Unit)? = null
    ): SyncPlanSummary {
        val copies = plan.operations.filter { it.ruleId == rule.id && (it.transfer || it.matchingRemoteHash != null) }
        if (copies.isEmpty()) return SyncPlanSummary()
        val inbound = rule.mode.inbound
        val tree = rule.localTreeUri?.takeIf { rule.targetType == SyncTargetType.LOCAL_DIRECTORY }
            ?.let { LocalTreeFileClient(context, it) }
        val documents = if (tree == null || inbound) emptyMap() else tree.scanFiles().getOrThrow().associateBy { it.relativePath }
        val photos = if (tree != null || inbound) emptyMap() else {
            val names = if (copies.size <= 128) copies.mapNotNullTo(hashSetOf()) { it.sourcePath } else null
            mediaRepository.scanAlbumForSync(requireNotNull(rule.albumId), onlyNames = names)
                .getOrThrow().associateBy { it.displayName }
        }
        val remote = if (inbound) remoteFilesForRule(rule, client).getOrThrow().associateBy { normalizeRemotePath(it.path) }
            else emptyMap()

        // Each transfer owns its result buffer. Only the caller updates the ordered audit record.
        suspend fun copy(op: SyncOperation): SyncOperationResult {
            val buffer = TransferBuffer()
            val failures = mutableListOf<String>()
            return try {
                val src = requireNotNull(op.sourcePath)
                val dest = requireNotNull(op.destinationPath)
                fun requireSame(size: Long?, modified: Long?) {
                    check(size == op.size && modified == op.sourceModifiedAt) { "文件已变化，请检查后重试：${op.displayName}" }
                }
                when {
                    inbound -> {
                        val item = remote[normalizeRemotePath(src)]
                        requireSame(item?.size, item?.modifiedAt)
                        if (tree == null) {
                            downloadRemoteToAlbum(rule, client, requireNotNull(item), dest, failures, plan, buffer)
                        } else {
                            downloadRemoteToLocalDirectory(rule, client, tree, requireNotNull(item), dest,
                                op.destinationSize != null, failures, plan, buffer)
                        }
                    }
                    tree != null -> {
                        val item = documents[src]
                        requireSame(item?.size, item?.modifiedAt)
                        uploadLocalDirectoryEntry(rule, client, tree, requireNotNull(item), dest, failures, plan, buffer, op.existingRemote())
                    }
                    else -> {
                        val item = photos[src]
                        requireSame(item?.size, item?.dateModified)
                        check(plan.reviewedAlbums.getValue(rule.id).idsByName[src] == item?.id) {
                            "照片已被替换，请检查后重试"
                        }
                        if (op.matchingRemoteHash != null) {
                            check(rule.movesPhotos && photoHash(requireNotNull(item)) == op.matchingRemoteHash) {
                                "待回收照片已变化，保留原图"
                            }
                            // The trash gate independently reads all remote copies again before authorizing removal.
                            return SyncOperationResult(op, SyncOperationStatus.SUCCESS, "远端已有相同照片，未重复上传")
                        }
                        uploadPhotoToRemote(rule, client, requireNotNull(item), dest, failures, plan, buffer, op.existingRemote())
                    }
                }
                buffer.singleOrNull()?.takeIf { it.operation.id == op.id }
                    ?: SyncOperationResult(op, if (cancelRequested.get()) SyncOperationStatus.CANCELLED else SyncOperationStatus.FAILED,
                        failures.firstOrNull() ?: "未能核对传输结果：${op.displayName}")
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { SyncOperationResult(op, SyncOperationStatus.FAILED, error.message ?: "传输失败：${op.displayName}") }
        }

        var succeeded = 0
        val workers = SyncPreferences.get(context).workers
        val groups = independentTransfers(copies, serializeDirectoryWrites = inbound && tree != null)
        for (group in groups) {
            if (isCancellationRequested(errors)) break
            val results = copyIndependentFiles(group, workers, cancelRequested::get) { operation ->
                // Report each file as soon as it finishes, even when an earlier file is still uploading.
                copy(operation).also(transfers::complete)
            }
            for (result in results) {
                if (result.status == SyncOperationStatus.SUCCESS) {
                    if (result.operation.matchingRemoteHash == null) succeeded++
                    // Merge only verified transfers, on the parent coroutine and in plan order.
                    onUploadedPhoto?.invoke(photos.getValue(requireNotNull(result.operation.sourcePath)))
                } else result.message?.let { errors += formatRuleError(rule, it) }
                appendOperationResult(plan, operationResults, result)
            }
        }
        return if (inbound) SyncPlanSummary(downloads = succeeded) else SyncPlanSummary(uploads = succeeded)
    }

    private suspend fun syncPhoneToRemoteMove(
        rule: SyncRule,
        client: RemoteFileClient,
        errors: MutableList<String>,
        plan: SyncExecutionPlan,
        operationResults: MutableList<SyncOperationResult>
    ): PhoneMoveUploadResult {
        if (rule.targetType == SyncTargetType.ALBUM) {
            val photos = mutableListOf<PhotoItem>()
            val summary = syncOneWayCopies(rule, client, errors, plan, operationResults) { photos += it }
            return PhoneMoveUploadResult(rule, client, summary, uploadedPhotos = photos)
        }
        var uploads = 0
        val uploadedLocalPaths = mutableSetOf<String>()
        val uploadedHashes = mutableMapOf<String, String>()
        val bySource = plan.operations.filter {
            it.ruleId == rule.id && it.type == SyncOperationType.UPLOAD_LOCAL_TO_REMOTE
        }.associateBy { it.sourcePath }
        val treeUri = rule.localTreeUri
        if (treeUri.isNullOrBlank()) {
            errors += formatRuleError(rule, "本地目录授权不存在")
            return PhoneMoveUploadResult(rule, client, SyncPlanSummary())
        }
        val localClient = LocalTreeFileClient(context, treeUri)
        val localFiles = localClient.scanFiles().getOrElse { error ->
            errors += formatRuleError(rule, error.message ?: "本地目录扫描失败")
            return PhoneMoveUploadResult(rule, client, SyncPlanSummary())
        }
        localFiles.forEach { entry ->
            if (isCancellationRequested(errors)) return@forEach
            updateRuleProgress(SyncProgressPhase.UPLOADING, rule, uploads, entry.relativePath)
            val planned = bySource[entry.relativePath] ?: return@forEach
            val remotePath = planned.destinationPath
            if (remotePath == null || planned.size != entry.size || planned.sourceModifiedAt != entry.modifiedAt) {
                errors += "文件已变化，请检查后重试"
                return@forEach
            }
            val input = localClient.openInput(entry)
            if (input == null) {
                val message = "无法读取：${entry.relativePath}"
                errors += message
                recordOperationResult(plan, operationResults, rule, SyncOperationType.UPLOAD_LOCAL_TO_REMOTE, entry.relativePath, remotePath, SyncOperationStatus.FAILED, message)
                return@forEach
            }
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            val upload = java.security.DigestInputStream(transfers.track(input, planned), digest).use {
                uploadChecked(rule, client, remotePath, it, entry.size, planned.existingRemote())
            }
            if (upload.isSuccess && verifyRemoteFile(client, remotePath, entry.size)) {
                uploadedHashes[entry.relativePath] = digest.digest().joinToString("") { "%02x".format(it) }
                uploads++
                uploadedLocalPaths += entry.relativePath
                recordOperationResult(plan, operationResults, rule, SyncOperationType.UPLOAD_LOCAL_TO_REMOTE, entry.relativePath, remotePath, SyncOperationStatus.SUCCESS)
            } else {
                val message = upload.exceptionOrNull()?.message ?: "上传校验失败：${entry.relativePath}"
                errors += message
                recordOperationResult(plan, operationResults, rule, SyncOperationType.UPLOAD_LOCAL_TO_REMOTE, entry.relativePath, remotePath, SyncOperationStatus.FAILED, message)
            }
        }
        return PhoneMoveUploadResult(
            rule = rule,
            client = client,
            summary = SyncPlanSummary(uploads = uploads),
            uploadedLocalPaths = uploadedLocalPaths,
            uploadedHashes = uploadedHashes
        )
    }

    private suspend fun applyPhoneMoveLocalTrash(
        results: List<PhoneMoveUploadResult>,
        expectedByTarget: Map<String, Int>,
        errors: MutableList<String>,
        plan: SyncExecutionPlan,
        operationResults: MutableList<SyncOperationResult>
    ): SyncStepResult {
        var localTrash = 0
        val pendingTrashRequests = mutableListOf<SyncPendingTrashRequest>()
        results.groupBy { it.rule.targetId }.forEach { (targetId, targetResults) ->
            val expected = expectedByTarget[targetId] ?: targetResults.size
            if (targetResults.size < expected) return@forEach
            // Resolve each actual destination from the plan, including renamed files.
            fun copies(path: String) = targetResults.map { target ->
                val destination = plan.operations.singleOrNull {
                    it.ruleId == target.rule.id && it.type == SyncOperationType.UPLOAD_LOCAL_TO_REMOTE && it.sourcePath == path
                }?.destinationPath ?: return@map MoveRemoteFile(target.client, "")
                MoveRemoteFile(target.client, destination)
            }
            when (targetResults.first().rule.targetType) {
                SyncTargetType.ALBUM -> {
                    val idsToTrash = SyncMoveTrashPlanner.commonPhotoIds(
                        uploadedIdsByRule = targetResults.map { result -> result.uploadedPhotos.map { it.id }.toSet() },
                        expectedRuleCount = expected
                    )
                    val photosById = targetResults.flatMap { it.uploadedPhotos }.associateBy { it.id }
                    val photosToTrash = idsToTrash.mapNotNull { photosById[it] }
                    if (isCancellationRequested(errors)) return@forEach
                    updateRuleProgress(SyncProgressPhase.TRASHING_LOCAL, targetResults.first().rule, 0, "本地媒体回收 ${photosToTrash.size} 个文件")
                    val trashOperationsByPhoto = mutableMapOf<PhotoItem, SyncOperation>()
                    val batchDecision = SyncSourceTrashBatchGate.evaluate(
                        items = photosToTrash,
                        operationForItem = { photo ->
                            findTargetPlanOperation(plan, targetId, SyncOperationType.TRASH_LOCAL, photo.displayName, null)
                                ?.also { operation -> trashOperationsByPhoto[photo] = operation }
                        },
                        existingResults = operationResults,
                        missingPlanMessage = { photo -> "本地回收计划不存在：${photo.displayName}" },
                        cancelled = isCancellationRequested(errors),
                        expectedOperationsById = plan.operations.associateBy { it.id }
                    )
                    errors += batchDecision.missingPlanMessages
                    batchDecision.skippedResults.forEach { result ->
                        appendOperationResult(plan, operationResults, result)
                    }
                    if (!batchDecision.hasRunnableItems) return@forEach
                    if (isCancellationRequested(errors)) return@forEach
                    var verified = emptyMap<PhotoItem, String>()
                    requestVerifiedMoveTrash(
                        candidates = batchDecision.runnableItems,
                        cancelled = { cancelRequested.get() },
                        checkFor = { photo ->
                            MoveContentCheck(copies(photo.displayName), photo.size) {
                                context.contentResolver.openInputStream(photo.uri)
                            }
                        },
                        onRejected = { photo ->
                            val message = "无法核验全部远端副本内容，已保留原图：${photo.displayName}"
                            errors += message
                            appendOperationResult(plan, operationResults, SyncOperationResult(
                                trashOperationsByPhoto.getValue(photo), SyncOperationStatus.FAILED, message))
                        },
                        request = { verified = it }
                    )
                    if (verified.isEmpty() || isCancellationRequested(errors)) return@forEach
                    val runnablePhotos = verified.keys.toList()
                    val tracked = prepareMediaTrashBatch(
                        rule = targetResults.first().rule,
                        photos = runnablePhotos,
                        operationsByPhoto = trashOperationsByPhoto,
                        verifiedHashes = verified
                    ).getOrElse { error ->
                        val message = "无法登记系统回收操作：${error.message ?: targetResults.first().rule.targetName}"
                        errors += message
                        runnablePhotos.forEach { photo ->
                            trashOperationsByPhoto[photo]?.let { operation ->
                                appendOperationResult(
                                    plan,
                                    operationResults,
                                    SyncOperationResult(operation, SyncOperationStatus.FAILED, message)
                                )
                            }
                        }
                        return@forEach
                    }
                    when (val trash = mediaRepository.createBatchTrashRequest(runnablePhotos)) {
                        MediaOperationResult.Success -> {
                            markMediaTrashPermanentlyDeleted(tracked.records)
                            localTrash += runnablePhotos.size
                            runnablePhotos.forEach { photo ->
                                trashOperationsByPhoto[photo]?.let { operation ->
                                    appendOperationResult(plan, operationResults, SyncOperationResult(operation, SyncOperationStatus.SUCCESS))
                                }
                            }
                        }
                        is MediaOperationResult.PermissionRequired -> {
                            pendingTrashRequests += tracked.toPendingRequest(trash.pendingIntent)
                            val message = "等待系统回收站确认：${runnablePhotos.size} 个文件"
                            errors += message
                            runnablePhotos.forEach { photo ->
                                trashOperationsByPhoto[photo]?.let { operation ->
                                    appendOperationResult(plan, operationResults, SyncOperationResult(operation, SyncOperationStatus.PENDING_AUTHORIZATION, message))
                                }
                            }
                        }
                        is MediaOperationResult.Failed -> {
                            tracked.records.forEach { record -> markTrashRecordFailed(record, trash.message) }
                            errors += trash.message
                            runnablePhotos.forEach { photo ->
                                trashOperationsByPhoto[photo]?.let { operation ->
                                    appendOperationResult(plan, operationResults, SyncOperationResult(operation, SyncOperationStatus.FAILED, trash.message))
                                }
                            }
                        }
                    }
                }
                SyncTargetType.LOCAL_DIRECTORY -> {
                    val treeUri = targetResults.first().rule.localTreeUri
                    if (treeUri.isNullOrBlank()) {
                        errors += formatRuleError(targetResults.first().rule, "本地目录授权不存在")
                        return@forEach
                    }
                    val pathsToTrash = SyncMoveTrashPlanner.commonLocalPaths(
                        uploadedPathsByRule = targetResults.map { it.uploadedLocalPaths },
                        expectedRuleCount = expected
                    )
                    val localClient = LocalTreeFileClient(context, treeUri)
                    val currentFiles = localClient.scanFiles().getOrElse { error ->
                        errors += formatRuleError(
                            targetResults.first().rule,
                            error.message ?: "本地目录回收前扫描失败，已保留源文件"
                        )
                        return@forEach
                    }.associateBy { it.relativePath }
                    val trashOperationsByPath = mutableMapOf<String, SyncOperation>()
                    val batchDecision = SyncSourceTrashBatchGate.evaluate(
                        items = pathsToTrash.toList(),
                        operationForItem = { path: String ->
                            findTargetPlanOperation(plan, targetId, SyncOperationType.TRASH_LOCAL, path, null)
                                ?.also { operation -> trashOperationsByPath[path] = operation }
                        },
                        existingResults = operationResults,
                        missingPlanMessage = { path: String -> "本地回收计划不存在：$path" },
                        cancelled = isCancellationRequested(errors),
                        expectedOperationsById = plan.operations.associateBy { it.id }
                    )
                    errors += batchDecision.missingPlanMessages
                    batchDecision.skippedResults.forEach { result ->
                        appendOperationResult(plan, operationResults, result)
                    }
                    if (!batchDecision.hasRunnableItems) return@forEach
                    batchDecision.runnableItems.forEach { path ->
                        if (isCancellationRequested(errors)) return@forEach
                        updateRuleProgress(SyncProgressPhase.TRASHING_LOCAL, targetResults.first().rule, localTrash, path)
                        val entry = currentFiles[path]
                        val trashOperation = trashOperationsByPath[path] ?: return@forEach
                        if (entry == null) {
                            val result = SyncLocalTrashResult.forDirectoryEntry(trashOperation, path, entryExists = false, movedToTrash = false)
                            result.message?.let { errors += it }
                            appendOperationResult(plan, operationResults, result)
                        } else {
                            val uploaded = targetResults.map { it.uploadedHashes[path] }.distinct().singleOrNull()
                            val result = if (uploaded == null) {
                                SyncOperationResult(trashOperation, SyncOperationStatus.FAILED, "各目标上传内容不一致，保留原文件：$path")
                            } else moveLocalTreeToTrash(trashOperation, targetResults.first().rule, localClient, entry, uploaded, copies(path))
                            if (result.status == SyncOperationStatus.SUCCESS) localTrash++
                            result.message?.let { errors += it }
                            appendOperationResult(plan, operationResults, result)
                        }
                    }
                }
            }
        }
        return SyncStepResult(
            summary = SyncPlanSummary(localTrash = localTrash),
            pendingTrashIntent = pendingTrashRequests.firstOrNull()?.pendingIntent,
            pendingTrashCount = pendingTrashRequests.sumOf { it.count },
            pendingTrashRequests = pendingTrashRequests
        )
    }

    private suspend fun syncRemoteToPhoneMove(
        rule: SyncRule,
        client: RemoteFileClient,
        errors: MutableList<String>,
        plan: SyncExecutionPlan,
        operationResults: MutableList<SyncOperationResult>
    ): SyncPlanSummary {
        var downloads = 0
        var remoteTrash = 0
        val remoteFilesResult = remoteFilesForRule(rule, client)
        if (remoteFilesResult.isFailure) {
            errors += formatRuleError(rule, remoteFilesResult.exceptionOrNull()?.message ?: "远程目录扫描失败：${rule.remotePath}")
            return SyncPlanSummary()
        }
        val remoteFiles = remoteFilesResult.getOrThrow().associateBy { it.path }
        val tree = if (rule.targetType == SyncTargetType.LOCAL_DIRECTORY) {
            LocalTreeFileClient(context, requireNotNull(rule.localTreeUri))
        } else null
        val planned = plan.operations.associateBy { it.id }
        for (operation in plan.operations) {
            if (operation.ruleId != rule.id || operation.type != SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL) continue
            if (isCancellationRequested(errors)) break
            val remote = remoteFiles[operation.sourcePath]
            val destination = operation.destinationPath
            if (remote == null || remote.size != operation.size || remote.modifiedAt != operation.sourceModifiedAt ||
                destination.isNullOrBlank()) {
                val message = "文件已变化，请检查后重试"
                errors += message
                appendOperationResult(plan, operationResults, SyncOperationResult(operation, SyncOperationStatus.FAILED, message))
                continue
            }
            val source = MoveRemoteFile(client, remote.path)
            val verified = if (tree == null) {
                val photo = downloadRemoteToAlbum(rule, client, remote, destination, errors, plan, operationResults) ?: continue
                matchesMovedPhoto(source, remote.size, photo)
            } else {
                val path = downloadRemoteToLocalDirectory(rule, client, tree, remote, destination, false, errors, plan, operationResults) ?: continue
                matchesMovedTreeFile(source, remote.size, tree, path)
            }
            if (!verified) {
                val message = "无法确认下载副本内容，已保留远端源文件：${remote.path}"
                errors += message
                findPlanOperation(plan, rule, SyncOperationType.TRASH_REMOTE, remote.path, null)?.let {
                    appendOperationResult(plan, operationResults, SyncOperationResult(it, SyncOperationStatus.FAILED, message))
                }
                continue
            }
            downloads++
            val trash = findPlanOperation(plan, rule, SyncOperationType.TRASH_REMOTE, remote.path, null)
            val gate = SyncSourceTrashGate.evaluate(
                operation = trash, resultsById = operationResults.associateBy { it.operation.id },
                cancelled = isCancellationRequested(errors),
                missingPlanMessage = formatRuleError(rule, "远程回收计划不存在：${remote.path}"),
                expectedOperationsById = planned
            )
            gate.errorMessage?.let { errors += it }
            gate.operationResult?.let { appendOperationResult(plan, operationResults, it) }
            if (!gate.canTrash || trash == null) continue
            updateRuleProgress(SyncProgressPhase.TRASHING_REMOTE, rule, downloads + remoteTrash, remote.name)
            val result = appendRemoteTrashResult(plan, operationResults, trash, remote.path, client, errors)
            if (result.status == SyncOperationStatus.SUCCESS) remoteTrash++
        }
        return SyncPlanSummary(downloads = downloads, remoteTrash = remoteTrash)
    }


    private suspend fun matchesMovedPhoto(source: MoveRemoteFile, size: Long, photo: PhotoItem): Boolean =
        photo.size == size && MoveContentCheck(listOf(source), size) {
            context.contentResolver.openInputStream(photo.uri)
        }.verifiedHash() != null

    private suspend fun matchesMovedTreeFile(
        source: MoveRemoteFile,
        size: Long,
        client: LocalTreeFileClient,
        path: String
    ): Boolean {
        val entry = client.scanFiles().getOrNull()?.singleOrNull {
            SyncLocalTransferVerifier.localTreeEntryMatches(it.relativePath, it.size, path, size)
        } ?: return false
        return MoveContentCheck(listOf(source), size) { client.openInput(entry) }.verifiedHash() != null
    }

    private suspend fun syncTwoWay(
        rule: SyncRule,
        client: RemoteFileClient,
        errors: MutableList<String>,
        plan: SyncExecutionPlan,
        operationResults: MutableList<SyncOperationResult>,
        conflictPolicies: Map<String, SyncConflictPolicy>,
        guard: TwoWaySnapshotGuard
    ): SyncStepResult {
        val errorsBeforeRule = errors.size
        val ops = plan.operations.filter { it.ruleId == rule.id }
        val previous = fileStateDao.getStatesForRule(rule.id)
            .filter { SyncPathRules.isRemotePathUnderRoot(rule.remotePath, it.remotePath) }
            .associateBy { it.localKey ?: relativeRemotePath(rule, it.remotePath) }
        val album = rule.targetType == SyncTargetType.ALBUM
        val tree = if (album) null else LocalTreeFileClient(context, checkNotNull(rule.localTreeUri))
        val files = tree?.scanFiles()?.getOrThrow().orEmpty().associateBy { it.relativePath }
        val photos = if (album) mediaRepository.scanAlbumForSync(checkNotNull(rule.albumId))
            .getOrThrow().associateBy { it.displayName } else emptyMap()
        val local = files.mapValues { it.value.size to it.value.modifiedAt } +
            photos.mapValues { it.value.size to it.value.dateModified }
        val remote = SyncRemoteFileScanner.listFiles(client, rule.remotePath).getOrThrow()
        val byPath = remote.associateBy { it.path }
        val pairs = SyncPairing.remoteByLocalKey(rule.remotePath, album, remote, local.keys,
            previous.map { (key, state) -> state.remotePath to key }.toMap())
        if (!guard.canWriteSnapshot(local, pairs, { it.first }, { it.second }) { key ->
                errors += formatRuleError(rule, "计划生成后文件变化，已保留旧快照：$key")
            }) return SyncStepResult()
        val bindings = pairs.mapValues { it.value.path }.toMutableMap()
        val excluded = plan.ignoredTwoWayKeys[rule.id].orEmpty()
        bindings.keys.removeAll(excluded)
        val skip = mutableSetOf<String>()
        val pendingTrashRequests = mutableListOf<SyncPendingTrashRequest>()
        val localTrashPhotos = mutableListOf<PhotoItem>()
        var uploads = 0
        var downloads = 0
        var localTrash = 0
        var remoteTrash = 0
        var conflicts = 0

        // Validate the confirmed plan before the first write.
        for (op in ops) {
            val src = op.sourcePath ?: continue
            val dest = op.destinationPath
            val source = when (op.type) {
                SyncOperationType.UPLOAD_LOCAL_TO_REMOTE, SyncOperationType.TRASH_LOCAL -> local[src]
                SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL, SyncOperationType.TRASH_REMOTE ->
                    byPath[src]?.let { it.size to it.modifiedAt }
                else -> continue
            }
            val target = when (op.type) {
                SyncOperationType.UPLOAD_LOCAL_TO_REMOTE -> byPath[dest]?.let { it.size to it.modifiedAt }
                SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL -> local[dest]
                else -> null
            }
            if (source != (op.size to op.sourceModifiedAt) ||
                target != op.destinationSize?.let { it to op.destinationModifiedAt }) {
                errors += formatRuleError(rule, "文件在同步期间发生变化，请重新同步：$src")
                return SyncStepResult()
            }
        }
        // Run all transfers before propagating any deletions, including renames.
        for (op in ops.sortedBy { it.riskType == SyncRiskType.SOURCE_TRASH }) {
            if (isCancellationRequested(errors) || errors.size != errorsBeforeRule) break
            val src = op.sourcePath ?: continue
            when (op.type) {
                SyncOperationType.UPLOAD_LOCAL_TO_REMOTE -> {
                    val dest = checkNotNull(op.destinationPath)
                    val success = if (tree != null) {
                        uploadLocalDirectoryEntry(rule, client, tree, files.getValue(src), dest, errors, plan, operationResults, byPath[dest])
                    } else {
                        uploadPhotoToRemote(rule, client, photos.getValue(src), dest, errors, plan, operationResults, byPath[dest])
                    }
                    if (success) {
                        bindings[src] = dest
                        uploads++
                    }
                }
                SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL -> {
                    val dest = checkNotNull(op.destinationPath)
                    val entry = byPath.getValue(src)
                    val actual = if (tree != null) {
                        downloadRemoteToLocalDirectory(rule, client, tree, entry, dest, dest in local, errors, plan, operationResults)
                    } else {
                        downloadRemoteToAlbum(rule, client, entry, dest, errors, plan, operationResults)?.displayName
                    }
                    if (actual != null) {
                        bindings[actual] = src
                        downloads++
                    }
                }
                SyncOperationType.CONFLICT_COPY -> {
                    val skipped = conflictPolicyFor(rule, src, conflictPolicies) == SyncConflictPolicy.SKIP
                    if (skipped) skip += src
                    conflicts++
                    appendOperationResult(plan, operationResults, SyncOperationResult(op,
                        SyncOperationStatus.SUCCESS, if (skipped) "保留冲突，等待手动处理" else null))
                }
                SyncOperationType.TRASH_LOCAL -> {
                    bindings.remove(src)
                    if (tree == null) localTrashPhotos += photos.getValue(src)
                    else if (trashLocalDirectoryEntry(rule, tree, files.getValue(src), errors, plan, operationResults)) localTrash++
                }
                SyncOperationType.TRASH_REMOTE -> {
                    bindings.values.remove(src)
                    if (trashRemoteEntry(rule, client, byPath.getValue(src), errors, plan, operationResults)) remoteTrash++
                }
                else -> Unit
            }
        }
        if (errors.size == errorsBeforeRule && !isCancellationRequested(errors) && localTrashPhotos.isNotEmpty()) {
            val trashOperationsByPhoto = mutableMapOf<PhotoItem, SyncOperation>()
            val batchDecision = SyncSourceTrashBatchGate.evaluate(
                items = localTrashPhotos,
                operationForItem = { photo ->
                    findPlanOperation(plan, rule, SyncOperationType.TRASH_LOCAL, photo.displayName, null)
                        ?.also { operation -> trashOperationsByPhoto[photo] = operation }
                },
                existingResults = operationResults,
                missingPlanMessage = { photo -> formatRuleError(rule, "本地回收计划不存在：${photo.displayName}") },
                cancelled = isCancellationRequested(errors),
                expectedOperationsById = plan.operations.associateBy { it.id }
            )
            errors += batchDecision.missingPlanMessages
            batchDecision.skippedResults.forEach { result ->
                appendOperationResult(plan, operationResults, result)
            }
            if (!batchDecision.hasRunnableItems) return SyncStepResult(
                summary = SyncPlanSummary(uploads = uploads, downloads = downloads, localTrash = localTrash, remoteTrash = remoteTrash, conflicts = conflicts),
                pendingTrashIntent = pendingTrashRequests.firstOrNull()?.pendingIntent,
                pendingTrashCount = pendingTrashRequests.sumOf { it.count },
                pendingTrashRequests = pendingTrashRequests
            )
            if (isCancellationRequested(errors)) return SyncStepResult(
                summary = SyncPlanSummary(uploads = uploads, downloads = downloads, localTrash = localTrash, remoteTrash = remoteTrash, conflicts = conflicts),
                pendingTrashIntent = pendingTrashRequests.firstOrNull()?.pendingIntent,
                pendingTrashCount = pendingTrashRequests.sumOf { it.count },
                pendingTrashRequests = pendingTrashRequests
            )
            val runnableTrashPhotos = batchDecision.runnableItems
            val tracked = prepareMediaTrashBatch(
                rule = rule,
                photos = runnableTrashPhotos,
                operationsByPhoto = trashOperationsByPhoto
            ).getOrElse { error ->
                val message = "无法登记系统回收操作：${error.message ?: rule.targetName}"
                errors += message
                runnableTrashPhotos.forEach { photo ->
                    trashOperationsByPhoto[photo]?.let { operation ->
                        recordOperationResult(
                            plan,
                            operationResults,
                            rule,
                            SyncOperationType.TRASH_LOCAL,
                            photo.displayName,
                            null,
                            SyncOperationStatus.FAILED,
                            message
                        )
                    }
                }
                return SyncStepResult(
                    summary = SyncPlanSummary(uploads = uploads, downloads = downloads, localTrash = localTrash, remoteTrash = remoteTrash, conflicts = conflicts),
                    pendingTrashIntent = pendingTrashRequests.firstOrNull()?.pendingIntent,
                    pendingTrashCount = pendingTrashRequests.sumOf { it.count },
                    pendingTrashRequests = pendingTrashRequests
                )
            }
            when (val trash = mediaRepository.createBatchTrashRequest(runnableTrashPhotos)) {
                MediaOperationResult.Success -> {
                    markMediaTrashPermanentlyDeleted(tracked.records)
                    localTrash += runnableTrashPhotos.size
                    runnableTrashPhotos.forEach { photo ->
                        recordOperationResult(plan, operationResults, rule, SyncOperationType.TRASH_LOCAL, photo.displayName, null, SyncOperationStatus.SUCCESS)
                    }
                }
                is MediaOperationResult.PermissionRequired -> {
                    pendingTrashRequests += tracked.toPendingRequest(trash.pendingIntent)
                    val message = "等待系统回收站确认：${runnableTrashPhotos.size} 个文件"
                    errors += message
                    runnableTrashPhotos.forEach { photo ->
                        recordOperationResult(plan, operationResults, rule, SyncOperationType.TRASH_LOCAL, photo.displayName, null, SyncOperationStatus.PENDING_AUTHORIZATION, message)
                    }
                }
                is MediaOperationResult.Failed -> {
                    tracked.records.forEach { record -> markTrashRecordFailed(record, trash.message) }
                    errors += trash.message
                    runnableTrashPhotos.forEach { photo ->
                        recordOperationResult(plan, operationResults, rule, SyncOperationType.TRASH_LOCAL, photo.displayName, null, SyncOperationStatus.FAILED, trash.message)
                    }
                }
            }
        }
        val onlyPendingMedia = pendingTrashRequests.isNotEmpty() && errors.size == errorsBeforeRule + 1 && run {
            val processed = operationResults.asSequence().filter {
                it.status == SyncOperationStatus.SUCCESS ||
                    (it.operation.type == SyncOperationType.TRASH_LOCAL && it.status == SyncOperationStatus.PENDING_AUTHORIZATION)
            }.mapTo(hashSetOf()) { it.operation }
            ops.all { it.type == SyncOperationType.WRITE_SNAPSHOT || it in processed }
        }
        if (!cancelRequested.get() && (onlyPendingMedia || (errors.size == errorsBeforeRule &&
                SyncRuleCommitPolicy.canWriteTwoWaySnapshot(rule, plan, operationResults)))) {
            val refreshed = localPreviewMap(rule).getOrThrow()
            val updated = SyncRemoteFileScanner.listFiles(client, rule.remotePath).getOrThrow().associateBy { it.path }
            val next = mutableListOf<SyncFileStateEntity>()
            for ((key, path) in bindings) {
                if (key in skip) {
                    previous[key]?.let(next::add)
                    continue
                }
                val here = refreshed[key]
                val there = updated[path]
                if (here == null || there == null || here.size != there.size ||
                    (key in local && local[key] != (here.size to here.modifiedAt) &&
                        ops.none { it.type == SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL && it.destinationPath == key }) ||
                    (path in byPath && byPath[path] != there &&
                        ops.none { it.type == SyncOperationType.UPLOAD_LOCAL_TO_REMOTE && it.destinationPath == path })) {
                    errors += formatRuleError(rule, "同步期间文件变化，已保留旧快照：$key")
                    break
                }
                next += syncState(rule.id, key, path, here.displayName, here.size, here.modifiedAt)
                    .copy(remoteModifiedAt = there.modifiedAt)
            }
            if (next.size == bindings.size && !cancelRequested.get()) {
                next += excluded.mapNotNull(previous::get)
                commitPreparedSnapshot(rule, next, plan, operationResults, errors)
            }
        }
        return SyncStepResult(
            summary = SyncPlanSummary(uploads = uploads, downloads = downloads, localTrash = localTrash, remoteTrash = remoteTrash, conflicts = conflicts),
            pendingTrashIntent = pendingTrashRequests.firstOrNull()?.pendingIntent,
            pendingTrashCount = pendingTrashRequests.sumOf { it.count },
            pendingTrashRequests = pendingTrashRequests
        )
    }


    private fun relativeRemotePath(rule: SyncRule, remotePath: String): String =
        SyncPathRules.relativeRemotePath(rule.remotePath, remotePath)

    private fun hasPersistedLocalTreePermission(treeUri: String?): Boolean {
        if (treeUri.isNullOrBlank()) return false
        return context.contentResolver.persistedUriPermissions.any { permission ->
            permission.uri.toString() == treeUri &&
                permission.isReadPermission &&
                permission.isWritePermission
        }
    }

    private fun planUpload(rule: SyncRule, localInfo: LocalPreviewEntry, remotePath: String): SyncOperation =
        SyncOperation(
            type = SyncOperationType.UPLOAD_LOCAL_TO_REMOTE,
            riskType = SyncRiskType.COPY,
            ruleId = rule.id,
            accountId = rule.accountId,
            accountName = accountDisplayName(rule.accountId),
            targetId = rule.targetId,
            targetName = rule.targetName,
            sourcePath = localInfo.key,
            destinationPath = remotePath,
            displayName = localInfo.displayName,
            size = localInfo.size,
            previewUri = localInfo.photo?.uri?.toString(),
            sourceModifiedAt = localInfo.modifiedAt
        )

    private fun planDownload(rule: SyncRule, remote: RemoteFileEntry, localKey: String): SyncOperation =
        SyncOperation(
            type = SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL,
            riskType = SyncRiskType.COPY,
            ruleId = rule.id,
            accountId = rule.accountId,
            accountName = accountDisplayName(rule.accountId),
            targetId = rule.targetId,
            targetName = rule.targetName,
            sourcePath = remote.path,
            destinationPath = localKey.ifBlank { remote.name },
            displayName = remote.name,
            size = remote.size,
            sourceModifiedAt = remote.modifiedAt
        )

    private fun planLocalTrash(
        rule: SyncRule,
        localKey: String,
        displayName: String,
        size: Long,
        sourceModifiedAt: Long? = null,
        prerequisites: Set<String> = emptySet()
    ): SyncOperation = SyncOperation(
        type = SyncOperationType.TRASH_LOCAL,
        riskType = SyncRiskType.SOURCE_TRASH,
        ruleId = rule.id,
        accountId = rule.accountId,
        accountName = accountDisplayName(rule.accountId),
        targetId = rule.targetId,
        targetName = rule.targetName,
        sourcePath = localKey,
        destinationPath = null,
        displayName = displayName,
        size = size,
        sourceModifiedAt = sourceModifiedAt,
        prerequisiteOperationIds = prerequisites
    )

    private fun planRemoteTrash(
        rule: SyncRule,
        remote: RemoteFileEntry,
        prerequisites: Set<String> = emptySet()
    ): SyncOperation = SyncOperation(
        type = SyncOperationType.TRASH_REMOTE,
        riskType = SyncRiskType.SOURCE_TRASH,
        ruleId = rule.id,
        accountId = rule.accountId,
        accountName = accountDisplayName(rule.accountId),
        targetId = rule.targetId,
        targetName = rule.targetName,
        sourcePath = remote.path,
        destinationPath = null,
        displayName = remote.name,
        size = remote.size,
        sourceModifiedAt = remote.modifiedAt,
        prerequisiteOperationIds = prerequisites
    )

    private fun planConflict(rule: SyncRule, key: String): SyncOperation = SyncOperation(
        type = SyncOperationType.CONFLICT_COPY,
        riskType = SyncRiskType.CONFLICT,
        ruleId = rule.id,
        accountId = rule.accountId,
        accountName = accountDisplayName(rule.accountId),
        targetId = rule.targetId,
        targetName = rule.targetName,
        sourcePath = key,
        destinationPath = null,
        displayName = key.substringAfterLast('/'),
        size = 0L
    )

    private fun planSnapshot(rule: SyncRule): SyncOperation = SyncOperation(
        type = SyncOperationType.WRITE_SNAPSHOT,
        riskType = SyncRiskType.SNAPSHOT,
        ruleId = rule.id,
        accountId = rule.accountId,
        accountName = accountDisplayName(rule.accountId),
        targetId = rule.targetId,
        targetName = rule.targetName,
        sourcePath = null,
        destinationPath = null,
        displayName = "同步快照：${rule.targetName}",
        size = 0L
    )

    private suspend fun remoteFilesForRule(rule: SyncRule, client: RemoteFileClient): Result<List<RemoteFileEntry>> =
        remoteFileCache.getOrLoad(rule.accountId, rule.remotePath) {
            SyncRemoteFileScanner.listFiles(client, rule.remotePath) { progress ->
                if (progress.discoveredFiles == 0 || progress.discoveredFiles % 16 == 0) {
                    val current = _syncProgress.value
                    updateRuleProgress(
                        phase = SyncProgressPhase.PLANNING,
                        rule = rule,
                        completedOps = current?.completedOps ?: 0,
                        currentFileName = "扫描远程目录：${progress.discoveredFiles} 个文件 · ${progress.currentPath}"
                    )
                }
            }
        }

    private suspend fun verifyRemoteFile(client: RemoteFileClient, remotePath: String, expectedSize: Long): Boolean {
        return SyncTransferVerifier.remoteFileMatches(client, remotePath, expectedSize)
    }

    private fun localEntryHash(localClient: LocalTreeFileClient, entry: LocalTreeFileEntry): String? = runCatching {
        localClient.openInput(entry)?.use { input -> SyncContentHasher.sha256(input) }
    }.getOrNull()

    private fun photoHash(photo: com.local.slidebox.data.model.PhotoItem): String? = runCatching {
        context.contentResolver.openInputStream(photo.uri)?.use { input -> SyncContentHasher.sha256(input) }
    }.getOrNull()

    private fun verifyLocalTreeFile(localClient: LocalTreeFileClient, relativePath: String, expectedSize: Long): Boolean =
        localClient.scanFiles().fold(
            onSuccess = { files -> SyncLocalTransferVerifier.localTreeFileMatches(files, relativePath, expectedSize) },
            onFailure = { false }
        )

    private suspend fun verifyRetryLocalTarget(rule: SyncRule, requirement: SyncRetryVerification): Boolean {
        val destinationPath = requirement.destinationPath?.trim('/').orEmpty()
        if (destinationPath.isBlank()) return false
        return when (rule.targetType) {
            SyncTargetType.ALBUM -> {
                val albumId = rule.albumId ?: return false
                val displayName = destinationPath.substringAfterLast('/').ifBlank { destinationPath }
                mediaRepository.scanAlbumForSync(albumId)
                    .getOrThrow()
                    .any { photo -> SyncLocalTransferVerifier.albumPhotoMatches(photo, displayName, requirement.size) }
            }
            SyncTargetType.LOCAL_DIRECTORY -> {
                val treeUri = rule.localTreeUri ?: return false
                verifyLocalTreeFile(LocalTreeFileClient(context, treeUri), destinationPath, requirement.size)
            }
        }
    }

    private suspend fun commitCurrentSnapshot(
        rule: SyncRule,
        plan: SyncExecutionPlan,
        operationResults: MutableList<SyncOperationResult>,
        errors: MutableList<String>
    ): Boolean {
        updateRuleProgress(SyncProgressPhase.WRITING_SNAPSHOT, rule, _syncProgress.value?.completedOps ?: 0, "写入同步快照")
        fun failSnapshotScan(detail: String): Boolean {
            val message = formatRuleError(rule, detail)
            errors += message
            recordOperationResult(
                plan,
                operationResults,
                rule,
                SyncOperationType.WRITE_SNAPSHOT,
                null,
                null,
                SyncOperationStatus.FAILED,
                message
            )
            return false
        }
        val states = when (rule.targetType) {
            SyncTargetType.ALBUM -> {
                val albumId = rule.albumId
                    ?: return failSnapshotScan("相册标识不存在，已保留旧同步快照")
                val photos = mediaRepository.scanAlbumForSync(albumId).getOrElse { error ->
                    return failSnapshotScan(error.message ?: "相册扫描失败，已保留旧同步快照")
                }
                photos.map { photo ->
                    syncState(
                        ruleId = rule.id,
                        localKey = photo.displayName,
                        remotePath = childRemotePath(rule.remotePath, photo.displayName),
                        displayName = photo.displayName,
                        size = photo.size,
                        modifiedAt = photo.dateModified,
                        contentHash = photoHash(photo)
                    )
                }
            }
            SyncTargetType.LOCAL_DIRECTORY -> {
                val treeUri = rule.localTreeUri
                    ?: return failSnapshotScan("本地目录授权不存在，已保留旧同步快照")
                val localClient = LocalTreeFileClient(context, treeUri)
                val files = localClient.scanFiles().getOrElse { error ->
                    return failSnapshotScan(error.message ?: "本地目录扫描失败，已保留旧同步快照")
                }
                files.map { local ->
                    syncState(
                        ruleId = rule.id,
                        localKey = local.relativePath,
                        remotePath = childRemotePath(rule.remotePath, local.relativePath),
                        displayName = local.name,
                        size = local.size,
                        modifiedAt = local.modifiedAt,
                        contentHash = localEntryHash(localClient, local)
                    )
                }
            }
        }
        return commitPreparedSnapshot(rule, states, plan, operationResults, errors)
    }

    private suspend fun commitBackupSnapshot(
        rule: SyncRule,
        plan: SyncExecutionPlan,
        operationResults: MutableList<SyncOperationResult>,
        errors: MutableList<String>,
        partial: Boolean = false
    ): Boolean {
        if (!rule.mode.isBackupMode()) return false
        val completed = operationResults.filter {
            it.status == SyncOperationStatus.SUCCESS && it.operation.ruleId == rule.id && it.operation.transfer
        }
        if (!partial) {
            updateRuleProgress(SyncProgressPhase.WRITING_SNAPSHOT, rule, _syncProgress.value?.completedOps ?: 0, "写入备份快照")
        }
        return runCatching {
            if (completed.isEmpty()) return@runCatching
            // Index by source; merging one result at a time by scanning the whole library is quadratic.
            val inbound = rule.mode.inbound
            val states = fileStateDao.getStatesForRule(rule.id).associateByTo(linkedMapOf()) {
                if (inbound) normalizeRemotePath(it.remotePath) else it.localKey ?: it.remotePath
            }
            for (copy in completed) {
                val op = copy.operation
                val local = requireNotNull(if (inbound) op.destinationPath else op.sourcePath)
                val remote = requireNotNull(if (inbound) op.sourcePath else op.destinationPath)
                val key = if (inbound) normalizeRemotePath(remote) else local
                val sourceTime = op.sourceModifiedAt ?: 0L
                val destTime = copy.verifiedDestinationTime
                val localTime = if (inbound) destTime ?: sourceTime else sourceTime
                val remoteTime = if (inbound && destTime != null) sourceTime else destTime
                states[key] = syncState(rule.id, local, remote, op.displayName, op.size, localTime)
                    .copy(remoteModifiedAt = remoteTime)
            }
            fileStateDao.replaceForRule(rule.id, states.values.toList())
        }.fold(
            onSuccess = {
                if (partial) return@fold true
                recordOperationResult(
                    plan,
                    operationResults,
                    rule,
                    SyncOperationType.WRITE_SNAPSHOT,
                    null,
                    null,
                    SyncOperationStatus.SUCCESS
                )
                true
            },
            onFailure = { error ->
                if (error is CancellationException) throw error
                val message = "写入备份快照失败：${error.message ?: error::class.java.simpleName}"
                errors += message
                recordOperationResult(
                    plan,
                    operationResults,
                    rule,
                    SyncOperationType.WRITE_SNAPSHOT,
                    null,
                    null,
                    SyncOperationStatus.FAILED,
                    message
                )
                false
            }
        )
    }

    private suspend fun commitPreparedSnapshot(
        rule: SyncRule,
        states: List<SyncFileStateEntity>,
        plan: SyncExecutionPlan,
        operationResults: MutableList<SyncOperationResult>,
        errors: MutableList<String>
    ): Boolean {
        updateRuleProgress(SyncProgressPhase.WRITING_SNAPSHOT, rule, _syncProgress.value?.completedOps ?: 0, "写入同步快照")
        return runCatching {
            fileStateDao.replaceForRule(rule.id, states.distinctBy { it.localKey ?: it.remotePath })
        }.fold(
            onSuccess = {
                recordOperationResult(plan, operationResults, rule, SyncOperationType.WRITE_SNAPSHOT, null, null, SyncOperationStatus.SUCCESS)
                true
            },
            onFailure = { error ->
                val message = "写入同步快照失败：${error.message ?: error::class.java.simpleName}"
                errors += message
                recordOperationResult(plan, operationResults, rule, SyncOperationType.WRITE_SNAPSHOT, null, null, SyncOperationStatus.FAILED, message)
                false
            }
        )
    }

    private fun syncState(ruleId: String, localKey: String?, remotePath: String, displayName: String, size: Long, modifiedAt: Long, contentHash: String? = null): SyncFileStateEntity = SyncFileStateEntity(
        id = UUID.randomUUID().toString(),
        ruleId = ruleId,
        localKey = localKey,
        remotePath = remotePath,
        displayName = displayName,
        size = size,
        modifiedAt = modifiedAt,
        contentHash = contentHash,
        lastSyncedAt = System.currentTimeMillis()
    )


    private fun captureTime(rule: SyncRule, entry: LocalPreviewEntry): Long? {
        if (entry.takenAt != null || rule.options.archive != ArchiveMode.TAKEN) return entry.takenAt
        if (entry.document == null || FileKind.of(entry.key) != FileKind.IMAGE) return null
        return PhotoCaptureTime.read(context, entry.document)
    }

    // Read-only source metadata is reusable as the user edits filter chips and size limits.
    internal suspend fun filterSource(rule: SyncRule): List<SourceFile> = withContext(Dispatchers.IO) {
        if (!rule.mode.inbound) {
            localPreviewMap(rule).getOrThrow().values.mapIndexed { index, item ->
                // Only the first item is used for the archive path example.
                SourceFile(item.key, item.size, item.modifiedAt, if (index == 0) captureTime(rule, item) else item.takenAt)
            }
        } else {
            val row = requireNotNull(accountDao.getAccount(rule.accountId)) { "请选择存储账号" }
            val client = remoteClientFactory.create(row.toModel(passwordCipher.decrypt(row.encryptedPassword)))
            SyncRemoteFileScanner.listFiles(client, rule.remotePath).getOrThrow()
                .filter { rule.targetType != SyncTargetType.ALBUM || FileKind.of(it.name) == FileKind.IMAGE }
                .map { SourceFile(relativeRemotePath(rule, it.path), it.size, it.modifiedAt) }
        }
    }

    private suspend fun localPreviewMap(
        rule: SyncRule, onlyNames: Set<String>? = null
    ): Result<Map<String, LocalPreviewEntry>> = when (rule.targetType) {
        SyncTargetType.ALBUM -> {
            val albumId = rule.albumId
                ?: return Result.failure(IllegalStateException("相册标识不存在：${rule.targetName}"))
            val root = rule.localRelativePath.takeIf { rule.mode.inbound }
            mediaRepository.scanAlbumForSync(albumId, root, onlyNames).map { photos ->
                photos.associate { photo ->
                    val key = photo.syncKey(root)
                    key to LocalPreviewEntry(
                        key,
                        photo.displayName,
                        photo.size,
                        photo.dateModified,
                        photo.takenAtMillis,
                        photo
                    )
                }
            }
        }
        SyncTargetType.LOCAL_DIRECTORY -> {
            val treeUri = rule.localTreeUri
                ?: return Result.failure(IllegalStateException("本地目录授权不存在：${rule.targetName}"))
            LocalTreeFileClient(context, treeUri).scanFiles().map { entries ->
                entries.associate { entry ->
                    entry.relativePath to LocalPreviewEntry(
                        entry.relativePath,
                        entry.name,
                        entry.size,
                        entry.modifiedAt,
                        document = entry.uri
                    )
                }
            }
        }
    }

    fun albumTarget(album: AlbumItem): SyncTarget = album.toSyncTarget()

    fun directoryTarget(name: String, uri: Uri): SyncTarget = SyncTarget(
        id = "directory:${uri}",
        type = SyncTargetType.LOCAL_DIRECTORY,
        name = name.ifBlank { DocumentFile.fromTreeUri(context, uri)?.name ?: "本地目录" },
        albumId = null,
        relativePath = null,
        treeUri = uri.toString(),
        createdAt = System.currentTimeMillis()
    )

    private fun validateAccountDraft(draft: SyncAccountDraft): String? {
        val defaultRootError = SyncRuleRemotePathValidator.validateOptionalDefaultRoot(draft.defaultRemoteRoot)
        return when {
            draft.name.isBlank() -> "账号名称不能为空"
            draft.host.isBlank() -> "服务器地址不能为空"
            draft.port !in 1..65535 -> "端口不正确"
            !draft.credentialsMatch() -> "服务器或登录身份已变更，请重新输入密码"
            draft.username.isBlank() -> "用户名不能为空"
            draft.protocol == SyncProtocol.SMB && draft.share.isNullOrBlank() -> "SMB 共享名不能为空"
            defaultRootError != null -> defaultRootError
            else -> null
        }
    }

    private fun SyncAccountDraft.toAccount(updatedAt: Long, createdAt: Long = updatedAt): SyncAccount = SyncAccount(
        id = id ?: UUID.randomUUID().toString(),
        name = name.trim(),
        protocol = protocol,
        host = host.trim(),
        port = port,
        share = share?.trim()?.ifBlank { null },
        domain = domain?.trim()?.ifBlank { null },
        username = username.trim(),
        password = password,
        defaultRemoteRoot = defaultRemoteRoot?.trim()?.ifBlank { null },
        createdAt = createdAt,
        updatedAt = updatedAt
    )

    private fun AlbumItem.toSyncTarget(): SyncTarget = SyncTarget(
        id = "album:$id",
        type = SyncTargetType.ALBUM,
        name = name,
        albumId = id,
        relativePath = relativePath,
        treeUri = null,
        createdAt = 0L
    )
}

private class TransferBuffer : ArrayList<SyncOperationResult>(1)

private fun SyncOperation.existingRemote(): RemoteFileEntry? {
    val path = destinationPath ?: return null
    return destinationSize?.let { RemoteFileEntry(path, path.substringAfterLast('/'), false, it,
        requireNotNull(destinationModifiedAt)) }
}

internal fun SyncTrashRecordEntity.blocksSyncForTrash(): Boolean = when (statusValue()) {
    SyncTrashStatus.MOVING,
    SyncTrashStatus.PENDING_AUTHORIZATION,
    SyncTrashStatus.RESTORING,
    SyncTrashStatus.PURGING -> true
    // A failed check is retryable from the trash screen, with no dialog outstanding.
    SyncTrashStatus.PENDING_RESTORE_AUTHORIZATION -> lastError.isNullOrBlank()
    else -> false
}

private data class LocalPreviewEntry(
    val key: String,
    val displayName: String,
    val size: Long,
    val modifiedAt: Long,
    val takenAt: Long? = null,
    val photo: PhotoItem? = null,
    val document: Uri? = null
)

private data class MediaTrashBatchTracking(
    val authorizationBatchId: String?,
    val records: List<SyncTrashRecordEntity>
) {
    fun toPendingRequest(pendingIntent: android.app.PendingIntent): SyncPendingTrashRequest =
        SyncPendingTrashRequest(
            batchId = authorizationBatchId ?: UUID.randomUUID().toString(),
            pendingIntent = pendingIntent,
            operationIds = records.map { it.operationId }.toSet()
        )
}

private data class SyncStepResult(
    val summary: SyncPlanSummary = SyncPlanSummary(),
    val pendingTrashIntent: android.app.PendingIntent? = null,
    val pendingTrashCount: Int = 0,
    val pendingTrashRequests: List<SyncPendingTrashRequest> = emptyList()
)

// A matching listing alone cannot prove that the server returned all the bytes.
private fun InputStream.completeHash(size: Long): String? {
    var count = 0L
    val counted = object : FilterInputStream(this) {
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val read = super.read(buffer, offset, length)
            if (read > 0) count += read
            check(count <= size && read != 0) { "文件长度或读取结果异常" }
            return read
        }
    }
    return SyncContentHasher.sha256(counted).takeIf { count == size }
}

internal class MoveRemoteFile(private val client: RemoteFileClient, private val path: String) {
    suspend fun hash(size: Long): String? {
        if (size <= 0) return null
        // A move may allow an exact read without permission to enumerate the parent.
        SyncTransferVerifier.checkedFile(client, path, size).getOrThrow() ?: return null
        return client.download(normalizeRemotePath(path)).getOrThrow().use { it.completeHash(size) }
    }
}

internal class MoveContentCheck(
    private val copies: List<MoveRemoteFile>,
    private val size: Long,
    private val openLocal: () -> InputStream?
) {
    suspend fun verifiedHash(): String? {
        try {
            var expected: String? = null
            for (copy in copies) {
                val hash = copy.hash(size) ?: return null
                if (expected != null && hash != expected) return null
                expected = hash
            }
            if (expected == null) return null
            return openLocal()?.use { it.completeHash(size) }?.takeIf { it == expected }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return null
        }
    }
}

internal suspend fun <T> requestVerifiedMoveTrash(
    candidates: List<T>,
    cancelled: () -> Boolean = { false },
    checkFor: (T) -> MoveContentCheck,
    onRejected: (T) -> Unit,
    request: suspend (Map<T, String>) -> Unit
) {
    val verified = linkedMapOf<T, String>()
    for (item in candidates) {
        if (cancelled()) return
        val hash = checkFor(item).verifiedHash()
        if (hash == null) onRejected(item) else verified[item] = hash
    }
    if (verified.isNotEmpty() && !cancelled()) request(verified)
}

private data class PhoneMoveUploadResult(
    val rule: SyncRule,
    val client: RemoteFileClient,
    val summary: SyncPlanSummary,
    val uploadedPhotos: List<PhotoItem> = emptyList(),
    val uploadedLocalPaths: Set<String> = emptySet(),
    val uploadedHashes: Map<String, String> = emptyMap()
)

data class SyncSettingsSnapshot(
    val accounts: List<SyncAccount> = emptyList(),
    val targets: List<SyncTarget> = emptyList(),
    val rules: List<SyncRule> = emptyList()
)

internal class TwoWaySnapshotGuard(private val targetType: SyncTargetType) {
    private data class SkippedFile(
        val key: String,
        val localSize: Long,
        val localModifiedAt: Long,
        val remoteSize: Long,
        val remoteModifiedAt: Long,
        val remotePath: String
    )

    private val skipped = mutableListOf<SkippedFile>()
    val hasSkippedFiles: Boolean get() = skipped.isNotEmpty()

    fun planFile(
        key: String,
        localSize: Long,
        localModifiedAt: Long,
        remote: RemoteFileEntry,
        oldSize: Long?,
        oldModifiedAt: Long?,
        oldRemoteModifiedAt: Long? = oldModifiedAt
    ): SyncChangeDecision {
        val decision = SyncChangePlanner.decide(
            targetType, localSize, localModifiedAt, remote.size, remote.modifiedAt, oldSize, oldModifiedAt, oldRemoteModifiedAt
        )
        if (decision == SyncChangeDecision.NONE) {
            remember(key, localSize, localModifiedAt, remote)
        }
        return decision
    }

    fun remember(key: String, localSize: Long, localModifiedAt: Long, remote: RemoteFileEntry) {
        skipped += SkippedFile(key, localSize, localModifiedAt, remote.size, remote.modifiedAt, remote.path)
    }

    fun <T> canWriteSnapshot(
        localByKey: Map<String, T>,
        remoteByKey: Map<String, RemoteFileEntry>,
        size: (T) -> Long,
        modifiedAt: (T) -> Long,
        onChanged: (String) -> Unit
    ): Boolean {
        for (planned in skipped) {
            val local = localByKey[planned.key]
            val remote = remoteByKey[planned.key]
            if (local == null || remote == null ||
                size(local) != planned.localSize || modifiedAt(local) != planned.localModifiedAt ||
                remote.path != planned.remotePath || remote.size != planned.remoteSize || remote.modifiedAt != planned.remoteModifiedAt
            ) {
                onChanged(planned.key)
                return false
            }
        }
        return true
    }
}
