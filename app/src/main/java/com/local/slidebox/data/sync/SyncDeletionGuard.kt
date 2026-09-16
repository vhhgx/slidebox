package com.local.slidebox.data.sync

import java.security.MessageDigest
import kotlin.math.roundToInt

data class SyncDeletionApproval(
    val fingerprint: String,
    val deleteCount: Int
)

data class SyncDeletionImpact(
    val ruleId: String,
    val targetName: String,
    val deleteCount: Int,
    val protectedItemCount: Int,
    val deletePercent: Int,
    val percentLimitReached: Boolean
)

data class SyncDeletionGuardDecision(
    val deleteCount: Int,
    val protectedItemCount: Int,
    val deletePercent: Int,
    val countLimit: Int,
    val percentLimit: Int,
    val countLimitReached: Boolean,
    val percentLimitReached: Boolean,
    val requiresConfirmation: Boolean,
    val fingerprint: String,
    val impacts: List<SyncDeletionImpact> = emptyList()
) {
    fun approval(): SyncDeletionApproval = SyncDeletionApproval(
        fingerprint = fingerprint,
        deleteCount = deleteCount
    )

    fun isApprovedBy(approval: SyncDeletionApproval?): Boolean =
        !requiresConfirmation || (
            approval != null &&
                approval.deleteCount == deleteCount &&
                approval.fingerprint == fingerprint
            )

    fun warningText(): String? {
        if (!requiresConfirmation) return null
        val highestImpact = impacts.firstOrNull { it.percentLimitReached }
        val reasons = buildList {
            if (countLimitReached) add("达到数量上限 $countLimit 个")
            if (percentLimitReached) {
                val scope = highestImpact?.targetName?.takeIf { it.isNotBlank() }?.let { "$it 中" }.orEmpty()
                add("${scope}占受保护文件的 $deletePercent%（上限 $percentLimit%）")
            }
        }
        return "计划回收 $deleteCount 个文件，${reasons.joinToString("，")}，需要再次确认。"
    }

    companion object {
        val NONE = SyncDeletionGuardDecision(
            deleteCount = 0,
            protectedItemCount = 0,
            deletePercent = 0,
            countLimit = SyncSafetySettings.DEFAULT_MAX_DELETE_COUNT,
            percentLimit = SyncSafetySettings.DEFAULT_MAX_DELETE_PERCENT,
            countLimitReached = false,
            percentLimitReached = false,
            requiresConfirmation = false,
            fingerprint = "",
            impacts = emptyList()
        )
    }
}

object SyncDeletionGuard {
    fun blockedOperationResults(
        plan: SyncExecutionPlan,
        message: String
    ): List<SyncOperationResult> = plan.operations
        .filter { operation ->
            operation.type == SyncOperationType.TRASH_LOCAL ||
                operation.type == SyncOperationType.TRASH_REMOTE
        }
        .map { operation ->
            SyncOperationResult(
                operation = operation,
                status = SyncOperationStatus.SKIPPED,
                message = message
            )
        }

    fun evaluate(
        summary: SyncPlanSummary,
        protectedItemCount: Int,
        settings: SyncSafetySettings,
        fingerprint: String = summaryFingerprint(summary, protectedItemCount)
    ): SyncDeletionGuardDecision {
        val normalized = settings.normalized()
        val deleteCount = (summary.localTrash + summary.remoteTrash + summary.deletes).coerceAtLeast(0)
        val baseline = protectedItemCount.coerceAtLeast(0)
        val deletePercent = if (deleteCount == 0 || baseline == 0) {
            0
        } else {
            ((deleteCount.toDouble() / baseline.toDouble()) * 100.0).roundToInt().coerceAtMost(100)
        }
        val countLimitReached = deleteCount > 0 && deleteCount >= normalized.maxDeleteCount
        val percentLimitReached = deleteCount > 0 && baseline > 0 && deletePercent >= normalized.maxDeletePercent
        val requiresConfirmation = normalized.deletionGuardEnabled &&
            (countLimitReached || percentLimitReached)

        return SyncDeletionGuardDecision(
            deleteCount = deleteCount,
            protectedItemCount = baseline,
            deletePercent = deletePercent,
            countLimit = normalized.maxDeleteCount,
            percentLimit = normalized.maxDeletePercent,
            countLimitReached = countLimitReached,
            percentLimitReached = percentLimitReached,
            requiresConfirmation = requiresConfirmation,
            fingerprint = fingerprint
        )
    }

    fun evaluate(
        plan: SyncExecutionPlan,
        settings: SyncSafetySettings
    ): SyncDeletionGuardDecision {
        val normalized = settings.normalized()
        val destructiveByRule = plan.operations
            .filter { it.type == SyncOperationType.TRASH_LOCAL || it.type == SyncOperationType.TRASH_REMOTE }
            .groupBy { it.ruleId }
        val impacts = destructiveByRule.map { (ruleId, operations) ->
            val baseline = plan.protectedItemCountsByRule[ruleId]
                ?: plan.protectedItemCount.takeIf { destructiveByRule.size == 1 }
                ?: 0
            val deleteCount = operations.size
            val percent = if (deleteCount == 0 || baseline == 0) {
                0
            } else {
                ((deleteCount.toDouble() / baseline.toDouble()) * 100.0)
                    .roundToInt()
                    .coerceAtMost(100)
            }
            SyncDeletionImpact(
                ruleId = ruleId,
                targetName = operations.firstOrNull()?.targetName.orEmpty(),
                deleteCount = deleteCount,
                protectedItemCount = baseline,
                deletePercent = percent,
                percentLimitReached = deleteCount > 0 && baseline > 0 && percent >= normalized.maxDeletePercent
            )
        }.sortedByDescending { it.deletePercent }
        val aggregate = evaluate(
            summary = plan.summary,
            protectedItemCount = plan.protectedItemCountsByRule.values.sum()
                .takeIf { it > 0 }
                ?: plan.protectedItemCount,
            settings = normalized,
            fingerprint = destructiveOperationsFingerprint(plan.operations)
        )
        val scopePercentReached = impacts.any { it.percentLimitReached }
        return aggregate.copy(
            deletePercent = impacts.maxOfOrNull { it.deletePercent } ?: aggregate.deletePercent,
            percentLimitReached = scopePercentReached,
            requiresConfirmation = normalized.deletionGuardEnabled &&
                (aggregate.countLimitReached || scopePercentReached),
            impacts = impacts
        )
    }

    fun destructiveOperationsFingerprint(operations: List<SyncOperation>): String {
        val canonical = operations
            .asSequence()
            .filter { it.type == SyncOperationType.TRASH_LOCAL || it.type == SyncOperationType.TRASH_REMOTE }
            .map { operation ->
                listOf(
                    operation.ruleId,
                    operation.accountId,
                    operation.targetId,
                    operation.type.name,
                    operation.sourcePath.orEmpty(),
                    operation.destinationPath.orEmpty(),
                    operation.size.toString(),
                    operation.sourceModifiedAt?.toString().orEmpty()
                ).joinToString("\u0000")
            }
            .sorted()
            .joinToString("\u0001")
        return sha256(canonical)
    }

    private fun summaryFingerprint(summary: SyncPlanSummary, protectedItemCount: Int): String =
        sha256(
            listOf(
                summary.localTrash,
                summary.remoteTrash,
                summary.deletes,
                protectedItemCount
            ).joinToString(":")
        )

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { byte -> "%02x".format(byte) }
}
