package com.local.slidebox.data.sync.remote

import java.io.InputStream

interface RemoteFileClient {
    suspend fun testConnection(): Result<Unit>
    suspend fun listFiles(path: String): Result<List<RemoteFileEntry>>
    suspend fun upload(path: String, input: InputStream, size: Long): Result<Unit>
    suspend fun download(path: String): Result<InputStream>
    suspend fun ensureDirectory(path: String): Result<Unit>
    suspend fun moveToTrash(path: String): Result<Unit>
    suspend fun delete(path: String): Result<Unit>
}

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

fun childRemotePath(parent: String, child: String): String {
    val base = normalizeRemotePath(parent).trimEnd('/')
    val safeChild = child.trim('/').replace('\\', '/')
    return if (base.isBlank()) "/$safeChild" else "$base/$safeChild"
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
