package com.local.slidebox.data.sync

object SyncRuleCommitPolicy {
    fun canCommitSingleDirectionRule(
        rule: SyncRule,
        plan: SyncExecutionPlan,
        operationResults: List<SyncOperationResult>,
        cancelled: Boolean = false
    ): Boolean {
        if (cancelled) return false
        if (rule.mode == SyncMode.TWO_WAY) return false
        val requiredOperations = requiredOperationsForRule(rule, plan)
        return operationResults.completedAll(requiredOperations)
    }

    fun canCommitTwoWayRule(
        rule: SyncRule,
        plan: SyncExecutionPlan,
        operationResults: List<SyncOperationResult>,
        cancelled: Boolean = false
    ): Boolean {
        if (cancelled) return false
        if (rule.mode != SyncMode.TWO_WAY) return false
        val requiredOperations = plan.operations.filter { it.ruleId == rule.id }
        return operationResults.completedAll(requiredOperations)
    }

    fun canWriteTwoWaySnapshot(
        rule: SyncRule,
        plan: SyncExecutionPlan,
        operationResults: List<SyncOperationResult>,
        cancelled: Boolean = false
    ): Boolean {
        if (cancelled) return false
        if (rule.mode != SyncMode.TWO_WAY) return false
        val requiredOperations = plan.operations.filter {
            it.ruleId == rule.id && it.type != SyncOperationType.WRITE_SNAPSHOT
        }
        return operationResults.completedAll(requiredOperations)
    }

    private fun List<SyncOperationResult>.completedAll(required: List<SyncOperation>): Boolean {
        if (required.isEmpty()) return true
        // Match the entire operation, including destination and prerequisites, once per result.
        val completed = asSequence().filter { it.status == SyncOperationStatus.SUCCESS }
            .mapTo(hashSetOf()) { it.operation }
        return completed.containsAll(required)
    }

    private fun requiredOperationsForRule(rule: SyncRule, plan: SyncExecutionPlan): List<SyncOperation> =
        when (rule.mode) {
            SyncMode.PHONE_TO_REMOTE_BACKUP -> plan.operations.filter { operation ->
                operation.ruleId == rule.id && operation.type == SyncOperationType.UPLOAD_LOCAL_TO_REMOTE
            }
            SyncMode.REMOTE_TO_PHONE_BACKUP -> plan.operations.filter { operation ->
                operation.ruleId == rule.id && operation.type == SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL
            }
            SyncMode.PHONE_TO_REMOTE_MOVE -> plan.operations.filter { operation ->
                (operation.ruleId == rule.id && operation.type == SyncOperationType.UPLOAD_LOCAL_TO_REMOTE) ||
                    (
                        operation.targetId == rule.targetId &&
                            operation.type == SyncOperationType.TRASH_LOCAL &&
                            (plan.ruleModesById[operation.ruleId] ?: rule.mode) == SyncMode.PHONE_TO_REMOTE_MOVE
                        )
            }
            SyncMode.REMOTE_TO_PHONE_MOVE -> plan.operations.filter { operation ->
                operation.ruleId == rule.id &&
                    (operation.type == SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL ||
                        operation.type == SyncOperationType.TRASH_REMOTE)
            }
            SyncMode.TWO_WAY -> emptyList()
        }
}
