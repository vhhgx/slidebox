package com.local.slidebox.data.sync

import com.local.slidebox.data.sync.remote.RemoteFileClient
import com.local.slidebox.data.sync.remote.hasUnsafeRemotePathSegments
import com.local.slidebox.data.sync.remote.remoteFilePathSafetyError
import com.local.slidebox.data.sync.remote.remotePathSafetyError
import kotlinx.coroutines.CancellationException

data class SyncRetryVerification(
    val retryOperationId: String,
    val prerequisiteOperationId: String,
    val sourcePath: String?,
    val destinationPath: String?,
    val size: Long,
    val operationType: SyncOperationType
)

enum class SyncRetryVerificationStatus {
    PASSED,
    FAILED,
    NEEDS_LOCAL_VERIFICATION
}

data class SyncRetryVerificationResult(
    val requirement: SyncRetryVerification,
    val status: SyncRetryVerificationStatus,
    val message: String
)

data class SyncRetryPreflightResult(
    val results: List<SyncRetryVerificationResult>
) {
    val canRun: Boolean = results.all { it.status == SyncRetryVerificationStatus.PASSED }
    val blockedRetryOperationIds: Set<String> = results
        .filter { it.status != SyncRetryVerificationStatus.PASSED }
        .map { it.requirement.retryOperationId }
        .toSet()
}

data class SyncRetryPlan(
    val operations: List<SyncOperation>,
    val verificationRequirements: List<SyncRetryVerification> = emptyList(),
    val warnings: List<String> = emptyList()
) {
    val summary: SyncPlanSummary = SyncPlanSummarizer.fromOperations(operations)
}

data class SyncRetryRunFinalization(
    val audit: SyncRunAudit,
    val operationResults: List<SyncOperationResult>
)

fun SyncRetryPlan.hasFeedback(): Boolean =
    operations.isNotEmpty() || warnings.isNotEmpty()

fun SyncRetryPlan.isReadyToExecute(): Boolean =
    operations.isNotEmpty() &&
        verificationRequirements.isEmpty() &&
        operations.hasUniqueIds() &&
        SyncPlanSafety.duplicateCopyDestinationErrors(operations).isEmpty()

object SyncRetryExecutionPlanner {
    fun readinessErrors(retryPlan: SyncRetryPlan): List<String> = buildList {
        if (retryPlan.operations.isEmpty()) add("没有可执行的重试项目")
        if (retryPlan.verificationRequirements.isNotEmpty()) add("重试计划尚未通过预检")
        if (!retryPlan.operations.hasUniqueIds()) add("重试计划包含重复操作编号，未执行")
        if (SyncPlanSafety.duplicateCopyDestinationErrors(retryPlan.operations).isNotEmpty()) {
            add("重试计划包含重复复制目标路径，未执行")
        }
    }

    fun nextRunnableOperations(
        retryPlan: SyncRetryPlan,
        operationResults: List<SyncOperationResult>
    ): List<SyncOperation> {
        if (!retryPlan.isReadyToExecute()) return emptyList()
        val resultsById = operationResults.associateBy { it.operation.id }
        val operationsById = retryPlan.operations.associateBy { it.id }
        return retryPlan.operations
            .filterNot { operation -> operationResults.hasResultFor(operation) }
            .filter { operation -> SyncOperationExecutor.canRun(operation, resultsById, operationsById) }
    }

    fun skippedByFailedPrerequisites(
        retryPlan: SyncRetryPlan,
        operationResults: List<SyncOperationResult>
    ): List<SyncOperationResult> {
        if (!retryPlan.isReadyToExecute()) return emptyList()
        val operationsById = retryPlan.operations.associateBy { it.id }
        return retryPlan.operations
            .filterNot { operation -> operationResults.hasResultFor(operation) }
            .filter { operation ->
                operation.prerequisiteOperationIds.any { prerequisiteId ->
                    val expectedPrerequisite = operationsById[prerequisiteId]
                    val result = operationResults.firstOrNull { it.operation == expectedPrerequisite }
                    result?.status?.let { it != SyncOperationStatus.SUCCESS } == true
                }
            }
            .map { SyncOperationExecutor.skipBecausePrerequisiteFailed(it) }
    }

