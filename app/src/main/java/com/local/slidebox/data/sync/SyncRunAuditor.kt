package com.local.slidebox.data.sync

data class SyncRunAudit(
    val status: SyncRunStatus,
    val summary: SyncPlanSummary,
    val message: String,
    val errors: List<String>
)

object SyncRunAuditor {
    fun audit(
        operationResults: List<SyncOperationResult>,
        directErrors: List<String>,
        fallbackSummary: SyncPlanSummary,
        cancelled: Boolean
    ): SyncRunAudit {
        val uniqueOperationResults = operationResults.distinctBy { it.operation }
        val operationSummary = SyncOperationExecutor.summarizeSuccessful(uniqueOperationResults)
        val summary = SyncPlanSummary(
            uploads = maxOf(fallbackSummary.uploads, operationSummary.uploads),
            downloads = maxOf(fallbackSummary.downloads, operationSummary.downloads),
            localTrash = maxOf(fallbackSummary.localTrash, operationSummary.localTrash),
            remoteTrash = maxOf(fallbackSummary.remoteTrash, operationSummary.remoteTrash),
            deletes = maxOf(fallbackSummary.deletes, operationSummary.deletes),
            conflicts = maxOf(fallbackSummary.conflicts, operationSummary.conflicts),
            skipped = maxOf(
                fallbackSummary.skipped,
                uniqueOperationResults.count { it.status == SyncOperationStatus.SKIPPED }
            ),
            pendingAuthorization = maxOf(
                fallbackSummary.pendingAuthorization,
                uniqueOperationResults.count { it.status == SyncOperationStatus.PENDING_AUTHORIZATION }
            )
        )
        val operationErrors = prioritizedOperationErrors(uniqueOperationResults)
        val skippedOperationErrors = prioritizedSkippedOperationErrors(uniqueOperationResults)
        val directErrorsWithoutStructuredDuplicates = directErrors.filterNot { directError ->
            operationErrors.any { operationError ->
                operationError == directError || operationError.endsWith("：$directError")
            }
        }
        val errors = (
            operationErrors +
                directErrorsWithoutStructuredDuplicates +
                skippedOperationErrors.takeIf { operationErrors.isEmpty() && directErrorsWithoutStructuredDuplicates.isEmpty() && !cancelled }.orEmpty()
            ).distinct()
        val hasIncompleteOperations = uniqueOperationResults.any {
            it.status == SyncOperationStatus.SKIPPED || it.status == SyncOperationStatus.PENDING_AUTHORIZATION
        }
        val status = if (errors.isEmpty() && !cancelled && !hasIncompleteOperations) SyncRunStatus.COMPLETED else SyncRunStatus.FAILED
        val message = when {
            cancelled -> "同步已取消"
            errors.isNotEmpty() -> errors.first()
            else -> "同步完成"
        }
        return SyncRunAudit(
            status = status,
            summary = summary,
            message = message,
            errors = errors
        )
    }

    private fun prioritizedOperationErrors(results: List<SyncOperationResult>): List<String> =
        results
            .filter { it.status.isProblem() }
            .sortedWith(
                compareBy<SyncOperationResult> { riskPriority(it.operation.riskType) }
                    .thenBy { operationPriority(it.operation.type) }
            )
            .map { SyncOperationExecutor.run { it.formatError() } }

    private fun prioritizedSkippedOperationErrors(results: List<SyncOperationResult>): List<String> =
        results
            .filter { it.status == SyncOperationStatus.SKIPPED }
            .sortedWith(
                compareBy<SyncOperationResult> { riskPriority(it.operation.riskType) }
                    .thenBy { operationPriority(it.operation.type) }
            )
            .map { SyncOperationExecutor.run { it.formatError() } }

    private fun riskPriority(riskType: SyncRiskType): Int = when (riskType) {
        SyncRiskType.SOURCE_TRASH -> 0
        SyncRiskType.SNAPSHOT -> 1
        SyncRiskType.COPY -> 2
        SyncRiskType.CONFLICT -> 3
    }

    private fun operationPriority(type: SyncOperationType): Int = when (type) {
        SyncOperationType.TRASH_REMOTE,
        SyncOperationType.TRASH_LOCAL -> 0
        SyncOperationType.WRITE_SNAPSHOT -> 1
        SyncOperationType.UPLOAD_LOCAL_TO_REMOTE,
        SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL -> 2
        SyncOperationType.CONFLICT_COPY -> 3
    }
}

/** Keep the operation-level audit intact, but never count an internal snapshot as a user's file. */
internal fun SyncRunAudit.withFileCounts(plan: SyncExecutionPlan, results: List<SyncOperationResult>): SyncRunAudit {
    val unfinished = results.count {
        (it.status == SyncOperationStatus.SKIPPED || it.status == SyncOperationStatus.CANCELLED) &&
            it.operation.type != SyncOperationType.WRITE_SNAPSHOT && it.operation.type != SyncOperationType.CONFLICT_COPY
    }
    return copy(summary = summary.copy(skipped = plan.skippedFiles.size + unfinished))
}
