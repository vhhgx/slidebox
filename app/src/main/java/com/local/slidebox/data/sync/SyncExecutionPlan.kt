package com.local.slidebox.data.sync

import com.local.slidebox.data.sync.remote.hasUnsafeRemotePathSegments
import com.local.slidebox.data.sync.remote.normalizeRemotePath
import java.util.UUID

enum class SyncOperationType {
    UPLOAD_LOCAL_TO_REMOTE,
    DOWNLOAD_REMOTE_TO_LOCAL,
    TRASH_LOCAL,
    TRASH_REMOTE,
    WRITE_SNAPSHOT,
    CONFLICT_COPY
}

enum class SyncRiskType {
    COPY,
    SOURCE_TRASH,
    SNAPSHOT,
    CONFLICT
}

fun SyncOperationType.displayLabel(): String = when (this) {
    SyncOperationType.UPLOAD_LOCAL_TO_REMOTE -> "上传"
    SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL -> "下载"
    SyncOperationType.TRASH_LOCAL -> "本地回收"
    SyncOperationType.TRASH_REMOTE -> "远程回收"
    SyncOperationType.WRITE_SNAPSHOT -> "写入快照"
    SyncOperationType.CONFLICT_COPY -> "冲突副本"
}

data class SyncOperation(
    val id: String = UUID.randomUUID().toString(),
    val type: SyncOperationType,
    val riskType: SyncRiskType,
    val ruleId: String,
    val accountId: String,
    val accountName: String? = null,
    val targetId: String,
    val targetName: String,
    val sourcePath: String?,
    val destinationPath: String?,
    val displayName: String,
    val size: Long,
    val sourceModifiedAt: Long? = null,
    val prerequisiteOperationIds: Set<String> = emptySet(),
    val destinationSize: Long? = null,
    val destinationModifiedAt: Long? = null,
    val conflictPath: String? = null,
    val replacedAlbumKey: String? = null,
    val matchingRemoteHash: String? = null,
    val previewUri: String? = null
)

data class SyncSkipItem(val ruleId: String, val path: String, val size: Long, val reason: String)

/**
 * MediaStore identity from the original outbound album scan, including skipped photos.
 * Used only in memory while a preview is open. A reused filename must not inherit approval.
 */
data class ReviewedAlbum(val idsByName: Map<String, Long>, val selectedOnly: Boolean = false) {
    internal fun matches(current: Map<String, Long>): Boolean =
        idsByName.all { (name, id) -> current[name] == id }
}

data class SyncExecutionPlan(
    val operations: List<SyncOperation> = emptyList(),
    val warnings: List<String> = emptyList(),
    val errors: List<SyncPlanError> = emptyList(),
    val ruleModesById: Map<String, SyncMode> = emptyMap(),
    val protectedItemCount: Int = 0,
    val protectedItemCountsByRule: Map<String, Int> = emptyMap(),
    val skippedFiles: List<SyncSkipItem> = emptyList(),
    val ignoredTwoWayKeys: Map<String, Set<String>> = emptyMap(),
    val oneWayConflicts: List<SyncConflictItem> = emptyList(),
    val screenshotsToReview: Int = 0,
    val reviewedAlbums: Map<String, ReviewedAlbum> = emptyMap(),
    val deferredPhotos: Int = 0
) {
    val summary: SyncPlanSummary = SyncPlanSummarizer.fromOperations(operations).let {
        it.copy(skipped = skippedFiles.size, conflicts = it.conflicts + oneWayConflicts.size)
    }
}

enum class SyncOperationStatus {
    SUCCESS,
    FAILED,
    SKIPPED,
    CANCELLED,
    PENDING_AUTHORIZATION
}

data class SyncOperationResult(
    val operation: SyncOperation,
    val status: SyncOperationStatus,
    val message: String? = null,
    val verifiedDestinationTime: Long? = null
)

data class SyncPlanError(
    val accountId: String?,
    val targetId: String?,
    val ruleId: String?,
    val operationType: SyncOperationType?,
    val fileName: String?,
    val message: String,
    val accountName: String? = null,
    val targetName: String? = null
) {
    fun format(): String {
        val context = listOfNotNull(
            targetName?.takeIf { it.isNotBlank() } ?: targetId?.takeIf { it.isNotBlank() },
            accountName?.takeIf { it.isNotBlank() } ?: accountId?.takeIf { it.isNotBlank() }
        ).joinToString(" · ").takeIf { it.isNotBlank() }
        val parts = listOfNotNull(context, fileName, operationType?.displayLabel(), message)
        return parts.joinToString("：")
    }
}

