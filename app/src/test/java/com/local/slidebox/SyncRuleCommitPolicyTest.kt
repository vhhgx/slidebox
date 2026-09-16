package com.local.slidebox

import com.local.slidebox.data.sync.SyncExecutionPlan
import com.local.slidebox.data.sync.SyncMode
import com.local.slidebox.data.sync.SyncOperation
import com.local.slidebox.data.sync.SyncOperationResult
import com.local.slidebox.data.sync.SyncOperationStatus
import com.local.slidebox.data.sync.SyncOperationType
import com.local.slidebox.data.sync.SyncRiskType
import com.local.slidebox.data.sync.SyncRule
import com.local.slidebox.data.sync.SyncRuleCommitPolicy
import com.local.slidebox.data.sync.SyncTargetType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncRuleCommitPolicyTest {
    @Test
    fun backupCommitRequiresOnlyItsPlannedCopyOperations() {
        val rule = rule("r1", "a1", SyncMode.PHONE_TO_REMOTE_BACKUP)
        val upload = operation(rule, SyncOperationType.UPLOAD_LOCAL_TO_REMOTE, "a.jpg")
        val unrelatedTrash = operation(rule, SyncOperationType.TRASH_LOCAL, "old.jpg")
        val plan = SyncExecutionPlan(listOf(upload, unrelatedTrash))

        assertFalse(
            SyncRuleCommitPolicy.canCommitSingleDirectionRule(
                rule,
                plan,
                emptyList()
            )
        )
        assertTrue(
            SyncRuleCommitPolicy.canCommitSingleDirectionRule(
                rule,
                plan,
                listOf(SyncOperationResult(upload, SyncOperationStatus.SUCCESS))
            )
        )
    }

    @Test
    fun phoneMoveCanCommitOnlyAfterUploadAndTargetLocalTrashSucceed() {
        val firstRule = rule("r1", "a1", SyncMode.PHONE_TO_REMOTE_MOVE)
        val secondRule = rule("r2", "a2", SyncMode.PHONE_TO_REMOTE_MOVE)
        val firstUpload = operation(firstRule, SyncOperationType.UPLOAD_LOCAL_TO_REMOTE, "a.jpg")
        val secondUpload = operation(secondRule, SyncOperationType.UPLOAD_LOCAL_TO_REMOTE, "a.jpg")
        val localTrash = operation(firstRule, SyncOperationType.TRASH_LOCAL, "a.jpg")
        val plan = SyncExecutionPlan(listOf(firstUpload, secondUpload, localTrash))

        assertFalse(
            SyncRuleCommitPolicy.canCommitSingleDirectionRule(
                firstRule,
                plan,
                listOf(
                    SyncOperationResult(firstUpload, SyncOperationStatus.SUCCESS),
                    SyncOperationResult(secondUpload, SyncOperationStatus.SUCCESS),
                    SyncOperationResult(localTrash, SyncOperationStatus.FAILED, "回收失败")
                )
            )
        )
        assertFalse(
            SyncRuleCommitPolicy.canCommitSingleDirectionRule(
                secondRule,
                plan,
                listOf(
                    SyncOperationResult(firstUpload, SyncOperationStatus.SUCCESS),
                    SyncOperationResult(secondUpload, SyncOperationStatus.SUCCESS),
                    SyncOperationResult(localTrash, SyncOperationStatus.FAILED, "回收失败")
                )
            )
        )
        assertTrue(
            SyncRuleCommitPolicy.canCommitSingleDirectionRule(
                secondRule,
                plan,
                listOf(
                    SyncOperationResult(firstUpload, SyncOperationStatus.SUCCESS),
                    SyncOperationResult(secondUpload, SyncOperationStatus.SUCCESS),
                    SyncOperationResult(localTrash, SyncOperationStatus.SUCCESS)
                )
            )
        )
    }

    @Test
    fun remoteMoveCanCommitOnlyAfterDownloadAndRemoteTrashSucceed() {
        val rule = rule("r1", "a1", SyncMode.REMOTE_TO_PHONE_MOVE)
        val download = operation(rule, SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL, "a.jpg")
        val remoteTrash = operation(rule, SyncOperationType.TRASH_REMOTE, "a.jpg")
        val plan = SyncExecutionPlan(listOf(download, remoteTrash))

        assertFalse(
            SyncRuleCommitPolicy.canCommitSingleDirectionRule(
                rule,
                plan,
                listOf(
                    SyncOperationResult(download, SyncOperationStatus.SUCCESS),
                    SyncOperationResult(remoteTrash, SyncOperationStatus.SKIPPED, "前置失败")
                )
            )
        )
        assertTrue(
            SyncRuleCommitPolicy.canCommitSingleDirectionRule(
                rule,
                plan,
                listOf(
                    SyncOperationResult(download, SyncOperationStatus.SUCCESS),
                    SyncOperationResult(remoteTrash, SyncOperationStatus.SUCCESS)
                )
            )
        )
    }

    @Test
    fun phoneMoveCannotCommitWhileLocalTrashIsPendingAuthorization() {
        val rule = rule("r1", "a1", SyncMode.PHONE_TO_REMOTE_MOVE)
        val upload = operation(rule, SyncOperationType.UPLOAD_LOCAL_TO_REMOTE, "a.jpg")
        val localTrash = operation(rule, SyncOperationType.TRASH_LOCAL, "a.jpg")
        val plan = SyncExecutionPlan(listOf(upload, localTrash))

        assertFalse(
            SyncRuleCommitPolicy.canCommitSingleDirectionRule(
                rule,
                plan,
                listOf(
                    SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                    SyncOperationResult(localTrash, SyncOperationStatus.PENDING_AUTHORIZATION, "等待系统回收站确认：1 个文件")
                )
            )
        )
    }

    @Test
    fun phoneMoveCommitIgnoresTwoWayLocalTrashForSameTarget() {
        val phoneRule = rule("r1", "a1", SyncMode.PHONE_TO_REMOTE_MOVE)
        val twoWayRule = rule("r2", "a1", SyncMode.TWO_WAY)
        val upload = operation(phoneRule, SyncOperationType.UPLOAD_LOCAL_TO_REMOTE, "a.jpg")
        val phoneTrash = operation(phoneRule, SyncOperationType.TRASH_LOCAL, "a.jpg")
        val twoWayTrash = operation(twoWayRule, SyncOperationType.TRASH_LOCAL, "old.jpg")
        val plan = SyncExecutionPlan(
            operations = listOf(upload, phoneTrash, twoWayTrash),
            ruleModesById = mapOf(
                phoneRule.id to SyncMode.PHONE_TO_REMOTE_MOVE,
                twoWayRule.id to SyncMode.TWO_WAY
            )
        )

        assertTrue(
            SyncRuleCommitPolicy.canCommitSingleDirectionRule(
                phoneRule,
                plan,
                listOf(
                    SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                    SyncOperationResult(phoneTrash, SyncOperationStatus.SUCCESS),
                    SyncOperationResult(twoWayTrash, SyncOperationStatus.FAILED, "双向删除传播失败")
                )
            )
        )
    }

    @Test
    fun noOpSingleDirectionRuleCanCommit() {
        val rule = rule("r1", "a1", SyncMode.PHONE_TO_REMOTE_MOVE)

        assertTrue(SyncRuleCommitPolicy.canCommitSingleDirectionRule(rule, SyncExecutionPlan(), emptyList()))
    }

    @Test
    fun singleDirectionCommitPolicyRejectsTwoWayRules() {
        val rule = rule("r1", "a1", SyncMode.TWO_WAY)

        assertFalse(SyncRuleCommitPolicy.canCommitSingleDirectionRule(rule, SyncExecutionPlan(), emptyList()))
    }

    @Test
    fun singleDirectionCommitRequiresResultForPlannedOperationIdentity() {
        val rule = rule("r1", "a1", SyncMode.REMOTE_TO_PHONE_MOVE)
        val download = operation(rule, SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL, "a.jpg")
        val remoteTrash = operation(rule, SyncOperationType.TRASH_REMOTE, "a.jpg")
        val plan = SyncExecutionPlan(listOf(download, remoteTrash))
        val otherRuleDownload = download.copy(ruleId = "r2")

        assertFalse(
            SyncRuleCommitPolicy.canCommitSingleDirectionRule(
                rule,
                plan,
                listOf(
                    SyncOperationResult(otherRuleDownload, SyncOperationStatus.SUCCESS),
                    SyncOperationResult(remoteTrash, SyncOperationStatus.SUCCESS)
                )
            )
        )
    }

    @Test
    fun cancelledSingleDirectionRuleCannotCommitEvenWhenOperationsSucceeded() {
        val rule = rule("r1", "a1", SyncMode.REMOTE_TO_PHONE_MOVE)
        val download = operation(rule, SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL, "a.jpg")
        val remoteTrash = operation(rule, SyncOperationType.TRASH_REMOTE, "a.jpg")
        val plan = SyncExecutionPlan(listOf(download, remoteTrash))

        assertFalse(
            SyncRuleCommitPolicy.canCommitSingleDirectionRule(
                rule,
                plan,
                listOf(
                    SyncOperationResult(download, SyncOperationStatus.SUCCESS),
                    SyncOperationResult(remoteTrash, SyncOperationStatus.SUCCESS)
                ),
                cancelled = true
            )
        )
    }

    @Test
    fun twoWayCanCommitOnlyAfterEveryPlannedOperationSucceeds() {
        val rule = rule("r1", "a1", SyncMode.TWO_WAY)
        val upload = operation(rule, SyncOperationType.UPLOAD_LOCAL_TO_REMOTE, "a.jpg")
        val snapshot = operation(rule, SyncOperationType.WRITE_SNAPSHOT, "snapshot")
        val plan = SyncExecutionPlan(listOf(upload, snapshot))

        assertFalse(
            SyncRuleCommitPolicy.canCommitTwoWayRule(
                rule,
                plan,
                listOf(SyncOperationResult(upload, SyncOperationStatus.SUCCESS))
            )
        )
        assertFalse(
            SyncRuleCommitPolicy.canCommitTwoWayRule(
                rule,
                plan,
                listOf(
                    SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                    SyncOperationResult(snapshot, SyncOperationStatus.FAILED, "写入同步快照失败")
                )
            )
        )
        assertTrue(
            SyncRuleCommitPolicy.canCommitTwoWayRule(
                rule,
                plan,
                listOf(
                    SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                    SyncOperationResult(snapshot, SyncOperationStatus.SUCCESS)
                )
            )
        )
    }

    @Test
    fun twoWaySnapshotCanBeWrittenOnlyAfterNonSnapshotOperationsSucceed() {
        val rule = rule("r1", "a1", SyncMode.TWO_WAY)
        val upload = operation(rule, SyncOperationType.UPLOAD_LOCAL_TO_REMOTE, "a.jpg")
        val localTrash = operation(rule, SyncOperationType.TRASH_LOCAL, "old.jpg")
        val snapshot = operation(rule, SyncOperationType.WRITE_SNAPSHOT, "snapshot")
        val plan = SyncExecutionPlan(listOf(upload, localTrash, snapshot))

        assertFalse(
            SyncRuleCommitPolicy.canWriteTwoWaySnapshot(
                rule,
                plan,
                listOf(SyncOperationResult(upload, SyncOperationStatus.SUCCESS))
            )
        )
        assertFalse(
            SyncRuleCommitPolicy.canWriteTwoWaySnapshot(
                rule,
                plan,
                listOf(
                    SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                    SyncOperationResult(localTrash, SyncOperationStatus.SKIPPED, "前置操作未成功，已跳过")
                )
            )
        )
        assertFalse(
            SyncRuleCommitPolicy.canWriteTwoWaySnapshot(
                rule,
                plan,
                listOf(
                    SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                    SyncOperationResult(localTrash, SyncOperationStatus.PENDING_AUTHORIZATION, "等待系统回收站确认")
                )
            )
        )
        assertTrue(
            SyncRuleCommitPolicy.canWriteTwoWaySnapshot(
                rule,
                plan,
                listOf(
                    SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                    SyncOperationResult(localTrash, SyncOperationStatus.SUCCESS)
                )
            )
        )
    }

    @Test
    fun cancelledTwoWayRuleCannotWriteSnapshotEvenWhenOperationsSucceeded() {
        val rule = rule("r1", "a1", SyncMode.TWO_WAY)
        val upload = operation(rule, SyncOperationType.UPLOAD_LOCAL_TO_REMOTE, "a.jpg")
        val snapshot = operation(rule, SyncOperationType.WRITE_SNAPSHOT, "snapshot")
        val plan = SyncExecutionPlan(listOf(upload, snapshot))

        assertFalse(
            SyncRuleCommitPolicy.canWriteTwoWaySnapshot(
                rule,
                plan,
                listOf(SyncOperationResult(upload, SyncOperationStatus.SUCCESS)),
                cancelled = true
            )
        )
        assertFalse(
            SyncRuleCommitPolicy.canCommitTwoWayRule(
                rule,
                plan,
                listOf(
                    SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                    SyncOperationResult(snapshot, SyncOperationStatus.SUCCESS)
                ),
                cancelled = true
            )
        )
    }

    @Test
    fun twoWaySnapshotWritePolicyRejectsNonTwoWayRules() {
        val rule = rule("r1", "a1", SyncMode.REMOTE_TO_PHONE_MOVE)

        assertFalse(SyncRuleCommitPolicy.canWriteTwoWaySnapshot(rule, SyncExecutionPlan(), emptyList()))
    }

    @Test
    fun twoWayCommitPolicyRejectsNonTwoWayRules() {
        val rule = rule("r1", "a1", SyncMode.PHONE_TO_REMOTE_MOVE)

        assertFalse(SyncRuleCommitPolicy.canCommitTwoWayRule(rule, SyncExecutionPlan(), emptyList()))
    }

    @Test
    fun twoWaySnapshotAndCommitRequireResultsForPlannedOperationIdentity() {
        val rule = rule("r1", "a1", SyncMode.TWO_WAY)
        val upload = operation(rule, SyncOperationType.UPLOAD_LOCAL_TO_REMOTE, "a.jpg")
        val snapshot = operation(rule, SyncOperationType.WRITE_SNAPSHOT, "snapshot")
        val plan = SyncExecutionPlan(listOf(upload, snapshot))
        val otherTargetUpload = upload.copy(targetId = "album:other", targetName = "Other")

        assertFalse(
            SyncRuleCommitPolicy.canWriteTwoWaySnapshot(
                rule,
                plan,
                listOf(SyncOperationResult(otherTargetUpload, SyncOperationStatus.SUCCESS))
            )
        )
        assertFalse(
            SyncRuleCommitPolicy.canCommitTwoWayRule(
                rule,
                plan,
                listOf(
                    SyncOperationResult(otherTargetUpload, SyncOperationStatus.SUCCESS),
                    SyncOperationResult(snapshot, SyncOperationStatus.SUCCESS)
                )
            )
        )
    }

    private fun rule(id: String, accountId: String, mode: SyncMode) = SyncRule(
        id = id,
        accountId = accountId,
        targetId = "album:camera",
        targetType = SyncTargetType.ALBUM,
        targetName = "Camera",
        albumId = "camera",
        localRelativePath = "DCIM/Camera/",
        localTreeUri = null,
        remotePath = "/Camera",
        mode = mode,
        enabled = true,
        lastSyncAt = null
    )

    private fun operation(rule: SyncRule, type: SyncOperationType, path: String) = SyncOperation(
        type = type,
        riskType = riskType(type),
        ruleId = rule.id,
        accountId = rule.accountId,
        targetId = rule.targetId,
        targetName = rule.targetName,
        sourcePath = path,
        destinationPath = if (type == SyncOperationType.TRASH_LOCAL || type == SyncOperationType.TRASH_REMOTE) null else "/Camera/$path",
        displayName = path,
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
