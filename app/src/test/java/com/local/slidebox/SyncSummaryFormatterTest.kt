package com.local.slidebox

import com.local.slidebox.data.sync.SyncPlanSummary
import com.local.slidebox.data.sync.SyncRetryPlan
import com.local.slidebox.data.sync.SyncRunResult
import com.local.slidebox.data.sync.SyncRunStatus
import com.local.slidebox.data.sync.SyncOperation
import com.local.slidebox.data.sync.SyncOperationResult
import com.local.slidebox.data.sync.SyncOperationStatus
import com.local.slidebox.data.sync.SyncOperationType
import com.local.slidebox.data.sync.SyncPreview
import com.local.slidebox.data.sync.SyncRiskType
import com.local.slidebox.data.sync.hasBlockingErrors
import com.local.slidebox.data.sync.hasRetryableOperations
import com.local.slidebox.data.sync.toChineseSentence
import com.local.slidebox.data.sync.toDetailedLogMessage
import com.local.slidebox.data.sync.toDisplayText
import com.local.slidebox.data.sync.toLogMessage
import com.local.slidebox.data.sync.toSlashSeparatedText
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncSummaryFormatterTest {
    @Test
    fun chineseSentenceOmitsSkippedWhenZero() {
        val summary = SyncPlanSummary(uploads = 1, downloads = 2, localTrash = 3, remoteTrash = 4, conflicts = 5)

        assertEquals(
            "上传 1，下载 2，本地进回收站 3，远程进回收站 4，冲突 5。",
            summary.toChineseSentence()
        )
    }

    @Test
    fun chineseSentenceIncludesSkippedWhenPresent() {
        val summary = SyncPlanSummary(uploads = 1, skipped = 2)

        assertEquals(
            "上传 1，下载 0，本地进回收站 0，远程进回收站 0，冲突 0，未执行 2。",
            summary.toChineseSentence()
        )
    }

    @Test
    fun chineseSentenceIncludesPendingAuthorizationWhenPresent() {
        val summary = SyncPlanSummary(uploads = 1, skipped = 2, pendingAuthorization = 3)

        assertEquals(
            "上传 1，下载 0，本地进回收站 0，远程进回收站 0，冲突 0，未执行 2，待授权 3。",
            summary.toChineseSentence()
        )
    }

    @Test
    fun chineseSentenceIncludesDeletesWhenPresent() {
        val summary = SyncPlanSummary(uploads = 1, deletes = 2, conflicts = 3)

        assertEquals(
            "上传 1，下载 0，本地进回收站 0，远程进回收站 0，删除 2，冲突 3。",
            summary.toChineseSentence()
        )
    }

    @Test
    fun slashSeparatedTextIncludesSkippedWhenPresent() {
        val summary = SyncPlanSummary(downloads = 1, skipped = 3)

        assertEquals(
            "上传 0 / 下载 1 / 本地回收 0 / 远程回收 0 / 冲突 0 / 未执行 3",
            summary.toSlashSeparatedText()
        )
    }

    @Test
    fun slashSeparatedTextIncludesPendingAuthorizationWhenPresent() {
        val summary = SyncPlanSummary(downloads = 1, pendingAuthorization = 2)

        assertEquals(
            "上传 0 / 下载 1 / 本地回收 0 / 远程回收 0 / 冲突 0 / 待授权 2",
            summary.toSlashSeparatedText()
        )
    }

    @Test
    fun slashSeparatedTextIncludesDeletesWhenPresent() {
        val summary = SyncPlanSummary(downloads = 1, deletes = 2, pendingAuthorization = 3)

        assertEquals(
            "上传 0 / 下载 1 / 本地回收 0 / 远程回收 0 / 删除 2 / 冲突 0 / 待授权 3",
            summary.toSlashSeparatedText()
        )
    }

    @Test
    fun logMessageAppendsIncompleteCountsToPrimaryMessage() {
        val summary = SyncPlanSummary(skipped = 2, pendingAuthorization = 1)

        assertEquals(
            "远程回收失败 · 未完成：未执行 2，待授权 1",
            summary.toLogMessage("远程回收失败")
        )
    }

    @Test
    fun logMessageUsesIncompleteCountsWhenPrimaryMessageIsMissing() {
        val summary = SyncPlanSummary(pendingAuthorization = 3)

        assertEquals("未完成：待授权 3", summary.toLogMessage(null))
    }

    @Test
    fun logMessageReturnsPrimaryMessageWhenRunIsComplete() {
        val summary = SyncPlanSummary(uploads = 1)

        assertEquals("同步完成", summary.toLogMessage("同步完成"))
    }

    @Test
    fun detailedLogMessagePersistsNonSuccessfulOperationDetails() {
        val failed = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val skipped = operation("b.jpg", SyncOperationType.TRASH_LOCAL)
        val pending = operation("c.jpg", SyncOperationType.TRASH_LOCAL)
        val summary = SyncPlanSummary(uploads = 1, skipped = 1, pendingAuthorization = 1)

        assertEquals(
            "上传校验失败 · 未完成：未执行 1，待授权 1\n" +
                "结果：失败 1，未执行 1，待授权 1\n" +
                "明细：\n" +
                "失败 · Camera · account-1：a.jpg：上传：上传校验失败\n" +
                "未执行 · Camera · account-1：b.jpg：本地回收：前置操作未成功，已跳过\n" +
                "待授权 · Camera · account-1：c.jpg：本地回收：等待系统回收站确认",
            summary.toDetailedLogMessage(
                primaryMessage = "上传校验失败",
                operationResults = listOf(
                    SyncOperationResult(failed, SyncOperationStatus.FAILED, "上传校验失败"),
                    SyncOperationResult(operation("ok.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL), SyncOperationStatus.SUCCESS),
                    SyncOperationResult(skipped, SyncOperationStatus.SKIPPED, "前置操作未成功，已跳过"),
                    SyncOperationResult(pending, SyncOperationStatus.PENDING_AUTHORIZATION, "等待系统回收站确认")
                )
            )
        )
    }

    @Test
    fun detailedLogMessageKeepsMismatchedOperationsWithSameId() {
        val first = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val second = first.copy(ruleId = "rule-2", accountId = "account-2")

        assertEquals(
            "同步失败\n" +
                "结果：失败 2\n" +
                "明细：\n" +
                "失败 · Camera · account-1：a.jpg：上传：第一个账号上传失败\n" +
                "失败 · Camera · account-2：a.jpg：上传：第二个账号上传失败",
            SyncPlanSummary().toDetailedLogMessage(
                primaryMessage = "同步失败",
                operationResults = listOf(
                    SyncOperationResult(first, SyncOperationStatus.FAILED, "第一个账号上传失败"),
                    SyncOperationResult(second, SyncOperationStatus.FAILED, "第二个账号上传失败")
                )
            )
        )
    }

    @Test
    fun detailedLogMessageLimitsPersistedOperationDetails() {
        val results = (1..3).map { index ->
            SyncOperationResult(
                operation("file-$index.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE),
                SyncOperationStatus.FAILED,
                "上传失败"
            )
        }

        assertEquals(
            "同步失败\n" +
                "结果：失败 3\n" +
                "明细：\n" +
                "失败 · Camera · account-1：file-1.jpg：上传：上传失败\n" +
                "失败 · Camera · account-1：file-2.jpg：上传：上传失败\n" +
                "还有 1 项明细未显示",
            SyncPlanSummary().toDetailedLogMessage(
                primaryMessage = "同步失败",
                operationResults = results,
                detailLimit = 2
            )
        )
    }

    @Test
    fun detailedLogMessageKeepsSkippedDetailsWhenPlanErrorIsPrimary() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val localTrash = operation("a.jpg", SyncOperationType.TRASH_LOCAL)
        val summary = SyncPlanSummary(uploads = 1, localTrash = 1, skipped = 2)

        assertEquals(
            "Camera：/Camera/.slidebox_trash：远程路径不能位于 .slidebox_trash 回收目录 · 未完成：未执行 2\n" +
                "结果：未执行 2\n" +
                "明细：\n" +
                "未执行 · Camera · account-1：a.jpg：上传：同步计划存在错误，未执行\n" +
                "未执行 · Camera · account-1：a.jpg：本地回收：同步计划存在错误，未执行",
            summary.toDetailedLogMessage(
                primaryMessage = null,
                errors = listOf("Camera：/Camera/.slidebox_trash：远程路径不能位于 .slidebox_trash 回收目录"),
                operationResults = listOf(
                    SyncOperationResult(upload, SyncOperationStatus.SKIPPED, "同步计划存在错误，未执行"),
                    SyncOperationResult(localTrash, SyncOperationStatus.SKIPPED, "同步计划存在错误，未执行")
                )
            )
        )
    }

    @Test
    fun runDisplayTextDoesNotRepeatMessageWhenItIsFirstError() {
        val result = SyncRunResult(
            accountId = "a1",
            targetId = "album:camera",
            status = SyncRunStatus.FAILED,
            summary = SyncPlanSummary(uploads = 1),
            message = "Camera · Home NAS：a.jpg：上传：上传校验失败",
            errors = listOf(
                "Camera · Home NAS：a.jpg：上传：上传校验失败",
                "Camera · Home NAS：b.jpg：上传：无法读取"
            )
        )

        assertEquals(
            "Camera · Home NAS：a.jpg：上传：上传校验失败\n" +
                "上传 1，下载 0，本地进回收站 0，远程进回收站 0，冲突 0。\n" +
                "Camera · Home NAS：b.jpg：上传：无法读取",
            result.toDisplayText()
        )
    }

    @Test
    fun runDisplayTextShowsCompletionMessageAndSummary() {
        val result = SyncRunResult(
            accountId = "a1",
            targetId = "album:camera",
            status = SyncRunStatus.COMPLETED,
            summary = SyncPlanSummary(uploads = 1)
        )

        assertEquals(
            "同步完成\n上传 1，下载 0，本地进回收站 0，远程进回收站 0，冲突 0。",
            result.toDisplayText()
        )
    }

    @Test
    fun runDisplayTextShowsRetryCountWhenRetryPlanIsAvailable() {
        val result = SyncRunResult(
            accountId = "a1",
            targetId = "album:camera",
            status = SyncRunStatus.FAILED,
            summary = SyncPlanSummary(uploads = 1, skipped = 1),
            message = "上传校验失败",
            retryPlan = SyncRetryPlan(
                operations = listOf(
                    operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE),
                    operation("a.jpg", SyncOperationType.TRASH_LOCAL)
                )
            )
        )

        assertEquals(
            "上传校验失败\n" +
                "上传 1，下载 0，本地进回收站 0，远程进回收站 0，冲突 0，未执行 1。\n" +
                "可重试 2 项",
            result.toDisplayText()
        )
    }

    @Test
    fun runDisplayTextShowsRetryWarningsWhenAvailable() {
        val result = SyncRunResult(
            accountId = "a1",
            targetId = "album:camera",
            status = SyncRunStatus.FAILED,
            summary = SyncPlanSummary(uploads = 1),
            message = "重试预检未通过，没有可安全重试的项目",
            retryPlan = SyncRetryPlan(
                operations = emptyList(),
                warnings = listOf("远程目标文件不存在或大小不一致，已阻止源端回收重试")
            )
        )

        assertEquals(
            "重试预检未通过，没有可安全重试的项目\n" +
                "上传 1，下载 0，本地进回收站 0，远程进回收站 0，冲突 0。\n" +
                "远程目标文件不存在或大小不一致，已阻止源端回收重试",
            result.toDisplayText()
        )
    }

    @Test
    fun retryableOperationsAreAvailableOnlyWhenRetryPlanHasOperations() {
        val withRetry = SyncRunResult(
            accountId = "a1",
            targetId = "album:camera",
            status = SyncRunStatus.FAILED,
            retryPlan = SyncRetryPlan(operations = listOf(operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)))
        )
        val warningOnly = SyncRunResult(
            accountId = "a1",
            targetId = "album:camera",
            status = SyncRunStatus.FAILED,
            retryPlan = SyncRetryPlan(
                operations = emptyList(),
                warnings = listOf("远程目标文件不存在或大小不一致，已阻止源端回收重试")
            )
        )

        org.junit.Assert.assertTrue(withRetry.hasRetryableOperations())
        org.junit.Assert.assertFalse(warningOnly.hasRetryableOperations())
    }

    @Test
    fun previewHasBlockingErrorsOnlyWhenErrorsArePresent() {
        org.junit.Assert.assertFalse(SyncPreview(accountId = null, targetId = null).hasBlockingErrors())
        org.junit.Assert.assertFalse(
            SyncPreview(
                accountId = null,
                targetId = null,
                warnings = listOf("远程源文件只会在本地写入并校验成功后进入远程回收目录")
            ).hasBlockingErrors()
        )
        org.junit.Assert.assertTrue(
            SyncPreview(
                accountId = null,
                targetId = null,
                errors = listOf("远程回收目录不可写")
            ).hasBlockingErrors()
        )
    }

    @Test
    fun runDisplayTextShowsNonSuccessfulOperationDetails() {
        val failed = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val skipped = operation("b.jpg", SyncOperationType.TRASH_LOCAL)
        val pending = operation("c.jpg", SyncOperationType.TRASH_LOCAL)
        val result = SyncRunResult(
            accountId = "a1",
            targetId = "album:camera",
            status = SyncRunStatus.FAILED,
            summary = SyncPlanSummary(uploads = 1, skipped = 1, pendingAuthorization = 1),
            message = "上传校验失败",
            operationResults = listOf(
                SyncOperationResult(failed, SyncOperationStatus.FAILED, "上传校验失败"),
                SyncOperationResult(operation("ok.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL), SyncOperationStatus.SUCCESS),
                SyncOperationResult(skipped, SyncOperationStatus.SKIPPED, "前置操作未成功，已跳过"),
                SyncOperationResult(pending, SyncOperationStatus.PENDING_AUTHORIZATION, "等待系统回收站确认")
            )
        )

        assertEquals(
            "上传校验失败\n" +
                "上传 1，下载 0，本地进回收站 0，远程进回收站 0，冲突 0，未执行 1，待授权 1。\n" +
                "结果：失败 1，未执行 1，待授权 1\n" +
                "明细：\n" +
                "失败 · Camera · account-1：a.jpg：上传：上传校验失败\n" +
                "未执行 · Camera · account-1：b.jpg：本地回收：前置操作未成功，已跳过\n" +
                "待授权 · Camera · account-1：c.jpg：本地回收：等待系统回收站确认",
            result.toDisplayText()
        )
    }

    @Test
    fun runDisplayTextKeepsMismatchedOperationsWithSameId() {
        val first = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val second = first.copy(ruleId = "rule-2", accountId = "account-2")
        val result = SyncRunResult(
            accountId = null,
            targetId = "album:camera",
            status = SyncRunStatus.FAILED,
            message = "同步失败",
            operationResults = listOf(
                SyncOperationResult(first, SyncOperationStatus.FAILED, "第一个账号上传失败"),
                SyncOperationResult(second, SyncOperationStatus.FAILED, "第二个账号上传失败")
            )
        )

        assertEquals(
            "同步失败\n" +
                "上传 0，下载 0，本地进回收站 0，远程进回收站 0，冲突 0。\n" +
                "结果：失败 2\n" +
                "明细：\n" +
                "失败 · Camera · account-1：a.jpg：上传：第一个账号上传失败\n" +
                "失败 · Camera · account-2：a.jpg：上传：第二个账号上传失败",
            result.toDisplayText()
        )
    }

    @Test
    fun runDisplayTextDoesNotRepeatOperationErrorsWhenDetailsAreShown() {
        val failed = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
        val operationError = "Camera · account-1：a.jpg：上传：上传校验失败"
        val result = SyncRunResult(
            accountId = "a1",
            targetId = "album:camera",
            status = SyncRunStatus.FAILED,
            summary = SyncPlanSummary(uploads = 1),
            message = operationError,
            errors = listOf(operationError, "直接错误"),
            operationResults = listOf(
                SyncOperationResult(failed, SyncOperationStatus.FAILED, "上传校验失败")
            )
        )

        assertEquals(
            "Camera · account-1：a.jpg：上传：上传校验失败\n" +
                "上传 1，下载 0，本地进回收站 0，远程进回收站 0，冲突 0。\n" +
                "结果：失败 1\n" +
                "直接错误\n" +
                "明细：\n" +
                "失败 · Camera · account-1：a.jpg：上传：上传校验失败",
            result.toDisplayText()
        )
    }

    @Test
    fun runDisplayTextShowsCancelledOperationStatusCount() {
        val cancelled = operation("a.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)
        val result = SyncRunResult(
            accountId = "a1",
            targetId = "album:camera",
            status = SyncRunStatus.FAILED,
            message = "同步已取消",
            operationResults = listOf(
                SyncOperationResult(cancelled, SyncOperationStatus.CANCELLED, "同步已取消")
            )
        )

        assertEquals(
            "同步已取消\n" +
                "上传 0，下载 0，本地进回收站 0，远程进回收站 0，冲突 0。\n" +
                "结果：已取消 1\n" +
                "明细：\n" +
                "已取消 · Camera · account-1：a.jpg：下载：同步已取消",
            result.toDisplayText()
        )
    }

    @Test
    fun runDisplayTextLimitsOperationDetails() {
        val results = (1..10).map { index ->
            SyncOperationResult(
                operation("file-$index.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE),
                SyncOperationStatus.FAILED,
                "上传失败"
            )
        }
        val result = SyncRunResult(
            accountId = "a1",
            targetId = "album:camera",
            status = SyncRunStatus.FAILED,
            message = "同步失败",
            operationResults = results
        )

        val text = result.toDisplayText()

        org.junit.Assert.assertTrue(text.contains("失败 · Camera · account-1：file-8.jpg：上传：上传失败"))
        org.junit.Assert.assertFalse(text.contains("失败 · Camera · account-1：file-9.jpg：上传：上传失败"))
        org.junit.Assert.assertTrue(text.contains("还有 2 项明细未显示"))
    }

    private fun operation(path: String, type: SyncOperationType) = SyncOperation(
        type = type,
        riskType = when (type) {
            SyncOperationType.TRASH_LOCAL,
            SyncOperationType.TRASH_REMOTE -> SyncRiskType.SOURCE_TRASH
            SyncOperationType.WRITE_SNAPSHOT -> SyncRiskType.SNAPSHOT
            SyncOperationType.CONFLICT_COPY -> SyncRiskType.CONFLICT
            SyncOperationType.UPLOAD_LOCAL_TO_REMOTE,
            SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL -> SyncRiskType.COPY
        },
        ruleId = "rule-1",
        accountId = "account-1",
        targetId = "album:camera",
        targetName = "Camera",
        sourcePath = path,
        destinationPath = "/Camera/$path",
        displayName = path,
        size = 10L
    )
}
