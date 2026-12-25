package com.local.slidebox.data.sync

import com.local.slidebox.data.sync.remote.RemoteFileEntry
import com.local.slidebox.data.sync.remote.RemoteFileClient
import com.local.slidebox.data.sync.remote.normalizeRemotePath
import com.local.slidebox.data.sync.remote.remoteFilePathSafetyError

object SyncTransferVerifier {
    suspend fun remoteFileMatches(client: RemoteFileClient, remotePath: String, expectedSize: Long): Boolean =
        verifiedFile(client, remotePath, expectedSize) != null

    internal suspend fun verifiedFile(client: RemoteFileClient, remotePath: String, expectedSize: Long): RemoteFileEntry? =
        checkedFile(client, remotePath, expectedSize).getOrNull()

    /** Keep a read failure distinct from a remote file that does not match the upload. */
    internal suspend fun checkedFile(
        client: RemoteFileClient, remotePath: String, expectedSize: Long
    ): Result<RemoteFileEntry?> {
        if (expectedSize < 0 || remoteFilePathSafetyError(remotePath) != null || RemoteTrashPath.isTrashPath(remotePath)) {
            return Result.success(null)
        }
        val normalized = normalizeRemotePath(remotePath)
        return client.fileEntry(normalized).map { found ->
            found?.takeIf { entry ->
                entry.path.isNotBlank() && remoteFilePathSafetyError(entry.path) == null &&
                    !RemoteTrashPath.isTrashPath(entry.path) &&
                    !entry.isDirectory && entry.size == expectedSize &&
                    normalizeRemotePath(entry.path) == normalized
            }
        }
    }
}
