package com.local.slidebox

import com.local.slidebox.data.sync.SyncChangeDecision
import com.local.slidebox.data.sync.SyncTargetType
import com.local.slidebox.data.sync.TwoWaySnapshotGuard
import com.local.slidebox.data.sync.remote.RemoteFileEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TwoWaySnapshotGuardTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun sameLengthLocalEditAfterPlanningRequiresUpload() {
        checkEdit(SyncTargetType.LOCAL_DIRECTORY, editLocal = true, expected = SyncChangeDecision.UPLOAD_LOCAL)
    }

    @Test
    fun sameLengthRemoteEditAfterPlanningRequiresAlbumDownload() {
        checkEdit(SyncTargetType.ALBUM, editLocal = false, expected = SyncChangeDecision.DOWNLOAD_REMOTE_AND_TRASH_LOCAL)
    }

    private fun checkEdit(target: SyncTargetType, editLocal: Boolean, expected: SyncChangeDecision) {
        val key = "photo.jpg"
        val oldTime = 1_700_000_000_000L
        val local = folder.newFile("local")
        val remote = folder.newFile("remote")
        for (file in listOf(local, remote)) {
            file.writeText("abc")
            assertTrue(file.setLastModified(oldTime))
        }
        val oldSize = local.length()
        fun scanRemote() = RemoteFileEntry("/photos/$key", key, false, remote.length(), remote.lastModified())
        fun plan(guard: TwoWaySnapshotGuard) = guard.planFile(
            key, local.length(), local.lastModified(), scanRemote(), oldSize, oldTime
        )

        val guard = TwoWaySnapshotGuard(target)
        assertEquals(SyncChangeDecision.NONE, plan(guard))
        assertTrue(guard.hasSkippedFiles)

        val edited = if (editLocal) local else remote
        edited.writeText("xyz")
        assertTrue(edited.setLastModified(oldTime + 10_000L))
        assertEquals(oldSize, edited.length())

        val changedKeys = mutableListOf<String>()
        val canWrite = guard.canWriteSnapshot(
            mapOf(key to local), mapOf(key to scanRemote()), File::length, File::lastModified
        ) { changedKeys += it }
        assertFalse(canWrite)
        assertEquals(listOf(key), changedKeys)
        assertEquals(expected, plan(TwoWaySnapshotGuard(target)))
    }

    @Test
    fun firstSyncChecksSkippedFilesButAllowsPlannedTransfers() {
        val guard = TwoWaySnapshotGuard(SyncTargetType.LOCAL_DIRECTORY)
        val file = RemoteFileEntry("/photos/a.jpg", "a.jpg", false, 3L, 100L)
        assertEquals(SyncChangeDecision.NONE, guard.planFile("a.jpg", 3L, 100L, file, null, null))
        val other = file.copy(path = "/photos/b.jpg", name = "b.jpg")
        assertEquals(SyncChangeDecision.UPLOAD_LOCAL, guard.planFile("b.jpg", 3L, 200L, other, null, null))

        val files = mapOf("a.jpg" to file)
        assertTrue(guard.canWriteSnapshot(files, files, { it.size }, { it.modifiedAt }) { error(it) })
        assertFalse(guard.canWriteSnapshot(files, emptyMap(), { it.size }, { it.modifiedAt }) {
            assertEquals("a.jpg", it)
        })
    }

    @Test
    fun independentClocksAndRemappedPaths() {
        val guard = TwoWaySnapshotGuard(SyncTargetType.ALBUM)
        val file = RemoteFileEntry("/photos/a.jpg", "a.jpg", false, 3L, 250L)
        assertEquals(SyncChangeDecision.NONE, guard.planFile("a.jpg", 3L, 100L, file, 3L, 100L, 250L))
        val local = mapOf("a.jpg" to (3L to 100L))
        val changed = mapOf("a.jpg" to file.copy(path = "/other/a.jpg"))
        assertFalse(guard.canWriteSnapshot(local, changed, { it.first }, { it.second }) { assertEquals("a.jpg", it) })
    }
}
