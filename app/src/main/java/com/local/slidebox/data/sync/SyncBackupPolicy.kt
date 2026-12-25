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

    // Android may only recycle an existing destination after a distinct, verified copy is on disk.
    internal fun destinationReplacement(op: SyncOperation, downloads: Map<String, SyncOperation>): Boolean {
        if (op.type != SyncOperationType.TRASH_LOCAL || op.riskType != SyncRiskType.CONFLICT ||
            op.sourcePath.isNullOrBlank()) return false
        val download = downloads[op.prerequisiteOperationIds.singleOrNull()] ?: return false
        return download.type == SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL &&
            download.ruleId == op.ruleId && download.accountId == op.accountId && download.targetId == op.targetId &&
            download.replacedAlbumKey == op.sourcePath && !download.destinationPath.isNullOrBlank() &&
            download.destinationPath != op.sourcePath && download.conflictPath != null
    }

    fun destructiveOperationErrors(plan: SyncExecutionPlan): List<SyncPlanError> {
        val operations = plan.operations.associateBy { it.id }
        return plan.operations.mapNotNull { operation ->
            val mode = plan.ruleModesById[operation.ruleId]
            val isDestructive = operation.type == SyncOperationType.TRASH_LOCAL ||
                operation.type == SyncOperationType.TRASH_REMOTE ||
                operation.riskType == SyncRiskType.SOURCE_TRASH
            if (mode?.isBackupMode() != true || !isDestructive) {
                return@mapNotNull null
            }
            if (mode == SyncMode.REMOTE_TO_PHONE_BACKUP && destinationReplacement(operation, operations)) {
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
}
