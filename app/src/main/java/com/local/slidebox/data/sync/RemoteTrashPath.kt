package com.local.slidebox.data.sync

import com.local.slidebox.data.sync.remote.normalizeRemotePath

enum class TrashRestoreConflictPolicy {
    KEEP_BOTH,
    REPLACE,
    SKIP
}

enum class TrashRestoreStatus {
    RESTORED,
    SKIPPED
}

object RemoteTrashPath {
    fun isTrashPath(path: String): Boolean =
        normalizeRemotePath(path)
            .split('/')
            .any { it == ".slidebox_trash" }

    fun isTrashFilePath(path: String): Boolean {
        val normalized = normalizeRemotePath(path)
        val segments = normalized.split('/').filter { it.isNotBlank() }
        val trashIndex = segments.indexOf(".slidebox_trash")
        return trashIndex >= 0 && trashIndex < segments.lastIndex && !normalized.endsWith('/')
    }

    fun directoryForSource(path: String): String {
        val normalized = normalizeRemotePath(path)
        val parent = normalized.substringBeforeLast('/', "/").ifBlank { "/" }
        return normalizeRemotePath("${parent.trimEnd('/')}/.slidebox_trash")
    }

    fun defaultPathForSource(path: String): String {
        val normalized = normalizeRemotePath(path)
        return normalizeRemotePath("${directoryForSource(normalized)}/${normalized.substringAfterLast('/')}")
    }
}
