package com.local.slidebox.data.sync

import com.local.slidebox.data.sync.remote.RemoteFileClient
import com.local.slidebox.data.sync.remote.RemoteFileEntry
import com.local.slidebox.data.sync.remote.normalizeRemotePath

object SyncRemoteFileScanner {
    suspend fun listFiles(
        client: RemoteFileClient,
        rootPath: String,
        onProgress: (SyncRemoteScanProgress) -> Unit = {}
    ): Result<List<RemoteFileEntry>> =
        listFilesRecursive(
            client = client,
            currentPath = rootPath,
            rootPath = rootPath,
            visitedDirectories = mutableSetOf(),
            discoveredFiles = Counter(),
            onProgress = onProgress
        )

    private suspend fun listFilesRecursive(
        client: RemoteFileClient,
        currentPath: String,
        rootPath: String,
        visitedDirectories: MutableSet<String>,
        discoveredFiles: Counter,
        onProgress: (SyncRemoteScanProgress) -> Unit
    ): Result<List<RemoteFileEntry>> {
        if (!SyncPathRules.isRemotePathUnderRoot(rootPath, currentPath)) {
            return Result.success(emptyList())
        }
        val normalizedCurrent = normalizeRemotePath(currentPath)
        if (!visitedDirectories.add(normalizedCurrent)) {
            return Result.success(emptyList())
        }
        onProgress(SyncRemoteScanProgress(visitedDirectories.size, discoveredFiles.value, normalizedCurrent))

        val children = client.listFiles(currentPath)
        if (children.isFailure) {
            return Result.failure(children.exceptionOrNull() ?: IllegalStateException("远程目录扫描失败：$currentPath"))
        }

        val files = mutableListOf<RemoteFileEntry>()
        children.getOrDefault(emptyList()).forEach { entry ->
            if (!isScannableEntry(rootPath, entry)) return@forEach
            if (entry.isDirectory) {
                val nested = listFilesRecursive(
                    client = client,
                    currentPath = entry.path,
                    rootPath = rootPath,
                    visitedDirectories = visitedDirectories,
                    discoveredFiles = discoveredFiles,
                    onProgress = onProgress
                )
                if (nested.isFailure) {
                    return Result.failure(nested.exceptionOrNull() ?: IllegalStateException("远程目录扫描失败：${entry.path}"))
                }
                files += nested.getOrDefault(emptyList())
            } else {
                files += entry
                discoveredFiles.value++
                onProgress(SyncRemoteScanProgress(visitedDirectories.size, discoveredFiles.value, entry.path))
            }
        }
        return Result.success(files)
    }

    private fun isScannableEntry(rootPath: String, entry: RemoteFileEntry): Boolean {
        if (!SyncPathRules.isRemotePathUnderRoot(rootPath, entry.path)) return false
        if (RemoteTrashPath.isTrashPath(entry.path)) return false
        if (!entry.isDirectory && normalizeRemotePath(entry.path) == normalizeRemotePath(rootPath)) return false
        return true
    }
}

data class SyncRemoteScanProgress(
    val visitedDirectories: Int,
    val discoveredFiles: Int,
    val currentPath: String
)

private class Counter(var value: Int = 0)
