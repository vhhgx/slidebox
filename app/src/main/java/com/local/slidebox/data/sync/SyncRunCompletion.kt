package com.local.slidebox.data.sync

object SyncRunCompletion {
    fun skippedAfterRegularExit(
        plan: SyncExecutionPlan,
        operationResults: List<SyncOperationResult>,
        directErrors: List<String>,
        cancelled: Boolean
    ): List<SyncOperationResult> = when {
        cancelled -> SyncOperationExecutor.skipUnfinishedBecauseCancelled(plan, operationResults)
        directErrors.isNotEmpty() || operationResults.any { it.status != SyncOperationStatus.SUCCESS } ->
            SyncOperationExecutor.skipUnfinishedBecauseFailed(plan, operationResults)
        else -> emptyList()
    }

    fun skippedAfterExecutionFailure(
        plan: SyncExecutionPlan,
        operationResults: List<SyncOperationResult>
    ): List<SyncOperationResult> =
        SyncOperationExecutor.skipUnfinishedBecauseFailed(plan, operationResults)

    fun skippedAfterPlanErrors(plan: SyncExecutionPlan): List<SyncOperationResult> =
        plan.operations.map { operation ->
            SyncOperationResult(
                operation = operation,
                status = SyncOperationStatus.SKIPPED,
                message = "同步计划存在错误，未执行"
            )
        }
}
