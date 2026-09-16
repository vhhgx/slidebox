package com.local.slidebox

import com.local.slidebox.data.sync.SyncProgress
import com.local.slidebox.data.sync.SyncProgressPhase
import com.local.slidebox.data.sync.formatBytes
import com.local.slidebox.data.sync.toDisplayText
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncProgressFormatterTest {
    @Test
    fun displayTextIncludesPhaseOperationBytesAndCurrentFile() {
        val progress = SyncProgress(
            phase = SyncProgressPhase.UPLOADING,
            completedOps = 2,
            totalOps = 5,
            completedBytes = 1536L,
            totalBytes = 4096L,
            currentFileName = "IMG_0001.jpg"
        )

        assertEquals("正在上传 2/5 · 1.5 KB/4.0 KB · IMG_0001.jpg", progress.toDisplayText())
    }

    @Test
    fun displayTextIncludesTargetAndAccountWhenPresent() {
        val progress = SyncProgress(
            currentTargetName = "Camera",
            currentAccountName = "Home NAS",
            phase = SyncProgressPhase.DOWNLOADING,
            completedOps = 1,
            totalOps = 3,
            currentFileName = "IMG_0002.jpg"
        )

        assertEquals("Camera · Home NAS · 正在下载 1/3 · IMG_0002.jpg", progress.toDisplayText())
    }

    @Test
    fun displayTextOmitsEmptyOptionalParts() {
        val progress = SyncProgress(
            phase = SyncProgressPhase.PLANNING,
            currentFileName = " "
        )

        assertEquals("正在生成同步计划", progress.toDisplayText())
    }

    @Test
    fun failedDisplayTextIncludesPlanError() {
        val progress = SyncProgress(
            phase = SyncProgressPhase.FAILED,
            totalOps = 3,
            currentFileName = "Camera：本地回收：源端回收缺少成功复制前置条件",
            canCancel = false
        )

        assertEquals(
            "同步失败 0/3 · Camera：本地回收：源端回收缺少成功复制前置条件",
            progress.toDisplayText()
        )
    }

    @Test
    fun byteFormatterUsesStableUnits() {
        assertEquals("0 B", formatBytes(-10L))
        assertEquals("512 B", formatBytes(512L))
        assertEquals("1.0 MB", formatBytes(1024L * 1024L))
        assertEquals("1.5 GB", formatBytes(1536L * 1024L * 1024L))
    }
}
