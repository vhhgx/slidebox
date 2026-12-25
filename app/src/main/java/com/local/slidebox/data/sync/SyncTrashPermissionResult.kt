package com.local.slidebox.data.sync

data class SyncTrashPermissionUpdate(
    val result: SyncRunResult,
    val error: String?
)

data class SyncMediaTrashResolution(
    val confirmedOperationIds: Set<String> = emptySet(),
    val failedOperationMessages: Map<String, String> = emptyMap(),
    val unresolvedOperationMessages: Map<String, String> = emptyMap(),
    // A declined prompt alone is insufficient. Only include originals still visible in MediaStore.
    val keptOperationIds: Set<String> = emptySet()
)

object SyncTrashPermissionResultHandler {
    private const val CONFIRMED_MESSAGE = "系统回收站请求已确认，请重新同步以刷新快照"
    internal const val KEPT_MESSAGE = "已取消回收，手机原图已保留"
    private const val CANCELLED_MESSAGE = "回收站操作已取消，源端未标记为已回收"

    fun apply(
        result: SyncRunResult,
        granted: Boolean,
        operationIds: Set<String>? = null
    ): SyncTrashPermissionUpdate {
        val currentRequest = result.pendingTrashRequests.firstOrNull()
        val scopedOperationIds = operationIds ?: currentRequest?.operationIds
        val isSelectedPendingTrash: (SyncOperationResult) -> Boolean = { operationResult ->
            operationResult.isPendingTrashAuthorization() &&
                (scopedOperationIds == null || operationResult.operation.id in scopedOperationIds)
        }
        val pendingCount = result.operationResults.count(isSelectedPendingTrash)
            .takeIf { it > 0 }
            ?: result.pendingTrashCount.takeIf {
                result.operationResults.isEmpty() && scopedOperationIds == null && it > 0
            }
            ?: 0
        val updatedOperationResults = result.operationResults.map { operationResult ->
            if (!isSelectedPendingTrash(operationResult)) {
                operationResult
            } else if (granted) {
                operationResult.copy(
                    status = SyncOperationStatus.SUCCESS,
                    message = "系统回收站请求已确认"
                )
            } else {
                operationResult.copy(
                    status = SyncOperationStatus.FAILED,
                    message = CANCELLED_MESSAGE
                )
            }
        }
        val updatedSummary = result.summary.copy(
            localTrash = if (granted) result.summary.localTrash + pendingCount else result.summary.localTrash,
            pendingAuthorization = (result.summary.pendingAuthorization - pendingCount).coerceAtLeast(0)
        )
        val pendingErrorTexts = result.operationResults
            .filter(isSelectedPendingTrash)
            .flatMap { it.pendingAuthorizationErrorTexts() }
            .toSet()
        val nonPendingErrors = result.errors.filterNot { error ->
            error == result.message ||
                error in pendingErrorTexts ||
                pendingErrorTexts.any { pendingError -> pendingError.endsWith("：$error") }
        }
        val updatedErrors = if (granted) {
            nonPendingErrors
        } else {
            (listOf(CANCELLED_MESSAGE) + nonPendingErrors).distinct()
        }
        val remainingRequests = result.pendingTrashRequests.filterNot { request ->
            scopedOperationIds != null && request.operationIds == scopedOperationIds
        }
        val remainingPendingCount = if (remainingRequests.isNotEmpty()) {
            remainingRequests.sumOf { it.count }
        } else {
            updatedOperationResults.count { it.isPendingTrashAuthorization() }
        }
        val message = when {
            remainingPendingCount > 0 && granted -> "当前回收请求已确认，还有 $remainingPendingCount 个文件等待确认"
            remainingPendingCount > 0 -> "当前回收请求已取消，还有 $remainingPendingCount 个文件等待确认"
            granted -> CONFIRMED_MESSAGE
            else -> CANCELLED_MESSAGE
        }
        return SyncTrashPermissionUpdate(
            result = result.copy(
                summary = updatedSummary,
                message = message,
                errors = updatedErrors,
                pendingTrashIntent = remainingRequests.firstOrNull()?.pendingIntent,
                pendingTrashCount = remainingPendingCount,
                pendingTrashRequests = remainingRequests,
                operationResults = updatedOperationResults,
                retryPlan = if (granted && remainingPendingCount == 0) null else result.retryPlan
            ),
            error = if (granted) null else CANCELLED_MESSAGE
        )
    }

