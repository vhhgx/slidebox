package com.local.slidebox

import com.local.slidebox.data.sync.TrashRestoreConflictPolicy
import com.local.slidebox.data.sync.TrashRestoreStatus
import com.local.slidebox.data.sync.remote.childRemotePath
import com.local.slidebox.data.sync.remote.hasUnsafeRemotePathSegments
import com.local.slidebox.data.sync.remote.normalizeRemotePath
import com.local.slidebox.data.sync.remote.planRemoteTrashRestoreTarget
import com.local.slidebox.data.sync.remote.remoteFilePathSafetyFailure
import com.local.slidebox.data.sync.remote.remotePathSafetyFailure
import com.local.slidebox.data.sync.remote.remoteSyncFilePathSafetyFailure
import com.local.slidebox.data.sync.remote.remoteTrashFilePathSafetyFailure
import com.local.slidebox.data.sync.remote.uniqueRemotePath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RemotePathRulesTest {
    @Test
    fun normalizeRemotePathCollapsesSeparatorsAndBackslashes() {
        assertEquals("/Album/Nested/a.jpg", normalizeRemotePath("\\Album//Nested\\a.jpg"))
    }

    @Test
    fun normalizeRemotePathMakesRelativeInputAbsolute() {
        assertEquals("/Album/Nested/a.jpg", normalizeRemotePath("Album/Nested/a.jpg"))
    }

    @Test
    fun unsafeRemotePathSegmentsDetectDotAndDotDot() {
        org.junit.Assert.assertTrue(hasUnsafeRemotePathSegments("/Album/../a.jpg"))
        org.junit.Assert.assertTrue(hasUnsafeRemotePathSegments("\\Album\\.\\a.jpg"))
        org.junit.Assert.assertFalse(hasUnsafeRemotePathSegments("/Album/Nested/a.jpg"))
    }

    @Test
    fun remotePathSafetyFailureRejectsDotSegmentsBeforeIo() {
        val failure = remotePathSafetyFailure<Unit>("/Album/../a.jpg")

        assertNotNull(failure)
        org.junit.Assert.assertTrue(failure!!.isFailure)
        org.junit.Assert.assertTrue(failure.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun remotePathSafetyFailureAllowsNormalPathsAndTrashDirectoryNames() {
        assertNull(remotePathSafetyFailure<Unit>("/Album/Nested/a.jpg"))
        assertNull(remotePathSafetyFailure<Unit>("/Album/.slidebox_trash/a.jpg"))
    }

    @Test
    fun remoteFilePathSafetyFailureRejectsRootAndBlankFileNames() {
        val rootFailure = remoteFilePathSafetyFailure<Unit>("/")
        val blankFileFailure = remoteFilePathSafetyFailure<Unit>("/Album/")

        assertNotNull(rootFailure)
        assertNotNull(blankFileFailure)
        org.junit.Assert.assertTrue(rootFailure!!.isFailure)
        org.junit.Assert.assertTrue(blankFileFailure!!.isFailure)
    }

    @Test
    fun remoteFilePathSafetyFailureAllowsNormalFilesButKeepsUnsafeSegmentCheck() {
        assertNull(remoteFilePathSafetyFailure<Unit>("/Album/a.jpg"))
        assertNotNull(remoteFilePathSafetyFailure<Unit>("/Album/../a.jpg"))
    }

    @Test
    fun remoteSyncFilePathSafetyFailureRejectsTrashFiles() {
        assertNull(remoteSyncFilePathSafetyFailure<Unit>("/Album/a.jpg"))
        assertNotNull(remoteSyncFilePathSafetyFailure<Unit>("/Album/.slidebox_trash/a.jpg"))
    }

    @Test
    fun remoteTrashFilePathSafetyFailureAcceptsOnlyTrashChildren() {
        assertNull(remoteTrashFilePathSafetyFailure<Unit>("/Album/.slidebox_trash/a.jpg"))
        assertNotNull(remoteTrashFilePathSafetyFailure<Unit>("/Album/.slidebox_trash"))
        assertNotNull(remoteTrashFilePathSafetyFailure<Unit>("/Album/a.jpg"))
    }

    @Test
    fun childRemotePathKeepsRootAbsolute() {
        assertEquals("/a.jpg", childRemotePath("/", "a.jpg"))
        assertEquals("/Album/a.jpg", childRemotePath("/Album/", "/a.jpg"))
        assertEquals("/Album/a.jpg", childRemotePath("Album", "a.jpg"))
    }

    @Test
    fun childRemotePathNormalizesBackslashChildrenBeforeTrimming() {
        assertEquals("/Album/a.jpg", childRemotePath("/Album", "\\a.jpg"))
        assertEquals("/Album/Nested/a.jpg", childRemotePath("/Album", "\\Nested\\a.jpg"))
    }

    @Test
    fun childRemotePathWithBlankChildIsRejectedByFilePathSafety() {
        val path = childRemotePath("/Album", "")

        assertEquals("/Album/", path)
        assertNotNull(remoteFilePathSafetyFailure<Unit>(path))
    }

    @Test
    fun uniqueRemotePathAppendsIndexBeforeExtension() {
        val existing = setOf("/Album/.slidebox_trash/a.jpg", "/Album/.slidebox_trash/a_1.jpg")

        val unique = uniqueRemotePath("/Album/.slidebox_trash/a.jpg") { it in existing }

        assertEquals("/Album/.slidebox_trash/a_2.jpg", unique)
    }

    @Test
    fun uniqueRemotePathHandlesFilesWithoutExtension() {
        val existing = setOf("/Album/.slidebox_trash/a", "/Album/.slidebox_trash/a_1")

        val unique = uniqueRemotePath("/Album/.slidebox_trash/a") { it in existing }

        assertEquals("/Album/.slidebox_trash/a_2", unique)
    }

    @Test
    fun uniqueRemotePathKeepsRootPathAbsolute() {
        val existing = setOf("/a.jpg")

        val unique = uniqueRemotePath("/a.jpg") { it in existing }

        assertEquals("/a_1.jpg", unique)
    }

    @Test
    fun keepBothRestoreChoosesActualUniqueDestination() {
        val existing = setOf("/Album/a.jpg", "/Album/a_1.jpg")

        val target = planRemoteTrashRestoreTarget(
            destinationPath = "/Album/a.jpg",
            conflictPolicy = TrashRestoreConflictPolicy.KEEP_BOTH,
            exists = { it in existing }
        )

        assertEquals(TrashRestoreStatus.RESTORED, target.status)
        assertEquals("/Album/a_2.jpg", target.path)
        org.junit.Assert.assertFalse(target.replaceExisting)
    }

    @Test
    fun replaceRestoreKeepsRequestedDestinationAndMarksReplacement() {
        val target = planRemoteTrashRestoreTarget(
            destinationPath = "/Album/a.jpg",
            conflictPolicy = TrashRestoreConflictPolicy.REPLACE,
            exists = { true }
        )

        assertEquals(TrashRestoreStatus.RESTORED, target.status)
        assertEquals("/Album/a.jpg", target.path)
        org.junit.Assert.assertTrue(target.replaceExisting)
    }

    @Test
    fun skipRestoreReturnsExplicitSkippedStatusWithoutPath() {
        val target = planRemoteTrashRestoreTarget(
            destinationPath = "/Album/a.jpg",
            conflictPolicy = TrashRestoreConflictPolicy.SKIP,
            exists = { true }
        )

        assertEquals(TrashRestoreStatus.SKIPPED, target.status)
        assertNull(target.path)
    }
}
