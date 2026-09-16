package com.local.slidebox

import com.local.slidebox.data.sync.SyncNotificationContent
import com.local.slidebox.data.sync.SyncPlanSummary
import com.local.slidebox.data.sync.SyncRunResult
import com.local.slidebox.data.sync.SyncRunStatus
import com.local.slidebox.data.sync.SyncTrashCleanupResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncNotificationContentTest {
    @Test
    fun completedResultProducesSummaryNotification() {
        val content = SyncNotificationContent.from(
            SyncRunResult(
                accountId = null,
                targetId = null,
                status = SyncRunStatus.COMPLETED,
                summary = SyncPlanSummary(uploads = 2, downloads = 1),
                message = "同步完成"
            )
        )

        requireNotNull(content)
        assertEquals(SyncNotificationContent.Kind.COMPLETED, content.kind)
        assertEquals("同步完成", content.title)
        assertTrue(content.body.contains("上传 2 / 下载 1"))
    }

    @Test
    fun pendingAuthorizationTakesPrecedenceOverFailedStatus() {
        val content = SyncNotificationContent.from(
            SyncRunResult(
                accountId = null,
                targetId = null,
                status = SyncRunStatus.FAILED,
                summary = SyncPlanSummary(pendingAuthorization = 3),
                message = "等待系统回收站确认"
            )
        )

        requireNotNull(content)
        assertEquals(SyncNotificationContent.Kind.PENDING_AUTHORIZATION, content.kind)
        assertEquals("需要确认同步删除", content.title)
        assertTrue(content.body.contains("有 3 个文件等待系统回收站确认"))
    }

    @Test
    fun failedResultUsesFirstUsefulErrorWhenMessageMissing() {
        val content = SyncNotificationContent.from(
            SyncRunResult(
                accountId = null,
                targetId = null,
                status = SyncRunStatus.FAILED,
                errors = listOf("NAS 不可用")
            )
        )

        requireNotNull(content)
        assertEquals(SyncNotificationContent.Kind.FAILED, content.kind)
        assertEquals("同步失败", content.title)
        assertTrue(content.body.startsWith("NAS 不可用"))
    }

    @Test
    fun inProgressResultDoesNotPostOutcomeNotification() {
        assertNull(
            SyncNotificationContent.from(
                SyncRunResult(
                    accountId = null,
                    targetId = null,
                    status = SyncRunStatus.RUNNING
                )
            )
        )
    }

    @Test
    fun completedNoOpDoesNotCreateRepeatedBackgroundNoise() {
        assertNull(
            SyncNotificationContent.from(
                SyncRunResult(
                    accountId = null,
                    targetId = null,
                    status = SyncRunStatus.COMPLETED,
                    message = "没有启用的双向同步规则"
                )
            )
        )
    }

    @Test
    fun deletionGuardProducesDedicatedSafetyNotification() {
        val guard = com.local.slidebox.data.sync.SyncDeletionGuard.evaluate(
            summary = SyncPlanSummary(remoteTrash = 20),
            protectedItemCount = 20,
            settings = com.local.slidebox.data.sync.SyncSafetySettings.DEFAULT
        )

        val content = SyncNotificationContent.from(
            SyncRunResult(null, null, SyncRunStatus.AWAITING_DELETION_APPROVAL, deletionGuard = guard)
        )

        requireNotNull(content)
        assertEquals(SyncNotificationContent.Kind.DELETION_REVIEW, content.kind)
        assertEquals("同步已暂停，请检查删除", content.title)
    }

    @Test
    fun cleanupOnlyNotifiesWhenItChangedSomethingOrFailed() {
        assertNull(SyncNotificationContent.fromCleanup(SyncTrashCleanupResult()))
        assertNull(
            SyncNotificationContent.fromCleanup(
                SyncTrashCleanupResult(failed = 1, deferred = true, errors = listOf("任务占用"))
            )
        )
        assertEquals(
            SyncNotificationContent.Kind.CLEANUP_COMPLETED,
            SyncNotificationContent.fromCleanup(SyncTrashCleanupResult(purged = 2))?.kind
        )
        assertEquals(
            SyncNotificationContent.Kind.CLEANUP_FAILED,
            SyncNotificationContent.fromCleanup(
                SyncTrashCleanupResult(failed = 1, errors = listOf("NAS 不可用"))
            )?.kind
        )
    }
}