    private fun List<SyncOperationResult>.hasResultFor(operation: SyncOperation): Boolean =
        any { it.operation == operation }
}

object SyncRetryRuleHealthGate {
    fun blockingErrors(
        retryPlan: SyncRetryPlan,
        rules: List<SyncRule>,
        accountName: (String) -> String? = { null },
        hasPersistedLocalTreePermission: (String?) -> Boolean = { true }
    ): List<String> {
        val rulesById = rules.associateBy { it.id }
        return retryPlan.operations
            .map { it.ruleId }
            .distinct()
            .mapNotNull { ruleId -> rulesById[ruleId] }
            .flatMap { rule ->
                SyncRuleHealthChecker.check(
                    rule = rule,
                    accountName = accountName(rule.accountId),
                    hasPersistedLocalTreePermission = hasPersistedLocalTreePermission(rule.localTreeUri)
                ).errors.map { it.format() }
            }
            .distinct()
    }
}

private fun List<SyncOperation>.hasUniqueIds(): Boolean =
    map { it.id }.toSet().size == size

object SyncRetryRunFinalizer {
    fun finalize(
        retryPlan: SyncRetryPlan,
        operationResults: List<SyncOperationResult>,
        directErrors: List<String> = emptyList(),
        cancelled: Boolean = false,
        logError: String? = null
    ): SyncRetryRunFinalization {
        val retryOperations = retryPlan.operations.toSet()
        val completedResults = operationResults
            .filter { it.operation in retryOperations }
            .toMutableList()
        val readinessErrors = SyncRetryExecutionPlanner.readinessErrors(retryPlan)
        val plan = SyncExecutionPlan(operations = retryPlan.operations)

        when {
            readinessErrors.isNotEmpty() -> {
                retryPlan.operations.map { operation ->
                    SyncOperationResult(
                        operation = operation,
                        status = SyncOperationStatus.SKIPPED,
                        message = "重试计划不可执行，未执行"
                    )
                }
            }
            cancelled -> SyncOperationExecutor.skipUnfinishedBecauseCancelled(plan, completedResults)
            else -> {
                val skippedByPrerequisites = SyncRetryExecutionPlanner.skippedByFailedPrerequisites(
                    retryPlan = retryPlan,
                    operationResults = completedResults
                )
                skippedByPrerequisites.forEach { result ->
                    SyncOperationResultMerger.addOrReplace(completedResults, result)
                }
                if (
                    directErrors.isNotEmpty() ||
                    completedResults.any { it.status != SyncOperationStatus.SUCCESS } ||
                    retryPlan.operations.any { operation -> completedResults.none { it.operation == operation } }
                ) {
                    SyncOperationExecutor.skipUnfinishedBecauseFailed(plan, completedResults)
                } else {
                    emptyList()
                }
            }
        }.forEach { result ->
            SyncOperationResultMerger.addOrReplace(completedResults, result)
        }

        val audit = SyncRunFinalizer.finalize(
            operationResults = completedResults,
            directErrors = readinessErrors + directErrors,
            fallbackSummary = SyncPlanSummary(),
            cancelled = cancelled,
            logError = logError
        )
        return SyncRetryRunFinalization(
            audit = audit,
            operationResults = completedResults
        )
    }
}

object SyncRetryPlanner {
    fun fromPreviousRun(
        plan: SyncExecutionPlan,
        operationResults: List<SyncOperationResult>
    ): SyncRetryPlan {
        val operationsById = plan.operations.associateBy { it.id }
        val resultByOperationId = resultByPlannedOperationId(
            operationsById = operationsById,
            operationResults = operationResults
        )
        val selected = linkedMapOf<String, SyncOperation>()
        val verificationRequirements = mutableListOf<SyncRetryVerification>()
        val warnings = mutableListOf<String>()

        plan.operations.forEach { operation ->
            if (!shouldRetry(operation, plan.operations, resultByOperationId)) return@forEach
            addWithUnfinishedPrerequisites(
                operation = operation,
                operationsById = operationsById,
                resultByOperationId = resultByOperationId,
                ruleMode = plan.ruleModesById[operation.ruleId],
                selected = selected,
                verificationRequirements = verificationRequirements,
                warnings = warnings
            )
        }

        val selectedOperations = selected.values.toList()
        val blockedUnsafeRemotePathIds = selectedOperations
            .filter { usesUnsafeRemotePath(it) }
            .map { it.id }
            .toSet()
        val remainingIds = remainingOperationIds(
            operations = selectedOperations,
            blockedIds = blockedUnsafeRemotePathIds
        )
        val filteredOperations = selectedOperations.filter { it.id in remainingIds }
        val filteredVerificationRequirements = verificationRequirements.distinct().filter {
            it.retryOperationId in remainingIds
        }
        val unsafeRemotePathWarnings = selectedOperations
            .filter { it.id in blockedUnsafeRemotePathIds }
            .map { unsafeRemotePathWarning(it) }

        return SyncRetryPlan(
            operations = filteredOperations,
            verificationRequirements = filteredVerificationRequirements,
            warnings = (warnings + unsafeRemotePathWarnings).distinct()
        )
    }