object SyncPlanSummarizer {
    fun fromOperations(operations: List<SyncOperation>): SyncPlanSummary {
        var uploads = 0
        var downloads = 0
        var localTrash = 0
        var remoteTrash = 0
        var conflicts = 0
        operations.forEach { operation ->
            when (operation.type) {
                SyncOperationType.UPLOAD_LOCAL_TO_REMOTE -> if (operation.matchingRemoteHash == null) uploads++
                SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL -> downloads++
                SyncOperationType.TRASH_LOCAL -> localTrash++
                SyncOperationType.TRASH_REMOTE -> remoteTrash++
                SyncOperationType.CONFLICT_COPY -> conflicts++
                SyncOperationType.WRITE_SNAPSHOT -> Unit
            }
        }
        return SyncPlanSummary(
            uploads = uploads,
            downloads = downloads,
            localTrash = localTrash,
            remoteTrash = remoteTrash,
            conflicts = conflicts
        )
    }
}

object SyncOperationExecutor {
    fun canRun(
        operation: SyncOperation,
        resultsById: Map<String, SyncOperationResult>,
        expectedOperationsById: Map<String, SyncOperation>? = null
    ): Boolean =
        operation.prerequisiteOperationIds.all { prerequisiteId ->
            val result = resultsById[prerequisiteId]
            result?.status == SyncOperationStatus.SUCCESS &&
                (expectedOperationsById == null || result.operation == expectedOperationsById[prerequisiteId])
        }

    fun skipBecausePrerequisiteFailed(operation: SyncOperation): SyncOperationResult =
        SyncOperationResult(
            operation = operation,
            status = SyncOperationStatus.SKIPPED,
            message = "前置操作未成功，已跳过"
        )

    fun skipBlockedByPrerequisites(
        operations: List<SyncOperation>,
        existingResults: List<SyncOperationResult>,
        expectedOperationsById: Map<String, SyncOperation>? = null
    ): List<SyncOperationResult> {
        val resultsById = existingResults.associateBy { it.operation.id }
        return operations
            .filterNot { canRun(it, resultsById, expectedOperationsById) }
            .map { skipBecausePrerequisiteFailed(it) }
    }

    fun skipUnfinishedBecauseCancelled(
        plan: SyncExecutionPlan,
        existingResults: List<SyncOperationResult>
    ): List<SyncOperationResult> {
        return plan.operations
            .filterNot { operation -> existingResults.hasResultFor(operation) }
            .map { operation ->
                SyncOperationResult(
                    operation = operation,
                    status = SyncOperationStatus.SKIPPED,
                    message = "同步已取消，未执行"
                )
            }
    }

    fun skipUnfinishedBecauseFailed(
        plan: SyncExecutionPlan,
        existingResults: List<SyncOperationResult>
    ): List<SyncOperationResult> {
        return plan.operations
            .filterNot { operation -> existingResults.hasResultFor(operation) }
            .map { operation ->
                SyncOperationResult(
                    operation = operation,
                    status = SyncOperationStatus.SKIPPED,
                    message = "同步失败，未执行"
                )
            }
    }

    fun cancel(operation: SyncOperation): SyncOperationResult =
        SyncOperationResult(
            operation = operation,
            status = SyncOperationStatus.CANCELLED,
            message = "同步已取消"
        )

    fun summarizeSuccessful(results: List<SyncOperationResult>): SyncPlanSummary =
        SyncPlanSummarizer.fromOperations(
            results
                .filter { it.status == SyncOperationStatus.SUCCESS }
                .distinctBy { it.operation }
                .map { it.operation }
        )

    fun errors(results: List<SyncOperationResult>): List<String> =
        results
            .filter { it.status.isProblem() }
            .map { it.formatError() }

    private fun List<SyncOperationResult>.hasResultFor(operation: SyncOperation): Boolean =
        any { it.operation == operation }

    fun SyncOperationResult.formatError(): String {
        val context = listOfNotNull(
            operation.targetName.takeIf { it.isNotBlank() },
            operation.accountName?.takeIf { it.isNotBlank() } ?: operation.accountId.takeIf { it.isNotBlank() }
        ).joinToString(" · ").takeIf { it.isNotBlank() }
        val file = operation.displayName.takeIf { it.isNotBlank() }
        return listOfNotNull(context, file, operation.type.displayLabel(), message).joinToString("：")
    }
}

