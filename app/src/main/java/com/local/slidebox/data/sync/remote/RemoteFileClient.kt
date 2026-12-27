package com.local.slidebox.data.sync.remote

import com.local.slidebox.data.sync.RemoteTrashPath
import com.local.slidebox.data.sync.SyncTrashFileExpectation
import com.local.slidebox.data.sync.TrashRestoreConflictPolicy
import com.local.slidebox.data.sync.TrashRestoreStatus
import java.io.InputStream
import java.io.OutputStream

interface RemoteFileClient {
    suspend fun testConnection(): Result<Unit>
    suspend fun listFiles(path: String): Result<List<RemoteFileEntry>>

    /** Query one exact path. A network or permission error is not evidence that a file is absent. */
    suspend fun fileEntry(path: String): Result<RemoteFileEntry?> {
        remoteSyncFilePathSafetyFailure<RemoteFileEntry?>(path)?.let { return it }
        val normalized = normalizeRemotePath(path)
        return listFiles(normalized.substringBeforeLast('/').ifBlank { "/" }).mapCatching { entries ->
            val matches = entries.filter { it.path.isNotBlank() && normalizeRemotePath(it.path) == normalized }
            check(matches.size <= 1) { "远端返回了重复的目标文件" }
            matches.singleOrNull()
        }
    }

    /** Fetch only candidate paths. Missing entries are absent. Any inconclusive lookup fails the batch. */
    suspend fun fileEntries(paths: List<String>): Result<List<RemoteFileEntry>> {
        val found = ArrayList<RemoteFileEntry>()
        for (path in paths) fileEntry(path).getOrElse { return Result.failure(it) }?.let(found::add)
        return Result.success(found)
    }

    suspend fun upload(path: String, input: InputStream, size: Long): Result<Unit>
    suspend fun uploadReplacing(expected: RemoteFileEntry, input: InputStream, size: Long): Result<Unit> =
        Result.failure(UnsupportedOperationException("该连接不支持安全替换"))
    suspend fun download(path: String): Result<InputStream>
    /** Decorate the network-to-cache write, never the later local import. */
    suspend fun download(path: String, monitor: (OutputStream) -> OutputStream): Result<InputStream> = download(path)
    suspend fun ensureDirectory(path: String): Result<Unit>
    suspend fun probeTrashDirectory(path: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("远程回收目录写入探针未实现：${normalizeRemotePath(path)}"))
    suspend fun moveToTrash(path: String): Result<Unit>
    suspend fun moveToTrashTracked(path: String): Result<RemoteTrashMoveResult> {
        remoteSyncFilePathSafetyFailure<RemoteTrashMoveResult>(path)?.let { return it }
        return Result.failure(
            UnsupportedOperationException("远程可追踪回收未实现：${normalizeRemotePath(path)}")
        )
    }
    suspend fun restoreFromTrash(
        trashPath: String,
        destinationPath: String,
        conflictPolicy: TrashRestoreConflictPolicy
    ): Result<RemoteTrashRestoreResult> {
        remoteTrashFilePathSafetyFailure<RemoteTrashRestoreResult>(trashPath)?.let { return it }
        remoteSyncFilePathSafetyFailure<RemoteTrashRestoreResult>(destinationPath)?.let { return it }
        return Result.failure(
            UnsupportedOperationException("远程回收恢复未实现：${normalizeRemotePath(trashPath)}")
        )
    }
    suspend fun purgeTrash(
        path: String,
        expectation: SyncTrashFileExpectation? = null
    ): Result<Unit> {
        remoteTrashFilePathSafetyFailure<Unit>(path)?.let { return it }
        return Result.failure(
            UnsupportedOperationException("远程回收永久清理未实现：${normalizeRemotePath(path)}")
        )
    }
    suspend fun delete(path: String): Result<Unit>
}

data class RemoteTrashMoveResult(
    val originalPath: String,
    val trashPath: String,
    val size: Long,
    val hash: String
)

data class RemoteTrashRestoreResult(
    val trashPath: String,
    val status: TrashRestoreStatus,
    val restoredPath: String? = null,
    val replacedTrashPath: String? = null,
    val replacement: RemoteTrashMoveResult? = null
)

data class RemoteTrashRestoreTarget(
    val status: TrashRestoreStatus,
    val path: String?,
    val replaceExisting: Boolean = false
)

data class RemoteFileEntry(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val modifiedAt: Long
)

fun normalizeRemotePath(path: String): String = path
    .replace('\\', '/')
    .replace(Regex("/+"), "/")
    .trim()
    .ifBlank { "/" }
    .let { normalized -> if (normalized.startsWith("/")) normalized else "/$normalized" }

