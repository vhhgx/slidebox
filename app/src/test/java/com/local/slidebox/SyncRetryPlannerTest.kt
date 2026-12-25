package com.local.slidebox

import com.local.slidebox.data.sync.SyncExecutionPlan
import com.local.slidebox.data.sync.SyncMode
import com.local.slidebox.data.sync.SyncOperation
import com.local.slidebox.data.sync.SyncOperationResult
import com.local.slidebox.data.sync.SyncOperationStatus
import com.local.slidebox.data.sync.SyncOperationType
import com.local.slidebox.data.sync.SyncRetryExecutionPlanner
import com.local.slidebox.data.sync.SyncRetryPreflight
import com.local.slidebox.data.sync.SyncRetryPreflightResult
import com.local.slidebox.data.sync.SyncRetryPlanner
import com.local.slidebox.data.sync.SyncRetryPlan
import com.local.slidebox.data.sync.SyncRetryRuleHealthGate
import com.local.slidebox.data.sync.SyncRetryRunFinalizer
import com.local.slidebox.data.sync.SyncRetryVerification
import com.local.slidebox.data.sync.SyncRetryVerificationResult
import com.local.slidebox.data.sync.SyncRetryVerificationStatus
import com.local.slidebox.data.sync.SyncRiskType
import com.local.slidebox.data.sync.SyncRule
import com.local.slidebox.data.sync.SyncRunStatus
import com.local.slidebox.data.sync.SyncTargetType
import com.local.slidebox.data.sync.hasFeedback
import com.local.slidebox.data.sync.isReadyToExecute
import com.local.slidebox.data.sync.remote.RemoteFileClient
import com.local.slidebox.data.sync.remote.RemoteFileEntry
import com.local.slidebox.data.sync.remote.normalizeRemotePath
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SyncRetryPlannerTest {
    @Test
    fun retryPlanHasFeedbackWhenItHasOperationsOrWarnings() {
        assertTrue(
            SyncRetryPlan(
                operations = listOf(operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE))
            ).hasFeedback()
        )
        assertTrue(
            SyncRetryPlan(
                operations = emptyList(),
                warnings = listOf("没有可安全重试的项目")
            ).hasFeedback()
        )
        assertFalse(SyncRetryPlan(operations = emptyList()).hasFeedback())
    }

    @Test
    fun retryExecutionPlannerReportsPlanReadinessErrors() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val unverifiedPlan = SyncRetryPlan(
            operations = listOf(upload),
            verificationRequirements = listOf(
                SyncRetryVerification(
                    retryOperationId = upload.id,
                    prerequisiteOperationId = "previous-copy",
                    sourcePath = "a.jpg",
                    destinationPath = "/Camera/a.jpg",
                    size = 10L,
                    operationType = SyncOperationType.UPLOAD_LOCAL_TO_REMOTE
                )
            )
        )

        assertEquals(listOf("没有可执行的重试项目"), SyncRetryExecutionPlanner.readinessErrors(SyncRetryPlan(emptyList())))
        assertEquals(listOf("重试计划尚未通过预检"), SyncRetryExecutionPlanner.readinessErrors(unverifiedPlan))
        assertTrue(SyncRetryExecutionPlanner.nextRunnableOperations(unverifiedPlan, emptyList()).isEmpty())
    }

    @Test
    fun retryExecutionPlannerRejectsDuplicateOperationIds() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val otherRuleUpload = operation("b.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
            .copy(id = upload.id, ruleId = "other-rule")
        val retryPlan = SyncRetryPlan(operations = listOf(upload, otherRuleUpload))

        val finalization = SyncRetryRunFinalizer.finalize(
            retryPlan = retryPlan,
            operationResults = emptyList()
        )

        assertFalse(retryPlan.isReadyToExecute())
        assertEquals(
            listOf("重试计划包含重复操作编号，未执行"),
            SyncRetryExecutionPlanner.readinessErrors(retryPlan)
        )
        assertTrue(SyncRetryExecutionPlanner.nextRunnableOperations(retryPlan, emptyList()).isEmpty())
        assertEquals(SyncRunStatus.FAILED, finalization.audit.status)
        assertEquals("重试计划包含重复操作编号，未执行", finalization.audit.message)
        assertEquals(
            listOf(SyncOperationStatus.SKIPPED, SyncOperationStatus.SKIPPED),
            finalization.operationResults.map { it.status }
        )
    }

    @Test
    fun retryExecutionPlannerRejectsDuplicateCopyDestinations() {
        val firstUpload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
            .copy(destinationPath = "/Camera/a.jpg")
        val secondUpload = operation("b.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
            .copy(destinationPath = "\\Camera\\a.jpg")
        val retryPlan = SyncRetryPlan(operations = listOf(firstUpload, secondUpload))

        val finalization = SyncRetryRunFinalizer.finalize(
            retryPlan = retryPlan,
            operationResults = emptyList()
        )

        assertFalse(retryPlan.isReadyToExecute())
        assertEquals(
            listOf("重试计划包含重复复制目标路径，未执行"),
            SyncRetryExecutionPlanner.readinessErrors(retryPlan)
        )
        assertTrue(SyncRetryExecutionPlanner.nextRunnableOperations(retryPlan, emptyList()).isEmpty())
        assertEquals(SyncRunStatus.FAILED, finalization.audit.status)
        assertEquals("重试计划包含重复复制目标路径，未执行", finalization.audit.message)
        assertEquals(
            listOf(SyncOperationStatus.SKIPPED, SyncOperationStatus.SKIPPED),
            finalization.operationResults.map { it.status }
        )
    }

    @Test
    fun retryRuleHealthGateBlocksInvalidRemotePathBeforeExecution() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val retryPlan = SyncRetryPlan(operations = listOf(upload))
        val rule = rule(upload.ruleId).copy(remotePath = "  ")

        val errors = SyncRetryRuleHealthGate.blockingErrors(
            retryPlan = retryPlan,
            rules = listOf(rule),
            accountName = { "Home NAS" }
        )

        assertEquals(listOf("Camera · Home NAS：  ：远程目录不能为空"), errors)
    }

    @Test
    fun retryRuleHealthGateBlocksExpiredLocalDirectoryPermissionBeforeExecution() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val retryPlan = SyncRetryPlan(operations = listOf(upload))
        val rule = rule(upload.ruleId).copy(
            targetType = SyncTargetType.LOCAL_DIRECTORY,
            targetName = "Exports",
            albumId = null,
            localRelativePath = null,
            localTreeUri = "content://tree/exports"
        )

        val errors = SyncRetryRuleHealthGate.blockingErrors(
            retryPlan = retryPlan,
            rules = listOf(rule),
            accountName = { "Home NAS" },
            hasPersistedLocalTreePermission = { false }
        )

        assertEquals(listOf("Exports · Home NAS：本地目录授权已失效，请重新授权目录"), errors)
    }

    @Test
    fun retryExecutionPlannerRunsOnlyOperationsWhosePrerequisitesSucceeded() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))
        val retryPlan = SyncRetryPlan(operations = listOf(upload, trash))

        assertEquals(listOf(upload.id), SyncRetryExecutionPlanner.nextRunnableOperations(retryPlan, emptyList()).map { it.id })
        assertEquals(
            listOf(trash.id),
            SyncRetryExecutionPlanner.nextRunnableOperations(
                retryPlan,
                listOf(SyncOperationResult(upload, SyncOperationStatus.SUCCESS))
            ).map { it.id }
        )
    }

    @Test
    fun retryExecutionPlannerDoesNotTreatMismatchedResultAsCompleted() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))
        val retryPlan = SyncRetryPlan(operations = listOf(upload, trash))
        val resultFromOtherRule = upload.copy(ruleId = "other-rule")

        val results = listOf(SyncOperationResult(resultFromOtherRule, SyncOperationStatus.SUCCESS))
        val skipped = SyncRetryExecutionPlanner.skippedByFailedPrerequisites(retryPlan, results)

        assertEquals(listOf(upload.id), SyncRetryExecutionPlanner.nextRunnableOperations(retryPlan, results).map { it.id })
        assertTrue(skipped.isEmpty())
    }

    @Test
    fun retryExecutionPlannerSkipsOperationsAfterFailedPrerequisite() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))
        val retryPlan = SyncRetryPlan(operations = listOf(upload, trash))
        val failedUpload = SyncOperationResult(upload, SyncOperationStatus.FAILED, "上传失败")

        val skipped = SyncRetryExecutionPlanner.skippedByFailedPrerequisites(
            retryPlan,
            listOf(failedUpload)
        )

        assertEquals(listOf(trash.id), skipped.map { it.operation.id })
        assertEquals(listOf(SyncOperationStatus.SKIPPED), skipped.map { it.status })
        assertTrue(SyncRetryExecutionPlanner.nextRunnableOperations(retryPlan, listOf(failedUpload) + skipped).isEmpty())
    }

    @Test
    fun retryRunFinalizerCompletesWhenEveryRetryOperationSucceeded() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))
        val retryPlan = SyncRetryPlan(operations = listOf(upload, trash))

        val finalization = SyncRetryRunFinalizer.finalize(
            retryPlan = retryPlan,
            operationResults = listOf(
                SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                SyncOperationResult(trash, SyncOperationStatus.SUCCESS)
            )
        )

        assertEquals(SyncRunStatus.COMPLETED, finalization.audit.status)
        assertEquals("同步完成", finalization.audit.message)
        assertEquals(1, finalization.audit.summary.uploads)
        assertEquals(1, finalization.audit.summary.localTrash)
        assertEquals(2, finalization.operationResults.size)
    }

    @Test
    fun retryRunFinalizerMarksMissingRetryOperationsAsSkipped() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))
        val retryPlan = SyncRetryPlan(operations = listOf(upload, trash))

        val finalization = SyncRetryRunFinalizer.finalize(
            retryPlan = retryPlan,
            operationResults = listOf(SyncOperationResult(upload, SyncOperationStatus.SUCCESS))
        )

        assertEquals(SyncRunStatus.FAILED, finalization.audit.status)
        assertEquals("Camera · Home NAS：a.jpg：本地回收：同步失败，未执行", finalization.audit.message)
        assertEquals(listOf(upload.id, trash.id), finalization.operationResults.map { it.operation.id })
        assertEquals(listOf(SyncOperationStatus.SUCCESS, SyncOperationStatus.SKIPPED), finalization.operationResults.map { it.status })
        assertEquals(1, finalization.audit.summary.uploads)
        assertEquals(1, finalization.audit.summary.skipped)
    }

    @Test
    fun retryRunFinalizerIgnoresResultsOutsideRetryPlan() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val retryPlan = SyncRetryPlan(operations = listOf(upload))
        val outsideRemoteTrash = operation("outside.jpg", SyncOperationType.TRASH_REMOTE)
        val sameIdOtherRule = upload.copy(ruleId = "other-rule")

        val finalization = SyncRetryRunFinalizer.finalize(
            retryPlan = retryPlan,
            operationResults = listOf(
                SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                SyncOperationResult(outsideRemoteTrash, SyncOperationStatus.FAILED, "远程回收失败，源文件已保留"),
                SyncOperationResult(sameIdOtherRule, SyncOperationStatus.SUCCESS)
            )
        )

        assertEquals(SyncRunStatus.COMPLETED, finalization.audit.status)
        assertEquals("同步完成", finalization.audit.message)
        assertEquals(1, finalization.audit.summary.uploads)
        assertEquals(0, finalization.audit.summary.remoteTrash)
        assertTrue(finalization.audit.errors.isEmpty())
        assertEquals(listOf(upload), finalization.operationResults.map { it.operation })
    }

    @Test
    fun retryRunFinalizerSkipsDependentsAfterFailedPrerequisite() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))
        val retryPlan = SyncRetryPlan(operations = listOf(upload, trash))

        val finalization = SyncRetryRunFinalizer.finalize(
            retryPlan = retryPlan,
            operationResults = listOf(SyncOperationResult(upload, SyncOperationStatus.FAILED, "上传失败"))
        )

        assertEquals(SyncRunStatus.FAILED, finalization.audit.status)
        assertEquals("Camera · Home NAS：a.jpg：上传：上传失败", finalization.audit.message)
        assertEquals(listOf(upload.id, trash.id), finalization.operationResults.map { it.operation.id })
        assertEquals(listOf(SyncOperationStatus.FAILED, SyncOperationStatus.SKIPPED), finalization.operationResults.map { it.status })
        assertEquals(1, finalization.audit.summary.skipped)
    }

    @Test
    fun retryRunFinalizerSkipsUnfinishedOperationsWhenCancelled() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))
        val retryPlan = SyncRetryPlan(operations = listOf(upload, trash))

        val finalization = SyncRetryRunFinalizer.finalize(
            retryPlan = retryPlan,
            operationResults = listOf(SyncOperationResult(upload, SyncOperationStatus.SUCCESS)),
            cancelled = true
        )

        assertEquals(SyncRunStatus.FAILED, finalization.audit.status)
        assertEquals("同步已取消", finalization.audit.message)
        assertEquals(listOf(upload.id, trash.id), finalization.operationResults.map { it.operation.id })
        assertEquals(listOf(SyncOperationStatus.SUCCESS, SyncOperationStatus.SKIPPED), finalization.operationResults.map { it.status })
        assertEquals("同步已取消，未执行", finalization.operationResults.last().message)
    }

    @Test
    fun retryRunFinalizerMarksUnverifiedPlanAsNotExecutable() {
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
        val retryPlan = SyncRetryPlan(
            operations = listOf(trash),
            verificationRequirements = listOf(
                SyncRetryVerification(
                    retryOperationId = trash.id,
                    prerequisiteOperationId = "upload-1",
                    sourcePath = "a.jpg",
                    destinationPath = "/Camera/a.jpg",
                    size = 10L,
                    operationType = SyncOperationType.UPLOAD_LOCAL_TO_REMOTE
                )
            )
        )

        val finalization = SyncRetryRunFinalizer.finalize(
            retryPlan = retryPlan,
            operationResults = emptyList()
        )

        assertEquals(SyncRunStatus.FAILED, finalization.audit.status)
        assertEquals("重试计划尚未通过预检", finalization.audit.message)
        assertEquals(listOf(SyncOperationStatus.SKIPPED), finalization.operationResults.map { it.status })
        assertEquals("重试计划不可执行，未执行", finalization.operationResults.single().message)
    }

    @Test
    fun retryRunFinalizerKeepsSuccessfulRetryResultsWhenPlanHasWarnings() {
        val upload = operation("a_local_conflict_123.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val retryPlan = SyncRetryPlan(
            operations = listOf(upload),
            warnings = listOf("a.jpg 的冲突副本状态需要重新检查规则后处理，已阻止直接重试")
        )

        val finalization = SyncRetryRunFinalizer.finalize(
            retryPlan = retryPlan,
            operationResults = listOf(SyncOperationResult(upload, SyncOperationStatus.SUCCESS)),
            directErrors = retryPlan.warnings
        )

        assertEquals(SyncRunStatus.FAILED, finalization.audit.status)
        assertEquals("a.jpg 的冲突副本状态需要重新检查规则后处理，已阻止直接重试", finalization.audit.message)
        assertEquals(1, finalization.audit.summary.uploads)
        assertEquals(listOf(upload.id), finalization.operationResults.map { it.operation.id })
        assertEquals(listOf(SyncOperationStatus.SUCCESS), finalization.operationResults.map { it.status })
    }

    @Test
    fun failedUploadAndSkippedTrashAreRetriedWithPrerequisiteKept() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))

        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(listOf(upload, trash)),
            operationResults = listOf(
                SyncOperationResult(upload, SyncOperationStatus.FAILED, "上传失败"),
                SyncOperationResult(trash, SyncOperationStatus.SKIPPED, "前置操作未成功，已跳过")
            )
        )

        assertEquals(listOf(upload.id, trash.id), retryPlan.operations.map { it.id })
        assertEquals(setOf(upload.id), retryPlan.operations.single { it.id == trash.id }.prerequisiteOperationIds)
        assertTrue(retryPlan.verificationRequirements.isEmpty())
    }

    @Test
    fun successfulUploadIsNotRepeatedBeforeTrashRetryButRequiresVerification() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))

        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(listOf(upload, trash)),
            operationResults = listOf(
                SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                SyncOperationResult(trash, SyncOperationStatus.FAILED, "本地回收失败")
            )
        )

        assertEquals(listOf(trash.id), retryPlan.operations.map { it.id })
        assertEquals(emptySet<String>(), retryPlan.operations.single().prerequisiteOperationIds)
        assertEquals(1, retryPlan.verificationRequirements.size)
        assertEquals(upload.id, retryPlan.verificationRequirements.single().prerequisiteOperationId)
        assertEquals(trash.id, retryPlan.verificationRequirements.single().retryOperationId)
        assertEquals("/Camera/a.jpg", retryPlan.verificationRequirements.single().destinationPath)
        assertFalse(retryPlan.isReadyToExecute())
    }

    @Test
    fun mismatchedSuccessfulCopyResultDoesNotUnlockSourceTrashRetry() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))
        val resultFromOtherRule = upload.copy(ruleId = "other-rule")

        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(listOf(upload, trash)),
            operationResults = listOf(
                SyncOperationResult(resultFromOtherRule, SyncOperationStatus.SUCCESS),
                SyncOperationResult(trash, SyncOperationStatus.FAILED, "本地回收失败")
            )
        )

        assertEquals(listOf(upload.id, trash.id), retryPlan.operations.map { it.id })
        assertEquals(setOf(upload.id), retryPlan.operations.single { it.id == trash.id }.prerequisiteOperationIds)
        assertTrue(retryPlan.verificationRequirements.isEmpty())
    }

    @Test
    fun pendingAuthorizationTrashIsRetriedWithoutRepeatingSuccessfulCopy() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))

        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(listOf(upload, trash)),
            operationResults = listOf(
                SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                SyncOperationResult(trash, SyncOperationStatus.PENDING_AUTHORIZATION, "等待系统回收站确认")
            )
        )

        assertEquals(listOf(trash.id), retryPlan.operations.map { it.id })
        assertEquals(1, retryPlan.summary.localTrash)
        assertEquals(1, retryPlan.verificationRequirements.size)
    }

    @Test
    fun cancelledSourceTrashAfterSuccessfulCopyIsNotRetried() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))

        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(
                operations = listOf(upload, trash),
                ruleModesById = mapOf(trash.ruleId to SyncMode.PHONE_TO_REMOTE_MOVE)
            ),
            operationResults = listOf(
                SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                SyncOperationResult(trash, SyncOperationStatus.SKIPPED, "同步已取消，未执行")
            )
        )

        assertTrue(retryPlan.operations.isEmpty())
        assertTrue(retryPlan.verificationRequirements.isEmpty())
        assertEquals(listOf("a.jpg 的源端回收因同步取消未执行，请检查后再同步"), retryPlan.warnings)
    }

    @Test
    fun cancelledRunRetriesUnfinishedCopyButNotSourceTrash() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))

        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(
                operations = listOf(upload, trash),
                ruleModesById = mapOf(trash.ruleId to SyncMode.PHONE_TO_REMOTE_MOVE)
            ),
            operationResults = listOf(
                SyncOperationResult(upload, SyncOperationStatus.SKIPPED, "同步已取消，未执行"),
                SyncOperationResult(trash, SyncOperationStatus.SKIPPED, "同步已取消，未执行")
            )
        )

        assertEquals(listOf(upload.id), retryPlan.operations.map { it.id })
        assertTrue(retryPlan.verificationRequirements.isEmpty())
        assertEquals(listOf("a.jpg 的源端回收因同步取消未执行，请检查后再同步"), retryPlan.warnings)
    }

    @Test
    fun snapshotIsNotRetriedWhenRuleHasIncompleteOperations() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val snapshot = operation("snapshot", SyncOperationType.WRITE_SNAPSHOT)

        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(listOf(upload, snapshot)),
            operationResults = listOf(
                SyncOperationResult(upload, SyncOperationStatus.FAILED, "上传失败"),
                SyncOperationResult(snapshot, SyncOperationStatus.SKIPPED, "同步失败，未执行")
            )
        )

        assertEquals(listOf(upload.id), retryPlan.operations.map { it.id })
    }

    @Test
    fun snapshotIsRetriedWhenOnlySnapshotFailedAfterRuleSuccess() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val snapshot = operation("snapshot", SyncOperationType.WRITE_SNAPSHOT)

        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(listOf(upload, snapshot)),
            operationResults = listOf(
                SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                SyncOperationResult(snapshot, SyncOperationStatus.FAILED, "写入快照失败")
            )
        )

        assertEquals(listOf(snapshot.id), retryPlan.operations.map { it.id })
    }

    @Test
    fun snapshotIsNotRetriedWhenPrerequisiteSuccessResultDoesNotMatchPlanOperation() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val snapshot = operation("snapshot", SyncOperationType.WRITE_SNAPSHOT)
        val resultFromOtherTarget = upload.copy(targetId = "album:other")

        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(listOf(upload, snapshot)),
            operationResults = listOf(
                SyncOperationResult(resultFromOtherTarget, SyncOperationStatus.SUCCESS),
                SyncOperationResult(snapshot, SyncOperationStatus.FAILED, "写入快照失败")
            )
        )

        assertEquals(listOf(upload.id), retryPlan.operations.map { it.id })
    }

    @Test
    fun conflictCopyMarkerIsNotRetriedDirectly() {
        val conflict = operation("a.jpg", SyncOperationType.CONFLICT_COPY)

        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(listOf(conflict)),
            operationResults = listOf(
                SyncOperationResult(conflict, SyncOperationStatus.FAILED, "冲突副本处理失败")
            )
        )

        assertTrue(retryPlan.operations.isEmpty())
        assertTrue(retryPlan.verificationRequirements.isEmpty())
        assertEquals(listOf("a.jpg 的冲突副本状态需要重新检查规则后处理，已阻止直接重试"), retryPlan.warnings)
    }

    @Test
    fun failedConflictCopyFileOperationCanRetryWithoutConflictMarker() {
        val conflict = operation("a.jpg", SyncOperationType.CONFLICT_COPY)
        val conflictUpload = operation("a_local_conflict_123.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
            .copy(destinationPath = "/Camera/a_local_conflict_123.jpg")

        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(listOf(conflict, conflictUpload)),
            operationResults = listOf(
                SyncOperationResult(conflict, SyncOperationStatus.FAILED, "冲突副本处理失败"),
                SyncOperationResult(conflictUpload, SyncOperationStatus.FAILED, "上传校验失败")
            )
        )

        assertEquals(listOf(conflictUpload.id), retryPlan.operations.map { it.id })
        assertTrue(retryPlan.verificationRequirements.isEmpty())
        assertEquals(listOf("a.jpg 的冲突副本状态需要重新检查规则后处理，已阻止直接重试"), retryPlan.warnings)
    }

    @Test
    fun retryPlanBlocksRemoteTrashPathOperationsAndDependents() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
            .copy(destinationPath = "/Camera/.slidebox_trash/a.jpg")
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))

        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(listOf(upload, trash)),
            operationResults = listOf(
                SyncOperationResult(upload, SyncOperationStatus.FAILED, "上传失败"),
                SyncOperationResult(trash, SyncOperationStatus.SKIPPED, "同步失败，未执行")
            )
        )

        assertTrue(retryPlan.operations.isEmpty())
        assertTrue(retryPlan.verificationRequirements.isEmpty())
        assertEquals(listOf("a.jpg 的重试路径位于 .slidebox_trash 回收目录，已阻止"), retryPlan.warnings)
    }

    @Test
    fun retryPlanBlocksUnsafeRemotePathOperationsAndDependents() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
            .copy(destinationPath = "/Camera/../Outside/a.jpg")
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))

        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(listOf(upload, trash)),
            operationResults = listOf(
                SyncOperationResult(upload, SyncOperationStatus.FAILED, "上传失败"),
                SyncOperationResult(trash, SyncOperationStatus.SKIPPED, "同步失败，未执行")
            )
        )

        assertTrue(retryPlan.operations.isEmpty())
        assertTrue(retryPlan.verificationRequirements.isEmpty())
        assertEquals(listOf("a.jpg 的重试路径包含 . 或 .. 相对路径段，已阻止"), retryPlan.warnings)
    }

    @Test
    fun retryPlanBlocksRemoteFilePathOperationsWithoutFileNameAndDependents() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
            .copy(destinationPath = "/Camera/")
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))

        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(listOf(upload, trash)),
            operationResults = listOf(
                SyncOperationResult(upload, SyncOperationStatus.FAILED, "上传失败"),
                SyncOperationResult(trash, SyncOperationStatus.SKIPPED, "同步失败，未执行")
            )
        )

        assertTrue(retryPlan.operations.isEmpty())
        assertTrue(retryPlan.verificationRequirements.isEmpty())
        assertEquals(listOf("a.jpg 的重试路径缺少文件名，已阻止"), retryPlan.warnings)
    }

    @Test
    fun retryPlanBlocksRemoteTrashSourceInsideTrashDirectory() {
        val remoteTrash = operation("/Camera/.slidebox_trash/a.jpg", SyncOperationType.TRASH_REMOTE)

        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(listOf(remoteTrash)),
            operationResults = listOf(
                SyncOperationResult(remoteTrash, SyncOperationStatus.FAILED, "远程回收失败")
            )
        )

        assertTrue(retryPlan.operations.isEmpty())
        assertEquals(listOf("a.jpg 的重试路径位于 .slidebox_trash 回收目录，已阻止"), retryPlan.warnings)
    }

    @Test
    fun retryPlanBlocksUnsafeLocalDownloadTargetAndDependents() {
        val download = operation("remote/a.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)
            .copy(destinationPath = "../Outside/a.jpg")
        val remoteTrash = operation("remote/a.jpg", SyncOperationType.TRASH_REMOTE)
            .copy(prerequisiteOperationIds = setOf(download.id))

        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(listOf(download, remoteTrash)),
            operationResults = listOf(
                SyncOperationResult(download, SyncOperationStatus.FAILED, "下载失败"),
                SyncOperationResult(remoteTrash, SyncOperationStatus.SKIPPED, "同步失败，未执行")
            )
        )

        assertTrue(retryPlan.operations.isEmpty())
        assertTrue(retryPlan.verificationRequirements.isEmpty())
        assertEquals(listOf("a.jpg 的重试本地路径包含 . 或 .. 相对路径段，已阻止"), retryPlan.warnings)
    }

    @Test
    fun retryPlanBlocksUnsafeLocalUploadSource() {
        val upload = operation("Trips/../a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
            .copy(destinationPath = "/Camera/a.jpg")

        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(listOf(upload)),
            operationResults = listOf(
                SyncOperationResult(upload, SyncOperationStatus.FAILED, "上传失败")
            )
        )

        assertTrue(retryPlan.operations.isEmpty())
        assertEquals(listOf("a.jpg 的重试本地路径包含 . 或 .. 相对路径段，已阻止"), retryPlan.warnings)
    }

    @Test
    fun retryPlanBlocksLocalTrashSourceInsideTrashDirectory() {
        val localTrash = operation(".slidebox_trash/a.jpg", SyncOperationType.TRASH_LOCAL)

        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(
                operations = listOf(localTrash),
                ruleModesById = mapOf(localTrash.ruleId to SyncMode.TWO_WAY)
            ),
            operationResults = listOf(
                SyncOperationResult(localTrash, SyncOperationStatus.FAILED, "本地回收失败")
            )
        )

        assertTrue(retryPlan.operations.isEmpty())
        assertEquals(listOf("a.jpg 的重试本地路径位于 .slidebox_trash 回收目录，已阻止"), retryPlan.warnings)
    }

    @Test
    fun retryPlanBlocksSourceTrashWithoutCopyPrerequisite() {
        val localTrash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)

        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(
                operations = listOf(localTrash),
                ruleModesById = mapOf(localTrash.ruleId to SyncMode.PHONE_TO_REMOTE_MOVE)
            ),
            operationResults = listOf(
                SyncOperationResult(localTrash, SyncOperationStatus.FAILED, "本地回收失败")
            )
        )

        assertTrue(retryPlan.operations.isEmpty())
        assertTrue(retryPlan.verificationRequirements.isEmpty())
        assertEquals(listOf("a.jpg 的源端回收缺少成功复制前置条件，已阻止重试"), retryPlan.warnings)
    }

    @Test
    fun retryPlanAllowsTwoWaySourceTrashWithoutCopyPrerequisite() {
        val localTrash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)

        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(
                operations = listOf(localTrash),
                ruleModesById = mapOf(localTrash.ruleId to SyncMode.TWO_WAY)
            ),
            operationResults = listOf(
                SyncOperationResult(localTrash, SyncOperationStatus.FAILED, "本地回收失败")
            )
        )

        assertEquals(listOf(localTrash.id), retryPlan.operations.map { it.id })
        assertTrue(retryPlan.verificationRequirements.isEmpty())
        assertTrue(retryPlan.warnings.isEmpty())
    }

    @Test
    fun retryPlanBlocksSourceTrashWhenPrerequisiteOperationIsMissing() {
        val localTrash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf("missing-copy"))

        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(listOf(localTrash)),
            operationResults = listOf(
                SyncOperationResult(localTrash, SyncOperationStatus.FAILED, "本地回收失败")
            )
        )

        assertTrue(retryPlan.operations.isEmpty())
        assertTrue(retryPlan.verificationRequirements.isEmpty())
        assertEquals(listOf("a.jpg 的前置操作不存在，重试前需要重新检查规则"), retryPlan.warnings)
    }

    @Test
    fun preflightAllowsTrashRetryWhenRemoteUploadTargetStillMatches() = runTest {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))
        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(listOf(upload, trash)),
            operationResults = listOf(
                SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                SyncOperationResult(trash, SyncOperationStatus.FAILED, "本地回收失败")
            )
        )
        val client = FakeRetryRemoteFileClient().apply {
            put("/Camera/a.jpg", ByteArray(10))
        }

        val preflight = SyncRetryPreflight.verify(retryPlan) { accountId ->
            client.takeIf { accountId == "account-1" }
        }

        assertTrue(preflight.canRun)
        assertTrue(preflight.blockedRetryOperationIds.isEmpty())
        assertEquals(SyncRetryVerificationStatus.PASSED, preflight.results.single().status)
    }

    @Test
    fun preflightBlocksTrashRetryWhenRemoteUploadTargetChanged() = runTest {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))
        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(listOf(upload, trash)),
            operationResults = listOf(
                SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                SyncOperationResult(trash, SyncOperationStatus.FAILED, "本地回收失败")
            )
        )
        val client = FakeRetryRemoteFileClient().apply {
            put("/Camera/a.jpg", ByteArray(9))
        }

        val preflight = SyncRetryPreflight.verify(retryPlan) { client }

        assertFalse(preflight.canRun)
        assertEquals(setOf(trash.id), preflight.blockedRetryOperationIds)
        assertEquals(SyncRetryVerificationStatus.FAILED, preflight.results.single().status)
    }

    @Test
    fun preflightBlocksUnsafeRemoteUploadVerificationPathWithoutClientLookup() = runTest {
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
        var clientLookups = 0
        val retryPlan = SyncRetryPlan(
            operations = listOf(trash),
            verificationRequirements = listOf(
                SyncRetryVerification(
                    retryOperationId = trash.id,
                    prerequisiteOperationId = "upload-1",
                    sourcePath = "a.jpg",
                    destinationPath = "/Camera/../Outside/a.jpg",
                    size = 10L,
                    operationType = SyncOperationType.UPLOAD_LOCAL_TO_REMOTE
                )
            )
        )

        val preflight = SyncRetryPreflight.verify(retryPlan) {
            clientLookups++
            FakeRetryRemoteFileClient()
        }

        assertEquals(0, clientLookups)
        assertFalse(preflight.canRun)
        assertEquals(setOf(trash.id), preflight.blockedRetryOperationIds)
        assertEquals(SyncRetryVerificationStatus.FAILED, preflight.results.single().status)
        assertEquals("远程目标路径不能包含 . 或 .. 相对路径段，已阻止源端回收重试", preflight.results.single().message)
    }

    @Test
    fun preflightBlocksRemoteUploadVerificationPathWithoutFileNameBeforeClientLookup() = runTest {
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
        var clientLookups = 0
        val retryPlan = SyncRetryPlan(
            operations = listOf(trash),
            verificationRequirements = listOf(
                SyncRetryVerification(
                    retryOperationId = trash.id,
                    prerequisiteOperationId = "upload-1",
                    sourcePath = "a.jpg",
                    destinationPath = "/Camera/",
                    size = 10L,
                    operationType = SyncOperationType.UPLOAD_LOCAL_TO_REMOTE
                )
            )
        )

        val preflight = SyncRetryPreflight.verify(retryPlan) {
            clientLookups++
            FakeRetryRemoteFileClient()
        }

        assertEquals(0, clientLookups)
        assertFalse(preflight.canRun)
        assertEquals(setOf(trash.id), preflight.blockedRetryOperationIds)
        assertEquals(SyncRetryVerificationStatus.FAILED, preflight.results.single().status)
        assertEquals("远程目标路径缺少文件名，已阻止源端回收重试", preflight.results.single().message)
    }

    @Test
    fun preflightAllowsRetryPlanWithoutVerificationRequirements() = runTest {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(listOf(upload)),
            operationResults = listOf(SyncOperationResult(upload, SyncOperationStatus.FAILED, "上传失败"))
        )

        val preflight = SyncRetryPreflight.verify(retryPlan) { null }

        assertTrue(preflight.canRun)
        assertTrue(preflight.results.isEmpty())
        assertTrue(preflight.blockedRetryOperationIds.isEmpty())
    }

    @Test
    fun preflightConvertsRemoteVerificationExceptionToFailedResult() = runTest {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))
        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(listOf(upload, trash)),
            operationResults = listOf(
                SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                SyncOperationResult(trash, SyncOperationStatus.FAILED, "本地回收失败")
            )
        )

        val preflight = SyncRetryPreflight.verify(retryPlan) {
            error("connection timeout")
        }

        assertFalse(preflight.canRun)
        assertEquals(setOf(trash.id), preflight.blockedRetryOperationIds)
        assertEquals(SyncRetryVerificationStatus.FAILED, preflight.results.single().status)
        assertEquals("重试预检失败：connection timeout", preflight.results.single().message)
    }

    @Test
    fun preflightConvertsLocalVerificationExceptionToFailedResult() = runTest {
        val download = operation("remote/a.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)
            .copy(destinationPath = "a.jpg")
        val remoteTrash = operation("remote/a.jpg", SyncOperationType.TRASH_REMOTE)
            .copy(prerequisiteOperationIds = setOf(download.id))
        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(listOf(download, remoteTrash)),
            operationResults = listOf(
                SyncOperationResult(download, SyncOperationStatus.SUCCESS),
                SyncOperationResult(remoteTrash, SyncOperationStatus.FAILED, "远程回收失败")
            )
        )

        val preflight = SyncRetryPreflight.verify(
            retryPlan = retryPlan,
            remoteClientForAccount = { null },
            localTargetMatches = { error("SAF permission revoked") }
        )

        assertFalse(preflight.canRun)
        assertEquals(setOf(remoteTrash.id), preflight.blockedRetryOperationIds)
        assertEquals(SyncRetryVerificationStatus.FAILED, preflight.results.single().status)
        assertEquals("重试预检失败：SAF permission revoked", preflight.results.single().message)
    }

    @Test
    fun preflightDoesNotSwallowCancellationException() = runTest {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))
        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(listOf(upload, trash)),
            operationResults = listOf(
                SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                SyncOperationResult(trash, SyncOperationStatus.FAILED, "本地回收失败")
            )
        )

        try {
            SyncRetryPreflight.verify(retryPlan) {
                throw CancellationException("cancel preflight")
            }
            fail("CancellationException should not be converted to a failed preflight result")
        } catch (expected: CancellationException) {
            assertEquals("cancel preflight", expected.message)
        }
    }

    @Test
    fun preflightBlocksRemoteTrashRetryUntilLocalDownloadTargetCanBeVerified() = runTest {
        val download = operation("remote/a.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)
            .copy(destinationPath = "a.jpg")
        val remoteTrash = operation("remote/a.jpg", SyncOperationType.TRASH_REMOTE)
            .copy(prerequisiteOperationIds = setOf(download.id))
        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(listOf(download, remoteTrash)),
            operationResults = listOf(
                SyncOperationResult(download, SyncOperationStatus.SUCCESS),
                SyncOperationResult(remoteTrash, SyncOperationStatus.FAILED, "远程回收失败")
            )
        )

        val preflight = SyncRetryPreflight.verify(retryPlan) { null }

        assertFalse(preflight.canRun)
        assertEquals(setOf(remoteTrash.id), preflight.blockedRetryOperationIds)
        assertEquals(SyncRetryVerificationStatus.NEEDS_LOCAL_VERIFICATION, preflight.results.single().status)
    }

    @Test
    fun preflightBlocksLocalVerificationRequirementWithoutRetryOperation() = runTest {
        val remoteTrash = operation("remote/a.jpg", SyncOperationType.TRASH_REMOTE)
        var localChecks = 0
        val retryPlan = SyncRetryPlan(
            operations = listOf(remoteTrash),
            verificationRequirements = listOf(
                SyncRetryVerification(
                    retryOperationId = "missing-retry-operation",
                    prerequisiteOperationId = "download-1",
                    sourcePath = "/Camera/a.jpg",
                    destinationPath = "a.jpg",
                    size = 10L,
                    operationType = SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL
                )
            )
        )

        val preflight = SyncRetryPreflight.verify(
            retryPlan = retryPlan,
            remoteClientForAccount = { null },
            localTargetMatches = {
                localChecks++
                true
            }
        )

        assertEquals(0, localChecks)
        assertFalse(preflight.canRun)
        assertEquals(setOf("missing-retry-operation"), preflight.blockedRetryOperationIds)
        assertEquals(SyncRetryVerificationStatus.FAILED, preflight.results.single().status)
        assertEquals("缺少重试操作，无法校验本地目标文件", preflight.results.single().message)
    }

    @Test
    fun preflightAllowsRemoteTrashRetryWhenLocalDownloadTargetStillMatches() = runTest {
        val download = operation("remote/a.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)
            .copy(destinationPath = "a.jpg")
        val remoteTrash = operation("remote/a.jpg", SyncOperationType.TRASH_REMOTE)
            .copy(prerequisiteOperationIds = setOf(download.id))
        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(listOf(download, remoteTrash)),
            operationResults = listOf(
                SyncOperationResult(download, SyncOperationStatus.SUCCESS),
                SyncOperationResult(remoteTrash, SyncOperationStatus.FAILED, "远程回收失败")
            )
        )

        val preflight = SyncRetryPreflight.verify(
            retryPlan = retryPlan,
            remoteClientForAccount = { null },
            localTargetMatches = { requirement ->
                requirement.destinationPath == "a.jpg" && requirement.size == 10L
            }
        )

        assertTrue(preflight.canRun)
        assertTrue(preflight.blockedRetryOperationIds.isEmpty())
        assertEquals(SyncRetryVerificationStatus.PASSED, preflight.results.single().status)
    }

    @Test
    fun preflightBlocksRemoteTrashRetryWhenLocalDownloadTargetChanged() = runTest {
        val download = operation("remote/a.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)
            .copy(destinationPath = "a.jpg")
        val remoteTrash = operation("remote/a.jpg", SyncOperationType.TRASH_REMOTE)
            .copy(prerequisiteOperationIds = setOf(download.id))
        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(listOf(download, remoteTrash)),
            operationResults = listOf(
                SyncOperationResult(download, SyncOperationStatus.SUCCESS),
                SyncOperationResult(remoteTrash, SyncOperationStatus.FAILED, "远程回收失败")
            )
        )

        val preflight = SyncRetryPreflight.verify(
            retryPlan = retryPlan,
            remoteClientForAccount = { null },
            localTargetMatches = { false }
        )

        assertFalse(preflight.canRun)
        assertEquals(setOf(remoteTrash.id), preflight.blockedRetryOperationIds)
        assertEquals(SyncRetryVerificationStatus.FAILED, preflight.results.single().status)
    }

    @Test
    fun preflightBlocksUnsafeRemoteDownloadSourceVerificationPath() = runTest {
        val remoteTrash = operation("remote/a.jpg", SyncOperationType.TRASH_REMOTE)
        var localChecks = 0
        val retryPlan = SyncRetryPlan(
            operations = listOf(remoteTrash),
            verificationRequirements = listOf(
                SyncRetryVerification(
                    retryOperationId = remoteTrash.id,
                    prerequisiteOperationId = "download-1",
                    sourcePath = "/Camera/../Outside/a.jpg",
                    destinationPath = "a.jpg",
                    size = 10L,
                    operationType = SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL
                )
            )
        )

        val preflight = SyncRetryPreflight.verify(
            retryPlan = retryPlan,
            remoteClientForAccount = { null },
            localTargetMatches = {
                localChecks++
                true
            }
        )

        assertEquals(0, localChecks)
        assertFalse(preflight.canRun)
        assertEquals(setOf(remoteTrash.id), preflight.blockedRetryOperationIds)
        assertEquals(SyncRetryVerificationStatus.FAILED, preflight.results.single().status)
        assertEquals("远程源路径不能包含 . 或 .. 相对路径段，已阻止源端回收重试", preflight.results.single().message)
    }

    @Test
    fun preflightBlocksRemoteDownloadSourceVerificationPathWithoutFileNameBeforeLocalCheck() = runTest {
        val remoteTrash = operation("remote/a.jpg", SyncOperationType.TRASH_REMOTE)
        var localChecks = 0
        val retryPlan = SyncRetryPlan(
            operations = listOf(remoteTrash),
            verificationRequirements = listOf(
                SyncRetryVerification(
                    retryOperationId = remoteTrash.id,
                    prerequisiteOperationId = "download-1",
                    sourcePath = "/Camera/",
                    destinationPath = "a.jpg",
                    size = 10L,
                    operationType = SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL
                )
            )
        )

        val preflight = SyncRetryPreflight.verify(
            retryPlan = retryPlan,
            remoteClientForAccount = { null },
            localTargetMatches = {
                localChecks++
                true
            }
        )

        assertEquals(0, localChecks)
        assertFalse(preflight.canRun)
        assertEquals(setOf(remoteTrash.id), preflight.blockedRetryOperationIds)
        assertEquals(SyncRetryVerificationStatus.FAILED, preflight.results.single().status)
        assertEquals("远程源路径缺少文件名，已阻止源端回收重试", preflight.results.single().message)
    }

    @Test
    fun preflightBlocksUnsafeLocalDownloadTargetVerificationPath() = runTest {
        val remoteTrash = operation("remote/a.jpg", SyncOperationType.TRASH_REMOTE)
        var localChecks = 0
        val retryPlan = SyncRetryPlan(
            operations = listOf(remoteTrash),
            verificationRequirements = listOf(
                SyncRetryVerification(
                    retryOperationId = remoteTrash.id,
                    prerequisiteOperationId = "download-1",
                    sourcePath = "/Camera/a.jpg",
                    destinationPath = "../Outside/a.jpg",
                    size = 10L,
                    operationType = SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL
                )
            )
        )

        val preflight = SyncRetryPreflight.verify(
            retryPlan = retryPlan,
            remoteClientForAccount = { null },
            localTargetMatches = {
                localChecks++
                true
            }
        )

        assertEquals(0, localChecks)
        assertFalse(preflight.canRun)
        assertEquals(setOf(remoteTrash.id), preflight.blockedRetryOperationIds)
        assertEquals(SyncRetryVerificationStatus.FAILED, preflight.results.single().status)
        assertEquals("本地目标路径不能包含 . 或 .. 相对路径段，已阻止远程源端回收重试", preflight.results.single().message)
    }

    @Test
    fun preflightBlocksLocalTrashDownloadTargetVerificationPath() = runTest {
        val remoteTrash = operation("remote/a.jpg", SyncOperationType.TRASH_REMOTE)
        var localChecks = 0
        val retryPlan = SyncRetryPlan(
            operations = listOf(remoteTrash),
            verificationRequirements = listOf(
                SyncRetryVerification(
                    retryOperationId = remoteTrash.id,
                    prerequisiteOperationId = "download-1",
                    sourcePath = "/Camera/a.jpg",
                    destinationPath = ".slidebox_trash/a.jpg",
                    size = 10L,
                    operationType = SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL
                )
            )
        )

        val preflight = SyncRetryPreflight.verify(
            retryPlan = retryPlan,
            remoteClientForAccount = { null },
            localTargetMatches = {
                localChecks++
                true
            }
        )

        assertEquals(0, localChecks)
        assertFalse(preflight.canRun)
        assertEquals(setOf(remoteTrash.id), preflight.blockedRetryOperationIds)
        assertEquals(SyncRetryVerificationStatus.FAILED, preflight.results.single().status)
        assertEquals("本地目标路径不能位于 .slidebox_trash 回收目录，已阻止远程源端回收重试", preflight.results.single().message)
    }

    @Test
    fun preflightBlocksLocalInternalDownloadTargetVerificationPath() = runTest {
        val remoteTrash = operation("remote/a.jpg", SyncOperationType.TRASH_REMOTE)
        var localChecks = 0
        val retryPlan = SyncRetryPlan(
            operations = listOf(remoteTrash),
            verificationRequirements = listOf(
                SyncRetryVerification(
                    retryOperationId = remoteTrash.id,
                    prerequisiteOperationId = "download-1",
                    sourcePath = "/Camera/a.jpg",
                    destinationPath = "a.jpg.slidebox_tmp",
                    size = 10L,
                    operationType = SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL
                )
            )
        )

        val preflight = SyncRetryPreflight.verify(
            retryPlan = retryPlan,
            remoteClientForAccount = { null },
            localTargetMatches = {
                localChecks++
                true
            }
        )

        assertEquals(0, localChecks)
        assertFalse(preflight.canRun)
        assertEquals(setOf(remoteTrash.id), preflight.blockedRetryOperationIds)
        assertEquals(SyncRetryVerificationStatus.FAILED, preflight.results.single().status)
        assertEquals("本地目标路径不能使用 Slidebox 内部临时文件名，已阻止远程源端回收重试", preflight.results.single().message)
    }

    @Test
    fun applyPreflightRemovesBlockedSourceTrashRetry() = runTest {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))
        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(listOf(upload, trash)),
            operationResults = listOf(
                SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                SyncOperationResult(trash, SyncOperationStatus.FAILED, "本地回收失败")
            )
        )
        val client = FakeRetryRemoteFileClient().apply {
            put("/Camera/a.jpg", ByteArray(9))
        }
        val preflight = SyncRetryPreflight.verify(retryPlan) { client }

        val executablePlan = SyncRetryPlanner.applyPreflight(retryPlan, preflight)

        assertTrue(executablePlan.operations.isEmpty())
        assertTrue(executablePlan.verificationRequirements.isEmpty())
        assertFalse(executablePlan.isReadyToExecute())
        assertEquals(listOf("远程目标文件不存在或大小不一致，已阻止源端回收重试"), executablePlan.warnings)
    }

    @Test
    fun applyPreflightKeepsVerifiedSourceTrashRetry() = runTest {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))
        val retryPlan = SyncRetryPlanner.fromPreviousRun(
            plan = SyncExecutionPlan(listOf(upload, trash)),
            operationResults = listOf(
                SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                SyncOperationResult(trash, SyncOperationStatus.FAILED, "本地回收失败")
            )
        )
        val client = FakeRetryRemoteFileClient().apply {
            put("/Camera/a.jpg", ByteArray(10))
        }
        val preflight = SyncRetryPreflight.verify(retryPlan) { client }

        val executablePlan = SyncRetryPlanner.applyPreflight(retryPlan, preflight)

        assertEquals(listOf(trash.id), executablePlan.operations.map { it.id })
        assertTrue(executablePlan.verificationRequirements.isEmpty())
        assertTrue(executablePlan.isReadyToExecute())
        assertTrue(executablePlan.warnings.isEmpty())
    }

    @Test
    fun applyPreflightRejectsMismatchedVerificationResultWithSameRetryOperationId() {
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
        val requirement = SyncRetryVerification(
            retryOperationId = trash.id,
            prerequisiteOperationId = "previous-copy",
            sourcePath = "a.jpg",
            destinationPath = "/Camera/a.jpg",
            size = 10L,
            operationType = SyncOperationType.UPLOAD_LOCAL_TO_REMOTE
        )
        val retryPlan = SyncRetryPlan(
            operations = listOf(trash),
            verificationRequirements = listOf(requirement)
        )
        val preflight = SyncRetryPreflightResult(
            results = listOf(
                SyncRetryVerificationResult(
                    requirement = requirement.copy(destinationPath = "/Camera/other.jpg"),
                    status = SyncRetryVerificationStatus.PASSED,
                    message = "远程目标文件已校验"
                )
            )
        )

        val executablePlan = SyncRetryPlanner.applyPreflight(retryPlan, preflight)

        assertTrue(executablePlan.operations.isEmpty())
        assertTrue(executablePlan.verificationRequirements.isEmpty())
        assertFalse(executablePlan.isReadyToExecute())
        assertEquals(listOf("重试预检结果不匹配，已阻止源端回收重试"), executablePlan.warnings)
    }

    @Test
    fun applyPreflightBlocksPlanWhenRequirementReferencesMissingRetryOperation() {
        val upload = operation("safe.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
        val requirement = SyncRetryVerification(
            retryOperationId = "missing-retry-operation",
            prerequisiteOperationId = "previous-copy",
            sourcePath = "a.jpg",
            destinationPath = "/Camera/a.jpg",
            size = 10L,
            operationType = SyncOperationType.UPLOAD_LOCAL_TO_REMOTE
        )
        val retryPlan = SyncRetryPlan(
            operations = listOf(upload, trash),
            verificationRequirements = listOf(requirement)
        )
        val preflight = SyncRetryPreflightResult(
            results = listOf(
                SyncRetryVerificationResult(
                    requirement = requirement,
                    status = SyncRetryVerificationStatus.PASSED,
                    message = "远程目标文件已校验"
                )
            )
        )

        val executablePlan = SyncRetryPlanner.applyPreflight(retryPlan, preflight)

        assertTrue(executablePlan.operations.isEmpty())
        assertTrue(executablePlan.verificationRequirements.isEmpty())
        assertFalse(executablePlan.isReadyToExecute())
        assertEquals(listOf("重试预检要求不属于当前重试计划，已阻止执行"), executablePlan.warnings)
    }

    @Test
    fun applyPreflightKeepsSafeRetryOperationsWhenAnotherOperationIsBlocked() {
        val upload = operation("safe.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val trash = operation("blocked.jpg", SyncOperationType.TRASH_LOCAL)
        val retryPlan = SyncRetryPlan(
            operations = listOf(upload, trash),
            verificationRequirements = listOf(
                SyncRetryVerification(
                    retryOperationId = trash.id,
                    prerequisiteOperationId = "previous-copy",
                    sourcePath = "blocked.jpg",
                    destinationPath = "/Camera/blocked.jpg",
                    size = 10L,
                    operationType = SyncOperationType.UPLOAD_LOCAL_TO_REMOTE
                )
            ),
            warnings = listOf("blocked.jpg 的源端回收需要重新校验")
        )
        val preflight = SyncRetryPreflightResult(
            results = listOf(
                SyncRetryVerificationResult(
                    requirement = retryPlan.verificationRequirements.single(),
                    status = SyncRetryVerificationStatus.FAILED,
                    message = "远程目标文件不存在或大小不一致，已阻止源端回收重试"
                )
            )
        )

        val executablePlan = SyncRetryPlanner.applyPreflight(retryPlan, preflight)

        assertEquals(listOf(upload.id), executablePlan.operations.map { it.id })
        assertTrue(executablePlan.verificationRequirements.isEmpty())
        assertTrue(executablePlan.isReadyToExecute())
        assertEquals(
            listOf(
                "blocked.jpg 的源端回收需要重新校验",
                "远程目标文件不存在或大小不一致，已阻止源端回收重试"
            ),
            executablePlan.warnings
        )
    }

    @Test
    fun applyPreflightRemovesOperationsThatDependOnBlockedPrerequisites() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val trash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))
        val retryPlan = SyncRetryPlan(
            operations = listOf(upload, trash)
        )
        val preflight = SyncRetryPreflightResult(
            results = listOf(
                SyncRetryVerificationResult(
                    requirement = SyncRetryVerification(
                        retryOperationId = upload.id,
                        prerequisiteOperationId = "previous-copy",
                        sourcePath = "a.jpg",
                        destinationPath = "/Camera/a.jpg",
                        size = 10L,
                        operationType = SyncOperationType.UPLOAD_LOCAL_TO_REMOTE
                    ),
                    status = SyncRetryVerificationStatus.FAILED,
                    message = "上传前置校验失败"
                )
            )
        )

        val executablePlan = SyncRetryPlanner.applyPreflight(retryPlan, preflight)

        assertTrue(executablePlan.operations.isEmpty())
        assertEquals(listOf("上传前置校验失败"), executablePlan.warnings)
    }

    private fun operation(path: String, type: SyncOperationType) = SyncOperation(
        type = type,
        riskType = riskType(type),
        ruleId = "rule-1",
        accountId = "account-1",
        accountName = "Home NAS",
        targetId = "album:camera",
        targetName = "Camera",
        sourcePath = path,
        destinationPath = "/Camera/$path",
        displayName = path.substringAfterLast('/'),
        size = 10L
    )

    private fun rule(ruleId: String) = SyncRule(
        id = ruleId,
        accountId = "account-1",
        targetId = "album:camera",
        targetType = SyncTargetType.ALBUM,
        targetName = "Camera",
        albumId = "album-camera",
        localRelativePath = "DCIM/Camera/",
        localTreeUri = null,
        remotePath = "/Camera",
        mode = SyncMode.PHONE_TO_REMOTE_MOVE,
        enabled = true,
        lastSyncAt = null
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

private class FakeRetryRemoteFileClient : RemoteFileClient {
    private val files = linkedMapOf<String, ByteArray>()

    fun put(path: String, bytes: ByteArray) {
        files[normalizeRemotePath(path)] = bytes
    }

    override suspend fun testConnection(): Result<Unit> = Result.success(Unit)

    override suspend fun listFiles(path: String): Result<List<RemoteFileEntry>> = Result.success(
        files
            .filterKeys { it.substringBeforeLast('/', "/") == normalizeRemotePath(path).trimEnd('/').ifBlank { "/" } }
            .map { (filePath, bytes) ->
                RemoteFileEntry(
                    path = filePath,
                    name = filePath.substringAfterLast('/'),
                    isDirectory = false,
                    size = bytes.size.toLong(),
                    modifiedAt = 1L
                )
            }
    )

    override suspend fun upload(path: String, input: InputStream, size: Long): Result<Unit> = runCatching {
        files[normalizeRemotePath(path)] = input.readBytes()
    }

    override suspend fun download(path: String): Result<InputStream> = runCatching {
        ByteArrayInputStream(files[normalizeRemotePath(path)] ?: error("missing"))
    }

    override suspend fun ensureDirectory(path: String): Result<Unit> = Result.success(Unit)

    override suspend fun moveToTrash(path: String): Result<Unit> = Result.success(Unit)

    override suspend fun delete(path: String): Result<Unit> = Result.success(Unit)
}
