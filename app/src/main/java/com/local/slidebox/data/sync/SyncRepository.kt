package com.local.slidebox.data.sync

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.local.slidebox.data.MediaRepository
import com.local.slidebox.data.model.MediaOperationResult
import com.local.slidebox.data.db.SyncAccountDao
import com.local.slidebox.data.db.SyncFileStateDao
import com.local.slidebox.data.db.SyncLogDao
import com.local.slidebox.data.db.SyncFileStateEntity
import com.local.slidebox.data.db.SyncLogEntity
import com.local.slidebox.data.db.SyncRuleDao
import com.local.slidebox.data.db.SyncRuleEntity
import com.local.slidebox.data.db.SyncTargetDao
import com.local.slidebox.data.db.toEntity
import com.local.slidebox.data.db.toModel
import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.data.model.PhotoItem
import com.local.slidebox.data.sync.remote.RemoteClientFactory
import com.local.slidebox.data.sync.remote.RemoteFileClient
import com.local.slidebox.data.sync.remote.RemoteFileEntry
import com.local.slidebox.data.sync.remote.childRemotePath
import com.local.slidebox.data.sync.security.PasswordCipher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.UUID

class SyncRepository(
    private val context: Context,
    private val mediaRepository: MediaRepository,
    private val accountDao: SyncAccountDao,
    private val targetDao: SyncTargetDao,
    private val ruleDao: SyncRuleDao,
    private val fileStateDao: SyncFileStateDao,
    private val logDao: SyncLogDao,
    private val passwordCipher: PasswordCipher = PasswordCipher(),
    private val remoteClientFactory: RemoteClientFactory = RemoteClientFactory()
) {
    val accounts: Flow<List<SyncAccount>> = accountDao.observeAccounts().map { rows ->
        rows.map { it.toModel(passwordCipher.decrypt(it.encryptedPassword)) }
    }

    val storedTargets: Flow<List<SyncTarget>> = targetDao.observeTargets().map { rows -> rows.map { it.toModel() } }
    val rules: Flow<List<SyncRule>> = ruleDao.observeRules().map { rows -> rows.map { it.toModel() } }

    val logs: Flow<List<SyncLogEntity>> = logDao.observeLogs()

    fun observeSettingsState(albums: Flow<List<AlbumItem>>): Flow<SyncSettingsSnapshot> = combine(
        accounts,
        storedTargets,
        rules,
        albums
    ) { accounts, storedTargets, rules, albums ->
        val albumTargets = albums.map { it.toSyncTarget() }
        val directories = storedTargets.filter { it.type == SyncTargetType.LOCAL_DIRECTORY }
        SyncSettingsSnapshot(
            accounts = accounts,
            targets = (albumTargets + directories).distinctBy { it.id }.sortedBy { it.name.lowercase() },
            rules = rules
        )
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
        val now = System.currentTimeMillis()
        val existing = draft.id?.let { accountDao.getAccount(it) }
        val account = draft.toAccount(now, existing?.createdAt ?: now)
        accountDao.upsert(account.toEntity(passwordCipher.encrypt(account.password)))
        Result.success(account)
    }

    suspend fun deleteAccount(accountId: String) = withContext(Dispatchers.IO) {
        val account = accountDao.getAccount(accountId) ?: return@withContext
        val accountRules = ruleDao.getRulesForAccount(accountId)
        val ruleIds = accountRules.map { it.id }
        if (ruleIds.isNotEmpty()) fileStateDao.clearForRules(ruleIds)
        ruleDao.deleteForAccount(accountId)
        accountDao.delete(account)
    }

    suspend fun saveTarget(target: SyncTarget) = withContext(Dispatchers.IO) {
        targetDao.upsert(target.toEntity())
    }

    suspend fun saveRule(draft: SyncRuleDraft): Result<SyncRule> = withContext(Dispatchers.IO) {
        if (draft.remotePath.isBlank()) return@withContext Result.failure(IllegalArgumentException("远程目录不能为空"))
        targetDao.upsert(draft.target.toEntity())
        val existing = ruleDao.getRule(draft.accountId, draft.target.id)
        val rule = SyncRule(
            id = existing?.id ?: UUID.randomUUID().toString(),
            accountId = draft.accountId,
            targetId = draft.target.id,
            targetType = draft.target.type,
            targetName = draft.target.name,
            albumId = draft.target.albumId,
            localRelativePath = draft.target.relativePath,
            localTreeUri = draft.target.treeUri,
            remotePath = draft.remotePath.trim(),
            mode = draft.mode,
            enabled = draft.enabled,
            lastSyncAt = existing?.lastSyncAt
        )
        ruleDao.upsert(rule.toEntity())
        Result.success(rule)
    }

    suspend fun rulesForAlbum(album: AlbumItem): List<SyncRule> = withContext(Dispatchers.IO) {
        ruleDao.getEnabledRulesForTarget(album.toSyncTarget().id).map { it.toModel() }
    }

    suspend fun syncAlbum(album: AlbumItem, accountId: String?): SyncRunResult = withContext(Dispatchers.IO) {
        val target = album.toSyncTarget()
        val rules = ruleDao.getEnabledRulesForTarget(target.id).map { it.toModel() }
            .filter { accountId == null || it.accountId == accountId }
        if (rules.isEmpty()) {
            return@withContext SyncRunResult(accountId, target.id, SyncRunStatus.FAILED, message = "该相册没有可用同步配置")
        }
        syncRules(rules)
    }

    suspend fun previewAlbumSync(album: AlbumItem, accountId: String?): SyncPreview = withContext(Dispatchers.IO) {
        val target = album.toSyncTarget()
        val rules = ruleDao.getEnabledRulesForTarget(target.id).map { it.toModel() }
            .filter { accountId == null || it.accountId == accountId }
        if (rules.isEmpty()) {
            return@withContext SyncPreview(accountId, target.id, errors = listOf("该相册没有可用同步配置"))
        }
        previewRules(rules)
    }

    suspend fun syncTarget(target: SyncTarget, accountId: String?): SyncRunResult = withContext(Dispatchers.IO) {
        val rules = ruleDao.getEnabledRulesForTarget(target.id).map { it.toModel() }
            .filter { accountId == null || it.accountId == accountId }
        if (rules.isEmpty()) {
            return@withContext SyncRunResult(accountId, target.id, SyncRunStatus.FAILED, message = "该同步对象没有可用同步配置")
        }
        syncRules(rules)
    }

    suspend fun previewTargetSync(target: SyncTarget, accountId: String?): SyncPreview = withContext(Dispatchers.IO) {
        val rules = ruleDao.getEnabledRulesForTarget(target.id).map { it.toModel() }
            .filter { accountId == null || it.accountId == accountId }
        if (rules.isEmpty()) {
            return@withContext SyncPreview(accountId, target.id, errors = listOf("该同步对象没有可用同步配置"))
        }
        previewRules(rules)
    }

    suspend fun syncRule(rule: SyncRule): SyncRunResult = syncRules(listOf(rule))


    private suspend fun previewRules(rules: List<SyncRule>): SyncPreview {
        var uploads = 0
        var downloads = 0
        var localTrash = 0
        var remoteTrash = 0
        var conflicts = 0
        val warnings = mutableListOf<String>()
        val errors = mutableListOf<String>()
        val previewPhoneMoveTrashTargets = mutableSetOf<String>()
        rules.forEach { rule ->
            val accountRow = accountDao.getAccount(rule.accountId)
            if (accountRow == null) {
                errors += "账号不存在：${rule.accountId}"
                return@forEach
            }
            val account = accountRow.toModel(passwordCipher.decrypt(accountRow.encryptedPassword))
            val client = remoteClientFactory.create(account)
            val remoteFilesResult = remoteFilesForRule(rule, client)
            if (remoteFilesResult.isFailure) {
                errors += remoteFilesResult.exceptionOrNull()?.message ?: "远程目录扫描失败：${rule.remotePath}"
                return@forEach
            }
            val remoteFiles = remoteFilesResult.getOrDefault(emptyList())
            val remoteByKey = remoteFiles.associateBy { relativeRemotePath(rule, it.path) }
            val previous = fileStateDao.getStatesForRule(rule.id).associateBy { it.localKey ?: relativeRemotePath(rule, it.remotePath) }
            when (rule.mode) {
                SyncMode.PHONE_TO_REMOTE_MOVE -> {
                    val count = localItemCount(rule)
                    uploads += count
                    if (previewPhoneMoveTrashTargets.add(rule.targetId)) localTrash += count
                }
                SyncMode.REMOTE_TO_PHONE_MOVE -> {
                    downloads += remoteFiles.size
                    remoteTrash += remoteFiles.size
                }
                SyncMode.TWO_WAY -> {
                    val local = localPreviewMap(rule)
                    val processedKeys = mutableSetOf<String>()
                    previous.forEach { (oldKey, oldState) ->
                        val localOld = local[oldKey]
                        val remoteOld = remoteByKey[oldKey]
                        if (localOld != null && remoteOld == null) {
                            val renamedRemote = remoteByKey.entries.firstOrNull { (newKey, remote) ->
                                newKey !in previous && newKey !in processedKeys && SyncContentMatcher.matchesSnapshot(remote.size, null, oldState.size, oldState.contentHash)
                            }
                            if (renamedRemote != null) {
                                downloads++
                                localTrash++
                                processedKeys += oldKey
                                processedKeys += renamedRemote.key
                            }
                        } else if (localOld == null && remoteOld != null) {
                            val renamedLocal = local.entries.firstOrNull { (newKey, localInfo) ->
                                newKey !in previous && newKey !in processedKeys && SyncContentMatcher.matchesSnapshot(localInfo.size, null, oldState.size, oldState.contentHash)
                            }
                            if (renamedLocal != null) {
                                uploads++
                                remoteTrash++
                                processedKeys += oldKey
                                processedKeys += renamedLocal.key
                            }
                        }
                    }
                    val keys = (local.keys + remoteByKey.keys + previous.keys).toSortedSet()
                    keys.filterNot { it in processedKeys }.forEach { key ->
                        val localInfo = local[key]
                        val remoteInfo = remoteByKey[key]
                        val old = previous[key]
                        when {
                            localInfo != null && remoteInfo == null && old == null -> uploads++
                            localInfo == null && remoteInfo != null && old == null -> downloads++
                            localInfo != null && remoteInfo == null && old != null -> localTrash++
                            localInfo == null && remoteInfo != null && old != null -> remoteTrash++
                            localInfo != null && remoteInfo != null -> when (SyncChangePlanner.decide(
                                targetType = rule.targetType,
                                localSize = localInfo.size,
                                localModifiedAt = localInfo.modifiedAt,
                                remoteSize = remoteInfo.size,
                                remoteModifiedAt = remoteInfo.modifiedAt,
                                oldSize = old?.size,
                                oldModifiedAt = old?.modifiedAt
                            )) {
                                SyncChangeDecision.UPLOAD_LOCAL -> uploads++
                                SyncChangeDecision.DOWNLOAD_REMOTE -> downloads++
                                SyncChangeDecision.DOWNLOAD_REMOTE_AND_TRASH_LOCAL -> {
                                    downloads++
                                    localTrash++
                                }
                                SyncChangeDecision.DOWNLOAD_CONFLICT_COPY -> {
                                    conflicts++
                                    downloads++
                                    uploads++
                                }
                                SyncChangeDecision.NONE -> Unit
                            }
                        }
                    }
                    if (conflicts > 0) warnings += "检测到 $conflicts 个双端变化冲突，将保留两份"
                }
            }
        }
        return SyncPreview(
            accountId = if (rules.map { it.accountId }.distinct().size == 1) rules.first().accountId else null,
            targetId = if (rules.map { it.targetId }.distinct().size == 1) rules.first().targetId else null,
            summary = SyncPlanSummary(uploads = uploads, downloads = downloads, localTrash = localTrash, remoteTrash = remoteTrash, conflicts = conflicts),
            warnings = warnings,
            errors = errors
        )
    }

    private suspend fun syncRules(rules: List<SyncRule>): SyncRunResult = withContext(Dispatchers.IO) {
        var uploads = 0
        var downloads = 0
        var localTrash = 0
        var remoteTrash = 0
        var conflicts = 0
        var pendingTrashIntent: android.app.PendingIntent? = null
        var pendingTrashCount = 0
        val errors = mutableListOf<String>()
        val phoneMoveExpectedByTarget = rules
            .filter { it.mode == SyncMode.PHONE_TO_REMOTE_MOVE }
            .groupingBy { it.targetId }
            .eachCount()
        val phoneMoveResults = mutableListOf<PhoneMoveUploadResult>()
        rules.forEach { rule ->
            val accountRow = accountDao.getAccount(rule.accountId)
            if (accountRow == null) {
                errors += "账号不存在：${rule.accountId}"
                return@forEach
            }
            val account = accountRow.toModel(passwordCipher.decrypt(accountRow.encryptedPassword))
            val client = remoteClientFactory.create(account)
            val ensure = client.ensureDirectory(rule.remotePath)
            if (ensure.isFailure) {
                errors += ensure.exceptionOrNull()?.message ?: "远程目录不可用：${rule.remotePath}"
                return@forEach
            }
            when (rule.mode) {
                SyncMode.PHONE_TO_REMOTE_MOVE -> {
                    val result = syncPhoneToRemoteMove(rule, client, errors)
                    uploads += result.summary.uploads
                    phoneMoveResults += result
                }
                SyncMode.REMOTE_TO_PHONE_MOVE -> {
                    val result = syncRemoteToPhoneMove(rule, client, errors)
                    downloads += result.downloads
                    remoteTrash += result.remoteTrash
                }
                SyncMode.TWO_WAY -> {
                    val result = syncTwoWay(rule, client, errors)
                    uploads += result.summary.uploads
                    downloads += result.summary.downloads
                    localTrash += result.summary.localTrash
                    remoteTrash += result.summary.remoteTrash
                    conflicts += result.summary.conflicts
                    if (result.pendingTrashIntent != null) {
                        pendingTrashIntent = result.pendingTrashIntent
                        pendingTrashCount += result.pendingTrashCount
                    }
                }
            }
            val now = System.currentTimeMillis()
            ruleDao.markSynced(rule.id, now)
        }
        val trashResult = applyPhoneMoveLocalTrash(phoneMoveResults, phoneMoveExpectedByTarget, errors)
        localTrash += trashResult.summary.localTrash
        if (trashResult.pendingTrashIntent != null) {
            pendingTrashIntent = trashResult.pendingTrashIntent
            pendingTrashCount = trashResult.pendingTrashCount
        }
        val status = if (errors.isEmpty()) SyncRunStatus.COMPLETED else SyncRunStatus.FAILED
        val summary = SyncPlanSummary(uploads = uploads, downloads = downloads, localTrash = localTrash, remoteTrash = remoteTrash, conflicts = conflicts)
        logDao.insert(
            SyncLogEntity(
                id = UUID.randomUUID().toString(),
                accountId = if (rules.map { it.accountId }.distinct().size == 1) rules.first().accountId else null,
                targetId = if (rules.map { it.targetId }.distinct().size == 1) rules.first().targetId else null,
                status = status.name,
                uploads = uploads,
                downloads = downloads,
                localTrash = localTrash,
                remoteTrash = remoteTrash,
                deletes = 0,
                conflicts = conflicts,
                skipped = 0,
                message = errors.firstOrNull() ?: "同步完成",
                createdAt = System.currentTimeMillis()
            )
        )
        SyncRunResult(
            accountId = if (rules.map { it.accountId }.distinct().size == 1) rules.first().accountId else null,
            targetId = if (rules.map { it.targetId }.distinct().size == 1) rules.first().targetId else null,
            status = status,
            summary = summary,
            message = errors.firstOrNull() ?: "同步完成",
            errors = errors,
            pendingTrashIntent = pendingTrashIntent,
            pendingTrashCount = pendingTrashCount
        )
    }


    private suspend fun syncPhoneToRemoteMove(
        rule: SyncRule,
        client: RemoteFileClient,
        errors: MutableList<String>
    ): PhoneMoveUploadResult {
        var uploads = 0
        val uploadedPhotos = mutableListOf<PhotoItem>()
        val uploadedLocalPaths = mutableSetOf<String>()
        when (rule.targetType) {
            SyncTargetType.ALBUM -> {
                val photos = rule.albumId?.let { mediaRepository.loadPhotos(it, limit = Int.MAX_VALUE).getOrDefault(emptyList()) }.orEmpty()
                photos.forEach { photo ->
                    val input = context.contentResolver.openInputStream(photo.uri)
                    if (input == null) {
                        errors += "无法读取：${photo.displayName}"
                        return@forEach
                    }
                    val upload = input.use { client.upload(childRemotePath(rule.remotePath, photo.displayName), it, photo.size) }
                    if (upload.isSuccess) {
                        uploads++
                        uploadedPhotos += photo
                    } else {
                        errors += upload.exceptionOrNull()?.message ?: "上传失败：${photo.displayName}"
                    }
                }
            }
            SyncTargetType.LOCAL_DIRECTORY -> {
                val treeUri = rule.localTreeUri
                if (treeUri.isNullOrBlank()) {
                    errors += "本地目录授权不存在：${rule.targetName}"
                    return PhoneMoveUploadResult(rule, SyncPlanSummary())
                }
                val localClient = LocalTreeFileClient(context, treeUri)
                localClient.listFiles().forEach { entry ->
                    val input = localClient.openInput(entry)
                    if (input == null) {
                        errors += "无法读取：${entry.relativePath}"
                        return@forEach
                    }
                    val upload = input.use { client.upload(childRemotePath(rule.remotePath, entry.relativePath), it, entry.size) }
                    if (upload.isSuccess) {
                        uploads++
                        uploadedLocalPaths += entry.relativePath
                    } else {
                        errors += upload.exceptionOrNull()?.message ?: "上传失败：${entry.relativePath}"
                    }
                }
            }
        }
        return PhoneMoveUploadResult(
            rule = rule,
            summary = SyncPlanSummary(uploads = uploads),
            uploadedPhotos = uploadedPhotos,
            uploadedLocalPaths = uploadedLocalPaths
        )
    }

    private suspend fun applyPhoneMoveLocalTrash(
        results: List<PhoneMoveUploadResult>,
        expectedByTarget: Map<String, Int>,
        errors: MutableList<String>
    ): SyncStepResult {
        var localTrash = 0
        var pendingTrashIntent: android.app.PendingIntent? = null
        var pendingTrashCount = 0
        results.groupBy { it.rule.targetId }.forEach { (targetId, targetResults) ->
            val expected = expectedByTarget[targetId] ?: targetResults.size
            if (targetResults.size < expected) return@forEach
            when (targetResults.first().rule.targetType) {
                SyncTargetType.ALBUM -> {
                    val idsToTrash = SyncMoveTrashPlanner.commonPhotoIds(
                        uploadedIdsByRule = targetResults.map { result -> result.uploadedPhotos.map { it.id }.toSet() },
                        expectedRuleCount = expected
                    )
                    val photosById = targetResults.flatMap { it.uploadedPhotos }.associateBy { it.id }
                    val photosToTrash = idsToTrash.mapNotNull { photosById[it] }
                    when (val trash = mediaRepository.createBatchTrashRequest(photosToTrash)) {
                        MediaOperationResult.Success -> localTrash += photosToTrash.size
                        is MediaOperationResult.PermissionRequired -> {
                            pendingTrashIntent = trash.pendingIntent
                            pendingTrashCount += photosToTrash.size
                            localTrash += photosToTrash.size
                        }
                        is MediaOperationResult.Failed -> errors += trash.message
                    }
                }
                SyncTargetType.LOCAL_DIRECTORY -> {
                    val treeUri = targetResults.first().rule.localTreeUri
                    if (treeUri.isNullOrBlank()) {
                        errors += "本地目录授权不存在：${targetResults.first().rule.targetName}"
                        return@forEach
                    }
                    val pathsToTrash = SyncMoveTrashPlanner.commonLocalPaths(
                        uploadedPathsByRule = targetResults.map { it.uploadedLocalPaths },
                        expectedRuleCount = expected
                    )
                    val localClient = LocalTreeFileClient(context, treeUri)
                    val currentFiles = localClient.listFiles().associateBy { it.relativePath }
                    pathsToTrash.forEach { path ->
                        val entry = currentFiles[path]
                        if (entry == null) {
                            errors += "本地文件不存在，无法移入回收站：$path"
                        } else if (localClient.moveToTrash(entry)) {
                            localTrash++
                        } else {
                            errors += "无法移入本地回收站：$path"
                        }
                    }
                }
            }
        }
        return SyncStepResult(
            summary = SyncPlanSummary(localTrash = localTrash),
            pendingTrashIntent = pendingTrashIntent,
            pendingTrashCount = pendingTrashCount
        )
    }

    private suspend fun syncRemoteToPhoneMove(
        rule: SyncRule,
        client: RemoteFileClient,
        errors: MutableList<String>
    ): SyncPlanSummary {
        var downloads = 0
        var remoteTrash = 0
        val remoteFilesResult = remoteFilesForRule(rule, client)
        if (remoteFilesResult.isFailure) {
            errors += remoteFilesResult.exceptionOrNull()?.message ?: "远程目录扫描失败：${rule.remotePath}"
            return SyncPlanSummary()
        }
        val remoteFiles = remoteFilesResult.getOrDefault(emptyList())
        when (rule.targetType) {
            SyncTargetType.ALBUM -> {
                val localPath = rule.localRelativePath ?: "Pictures/${rule.targetName}/"
                remoteFiles.forEach { remote ->
                    val download = client.download(remote.path)
                    val input = download.getOrNull()
                    if (input == null) {
                        errors += download.exceptionOrNull()?.message ?: "下载失败：${remote.path}"
                        return@forEach
                    }
                    val inserted = input.use { mediaRepository.insertImage(localPath, remote.name, it) }
                    if (inserted.isSuccess) {
                        downloads++
                        if (client.moveToTrash(remote.path).isSuccess) remoteTrash++ else errors += "无法移入远程回收目录：${remote.path}"
                    } else {
                        errors += inserted.exceptionOrNull()?.message ?: "写入手机相册失败：${remote.name}"
                    }
                }
            }
            SyncTargetType.LOCAL_DIRECTORY -> {
                val treeUri = rule.localTreeUri
                if (treeUri.isNullOrBlank()) {
                    errors += "本地目录授权不存在：${rule.targetName}"
                    return SyncPlanSummary()
                }
                val localClient = LocalTreeFileClient(context, treeUri)
                remoteFiles.forEach { remote ->
                    val download = client.download(remote.path)
                    val input = download.getOrNull()
                    if (input == null) {
                        errors += download.exceptionOrNull()?.message ?: "下载失败：${remote.path}"
                        return@forEach
                    }
                    val localName = relativeRemotePath(rule, remote.path)
                    val writtenPath = input.use { localClient.writeNewFile(localName.ifBlank { remote.name }, it) }
                    if (writtenPath != null) {
                        downloads++
                        if (client.moveToTrash(remote.path).isSuccess) remoteTrash++ else errors += "无法移入远程回收目录：${remote.path}"
                    } else {
                        errors += "写入本地目录失败：${remote.name}"
                    }
                }
            }
        }
        return SyncPlanSummary(downloads = downloads, remoteTrash = remoteTrash)
    }


    private suspend fun syncTwoWay(
        rule: SyncRule,
        client: RemoteFileClient,
        errors: MutableList<String>
    ): SyncStepResult {
        val errorsBeforeRule = errors.size
        val previous = fileStateDao.getStatesForRule(rule.id).associateBy { it.localKey ?: relativeRemotePath(rule, it.remotePath) }
        val remoteFilesResult = remoteFilesForRule(rule, client)
        if (remoteFilesResult.isFailure) {
            errors += remoteFilesResult.exceptionOrNull()?.message ?: "远程目录扫描失败：${rule.remotePath}"
            return SyncStepResult()
        }
        val remoteFiles = remoteFilesResult.getOrDefault(emptyList())
        val remoteByKey = remoteFiles.associateBy { relativeRemotePath(rule, it.path) }
        var uploads = 0
        var downloads = 0
        var localTrash = 0
        var remoteTrash = 0
        var conflicts = 0
        var pendingTrashIntent: android.app.PendingIntent? = null
        var pendingTrashCount = 0
        val nextStates = mutableListOf<SyncFileStateEntity>()

        when (rule.targetType) {
            SyncTargetType.LOCAL_DIRECTORY -> {
                val treeUri = rule.localTreeUri
                if (treeUri.isNullOrBlank()) {
                    errors += "本地目录授权不存在：${rule.targetName}"
                    return SyncStepResult()
                }
                val localClient = LocalTreeFileClient(context, treeUri)
                val localByKey = localClient.listFiles().associateBy { it.relativePath }
                val processedKeys = mutableSetOf<String>()
                previous.forEach { (oldKey, oldState) ->
                    val localOld = localByKey[oldKey]
                    val remoteOld = remoteByKey[oldKey]
                    if (localOld != null && remoteOld == null) {
                        val renamedRemote = remoteByKey.entries.firstOrNull { (newKey, remote) ->
                            newKey !in previous && newKey !in processedKeys && SyncContentMatcher.matchesSnapshot(remote.size, null, oldState.size, oldState.contentHash)
                        }
                        if (renamedRemote != null) {
                            val input = client.download(renamedRemote.value.path).getOrNull()
                            if (input == null) {
                                errors += "下载远程改名文件失败：${renamedRemote.value.path}"
                            } else {
                                val writtenPath = input.use { localClient.writeNewFile(renamedRemote.key, it) }
                                if (writtenPath != null) {
                                    downloads++
                                    if (localClient.moveToTrash(localOld)) localTrash++ else errors += "无法移入本地回收站：${localOld.relativePath}"
                                    nextStates += syncState(rule.id, writtenPath, renamedRemote.value.path, writtenPath.substringAfterLast('/'), renamedRemote.value.size, renamedRemote.value.modifiedAt)
                                    processedKeys += oldKey
                                    processedKeys += renamedRemote.key
                                    processedKeys += writtenPath
                                } else {
                                    errors += "写入远程改名文件失败：${renamedRemote.key}"
                                }
                            }
                        }
                    } else if (localOld == null && remoteOld != null) {
                        val renamedLocal = localByKey.entries.firstOrNull { (newKey, local) ->
                            newKey !in previous && newKey !in processedKeys && SyncContentMatcher.matchesSnapshot(local.size, localEntryHash(localClient, local), oldState.size, oldState.contentHash)
                        }
                        if (renamedLocal != null) {
                            val input = localClient.openInput(renamedLocal.value)
                            if (input == null) {
                                errors += "无法读取本地改名文件：${renamedLocal.value.relativePath}"
                            } else {
                                val newRemotePath = childRemotePath(rule.remotePath, renamedLocal.key)
                                val upload = input.use { client.upload(newRemotePath, it, renamedLocal.value.size) }
                                if (upload.isSuccess) {
                                    uploads++
                                    if (client.moveToTrash(remoteOld.path).isSuccess) remoteTrash++ else errors += "无法移入远程回收目录：${remoteOld.path}"
                                    nextStates += syncState(rule.id, renamedLocal.key, newRemotePath, renamedLocal.value.name, renamedLocal.value.size, renamedLocal.value.modifiedAt, localEntryHash(localClient, renamedLocal.value))
                                    processedKeys += oldKey
                                    processedKeys += renamedLocal.key
                                } else {
                                    errors += upload.exceptionOrNull()?.message ?: "上传本地改名文件失败：${renamedLocal.value.relativePath}"
                                }
                            }
                        }
                    }
                }
                val keys = (localByKey.keys + remoteByKey.keys + previous.keys).toSortedSet()
                keys.filterNot { it in processedKeys }.forEach { key ->
                    val local = localByKey[key]
                    val remote = remoteByKey[key]
                    val old = previous[key]
                    when {
                        local != null && remote == null && old == null -> {
                            val input = localClient.openInput(local)
                            if (input == null) errors += "无法读取：${local.relativePath}" else {
                                val upload = input.use { client.upload(childRemotePath(rule.remotePath, local.relativePath), it, local.size) }
                                if (upload.isSuccess) uploads++ else errors += upload.exceptionOrNull()?.message ?: "上传失败：${local.relativePath}"
                            }
                        }
                        local == null && remote != null && old == null -> {
                            val download = client.download(remote.path)
                            val input = download.getOrNull()
                            if (input == null) errors += download.exceptionOrNull()?.message ?: "下载失败：${remote.path}" else {
                                if (input.use { localClient.writeNewFile(key, it) } != null) downloads++ else errors += "写入本地目录失败：$key"
                            }
                        }
                        local != null && remote == null && old != null -> {
                            if (localClient.moveToTrash(local)) localTrash++ else errors += "无法移入本地回收站：${local.relativePath}"
                        }
                        local == null && remote != null && old != null -> {
                            if (client.moveToTrash(remote.path).isSuccess) remoteTrash++ else errors += "无法移入远程回收目录：${remote.path}"
                        }
                        local != null && remote != null -> {
                            when (SyncChangePlanner.decide(
                                targetType = rule.targetType,
                                localSize = local.size,
                                localModifiedAt = local.modifiedAt,
                                remoteSize = remote.size,
                                remoteModifiedAt = remote.modifiedAt,
                                oldSize = old?.size,
                                oldModifiedAt = old?.modifiedAt
                            )) {
                                SyncChangeDecision.DOWNLOAD_CONFLICT_COPY -> {
                                    val errorsBeforeConflict = errors.size
                                    val remoteInput = client.download(remote.path).getOrNull()
                                    if (remoteInput == null) {
                                        errors += "下载冲突副本失败：${remote.path}"
                                    } else {
                                        val remoteConflictName = SyncPathRules.conflictPath(key, "remote")
                                        val writtenPath = remoteInput.use { localClient.writeNewFile(remoteConflictName, it) }
                                        if (writtenPath != null) {
                                            downloads++
                                            nextStates += syncState(rule.id, writtenPath, remote.path, writtenPath.substringAfterLast('/'), remote.size, remote.modifiedAt)
                                        } else {
                                            errors += "写入冲突副本失败：$remoteConflictName"
                                        }
                                    }
                                    val localInput = localClient.openInput(local)
                                    if (localInput == null) {
                                        errors += "无法读取本地冲突文件：${local.relativePath}"
                                    } else {
                                        val localConflictRemotePath = childRemotePath(rule.remotePath, SyncPathRules.conflictPath(key, "local"))
                                        val upload = localInput.use { client.upload(localConflictRemotePath, it, local.size) }
                                        if (upload.isSuccess) {
                                            uploads++
                                            nextStates += syncState(rule.id, local.relativePath, localConflictRemotePath, local.name, local.size, local.modifiedAt, localEntryHash(localClient, local))
                                        } else {
                                            errors += upload.exceptionOrNull()?.message ?: "上传本地冲突副本失败：${local.relativePath}"
                                        }
                                    }
                                    if (errors.size == errorsBeforeConflict) conflicts++
                                }
                                SyncChangeDecision.UPLOAD_LOCAL -> {
                                    val input = localClient.openInput(local)
                                    if (input == null) errors += "无法读取：${local.relativePath}" else {
                                        val upload = input.use { client.upload(remote.path, it, local.size) }
                                        if (upload.isSuccess) uploads++ else errors += upload.exceptionOrNull()?.message ?: "上传失败：${local.relativePath}"
                                    }
                                }
                                SyncChangeDecision.DOWNLOAD_REMOTE, SyncChangeDecision.DOWNLOAD_REMOTE_AND_TRASH_LOCAL -> {
                                    val input = client.download(remote.path).getOrNull()
                                    if (input == null) errors += "下载失败：${remote.path}" else {
                                        if (input.use { localClient.writeFile(key, it) }) downloads++ else errors += "写入本地目录失败：$key"
                                    }
                                }
                                SyncChangeDecision.NONE -> Unit
                            }
                        }
                    }
                }
                localClient.listFiles().forEach { local ->
                    nextStates += syncState(rule.id, local.relativePath, childRemotePath(rule.remotePath, local.relativePath), local.name, local.size, local.modifiedAt, localEntryHash(localClient, local))
                }
            }
            SyncTargetType.ALBUM -> {
                val photos = rule.albumId?.let { mediaRepository.loadPhotos(it, limit = Int.MAX_VALUE).getOrDefault(emptyList()) }.orEmpty()
                val localByKey = photos.associateBy { it.displayName }
                val processedKeys = mutableSetOf<String>()
                val localTrashPhotos = mutableListOf<com.local.slidebox.data.model.PhotoItem>()
                previous.forEach { (oldKey, oldState) ->
                    val localOld = localByKey[oldKey]
                    val remoteOld = remoteByKey[oldKey]
                    if (localOld != null && remoteOld == null) {
                        val renamedRemote = remoteByKey.entries.firstOrNull { (newKey, remote) ->
                            newKey !in previous && newKey !in processedKeys && SyncContentMatcher.matchesSnapshot(remote.size, null, oldState.size, oldState.contentHash)
                        }
                        if (renamedRemote != null) {
                            val input = client.download(renamedRemote.value.path).getOrNull()
                            if (input == null) {
                                errors += "下载远程改名文件失败：${renamedRemote.value.path}"
                            } else {
                                val inserted = input.use { mediaRepository.insertImage(rule.localRelativePath ?: "Pictures/${rule.targetName}/", renamedRemote.value.name, it) }
                                val insertedPhoto = inserted.getOrNull()
                                if (insertedPhoto != null) {
                                    downloads++
                                    localTrashPhotos += localOld
                                    nextStates += syncState(rule.id, insertedPhoto.displayName, renamedRemote.value.path, insertedPhoto.displayName, insertedPhoto.size, maxOf(insertedPhoto.dateModified, renamedRemote.value.modifiedAt), photoHash(insertedPhoto))
                                    processedKeys += oldKey
                                    processedKeys += renamedRemote.key
                                    processedKeys += insertedPhoto.displayName
                                } else {
                                    errors += inserted.exceptionOrNull()?.message ?: "写入远程改名文件失败：${renamedRemote.value.name}"
                                }
                            }
                        }
                    } else if (localOld == null && remoteOld != null) {
                        val renamedLocal = localByKey.entries.firstOrNull { (newKey, local) ->
                            newKey !in previous && newKey !in processedKeys && SyncContentMatcher.matchesSnapshot(local.size, photoHash(local), oldState.size, oldState.contentHash)
                        }
                        if (renamedLocal != null) {
                            val input = context.contentResolver.openInputStream(renamedLocal.value.uri)
                            if (input == null) {
                                errors += "无法读取本地改名文件：${renamedLocal.value.displayName}"
                            } else {
                                val newRemotePath = childRemotePath(rule.remotePath, renamedLocal.key)
                                val upload = input.use { client.upload(newRemotePath, it, renamedLocal.value.size) }
                                if (upload.isSuccess) {
                                    uploads++
                                    if (client.moveToTrash(remoteOld.path).isSuccess) remoteTrash++ else errors += "无法移入远程回收目录：${remoteOld.path}"
                                    nextStates += syncState(rule.id, renamedLocal.key, newRemotePath, renamedLocal.value.displayName, renamedLocal.value.size, renamedLocal.value.dateModified, photoHash(renamedLocal.value))
                                    processedKeys += oldKey
                                    processedKeys += renamedLocal.key
                                } else {
                                    errors += upload.exceptionOrNull()?.message ?: "上传本地改名文件失败：${renamedLocal.value.displayName}"
                                }
                            }
                        }
                    }
                }
                val keys = (localByKey.keys + remoteByKey.keys + previous.keys).toSortedSet()
                keys.filterNot { it in processedKeys }.forEach { key ->
                    val local = localByKey[key]
                    val remote = remoteByKey[key]
                    val old = previous[key]
                    when {
                        local != null && remote == null && old == null -> {
                            val input = context.contentResolver.openInputStream(local.uri)
                            if (input == null) errors += "无法读取：${local.displayName}" else {
                                val remotePath = childRemotePath(rule.remotePath, local.displayName)
                                val upload = input.use { client.upload(remotePath, it, local.size) }
                                if (upload.isSuccess) {
                                    uploads++
                                    nextStates += syncState(rule.id, local.displayName, remotePath, local.displayName, local.size, local.dateModified, photoHash(local))
                                } else {
                                    errors += upload.exceptionOrNull()?.message ?: "上传失败：${local.displayName}"
                                }
                            }
                        }
                        local == null && remote != null && old == null -> {
                            val input = client.download(remote.path).getOrNull()
                            if (input == null) errors += "下载失败：${remote.path}" else {
                                val inserted = input.use { mediaRepository.insertImage(rule.localRelativePath ?: "Pictures/${rule.targetName}/", remote.name, it) }
                                val insertedPhoto = inserted.getOrNull()
                                if (insertedPhoto != null) {
                                    downloads++
                                    nextStates += syncState(rule.id, insertedPhoto.displayName, remote.path, insertedPhoto.displayName, insertedPhoto.size, maxOf(insertedPhoto.dateModified, remote.modifiedAt), photoHash(insertedPhoto))
                                } else {
                                    errors += inserted.exceptionOrNull()?.message ?: "写入手机相册失败：${remote.name}"
                                }
                            }
                        }
                        local != null && remote == null && old != null -> localTrashPhotos += local
                        local == null && remote != null && old != null -> {
                            if (client.moveToTrash(remote.path).isSuccess) remoteTrash++ else errors += "无法移入远程回收目录：${remote.path}"
                        }
                        local != null && remote != null -> {
                            when (SyncChangePlanner.decide(
                                targetType = rule.targetType,
                                localSize = local.size,
                                localModifiedAt = local.dateModified,
                                remoteSize = remote.size,
                                remoteModifiedAt = remote.modifiedAt,
                                oldSize = old?.size,
                                oldModifiedAt = old?.modifiedAt
                            )) {
                                SyncChangeDecision.DOWNLOAD_CONFLICT_COPY -> {
                                    val errorsBeforeConflict = errors.size
                                    val remoteInput = client.download(remote.path).getOrNull()
                                    if (remoteInput == null) {
                                        errors += "下载冲突副本失败：${remote.path}"
                                    } else {
                                        val remoteConflictName = SyncPathRules.conflictPath(local.displayName, "remote").substringAfterLast('/')
                                        val inserted = remoteInput.use { mediaRepository.insertImage(rule.localRelativePath ?: "Pictures/${rule.targetName}/", remoteConflictName, it) }
                                        val insertedPhoto = inserted.getOrNull()
                                        if (insertedPhoto != null) {
                                            downloads++
                                            nextStates += syncState(rule.id, insertedPhoto.displayName, remote.path, insertedPhoto.displayName, insertedPhoto.size, maxOf(insertedPhoto.dateModified, remote.modifiedAt), photoHash(insertedPhoto))
                                        } else {
                                            errors += inserted.exceptionOrNull()?.message ?: "写入冲突副本失败：$remoteConflictName"
                                        }
                                    }
                                    val localInput = context.contentResolver.openInputStream(local.uri)
                                    if (localInput == null) {
                                        errors += "无法读取本地冲突文件：${local.displayName}"
                                    } else {
                                        val localConflictRemotePath = childRemotePath(rule.remotePath, SyncPathRules.conflictPath(local.displayName, "local"))
                                        val upload = localInput.use { client.upload(localConflictRemotePath, it, local.size) }
                                        if (upload.isSuccess) {
                                            uploads++
                                            nextStates += syncState(rule.id, local.displayName, localConflictRemotePath, local.displayName, local.size, local.dateModified, photoHash(local))
                                        } else {
                                            errors += upload.exceptionOrNull()?.message ?: "上传本地冲突副本失败：${local.displayName}"
                                        }
                                    }
                                    if (errors.size == errorsBeforeConflict) conflicts++
                                }
                                SyncChangeDecision.UPLOAD_LOCAL -> {
                                    val input = context.contentResolver.openInputStream(local.uri)
                                    if (input == null) {
                                        errors += "无法读取：${local.displayName}"
                                    } else {
                                        val upload = input.use { client.upload(remote.path, it, local.size) }
                                        if (upload.isSuccess) uploads++ else errors += upload.exceptionOrNull()?.message ?: "上传失败：${local.displayName}"
                                    }
                                }
                                SyncChangeDecision.DOWNLOAD_REMOTE, SyncChangeDecision.DOWNLOAD_REMOTE_AND_TRASH_LOCAL -> {
                                    val input = client.download(remote.path).getOrNull()
                                    if (input == null) {
                                        errors += "下载失败：${remote.path}"
                                    } else {
                                        val inserted = input.use { mediaRepository.insertImage(rule.localRelativePath ?: "Pictures/${rule.targetName}/", remote.name, it) }
                                        val insertedPhoto = inserted.getOrNull()
                                        if (insertedPhoto != null) {
                                            downloads++
                                            if (rule.targetType == SyncTargetType.ALBUM) localTrashPhotos += local
                                            nextStates += syncState(rule.id, insertedPhoto.displayName, remote.path, insertedPhoto.displayName, insertedPhoto.size, maxOf(insertedPhoto.dateModified, remote.modifiedAt), photoHash(insertedPhoto))
                                        } else {
                                            errors += inserted.exceptionOrNull()?.message ?: "写入手机相册失败：${remote.name}"
                                        }
                                    }
                                }
                                SyncChangeDecision.NONE -> Unit
                            }
                            nextStates += syncState(rule.id, local.displayName, remote.path, local.displayName, local.size, maxOf(local.dateModified, remote.modifiedAt), photoHash(local))
                        }
                    }
                }
                when (val trash = mediaRepository.createBatchTrashRequest(localTrashPhotos)) {
                    MediaOperationResult.Success -> localTrash += localTrashPhotos.size
                    is MediaOperationResult.PermissionRequired -> {
                        pendingTrashIntent = trash.pendingIntent
                        pendingTrashCount = localTrashPhotos.size
                        localTrash += localTrashPhotos.size
                    }
                    is MediaOperationResult.Failed -> errors += trash.message
                }
            }
        }
        if (errors.size == errorsBeforeRule) {
            fileStateDao.clearForRule(rule.id)
            if (nextStates.isNotEmpty()) fileStateDao.upsertAll(nextStates.distinctBy { it.localKey ?: it.remotePath })
        }
        return SyncStepResult(
            summary = SyncPlanSummary(uploads = uploads, downloads = downloads, localTrash = localTrash, remoteTrash = remoteTrash, conflicts = conflicts),
            pendingTrashIntent = pendingTrashIntent,
            pendingTrashCount = pendingTrashCount
        )
    }


    private fun relativeRemotePath(rule: SyncRule, remotePath: String): String =
        SyncPathRules.relativeRemotePath(rule.remotePath, remotePath)

    private suspend fun remoteFilesForRule(rule: SyncRule, client: RemoteFileClient): Result<List<RemoteFileEntry>> =
        remoteFilesRecursive(client, rule.remotePath)

    private suspend fun remoteFilesRecursive(client: RemoteFileClient, path: String): Result<List<RemoteFileEntry>> {
        val children = client.listFiles(path)
        if (children.isFailure) return Result.failure(children.exceptionOrNull() ?: IllegalStateException("远程目录扫描失败：$path"))
        val files = mutableListOf<RemoteFileEntry>()
        children.getOrDefault(emptyList()).forEach { entry ->
            if (entry.isDirectory) {
                if (entry.name != ".slidebox_trash") {
                    val nested = remoteFilesRecursive(client, entry.path)
                    if (nested.isFailure) return Result.failure(nested.exceptionOrNull() ?: IllegalStateException("远程目录扫描失败：${entry.path}"))
                    files += nested.getOrDefault(emptyList())
                }
            } else {
                files += entry
            }
        }
        return Result.success(files)
    }

    private fun localEntryHash(localClient: LocalTreeFileClient, entry: LocalTreeFileEntry): String? = runCatching {
        localClient.openInput(entry)?.use { input -> SyncContentHasher.sha256(input) }
    }.getOrNull()

    private fun photoHash(photo: com.local.slidebox.data.model.PhotoItem): String? = runCatching {
        context.contentResolver.openInputStream(photo.uri)?.use { input -> SyncContentHasher.sha256(input) }
    }.getOrNull()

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


    private suspend fun localPreviewMap(rule: SyncRule): Map<String, LocalPreviewEntry> = when (rule.targetType) {
        SyncTargetType.ALBUM -> rule.albumId?.let { albumId ->
            mediaRepository.loadPhotos(albumId, limit = Int.MAX_VALUE).getOrDefault(emptyList()).associate { photo ->
                photo.displayName to LocalPreviewEntry(photo.displayName, photo.size, photo.dateModified)
            }
        } ?: emptyMap()
        SyncTargetType.LOCAL_DIRECTORY -> rule.localTreeUri?.let { treeUri ->
            LocalTreeFileClient(context, treeUri).listFiles().associate { entry ->
                entry.relativePath to LocalPreviewEntry(entry.relativePath, entry.size, entry.modifiedAt)
            }
        } ?: emptyMap()
    }

    private suspend fun localItemCount(rule: SyncRule): Int = when (rule.targetType) {
        SyncTargetType.ALBUM -> rule.albumId?.let { mediaRepository.loadPhotos(it, limit = Int.MAX_VALUE).getOrDefault(emptyList()).size } ?: 0
        SyncTargetType.LOCAL_DIRECTORY -> rule.localTreeUri?.let { LocalTreeFileClient(context, it).listFiles().size } ?: 0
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

    private fun validateAccountDraft(draft: SyncAccountDraft): String? = when {
        draft.name.isBlank() -> "账号名称不能为空"
        draft.host.isBlank() -> "服务器地址不能为空"
        draft.port <= 0 -> "端口不正确"
        draft.username.isBlank() -> "用户名不能为空"
        draft.protocol == SyncProtocol.SMB && draft.share.isNullOrBlank() -> "SMB 共享名不能为空"
        else -> null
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

private data class LocalPreviewEntry(
    val key: String,
    val size: Long,
    val modifiedAt: Long
)

private data class SyncStepResult(
    val summary: SyncPlanSummary = SyncPlanSummary(),
    val pendingTrashIntent: android.app.PendingIntent? = null,
    val pendingTrashCount: Int = 0
)

private data class PhoneMoveUploadResult(
    val rule: SyncRule,
    val summary: SyncPlanSummary,
    val uploadedPhotos: List<PhotoItem> = emptyList(),
    val uploadedLocalPaths: Set<String> = emptySet()
)

data class SyncSettingsSnapshot(
    val accounts: List<SyncAccount> = emptyList(),
    val targets: List<SyncTarget> = emptyList(),
    val rules: List<SyncRule> = emptyList()
)