fun SyncOperationStatus.isProblem(): Boolean = when (this) {
    SyncOperationStatus.FAILED,
    SyncOperationStatus.CANCELLED,
    SyncOperationStatus.PENDING_AUTHORIZATION -> true
    SyncOperationStatus.SUCCESS,
    SyncOperationStatus.SKIPPED -> false
}

object SyncOperationResultMerger {
    fun addOrReplace(
        results: MutableList<SyncOperationResult>,
        result: SyncOperationResult
    ): Boolean {
        val existingIndex = results.indexOfFirst { it.operation == result.operation }
        if (existingIndex == -1) {
            results += result
            return true
        }
        val existing = results[existingIndex]
        if (existing.status == SyncOperationStatus.SKIPPED && result.status != SyncOperationStatus.SKIPPED) {
            results[existingIndex] = result
            return true
        }
        return false
    }
}

data class SyncSourceTrashDecision(
    val canTrash: Boolean,
    val operationResult: SyncOperationResult? = null,
    val errorMessage: String? = null
)

object SyncSourceTrashGate {
    fun evaluate(
        operation: SyncOperation?,
        resultsById: Map<String, SyncOperationResult>,
        cancelled: Boolean,
        missingPlanMessage: String,
        expectedOperationsById: Map<String, SyncOperation>? = null
    ): SyncSourceTrashDecision {
        if (operation == null) {
            return SyncSourceTrashDecision(canTrash = false, errorMessage = missingPlanMessage)
        }
        if (cancelled) {
            return SyncSourceTrashDecision(canTrash = false)
        }
        if (!SyncOperationExecutor.canRun(operation, resultsById, expectedOperationsById)) {
            return SyncSourceTrashDecision(
                canTrash = false,
                operationResult = SyncOperationExecutor.skipBecausePrerequisiteFailed(operation)
            )
        }
        return SyncSourceTrashDecision(canTrash = true)
    }
}

data class SyncSourceTrashBatchDecision<T>(
    val runnableItems: List<T>,
    val skippedResults: List<SyncOperationResult>,
    val missingPlanMessages: List<String>
) {
    val hasRunnableItems: Boolean = runnableItems.isNotEmpty()
}

object SyncSourceTrashBatchGate {
    fun <T> evaluate(
        items: List<T>,
        operationForItem: (T) -> SyncOperation?,
        existingResults: List<SyncOperationResult>,
        missingPlanMessage: (T) -> String,
        cancelled: Boolean = false,
        expectedOperationsById: Map<String, SyncOperation>? = null
    ): SyncSourceTrashBatchDecision<T> {
        if (cancelled) {
            return SyncSourceTrashBatchDecision(
                runnableItems = emptyList(),
                skippedResults = emptyList(),
                missingPlanMessages = emptyList()
            )
        }
        val resultsById = existingResults.associateBy { it.operation.id }
        val missingPlanMessages = mutableListOf<String>()
        val skippedResults = mutableListOf<SyncOperationResult>()
        val runnableItems = items.mapNotNull { item ->
            val operation = operationForItem(item)
            when {
                operation == null -> {
                    missingPlanMessages += missingPlanMessage(item)
                    null
                }
                SyncOperationExecutor.canRun(operation, resultsById, expectedOperationsById) -> item
                else -> {
                    skippedResults += SyncOperationExecutor.skipBecausePrerequisiteFailed(operation)
                    null
                }
            }
        }
        return SyncSourceTrashBatchDecision(
            runnableItems = runnableItems,
            skippedResults = skippedResults,
            missingPlanMessages = missingPlanMessages
        )
    }
}

object SyncOperationMatcher {
    fun find(
        operations: List<SyncOperation>,
        ruleId: String,
        targetId: String?,
        type: SyncOperationType,
        sourcePath: String?,
        destinationPath: String?
    ): SyncOperation? {
        if (type.requiresDestinationForMatch() && destinationPath == null) return null
        val scopedOperations = operations.filter { operation ->
            operation.ruleId == ruleId &&
                (targetId == null || operation.targetId == targetId) &&
                operation.type == type &&
                (sourcePath == null || operation.sourcePath == sourcePath)
        }
        return scopedOperations.firstOrNull { operation ->
            destinationPath == null || operation.destinationPath == destinationPath
        } ?: scopedOperations.singleOrNull { operation ->
            type == SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL &&
                sourcePath != null &&
                operation.sourcePath == sourcePath &&
                operation.destinationPath != null &&
                destinationPath != null &&
                SyncPathRules.isUniquePathVariant(operation.destinationPath, destinationPath)
        }
    }

