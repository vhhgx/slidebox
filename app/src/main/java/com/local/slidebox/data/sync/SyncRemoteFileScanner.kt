package com.local.slidebox.data.sync

import com.local.slidebox.data.sync.remote.RemoteFileClient
import com.local.slidebox.data.sync.remote.RemoteFileEntry
import com.local.slidebox.data.sync.remote.normalizeRemotePath
import com.local.slidebox.data.sync.remote.remoteSyncFilePathSafetyError
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

object SyncRemoteFileScanner {
    private val internalUpload = Regex("""(slidebox_stage_|\.slidebox_probe_)[a-f0-9-]{36}\.(tmp|old)""")

    /** An upload can touch only its resolved names and their conflict variants. Never put
     * this partial index into the recursive cache used for downloads and two-way deletions. */
    internal suspend fun destinations(
        client: RemoteFileClient,
        rootPath: String,
        paths: Collection<String>,
        onProgress: (checked: Int, total: Int) -> Unit = { _, _ -> }
    ): List<RemoteFileEntry> {
        val requested = paths.mapTo(linkedSetOf(), ::normalizeRemotePath)
        requested.forEach { path ->
            remoteSyncFilePathSafetyError(path)?.let(::error)
            require(path != normalizeRemotePath(rootPath).trimEnd('/') &&
                SyncPathRules.isRemotePathUnderRoot(rootPath, path)) { "目标文件超出同步目录" }
        }
        if (requested.isEmpty()) return emptyList()
        val existing = mutableListOf<RemoteFileEntry>()
        var checked = 0
        onProgress(0, requested.size)
        for (batch in requested.chunked(64)) {
            currentCoroutineContext().ensureActive()
            val pending = batch.toMutableSet()
            for (item in client.fileEntries(batch).getOrThrow()) {
                val path = normalizeRemotePath(item.path)
                check(item.path.isNotBlank() && pending.remove(path) && item.name == path.substringAfterLast('/')) {
                    "远端返回了不匹配或重复的目标文件"
                }
                check(!item.isDirectory && item.size >= 0) { "同名目录占用目标路径或文件大小异常" }
                existing += item
            }
            checked += batch.size
            onProgress(checked, requested.size)
        }
        return existing
    }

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
        if (currentPath != rootPath && !SyncPathRules.isRemotePathUnderRoot(rootPath, currentPath)) {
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
        if (!entry.isDirectory && internalUpload.matches(entry.name)) return false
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
