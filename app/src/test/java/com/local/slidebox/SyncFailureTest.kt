package com.local.slidebox

import com.local.slidebox.data.sync.*
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class SyncFailureTest {
    private val name = "Screenshot_2026-11-23-23-19-11-29_0123456789abcdef.jpg"
    private val upload = SyncOperation(id = "upload", type = SyncOperationType.UPLOAD_LOCAL_TO_REMOTE,
        riskType = SyncRiskType.COPY, ruleId = "r", accountId = "a", targetId = "t", targetName = "截图",
        sourcePath = name, destinationPath = "/Pictures/$name", displayName = name, size = 980623L)
    private val broken = SyncOperationResult(upload, SyncOperationStatus.FAILED,
        "com.hierynomus.protocol.transport.TransportException: java.net.SocketException: Broken pipe")
    private val trash = upload.copy(id = "trash", type = SyncOperationType.TRASH_LOCAL, riskType = SyncRiskType.SOURCE_TRASH,
        destinationPath = null, prerequisiteOperationIds = setOf(upload.id))

    @Test fun resolutionKeepsOneUploadErrorSeparateFromSkippedCleanupAndSnapshot() {
        val done = trash.copy(id = "another", displayName = "successful.jpg")
        val result = SyncRunResult("a", "t", SyncRunStatus.FAILED, summary = SyncPlanSummary(
            uploads = 707, localTrash = 706, pendingAuthorization = 1, skipped = 1),
            pendingTrashCount = 1, errors = listOf("待授权", broken.message!!), operationResults = listOf(
                broken, SyncOperationResult(trash, SyncOperationStatus.SKIPPED, "同步失败，未执行"),
                SyncOperationResult(trash.copy(id = "snapshot", type = SyncOperationType.WRITE_SNAPSHOT),
                    SyncOperationStatus.SKIPPED, "同步失败，未执行"),
                SyncOperationResult(done, SyncOperationStatus.PENDING_AUTHORIZATION, "待授权")
            ))
        val pending = requireNotNull(SyncNotificationContent.from(result))
        assertEquals(SyncNotificationContent.Kind.PENDING_AUTHORIZATION, pending.kind)
        assertTrue(pending.title.contains("上传失败 1 项"))
        assertTrue(pending.body.contains("待确认回收"))
        assertFalse(pending.body.contains(name))
        val final = SyncTrashPermissionResultHandler.applyResolution(result,
            SyncMediaTrashResolution(confirmedOperationIds = setOf(done.id))).result
        assertEquals(SyncRunStatus.FAILED, final.status)
        assertEquals(707, final.summary.localTrash)
        assertTrue(final.hasCompletedWork)
        assertEquals(1, final.operationResults.failureCount()?.failed)
        assertEquals(listOf(broken.message), final.errors)
        assertTrue(final.message.orEmpty().contains("上传失败 1 项"))
        assertTrue(final.message.orEmpty().contains("Broken pipe"))
        val notification = requireNotNull(SyncNotificationContent.from(final))
        assertTrue(notification.title.contains("部分完成"))
        assertTrue(notification.body.contains("已上传 707"))
        assertTrue(notification.body.contains("已回收 707"))
        assertTrue(notification.body.contains("连接中断"))
        assertFalse(notification.body.contains(name))
    }

    @Test fun singleFailureIsNotPartialAndNotificationDoesNotDisclosePrivateServerDetails() {
        val error = "smb://private:secret@host/share/camera.jpg password=hunter2 token=abc"
        val result = SyncRunResult("a", "t", SyncRunStatus.FAILED, message = error,
            operationResults = listOf(broken.copy(message = error)))
        assertFalse(result.hasCompletedWork)
        val notification = requireNotNull(SyncNotificationContent.from(result))
        assertTrue(notification.title.startsWith("同步失败"))
        for (secret in listOf("secret", "hunter2", "abc", "host", "camera.jpg")) {
            assertFalse(notification.body.contains(secret))
            assertFalse(syncErrorDetail(error).orEmpty().contains(secret))
        }
        assertEquals("上传失败 1 项", listOf(broken, broken).failureCount()?.label)
        assertNull(listOf(broken.copy(status = SyncOperationStatus.SKIPPED)).failureCount())
    }

    @Test fun screenshotNameIsReadableAndInvalidNamesArePreserved() {
        assertEquals("截图 · 2026-11-23 23:19:11", readableSyncName(name))
        assertEquals("截图 · 2026-01-02 03:04:05", readableSyncName("Screenshot_20260102_030405.png"))
        assertEquals("normal.jpg", readableSyncName("normal.jpg"))
        val invalid = "Screenshot_20260230-111111.png"
        assertEquals(invalid, readableSyncName(invalid))
    }

    @Test fun defaultUsesThreeIndependentFilesAndNeverGroupsOverwritesOrDependencies() {
        val transfers = (1..8).map { upload.copy(id = "$it", sourcePath = "$it", destinationPath = "/$it") }
        val input = transfers + upload.copy(destinationSize = 1) + trash
        assertEquals(3, SyncAdvanced().workers)
        val groups = independentTransfers(input, false).toList()
        assertEquals(listOf(8, 1, 1), groups.map { it.size })
        assertEquals(input, groups.flatten())
    }

    @Test fun workerLimitIsExactAndFastFilesAdvanceWithoutWaitingForTheFirst() = runBlocking {
        val files = (0..8).map { upload.copy(id = it.toString()) }
        for (limit in 1..4) {
            val active = AtomicInteger()
            val peak = AtomicInteger()
            val full = CompletableDeferred<Unit>()
            val nextStarted = CompletableDeferred<Unit>()
            val result = withTimeout(5_000) {
                copyIndependentFiles(files, limit, { false }) { op ->
                    val count = active.incrementAndGet()
                    peak.updateAndGet { maxOf(count, it) }
                    if (count == limit) full.complete(Unit)
                    full.await()
                    if (op.id == limit.toString()) nextStarted.complete(Unit)
                    if (limit > 1 && op.id == "0") nextStarted.await()
                    active.decrementAndGet()
                    SyncOperationResult(op, SyncOperationStatus.SUCCESS)
                }
            }
            assertEquals(limit, peak.get())
            assertEquals(files, result.map { it.operation })
        }
    }

    @Test fun aCancelledQueueDoesNotPullAnotherFile() = runBlocking {
        val cancelled = AtomicBoolean(false)
        val files = (0..4).map { upload.copy(id = it.toString()) }
        val result = copyIndependentFiles(files, 1, cancelled::get) { op ->
            cancelled.set(true)
            SyncOperationResult(op, SyncOperationStatus.CANCELLED)
        }
        assertEquals(listOf("0"), result.map { it.operation.id })
    }
}