    fun applyResolution(
        result: SyncRunResult,
        resolution: SyncMediaTrashResolution
    ): SyncTrashPermissionUpdate {
        val requested = result.pendingTrashRequests.firstOrNull()
        val pending = result.operationResults.filter { it.isPendingTrashAuthorization() }
        val scope = requested?.operationIds ?: pending.mapTo(mutableSetOf()) { it.operation.id }
        val selected = pending.filter { it.operation.id in scope }
        val resolved = resolution.confirmedOperationIds + resolution.keptOperationIds +
            resolution.failedOperationMessages.keys + resolution.unresolvedOperationMessages.keys
        // An Android intent is single-use. Never immediately replay a declined or unverifiable
        // request. The log can build a new prompt later for the items that are still pending.
        val remainingRequests = result.pendingTrashRequests.drop(1)
        val selectedIds = selected.mapTo(mutableSetOf()) { it.operation.id }
        val updated = result.operationResults.map { item ->
            val id = item.operation.id
            if (id !in selectedIds || !item.isPendingTrashAuthorization()) return@map item
            when (id) {
                in resolution.confirmedOperationIds -> item.copy(
                    status = SyncOperationStatus.SUCCESS, message = "已核验照片位于系统回收站"
                )
                in resolution.keptOperationIds -> item.copy(
                    status = SyncOperationStatus.CANCELLED, message = KEPT_MESSAGE
                )
                in resolution.failedOperationMessages -> item.copy(
                    status = SyncOperationStatus.FAILED, message = resolution.failedOperationMessages.getValue(id)
                )
                else -> item.copy(
                    message = resolution.unresolvedOperationMessages[id] ?: "暂时无法核验原图，请在同步记录中继续检查"
                )
            }
        }
        val confirmed = selectedIds.count { it in resolution.confirmedOperationIds }
        val settled = selectedIds.count {
            it in resolution.confirmedOperationIds || it in resolution.keptOperationIds || it in resolution.failedOperationMessages
        }
        val remaining = maxOf(updated.count { it.isPendingTrashAuthorization() }, result.pendingTrashCount - settled)
        val summary = result.summary.copy(
            localTrash = result.summary.localTrash + confirmed,
            pendingAuthorization = (result.summary.pendingAuthorization - settled).coerceAtLeast(remaining)
        )
        val pendingMessages = selected.flatMap { it.pendingAuthorizationErrorTexts() }.toSet()
        val errors = buildList {
            if (selected.isEmpty() || !resolved.containsAll(selectedIds) || !selectedIds.containsAll(scope)) {
                add("部分原图无法核验，请在同步记录中继续检查")
            }
            addAll(resolution.failedOperationMessages.filterKeys { it in selectedIds }.values)
            addAll(resolution.unresolvedOperationMessages.filterKeys { it in selectedIds }.values)
            addAll(result.errors.filterNot { it in pendingMessages })
        }.distinct()
        val kept = updated.count {
            it.operation.type == SyncOperationType.TRASH_LOCAL && it.status == SyncOperationStatus.CANCELLED &&
                it.message == KEPT_MESSAGE
        }
        val clean = remaining == 0 && summary.pendingAuthorization == 0 && errors.isEmpty() &&
            result.message != "同步已取消" && updated.all {
                it.status == SyncOperationStatus.SUCCESS ||
                    (it.status == SyncOperationStatus.SKIPPED && it.operation.type == SyncOperationType.WRITE_SNAPSHOT) ||
                    (it.status == SyncOperationStatus.CANCELLED && it.operation.type == SyncOperationType.TRASH_LOCAL &&
                        it.message == KEPT_MESSAGE)
            }
        val status = when {
            !clean -> SyncRunStatus.FAILED
            kept > 0 -> SyncRunStatus.ORIGINALS_KEPT
            else -> SyncRunStatus.COMPLETED
        }
        val failures = updated.failureCount()
        val message = when {
            remainingRequests.isNotEmpty() -> "还有 $remaining 个文件等待系统回收确认"
            remaining > 0 -> "仍有 $remaining 个文件待核验，请在同步记录中继续检查"
            failures != null -> failures.summary(summary.uploads, summary.downloads, summary.localTrash + summary.remoteTrash) +
                " · " + failures.hint
            !clean -> errors.firstOrNull() ?: "已核验系统回收状态，部分操作未完成"
            kept > 0 -> "已取消回收，$kept 张手机原图已保留"
            else -> "已核验 ${summary.localTrash} 张照片进入系统回收站"
        }
        return SyncTrashPermissionUpdate(
            result = result.copy(
                status = status,
                summary = summary,
                message = message,
                errors = errors,
                pendingTrashIntent = remainingRequests.firstOrNull()?.pendingIntent,
                pendingTrashCount = remaining,
                pendingTrashRequests = remainingRequests,
                operationResults = updated,
                retryPlan = if (clean) null else result.retryPlan
            ),
            error = errors.firstOrNull()
        )
    }

    private fun SyncOperationResult.isPendingTrashAuthorization(): Boolean =
        status == SyncOperationStatus.PENDING_AUTHORIZATION &&
            operation.type == SyncOperationType.TRASH_LOCAL &&
            operation.riskType == SyncRiskType.SOURCE_TRASH

    private fun SyncOperationResult.pendingAuthorizationErrorTexts(): List<String> {
        val rawMessage = message.orEmpty()
        val context = listOfNotNull(
            operation.targetName.takeIf { it.isNotBlank() },
            operation.accountName?.takeIf { it.isNotBlank() } ?: operation.accountId.takeIf { it.isNotBlank() }
        ).joinToString(" · ").takeIf { it.isNotBlank() }
        val file = operation.displayName.takeIf { it.isNotBlank() }
        val formatted = listOfNotNull(context, file, operation.type.displayLabel(), message).joinToString("：")
        return listOf(rawMessage, formatted).filter { it.isNotBlank() }
    }
}