    private fun shouldRetry(
        operation: SyncOperation,
        allOperations: List<SyncOperation>,
        resultByOperationId: Map<String, SyncOperationResult>
    ): Boolean {
        val status = resultByOperationId[operation.id]?.status
        if (status == SyncOperationStatus.SUCCESS) return false
        if (operation.type != SyncOperationType.WRITE_SNAPSHOT) return true
        return canRetrySnapshot(operation, allOperations, resultByOperationId)
    }

    private fun canRetrySnapshot(
        snapshotOperation: SyncOperation,
        allOperations: List<SyncOperation>,
        resultByOperationId: Map<String, SyncOperationResult>
    ): Boolean =
        allOperations
            .filter { it.ruleId == snapshotOperation.ruleId && it.type != SyncOperationType.WRITE_SNAPSHOT }
            .all { resultByOperationId[it.id]?.status == SyncOperationStatus.SUCCESS }

    private fun resultByPlannedOperationId(
        operationsById: Map<String, SyncOperation>,
        operationResults: List<SyncOperationResult>
    ): Map<String, SyncOperationResult> =
        operationResults
            .filter { result -> operationsById[result.operation.id] == result.operation }
            .associateBy { it.operation.id }

    private fun addWithUnfinishedPrerequisites(
        operation: SyncOperation,
        operationsById: Map<String, SyncOperation>,
        resultByOperationId: Map<String, SyncOperationResult>,
        ruleMode: SyncMode?,
        selected: LinkedHashMap<String, SyncOperation>,
        verificationRequirements: MutableList<SyncRetryVerification>,
        warnings: MutableList<String>
    ) {
        if (usesUnsafeRemotePath(operation)) {
            warnings += unsafeRemotePathWarning(operation)
            return
        }
        if (usesUnsafeLocalPath(operation)) {
            warnings += unsafeLocalPathWarning(operation)
            return
        }
        if (operation.type == SyncOperationType.CONFLICT_COPY) {
            warnings += "${operation.displayName} 的冲突副本状态需要重新检查规则后处理，已阻止直接重试"
            return
        }
        if (isCancelledSourceTrashRetry(operation, resultByOperationId[operation.id])) {
            warnings += "${operation.displayName} 的源端回收因同步取消未执行，请检查后再同步"
            return
        }
        if (requiresCopyPrerequisiteForRetry(operation, ruleMode) && operation.prerequisiteOperationIds.isEmpty()) {
            warnings += "${operation.displayName} 的源端回收缺少成功复制前置条件，已阻止重试"
            return
        }
        val unfinishedPrerequisiteIds = mutableSetOf<String>()
        operation.prerequisiteOperationIds.forEach { prerequisiteId ->
            val prerequisite = operationsById[prerequisiteId]
            val prerequisiteStatus = resultByOperationId[prerequisiteId]?.status
            when {
                prerequisite == null -> {
                    warnings += "${operation.displayName} 的前置操作不存在，重试前需要重新检查规则"
                    unfinishedPrerequisiteIds += prerequisiteId
                }
                prerequisiteStatus == SyncOperationStatus.SUCCESS && operation.riskType == SyncRiskType.SOURCE_TRASH -> {
                    verificationRequirements += SyncRetryVerification(
                        retryOperationId = operation.id,
                        prerequisiteOperationId = prerequisite.id,
                        sourcePath = prerequisite.sourcePath,
                        destinationPath = prerequisite.destinationPath,
                        size = prerequisite.size,
                        operationType = prerequisite.type
                    )
                }
                prerequisiteStatus != SyncOperationStatus.SUCCESS -> {
                    unfinishedPrerequisiteIds += prerequisiteId
                    addWithUnfinishedPrerequisites(
                        operation = prerequisite,
                        operationsById = operationsById,
                        resultByOperationId = resultByOperationId,
                        ruleMode = ruleMode,
                        selected = selected,
                        verificationRequirements = verificationRequirements,
                        warnings = warnings
                    )
                }
            }
        }
        selected[operation.id] = operation.copy(prerequisiteOperationIds = unfinishedPrerequisiteIds)
    }

