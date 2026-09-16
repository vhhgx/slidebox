package com.local.slidebox

import com.local.slidebox.data.sync.SyncExecutionPlan
import com.local.slidebox.data.sync.SyncMode
import com.local.slidebox.data.sync.SyncOperation
import com.local.slidebox.data.sync.SyncOperationType
import com.local.slidebox.data.sync.SyncPlanError
import com.local.slidebox.data.sync.SyncPreviewBuilder
import com.local.slidebox.data.sync.SyncRiskType
import com.local.slidebox.data.sync.SyncRule
import com.local.slidebox.data.sync.SyncTargetType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncPreviewBuilderTest {
    @Test
    fun previewFromPlanUsesPlanSummaryWarningsAndErrors() {
        val rule = rule("r1", "a1", "album:camera")
        val plan = SyncExecutionPlan(
            operations = listOf(operation(rule.id, rule.accountId, rule.targetId, SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)),
            warnings = listOf("检测到 1 个双端变化冲突，将保留两份"),
            errors = listOf(
                SyncPlanError(
                    accountId = rule.accountId,
                    targetId = rule.targetId,
                    ruleId = rule.id,
                    operationType = SyncOperationType.TRASH_LOCAL,
                    fileName = "a.jpg",
                    message = "源端回收缺少成功复制前置条件"
                )
            )
        )

        val preview = SyncPreviewBuilder.fromPlan(listOf(rule), plan)

        assertEquals(rule.accountId, preview.accountId)
        assertEquals(rule.targetId, preview.targetId)
        assertEquals(1, preview.summary.uploads)
        assertEquals(listOf("检测到 1 个双端变化冲突，将保留两份"), preview.warnings)
        assertEquals(listOf("album:camera · a1：a.jpg：本地回收：源端回收缺少成功复制前置条件"), preview.errors)
    }

    @Test
    fun previewScopeIsNullWhenMultipleAccountsOrTargetsAreIncluded() {
        val first = rule("r1", "a1", "album:camera")
        val second = rule("r2", "a2", "album:screenshots")

        val preview = SyncPreviewBuilder.fromPlan(listOf(first, second), SyncExecutionPlan())

        assertNull(preview.accountId)
        assertNull(preview.targetId)
    }

    @Test
    fun previewExposesDeletionConfirmationWithoutTurningItIntoAPlanError() {
        val rule = rule("r1", "a1", "album:camera")
        val plan = SyncExecutionPlan(
            operations = listOf(
                operation(rule.id, rule.accountId, rule.targetId, SyncOperationType.TRASH_REMOTE)
            ),
            protectedItemCount = 1
        )

        val preview = SyncPreviewBuilder.fromPlan(listOf(rule), plan)

        assertEquals(true, preview.deletionGuard.requiresConfirmation)
        assertEquals(emptyList<String>(), preview.errors)
        assertEquals(1, preview.summary.remoteTrash)
        assertEquals(1, preview.deletionItems.size)
        assertEquals("a.jpg", preview.deletionItems.single().sourcePath)
        assertTrue(preview.planFingerprint.isNotBlank())
    }

    @Test
    fun planErrorFormatUsesTargetAndAccountDisplayNamesWhenPresent() {
        val error = SyncPlanError(
            accountId = "a1",
            targetId = "album:camera",
            ruleId = "r1",
            operationType = SyncOperationType.TRASH_LOCAL,
            fileName = "a.jpg",
            message = "源端回收缺少成功复制前置条件",
            accountName = "Home NAS",
            targetName = "Camera"
        )

        assertEquals("Camera · Home NAS：a.jpg：本地回收：源端回收缺少成功复制前置条件", error.format())
    }

    @Test
    fun planErrorFormatFallsBackToTargetAndAccountIds() {
        val error = SyncPlanError(
            accountId = "a1",
            targetId = "album:camera",
            ruleId = "r1",
            operationType = SyncOperationType.TRASH_LOCAL,
            fileName = "a.jpg",
            message = "源端回收缺少成功复制前置条件",
            accountName = "",
            targetName = ""
        )

        assertEquals("album:camera · a1：a.jpg：本地回收：源端回收缺少成功复制前置条件", error.format())
    }

    @Test
    fun failedPreviewKeepsSingleRuleScopeAndErrorMessage() {
        val rule = rule("r1", "a1", "album:camera")

        val preview = SyncPreviewBuilder.failed(listOf(rule), "生成同步预览失败：boom")

        assertEquals(rule.accountId, preview.accountId)
        assertEquals(rule.targetId, preview.targetId)
        assertEquals(listOf("生成同步预览失败：boom"), preview.errors)
    }

    private fun rule(
        id: String,
        accountId: String,
        targetId: String
    ) = SyncRule(
        id = id,
        accountId = accountId,
        targetId = targetId,
        targetType = SyncTargetType.ALBUM,
        targetName = targetId.substringAfter(':'),
        albumId = targetId.substringAfter(':'),
        localRelativePath = "DCIM/${targetId.substringAfter(':')}/",
        localTreeUri = null,
        remotePath = "/${targetId.substringAfter(':')}",
        mode = SyncMode.PHONE_TO_REMOTE_MOVE,
        enabled = true,
        lastSyncAt = null
    )

    private fun operation(
        ruleId: String,
        accountId: String,
        targetId: String,
        type: SyncOperationType
    ) = SyncOperation(
        type = type,
        riskType = riskType(type),
        ruleId = ruleId,
        accountId = accountId,
        targetId = targetId,
        targetName = targetId.substringAfter(':'),
        sourcePath = "a.jpg",
        destinationPath = "/remote/a.jpg",
        displayName = "a.jpg",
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
