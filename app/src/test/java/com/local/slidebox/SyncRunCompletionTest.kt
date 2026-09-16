package com.local.slidebox

import com.local.slidebox.data.sync.SyncExecutionPlan
import com.local.slidebox.data.sync.SyncOperation
import com.local.slidebox.data.sync.SyncOperationResult
import com.local.slidebox.data.sync.SyncOperationStatus
import com.local.slidebox.data.sync.SyncOperationType
import com.local.slidebox.data.sync.SyncRiskType
import com.local.slidebox.data.sync.SyncRunCompletion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncRunCompletionTest {
    @Test
    fun successfulRegularExitDoesNotAddSkippedOperations() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val plan = SyncExecutionPlan(listOf(upload))

        val skipped = SyncRunCompletion.skippedAfterRegularExit(
            plan = plan,
            operationResults = listOf(SyncOperationResult(upload, SyncOperationStatus.SUCCESS)),
            directErrors = emptyList(),
            cancelled = false
        )

        assertTrue(skipped.isEmpty())
    }

    @Test
    fun directErrorSkipsUnfinishedOperationsAsFailed() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val localTrash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
        val snapshot = operation("snapshot", SyncOperationType.WRITE_SNAPSHOT)
        val plan = SyncExecutionPlan(listOf(upload, localTrash, snapshot))

        val skipped = SyncRunCompletion.skippedAfterRegularExit(
            plan = plan,
            operationResults = listOf(SyncOperationResult(upload, SyncOperationStatus.SUCCESS)),
            directErrors = listOf("远程目录不可用"),
            cancelled = false
        )

        assertEquals(listOf(localTrash.id, snapshot.id), skipped.map { it.operation.id })
        assertEquals(listOf(SyncOperationStatus.SKIPPED, SyncOperationStatus.SKIPPED), skipped.map { it.status })
        assertEquals(listOf("同步失败，未执行", "同步失败，未执行"), skipped.map { it.message })
    }

    @Test
    fun cancellationSkipsUnfinishedOperationsAsCancelled() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val localTrash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
        val plan = SyncExecutionPlan(listOf(upload, localTrash))

        val skipped = SyncRunCompletion.skippedAfterRegularExit(
            plan = plan,
            operationResults = listOf(SyncOperationResult(upload, SyncOperationStatus.SUCCESS)),
            directErrors = emptyList(),
            cancelled = true
        )

        assertEquals(listOf(localTrash.id), skipped.map { it.operation.id })
        assertEquals(listOf(SyncOperationStatus.SKIPPED), skipped.map { it.status })
        assertEquals(listOf("同步已取消，未执行"), skipped.map { it.message })
    }

    @Test
    fun cancellationDoesNotTreatMismatchedResultAsCompleted() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val localTrash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
        val plan = SyncExecutionPlan(listOf(upload, localTrash))
        val resultFromOtherRule = upload.copy(ruleId = "r2")

        val skipped = SyncRunCompletion.skippedAfterRegularExit(
            plan = plan,
            operationResults = listOf(SyncOperationResult(resultFromOtherRule, SyncOperationStatus.SUCCESS)),
            directErrors = emptyList(),
            cancelled = true
        )

        assertEquals(listOf(upload.id, localTrash.id), skipped.map { it.operation.id })
        assertEquals(listOf(SyncOperationStatus.SKIPPED, SyncOperationStatus.SKIPPED), skipped.map { it.status })
        assertEquals(listOf("同步已取消，未执行", "同步已取消，未执行"), skipped.map { it.message })
    }

    @Test
    fun pendingAuthorizationSkipsUnfinishedOperationsAsFailed() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val localTrash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
        val snapshot = operation("snapshot", SyncOperationType.WRITE_SNAPSHOT)
        val plan = SyncExecutionPlan(listOf(upload, localTrash, snapshot))

        val skipped = SyncRunCompletion.skippedAfterRegularExit(
            plan = plan,
            operationResults = listOf(
                SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                SyncOperationResult(localTrash, SyncOperationStatus.PENDING_AUTHORIZATION, "等待系统回收站确认：1 个文件")
            ),
            directErrors = emptyList(),
            cancelled = false
        )

        assertEquals(listOf(snapshot.id), skipped.map { it.operation.id })
        assertEquals(listOf(SyncOperationStatus.SKIPPED), skipped.map { it.status })
        assertEquals(listOf("同步失败，未执行"), skipped.map { it.message })
    }

    @Test
    fun skippedOperationSkipsRemainingOperationsAsFailed() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val localTrash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
        val snapshot = operation("snapshot", SyncOperationType.WRITE_SNAPSHOT)
        val plan = SyncExecutionPlan(listOf(upload, localTrash, snapshot))

        val skipped = SyncRunCompletion.skippedAfterRegularExit(
            plan = plan,
            operationResults = listOf(
                SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                SyncOperationResult(localTrash, SyncOperationStatus.SKIPPED, "前置操作未成功，已跳过")
            ),
            directErrors = emptyList(),
            cancelled = false
        )

        assertEquals(listOf(snapshot.id), skipped.map { it.operation.id })
        assertEquals(listOf(SyncOperationStatus.SKIPPED), skipped.map { it.status })
        assertEquals(listOf("同步失败，未执行"), skipped.map { it.message })
    }

    @Test
    fun executionFailureSkipsRemainingSourceTrashAndSnapshot() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val localTrash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
        val snapshot = operation("snapshot", SyncOperationType.WRITE_SNAPSHOT)
        val plan = SyncExecutionPlan(listOf(upload, localTrash, snapshot))

        val skipped = SyncRunCompletion.skippedAfterExecutionFailure(
            plan = plan,
            operationResults = listOf(SyncOperationResult(upload, SyncOperationStatus.SUCCESS))
        )

        assertEquals(listOf(localTrash.id, snapshot.id), skipped.map { it.operation.id })
        assertEquals(listOf(SyncOperationStatus.SKIPPED, SyncOperationStatus.SKIPPED), skipped.map { it.status })
        assertEquals(listOf("同步失败，未执行", "同步失败，未执行"), skipped.map { it.message })
    }

    @Test
    fun executionFailureDoesNotTreatMismatchedResultAsCompleted() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val snapshot = operation("snapshot", SyncOperationType.WRITE_SNAPSHOT)
        val plan = SyncExecutionPlan(listOf(upload, snapshot))
        val resultFromOtherTarget = upload.copy(targetId = "album:other")

        val skipped = SyncRunCompletion.skippedAfterExecutionFailure(
            plan = plan,
            operationResults = listOf(SyncOperationResult(resultFromOtherTarget, SyncOperationStatus.SUCCESS))
        )

        assertEquals(listOf(upload.id, snapshot.id), skipped.map { it.operation.id })
        assertEquals(listOf(SyncOperationStatus.SKIPPED, SyncOperationStatus.SKIPPED), skipped.map { it.status })
        assertEquals(listOf("同步失败，未执行", "同步失败，未执行"), skipped.map { it.message })
    }

    @Test
    fun planErrorsSkipEveryPlannedOperation() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val localTrash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
        val plan = SyncExecutionPlan(listOf(upload, localTrash))

        val skipped = SyncRunCompletion.skippedAfterPlanErrors(plan)

        assertEquals(listOf(upload.id, localTrash.id), skipped.map { it.operation.id })
        assertEquals(listOf(SyncOperationStatus.SKIPPED, SyncOperationStatus.SKIPPED), skipped.map { it.status })
        assertEquals(listOf("同步计划存在错误，未执行", "同步计划存在错误，未执行"), skipped.map { it.message })
    }

    private fun operation(path: String, type: SyncOperationType) = SyncOperation(
        type = type,
        riskType = riskType(type),
        ruleId = "r1",
        accountId = "a1",
        targetId = "album:camera",
        targetName = "Camera",
        sourcePath = path.takeUnless { type == SyncOperationType.WRITE_SNAPSHOT },
        destinationPath = "/Camera/$path".takeUnless { type == SyncOperationType.TRASH_LOCAL || type == SyncOperationType.WRITE_SNAPSHOT },
        displayName = path,
        size = if (type == SyncOperationType.WRITE_SNAPSHOT) 0L else 10L
    )

    private fun riskType(type: SyncOperationType): SyncRiskType = when (type) {
        SyncOperationType.TRASH_LOCAL,
        SyncOperationType.TRASH_REMOTE -> SyncRiskType.SOURCE_TRASH
        SyncOperationType.WRITE_SNAPSHOT -> SyncRiskType.SNAPSHOT
        SyncOperationType.CONFLICT_COPY -> SyncRiskType.CONFLICT
        SyncOperationType.UPLOAD_LOCAL_TO_REMOTE,
        SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL -> SyncRiskType.COPY
    }
}
