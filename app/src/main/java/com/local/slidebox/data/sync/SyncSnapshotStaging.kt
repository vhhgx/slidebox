package com.local.slidebox.data.sync

object SyncSnapshotStaging {
    fun keepExistingAlbumLocalStateAfterDecision(
        decision: SyncChangeDecision,
        remoteWriteSucceeded: Boolean
    ): Boolean = when (decision) {
        SyncChangeDecision.DOWNLOAD_REMOTE_AND_TRASH_LOCAL -> !remoteWriteSucceeded
        SyncChangeDecision.NONE,
        SyncChangeDecision.UPLOAD_LOCAL,
        SyncChangeDecision.DOWNLOAD_REMOTE,
        SyncChangeDecision.DOWNLOAD_CONFLICT_COPY -> true
    }
}
