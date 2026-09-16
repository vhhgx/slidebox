package com.local.slidebox

import com.local.slidebox.data.sync.SyncScanSafety
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncScanSafetyTest {
    @Test
    fun uniqueKeysProduceStableIndex() {
        val result = SyncScanSafety.uniqueIndex(
            items = listOf("a.jpg", "folder/b.jpg"),
            keyOf = { it },
            sourceLabel = "测试目录"
        )

        assertTrue(result.isSuccess)
        assertEquals(listOf("a.jpg", "folder/b.jpg"), result.getOrThrow().keys.toList())
    }

    @Test
    fun duplicateSyncKeyFailsClosed() {
        val result = SyncScanSafety.uniqueIndex(
            items = listOf("a.jpg", "a.jpg"),
            keyOf = { it },
            sourceLabel = "测试相册"
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("重复同步路径"))
    }

    @Test
    fun blankSyncKeyFailsClosed() {
        val result = SyncScanSafety.uniqueIndex(
            items = listOf(" "),
            keyOf = { it },
            sourceLabel = "测试相册"
        )

        assertTrue(result.isFailure)
    }
}
