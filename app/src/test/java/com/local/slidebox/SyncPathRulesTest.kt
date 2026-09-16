package com.local.slidebox

import com.local.slidebox.data.sync.SyncPathRules
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncPathRulesTest {
    @Test
    fun normalizeRelativePathCollapsesSeparatorsAndBackslashes() {
        assertEquals("Trips/IMG_001.jpg", SyncPathRules.normalizeRelativePath("\\Trips//IMG_001.jpg/"))
    }

    @Test
    fun unsafeRelativePathSegmentsDetectDotAndDotDot() {
        org.junit.Assert.assertTrue(SyncPathRules.hasUnsafeRelativePathSegments("Trips/../IMG_001.jpg"))
        org.junit.Assert.assertTrue(SyncPathRules.hasUnsafeRelativePathSegments("Trips/./IMG_001.jpg"))
        org.junit.Assert.assertFalse(SyncPathRules.hasUnsafeRelativePathSegments("Trips/IMG_001.jpg"))
    }

    @Test
    fun localTrashPathMatchesOnlyTrashRootSegment() {
        org.junit.Assert.assertTrue(SyncPathRules.isLocalTrashPath(".slidebox_trash/a.jpg"))
        org.junit.Assert.assertTrue(SyncPathRules.isLocalTrashPath("\\.slidebox_trash\\nested\\a.jpg"))
        org.junit.Assert.assertFalse(SyncPathRules.isLocalTrashPath(".slidebox_trash_backup/a.jpg"))
        org.junit.Assert.assertFalse(SyncPathRules.isLocalTrashPath("Trips/.slidebox_trash/a.jpg"))
    }

    @Test
    fun localInternalPathMatchesOnlySyncTempAndBackupFiles() {
        org.junit.Assert.assertTrue(SyncPathRules.isLocalInternalPath("IMG_001.jpg.slidebox_tmp"))
        org.junit.Assert.assertTrue(SyncPathRules.isLocalInternalPath("Trips/IMG_001.jpg.slidebox_tmp_2"))
        org.junit.Assert.assertTrue(SyncPathRules.isLocalInternalPath("IMG_001.jpg.slidebox_backup"))
        org.junit.Assert.assertTrue(SyncPathRules.isLocalInternalPath("\\Trips\\IMG_001.jpg.slidebox_backup_3"))
        org.junit.Assert.assertFalse(SyncPathRules.isLocalInternalPath("IMG_001.jpg.slidebox_tmp_notes"))
        org.junit.Assert.assertFalse(SyncPathRules.isLocalInternalPath("Trips/slidebox_tmp/IMG_001.jpg"))
    }

    @Test
    fun localSyncVisiblePathRejectsTrashInternalUnsafeAndBlankPaths() {
        org.junit.Assert.assertTrue(SyncPathRules.isLocalSyncVisiblePath("Trips/a.jpg"))
        org.junit.Assert.assertFalse(SyncPathRules.isLocalSyncVisiblePath(".slidebox_trash"))
        org.junit.Assert.assertFalse(SyncPathRules.isLocalSyncVisiblePath(".slidebox_trash/a.jpg"))
        org.junit.Assert.assertFalse(SyncPathRules.isLocalSyncVisiblePath("a.jpg.slidebox_tmp"))
        org.junit.Assert.assertFalse(SyncPathRules.isLocalSyncVisiblePath("../a.jpg"))
        org.junit.Assert.assertFalse(SyncPathRules.isLocalSyncVisiblePath(""))
    }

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
    fun relativeRemotePathDoesNotStripPartialRootPrefix() {
        assertEquals(
            "photos_backup/IMG_001.jpg",
            SyncPathRules.relativeRemotePath("/photos", "/photos_backup/IMG_001.jpg")
        )
    }

    @Test
    fun remotePathUnderRootRequiresExactSegmentBoundary() {
        org.junit.Assert.assertTrue(SyncPathRules.isRemotePathUnderRoot("/photos", "/photos/Camera/IMG_001.jpg"))
        org.junit.Assert.assertTrue(SyncPathRules.isRemotePathUnderRoot("\\photos", "\\photos\\Camera\\IMG_001.jpg"))
        org.junit.Assert.assertFalse(SyncPathRules.isRemotePathUnderRoot("/photos", "/photos_backup/IMG_001.jpg"))
        org.junit.Assert.assertFalse(SyncPathRules.isRemotePathUnderRoot("/photos", ""))
    }

    @Test
    fun remotePathUnderRootRejectsUnsafeRelativeSegments() {
        org.junit.Assert.assertFalse(SyncPathRules.isRemotePathUnderRoot("/photos", "/photos/../outside.jpg"))
        org.junit.Assert.assertFalse(SyncPathRules.isRemotePathUnderRoot("/photos/..", "/photos/Camera/IMG_001.jpg"))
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

    @Test
    fun uniquePathVariantMatchesOnlySameDirectoryGeneratedNames() {
        org.junit.Assert.assertTrue(SyncPathRules.isUniquePathVariant("Album/a.jpg", "Album/a_1.jpg"))
        org.junit.Assert.assertTrue(SyncPathRules.isUniquePathVariant("Album/a", "Album/a_12"))
        org.junit.Assert.assertFalse(SyncPathRules.isUniquePathVariant("Album/a.jpg", "Other/a_1.jpg"))
        org.junit.Assert.assertFalse(SyncPathRules.isUniquePathVariant("Album/a.jpg", "Album/b_1.jpg"))
        org.junit.Assert.assertFalse(SyncPathRules.isUniquePathVariant("Album/a.jpg", "Album/a_copy.jpg"))
    }
}
