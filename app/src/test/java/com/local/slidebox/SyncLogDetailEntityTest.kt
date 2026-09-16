package com.local.slidebox

import com.local.slidebox.data.db.shouldPersistAsLogDetail
import com.local.slidebox.data.db.toLogDetailEntity
import com.local.slidebox.data.db.toLogDetailEntities
import com.local.slidebox.data.db.toOperationResult
import com.local.slidebox.data.sync.SyncExecutionPlan
import com.local.slidebox.data.sync.SyncMode
import com.local.slidebox.data.sync.SyncOperation
import com.local.slidebox.data.sync.SyncOperationResult
import com.local.slidebox.data.sync.SyncOperationStatus
import com.local.slidebox.data.sync.SyncOperationType
import com.local.slidebox.data.sync.SyncRetryPlanner
import com.local.slidebox.data.sync.SyncRiskType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncLogDetailEntityTest {
    @Test
    fun failedOperationPersistsAsFileLevelLogDetail() {
        val result = SyncOperationResult(
            operation = operation(
                type = SyncOperationType.UPLOAD_LOCAL_TO_REMOTE,
                sourcePath = "Camera/a.jpg",
                destinationPath = "/backup/a.jpg"
            ),
            status = SyncOperationStatus.FAILED,
            message = "上传失败"
        )

        assertTrue(result.shouldPersistAsLogDetail())

        val detail = result.toLogDetailEntity(logId = "log-1", sortOrder = 2)

        assertEquals("log-1:op-1:2", detail.id)
        assertEquals("log-1", detail.logId)
        assertEquals(2, detail.sortOrder)
        assertEquals("op-1", detail.operationId)
        assertEquals("rule-1", detail.ruleId)
        assertEquals("account-1", detail.accountId)
        assertEquals("NAS", detail.accountName)
        assertEquals("target-1", detail.targetId)
        assertEquals("Camera", detail.targetName)
        assertEquals("UPLOAD_LOCAL_TO_REMOTE", detail.operationType)
        assertEquals("COPY", detail.riskType)
        assertEquals("FAILED", detail.status)
        assertEquals("a.jpg", detail.displayName)
        assertEquals("Camera/a.jpg", detail.sourcePath)
        assertEquals("/backup/a.jpg", detail.destinationPath)
        assertEquals(12L, detail.size)
        assertEquals("", detail.prerequisiteOperationIds)
        assertEquals("上传失败", detail.message)
    }

    @Test
    fun successfulCopyOperationDoesNotPersistAsDetail() {
        val result = SyncOperationResult(
            operation = operation(type = SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL),
            status = SyncOperationStatus.SUCCESS
        )

        assertFalse(result.shouldPersistAsLogDetail())
    }

    @Test
    fun successfulConflictCopyPersistsAsDetail() {
        val result = SyncOperationResult(
            operation = operation(type = SyncOperationType.CONFLICT_COPY),
            status = SyncOperationStatus.SUCCESS
        )

        assertTrue(result.shouldPersistAsLogDetail())
    }

    @Test
    fun sourceTrashFailurePersistsSuccessfulCopyPrerequisite() {
        val upload = operation(
            id = "upload-1",
            type = SyncOperationType.UPLOAD_LOCAL_TO_REMOTE,
            sourcePath = "Camera/a.jpg",
            destinationPath = "/backup/a.jpg"
        )
        val trash = operation(
            id = "trash-1",
            type = SyncOperationType.TRASH_LOCAL,
            sourcePath = "Camera/a.jpg",
            destinationPath = null,
            prerequisiteOperationIds = setOf(upload.id)
        )

        val details = listOf(
            SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
            SyncOperationResult(trash, SyncOperationStatus.FAILED, "本地回收失败，源文件已保留")
        ).toLogDetailEntities("log-1")

        assertEquals(listOf("upload-1", "trash-1"), details.map { it.operationId })
        assertEquals(listOf("SUCCESS", "FAILED"), details.map { it.status })
        assertEquals(upload.id, details.single { it.operationId == "trash-1" }.prerequisiteOperationIds)
    }

    @Test
    fun logDetailCanRestoreOperationResultForRetryPlanner() {
        val source = SyncOperationResult(
            operation = operation(
                type = SyncOperationType.TRASH_REMOTE,
                sourcePath = "/backup/a.jpg",
                destinationPath = null,
                prerequisiteOperationIds = setOf("download-1")
            ),
            status = SyncOperationStatus.FAILED,
            message = "远程回收失败，源文件已保留"
        )
        val detail = source.toLogDetailEntity("log-1", 0)

        val restored = detail.toOperationResult()

        assertNotNull(restored)
        assertEquals(source.operation, restored!!.operation)
        assertEquals(source.status, restored.status)
        assertEquals(source.message, restored.message)
    }

    @Test
    fun restoredHistoryDetailsCanGenerateSafeSourceTrashRetryPlan() {
        val upload = operation(
            id = "upload-1",
            type = SyncOperationType.UPLOAD_LOCAL_TO_REMOTE,
            sourcePath = "Camera/a.jpg",
            destinationPath = "/backup/a.jpg"
        )
        val trash = operation(
            id = "trash-1",
            type = SyncOperationType.TRASH_LOCAL,
            sourcePath = "Camera/a.jpg",
            destinationPath = null,
            prerequisiteOperationIds = setOf(upload.id)
        )
        val details = listOf(
            SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
            SyncOperationResult(trash, SyncOperationStatus.FAILED, "本地回收失败，源文件已保留")
        ).toLogDetailEntities("log-1")
        val restoredResults = details.mapNotNull { it.toOperationResult() }
        val restoredOperations = restoredResults.map { it.operation }

        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(
                operations = restoredOperations,
                ruleModesById = mapOf("rule-1" to SyncMode.PHONE_TO_REMOTE_MOVE)
            ),
            operationResults = restoredResults
        )

        assertEquals(listOf("trash-1"), retryPlan.operations.map { it.id })
        assertEquals(1, retryPlan.verificationRequirements.size)
        assertEquals("trash-1", retryPlan.verificationRequirements.single().retryOperationId)
        assertEquals("upload-1", retryPlan.verificationRequirements.single().prerequisiteOperationId)
    }

    private fun operation(
        id: String = "op-1",
        type: SyncOperationType,
        sourcePath: String? = "/remote/a.jpg",
        destinationPath: String? = "Camera/a.jpg",
        prerequisiteOperationIds: Set<String> = emptySet()
    ): SyncOperation = SyncOperation(
        id = id,
        type = type,
        riskType = when (type) {
            SyncOperationType.TRASH_LOCAL, SyncOperationType.TRASH_REMOTE -> SyncRiskType.SOURCE_TRASH
            SyncOperationType.WRITE_SNAPSHOT -> SyncRiskType.SNAPSHOT
            SyncOperationType.CONFLICT_COPY -> SyncRiskType.CONFLICT
            else -> SyncRiskType.COPY
        },
        ruleId = "rule-1",
        accountId = "account-1",
        accountName = "NAS",
        targetId = "target-1",
        targetName = "Camera",
        sourcePath = sourcePath,
        destinationPath = destinationPath,
        displayName = "a.jpg",
        size = 12L,
        prerequisiteOperationIds = prerequisiteOperationIds
    )
}
