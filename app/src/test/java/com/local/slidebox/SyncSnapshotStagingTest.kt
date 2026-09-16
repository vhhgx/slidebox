package com.local.slidebox

import com.local.slidebox.data.sync.SyncChangeDecision
import com.local.slidebox.data.sync.SyncSnapshotStaging
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncSnapshotStagingTest {
    @Test
    fun remoteWinsAndLocalTrashSucceededDropsExistingAlbumLocalState() {
        assertFalse(
            SyncSnapshotStaging.keepExistingAlbumLocalStateAfterDecision(
                decision = SyncChangeDecision.DOWNLOAD_REMOTE_AND_TRASH_LOCAL,
                remoteWriteSucceeded = true
            )
        )
    }

    @Test
    fun remoteWinsButWriteFailedKeepsExistingAlbumLocalState() {
        assertTrue(
            SyncSnapshotStaging.keepExistingAlbumLocalStateAfterDecision(
                decision = SyncChangeDecision.DOWNLOAD_REMOTE_AND_TRASH_LOCAL,
                remoteWriteSucceeded = false
            )
        )
    }

    @Test
    fun nonTrashDecisionsKeepExistingAlbumLocalState() {
        val decisions = listOf(
            SyncChangeDecision.NONE,
            SyncChangeDecision.UPLOAD_LOCAL,
            SyncChangeDecision.DOWNLOAD_REMOTE,
            SyncChangeDecision.DOWNLOAD_CONFLICT_COPY
        )

        decisions.forEach { decision ->
            assertTrue(
                "decision=$decision",
                SyncSnapshotStaging.keepExistingAlbumLocalStateAfterDecision(
                    decision = decision,
                    remoteWriteSucceeded = true
                )
            )
        }
    }
}
