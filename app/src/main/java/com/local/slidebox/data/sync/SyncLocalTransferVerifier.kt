package com.local.slidebox.data.sync

import com.local.slidebox.data.model.PhotoItem

object SyncLocalTransferVerifier {
    fun albumPhotoMatches(photo: PhotoItem?, expectedDisplayName: String, expectedSize: Long): Boolean {
        return albumTargetMatches(photo?.displayName, photo?.size, expectedDisplayName, expectedSize)
    }

    fun albumTargetMatches(
        actualDisplayName: String?,
        actualSize: Long?,
        expectedDisplayName: String,
        expectedSize: Long
    ): Boolean {
        if (actualDisplayName == null || actualSize == null || expectedSize < 0) return false
        val displayName = expectedDisplayName.substringAfterLast('/').trim()
        if (displayName.isBlank()) return false
        return actualDisplayName == displayName && actualSize == expectedSize
    }

    fun localTreeFileMatches(
        entries: List<LocalTreeFileEntry>,
        relativePath: String,
        expectedSize: Long
    ): Boolean {
        if (expectedSize < 0) return false
        val normalized = SyncPathRules.normalizeRelativePath(relativePath)
        if (normalized.isBlank()) return false
        if (SyncPathRules.hasUnsafeRelativePathSegments(normalized)) return false
        if (SyncPathRules.isLocalTrashPath(normalized)) return false
        if (SyncPathRules.isLocalInternalPath(normalized)) return false
        return entries.any { entry ->
            localTreeEntryMatches(entry.relativePath, entry.size, normalized, expectedSize)
        }
    }

    fun localTreeEntryMatches(
        actualRelativePath: String,
        actualSize: Long,
        expectedRelativePath: String,
        expectedSize: Long
    ): Boolean {
        if (expectedSize < 0) return false
        val actualPath = SyncPathRules.normalizeRelativePath(actualRelativePath)
        val expectedPath = SyncPathRules.normalizeRelativePath(expectedRelativePath)
        return actualRelativePath.isNotBlank() &&
            actualPath == expectedPath &&
            actualSize == expectedSize &&
            !SyncPathRules.hasUnsafeRelativePathSegments(actualPath) &&
            !SyncPathRules.isLocalTrashPath(actualPath) &&
            !SyncPathRules.isLocalInternalPath(actualPath)
    }
}
