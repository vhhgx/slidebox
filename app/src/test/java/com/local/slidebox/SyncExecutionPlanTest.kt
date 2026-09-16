package com.local.slidebox

import com.local.slidebox.data.sync.SyncMode
import com.local.slidebox.data.sync.SyncExecutionPlan
import com.local.slidebox.data.sync.SyncOperation
import com.local.slidebox.data.sync.SyncOperationExecutor
import com.local.slidebox.data.sync.SyncOperationMatcher
import com.local.slidebox.data.sync.SyncOperationResult
import com.local.slidebox.data.sync.SyncOperationResultMerger
import com.local.slidebox.data.sync.SyncOperationStatus
import com.local.slidebox.data.sync.SyncOperationType
import com.local.slidebox.data.sync.SyncPlanSafety
import com.local.slidebox.data.sync.SyncPlanSummarizer
import com.local.slidebox.data.sync.SyncRiskType
import com.local.slidebox.data.sync.SyncRule
import com.local.slidebox.data.sync.SyncSourceTrashBatchGate
import com.local.slidebox.data.sync.SyncSourceTrashGate
import com.local.slidebox.data.sync.SyncTargetType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncExecutionPlanTest {
    @Test
    fun unsupportedPlatformBlocksLocalMediaTrash() {
        val albumRule = rule("r1", "a1")
        val trash = operation("r1", "a1", "a.jpg", SyncOperationType.TRASH_LOCAL)

        val errors = SyncPlanSafety.unsupportedLocalMediaTrashErrors(
            operations = listOf(trash),
            ruleById = mapOf(albumRule.id to albumRule),
            supportsRecoverableLocalMediaTrash = false
        )

        assertEquals(1, errors.size)
        assertEquals(SyncOperationType.TRASH_LOCAL, errors.single().operationType)
        assertTrue(errors.single().message.contains("Android 10"))
    }

    @Test
    fun supportedPlatformAllowsLocalMediaTrash() {
        val albumRule = rule("r1", "a1")
        val trash = operation("r1", "a1", "a.jpg", SyncOperationType.TRASH_LOCAL)

        val errors = SyncPlanSafety.unsupportedLocalMediaTrashErrors(
            operations = listOf(trash),
            ruleById = mapOf(albumRule.id to albumRule),
            supportsRecoverableLocalMediaTrash = true
        )

        assertTrue(errors.isEmpty())
    }

    @Test
    fun unsupportedPlatformStillAllowsSafDirectoryTrash() {
        val directoryRule = rule("r1", "a1").copy(targetType = SyncTargetType.LOCAL_DIRECTORY)
        val trash = operation("r1", "a1", "a.jpg", SyncOperationType.TRASH_LOCAL)

        val errors = SyncPlanSafety.unsupportedLocalMediaTrashErrors(
            operations = listOf(trash),
            ruleById = mapOf(directoryRule.id to directoryRule),
            supportsRecoverableLocalMediaTrash = false
        )

        assertTrue(errors.isEmpty())
    }

    @Test
    fun summaryComesFromOperations() {
        val operations = listOf(
            operation("r1", "a1", "file-a", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE),
            operation("r1", "a1", "file-b", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL),
            operation("r1", "a1", "file-b", SyncOperationType.TRASH_REMOTE),
            operation("r1", "a1", "file-c", SyncOperationType.TRASH_LOCAL),
            operation("r1", "a1", "file-d", SyncOperationType.CONFLICT_COPY),
            operation("r1", "a1", "snapshot", SyncOperationType.WRITE_SNAPSHOT)
        )

        val summary = SyncPlanSummarizer.fromOperations(operations)

        assertEquals(1, summary.uploads)
        assertEquals(1, summary.downloads)
        assertEquals(1, summary.remoteTrash)
        assertEquals(1, summary.localTrash)
        assertEquals(1, summary.conflicts)
    }

    @Test
    fun multiAccountPhoneMoveDoesNotTrashWhenAnyAccountMissingUpload() {
        val first = rule("r1", "a1")
        val second = rule("r2", "a2")
        val trashOperations = SyncPlanSafety.localTrashOperationsAfterAllUploads(
            uploadOperationsByRule = mapOf(
                "r1" to listOf(operation("r1", "a1", "shared.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)),
                "r2" to emptyList()
            ),
            ruleById = listOf(first, second).associateBy { it.id }
        )

        assertTrue(trashOperations.isEmpty())
    }

    @Test
    fun multiAccountPhoneMoveTrashesOnlyFilesUploadedByEveryAccount() {
        val first = rule("r1", "a1")
        val second = rule("r2", "a2")
        val trashOperations = SyncPlanSafety.localTrashOperationsAfterAllUploads(
            uploadOperationsByRule = mapOf(
                "r1" to listOf(
                    operation("r1", "a1", "shared.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE),
                    operation("r1", "a1", "only-a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
                ),
                "r2" to listOf(operation("r2", "a2", "shared.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE))
            ),
            ruleById = listOf(first, second).associateBy { it.id }
        )

        assertEquals(listOf("shared.jpg"), trashOperations.map { it.sourcePath })
        assertEquals(SyncOperationType.TRASH_LOCAL, trashOperations.single().type)
        assertEquals("album:camera", trashOperations.single().targetId)
        assertEquals(2, trashOperations.single().prerequisiteOperationIds.size)
    }

    @Test
    fun operationWithFailedPrerequisiteCannotRun() {
        val upload = operation("r1", "a1", "shared.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val trash = operation("r1", "a1", "shared.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))
        val results = mapOf(upload.id to SyncOperationResult(upload, SyncOperationStatus.FAILED, "上传失败"))

        assertFalse(SyncOperationExecutor.canRun(trash, results))
        assertEquals(SyncOperationStatus.SKIPPED, SyncOperationExecutor.skipBecausePrerequisiteFailed(trash).status)
    }

    @Test
    fun blockedOperationsAreMarkedSkippedByPrerequisites() {
        val upload = operation("r1", "a1", "shared.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val runnableTrash = operation("r1", "a1", "shared.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))
        val failedUpload = operation("r1", "a1", "failed.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val blockedTrash = operation("r1", "a1", "failed.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(failedUpload.id))

        val skipped = SyncOperationExecutor.skipBlockedByPrerequisites(
            operations = listOf(runnableTrash, blockedTrash),
            existingResults = listOf(
                SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                SyncOperationResult(failedUpload, SyncOperationStatus.FAILED, "上传失败")
            )
        )

        assertEquals(listOf(blockedTrash.id), skipped.map { it.operation.id })
        assertEquals(SyncOperationStatus.SKIPPED, skipped.single().status)
    }

    @Test
    fun blockedOperationsTreatMismatchedPrerequisiteResultAsNotRunnable() {
        val upload = operation("r1", "a1", "shared.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val trash = operation("r1", "a1", "shared.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))
        val resultFromOtherRule = upload.copy(ruleId = "r2")

        val skipped = SyncOperationExecutor.skipBlockedByPrerequisites(
            operations = listOf(trash),
            existingResults = listOf(SyncOperationResult(resultFromOtherRule, SyncOperationStatus.SUCCESS)),
            expectedOperationsById = listOf(upload, trash).associateBy { it.id }
        )

        assertEquals(listOf(trash.id), skipped.map { it.operation.id })
        assertEquals(SyncOperationStatus.SKIPPED, skipped.single().status)
    }

    @Test
    fun sourceTrashGateBlocksWhenPlanOperationIsMissing() {
        val decision = SyncSourceTrashGate.evaluate(
            operation = null,
            resultsById = emptyMap(),
            cancelled = false,
            missingPlanMessage = "远程回收计划不存在：/remote/a.jpg"
        )

        assertFalse(decision.canTrash)
        assertEquals("远程回收计划不存在：/remote/a.jpg", decision.errorMessage)
        assertEquals(null, decision.operationResult)
    }

    @Test
    fun sourceTrashGateBlocksWhenCancelled() {
        val trash = operation("r1", "a1", "a.jpg", SyncOperationType.TRASH_REMOTE)

        val decision = SyncSourceTrashGate.evaluate(
            operation = trash,
            resultsById = emptyMap(),
            cancelled = true,
            missingPlanMessage = "远程回收计划不存在：/remote/a.jpg"
        )

        assertFalse(decision.canTrash)
        assertEquals(null, decision.errorMessage)
        assertEquals(null, decision.operationResult)
    }

    @Test
    fun sourceTrashGateSkipsWhenPrerequisiteFailed() {
        val download = operation("r1", "a1", "a.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)
        val trash = operation("r1", "a1", "a.jpg", SyncOperationType.TRASH_REMOTE)
            .copy(prerequisiteOperationIds = setOf(download.id))

        val decision = SyncSourceTrashGate.evaluate(
            operation = trash,
            resultsById = mapOf(download.id to SyncOperationResult(download, SyncOperationStatus.FAILED, "下载失败")),
            cancelled = false,
            missingPlanMessage = "远程回收计划不存在：/remote/a.jpg"
        )

        assertFalse(decision.canTrash)
        assertEquals(null, decision.errorMessage)
        assertEquals(SyncOperationStatus.SKIPPED, decision.operationResult?.status)
    }

    @Test
    fun sourceTrashGateAllowsWhenPrerequisitesSucceeded() {
        val download = operation("r1", "a1", "a.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)
        val trash = operation("r1", "a1", "a.jpg", SyncOperationType.TRASH_REMOTE)
            .copy(prerequisiteOperationIds = setOf(download.id))

        val decision = SyncSourceTrashGate.evaluate(
            operation = trash,
            resultsById = mapOf(download.id to SyncOperationResult(download, SyncOperationStatus.SUCCESS)),
            cancelled = false,
            missingPlanMessage = "远程回收计划不存在：/remote/a.jpg"
        )

        assertTrue(decision.canTrash)
        assertEquals(null, decision.errorMessage)
        assertEquals(null, decision.operationResult)
    }

    @Test
    fun sourceTrashGateSkipsWhenPrerequisiteResultDoesNotMatchPlanOperation() {
        val download = operation("r1", "a1", "a.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)
        val trash = operation("r1", "a1", "a.jpg", SyncOperationType.TRASH_REMOTE)
            .copy(prerequisiteOperationIds = setOf(download.id))
        val resultFromOtherRule = download.copy(ruleId = "r2")

        val decision = SyncSourceTrashGate.evaluate(
            operation = trash,
            resultsById = mapOf(download.id to SyncOperationResult(resultFromOtherRule, SyncOperationStatus.SUCCESS)),
            cancelled = false,
            missingPlanMessage = "远程回收计划不存在：/remote/a.jpg",
            expectedOperationsById = listOf(download, trash).associateBy { it.id }
        )

        assertFalse(decision.canTrash)
        assertEquals(null, decision.errorMessage)
        assertEquals(SyncOperationStatus.SKIPPED, decision.operationResult?.status)
    }

    @Test
    fun sourceTrashGateAllowsStandaloneTrashWhenPlanOperationExists() {
        val trash = operation("r1", "a1", "a.jpg", SyncOperationType.TRASH_REMOTE)

        val decision = SyncSourceTrashGate.evaluate(
            operation = trash,
            resultsById = emptyMap(),
            cancelled = false,
            missingPlanMessage = "远程回收计划不存在：/remote/a.jpg"
        )

        assertTrue(decision.canTrash)
        assertEquals(null, decision.errorMessage)
        assertEquals(null, decision.operationResult)
    }

    @Test
    fun sourceTrashGateSkipsWhenPrerequisiteResultIsMissing() {
        val download = operation("r1", "a1", "a.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)
        val trash = operation("r1", "a1", "a.jpg", SyncOperationType.TRASH_REMOTE)
            .copy(prerequisiteOperationIds = setOf(download.id))

        val decision = SyncSourceTrashGate.evaluate(
            operation = trash,
            resultsById = emptyMap(),
            cancelled = false,
            missingPlanMessage = "远程回收计划不存在：/remote/a.jpg"
        )

        assertFalse(decision.canTrash)
        assertEquals(null, decision.errorMessage)
        assertEquals(SyncOperationStatus.SKIPPED, decision.operationResult?.status)
    }

    @Test
    fun sourceTrashBatchGateKeepsOnlyRunnableItems() {
        val upload = operation("r1", "a1", "a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val runnableTrash = operation("r1", "a1", "a.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))
        val failedUpload = operation("r1", "a1", "b.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val blockedTrash = operation("r1", "a1", "b.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(failedUpload.id))
        val operationsByPath = mapOf(
            "a.jpg" to runnableTrash,
            "b.jpg" to blockedTrash
        )

        val decision = SyncSourceTrashBatchGate.evaluate(
            items = listOf("a.jpg", "b.jpg", "missing.jpg"),
            operationForItem = { operationsByPath[it] },
            existingResults = listOf(
                SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                SyncOperationResult(failedUpload, SyncOperationStatus.FAILED, "上传失败")
            ),
            missingPlanMessage = { "本地回收计划不存在：$it" }
        )

        assertEquals(listOf("a.jpg"), decision.runnableItems)
        assertTrue(decision.hasRunnableItems)
        assertEquals(listOf(blockedTrash.id), decision.skippedResults.map { it.operation.id })
        assertEquals(listOf(SyncOperationStatus.SKIPPED), decision.skippedResults.map { it.status })
        assertEquals(listOf("本地回收计划不存在：missing.jpg"), decision.missingPlanMessages)
    }

    @Test
    fun sourceTrashBatchGateRejectsPrerequisiteResultThatDoesNotMatchPlanOperation() {
        val upload = operation("r1", "a1", "a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val trash = operation("r1", "a1", "a.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))
        val resultFromOtherTarget = upload.copy(targetId = "album:other")

        val decision = SyncSourceTrashBatchGate.evaluate(
            items = listOf("a.jpg"),
            operationForItem = { trash },
            existingResults = listOf(SyncOperationResult(resultFromOtherTarget, SyncOperationStatus.SUCCESS)),
            missingPlanMessage = { "本地回收计划不存在：$it" },
            expectedOperationsById = listOf(upload, trash).associateBy { it.id }
        )

        assertTrue(decision.runnableItems.isEmpty())
        assertFalse(decision.hasRunnableItems)
        assertEquals(listOf(trash.id), decision.skippedResults.map { it.operation.id })
    }

    @Test
    fun sourceTrashBatchGateDoesNotReturnItemsWithoutPlan() {
        val decision = SyncSourceTrashBatchGate.evaluate(
            items = listOf("missing.jpg"),
            operationForItem = { null },
            existingResults = emptyList(),
            missingPlanMessage = { "本地回收计划不存在：$it" }
        )

        assertTrue(decision.runnableItems.isEmpty())
        assertFalse(decision.hasRunnableItems)
        assertTrue(decision.skippedResults.isEmpty())
        assertEquals(listOf("本地回收计划不存在：missing.jpg"), decision.missingPlanMessages)
    }

    @Test
    fun sourceTrashBatchGateReportsNoRunnableItemsForEmptyBatch() {
        val decision = SyncSourceTrashBatchGate.evaluate(
            items = emptyList<String>(),
            operationForItem = { null },
            existingResults = emptyList(),
            missingPlanMessage = { "本地回收计划不存在：$it" }
        )

        assertTrue(decision.runnableItems.isEmpty())
        assertFalse(decision.hasRunnableItems)
        assertTrue(decision.skippedResults.isEmpty())
        assertTrue(decision.missingPlanMessages.isEmpty())
    }

    @Test
    fun sourceTrashBatchGateBlocksAllItemsWhenCancelled() {
        val upload = operation("r1", "a1", "a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val trash = operation("r1", "a1", "a.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))

        val decision = SyncSourceTrashBatchGate.evaluate(
            items = listOf("a.jpg", "missing.jpg"),
            operationForItem = { if (it == "a.jpg") trash else null },
            existingResults = listOf(SyncOperationResult(upload, SyncOperationStatus.SUCCESS)),
            missingPlanMessage = { "本地回收计划不存在：$it" },
            cancelled = true
        )

        assertTrue(decision.runnableItems.isEmpty())
        assertFalse(decision.hasRunnableItems)
        assertTrue(decision.skippedResults.isEmpty())
        assertTrue(decision.missingPlanMessages.isEmpty())
    }

    @Test
    fun ruleRemoteTrashPathIsRejected() {
        val rule = rule("r1", "a1").copy(remotePath = "/Camera/.slidebox_trash")

        val errors = SyncPlanSafety.ruleRemoteTrashPathErrors(listOf(rule))

        assertEquals(1, errors.size)
        assertEquals("远程路径不能位于 .slidebox_trash 回收目录", errors.single().message)
        assertEquals("/Camera/.slidebox_trash", errors.single().fileName)
    }

    @Test
    fun ruleRemoteTrashPathRejectsBackslashPaths() {
        val rule = rule("r1", "a1").copy(remotePath = "\\Camera\\.slidebox_trash\\nested")

        val errors = SyncPlanSafety.ruleRemoteTrashPathErrors(listOf(rule))

        assertEquals(1, errors.size)
        assertEquals("远程路径不能位于 .slidebox_trash 回收目录", errors.single().message)
    }

    @Test
    fun ruleUnsafeRemotePathIsRejected() {
        val rule = rule("r1", "a1").copy(remotePath = "/Camera/../Outside")

        val errors = SyncPlanSafety.ruleUnsafeRemotePathErrors(listOf(rule))

        assertEquals(1, errors.size)
        assertEquals("远程路径不能包含 . 或 .. 相对路径段", errors.single().message)
        assertEquals("/Camera/../Outside", errors.single().fileName)
    }

    @Test
    fun remoteOperationInsideTrashPathIsRejected() {
        val upload = operation("r1", "a1", "a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
            .copy(destinationPath = "/Camera/.slidebox_trash/a.jpg")

        val errors = SyncPlanSafety.remoteTrashPathOperationErrors(listOf(upload))

        assertEquals(1, errors.size)
        assertEquals(SyncOperationType.UPLOAD_LOCAL_TO_REMOTE, errors.single().operationType)
        assertEquals("远程操作路径不能位于 .slidebox_trash 回收目录", errors.single().message)
    }

    @Test
    fun remoteOperationWithUnsafePathSegmentsIsRejected() {
        val upload = operation("r1", "a1", "a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
            .copy(destinationPath = "/Camera/../Outside/a.jpg")

        val errors = SyncPlanSafety.remoteUnsafePathOperationErrors(listOf(upload))

        assertEquals(1, errors.size)
        assertEquals(SyncOperationType.UPLOAD_LOCAL_TO_REMOTE, errors.single().operationType)
        assertEquals("远程操作路径不能包含 . 或 .. 相对路径段", errors.single().message)
    }

    @Test
    fun remoteFileOperationWithoutFileNameIsRejected() {
        val upload = operation("r1", "a1", "a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
            .copy(destinationPath = "/Camera/")

        val errors = SyncPlanSafety.remoteFilePathOperationErrors(listOf(upload))

        assertEquals(1, errors.size)
        assertEquals(SyncOperationType.UPLOAD_LOCAL_TO_REMOTE, errors.single().operationType)
        assertEquals("远程文件操作路径缺少文件名", errors.single().message)
    }

    @Test
    fun remoteFilePathOperationErrorDoesNotDuplicateUnsafePathErrors() {
        val upload = operation("r1", "a1", "a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
            .copy(destinationPath = "/Camera/../Outside/")

        val errors = SyncPlanSafety.remoteFilePathOperationErrors(listOf(upload))

        assertTrue(errors.isEmpty())
    }

    @Test
    fun localTrashOperationDoesNotUseRemoteTrashPathSafety() {
        val localTrash = operation("r1", "a1", ".slidebox_trash/a.jpg", SyncOperationType.TRASH_LOCAL)

        val errors = SyncPlanSafety.remoteTrashPathOperationErrors(listOf(localTrash))

        assertTrue(errors.isEmpty())
    }

    @Test
    fun duplicateOperationIdsAreRejectedAsPlanErrors() {
        val upload = operation("r1", "a1", "a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val otherRuleUpload = operation("r2", "a2", "b.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
            .copy(id = upload.id)

        val errors = SyncPlanSafety.duplicateOperationIdErrors(listOf(upload, otherRuleUpload))

        assertEquals(2, errors.size)
        assertEquals(
            listOf("同步计划包含重复操作编号", "同步计划包含重复操作编号"),
            errors.map { it.message }
        )
        assertEquals(setOf("r1", "r2"), errors.map { it.ruleId }.toSet())
    }

    @Test
    fun duplicateUploadDestinationOnSameAccountIsPlanError() {
        val first = operation("r1", "a1", "a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
            .copy(destinationPath = "/Camera/a.jpg")
        val second = operation("r2", "a1", "b.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
            .copy(destinationPath = "\\Camera\\a.jpg")

        val errors = SyncPlanSafety.duplicateCopyDestinationErrors(listOf(first, second))

        assertEquals(2, errors.size)
        assertTrue(errors.all { it.message == "复制操作目标路径重复" })
    }

    @Test
    fun sameUploadDestinationOnDifferentAccountsIsAllowed() {
        val first = operation("r1", "a1", "a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
            .copy(destinationPath = "/Camera/a.jpg")
        val second = operation("r2", "a2", "b.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
            .copy(destinationPath = "/Camera/a.jpg")

        val errors = SyncPlanSafety.duplicateCopyDestinationErrors(listOf(first, second))

        assertTrue(errors.isEmpty())
    }

    @Test
    fun duplicateDownloadDestinationOnSameTargetIsPlanError() {
        val first = operation("r1", "a1", "remote/a.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)
            .copy(destinationPath = "Camera/a.jpg")
        val second = operation("r2", "a2", "remote/b.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)
            .copy(destinationPath = "/Camera//a.jpg")

        val errors = SyncPlanSafety.duplicateCopyDestinationErrors(listOf(first, second))

        assertEquals(2, errors.size)
        assertTrue(errors.all { it.message == "复制操作目标路径重复" })
    }

    @Test
    fun localDownloadTargetUsingInternalTempNameIsRejected() {
        val download = operation("r1", "a1", "remote/a.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)
            .copy(destinationPath = "a.jpg.slidebox_tmp")

        val errors = SyncPlanSafety.localPathOperationErrors(listOf(download))

        assertEquals(1, errors.size)
        assertEquals(SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL, errors.single().operationType)
        assertEquals("a.jpg.slidebox_tmp", errors.single().fileName)
        assertEquals("本地操作路径不能使用 Slidebox 内部临时文件名", errors.single().message)
    }

    @Test
    fun localUploadSourceWithUnsafeRelativeSegmentsIsRejected() {
        val upload = operation("r1", "a1", "Trips/../a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)

        val errors = SyncPlanSafety.localPathOperationErrors(listOf(upload))

        assertEquals(1, errors.size)
        assertEquals(SyncOperationType.UPLOAD_LOCAL_TO_REMOTE, errors.single().operationType)
        assertEquals("本地操作路径不能包含 . 或 .. 相对路径段", errors.single().message)
    }

    @Test
    fun localTrashSourceInsideTrashDirectoryIsRejected() {
        val localTrash = operation("r1", "a1", ".slidebox_trash/a.jpg", SyncOperationType.TRASH_LOCAL)

        val errors = SyncPlanSafety.localPathOperationErrors(listOf(localTrash))

        assertEquals(1, errors.size)
        assertEquals(SyncOperationType.TRASH_LOCAL, errors.single().operationType)
        assertEquals("本地操作路径不能位于 .slidebox_trash 回收目录", errors.single().message)
    }

    @Test
    fun phoneMoveTrashWithoutUploadPrerequisiteIsRejected() {
        val rule = rule("r1", "a1", SyncMode.PHONE_TO_REMOTE_MOVE)
        val unsafeTrash = operation("r1", "a1", "shared.jpg", SyncOperationType.TRASH_LOCAL)

        val errors = SyncPlanSafety.singleDirectionTrashPrerequisiteErrors(
            operations = listOf(unsafeTrash),
            ruleById = mapOf(rule.id to rule)
        )

        assertEquals(1, errors.size)
        assertEquals(SyncOperationType.TRASH_LOCAL, errors.single().operationType)
        assertEquals("源端回收缺少成功复制前置条件", errors.single().message)
    }

    @Test
    fun remoteMoveTrashWithoutDownloadPrerequisiteIsRejected() {
        val rule = rule("r1", "a1", SyncMode.REMOTE_TO_PHONE_MOVE)
        val unsafeTrash = operation("r1", "a1", "shared.jpg", SyncOperationType.TRASH_REMOTE)

        val errors = SyncPlanSafety.singleDirectionTrashPrerequisiteErrors(
            operations = listOf(unsafeTrash),
            ruleById = mapOf(rule.id to rule)
        )

        assertEquals(1, errors.size)
        assertEquals(SyncOperationType.TRASH_REMOTE, errors.single().operationType)
    }

    @Test
    fun singleDirectionTrashWithMatchingCopyPrerequisiteIsAccepted() {
        val rule = rule("r1", "a1", SyncMode.REMOTE_TO_PHONE_MOVE)
        val download = operation("r1", "a1", "shared.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)
        val remoteTrash = operation("r1", "a1", "shared.jpg", SyncOperationType.TRASH_REMOTE)
            .copy(prerequisiteOperationIds = setOf(download.id))

        val errors = SyncPlanSafety.singleDirectionTrashPrerequisiteErrors(
            operations = listOf(download, remoteTrash),
            ruleById = mapOf(rule.id to rule)
        )

        assertTrue(errors.isEmpty())
    }

    @Test
    fun phoneMoveTrashWithDifferentUploadPrerequisiteSourceIsRejected() {
        val rule = rule("r1", "a1", SyncMode.PHONE_TO_REMOTE_MOVE)
        val upload = operation("r1", "a1", "other.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val localTrash = operation("r1", "a1", "shared.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))

        val errors = SyncPlanSafety.singleDirectionTrashPrerequisiteErrors(
            operations = listOf(upload, localTrash),
            ruleById = mapOf(rule.id to rule)
        )

        assertEquals(1, errors.size)
        assertEquals(SyncOperationType.TRASH_LOCAL, errors.single().operationType)
        assertEquals("源端回收缺少成功复制前置条件", errors.single().message)
    }

    @Test
    fun phoneMoveTrashWithDifferentTargetUploadPrerequisiteIsRejected() {
        val rule = rule("r1", "a1", SyncMode.PHONE_TO_REMOTE_MOVE)
        val upload = operation("r2", "a2", "shared.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
            .copy(targetId = "album:screenshots", targetName = "Screenshots")
        val localTrash = operation("r1", "a1", "shared.jpg", SyncOperationType.TRASH_LOCAL)
            .copy(prerequisiteOperationIds = setOf(upload.id))

        val errors = SyncPlanSafety.singleDirectionTrashPrerequisiteErrors(
            operations = listOf(upload, localTrash),
            ruleById = mapOf(rule.id to rule, "r2" to rule("r2", "a2", SyncMode.PHONE_TO_REMOTE_MOVE).copy(targetId = "album:screenshots"))
        )

        assertEquals(1, errors.size)
        assertEquals(SyncOperationType.TRASH_LOCAL, errors.single().operationType)
        assertEquals("源端回收缺少成功复制前置条件", errors.single().message)
    }

    @Test
    fun remoteMoveTrashWithDifferentDownloadPrerequisiteSourceIsRejected() {
        val rule = rule("r1", "a1", SyncMode.REMOTE_TO_PHONE_MOVE)
        val download = operation("r1", "a1", "other.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)
        val remoteTrash = operation("r1", "a1", "shared.jpg", SyncOperationType.TRASH_REMOTE)
            .copy(prerequisiteOperationIds = setOf(download.id))

        val errors = SyncPlanSafety.singleDirectionTrashPrerequisiteErrors(
            operations = listOf(download, remoteTrash),
            ruleById = mapOf(rule.id to rule)
        )

        assertEquals(1, errors.size)
        assertEquals(SyncOperationType.TRASH_REMOTE, errors.single().operationType)
        assertEquals("源端回收缺少成功复制前置条件", errors.single().message)
    }

    @Test
    fun remoteMoveTrashWithDifferentRuleDownloadPrerequisiteIsRejected() {
        val rule = rule("r1", "a1", SyncMode.REMOTE_TO_PHONE_MOVE)
        val otherRule = rule("r2", "a1", SyncMode.REMOTE_TO_PHONE_MOVE)
        val download = operation("r2", "a1", "shared.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)
        val remoteTrash = operation("r1", "a1", "shared.jpg", SyncOperationType.TRASH_REMOTE)
            .copy(prerequisiteOperationIds = setOf(download.id))

        val errors = SyncPlanSafety.singleDirectionTrashPrerequisiteErrors(
            operations = listOf(download, remoteTrash),
            ruleById = mapOf(rule.id to rule, otherRule.id to otherRule)
        )

        assertEquals(1, errors.size)
        assertEquals(SyncOperationType.TRASH_REMOTE, errors.single().operationType)
        assertEquals("源端回收缺少成功复制前置条件", errors.single().message)
    }

    @Test
    fun twoWayStandaloneTrashDoesNotNeedCopyPrerequisite() {
        val rule = rule("r1", "a1", SyncMode.TWO_WAY)
        val localTrash = operation("r1", "a1", "shared.jpg", SyncOperationType.TRASH_LOCAL)
        val remoteTrash = operation("r1", "a1", "shared.jpg", SyncOperationType.TRASH_REMOTE)

        val errors = SyncPlanSafety.singleDirectionTrashPrerequisiteErrors(
            operations = listOf(localTrash, remoteTrash),
            ruleById = mapOf(rule.id to rule)
        )

        assertTrue(errors.isEmpty())
    }

    @Test
    fun cancellationSkipsOnlyUnfinishedOperations() {
        val upload = operation("r1", "a1", "a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val download = operation("r1", "a1", "b.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)
        val trash = operation("r1", "a1", "a.jpg", SyncOperationType.TRASH_LOCAL)
        val skipped = SyncOperationExecutor.skipUnfinishedBecauseCancelled(
            plan = SyncExecutionPlan(listOf(upload, download, trash)),
            existingResults = listOf(SyncOperationResult(upload, SyncOperationStatus.SUCCESS))
        )

        assertEquals(listOf(download.id, trash.id), skipped.map { it.operation.id })
        assertEquals(listOf(SyncOperationStatus.SKIPPED, SyncOperationStatus.SKIPPED), skipped.map { it.status })
        assertEquals(listOf("同步已取消，未执行", "同步已取消，未执行"), skipped.map { it.message })
    }

    @Test
    fun failureSkipsOnlyUnfinishedOperations() {
        val upload = operation("r1", "a1", "a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val download = operation("r1", "a1", "b.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)
        val snapshot = operation("r1", "a1", "snapshot", SyncOperationType.WRITE_SNAPSHOT)
        val skipped = SyncOperationExecutor.skipUnfinishedBecauseFailed(
            plan = SyncExecutionPlan(listOf(upload, download, snapshot)),
            existingResults = listOf(SyncOperationResult(upload, SyncOperationStatus.FAILED, "上传失败"))
        )

        assertEquals(listOf(download.id, snapshot.id), skipped.map { it.operation.id })
        assertEquals(listOf(SyncOperationStatus.SKIPPED, SyncOperationStatus.SKIPPED), skipped.map { it.status })
        assertEquals(listOf("同步失败，未执行", "同步失败，未执行"), skipped.map { it.message })
    }

    @Test
    fun successfulSummaryIgnoresFailedSkippedAndCancelledOperations() {
        val upload = operation("r1", "a1", "a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val download = operation("r1", "a1", "b.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)
        val trash = operation("r1", "a1", "a.jpg", SyncOperationType.TRASH_LOCAL)
        val remoteTrash = operation("r1", "a1", "b.jpg", SyncOperationType.TRASH_REMOTE)

        val summary = SyncOperationExecutor.summarizeSuccessful(
            listOf(
                SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                SyncOperationResult(download, SyncOperationStatus.FAILED, "下载失败"),
                SyncOperationResult(trash, SyncOperationStatus.SKIPPED, "前置失败"),
                SyncOperationExecutor.cancel(remoteTrash)
            )
        )

        assertEquals(1, summary.uploads)
        assertEquals(0, summary.downloads)
        assertEquals(0, summary.localTrash)
        assertEquals(0, summary.remoteTrash)
    }

    @Test
    fun successfulSummaryCountsEachOperationOnlyOnce() {
        val upload = operation("r1", "a1", "a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val sameIdOtherRule = upload.copy(ruleId = "r2")

        val summary = SyncOperationExecutor.summarizeSuccessful(
            listOf(
                SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                SyncOperationResult(upload, SyncOperationStatus.SUCCESS),
                SyncOperationResult(sameIdOtherRule, SyncOperationStatus.SUCCESS)
            )
        )

        assertEquals(2, summary.uploads)
    }

    @Test
    fun resultMergerAddsNewOperationResult() {
        val upload = operation("r1", "a1", "a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val results = mutableListOf<SyncOperationResult>()

        val changed = SyncOperationResultMerger.addOrReplace(
            results,
            SyncOperationResult(upload, SyncOperationStatus.SUCCESS)
        )

        assertTrue(changed)
        assertEquals(listOf(SyncOperationStatus.SUCCESS), results.map { it.status })
    }

    @Test
    fun resultMergerReplacesSkippedWithConcreteResult() {
        val upload = operation("r1", "a1", "a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val results = mutableListOf(SyncOperationResult(upload, SyncOperationStatus.SKIPPED, "同步失败，未执行"))

        val changed = SyncOperationResultMerger.addOrReplace(
            results,
            SyncOperationResult(upload, SyncOperationStatus.FAILED, "上传校验失败")
        )

        assertTrue(changed)
        assertEquals(listOf(SyncOperationStatus.FAILED), results.map { it.status })
        assertEquals(listOf("上传校验失败"), results.map { it.message })
    }

    @Test
    fun resultMergerDoesNotReplaceDifferentOperationWithSameId() {
        val upload = operation("r1", "a1", "a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val resultFromOtherRule = upload.copy(ruleId = "r2")
        val results = mutableListOf(SyncOperationResult(resultFromOtherRule, SyncOperationStatus.SKIPPED, "同步失败，未执行"))

        val changed = SyncOperationResultMerger.addOrReplace(
            results,
            SyncOperationResult(upload, SyncOperationStatus.SUCCESS)
        )

        assertTrue(changed)
        assertEquals(listOf(resultFromOtherRule, upload), results.map { it.operation })
        assertEquals(listOf(SyncOperationStatus.SKIPPED, SyncOperationStatus.SUCCESS), results.map { it.status })
    }

    @Test
    fun resultMergerDoesNotReplaceConcreteResultWithSkipped() {
        val upload = operation("r1", "a1", "a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val results = mutableListOf(SyncOperationResult(upload, SyncOperationStatus.FAILED, "上传校验失败"))

        val changed = SyncOperationResultMerger.addOrReplace(
            results,
            SyncOperationResult(upload, SyncOperationStatus.SKIPPED, "同步失败，未执行")
        )

        assertFalse(changed)
        assertEquals(listOf(SyncOperationStatus.FAILED), results.map { it.status })
        assertEquals(listOf("上传校验失败"), results.map { it.message })
    }

    @Test
    fun failedAndCancelledOperationResultsFormatErrors() {
        val failed = operation("r1", "a1", "a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val cancelled = operation("r1", "a1", "b.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)

        val errors = SyncOperationExecutor.errors(
            listOf(
                SyncOperationResult(failed, SyncOperationStatus.FAILED, "上传校验失败"),
                SyncOperationExecutor.cancel(cancelled),
                SyncOperationResult(operation("r1", "a1", "c.jpg", SyncOperationType.TRASH_LOCAL), SyncOperationStatus.SKIPPED, "前置失败")
            )
        )

        assertEquals(
            listOf(
                "Camera · a1：a.jpg：上传：上传校验失败",
                "Camera · a1：b.jpg：下载：同步已取消"
            ),
            errors
        )
    }

    @Test
    fun operationErrorsUseAccountDisplayNameWhenPresent() {
        val failed = operation("r1", "a1", "a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
            .copy(accountName = "Home NAS")

        val errors = SyncOperationExecutor.errors(
            listOf(SyncOperationResult(failed, SyncOperationStatus.FAILED, "上传校验失败"))
        )

        assertEquals(listOf("Camera · Home NAS：a.jpg：上传：上传校验失败"), errors)
    }

    @Test
    fun operationErrorsFallBackToAccountIdWhenDisplayNameIsBlank() {
        val failed = operation("r1", "a1", "a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
            .copy(accountName = "")

        val errors = SyncOperationExecutor.errors(
            listOf(SyncOperationResult(failed, SyncOperationStatus.FAILED, "上传校验失败"))
        )

        assertEquals(listOf("Camera · a1：a.jpg：上传：上传校验失败"), errors)
    }

    @Test
    fun downloadOperationMatchesWhenLocalDestinationWasRenamed() {
        val download = operation("r1", "a1", "remote/a.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)
            .copy(destinationPath = "a.jpg")

        val matched = SyncOperationMatcher.find(
            operations = listOf(download),
            ruleId = "r1",
            targetId = null,
            type = SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL,
            sourcePath = "remote/a.jpg",
            destinationPath = "a_1.jpg"
        )

        assertEquals(download.id, matched?.id)
    }

    @Test
    fun downloadOperationDoesNotMatchArbitraryRenamedDestination() {
        val download = operation("r1", "a1", "remote/a.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)
            .copy(destinationPath = "a.jpg")

        val matched = SyncOperationMatcher.find(
            operations = listOf(download),
            ruleId = "r1",
            targetId = null,
            type = SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL,
            sourcePath = "remote/a.jpg",
            destinationPath = "other/a_1.jpg"
        )

        assertEquals(null, matched)
    }

    @Test
    fun downloadOperationDoesNotFallbackWhenSourceMatchesMultipleDestinations() {
        val firstDownload = operation("r1", "a1", "remote/a.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)
            .copy(destinationPath = "a.jpg")
        val secondDownload = operation("r1", "a1", "remote/a.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)
            .copy(destinationPath = "a.jpg")

        val matched = SyncOperationMatcher.find(
            operations = listOf(firstDownload, secondDownload),
            ruleId = "r1",
            targetId = null,
            type = SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL,
            sourcePath = "remote/a.jpg",
            destinationPath = "a_1.jpg"
        )

        assertEquals(null, matched)
    }

    @Test
    fun copyOperationDoesNotMatchWhenDestinationPathIsMissing() {
        val upload = operation("r1", "a1", "a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
            .copy(destinationPath = "/remote/a.jpg")

        val matched = SyncOperationMatcher.find(
            operations = listOf(upload),
            ruleId = "r1",
            targetId = null,
            type = SyncOperationType.UPLOAD_LOCAL_TO_REMOTE,
            sourcePath = "a.jpg",
            destinationPath = null
        )

        assertEquals(null, matched)
    }

    @Test
    fun nonDownloadOperationDoesNotMatchDifferentDestination() {
        val upload = operation("r1", "a1", "a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
            .copy(destinationPath = "/remote/a.jpg")

        val matched = SyncOperationMatcher.find(
            operations = listOf(upload),
            ruleId = "r1",
            targetId = null,
            type = SyncOperationType.UPLOAD_LOCAL_TO_REMOTE,
            sourcePath = "a.jpg",
            destinationPath = "/remote/a_1.jpg"
        )

        assertEquals(null, matched)
    }

    private fun rule(
        id: String,
        accountId: String,
        mode: SyncMode = SyncMode.PHONE_TO_REMOTE_MOVE
    ) = SyncRule(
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

    private fun operation(
        ruleId: String,
        accountId: String,
        path: String,
        type: SyncOperationType
    ) = SyncOperation(
        type = type,
        riskType = riskType(type),
        ruleId = ruleId,
        accountId = accountId,
        targetId = "album:camera",
        targetName = "Camera",
        sourcePath = path,
        destinationPath = "/Camera/$path",
        displayName = path.substringAfterLast('/'),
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
