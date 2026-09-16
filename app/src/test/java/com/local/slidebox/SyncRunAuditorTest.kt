package com.local.slidebox

import com.local.slidebox.data.sync.SyncOperation
import com.local.slidebox.data.sync.SyncOperationResult
import com.local.slidebox.data.sync.SyncOperationStatus
import com.local.slidebox.data.sync.SyncOperationType
import com.local.slidebox.data.sync.SyncPlanSummary
import com.local.slidebox.data.sync.SyncRiskType
import com.local.slidebox.data.sync.SyncRunAuditor
import com.local.slidebox.data.sync.SyncRunStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncRunAuditorTest {
    @Test
    fun successfulOperationsProduceCompletedAudit() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)

        val audit = SyncRunAuditor.audit(
            operationResults = listOf(
                SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                SyncOperationResult(trash, SyncOperationStatus.SUCCESS)
            ),
            directErrors = emptyList(),
            fallbackSummary = SyncPlanSummary(),
            cancelled = false
        )

        assertEquals(SyncRunStatus.COMPLETED, audit.status)
        assertEquals("同步完成", audit.message)
        assertEquals(1, audit.summary.uploads)
        assertEquals(1, audit.summary.localTrash)
        assertEquals(emptyList<String>(), audit.errors)
    }

    @Test
    fun failedOperationProducesFailedAuditAndKeepsFallbackCounts() {
        val failed = operation("b.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)

        val audit = SyncRunAuditor.audit(
            operationResults = listOf(SyncOperationResult(failed, SyncOperationStatus.FAILED, "下载失败")),
            directErrors = listOf("远程扫描警告"),
            fallbackSummary = SyncPlanSummary(conflicts = 1),
            cancelled = false
        )

        assertEquals(SyncRunStatus.FAILED, audit.status)
        assertEquals("Camera · a1：b.jpg：下载：下载失败", audit.message)
        assertEquals(listOf("Camera · a1：b.jpg：下载：下载失败", "远程扫描警告"), audit.errors)
        assertEquals(1, audit.summary.conflicts)
    }

    @Test
    fun cancelledAuditUsesCancelledMessageAndCountsSkippedOperations() {
        val skipped = operation("c.jpg", SyncOperationType.TRASH_REMOTE)

        val audit = SyncRunAuditor.audit(
            operationResults = listOf(SyncOperationResult(skipped, SyncOperationStatus.SKIPPED, "前置失败")),
            directErrors = emptyList(),
            fallbackSummary = SyncPlanSummary(),
            cancelled = true
        )

        assertEquals(SyncRunStatus.FAILED, audit.status)
        assertEquals("同步已取消", audit.message)
        assertEquals(1, audit.summary.skipped)
    }

    @Test
    fun skippedOperationWithoutOtherErrorsProducesFailedAudit() {
        val skipped = operation("c.jpg", SyncOperationType.TRASH_LOCAL)

        val audit = SyncRunAuditor.audit(
            operationResults = listOf(SyncOperationResult(skipped, SyncOperationStatus.SKIPPED, "前置操作未成功，已跳过")),
            directErrors = emptyList(),
            fallbackSummary = SyncPlanSummary(),
            cancelled = false
        )

        assertEquals(SyncRunStatus.FAILED, audit.status)
        assertEquals("Camera · a1：c.jpg：本地回收：前置操作未成功，已跳过", audit.message)
        assertEquals(listOf("Camera · a1：c.jpg：本地回收：前置操作未成功，已跳过"), audit.errors)
        assertEquals(1, audit.summary.skipped)
    }

    @Test
    fun concreteFailureKeepsPriorityOverSkippedOperation() {
        val failedUpload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val skippedTrash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)

        val audit = SyncRunAuditor.audit(
            operationResults = listOf(
                SyncOperationResult(failedUpload, SyncOperationStatus.FAILED, "上传校验失败"),
                SyncOperationResult(skippedTrash, SyncOperationStatus.SKIPPED, "前置操作未成功，已跳过")
            ),
            directErrors = emptyList(),
            fallbackSummary = SyncPlanSummary(),
            cancelled = false
        )

        assertEquals(SyncRunStatus.FAILED, audit.status)
        assertEquals("Camera · a1：a.jpg：上传：上传校验失败", audit.message)
        assertEquals(listOf("Camera · a1：a.jpg：上传：上传校验失败"), audit.errors)
        assertEquals(1, audit.summary.skipped)
    }

    @Test
    fun pendingAuthorizationProducesFailedAuditWithoutCountingAsSkipped() {
        val pendingTrash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)

        val audit = SyncRunAuditor.audit(
            operationResults = listOf(
                SyncOperationResult(pendingTrash, SyncOperationStatus.PENDING_AUTHORIZATION, "等待系统回收站确认：1 个文件")
            ),
            directErrors = emptyList(),
            fallbackSummary = SyncPlanSummary(),
            cancelled = false
        )

        assertEquals(SyncRunStatus.FAILED, audit.status)
        assertEquals("Camera · a1：a.jpg：本地回收：等待系统回收站确认：1 个文件", audit.message)
        assertEquals(listOf("Camera · a1：a.jpg：本地回收：等待系统回收站确认：1 个文件"), audit.errors)
        assertEquals(0, audit.summary.skipped)
        assertEquals(1, audit.summary.pendingAuthorization)
    }

    @Test
    fun pendingAuthorizationHasPriorityOverSkippedOperation() {
        val pendingTrash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
        val skippedSnapshot = operation("snapshot", SyncOperationType.WRITE_SNAPSHOT)

        val audit = SyncRunAuditor.audit(
            operationResults = listOf(
                SyncOperationResult(pendingTrash, SyncOperationStatus.PENDING_AUTHORIZATION, "等待系统回收站确认：1 个文件"),
                SyncOperationResult(skippedSnapshot, SyncOperationStatus.SKIPPED, "同步失败，未执行")
            ),
            directErrors = emptyList(),
            fallbackSummary = SyncPlanSummary(),
            cancelled = false
        )

        assertEquals(SyncRunStatus.FAILED, audit.status)
        assertEquals("Camera · a1：a.jpg：本地回收：等待系统回收站确认：1 个文件", audit.message)
        assertEquals(listOf("Camera · a1：a.jpg：本地回收：等待系统回收站确认：1 个文件"), audit.errors)
        assertEquals(1, audit.summary.skipped)
        assertEquals(1, audit.summary.pendingAuthorization)
    }

    @Test
    fun incompleteSummaryCountsEachOperationOnlyOnce() {
        val skipped = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
        val skippedOtherRule = skipped.copy(ruleId = "r2")
        val pending = operation("b.jpg", SyncOperationType.TRASH_LOCAL)
        val pendingOtherRule = pending.copy(ruleId = "r2")

        val audit = SyncRunAuditor.audit(
            operationResults = listOf(
                SyncOperationResult(skipped, SyncOperationStatus.SKIPPED, "前置操作未成功，已跳过"),
                SyncOperationResult(skipped, SyncOperationStatus.SKIPPED, "前置操作未成功，已跳过"),
                SyncOperationResult(skippedOtherRule, SyncOperationStatus.SKIPPED, "前置操作未成功，已跳过"),
                SyncOperationResult(pending, SyncOperationStatus.PENDING_AUTHORIZATION, "等待系统回收站确认：1 个文件"),
                SyncOperationResult(pending, SyncOperationStatus.PENDING_AUTHORIZATION, "等待系统回收站确认：1 个文件"),
                SyncOperationResult(pendingOtherRule, SyncOperationStatus.PENDING_AUTHORIZATION, "等待系统回收站确认：1 个文件")
            ),
            directErrors = emptyList(),
            fallbackSummary = SyncPlanSummary(),
            cancelled = false
        )

        assertEquals(2, audit.summary.skipped)
        assertEquals(2, audit.summary.pendingAuthorization)
    }

    @Test
    fun structuredOperationErrorReplacesDuplicateDirectError() {
        val failed = operation("a.jpg", SyncOperationType.TRASH_REMOTE)

        val audit = SyncRunAuditor.audit(
            operationResults = listOf(SyncOperationResult(failed, SyncOperationStatus.FAILED, "远程回收失败，源文件已保留：/remote/a.jpg")),
            directErrors = listOf("远程回收失败，源文件已保留：/remote/a.jpg"),
            fallbackSummary = SyncPlanSummary(),
            cancelled = false
        )

        assertEquals(listOf("Camera · a1：a.jpg：远程回收：远程回收失败，源文件已保留：/remote/a.jpg"), audit.errors)
        assertEquals("Camera · a1：a.jpg：远程回收：远程回收失败，源文件已保留：/remote/a.jpg", audit.message)
    }

    @Test
    fun operationErrorKeepsPriorityOverUnrelatedDirectError() {
        val failed = operation("b.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)

        val audit = SyncRunAuditor.audit(
            operationResults = listOf(SyncOperationResult(failed, SyncOperationStatus.FAILED, "下载失败")),
            directErrors = listOf("远程扫描警告"),
            fallbackSummary = SyncPlanSummary(),
            cancelled = false
        )

        assertEquals(listOf("Camera · a1：b.jpg：下载：下载失败", "远程扫描警告"), audit.errors)
        assertEquals("Camera · a1：b.jpg：下载：下载失败", audit.message)
    }

    @Test
    fun sourceTrashFailureHasPriorityOverCopyFailure() {
        val download = operation("download.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)
        val remoteTrash = operation("remote.jpg", SyncOperationType.TRASH_REMOTE)

        val audit = SyncRunAuditor.audit(
            operationResults = listOf(
                SyncOperationResult(download, SyncOperationStatus.FAILED, "下载失败"),
                SyncOperationResult(remoteTrash, SyncOperationStatus.FAILED, "远程回收失败，源文件已保留")
            ),
            directErrors = emptyList(),
            fallbackSummary = SyncPlanSummary(),
            cancelled = false
        )

        assertEquals(
            listOf(
                "Camera · a1：remote.jpg：远程回收：远程回收失败，源文件已保留",
                "Camera · a1：download.jpg：下载：下载失败"
            ),
            audit.errors
        )
        assertEquals("Camera · a1：remote.jpg：远程回收：远程回收失败，源文件已保留", audit.message)
    }

    @Test
    fun planErrorAuditKeepsPlanCountsAndSkippedCount() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val localTrash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)

        val audit = SyncRunAuditor.audit(
            operationResults = listOf(
                SyncOperationResult(upload, SyncOperationStatus.SKIPPED, "同步计划存在错误，未执行"),
                SyncOperationResult(localTrash, SyncOperationStatus.SKIPPED, "同步计划存在错误，未执行")
            ),
            directErrors = listOf("Camera：/Camera/.slidebox_trash：远程路径不能位于 .slidebox_trash 回收目录"),
            fallbackSummary = SyncPlanSummary(uploads = 1, localTrash = 1),
            cancelled = false
        )

        assertEquals(SyncRunStatus.FAILED, audit.status)
        assertEquals("Camera：/Camera/.slidebox_trash：远程路径不能位于 .slidebox_trash 回收目录", audit.message)
        assertEquals(1, audit.summary.uploads)
        assertEquals(1, audit.summary.localTrash)
        assertEquals(2, audit.summary.skipped)
        assertEquals(
            listOf("Camera：/Camera/.slidebox_trash：远程路径不能位于 .slidebox_trash 回收目录"),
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
