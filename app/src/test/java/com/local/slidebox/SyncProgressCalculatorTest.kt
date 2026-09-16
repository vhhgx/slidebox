package com.local.slidebox

import com.local.slidebox.data.sync.SyncOperation
import com.local.slidebox.data.sync.SyncOperationResult
import com.local.slidebox.data.sync.SyncOperationStatus
import com.local.slidebox.data.sync.SyncOperationType
import com.local.slidebox.data.sync.SyncProgressCalculator
import com.local.slidebox.data.sync.SyncRiskType
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncProgressCalculatorTest {
    @Test
    fun completedOpsCountEverySettledOperation() {
        val results = listOf(
            SyncOperationResult(operation("a.jpg", 10, SyncOperationType.UPLOAD_LOCAL_TO_REMOTE), SyncOperationStatus.SUCCESS),
            SyncOperationResult(operation("b.jpg", 20, SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL), SyncOperationStatus.FAILED),
            SyncOperationResult(operation("c.jpg", 30, SyncOperationType.TRASH_REMOTE), SyncOperationStatus.CANCELLED),
            SyncOperationResult(operation("d.jpg", 40, SyncOperationType.TRASH_LOCAL), SyncOperationStatus.SKIPPED),
            SyncOperationResult(operation("e.jpg", 50, SyncOperationType.TRASH_LOCAL), SyncOperationStatus.PENDING_AUTHORIZATION)
        )

        assertEquals(5, SyncProgressCalculator.completedOps(results))
    }

    @Test
    fun completedOpsCountEachOperationOnlyOnce() {
        val upload = operation("a.jpg", 10, SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val sameIdOtherRule = upload.copy(ruleId = "r2")
        val results = listOf(
            SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
            SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
            SyncOperationResult(sameIdOtherRule, SyncOperationStatus.SUCCESS)
        )

        assertEquals(2, SyncProgressCalculator.completedOps(results))
    }

    @Test
    fun completedBytesOnlyCountSuccessfulOperations() {
        val results = listOf(
            SyncOperationResult(operation("a.jpg", 10, SyncOperationType.UPLOAD_LOCAL_TO_REMOTE), SyncOperationStatus.SUCCESS),
            SyncOperationResult(operation("b.jpg", 20, SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL), SyncOperationStatus.FAILED),
            SyncOperationResult(operation("c.jpg", 30, SyncOperationType.TRASH_REMOTE), SyncOperationStatus.SUCCESS)
        )

        assertEquals(40L, SyncProgressCalculator.completedBytes(results))
    }

    @Test
    fun completedBytesCountEachSuccessfulOperationOnlyOnce() {
        val upload = operation("a.jpg", 10, SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val sameIdOtherRule = upload.copy(ruleId = "r2")
        val results = listOf(
            SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
            SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
            SyncOperationResult(sameIdOtherRule, SyncOperationStatus.SUCCESS)
        )

        assertEquals(20L, SyncProgressCalculator.completedBytes(results))
    }

    @Test
    fun completedBytesDoNotGrowForZeroByteMetadataOperations() {
        val results = listOf(
            SyncOperationResult(operation("a.jpg", 10, SyncOperationType.UPLOAD_LOCAL_TO_REMOTE), SyncOperationStatus.SUCCESS),
            SyncOperationResult(operation("a.jpg", 0, SyncOperationType.CONFLICT_COPY), SyncOperationStatus.SUCCESS),
            SyncOperationResult(operation("snapshot", 0, SyncOperationType.WRITE_SNAPSHOT), SyncOperationStatus.SUCCESS)
        )

        assertEquals(10L, SyncProgressCalculator.completedBytes(results))
    }

    private fun operation(path: String, size: Long, type: SyncOperationType) = SyncOperation(
        type = type,
        riskType = riskType(type),
        ruleId = "r1",
        accountId = "a1",
        targetId = "album:camera",
        targetName = "Camera",
        sourcePath = path,
        destinationPath = "/Camera/$path",
        displayName = path,
        size = size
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
