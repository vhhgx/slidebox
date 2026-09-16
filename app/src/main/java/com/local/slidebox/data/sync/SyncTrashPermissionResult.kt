package com.local.slidebox.data.sync

data class SyncTrashPermissionUpdate(
    val result: SyncRunResult,
    val error: String?
)

data class SyncMediaTrashResolution(
    val confirmedOperationIds: Set<String> = emptySet(),
    val failedOperationMessages: Map<String, String> = emptyMap(),
    val unresolvedOperationMessages: Map<String, String> = emptyMap()
)

object SyncTrashPermissionResultHandler {
    private const val CONFIRMED_MESSAGE = "系统回收站请求已确认，请重新同步以刷新快照"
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
        val selectedIds = resolution.confirmedOperationIds +
            resolution.failedOperationMessages.keys +
            resolution.unresolvedOperationMessages.keys
        if (selectedIds.isEmpty()) {
            val error = "没有可核验的系统回收操作"
            return SyncTrashPermissionUpdate(result.copy(message = error), error)
        }
        val selectedResults = result.operationResults.filter { operationResult ->
            operationResult.isPendingTrashAuthorization() &&
                operationResult.operation.id in selectedIds
        }
        val updatedOperationResults = result.operationResults.map { operationResult ->
            if (!operationResult.isPendingTrashAuthorization()) return@map operationResult
            val operationId = operationResult.operation.id
            when {
                operationId in resolution.confirmedOperationIds -> operationResult.copy(
                    status = SyncOperationStatus.SUCCESS,
                    message = "已核验照片位于系统回收站"
                )
                operationId in resolution.failedOperationMessages -> operationResult.copy(
                    status = SyncOperationStatus.FAILED,
                    message = resolution.failedOperationMessages.getValue(operationId)
                )
                operationId in resolution.unresolvedOperationMessages -> operationResult.copy(
                    message = resolution.unresolvedOperationMessages.getValue(operationId)
                )
                else -> operationResult
            }
        }
        val settledIds = resolution.confirmedOperationIds + resolution.failedOperationMessages.keys
        val updatedRequests = result.pendingTrashRequests.mapNotNull { request ->
            val remainingIds = request.operationIds - settledIds
            if (remainingIds.isEmpty()) null else request.copy(operationIds = remainingIds)
        }
        val pendingErrorTexts = selectedResults
            .flatMap { it.pendingAuthorizationErrorTexts() }
            .toSet()
        val nonPendingErrors = result.errors.filterNot { error ->
            error == result.message ||
                error in pendingErrorTexts ||
                pendingErrorTexts.any { pendingError -> pendingError.endsWith("：$error") }
        }
        val resolutionErrors = (
            resolution.failedOperationMessages.values +
                resolution.unresolvedOperationMessages.values
            ).distinct()
        val remainingPendingCount = if (updatedRequests.isNotEmpty()) {
            updatedRequests.sumOf { it.count }
        } else {
            updatedOperationResults.count { it.isPendingTrashAuthorization() }
        }
        val settledCount = selectedResults.count { it.operation.id in settledIds }
        val updatedSummary = result.summary.copy(
            localTrash = result.summary.localTrash + selectedResults.count {
                it.operation.id in resolution.confirmedOperationIds
            },
            pendingAuthorization = (result.summary.pendingAuthorization - settledCount).coerceAtLeast(0)
        )
        val message = when {
            remainingPendingCount > 0 -> "系统回收状态尚未全部确认，还有 $remainingPendingCount 个文件待处理"
            resolution.failedOperationMessages.isNotEmpty() -> "系统回收状态已核验，部分文件未完成回收"
            else -> CONFIRMED_MESSAGE
        }
        return SyncTrashPermissionUpdate(
            result = result.copy(
                summary = updatedSummary,
                message = message,
                errors = (resolutionErrors + nonPendingErrors).distinct(),
                pendingTrashIntent = updatedRequests.firstOrNull()?.pendingIntent,
                pendingTrashCount = remainingPendingCount,
                pendingTrashRequests = updatedRequests,
                operationResults = updatedOperationResults,
                retryPlan = if (remainingPendingCount == 0 && resolutionErrors.isEmpty()) {
                    null
                } else {
                    result.retryPlan
                }
            ),
            error = resolutionErrors.firstOrNull()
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