    private fun SyncOperationType.requiresDestinationForMatch(): Boolean = when (this) {
        SyncOperationType.UPLOAD_LOCAL_TO_REMOTE,
        SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL -> true
        SyncOperationType.TRASH_LOCAL,
        SyncOperationType.TRASH_REMOTE,
        SyncOperationType.WRITE_SNAPSHOT,
        SyncOperationType.CONFLICT_COPY -> false
    }
}

object SyncPlanSafety {
    fun unsupportedLocalMediaTrashErrors(
        operations: List<SyncOperation>,
        ruleById: Map<String, SyncRule>,
        supportsRecoverableLocalMediaTrash: Boolean
    ): List<SyncPlanError> {
        if (supportsRecoverableLocalMediaTrash) return emptyList()
        return operations.mapNotNull { operation ->
            val rule = ruleById[operation.ruleId] ?: return@mapNotNull null
            if (operation.type != SyncOperationType.TRASH_LOCAL || rule.targetType != SyncTargetType.ALBUM) {
                return@mapNotNull null
            }
            SyncPlanError(
                accountId = operation.accountId,
                targetId = operation.targetId,
                ruleId = operation.ruleId,
                operationType = operation.type,
                fileName = operation.displayName,
                message = "Android 10 不支持可恢复的相册同步回收，已阻止本次同步",
                accountName = operation.accountName,
                targetName = operation.targetName
            )
        }
    }

    fun duplicateOperationIdErrors(operations: List<SyncOperation>): List<SyncPlanError> =
        operations
            .groupBy { it.id }
            .filterValues { it.size > 1 }
            .values
            .flatten()
            .map { operation ->
                SyncPlanError(
                    accountId = operation.accountId,
                    targetId = operation.targetId,
                    ruleId = operation.ruleId,
                    operationType = operation.type,
                    fileName = operation.displayName,
                    message = "同步计划包含重复操作编号",
                    accountName = operation.accountName,
                    targetName = operation.targetName
                )
            }

    fun duplicateCopyDestinationErrors(operations: List<SyncOperation>): List<SyncPlanError> =
        operations
            .filter { it.type == SyncOperationType.UPLOAD_LOCAL_TO_REMOTE || it.type == SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL }
            .mapNotNull { operation ->
                val destinationPath = operation.destinationPath ?: return@mapNotNull null
                val key = when (operation.type) {
                    SyncOperationType.UPLOAD_LOCAL_TO_REMOTE ->
                        "remote:${operation.accountId}:${normalizeRemotePath(destinationPath)}"
                    SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL ->
                        "local:${operation.targetId}:${SyncPathRules.normalizeRelativePath(destinationPath)}"
                    SyncOperationType.TRASH_LOCAL,
                    SyncOperationType.TRASH_REMOTE,
                    SyncOperationType.WRITE_SNAPSHOT,
                    SyncOperationType.CONFLICT_COPY -> return@mapNotNull null
                }
                key to operation
            }
            .groupBy({ it.first }, { it.second })
            .filterValues { it.size > 1 }
            .values
            .flatten()
            .map { operation ->
                SyncPlanError(
                    accountId = operation.accountId,
                    targetId = operation.targetId,
                    ruleId = operation.ruleId,
                    operationType = operation.type,
                    fileName = operation.destinationPath ?: operation.displayName,
                    message = "复制操作目标路径重复",
                    accountName = operation.accountName,
                    targetName = operation.targetName
                )
            }

