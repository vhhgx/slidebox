package com.local.slidebox

import com.local.slidebox.data.sync.SyncOperation
import com.local.slidebox.data.sync.SyncOperationResult
import com.local.slidebox.data.sync.SyncOperationStatus
import com.local.slidebox.data.sync.SyncOperationType
import com.local.slidebox.data.sync.SyncPlanSummary
import com.local.slidebox.data.sync.SyncRiskType
import com.local.slidebox.data.sync.SyncRunFinalizer
import com.local.slidebox.data.sync.SyncRunStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncRunFinalizerTest {
    @Test
    fun logFailureDowngradesCompletedRunToFailed() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)

        val audit = SyncRunFinalizer.finalize(
            operationResults = listOf(SyncOperationResult(upload, SyncOperationStatus.SUCCESS)),
            directErrors = emptyList(),
            fallbackSummary = SyncPlanSummary(),
            cancelled = false,
            logError = "写入同步日志失败：database closed"
        )

        assertEquals(SyncRunStatus.FAILED, audit.status)
        assertEquals("写入同步日志失败：database closed", audit.message)
        assertEquals(listOf("写入同步日志失败：database closed"), audit.errors)
        assertEquals(1, audit.summary.uploads)
    }

    @Test
    fun logFailureDoesNotReplaceCancelledMessage() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)

        val audit = SyncRunFinalizer.finalize(
            operationResults = listOf(SyncOperationResult(upload, SyncOperationStatus.SKIPPED, "同步已取消，未执行")),
            directErrors = emptyList(),
            fallbackSummary = SyncPlanSummary(),
            cancelled = true,
            logError = "写入同步日志失败：database closed"
        )

        assertEquals(SyncRunStatus.FAILED, audit.status)
        assertEquals("同步已取消", audit.message)
        assertEquals(listOf("写入同步日志失败：database closed"), audit.errors)
        assertEquals(1, audit.summary.skipped)
    }

    @Test
    fun operationFailureMessageKeepsPriorityOverLogFailure() {
        val trash = operation("a.jpg", SyncOperationType.TRASH_REMOTE)

        val audit = SyncRunFinalizer.finalize(
            operationResults = listOf(SyncOperationResult(trash, SyncOperationStatus.FAILED, "远程回收失败，源文件已保留")),
            directErrors = emptyList(),
            fallbackSummary = SyncPlanSummary(),
            cancelled = false,
            logError = "写入同步日志失败：database closed"
        )

        assertEquals(SyncRunStatus.FAILED, audit.status)
        assertEquals("Camera · a1：a.jpg：远程回收：远程回收失败，源文件已保留", audit.message)
        assertEquals(
            listOf("Camera · a1：a.jpg：远程回收：远程回收失败，源文件已保留", "写入同步日志失败：database closed"),
            audit.errors
        )
    }

    private fun operation(path: String, type: SyncOperationType) = SyncOperation(
        type = type,
        riskType = riskType(type),
        ruleId = "r1",
        accountId = "a1",
        targetId = "album:camera",
        targetName = "Camera",
        sourcePath = path,
        destinationPath = "/Camera/$path",
        displayName = path,
        size = 10L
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
