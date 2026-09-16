package com.local.slidebox.data.sync

object SyncPathRules {
    private val localTempFilePattern = Regex(""".*\.slidebox_tmp(_\d+)?""")
    private val localBackupFilePattern = Regex(""".*\.slidebox_backup(_\d+)?""")

    fun normalizeRelativePath(path: String): String =
        path.trim()
            .replace('\\', '/')
            .trim('/')
            .replace(Regex("/+"), "/")

    fun hasUnsafeRelativePathSegments(path: String): Boolean =
        normalizeRelativePath(path)
            .split('/')
            .filter { it.isNotBlank() }
            .any { it == "." || it == ".." }

    fun isLocalTrashPath(path: String): Boolean =
        normalizeRelativePath(path)
            .split('/')
            .filter { it.isNotBlank() }
            .firstOrNull() == ".slidebox_trash"

    fun isLocalInternalPath(path: String): Boolean =
        normalizeRelativePath(path)
            .split('/')
            .filter { it.isNotBlank() }
            .any { segment ->
                segment.matches(localTempFilePattern) || segment.matches(localBackupFilePattern)
            }

    fun isLocalSyncVisiblePath(path: String): Boolean {
        val normalized = normalizeRelativePath(path)
        return normalized.isNotBlank() &&
            !hasUnsafeRelativePathSegments(normalized) &&
            !isLocalTrashPath(normalized) &&
            !isLocalInternalPath(normalized)
    }

    fun normalizeRemoteRelativePath(path: String): String =
        normalizeRelativePath(path)

    fun isRemotePathUnderRoot(remoteRoot: String, remotePath: String): Boolean {
        if (hasUnsafeRelativePathSegments(remoteRoot) || hasUnsafeRelativePathSegments(remotePath)) {
            return false
        }
        val root = normalizeRemoteRelativePath(remoteRoot)
        val path = normalizeRemoteRelativePath(remotePath)
        if (path.isBlank()) return false
        if (root.isBlank()) return true
        return path == root || path.startsWith("$root/")
    }

    fun conflictPath(path: String, source: String, timestamp: Long = System.currentTimeMillis()): String {
        val normalized = normalizeRelativePath(path)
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
        val root = normalizeRemoteRelativePath(remoteRoot)
        val path = normalizeRemoteRelativePath(remotePath)
        if (path.isBlank()) return ""
        if (root.isBlank()) return path
        if (path == root) return path.substringAfterLast('/')
        return if (path.startsWith("$root/")) {
            path.removePrefix("$root/").trim('/')
        } else {
            path
        }
    }
    fun uniquePath(basePath: String, exists: (String) -> Boolean): String {
        val normalized = normalizeRelativePath(basePath)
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

    fun isUniquePathVariant(basePath: String, candidatePath: String): Boolean {
        val base = normalizeRelativePath(basePath)
        val candidate = normalizeRelativePath(candidatePath)
        if (base == candidate) return true
        val baseDirectory = base.substringBeforeLast('/', "")
        val candidateDirectory = candidate.substringBeforeLast('/', "")
        if (baseDirectory != candidateDirectory) return false
        val baseFileName = base.substringAfterLast('/')
        val candidateFileName = candidate.substringAfterLast('/')
        if (baseFileName.isBlank() || candidateFileName.isBlank()) return false
        val baseName = baseFileName.substringBeforeLast('.', baseFileName)
        val ext = baseFileName.substringAfterLast('.', "")
        val pattern = if (ext.isBlank() || ext == baseFileName) {
            Regex(Regex.escape(baseName) + """_\d+""")
        } else {
            Regex(Regex.escape(baseName) + """_\d+\.""" + Regex.escape(ext))
        }
        return candidateFileName.matches(pattern)
    }
}
