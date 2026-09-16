package com.local.slidebox

import com.local.slidebox.data.db.SyncRuleEntity
import com.local.slidebox.data.db.toModel
import com.local.slidebox.data.sync.SyncConflictPolicy
import com.local.slidebox.data.sync.SyncConflictSelection
import com.local.slidebox.data.sync.SyncConflictResolution
import com.local.slidebox.data.sync.toDisplayLabel
import com.local.slidebox.data.sync.toResolution
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncConflictPolicyTest {
    @Test
    fun perFileSelectionOverridesOnlyMatchingConflict() {
        val selections = mapOf(
            SyncConflictSelection.key("rule-1", "DCIM/a.jpg") to SyncConflictPolicy.PREFER_REMOTE
        )

        assertEquals(
            SyncConflictPolicy.PREFER_REMOTE,
            SyncConflictSelection.resolve("rule-1", "DCIM/a.jpg", SyncConflictPolicy.KEEP_BOTH, selections)
        )
        assertEquals(
            SyncConflictPolicy.KEEP_BOTH,
            SyncConflictSelection.resolve("rule-1", "DCIM/b.jpg", SyncConflictPolicy.KEEP_BOTH, selections)
        )
        assertEquals(
            SyncConflictPolicy.KEEP_BOTH,
            SyncConflictSelection.resolve("rule-2", "DCIM/a.jpg", SyncConflictPolicy.KEEP_BOTH, selections)
        )
    }
    @Test
    fun everyPolicyHasStableResolutionAndLabel() {
        assertEquals(
            listOf(SyncConflictResolution.KEEP_BOTH, SyncConflictResolution.PREFER_LOCAL, SyncConflictResolution.PREFER_REMOTE, SyncConflictResolution.SKIP),
            SyncConflictPolicy.entries.map { it.toResolution() }
        )
        assertEquals(
            listOf("保留两份", "优先本地", "优先远程", "跳过冲突"),
            SyncConflictPolicy.entries.map { it.toDisplayLabel() }
        )
    }

    @Test
    fun defaultRulePolicyKeepsBothVersions() {
        assertEquals(SyncConflictPolicy.KEEP_BOTH, com.local.slidebox.data.sync.SyncRule(
            id = "rule",
            accountId = "account",
            targetId = "target",
            targetType = com.local.slidebox.data.sync.SyncTargetType.LOCAL_DIRECTORY,
            targetName = "目录",
            albumId = null,
            localRelativePath = null,
            localTreeUri = "content://tree",
            remotePath = "/Camera",
            mode = com.local.slidebox.data.sync.SyncMode.TWO_WAY,
            enabled = true,
            lastSyncAt = null
        ).conflictPolicy)
    }

    @Test
    fun persistedPolicyIsDecodedAndLegacyValueFallsBackSafely() {
        val persisted = SyncRuleEntity(
            id = "rule",
            accountId = "account",
            targetId = "target",
            targetType = "LOCAL_DIRECTORY",
            targetName = "目录",
            albumId = null,
            localRelativePath = null,
            localTreeUri = "content://tree",
            remotePath = "/Camera",
            mode = "TWO_WAY",
            conflictPolicy = "PREFER_REMOTE",
            enabled = true,
            lastSyncAt = null
        )
        assertEquals(SyncConflictPolicy.PREFER_REMOTE, persisted.toModel().conflictPolicy)
        assertEquals(SyncConflictPolicy.KEEP_BOTH, persisted.copy(conflictPolicy = "OLD_VALUE").toModel().conflictPolicy)
    }
}
