package com.local.slidebox

import com.local.slidebox.data.sync.SyncOperation
import com.local.slidebox.data.sync.SyncOperationStatus
import com.local.slidebox.data.sync.SyncOperationType
import com.local.slidebox.data.sync.SyncRemoteTrashResult
import com.local.slidebox.data.sync.SyncRiskType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class SyncRemoteTrashResultTest {
    @Test
    fun successfulMoveProducesSuccessResultWithoutMessage() {
        val operation = operation()

        val result = SyncRemoteTrashResult.forRemoteEntry(
            operation = operation,
            path = "/Camera/a.jpg",
            movedToTrash = true
        )

        assertSame(operation, result.operation)
        assertEquals(SyncOperationStatus.SUCCESS, result.status)
        assertNull(result.message)
    }

    @Test
    fun failedMoveProducesFailedResultAndKeepsSourceFileMessage() {
        val operation = operation()

        val result = SyncRemoteTrashResult.forRemoteEntry(
            operation = operation,
            path = "/Camera/a.jpg",
            movedToTrash = false
        )

        assertSame(operation, result.operation)
        assertEquals(SyncOperationStatus.FAILED, result.status)
        assertEquals("远程回收失败，源文件已保留：/Camera/a.jpg", result.message)
    }

    private fun operation() = SyncOperation(
        type = SyncOperationType.TRASH_REMOTE,
        riskType = SyncRiskType.SOURCE_TRASH,
        ruleId = "rule-1",
        accountId = "account-1",
        targetId = "album:camera",
        targetName = "Camera",
        sourcePath = "/Camera/a.jpg",
        destinationPath = null,
        displayName = "a.jpg",
        size = 10L
    )
}