    fun applyPreflight(
        retryPlan: SyncRetryPlan,
        preflight: SyncRetryPreflightResult
    ): SyncRetryPlan {
        val retryOperationIds = retryPlan.operations.map { it.id }.toSet()
        val verificationRequirements = retryPlan.verificationRequirements.toSet()
        val preflightResultsByRequirement = preflight.results
            .filter { it.requirement in verificationRequirements }
            .associateBy { it.requirement }
        val malformedRequirements = retryPlan.verificationRequirements
            .filter { it.retryOperationId !in retryOperationIds }
        val blockedRequiredIds = retryPlan.verificationRequirements
            .filter { requirement ->
                preflightResultsByRequirement[requirement]?.status != SyncRetryVerificationStatus.PASSED
            }
            .map { it.retryOperationId }
            .toSet()
        val extraBlockedResults = preflight.results
            .filter { it.requirement !in verificationRequirements }
            .filter { it.status != SyncRetryVerificationStatus.PASSED }
        val blockedIds = if (malformedRequirements.isNotEmpty()) {
            retryOperationIds
        } else {
            blockedRequiredIds + extraBlockedResults.map { it.requirement.retryOperationId }
        }
        val remainingIds = remainingOperationIds(retryPlan.operations, blockedIds)
        val requiredWarnings = retryPlan.verificationRequirements
            .filter { it.retryOperationId !in remainingIds }
            .map { requirement ->
                if (requirement.retryOperationId !in retryOperationIds) {
                    "重试预检要求不属于当前重试计划，已阻止执行"
                } else {
                    preflightResultsByRequirement[requirement]?.message
                        ?: "重试预检结果不匹配，已阻止源端回收重试"
                }
            }
        val extraWarnings = extraBlockedResults
            .filter { it.requirement.retryOperationId !in remainingIds }
            .map { it.message }

        return retryPlan.copy(
            operations = retryPlan.operations.filter { it.id in remainingIds },
            verificationRequirements = emptyList(),
            warnings = (retryPlan.warnings + requiredWarnings + extraWarnings).distinct()
        )
    }

    private fun remainingOperationIds(
        operations: List<SyncOperation>,
        blockedIds: Set<String>
    ): Set<String> {
        val remainingIds = operations
            .map { it.id }
            .filterNot { it in blockedIds }
            .toMutableSet()

        var changed: Boolean
        do {
            changed = false
            operations.forEach { operation ->
                if (operation.id in remainingIds && operation.prerequisiteOperationIds.any { it !in remainingIds }) {
                    remainingIds -= operation.id
                    changed = true
                }
            }
        } while (changed)
        return remainingIds
    }

    private fun usesUnsafeRemotePath(operation: SyncOperation): Boolean {
        val remotePath = when (operation.type) {
            SyncOperationType.UPLOAD_LOCAL_TO_REMOTE -> operation.destinationPath
            SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL,
            SyncOperationType.TRASH_REMOTE -> operation.sourcePath
            SyncOperationType.TRASH_LOCAL,
            SyncOperationType.WRITE_SNAPSHOT,
            SyncOperationType.CONFLICT_COPY -> null
        }
        return remotePath?.let { RemoteTrashPath.isTrashPath(it) || remoteFilePathSafetyError(it) != null } == true
    }