fun hasUnsafeRemotePathSegments(path: String): Boolean =
    normalizeRemotePath(path)
        .split('/')
        .filter { it.isNotBlank() }
        .any { it == "." || it == ".." }

fun remotePathSafetyError(path: String): String? =
    if (hasUnsafeRemotePathSegments(path)) {
        "远程路径不能包含 . 或 .. 相对路径段：${normalizeRemotePath(path)}"
    } else {
        null
    }

fun requireSafeRemotePath(path: String) {
    remotePathSafetyError(path)?.let { error(it) }
}

fun <T> remotePathSafetyFailure(path: String): Result<T>? =
    remotePathSafetyError(path)?.let { Result.failure(IllegalArgumentException(it)) }

fun remoteFilePathSafetyError(path: String): String? {
    remotePathSafetyError(path)?.let { return it }
    val normalized = normalizeRemotePath(path)
    val fileName = normalized.substringAfterLast('/')
    return if (normalized == "/" || fileName.isBlank()) {
        "远程文件路径不能为空：$normalized"
    } else {
        null
    }
}

fun requireSafeRemoteFilePath(path: String) {
    remoteFilePathSafetyError(path)?.let { error(it) }
}

fun <T> remoteFilePathSafetyFailure(path: String): Result<T>? =
    remoteFilePathSafetyError(path)?.let { Result.failure(IllegalArgumentException(it)) }

fun remoteSyncFilePathSafetyError(path: String): String? {
    remoteFilePathSafetyError(path)?.let { return it }
    return if (RemoteTrashPath.isTrashPath(path)) {
        "远程文件路径不能位于 .slidebox_trash 回收目录：${normalizeRemotePath(path)}"
    } else {
        null
    }
}

fun <T> remoteSyncFilePathSafetyFailure(path: String): Result<T>? =
    remoteSyncFilePathSafetyError(path)?.let { Result.failure(IllegalArgumentException(it)) }

fun remoteTrashFilePathSafetyError(path: String): String? {
    remoteFilePathSafetyError(path)?.let { return it }
    return if (!RemoteTrashPath.isTrashFilePath(path)) {
        "远程回收文件路径必须位于 .slidebox_trash 回收目录：${normalizeRemotePath(path)}"
    } else {
        null
    }
}

fun <T> remoteTrashFilePathSafetyFailure(path: String): Result<T>? =
    remoteTrashFilePathSafetyError(path)?.let { Result.failure(IllegalArgumentException(it)) }

fun childRemotePath(parent: String, child: String): String {
    val base = normalizeRemotePath(parent).trimEnd('/')
    val normalizedChild = child.replace('\\', '/').trim('/')
    val combined = if (base.isBlank()) "/$normalizedChild" else "$base/$normalizedChild"
    return normalizeRemotePath(combined)
}

fun uniqueRemotePath(basePath: String, exists: (String) -> Boolean): String {
    val normalized = normalizeRemotePath(basePath)
    if (!exists(normalized)) return normalized
    val parent = normalized.substringBeforeLast('/', "")
    val fileName = normalized.substringAfterLast('/')
    val base = fileName.substringBeforeLast('.', fileName)
    val ext = fileName.substringAfterLast('.', "")
    var index = 1
    while (true) {
        val candidateName = if (ext.isBlank() || ext == fileName) {
            "${base}_$index"
        } else {
            "${base}_$index.$ext"
        }
        val candidate = if (parent.isBlank()) "/$candidateName" else "$parent/$candidateName"
        if (!exists(candidate)) return candidate
        index++
    }
}

fun planRemoteTrashRestoreTarget(
    destinationPath: String,
    conflictPolicy: TrashRestoreConflictPolicy,
    exists: (String) -> Boolean
): RemoteTrashRestoreTarget {
    val normalized = normalizeRemotePath(destinationPath)
    if (!exists(normalized)) {
        return RemoteTrashRestoreTarget(
            status = TrashRestoreStatus.RESTORED,
            path = normalized
        )
    }
    return when (conflictPolicy) {
        TrashRestoreConflictPolicy.KEEP_BOTH -> RemoteTrashRestoreTarget(
            status = TrashRestoreStatus.RESTORED,
            path = uniqueRemotePath(normalized, exists)
        )
        TrashRestoreConflictPolicy.REPLACE -> RemoteTrashRestoreTarget(
            status = TrashRestoreStatus.RESTORED,
            path = normalized,
            replaceExisting = true
        )
        TrashRestoreConflictPolicy.SKIP -> RemoteTrashRestoreTarget(
            status = TrashRestoreStatus.SKIPPED,
            path = null
        )
    }
}
