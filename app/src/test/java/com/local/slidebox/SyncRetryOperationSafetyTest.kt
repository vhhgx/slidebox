package com.local.slidebox

import com.local.slidebox.data.sync.SyncOperation
import com.local.slidebox.data.sync.SyncOperationType
import com.local.slidebox.data.sync.SyncRetryOperationSafety
import com.local.slidebox.data.sync.SyncRiskType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SyncRetryOperationSafetyTest {
    @Test
    fun rejectsRemoteRetryPathInsideTrashDirectory() {
        val upload = operation("a.jpg", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE)
            .copy(destinationPath = "/Camera/.slidebox_trash/a.jpg")

        assertEquals(
            "a.jpg 的重试路径位于 .slidebox_trash 回收目录，已阻止",
            SyncRetryOperationSafety.pathSafetyError(upload, remoteRoot = "/Camera")
        )
    }

    @Test
    fun rejectsRemoteRetryPathOutsideRuleRoot() {
        val remoteTrash = operation("a.jpg", SyncOperationType.TRASH_REMOTE)
            .copy(sourcePath = "/Other/a.jpg")

        assertEquals(
            "a.jpg 的重试远程路径不在规则远程目录内，已阻止",
            SyncRetryOperationSafety.pathSafetyError(remoteTrash, remoteRoot = "/Camera")
        )
    }

    @Test
    fun rejectsUnsafeLocalRetryPath() {
        val download = operation("a.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)
            .copy(sourcePath = "/Camera/a.jpg", destinationPath = "../a.jpg")

        assertEquals(
            "a.jpg 的重试本地路径包含 . 或 .. 相对路径段，已阻止",
            SyncRetryOperationSafety.pathSafetyError(download, remoteRoot = "/Camera")
        )
    }

    @Test
    fun allowsSafeRetryOperationInsideRuleRoot() {
        val download = operation("a.jpg", SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL)
            .copy(sourcePath = "/Camera/a.jpg", destinationPath = "a.jpg")

        assertNull(SyncRetryOperationSafety.pathSafetyError(download, remoteRoot = "/Camera"))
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

    private fun riskType(type: SyncOperationType): SyncRiskType = when (type) {
        SyncOperationType.TRASH_LOCAL,
        SyncOperationType.TRASH_REMOTE -> SyncRiskType.SOURCE_TRASH
        SyncOperationType.WRITE_SNAPSHOT -> SyncRiskType.SNAPSHOT
        SyncOperationType.CONFLICT_COPY -> SyncRiskType.CONFLICT
        SyncOperationType.UPLOAD_LOCAL_TO_REMOTE,
        SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL -> SyncRiskType.COPY
    }
}
