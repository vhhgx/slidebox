package com.local.slidebox

import com.local.slidebox.data.sync.*
import org.junit.Assert.*
import org.junit.Test
import java.io.InterruptedIOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class TransferMonitorTest {
    private val file = SyncOperation(
        type = SyncOperationType.UPLOAD_LOCAL_TO_REMOTE, riskType = SyncRiskType.COPY, ruleId = "r",
        accountId = "a", targetId = "pics", targetName = "pics", sourcePath = "x", destinationPath = "/x",
        displayName = "x", size = 200
    )

    @Test fun bytesMoveOnlyWhenReadAndSnapshotIsNotAFile() {
        val monitor = TransferMonitor()
        monitor.start(SyncExecutionPlan(operations = listOf(file, file.copy(type = SyncOperationType.WRITE_SNAPSHOT))))
        assertEquals(1, monitor.state.value?.items?.size)
        val input = monitor.track(ByteArray(200).inputStream(), file)
        assertEquals(0, monitor.state.value?.percent)
        input.read(ByteArray(100))
        assertEquals(50, monitor.state.value?.percent)
        input.readBytes()
        monitor.complete(SyncOperationResult(file, SyncOperationStatus.SUCCESS))
        assertEquals(100, monitor.state.value?.percent)
        assertEquals(200L, monitor.state.value?.finishedBytes)
        monitor.close()
        assertNull(monitor.state.value)
    }

    @Test fun outOfOrderCompletionsKeepShowingAnActiveTransferAndThenTheNextQueuedFile() {
        val monitor = TransferMonitor()
        val second = file.copy(id = "second")
        val third = file.copy(id = "third")
        monitor.start(SyncExecutionPlan(operations = listOf(file, second, third)))
        monitor.track(ByteArray(200).inputStream(), second)
        monitor.track(ByteArray(200).inputStream(), file)
        assertEquals(second, monitor.state.value?.current)
        monitor.complete(SyncOperationResult(second, SyncOperationStatus.SUCCESS))
        assertEquals(file, monitor.state.value?.current)
        monitor.complete(SyncOperationResult(file, SyncOperationStatus.FAILED))
        assertEquals(third, monitor.state.value?.current)
        monitor.complete(SyncOperationResult(third, SyncOperationStatus.SUCCESS))
        assertNull(monitor.state.value?.current)
        monitor.start(SyncExecutionPlan(operations = listOf(file)))
        assertEquals(file, monitor.state.value?.current)
    }

    @Test fun pausedInputUnblocksOnCancelAndNeverReadsMoreBytes() {
        val monitor = TransferMonitor()
        monitor.start(SyncExecutionPlan(operations = listOf(file)))
        val bytes = ByteArray(200).inputStream()
        val input = monitor.track(bytes, file)
        val executor = Executors.newSingleThreadExecutor()
        try {
            monitor.pause(true)
            val future = executor.submit<Boolean> { runCatching { input.read() }.exceptionOrNull() is InterruptedIOException }
            monitor.cancel()
            assertTrue(future.get(2, TimeUnit.SECONDS))
            assertEquals(200, bytes.available())
        } finally { executor.shutdownNow() }
    }

    @Test fun overwritesAndMovesRequirePreview() {
        assertFalse(SyncPreview("a", "pics", operations = listOf(file)).requiresReview)
        assertTrue(SyncPreview("a", "pics", operations = listOf(file.copy(destinationSize = 42))).requiresReview)
        assertTrue(SyncPreview("a", "pics", operations = listOf(file.copy(riskType = SyncRiskType.SOURCE_TRASH))).requiresReview)
    }

    @Test fun cancelledFileCountsExcludeBookkeepingButIncludeFilteredItems() {
        val snapshot = file.copy(id = "snapshot", type = SyncOperationType.WRITE_SNAPSHOT)
        val plan = SyncExecutionPlan(listOf(file, snapshot), skippedFiles = listOf(SyncSkipItem("r", "small", 1, "过滤")))
        val results = plan.operations.map { SyncOperationResult(it, SyncOperationStatus.SKIPPED) }
        val audit = SyncRunAuditor.audit(results, emptyList(), SyncPlanSummary(), true)
        assertEquals(2, audit.withFileCounts(plan, results).summary.skipped)
        assertEquals(1, audit.withFileCounts(plan.copy(skippedFiles = emptyList()), results).summary.skipped)
        assertFalse(SyncRunResult(null, null, SyncRunStatus.FAILED, message = audit.message).shouldRetryBackgroundWork())
    }

    @Test fun changedSourcesOrOccupiedNamesCannotReuseAHistoryRetry() {
        val op = file.copy(sourceModifiedAt = 4L)
        val retry = SyncRetryPlan(listOf(op))
        val current = op.copy(id = "fresh", accountName = "updated")
        assertTrue(retry.matchesCopies(SyncExecutionPlan(listOf(current))))
        assertFalse(retry.matchesCopies(SyncExecutionPlan(listOf(current.copy(sourceModifiedAt = 5L)))))
        assertFalse(retry.matchesCopies(SyncExecutionPlan(listOf(current.copy(destinationSize = 55)))))
        assertFalse(retry.matchesCopies(SyncExecutionPlan(listOf(current.copy(destinationPath = "/moved")))))
    }
}
