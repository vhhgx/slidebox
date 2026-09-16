package com.local.slidebox

import com.local.slidebox.data.sync.SyncConflictItem
import com.local.slidebox.data.sync.SyncConflictPolicy
import com.local.slidebox.data.sync.SyncExecutionPlan
import com.local.slidebox.data.sync.SyncMode
import com.local.slidebox.data.sync.SyncOperation
import com.local.slidebox.data.sync.SyncOperationType
import com.local.slidebox.data.sync.SyncPreviewBuilder
import com.local.slidebox.data.sync.SyncRiskType
import com.local.slidebox.data.sync.SyncRule
import com.local.slidebox.data.sync.SyncTargetType
import com.local.slidebox.data.sync.toDescription
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncConflictPresentationTest {
    @Test
    fun everyPolicyExplainsItsSideEffects() {
        SyncConflictPolicy.entries.forEach { policy ->
            assertTrue(policy.toDescription().isNotBlank())
        }
        assertTrue(SyncConflictPolicy.KEEP_BOTH.toDescription().contains("*_remote"))
        assertTrue(SyncConflictPolicy.SKIP.toDescription().contains("手动处理"))
    }

    @Test
    fun previewExposesConflictMarkerWithRulePolicy() {
        val rule = SyncRule(
            id = "rule-1",
            accountId = "account-1",
            targetId = "target-1",
            targetType = SyncTargetType.LOCAL_DIRECTORY,
            targetName = "相册",
            albumId = null,
            localRelativePath = null,
            localTreeUri = "content://tree",
            remotePath = "/Camera",
            mode = SyncMode.TWO_WAY,
            conflictPolicy = SyncConflictPolicy.PREFER_REMOTE,
            enabled = true,
            lastSyncAt = null
        )
        val marker = SyncOperation(
            id = "conflict-1",
            type = SyncOperationType.CONFLICT_COPY,
            riskType = SyncRiskType.CONFLICT,
            ruleId = rule.id,
            accountId = rule.accountId,
            accountName = "NAS",
            targetId = rule.targetId,
            targetName = rule.targetName,
            sourcePath = "2026/photo.jpg",
            destinationPath = null,
            displayName = "photo.jpg",
            size = 0L
        )

        val preview = SyncPreviewBuilder.fromPlan(
            rules = listOf(rule),
            plan = SyncExecutionPlan(operations = listOf(marker))
        )

        assertEquals(
            listOf(
                SyncConflictItem(
                    ruleId = rule.id,
                    accountId = rule.accountId,
                    accountName = "NAS",
                    targetId = rule.targetId,
                    targetName = rule.targetName,
                    displayName = "photo.jpg",
                    relativePath = "2026/photo.jpg",
                    policy = SyncConflictPolicy.PREFER_REMOTE
                )
            ),
            preview.conflictItems
        )
    }
}