    fun localPathOperationErrors(operations: List<SyncOperation>): List<SyncPlanError> =
        operations.mapNotNull { operation ->
            val localPath = localFileOperationPath(operation) ?: return@mapNotNull null
            val message = when {
                SyncPathRules.hasUnsafeRelativePathSegments(localPath) ->
                    "本地操作路径不能包含 . 或 .. 相对路径段"
                SyncPathRules.isLocalTrashPath(localPath) ->
                    "本地操作路径不能位于 .slidebox_trash 回收目录"
                SyncPathRules.isLocalInternalPath(localPath) ->
                    "本地操作路径不能使用 Slidebox 内部临时文件名"
                else -> null
            } ?: return@mapNotNull null
            SyncPlanError(
                accountId = operation.accountId,
                targetId = operation.targetId,
                ruleId = operation.ruleId,
                operationType = operation.type,
                fileName = localPath,
                message = message,
                accountName = operation.accountName,
                targetName = operation.targetName
            )
        }

    fun ruleUnsafeRemotePathErrors(rules: List<SyncRule>): List<SyncPlanError> =
        rules
            .filter { hasUnsafeRemotePathSegments(it.remotePath) }
            .map { rule ->
                SyncPlanError(
                    accountId = rule.accountId,
                    targetId = rule.targetId,
                    ruleId = rule.id,
                    operationType = null,
                    fileName = rule.remotePath,
                    message = "远程路径不能包含 . 或 .. 相对路径段",
                    targetName = rule.targetName
                )
            }

    fun ruleRemoteTrashPathErrors(rules: List<SyncRule>): List<SyncPlanError> =
        rules
            .filter { RemoteTrashPath.isTrashPath(it.remotePath) }
            .map { rule ->
                SyncPlanError(
                    accountId = rule.accountId,
                    targetId = rule.targetId,
                    ruleId = rule.id,
                    operationType = null,
                    fileName = rule.remotePath,
                    message = "远程路径不能位于 .slidebox_trash 回收目录",
                    targetName = rule.targetName
                )
            }

    fun remoteTrashPathOperationErrors(operations: List<SyncOperation>): List<SyncPlanError> =
        operations.mapNotNull { operation ->
            val remotePath = when (operation.type) {
                SyncOperationType.UPLOAD_LOCAL_TO_REMOTE -> operation.destinationPath
                SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL,
                SyncOperationType.TRASH_REMOTE -> operation.sourcePath
                SyncOperationType.TRASH_LOCAL,
                SyncOperationType.WRITE_SNAPSHOT,
                SyncOperationType.CONFLICT_COPY -> null
            }
            if (remotePath == null || !RemoteTrashPath.isTrashPath(remotePath)) {
                null
            } else {
                SyncPlanError(
                    accountId = operation.accountId,
                    targetId = operation.targetId,
                    ruleId = operation.ruleId,
                    operationType = operation.type,
                    fileName = operation.displayName,
                    message = "远程操作路径不能位于 .slidebox_trash 回收目录",
                    accountName = operation.accountName,
                    targetName = operation.targetName
                )
            }
        }

    fun remoteUnsafePathOperationErrors(operations: List<SyncOperation>): List<SyncPlanError> =
        operations.mapNotNull { operation ->
            val remotePath = remoteFileOperationPath(operation)
            if (remotePath == null || !hasUnsafeRemotePathSegments(remotePath)) {
                null
            } else {
                SyncPlanError(
                    accountId = operation.accountId,
                    targetId = operation.targetId,
                    ruleId = operation.ruleId,
                    operationType = operation.type,
                    fileName = operation.displayName,
                    message = "远程操作路径不能包含 . 或 .. 相对路径段",
                    accountName = operation.accountName,
                    targetName = operation.targetName
                )
            }
        }

    fun remoteFilePathOperationErrors(operations: List<SyncOperation>): List<SyncPlanError> =
        operations.mapNotNull { operation ->
            val remotePath = remoteFileOperationPath(operation)
            if (remotePath == null || hasUnsafeRemotePathSegments(remotePath) || hasRemoteFileName(remotePath)) {
                null
            } else {
                SyncPlanError(
                    accountId = operation.accountId,
                    targetId = operation.targetId,
                    ruleId = operation.ruleId,
                    operationType = operation.type,
                    fileName = operation.displayName,
                    message = "远程文件操作路径缺少文件名",
                    accountName = operation.accountName,
                    targetName = operation.targetName
                )
            }
        }

    private fun remoteFileOperationPath(operation: SyncOperation): String? = when (operation.type) {
        SyncOperationType.UPLOAD_LOCAL_TO_REMOTE -> operation.destinationPath
        SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL,
        SyncOperationType.TRASH_REMOTE -> operation.sourcePath
        SyncOperationType.TRASH_LOCAL,
        SyncOperationType.WRITE_SNAPSHOT,
        SyncOperationType.CONFLICT_COPY -> null
    }

