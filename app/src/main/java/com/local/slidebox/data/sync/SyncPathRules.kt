package com.local.slidebox.data.sync

object SyncPathRules {
    fun conflictPath(path: String, source: String, timestamp: Long = System.currentTimeMillis()): String {
        val normalized = path.trim('/')
        val directory = normalized.substringBeforeLast('/', "")
        val fileName = normalized.substringAfterLast('/')
        val base = fileName.substringBeforeLast('.', fileName)
        val ext = fileName.substringAfterLast('.', "")
        val stamped = if (ext.isBlank() || ext == fileName) {
            "${base}_${source}_conflict_$timestamp"
        } else {
            "${base}_${source}_conflict_$timestamp.$ext"
        }
        return if (directory.isBlank()) stamped else "$directory/$stamped"
    }

    fun relativeRemotePath(remoteRoot: String, remotePath: String): String {
        val root = remoteRoot.trim().trim('/')
        val path = remotePath.trim().trim('/')
        if (path.isBlank()) return ""
        if (root.isBlank()) return path
        return path.removePrefix(root)
            .trim('/')
            .ifBlank { path.substringAfterLast('/') }
    }
    fun uniquePath(basePath: String, exists: (String) -> Boolean): String {
        val normalized = basePath.trim('/').replace('\\', '/')
        if (!exists(normalized)) return normalized
        val directory = normalized.substringBeforeLast('/', "")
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
            val candidate = if (directory.isBlank()) candidateName else "$directory/$candidateName"
            if (!exists(candidate)) return candidate
            index++
        }
    }
}
