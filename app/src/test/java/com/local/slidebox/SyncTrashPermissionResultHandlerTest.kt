package com.local.slidebox

import com.local.slidebox.data.sync.SyncOperation
import com.local.slidebox.data.sync.SyncMediaTrashResolution
import com.local.slidebox.data.sync.SyncOperationResult
import com.local.slidebox.data.sync.SyncOperationStatus
import com.local.slidebox.data.sync.SyncOperationType
import com.local.slidebox.data.sync.SyncPlanSummary
import com.local.slidebox.data.sync.SyncRetryPlan
import com.local.slidebox.data.sync.SyncRiskType
import com.local.slidebox.data.sync.SyncRunResult
import com.local.slidebox.data.sync.SyncRunStatus
import com.local.slidebox.data.sync.SyncTrashPermissionResultHandler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class SyncTrashPermissionResultHandlerTest {
    @Test
    fun verifiedResolutionOnlyConfirmsUrisActuallyInSystemTrash() {
        val first = operation().copy(id = "first", displayName = "a.jpg", sourcePath = "a.jpg")
        val second = operation().copy(id = "second", displayName = "b.jpg", sourcePath = "b.jpg")
        val result = runResult(SyncRetryPlan(operations = emptyList())).copy(
            summary = SyncPlanSummary(pendingAuthorization = 2),
            pendingTrashCount = 2,
            operationResults = listOf(
                SyncOperationResult(first, SyncOperationStatus.PENDING_AUTHORIZATION, "等待系统回收站确认"),
                SyncOperationResult(second, SyncOperationStatus.PENDING_AUTHORIZATION, "等待系统回收站确认")
            )
        )

        val update = SyncTrashPermissionResultHandler.applyResolution(
            result,
            SyncMediaTrashResolution(
                confirmedOperationIds = setOf("first"),
                failedOperationMessages = mapOf("second" to "照片仍然可见")
            )
        )

        assertEquals(
            listOf(SyncOperationStatus.SUCCESS, SyncOperationStatus.FAILED),
            update.result.operationResults.map { it.status }
        )
        assertEquals(1, update.result.summary.localTrash)
        assertEquals(0, update.result.summary.pendingAuthorization)
        assertEquals("照片仍然可见", update.error)
    }

    @Test
    fun unverifiableResolutionKeepsAuthorizationPending() {
        val result = runResult(SyncRetryPlan(operations = emptyList()))

        val update = SyncTrashPermissionResultHandler.applyResolution(
            result,
            SyncMediaTrashResolution(
                unresolvedOperationMessages = mapOf(
                    result.operationResults.single().operation.id to "媒体库暂时不可读"
                )
            )
        )

        assertEquals(SyncOperationStatus.PENDING_AUTHORIZATION, update.result.operationResults.single().status)
        assertEquals(1, update.result.summary.pendingAuthorization)
        assertEquals("媒体库暂时不可读", update.error)
    }

    @Test
    fun grantedTrashPermissionClearsPendingRequestAndRetryPlan() {
        val retryPlan = SyncRetryPlan(operations = listOf(operation()))
        val result = runResult(retryPlan)

        val update = SyncTrashPermissionResultHandler.apply(result, granted = true)

        assertEquals("系统回收站请求已确认，请重新同步以刷新快照", update.result.message)
        assertNull(update.result.pendingTrashIntent)
        assertEquals(0, update.result.pendingTrashCount)
        assertNull(update.result.retryPlan)
        assertNull(update.error)
        assertEquals(result.status, update.result.status)
        assertEquals(0, update.result.summary.pendingAuthorization)
        assertEquals(1, update.result.summary.localTrash)
        assertEquals(listOf("远程扫描警告"), update.result.errors)
        assertEquals(listOf(SyncOperationStatus.SUCCESS), update.result.operationResults.map { it.status })
        assertEquals(listOf("系统回收站请求已确认"), update.result.operationResults.map { it.message })
    }

    @Test
    fun cancelledTrashPermissionMarksPendingTrashFailedAndKeepsRetryPlan() {
        val retryPlan = SyncRetryPlan(operations = listOf(operation()))
        val result = runResult(retryPlan)

        val update = SyncTrashPermissionResultHandler.apply(result, granted = false)

        assertEquals("回收站操作已取消，源端未标记为已回收", update.result.message)
        assertNull(update.result.pendingTrashIntent)
        assertEquals(0, update.result.pendingTrashCount)
        assertSame(retryPlan, update.result.retryPlan)
        assertEquals("回收站操作已取消，源端未标记为已回收", update.error)
        assertEquals(result.status, update.result.status)
        assertEquals(0, update.result.summary.pendingAuthorization)
        assertEquals(0, update.result.summary.localTrash)
        assertEquals(listOf("回收站操作已取消，源端未标记为已回收", "远程扫描警告"), update.result.errors)
        assertEquals(listOf(SyncOperationStatus.FAILED), update.result.operationResults.map { it.status })
        assertEquals(listOf("回收站操作已取消，源端未标记为已回收"), update.result.operationResults.map { it.message })
    }

    @Test
    fun trashPermissionResultDoesNotRewriteNonTrashPendingAuthorization() {
        val trash = operation()
        val upload = operation().copy(
            type = SyncOperationType.UPLOAD_LOCAL_TO_REMOTE,
            riskType = SyncRiskType.COPY,
            destinationPath = "/Camera/a.jpg"
        )
        val result = runResult(SyncRetryPlan(operations = listOf(trash))).copy(
            summary = SyncPlanSummary(uploads = 1, pendingAuthorization = 2),
            errors = listOf(
                "Camera · account-1：a.jpg：本地回收：等待系统回收站确认：1 个文件",
                "Camera · account-1：a.jpg：上传：等待上传授权",
                "等待上传授权"
            ),
            operationResults = listOf(
                SyncOperationResult(trash, SyncOperationStatus.PENDING_AUTHORIZATION, "等待系统回收站确认：1 个文件"),
                SyncOperationResult(upload, SyncOperationStatus.PENDING_AUTHORIZATION, "等待上传授权")
            )
        )

        val update = SyncTrashPermissionResultHandler.apply(result, granted = true)

        assertEquals(1, update.result.summary.localTrash)
        assertEquals(1, update.result.summary.pendingAuthorization)
        assertEquals(
            listOf(SyncOperationStatus.SUCCESS, SyncOperationStatus.PENDING_AUTHORIZATION),
            update.result.operationResults.map { it.status }
        )
        assertEquals(
            listOf("系统回收站请求已确认", "等待上传授权"),
            update.result.operationResults.map { it.message }
        )
        assertEquals(
            listOf("Camera · account-1：a.jpg：上传：等待上传授权", "等待上传授权"),
            update.result.errors
        )
    }

    @Test
    fun trashPermissionFallbackCountIsIgnoredWhenStructuredResultsAreNotTrashAuthorization() {
        val upload = operation().copy(
            type = SyncOperationType.UPLOAD_LOCAL_TO_REMOTE,
            riskType = SyncRiskType.COPY,
            destinationPath = "/Camera/a.jpg"
        )
        val result = runResult(SyncRetryPlan(operations = emptyList())).copy(
            summary = SyncPlanSummary(uploads = 1, pendingAuthorization = 1),
            errors = listOf("Camera · account-1：a.jpg：上传：等待上传授权"),
            pendingTrashCount = 1,
            operationResults = listOf(
                SyncOperationResult(upload, SyncOperationStatus.PENDING_AUTHORIZATION, "等待上传授权")
            )
        )

        val update = SyncTrashPermissionResultHandler.apply(result, granted = true)

        assertEquals(0, update.result.summary.localTrash)
        assertEquals(1, update.result.summary.pendingAuthorization)
        assertEquals(listOf(SyncOperationStatus.PENDING_AUTHORIZATION), update.result.operationResults.map { it.status })
        assertEquals(listOf("Camera · account-1：a.jpg：上传：等待上传授权"), update.result.errors)
    }

    @Test
    fun permissionResultOnlyUpdatesTheCurrentAuthorizationBatch() {
        val first = operation().copy(id = "first", displayName = "a.jpg", sourcePath = "a.jpg")
        val second = operation().copy(id = "second", displayName = "b.jpg", sourcePath = "b.jpg")
        val result = runResult(SyncRetryPlan(operations = emptyList())).copy(
            summary = SyncPlanSummary(pendingAuthorization = 2),
            pendingTrashCount = 2,
            operationResults = listOf(
                SyncOperationResult(first, SyncOperationStatus.PENDING_AUTHORIZATION, "等待系统回收站确认"),
                SyncOperationResult(second, SyncOperationStatus.PENDING_AUTHORIZATION, "等待系统回收站确认")
            )
        )

        val update = SyncTrashPermissionResultHandler.apply(
            result,
            granted = true,
            operationIds = setOf("first")
        )

        assertEquals(
            listOf(SyncOperationStatus.SUCCESS, SyncOperationStatus.PENDING_AUTHORIZATION),
            update.result.operationResults.map { it.status }
        )
        assertEquals(1, update.result.summary.localTrash)
        assertEquals(1, update.result.summary.pendingAuthorization)
        assertEquals(1, update.result.pendingTrashCount)
    }

    @Test
    fun verifiedReturnReplacesThePendingFailureAndNeverHidesUnrelatedErrors() {
        val pending = runResult(SyncRetryPlan(operations = emptyList()))
        val resolution = SyncMediaTrashResolution(confirmedOperationIds = setOf(pending.operationResults.single().operation.id))
        val resolved = SyncTrashPermissionResultHandler.applyResolution(
            pending.copy(errors = pending.errors.dropLast(1)), resolution
        ).result
        assertEquals(SyncRunStatus.COMPLETED, resolved.status)
        assertEquals(1, resolved.summary.localTrash)
        assertEquals(emptyList<String>(), resolved.errors)
        assertNull(resolved.retryPlan)
        val warning = SyncTrashPermissionResultHandler.applyResolution(pending, resolution).result
        assertEquals(SyncRunStatus.FAILED, warning.status)
        assertEquals(listOf("远程扫描警告"), warning.errors)
    }

    @Test
    fun userDecliningTrashLeavesVerifiedUploadsOutOfRetry() {
        val original = runResult(SyncRetryPlan(operations = listOf(operation())))
        val pending = original.copy(errors = original.errors.dropLast(1))
        val declined = SyncTrashPermissionResultHandler.applyResolution(
            pending, SyncMediaTrashResolution(keptOperationIds = setOf(pending.operationResults.single().operation.id))
        ).result
        assertEquals(SyncRunStatus.ORIGINALS_KEPT, declined.status)
        assertEquals(1, declined.summary.uploads)
        assertEquals(0, declined.summary.localTrash)
        assertEquals(0, declined.summary.pendingAuthorization)
        assertEquals(SyncOperationStatus.CANCELLED, declined.operationResults.single().status)
        assertNull(declined.retryPlan)
        assertEquals(emptyList<String>(), declined.errors)
    }

    @Test
    fun unrelatedOrUnverifiableSystemResultsCannotResolvePendingFiles() {
        val pending = runResult(SyncRetryPlan(operations = emptyList()))
        val unchanged = SyncTrashPermissionResultHandler.applyResolution(
            pending, SyncMediaTrashResolution(confirmedOperationIds = setOf("not-this-photo"))
        ).result
        assertEquals(SyncRunStatus.FAILED, unchanged.status)
        assertEquals(0, unchanged.summary.localTrash)
        assertEquals(1, unchanged.summary.pendingAuthorization)
        assertEquals(1, unchanged.pendingTrashCount)
    }

    private fun runResult(retryPlan: SyncRetryPlan) = SyncRunResult(
        accountId = "account-1",
        targetId = "album:camera",
        status = SyncRunStatus.FAILED,
        summary = SyncPlanSummary(uploads = 1, pendingAuthorization = 1),
        message = "等待系统回收站确认：1 个文件",
        errors = listOf(
            "Camera · account-1：a.jpg：本地回收：等待系统回收站确认：1 个文件",
            "等待系统回收站确认：1 个文件",
            "远程扫描警告"
        ),
        pendingTrashCount = 1,
        operationResults = listOf(
            SyncOperationResult(
                operation(),
                SyncOperationStatus.PENDING_AUTHORIZATION,
                "等待系统回收站确认：1 个文件"
            )
        ),
        retryPlan = retryPlan
    )

    private fun operation() = SyncOperation(
        type = SyncOperationType.TRASH_LOCAL,
        riskType = SyncRiskType.SOURCE_TRASH,
        ruleId = "rule-1",
        accountId = "account-1",
        targetId = "album:camera",
        targetName = "Camera",
        sourcePath = "a.jpg",
        destinationPath = null,
        displayName = "a.jpg",
        size = 10L
    )
}
