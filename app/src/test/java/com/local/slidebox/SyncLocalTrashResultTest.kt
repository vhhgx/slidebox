package com.local.slidebox

import com.local.slidebox.data.sync.SyncLocalTrashResult
import com.local.slidebox.data.sync.SyncOperation
import com.local.slidebox.data.sync.SyncOperationStatus
import com.local.slidebox.data.sync.SyncOperationType
import com.local.slidebox.data.sync.SyncRiskType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class SyncLocalTrashResultTest {
    @Test
    fun missingEntryProducesFailedResult() {
        val operation = operation()

        val result = SyncLocalTrashResult.forDirectoryEntry(
            operation = operation,
            path = "Camera/a.jpg",
            entryExists = false,
            movedToTrash = false
        )

        assertSame(operation, result.operation)
        assertEquals(SyncOperationStatus.FAILED, result.status)
        assertEquals("本地文件不存在，无法移入回收站：Camera/a.jpg", result.message)
    }

    @Test
    fun successfulMoveProducesSuccessResultWithoutMessage() {
        val operation = operation()

        val result = SyncLocalTrashResult.forDirectoryEntry(
            operation = operation,
            path = "Camera/a.jpg",
            entryExists = true,
            movedToTrash = true
        )

        assertSame(operation, result.operation)
        assertEquals(SyncOperationStatus.SUCCESS, result.status)
        assertNull(result.message)
    }

    @Test
    fun failedMoveProducesFailedResultAndKeepsSourceFileMessage() {
        val operation = operation()

        val result = SyncLocalTrashResult.forDirectoryEntry(
            operation = operation,
            path = "Camera/a.jpg",
            entryExists = true,
            movedToTrash = false
        )

        assertSame(operation, result.operation)
        assertEquals(SyncOperationStatus.FAILED, result.status)
        assertEquals("无法移入本地回收站，源文件已保留：Camera/a.jpg", result.message)
    }

    private fun operation() = SyncOperation(
        type = SyncOperationType.TRASH_LOCAL,
        riskType = SyncRiskType.SOURCE_TRASH,
        ruleId = "rule-1",
        accountId = "account-1",
        targetId = "dir:camera",
        targetName = "Camera",
        sourcePath = "Camera/a.jpg",
        destinationPath = null,
        displayName = "a.jpg",
        size = 10L
    )
}
