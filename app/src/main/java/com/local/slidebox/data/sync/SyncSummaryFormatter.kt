package com.local.slidebox.data.sync

fun SyncPlanSummary.toChineseSentence(): String {
    val deletesText = if (deletes > 0) "，删除 $deletes" else ""
    val skippedText = if (skipped > 0) "，未执行 $skipped" else ""
    val pendingText = if (pendingAuthorization > 0) "，待授权 $pendingAuthorization" else ""
    return "上传 $uploads，下载 $downloads，本地进回收站 $localTrash，远程进回收站 $remoteTrash$deletesText，冲突 $conflicts$skippedText$pendingText。"
}

fun SyncPlanSummary.toSlashSeparatedText(): String {
    val deletesText = if (deletes > 0) " / 删除 $deletes" else ""
    val skippedText = if (skipped > 0) " / 未执行 $skipped" else ""
    val pendingText = if (pendingAuthorization > 0) " / 待授权 $pendingAuthorization" else ""
    return "上传 $uploads / 下载 $downloads / 本地回收 $localTrash / 远程回收 $remoteTrash$deletesText / 冲突 $conflicts$skippedText$pendingText"
}

fun SyncPlanSummary.toLogMessage(primaryMessage: String?): String? {
    val incomplete = listOfNotNull(
        skipped.takeIf { it > 0 }?.let { "未执行 $it" },
        pendingAuthorization.takeIf { it > 0 }?.let { "待授权 $it" }
    ).joinToString("，").takeIf { it.isNotBlank() }
    val normalizedPrimary = primaryMessage?.takeIf { it.isNotBlank() }
    return when {
        normalizedPrimary != null && incomplete != null -> "$normalizedPrimary · 未完成：$incomplete"
        normalizedPrimary != null -> normalizedPrimary
        incomplete != null -> "未完成：$incomplete"
        else -> null
    }
}

fun SyncPlanSummary.toDetailedLogMessage(
    primaryMessage: String?,
    errors: List<String> = emptyList(),
    operationResults: List<SyncOperationResult> = emptyList(),
    detailLimit: Int = 6
): String? {
    val primary = toLogMessage(errors.firstOrNull() ?: primaryMessage)
    val problemResults = operationResults
        .filter { it.status != SyncOperationStatus.SUCCESS }
        .distinctBy { it.operation }
    val operationErrorTexts = problemResults.map { it.toOperationErrorText() }.toSet()
    val extraErrors = errors.filterNot { error ->
        error == primary ||
            primary?.startsWith("$error · ") == true ||
            primary?.endsWith("：$error") == true ||
            error in operationErrorTexts ||
            operationErrorTexts.any { operationError -> operationError.endsWith("：$error") }
    }
    val status = problemResults.operationStatusText()?.let { "结果：$it" }
    val details = problemResults.operationDetailText(detailLimit)
    val parts = listOfNotNull(
        primary,
        status,
        extraErrors.takeIf { it.isNotEmpty() }?.joinToString("\n"),
        details
    )
    return parts.joinToString("\n").takeIf { it.isNotBlank() }
}

fun SyncRunResult.toDisplayText(): String {
    val base = message ?: "同步完成"
    val counts = summary.toChineseSentence()
    val retryText = retryPlan
        ?.operations
        ?.takeIf { it.isNotEmpty() }
        ?.let { "\n可重试 ${it.size} 项" }
        .orEmpty()
    val retryWarningText = retryPlan
        ?.warnings
        ?.takeIf { it.isNotEmpty() }
        ?.joinToString("\n", prefix = "\n")
        .orEmpty()
    val operationErrorTexts = operationResults
        .filter { it.status != SyncOperationStatus.SUCCESS }
        .map { it.toOperationErrorText() }
        .toSet()
    val extraErrors = errors.filterNot { error ->
        error == base ||
            error.endsWith("：$base") ||
            error in operationErrorTexts ||
            operationErrorTexts.any { operationError -> operationError.endsWith("：$error") }
    }
    val errorText = if (extraErrors.isEmpty()) "" else "\n${extraErrors.joinToString("\n")}"
    val statusText = operationStatusText()
    val detailText = operationDetailText()
    return "$base\n$counts$statusText$retryText$retryWarningText$errorText$detailText"
}

fun SyncRunResult.hasRetryableOperations(): Boolean =
    retryPlan?.operations?.isNotEmpty() == true

fun SyncPreview.hasBlockingErrors(): Boolean =
    errors.isNotEmpty()

private fun SyncRunResult.operationStatusText(): String {
    return operationResults
        .operationStatusText()
        ?.let { "\n结果：$it" }
        .orEmpty()
}

private fun SyncRunResult.operationDetailText(limit: Int = 8): String {
    val text = operationResults
        .filter { it.status != SyncOperationStatus.SUCCESS }
        .distinctBy { it.operation }
        .operationDetailText(limit)
    return text?.let { "\n$it" }.orEmpty()
}

private fun List<SyncOperationResult>.operationStatusText(): String? {
    val failed = count { it.status == SyncOperationStatus.FAILED }
    val skipped = count { it.status == SyncOperationStatus.SKIPPED }
    val pending = count { it.status == SyncOperationStatus.PENDING_AUTHORIZATION }
    val cancelled = count { it.status == SyncOperationStatus.CANCELLED }
    return listOfNotNull(
        failed.takeIf { it > 0 }?.let { "失败 $it" },
        skipped.takeIf { it > 0 }?.let { "未执行 $it" },
        pending.takeIf { it > 0 }?.let { "待授权 $it" },
        cancelled.takeIf { it > 0 }?.let { "已取消 $it" }
    ).joinToString("，").takeIf { it.isNotBlank() }
}

private fun List<SyncOperationResult>.operationDetailText(limit: Int): String? {
    if (isEmpty()) return null
    val visible = take(limit).map { it.toDetailLine() }
    val remaining = size - visible.size
    val remainingText = if (remaining > 0) "\n还有 $remaining 项明细未显示" else ""
    return "明细：\n${visible.joinToString("\n")}$remainingText"
}

private fun SyncOperationResult.toDetailLine(): String {
    val statusText = when (status) {
        SyncOperationStatus.FAILED -> "失败"
        SyncOperationStatus.SKIPPED -> "未执行"
        SyncOperationStatus.CANCELLED -> "已取消"
        SyncOperationStatus.PENDING_AUTHORIZATION -> "待授权"
        SyncOperationStatus.SUCCESS -> "成功"
    }
    val context = listOfNotNull(
        operation.targetName.takeIf { it.isNotBlank() },
        operation.accountName?.takeIf { it.isNotBlank() } ?: operation.accountId.takeIf { it.isNotBlank() }
    ).joinToString(" · ").takeIf { it.isNotBlank() }
    val file = operation.displayName.takeIf { it.isNotBlank() }
    val body = listOfNotNull(context, file, operation.type.displayLabel(), message).joinToString("：")
    return "$statusText · $body"
}

private fun SyncOperationResult.toOperationErrorText(): String {
    val context = listOfNotNull(
        operation.targetName.takeIf { it.isNotBlank() },
        operation.accountName?.takeIf { it.isNotBlank() } ?: operation.accountId.takeIf { it.isNotBlank() }
    ).joinToString(" · ").takeIf { it.isNotBlank() }
    val file = operation.displayName.takeIf { it.isNotBlank() }
    return listOfNotNull(context, file, operation.type.displayLabel(), message).joinToString("：")
}
