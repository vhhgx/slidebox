package com.local.slidebox

import com.local.slidebox.data.sync.SyncRemotePathTemplate
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncRemotePathTemplateTest {
    @Test
    fun resolvesSupportedTokensAndNormalizesPath() {
        val resolved = SyncRemotePathTemplate.resolve(
            "/Backup/{account}/{album}/{date}",
            albumName = "Camera/Trips",
            accountName = "Home NAS",
            date = LocalDate.of(2026, 8, 22)
        ).getOrThrow()

        assertEquals("/Backup/Home NAS/Camera_Trips/2026-08-22", resolved)
    }

    @Test
    fun rejectsUnknownMalformedAndUnsafeTemplates() {
        assertEquals("不支持的远程路径占位符：{host}", SyncRemotePathTemplate.validate("/Backup/{host}"))
        assertEquals("远程路径占位符格式不正确", SyncRemotePathTemplate.validate("/Backup/{album"))
        assertEquals("远程路径不能包含 . 或 .. 相对路径段", SyncRemotePathTemplate.validate("/Backup/{album}/../outside"))
        assertEquals("远程路径不能位于 .slidebox_trash 回收目录", SyncRemotePathTemplate.validate("/.slidebox_trash/{album}"))
    }

    @Test
    fun emptyNamesAreMadeIntoSafeSingleSegments() {
        val resolved = SyncRemotePathTemplate.resolve(
            "/Backup/{album}/{account}",
            albumName = "///",
            accountName = "../",
            date = LocalDate.of(2026, 1, 1)
        ).getOrThrow()

        assertEquals("/Backup/_/_", resolved)
        assertTrue(SyncRemotePathTemplate.validate("/Backup/{album}") == null)
    }

    @Test
    fun infersHistoricalDateFromRetryDestination() {
        val inferred = SyncRemotePathTemplate.inferDate(
            template = "/Backup/{account}/{album}/{date}",
            albumName = "Camera",
            accountName = "Home NAS",
            resolvedPath = "/Backup/Home NAS/Camera/2025-12-31/IMG_001.jpg"
        )

        assertEquals(LocalDate.of(2025, 12, 31), inferred)
    }
}
