package com.local.slidebox

import com.local.slidebox.data.sync.SyncPathRules
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncPathRulesTest {
    @Test
    fun conflictPathPreservesDirectoryAndExtension() {
        assertEquals(
            "Trips/IMG_001_remote_conflict_123.jpg",
            SyncPathRules.conflictPath("Trips/IMG_001.jpg", "remote", 123L)
        )
    }

    @Test
    fun conflictPathHandlesFilesWithoutExtension() {
        assertEquals(
            "IMG_001_remote_conflict_123",
            SyncPathRules.conflictPath("IMG_001", "remote", 123L)
        )
    }

    @Test
    fun relativeRemotePathStripsConfiguredRoot() {
        assertEquals(
            "Camera/IMG_001.jpg",
            SyncPathRules.relativeRemotePath("/photos", "/photos/Camera/IMG_001.jpg")
        )
    }

    @Test
    fun relativeRemotePathFallsBackToFileNameWhenRootEqualsPath() {
        assertEquals(
            "IMG_001.jpg",
            SyncPathRules.relativeRemotePath("/photos/IMG_001.jpg", "/photos/IMG_001.jpg")
        )
    }
    @Test
    fun uniquePathAppendsIndexBeforeExtension() {
        val existing = setOf(".slidebox_trash/a.jpg", ".slidebox_trash/a_1.jpg")
        assertEquals(
            ".slidebox_trash/a_2.jpg",
            SyncPathRules.uniquePath(".slidebox_trash/a.jpg") { it in existing }
        )
    }

    @Test
    fun uniquePathHandlesFilesWithoutExtension() {
        val existing = setOf(".slidebox_trash/a", ".slidebox_trash/a_1")
        assertEquals(
            ".slidebox_trash/a_2",
            SyncPathRules.uniquePath(".slidebox_trash/a") { it in existing }
        )
    }
}