    private fun unsafeRemotePathWarning(operation: SyncOperation): String {
        val remotePath = when (operation.type) {
            SyncOperationType.UPLOAD_LOCAL_TO_REMOTE -> operation.destinationPath
            SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL,
            SyncOperationType.TRASH_REMOTE -> operation.sourcePath
            SyncOperationType.TRASH_LOCAL,
            SyncOperationType.WRITE_SNAPSHOT,
            SyncOperationType.CONFLICT_COPY -> null
        }
        return if (remotePath?.let { RemoteTrashPath.isTrashPath(it) } == true) {
            "${operation.displayName} 的重试路径位于 .slidebox_trash 回收目录，已阻止"
        } else if (remotePath?.let { hasUnsafeRemotePathSegments(it) } == true) {
            "${operation.displayName} 的重试路径包含 . 或 .. 相对路径段，已阻止"
        } else {
            "${operation.displayName} 的重试路径缺少文件名，已阻止"
        }
    }

    private fun usesUnsafeLocalPath(operation: SyncOperation): Boolean {
        val localPath = when (operation.type) {
            SyncOperationType.UPLOAD_LOCAL_TO_REMOTE,
            SyncOperationType.TRASH_LOCAL,
            SyncOperationType.CONFLICT_COPY -> operation.sourcePath
            SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL -> operation.destinationPath
            SyncOperationType.TRASH_REMOTE,
            SyncOperationType.WRITE_SNAPSHOT -> null
        }
        return localPath?.let {
            SyncPathRules.hasUnsafeRelativePathSegments(it) ||
                SyncPathRules.isLocalTrashPath(it) ||
                SyncPathRules.isLocalInternalPath(it)
        } == true
    }

    private fun unsafeLocalPathWarning(operation: SyncOperation): String {
        val localPath = when (operation.type) {
            SyncOperationType.UPLOAD_LOCAL_TO_REMOTE,
            SyncOperationType.TRASH_LOCAL,
            SyncOperationType.CONFLICT_COPY -> operation.sourcePath
            SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL -> operation.destinationPath
            SyncOperationType.TRASH_REMOTE,
            SyncOperationType.WRITE_SNAPSHOT -> null
        }
        return when {
            localPath?.let { SyncPathRules.hasUnsafeRelativePathSegments(it) } == true ->
                "${operation.displayName} 的重试本地路径包含 . 或 .. 相对路径段，已阻止"
            localPath?.let { SyncPathRules.isLocalTrashPath(it) } == true ->
                "${operation.displayName} 的重试本地路径位于 .slidebox_trash 回收目录，已阻止"
            else ->
                "${operation.displayName} 的重试本地路径使用 Slidebox 内部临时文件名，已阻止"
        }
    }

    private fun requiresCopyPrerequisiteForRetry(operation: SyncOperation, ruleMode: SyncMode?): Boolean =
        when (ruleMode) {
            SyncMode.PHONE_TO_REMOTE_BACKUP,
            SyncMode.REMOTE_TO_PHONE_BACKUP -> false
            SyncMode.PHONE_TO_REMOTE_MOVE ->
                operation.type == SyncOperationType.TRASH_LOCAL && operation.riskType == SyncRiskType.SOURCE_TRASH
            SyncMode.REMOTE_TO_PHONE_MOVE ->
                operation.type == SyncOperationType.TRASH_REMOTE && operation.riskType == SyncRiskType.SOURCE_TRASH
            SyncMode.TWO_WAY -> false
            null -> operation.riskType == SyncRiskType.SOURCE_TRASH
        }

    private fun isCancelledSourceTrashRetry(
        operation: SyncOperation,
        previousResult: SyncOperationResult?
    ): Boolean {
        if (operation.riskType != SyncRiskType.SOURCE_TRASH) return false
        return previousResult?.status == SyncOperationStatus.CANCELLED ||
            (
                previousResult?.status == SyncOperationStatus.SKIPPED &&
                    previousResult.message == "同步已取消，未执行"
                )
    }
}

object SyncRetryPreflight {
    suspend fun verify(
        retryPlan: SyncRetryPlan,
        remoteClientForAccount: suspend (String) -> RemoteFileClient?
    ): SyncRetryPreflightResult = verify(
        retryPlan = retryPlan,
        remoteClientForAccount = remoteClientForAccount,
        localTargetMatches = { null }
    )

