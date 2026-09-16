package com.local.slidebox

import com.local.slidebox.data.sync.SyncBackupPolicy
import com.local.slidebox.data.sync.SyncExecutionPlan
import com.local.slidebox.data.sync.SyncMode
import com.local.slidebox.data.sync.SyncOperation
import com.local.slidebox.data.sync.SyncOperationType
import com.local.slidebox.data.sync.SyncRiskType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncBackupPolicyTest {
    @Test
    fun conflictPathIsStableAndDoesNotOverwriteOccupiedNames() {
        val first = SyncBackupPolicy.conflictPath("DCIM/a.jpg", 123L, emptySet())
        val repeated = SyncBackupPolicy.conflictPath("DCIM/a.jpg", 123L, emptySet())
        val next = SyncBackupPolicy.conflictPath("DCIM/a.jpg", 123L, setOf(first))

        assertEquals(first, repeated)
        assertTrue(first.endsWith("a_backup_conflict_123.jpg"))
        assertTrue(next.endsWith("a_backup_conflict_123_1.jpg"))
    }

    @Test
    fun backupPlanRejectsAnySourceTrashOperation() {
        val trash = SyncOperation(
            type = SyncOperationType.TRASH_REMOTE,
            riskType = SyncRiskType.SOURCE_TRASH,
            ruleId = "rule",
            accountId = "account",
            targetId = "target",
            targetName = "相册",
            sourcePath = "/backup/a.jpg",
            destinationPath = null,
            displayName = "a.jpg",
            size = 10L
        )
        val plan = SyncExecutionPlan(
            operations = listOf(trash),
            ruleModesById = mapOf("rule" to SyncMode.PHONE_TO_REMOTE_BACKUP)
        )

        val errors = SyncBackupPolicy.destructiveOperationErrors(plan)

        assertEquals(1, errors.size)
        assertTrue(errors.single().message.contains("禁止"))
    }
}
