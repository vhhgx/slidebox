package com.local.slidebox.data.sync

import com.local.slidebox.data.sync.remote.RemoteFileClient
import com.local.slidebox.data.sync.remote.normalizeRemotePath
import com.local.slidebox.data.sync.remote.remoteFilePathSafetyError

object SyncTransferVerifier {
    suspend fun remoteFileMatches(client: RemoteFileClient, remotePath: String, expectedSize: Long): Boolean {
        if (expectedSize < 0) return false
        if (remoteFilePathSafetyError(remotePath) != null || RemoteTrashPath.isTrashPath(remotePath)) return false
        val normalized = normalizeRemotePath(remotePath)
        val parent = normalized.substringBeforeLast('/', "/")
        val files = client.listFiles(parent).getOrNull() ?: return false
        return files.any { entry ->
            if (entry.path.isBlank()) return@any false
            val entryPath = normalizeRemotePath(entry.path)
            remoteFilePathSafetyError(entry.path) == null &&
                !RemoteTrashPath.isTrashPath(entry.path) &&
                !entry.isDirectory &&
                entry.size == expectedSize &&
                entryPath == normalized
        }
    }
}