    private fun localFileOperationPath(operation: SyncOperation): String? = when (operation.type) {
        SyncOperationType.UPLOAD_LOCAL_TO_REMOTE,
        SyncOperationType.TRASH_LOCAL,
        SyncOperationType.CONFLICT_COPY -> operation.sourcePath
        SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL -> operation.destinationPath
        SyncOperationType.TRASH_REMOTE,
        SyncOperationType.WRITE_SNAPSHOT -> null
    }

    private fun hasRemoteFileName(path: String): Boolean {
        val normalized = normalizeRemotePath(path)
        return normalized != "/" && normalized.substringAfterLast('/').isNotBlank()
    }

    fun singleDirectionTrashPrerequisiteErrors(
        operations: List<SyncOperation>,
        ruleById: Map<String, SyncRule>
    ): List<SyncPlanError> {
        val operationsById = operations.associateBy { it.id }
        return operations.mapNotNull { operation ->
            val rule = ruleById[operation.ruleId] ?: return@mapNotNull null
            val expectedPrerequisiteType = when {
                rule.mode == SyncMode.PHONE_TO_REMOTE_MOVE && operation.type == SyncOperationType.TRASH_LOCAL ->
                    SyncOperationType.UPLOAD_LOCAL_TO_REMOTE
                rule.mode == SyncMode.REMOTE_TO_PHONE_MOVE && operation.type == SyncOperationType.TRASH_REMOTE ->
                    SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL
                else -> return@mapNotNull null
            }
            val prerequisiteOperations = operation.prerequisiteOperationIds.mapNotNull { operationsById[it] }
            val hasValidPrerequisite = operation.prerequisiteOperationIds.isNotEmpty() &&
                prerequisiteOperations.size == operation.prerequisiteOperationIds.size &&
                prerequisiteOperations.all { prerequisite ->
                    prerequisite.type == expectedPrerequisiteType &&
                        prerequisite.sourcePath == operation.sourcePath &&
                        prerequisite.targetId == operation.targetId &&
                        (
                            rule.mode == SyncMode.PHONE_TO_REMOTE_MOVE ||
                                prerequisite.ruleId == operation.ruleId
                            )
                }
            if (hasValidPrerequisite) {
                null
            } else {
                SyncPlanError(
                    accountId = operation.accountId,
                    targetId = operation.targetId,
                    ruleId = operation.ruleId,
                    operationType = operation.type,
                    fileName = operation.displayName,
                    message = "源端回收缺少成功复制前置条件",
                    accountName = operation.accountName,
                    targetName = operation.targetName
                )
            }
        }
    }

    fun localTrashOperationsAfterAllUploads(
        uploadOperationsByRule: Map<String, List<SyncOperation>>,
        ruleById: Map<String, SyncRule>
    ): List<SyncOperation> {
        val rulesByTarget = ruleById.values
            .filter { it.mode == SyncMode.PHONE_TO_REMOTE_MOVE }
            .groupBy { it.targetId }
        return rulesByTarget.flatMap { (_, targetRules) ->
            if (targetRules.isEmpty()) return@flatMap emptyList()
            val uploadsByLocalKey = targetRules.map { rule ->
                uploadOperationsByRule[rule.id].orEmpty().associateBy { it.sourcePath }
            }
            val commonKeys = uploadsByLocalKey
                .map { it.keys }
                .reduceOrNull { acc, keys -> acc intersect keys }
                .orEmpty()
                .filterNotNull()
            commonKeys.mapNotNull { localKey ->
                val prerequisites = uploadsByLocalKey.mapNotNull { it[localKey]?.id }.toSet()
                val firstUpload = uploadsByLocalKey.firstNotNullOfOrNull { it[localKey] }
                if (firstUpload == null || prerequisites.size != targetRules.size) {
                    null
                } else {
                    firstUpload.copy(
                        id = UUID.randomUUID().toString(),
                        type = SyncOperationType.TRASH_LOCAL,
                        riskType = SyncRiskType.SOURCE_TRASH,
                        destinationPath = null,
                        matchingRemoteHash = null,
                        destinationSize = null,
                        destinationModifiedAt = null,
                        prerequisiteOperationIds = prerequisites
                    )
                }
            }
        }
    }
}
