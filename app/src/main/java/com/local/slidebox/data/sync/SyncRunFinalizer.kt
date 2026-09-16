package com.local.slidebox.data.sync

object SyncRunFinalizer {
    fun finalize(
        operationResults: List<SyncOperationResult>,
        directErrors: List<String>,
        fallbackSummary: SyncPlanSummary,
        cancelled: Boolean,
        logError: String?
    ): SyncRunAudit {
        val audit = SyncRunAuditor.audit(
            operationResults = operationResults,
            directErrors = directErrors,
            fallbackSummary = fallbackSummary,
            cancelled = cancelled
        )
        if (logError == null) return audit

        val errors = (audit.errors + logError).distinct()
        val message = when {
            cancelled -> audit.message
            audit.errors.isNotEmpty() -> audit.message
            else -> logError
        }
        return audit.copy(
            status = SyncRunStatus.FAILED,
            message = message,
            errors = errors
        )
    }
}
