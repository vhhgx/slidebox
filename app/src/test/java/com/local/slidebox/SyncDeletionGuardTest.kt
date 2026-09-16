package com.local.slidebox

import com.local.slidebox.data.sync.SyncDeletionGuard
import com.local.slidebox.data.sync.SyncExecutionPlan
import com.local.slidebox.data.sync.SyncOperation
import com.local.slidebox.data.sync.SyncOperationType
import com.local.slidebox.data.sync.SyncPlanSummary
import com.local.slidebox.data.sync.SyncRiskType
import com.local.slidebox.data.sync.SyncSafetySettings
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncDeletionGuardTest {
    @Test
    fun `blocks when delete count reaches configured limit`() {
        val decision = SyncDeletionGuard.evaluate(
            summary = SyncPlanSummary(localTrash = 12, remoteTrash = 8),
            protectedItemCount = 200,
            settings = SyncSafetySettings(maxDeleteCount = 20, maxDeletePercent = 50)
        )

        assertTrue(decision.countLimitReached)
        assertTrue(decision.requiresConfirmation)
        assertTrue(decision.isApprovedBy(decision.approval()))
        assertFalse(decision.isApprovedBy(decision.approval().copy(deleteCount = 19)))
    }

    @Test
    fun `blocks a small count when it is a large share of the collection`() {
        val decision = SyncDeletionGuard.evaluate(
            summary = SyncPlanSummary(remoteTrash = 2),
            protectedItemCount = 4,
            settings = SyncSafetySettings(maxDeleteCount = 20, maxDeletePercent = 25)
        )

        assertFalse(decision.countLimitReached)
        assertTrue(decision.percentLimitReached)
        assertTrue(decision.requiresConfirmation)
    }

    @Test
    fun `disabled guard never requires confirmation`() {
        val decision = SyncDeletionGuard.evaluate(
            summary = SyncPlanSummary(localTrash = 100),
            protectedItemCount = 100,
            settings = SyncSafetySettings(deletionGuardEnabled = false)
        )

        assertFalse(decision.requiresConfirmation)
    }

    @Test
    fun `percentage guard is evaluated per rule instead of across all files`() {
        fun trash(ruleId: String, targetName: String, fileName: String) = SyncOperation(
            type = SyncOperationType.TRASH_REMOTE,
            riskType = SyncRiskType.SOURCE_TRASH,
            ruleId = ruleId,
            accountId = "account",
            targetId = "target:$ruleId",
            targetName = targetName,
            sourcePath = "/$fileName",
            destinationPath = null,
            displayName = fileName,
            size = 1L
        )
        val plan = SyncExecutionPlan(
            operations = listOf(
                trash("small", "小相册", "a.jpg"),
                trash("small", "小相册", "b.jpg")
            ),
            protectedItemCountsByRule = mapOf("small" to 4, "large" to 1_000)
        )

        val decision = SyncDeletionGuard.evaluate(
            plan,
            SyncSafetySettings(maxDeleteCount = 20, maxDeletePercent = 25)
        )

        assertTrue(decision.requiresConfirmation)
        assertTrue(decision.percentLimitReached)
        assertTrue(decision.warningText()?.contains("小相册") == true)
    }

    @Test
    fun `approval cannot be reused for a different file set with the same count`() {
        fun plan(fileName: String) = SyncExecutionPlan(
            operations = listOf(
                SyncOperation(
                    type = SyncOperationType.TRASH_REMOTE,
                    riskType = SyncRiskType.SOURCE_TRASH,
                    ruleId = "rule",
                    accountId = "account",
                    targetId = "target",
                    targetName = "相册",
                    sourcePath = "/$fileName",
                    destinationPath = null,
                    displayName = fileName,
                    size = 10L
                )
            ),
            protectedItemCountsByRule = mapOf("rule" to 1)
        )
        val first = SyncDeletionGuard.evaluate(plan("a.jpg"), SyncSafetySettings.DEFAULT)
        val second = SyncDeletionGuard.evaluate(plan("b.jpg"), SyncSafetySettings.DEFAULT)

        assertTrue(first.requiresConfirmation)
        assertFalse(second.isApprovedBy(first.approval()))
        assertTrue(second.isApprovedBy(second.approval()))
    }

    @Test
    fun `blocked deletion results retain every destructive file detail`() {
        val copy = SyncOperation(
            type = SyncOperationType.UPLOAD_LOCAL_TO_REMOTE,
            riskType = SyncRiskType.COPY,
            ruleId = "rule",
            accountId = "account",
            targetId = "target",
            targetName = "相册",
            sourcePath = "a.jpg",
            destinationPath = "/a.jpg",
            displayName = "a.jpg",
            size = 10L
        )
        val localTrash = copy.copy(
            id = "local-trash",
            type = SyncOperationType.TRASH_LOCAL,
            riskType = SyncRiskType.SOURCE_TRASH,
            destinationPath = null
        )
        val remoteTrash = localTrash.copy(
            id = "remote-trash",
            type = SyncOperationType.TRASH_REMOTE,
            sourcePath = "/b.jpg",
            displayName = "b.jpg"
        )

        val results = SyncDeletionGuard.blockedOperationResults(
            SyncExecutionPlan(operations = listOf(copy, localTrash, remoteTrash)),
            "需要确认"
        )

        assertEquals(listOf("local-trash", "remote-trash"), results.map { it.operation.id })
        assertTrue(results.all { it.status.name == "SKIPPED" })
        assertTrue(results.all { it.message == "需要确认" })
    }
}
