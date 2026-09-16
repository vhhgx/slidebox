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
        if (requiredOperations.isEmpty()) return true
        return requiredOperations.all { operation ->
            operationResults.hasSuccessfulResultFor(operation)
        }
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
        if (requiredOperations.isEmpty()) return true
        return requiredOperations.all { operation ->
            operationResults.hasSuccessfulResultFor(operation)
        }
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
        if (requiredOperations.isEmpty()) return true
        return requiredOperations.all { operation ->
            operationResults.hasSuccessfulResultFor(operation)
        }
    }

    private fun List<SyncOperationResult>.hasSuccessfulResultFor(operation: SyncOperation): Boolean =
        any { result ->
            result.operation == operation && result.status == SyncOperationStatus.SUCCESS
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
