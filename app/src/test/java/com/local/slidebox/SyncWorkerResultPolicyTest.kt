package com.local.slidebox

import com.local.slidebox.data.sync.SyncPlanSummary
import com.local.slidebox.data.sync.SyncRunResult
import com.local.slidebox.data.sync.SyncRunStatus
import com.local.slidebox.data.sync.shouldRetryBackgroundWork
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncWorkerResultPolicyTest {
    @Test
    fun `background work does not retry a deletion guard pause`() {
        val guard = com.local.slidebox.data.sync.SyncDeletionGuard.evaluate(
            summary = SyncPlanSummary(remoteTrash = 20),
            protectedItemCount = 20,
            settings = com.local.slidebox.data.sync.SyncSafetySettings.DEFAULT
        )
        val result = SyncRunResult(
            accountId = null,
            targetId = null,
            status = SyncRunStatus.AWAITING_DELETION_APPROVAL,
            deletionGuard = guard
        )

        assertFalse(result.shouldRetryBackgroundWork())
    }

    @Test
    fun transientFailureRequestsWorkManagerRetry() {
        assertTrue(
            SyncRunResult(null, null, SyncRunStatus.FAILED, errors = listOf("NAS 不可用"))
                .shouldRetryBackgroundWork()
        )
    }

    @Test
    fun pendingAuthorizationWaitsForUserInsteadOfRetrying() {
        assertFalse(
            SyncRunResult(
                null,
                null,
                SyncRunStatus.FAILED,
                summary = SyncPlanSummary(pendingAuthorization = 2)
            ).shouldRetryBackgroundWork()
        )
    }

    @Test
    fun completedWorkDoesNotRetry() {
        assertFalse(SyncRunResult(null, null, SyncRunStatus.COMPLETED).shouldRetryBackgroundWork())
    }
}
