package com.local.slidebox.data.sync

object SyncBackupPolicy {
    fun conflictPath(
        sourcePath: String,
        modifiedAt: Long,
        occupiedPaths: Set<String>
    ): String {
        val base = SyncPathRules.conflictPath(sourcePath, "backup", modifiedAt)
        return SyncPathRules.uniquePath(base) { candidate -> candidate in occupiedPaths }
    }

    fun destructiveOperationErrors(plan: SyncExecutionPlan): List<SyncPlanError> =
        plan.operations.mapNotNull { operation ->
            val mode = plan.ruleModesById[operation.ruleId]
            val isDestructive = operation.type == SyncOperationType.TRASH_LOCAL ||
                operation.type == SyncOperationType.TRASH_REMOTE ||
                operation.riskType == SyncRiskType.SOURCE_TRASH
            if (mode?.isBackupMode() != true || !isDestructive) {
                return@mapNotNull null
            }
            SyncPlanError(
                accountId = operation.accountId,
                targetId = operation.targetId,
                ruleId = operation.ruleId,
                operationType = operation.type,
                fileName = operation.displayName,
                message = "备份模式禁止回收或删除源文件",
                accountName = operation.accountName,
                targetName = operation.targetName
            )
        }
}