    suspend fun verify(
        retryPlan: SyncRetryPlan,
        remoteClientForAccount: suspend (String) -> RemoteFileClient?,
        localTargetMatches: suspend (SyncRetryVerification) -> Boolean?
    ): SyncRetryPreflightResult {
        val retryOperationsById = retryPlan.operations.associateBy { it.id }
        val results = retryPlan.verificationRequirements.map { requirement ->
            verifyRequirementSafely(requirement) {
                when (requirement.operationType) {
                    SyncOperationType.UPLOAD_LOCAL_TO_REMOTE -> verifyRemoteUploadTarget(
                        requirement = requirement,
                        retryOperation = retryOperationsById[requirement.retryOperationId],
                        remoteClientForAccount = remoteClientForAccount
                    )
                    SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL -> verifyLocalDownloadTarget(
                        requirement = requirement,
                        retryOperation = retryOperationsById[requirement.retryOperationId],
                        localTargetMatches = localTargetMatches
                    )
                    SyncOperationType.TRASH_LOCAL,
                    SyncOperationType.TRASH_REMOTE,
                    SyncOperationType.WRITE_SNAPSHOT,
                    SyncOperationType.CONFLICT_COPY -> SyncRetryVerificationResult(
                        requirement = requirement,
                        status = SyncRetryVerificationStatus.FAILED,
                        message = "不支持用 ${requirement.operationType.displayLabel()} 作为重试校验前置"
                    )
                }
            }
        }
        return SyncRetryPreflightResult(results)
    }

    private suspend fun verifyRequirementSafely(
        requirement: SyncRetryVerification,
        verify: suspend () -> SyncRetryVerificationResult
    ): SyncRetryVerificationResult {
        return try {
            verify()
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            SyncRetryVerificationResult(
                requirement = requirement,
                status = SyncRetryVerificationStatus.FAILED,
                message = "重试预检失败：${error.message ?: error::class.java.simpleName}"
            )
        }
    }

    private suspend fun verifyRemoteUploadTarget(
        requirement: SyncRetryVerification,
        retryOperation: SyncOperation?,
        remoteClientForAccount: suspend (String) -> RemoteFileClient?
    ): SyncRetryVerificationResult {
        val accountId = retryOperation?.accountId
        val remotePath = requirement.destinationPath
        if (accountId.isNullOrBlank()) {
            return SyncRetryVerificationResult(
                requirement = requirement,
                status = SyncRetryVerificationStatus.FAILED,
                message = "缺少重试账号，无法校验远程目标文件"
            )
        }
        if (remotePath.isNullOrBlank()) {
            return SyncRetryVerificationResult(
                requirement = requirement,
                status = SyncRetryVerificationStatus.FAILED,
                message = "缺少远程目标路径，无法校验复制结果"
            )
        }
        val remoteFilePathError = remoteFilePathSafetyError(remotePath)
        if (remoteFilePathError != null) {
            val message = if (remotePathSafetyError(remotePath) != null) {
                "远程目标路径不能包含 . 或 .. 相对路径段，已阻止源端回收重试"
            } else {
                "远程目标路径缺少文件名，已阻止源端回收重试"
            }
            return SyncRetryVerificationResult(
                requirement = requirement,
                status = SyncRetryVerificationStatus.FAILED,
                message = message
            )
        }
        val client = remoteClientForAccount(accountId)
            ?: return SyncRetryVerificationResult(
                requirement = requirement,
                status = SyncRetryVerificationStatus.FAILED,
                message = "账号不可用，无法校验远程目标文件"
            )
        val matches = SyncTransferVerifier.remoteFileMatches(client, remotePath, requirement.size)
        return if (matches) {
            SyncRetryVerificationResult(
                requirement = requirement,
                status = SyncRetryVerificationStatus.PASSED,
                message = "远程目标文件已校验"
            )
        } else {
            SyncRetryVerificationResult(
                requirement = requirement,
                status = SyncRetryVerificationStatus.FAILED,
                message = "远程目标文件不存在或大小不一致，已阻止源端回收重试"
            )
        }
    }

