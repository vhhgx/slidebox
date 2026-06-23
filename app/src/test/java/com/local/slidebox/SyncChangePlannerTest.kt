package com.local.slidebox

import com.local.slidebox.data.sync.SyncChangeDecision
import com.local.slidebox.data.sync.SyncChangePlanner
import com.local.slidebox.data.sync.SyncTargetType
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncChangePlannerTest {
    @Test
    fun unchangedSnapshotDoesNothing() {
        assertEquals(
            SyncChangeDecision.NONE,
            SyncChangePlanner.decide(
                targetType = SyncTargetType.ALBUM,
                localSize = 10L,
                localModifiedAt = 100L,
                remoteSize = 10L,
                remoteModifiedAt = 100L,
                oldSize = 10L,
                oldModifiedAt = 100L
            )
        )
    }

    @Test
    fun localOnlyChangeUploads() {
        assertEquals(
            SyncChangeDecision.UPLOAD_LOCAL,
            SyncChangePlanner.decide(
                targetType = SyncTargetType.LOCAL_DIRECTORY,
                localSize = 20L,
                localModifiedAt = 200L,
                remoteSize = 10L,
                remoteModifiedAt = 100L,
                oldSize = 10L,
                oldModifiedAt = 100L
            )
        )
    }

    @Test
    fun remoteOnlyChangeDownloadsForLocalDirectory() {
        assertEquals(
            SyncChangeDecision.DOWNLOAD_REMOTE,
            SyncChangePlanner.decide(
                targetType = SyncTargetType.LOCAL_DIRECTORY,
                localSize = 10L,
                localModifiedAt = 100L,
                remoteSize = 20L,
                remoteModifiedAt = 200L,
                oldSize = 10L,
                oldModifiedAt = 100L
            )
        )
    }

    @Test
    fun remoteOnlyChangeDownloadsAndTrashesLocalForAlbum() {
        assertEquals(
            SyncChangeDecision.DOWNLOAD_REMOTE_AND_TRASH_LOCAL,
            SyncChangePlanner.decide(
                targetType = SyncTargetType.ALBUM,
                localSize = 10L,
                localModifiedAt = 100L,
                remoteSize = 20L,
                remoteModifiedAt = 200L,
                oldSize = 10L,
                oldModifiedAt = 100L
            )
        )
    }

    @Test
    fun bothSidesChangedCreatesConflictCopy() {
        assertEquals(
            SyncChangeDecision.DOWNLOAD_CONFLICT_COPY,
            SyncChangePlanner.decide(
                targetType = SyncTargetType.ALBUM,
                localSize = 11L,
                localModifiedAt = 110L,
                remoteSize = 12L,
                remoteModifiedAt = 120L,
                oldSize = 10L,
                oldModifiedAt = 100L
            )
        )
    }

    @Test
    fun firstSyncSameNameDifferenceChoosesNewerSide() {
        assertEquals(
            SyncChangeDecision.UPLOAD_LOCAL,
            SyncChangePlanner.decide(
                targetType = SyncTargetType.LOCAL_DIRECTORY,
                localSize = 11L,
                localModifiedAt = 200L,
                remoteSize = 10L,
                remoteModifiedAt = 100L,
                oldSize = null,
                oldModifiedAt = null
            )
        )
        assertEquals(
            SyncChangeDecision.DOWNLOAD_REMOTE_AND_TRASH_LOCAL,
            SyncChangePlanner.decide(
                targetType = SyncTargetType.ALBUM,
                localSize = 10L,
                localModifiedAt = 100L,
                remoteSize = 11L,
                remoteModifiedAt = 200L,
                oldSize = null,
                oldModifiedAt = null
            )
        )
    }
}
