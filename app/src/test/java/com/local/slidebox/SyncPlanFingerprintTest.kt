package com.local.slidebox

import com.local.slidebox.data.sync.SyncExecutionPlan
import com.local.slidebox.data.sync.SyncOperation
import com.local.slidebox.data.sync.SyncOperationType
import com.local.slidebox.data.sync.SyncPlanFingerprint
import com.local.slidebox.data.sync.SyncRiskType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class SyncPlanFingerprintTest {
    @Test
    fun randomOperationIdsDoNotChangeFingerprint() {
        val first = operation(id = "first")
        val second = operation(id = "second")

        assertEquals(
            SyncPlanFingerprint.from(SyncExecutionPlan(operations = listOf(first))),
            SyncPlanFingerprint.from(SyncExecutionPlan(operations = listOf(second)))
        )
    }

    @Test
    fun sourceMetadataOrDestinationChangeInvalidatesFingerprint() {
        val original = operation(id = "first")
        val changed = original.copy(
            id = "second",
            destinationPath = "/backup/b.jpg",
            sourceModifiedAt = 20L
        )

        assertNotEquals(
            SyncPlanFingerprint.from(SyncExecutionPlan(operations = listOf(original))),
            SyncPlanFingerprint.from(SyncExecutionPlan(operations = listOf(changed)))
        )
    }

    private fun operation(id: String) = SyncOperation(
        id = id,
        type = SyncOperationType.UPLOAD_LOCAL_TO_REMOTE,
        riskType = SyncRiskType.COPY,
        ruleId = "rule-1",
        accountId = "account-1",
        targetId = "album:camera",
        targetName = "Camera",
        sourcePath = "a.jpg",
        destinationPath = "/backup/a.jpg",
        displayName = "a.jpg",
        size = 10L,
        sourceModifiedAt = 10L
    )
}