    private suspend fun verifyLocalDownloadTarget(
        requirement: SyncRetryVerification,
        retryOperation: SyncOperation?,
        localTargetMatches: suspend (SyncRetryVerification) -> Boolean?
    ): SyncRetryVerificationResult {
        if (retryOperation == null) {
            return SyncRetryVerificationResult(
                requirement = requirement,
                status = SyncRetryVerificationStatus.FAILED,
                message = "缺少重试操作，无法校验本地目标文件"
            )
        }
        val remoteSourcePath = requirement.sourcePath
        val remoteSourcePathError = remoteSourcePath
            ?.takeIf { it.isNotBlank() }
            ?.let { remoteFilePathSafetyError(it) }
        if (remoteSourcePathError != null) {
            val message = if (remotePathSafetyError(remoteSourcePath.orEmpty()) != null) {
                "远程源路径不能包含 . 或 .. 相对路径段，已阻止源端回收重试"
            } else {
                "远程源路径缺少文件名，已阻止源端回收重试"
            }
            return SyncRetryVerificationResult(
                requirement = requirement,
                status = SyncRetryVerificationStatus.FAILED,
                message = message
            )
        }
        val localPath = requirement.destinationPath
        if (localPath.isNullOrBlank()) {
            return SyncRetryVerificationResult(
                requirement = requirement,
                status = SyncRetryVerificationStatus.FAILED,
                message = "缺少本地目标路径，无法校验下载结果"
            )
        }
        if (SyncPathRules.hasUnsafeRelativePathSegments(localPath)) {
            return SyncRetryVerificationResult(
                requirement = requirement,
                status = SyncRetryVerificationStatus.FAILED,
                message = "本地目标路径不能包含 . 或 .. 相对路径段，已阻止远程源端回收重试"
            )
        }
        if (SyncPathRules.isLocalTrashPath(localPath)) {
            return SyncRetryVerificationResult(
                requirement = requirement,
                status = SyncRetryVerificationStatus.FAILED,
                message = "本地目标路径不能位于 .slidebox_trash 回收目录，已阻止远程源端回收重试"
            )
        }
        if (SyncPathRules.isLocalInternalPath(localPath)) {
            return SyncRetryVerificationResult(
                requirement = requirement,
                status = SyncRetryVerificationStatus.FAILED,
                message = "本地目标路径不能使用 Slidebox 内部临时文件名，已阻止远程源端回收重试"
            )
        }
        return when (localTargetMatches(requirement)) {
            true -> SyncRetryVerificationResult(
                requirement = requirement,
                status = SyncRetryVerificationStatus.PASSED,
                message = "本地目标文件已校验"
            )
            false -> SyncRetryVerificationResult(
                requirement = requirement,
                status = SyncRetryVerificationStatus.FAILED,
                message = "本地目标文件不存在或大小不一致，已阻止远程源端回收重试"
            )
            null -> SyncRetryVerificationResult(
                requirement = requirement,
                status = SyncRetryVerificationStatus.NEEDS_LOCAL_VERIFICATION,
                message = "需要重新校验本地目标文件后才能重试源端回收"
            )
        }
    }
}

/** Only an unchanged plain copy with a recorded source can be retried without a new preview. */
internal fun SyncRetryPlan.needsFreshPreview(rules: List<SyncRule>): Boolean {
    val byId = rules.associateBy { it.id }
    return operations.any { op ->
        val rule = byId[op.ruleId] ?: return@any true
        !rule.active || !rule.mode.isBackupMode() || rule.accountId != op.accountId || rule.targetId != op.targetId ||
            op.replacedAlbumKey != null || op.destinationSize != null || op.conflictPath != null ||
            !op.transfer || op.sourceModifiedAt == null || rule.options.encryptionKey.isNotBlank() ||
            rule.options.aiOnly || rule.options.archive != ArchiveMode.ORIGINAL ||
            rule.mode.inbound != (op.type == SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)
    }
}

internal fun SyncRetryPlan.matchesCopies(plan: SyncExecutionPlan): Boolean {
    fun SyncOperation.comparable() = copy(id = "", accountName = null, targetName = "")
    val current = plan.operations.filter { it.transfer }.mapTo(hashSetOf()) { it.comparable() }
    return operations.all { it.comparable() in current }
}
