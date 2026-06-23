package com.local.slidebox.data.sync

object SyncContentMatcher {
    fun matchesSnapshot(candidateSize: Long, candidateHash: String?, snapshotSize: Long, snapshotHash: String?): Boolean {
        if (candidateSize != snapshotSize) return false
        if (snapshotHash.isNullOrBlank() || candidateHash.isNullOrBlank()) return true
        return candidateHash == snapshotHash
    }
}
