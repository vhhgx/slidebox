package com.local.slidebox.data.sync

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import java.io.InputStream

class LocalTreeFileClient(
    private val context: Context,
    treeUri: String
) {
    private val root: DocumentFile? = DocumentFile.fromTreeUri(context, Uri.parse(treeUri))

    fun scanFiles(): Result<List<LocalTreeFileEntry>> = runCatching {
        val rootFile = root ?: error("无法解析本地目录授权")
        if (!rootFile.exists()) error("本地目录不存在或存储设备已离线")
        if (!rootFile.isDirectory) error("授权位置不是本地目录")
        if (!rootFile.canRead()) error("本地目录不可读，请重新授权或检查存储设备")
        buildList {
            collectDirectory(
                directoryUri = rootFile.uri,
                relativeParent = "",
                visitedDirectoryIds = mutableSetOf(),
                seenPaths = mutableSetOf(),
                depth = 0
            )
        }
    }

    fun openInput(entry: LocalTreeFileEntry): InputStream? = context.contentResolver.openInputStream(entry.uri)

    fun writeFile(relativePath: String, input: InputStream, expectedSize: Long? = null): Boolean =
        writeFile(relativePath, input, allowTrashPath = false, expectedSize = expectedSize)

    internal fun writePlannedFile(path: String, input: InputStream, expectedSize: Long,
                                  oldSize: Long?, oldModified: Long?): Boolean =
        writeFile(path, input, allowTrashPath = false, expectedSize = expectedSize, createOnly = oldSize == null,
            previousSize = oldSize, previousModified = oldModified)

    private fun writeFile(relativePath: String, input: InputStream, allowTrashPath: Boolean,
                          expectedSize: Long? = null, createOnly: Boolean = false,
                          previousSize: Long? = null, previousModified: Long? = null): Boolean {
        val rootFile = root ?: return false
        val normalized = SyncPathRules.normalizeRelativePath(relativePath)
        if (normalized.isBlank()) return false
        if (SyncPathRules.hasUnsafeRelativePathSegments(normalized)) return false
        if (!allowTrashPath && SyncPathRules.isLocalTrashPath(normalized)) return false
        if (SyncPathRules.isLocalInternalPath(normalized)) return false
        val parentPath = normalized.substringBeforeLast('/', "")
        val fileName = normalized.substringAfterLast('/')
        if (fileName.isBlank()) return false
        val parent = ensureDirectory(rootFile, parentPath) ?: return false
        val existing = parent.findFile(fileName)
        if ((createOnly && existing != null) || existing?.isDirectory == true) return false
        fun destinationChanged() = previousSize != null && (existing == null ||
            existing.length() != previousSize || existing.lastModified() != previousModified)
        if (destinationChanged()) return false
        if (existing == null) {
            val created = parent.createFile("application/octet-stream", fileName) ?: return false
            return if (created.name == fileName && writeToFile(created, input) && (expectedSize == null || created.length() == expectedSize)) {
                true
            } else {
                created.delete()
                false
            }
        }

        val tempName = uniqueSiblingName(parent, "$fileName.slidebox_tmp")
        val temp = parent.createFile("application/octet-stream", tempName) ?: return false
        if (!writeToFile(temp, input) || (expectedSize != null && temp.length() != expectedSize)) {
            temp.delete()
            return false
        }

        val backupName = uniqueSiblingName(parent, "$fileName.slidebox_backup")
        if (destinationChanged() || !existing.renameTo(backupName)) {
            temp.delete()
            return false
        }
        if (temp.renameTo(fileName)) {
            parent.findFile(backupName)?.delete()
            return true
        }
        parent.findFile(backupName)?.renameTo(fileName)
        temp.delete()
        return false
    }

    fun writeNewFile(relativePath: String, input: InputStream): String? {
        val targetPath = SyncPathRules.uniquePath(relativePath) { exists(it) }
        return if (writeFile(targetPath, input, allowTrashPath = false, createOnly = true)) targetPath else null
    }

    fun contentHash(path: String): String? = findFile(path)?.let { file ->
        context.contentResolver.openInputStream(file.uri)?.use(SyncContentHasher::sha256)
    }

    fun moveToTrash(entry: LocalTreeFileEntry): Boolean {
        return moveToTrashTracked(entry).isSuccess
    }

    fun moveToTrashTracked(entry: LocalTreeFileEntry, expectedHash: String? = null): Result<LocalTrashMoveResult> {
        localVisibleFilePathSafetyError(entry.relativePath)?.let { message ->
            return Result.failure(IllegalArgumentException(message))
        }
        return runCatching {
            val originalPath = SyncPathRules.normalizeRelativePath(entry.relativePath)
            val current = findFile(originalPath)?.toEntry(originalPath)
            check(current == entry) { "回收源文件已变化：$originalPath" }
            val input = openInput(entry) ?: error("无法读取本地回收源文件：$originalPath")
            val trashPath = SyncPathRules.uniquePath(".slidebox_trash/$originalPath") { exists(it) }
            val copied = input.use { writeFile(trashPath, it, allowTrashPath = true, expectedSize = entry.size, createOnly = true) }
            if (!copied) error("无法复制到本地回收站：$originalPath")
            val hash = contentHash(trashPath)
            if (hash == null || (expectedHash != null && hash != expectedHash) || hash != contentHash(originalPath) || findFile(originalPath)?.toEntry(originalPath) != entry) {
                deleteFileAtPath(trashPath)
                error("回收副本与源文件不一致，已保留源文件")
            }
            finalizeLocalTrashCopy(
                deleteSource = {
                    runCatching {
                        (DocumentFile.fromSingleUri(context, entry.uri) ?: findFile(originalPath))?.delete() == true
                    }.getOrDefault(false)
                },
                cleanupTrashCopy = { deleteFileAtPath(trashPath) }
            ).getOrThrow()
            LocalTrashMoveResult(originalPath, trashPath, entry.size, hash)
        }
    }

    fun restoreFromTrash(
        trashPath: String,
        destinationPath: String,
        conflictPolicy: TrashRestoreConflictPolicy
    ): Result<LocalTrashRestoreResult> {
        localTrashFilePathSafetyError(trashPath)?.let { message ->
            return Result.failure(IllegalArgumentException(message))
        }
        localVisibleFilePathSafetyError(destinationPath)?.let { message ->
            return Result.failure(IllegalArgumentException(message))
        }
        return runCatching {
            val normalizedTrashPath = SyncPathRules.normalizeRelativePath(trashPath)
            val normalizedDestinationPath = SyncPathRules.normalizeRelativePath(destinationPath)
            val source = findFile(normalizedTrashPath)
                ?: error("本地回收文件不存在：$normalizedTrashPath")
            if (source.isDirectory) error("本地回收路径是目录，不能按文件恢复：$normalizedTrashPath")

            val existing = findFile(normalizedDestinationPath)
            if (existing != null && conflictPolicy == TrashRestoreConflictPolicy.SKIP) {
                return@runCatching LocalTrashRestoreResult(
                    trashPath = normalizedTrashPath,
                    status = TrashRestoreStatus.SKIPPED
                )
            }
            val restoredPath = if (existing != null && conflictPolicy == TrashRestoreConflictPolicy.KEEP_BOTH) {
                SyncPathRules.uniquePath(normalizedDestinationPath) { exists(it) }
            } else {
                normalizedDestinationPath
            }
            val replaced = if (existing != null && conflictPolicy == TrashRestoreConflictPolicy.REPLACE) {
                if (existing.isDirectory) error("恢复目标是目录，不能覆盖：$normalizedDestinationPath")
                moveToTrashTracked(existing.toEntry(normalizedDestinationPath)).getOrThrow()
            } else {
                null
            }

            val sourceSize = source.length()
            val input = context.contentResolver.openInputStream(source.uri)
            if (input == null) {
                throw restoreFailure(
                    message = "无法读取本地回收文件：$normalizedTrashPath",
                    restoredPath = restoredPath,
                    removeRestoredFile = false,
                    replaced = replaced,
                    replacementDestinationPath = normalizedDestinationPath
                )
            }
            val copied = input.use { writeFile(restoredPath, it, allowTrashPath = false) }
            if (!copied || !fileMatches(restoredPath, sourceSize)) {
                throw restoreFailure(
                    message = "无法写入或校验本地恢复文件：$restoredPath",
                    restoredPath = restoredPath,
                    removeRestoredFile = copied,
                    replaced = replaced,
                    replacementDestinationPath = normalizedDestinationPath
                )
            }
            if (!runCatching { source.delete() }.getOrDefault(false)) {
                throw restoreFailure(
                    message = "恢复文件已写入，但无法删除本地回收副本：$normalizedTrashPath",
                    restoredPath = restoredPath,
                    removeRestoredFile = true,
                    replaced = replaced,
                    replacementDestinationPath = normalizedDestinationPath
                )
            }
            LocalTrashRestoreResult(
                trashPath = normalizedTrashPath,
                status = TrashRestoreStatus.RESTORED,
                restoredPath = restoredPath,
                replacedTrashPath = replaced?.trashPath,
                replacement = replaced
            )
        }
    }

    fun purgeTrash(
        path: String,
        expectation: SyncTrashFileExpectation? = null
    ): Result<Unit> {
        localTrashFilePathSafetyError(path)?.let { message ->
            return Result.failure(IllegalArgumentException(message))
        }
        return runCatching {
            val normalized = SyncPathRules.normalizeRelativePath(path)
            val file = findFile(normalized) ?: error("本地回收文件不存在：$normalized")
            if (file.isDirectory) error("本地回收路径是目录，不能按文件清理：$normalized")
            expectation?.let { expected ->
                expected.verifyHash { checkNotNull(contentHash(normalized)) }
                trashFileIdentityError(
                    actualSize = file.length(),
                    actualModifiedAt = file.lastModified().takeIf { it > 0L },
                    expectation = expected
                )?.let(::error)
            }
            if (!file.delete()) error("无法永久清理本地回收文件：$normalized")
        }
    }

    private fun MutableList<LocalTreeFileEntry>.collectDirectory(
        directoryUri: Uri,
        relativeParent: String,
        visitedDirectoryIds: MutableSet<String>,
        seenPaths: MutableSet<String>,
        depth: Int
    ) {
        if (depth > MAX_SCAN_DEPTH) error("本地目录层级超过安全限制：$relativeParent")
        val directoryId = DocumentsContract.getDocumentId(directoryUri)
        if (directoryId.isBlank()) error("本地目录返回了空 documentId：$relativeParent")
        if (!visitedDirectoryIds.add(directoryId)) error("本地目录存在循环引用：$relativeParent")
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(directoryUri, directoryId)
        val cursor = context.contentResolver.query(
            childrenUri,
            SCAN_PROJECTION,
            null,
            null,
            null
        ) ?: error("本地目录查询失败：${relativeParent.ifBlank { "/" }}")
        cursor.use {
            val extras: Bundle = cursor.extras
            localTreeCursorStateError(
                isLoading = extras.getBoolean(DocumentsContract.EXTRA_LOADING, false),
                providerError = extras.getString(DocumentsContract.EXTRA_ERROR),
                relativePath = relativeParent
            )?.let(::error)
            val idColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
            val modifiedColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            while (cursor.moveToNext()) {
                val childId = cursor.getString(idColumn)?.takeIf { it.isNotBlank() }
                    ?: error("本地目录返回了空 documentId：${relativeParent.ifBlank { "/" }}")
                val name = cursor.getString(nameColumn)?.takeIf { it.isNotBlank() }
                    ?: error("本地目录返回了空文件名：${relativeParent.ifBlank { "/" }}")
                val mimeType = cursor.getString(mimeColumn)
                val size = if (cursor.isNull(sizeColumn)) null else cursor.getLong(sizeColumn)
                localTreeChildMetadataError(
                    documentId = childId,
                    name = name,
                    mimeType = mimeType,
                    size = size
                )?.let(::error)
                val childPath = SyncPathRules.normalizeRelativePath(
                    if (relativeParent.isBlank()) name else "$relativeParent/$name"
                )
                if (childPath.isBlank() || SyncPathRules.hasUnsafeRelativePathSegments(childPath)) {
                    error("本地目录返回了不安全路径：$childPath")
                }
                if (!seenPaths.add(childPath)) error("本地目录返回了重复路径：$childPath")
                if (!SyncPathRules.isLocalSyncVisiblePath(childPath)) continue
                val childUri = DocumentsContract.buildDocumentUriUsingTree(directoryUri, childId)
                if (mimeType == DocumentsContract.Document.MIME_TYPE_DIR) {
                    collectDirectory(
                        directoryUri = childUri,
                        relativeParent = childPath,
                        visitedDirectoryIds = visitedDirectoryIds,
                        seenPaths = seenPaths,
                        depth = depth + 1
                    )
                } else {
                    add(
                        LocalTreeFileEntry(
                            uri = childUri,
                            relativePath = childPath,
                            name = name,
                            size = requireNotNull(size),
                            modifiedAt = if (cursor.isNull(modifiedColumn)) 0L else cursor.getLong(modifiedColumn)
                        )
                    )
                }
            }
        }
    }

    private fun exists(relativePath: String): Boolean {
        return findFile(relativePath) != null
    }

    private fun findFile(relativePath: String): DocumentFile? {
        val rootFile = root ?: return null
        val normalized = SyncPathRules.normalizeRelativePath(relativePath)
        if (SyncPathRules.hasUnsafeRelativePathSegments(normalized)) return null
        if (normalized.isBlank()) return rootFile
        var current: DocumentFile? = rootFile
        normalized.split('/').filter { it.isNotBlank() }.forEach { segment ->
            current = current?.findFile(segment) ?: return null
        }
        return current
    }

    private fun ensureDirectory(parent: DocumentFile, relativePath: String): DocumentFile? {
        val normalized = SyncPathRules.normalizeRelativePath(relativePath)
        if (normalized.isBlank()) return parent
        if (SyncPathRules.hasUnsafeRelativePathSegments(normalized)) return null
        var current = parent
        normalized.split('/').filter { it.isNotBlank() }.forEach { segment ->
            current = current.findFile(segment)?.takeIf { it.isDirectory } ?: current.createDirectory(segment) ?: return null
        }
        return current
    }

    private fun writeToFile(file: DocumentFile, input: InputStream): Boolean =
        runCatching {
            context.contentResolver.openOutputStream(file.uri)?.use { output ->
                input.copyTo(output)
                true
            } ?: false
        }.getOrDefault(false)

    private fun deleteFileAtPath(relativePath: String): Boolean =
        runCatching {
            findFile(relativePath)?.takeIf { !it.isDirectory }?.delete() == true
        }.getOrDefault(false)

    private fun fileMatches(relativePath: String, expectedSize: Long): Boolean {
        val file = findFile(relativePath) ?: return false
        return !file.isDirectory && file.length() == expectedSize
    }

    private fun DocumentFile.toEntry(relativePath: String): LocalTreeFileEntry = LocalTreeFileEntry(
        uri = uri,
        relativePath = relativePath,
        name = name.orEmpty().ifBlank { relativePath.substringAfterLast('/') },
        size = length(),
        modifiedAt = lastModified()
    )

    private fun restoreFailure(
        message: String,
        restoredPath: String,
        removeRestoredFile: Boolean,
        replaced: LocalTrashMoveResult?,
        replacementDestinationPath: String
    ): IllegalStateException {
        val cleanupSucceeded = !removeRestoredFile || deleteFileAtPath(restoredPath)
        val rollbackSucceeded = replaced == null || restoreReplacement(replaced, replacementDestinationPath)
        val details = buildList {
            if (!cleanupSucceeded) add("恢复目标清理失败：$restoredPath")
            if (!rollbackSucceeded) add("被替换文件回滚失败：${checkNotNull(replaced).trashPath}")
        }
        return IllegalStateException(
            if (details.isEmpty()) message else "$message；${details.joinToString("；")}"
        )
    }

    private fun restoreReplacement(replaced: LocalTrashMoveResult, destinationPath: String): Boolean {
        val source = findFile(replaced.trashPath)?.takeIf { !it.isDirectory } ?: return false
        val sourceSize = source.length()
        val input = context.contentResolver.openInputStream(source.uri) ?: return false
        val copied = input.use { writeFile(destinationPath, it, allowTrashPath = false) }
        if (!copied || !fileMatches(destinationPath, sourceSize)) return false
        return runCatching { source.delete() }.getOrDefault(false)
    }

    private fun uniqueSiblingName(parent: DocumentFile, baseName: String): String {
        var index = 0
        while (true) {
            val suffix = if (index == 0) "" else "_$index"
            val candidate = "$baseName$suffix"
            if (parent.findFile(candidate) == null) return candidate
            index++
        }
    }

    private companion object {
        const val MAX_SCAN_DEPTH = 128
        val SCAN_PROJECTION = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
    }
}

internal fun localTreeCursorStateError(
    isLoading: Boolean,
    providerError: String?,
    relativePath: String
): String? = when {
    !providerError.isNullOrBlank() ->
        "本地目录提供方报告错误：${providerError.trim()} · ${relativePath.ifBlank { "/" }}"
    isLoading -> "本地目录仍在加载，稍后重试：${relativePath.ifBlank { "/" }}"
    else -> null
}

internal fun localTreeChildMetadataError(
    documentId: String?,
    name: String?,
    mimeType: String?,
    size: Long?
): String? = when {
    documentId.isNullOrBlank() -> "本地目录返回了空 documentId"
    name.isNullOrBlank() -> "本地目录返回了空文件名"
    name != name.trim() -> "本地目录文件名不能包含首尾空格：$name"
    name == "." || name == ".." -> "本地目录返回了不安全文件名：$name"
    '/' in name || '\\' in name -> "本地目录文件名不能包含路径分隔符：$name"
    mimeType.isNullOrBlank() -> "本地目录返回了空 MIME 类型：$name"
    mimeType != DocumentsContract.Document.MIME_TYPE_DIR && size == null ->
        "本地目录文件缺少大小信息：$name"
    size != null && size < 0L -> "本地目录文件大小不正确：$name"
    else -> null
}

data class LocalTreeFileEntry(
    val uri: Uri,
    val relativePath: String,
    val name: String,
    val size: Long,
    val modifiedAt: Long
)

data class LocalTrashMoveResult(
    val originalPath: String,
    val trashPath: String,
    val size: Long,
    val hash: String
)

data class LocalTrashRestoreResult(
    val trashPath: String,
    val status: TrashRestoreStatus,
    val restoredPath: String? = null,
    val replacedTrashPath: String? = null,
    val replacement: LocalTrashMoveResult? = null
)

fun localTrashFilePathSafetyError(path: String): String? {
    val normalized = SyncPathRules.normalizeRelativePath(path)
    return when {
        normalized.isBlank() || path.trim().endsWith('/') -> "本地回收文件路径不能为空：$normalized"
        SyncPathRules.hasUnsafeRelativePathSegments(path) -> "本地路径不能包含 . 或 .. 相对路径段：$normalized"
        !SyncPathRules.isLocalTrashPath(normalized) -> "本地回收文件路径必须位于 .slidebox_trash 回收目录：$normalized"
        SyncPathRules.isLocalInternalPath(normalized) -> "本地回收文件路径不能使用 Slidebox 内部文件名：$normalized"
        normalized == ".slidebox_trash" -> "本地回收文件路径不能为空：$normalized"
        else -> null
    }
}

fun localVisibleFilePathSafetyError(path: String): String? {
    val normalized = SyncPathRules.normalizeRelativePath(path)
    return when {
        normalized.isBlank() || path.trim().endsWith('/') -> "本地文件路径不能为空：$normalized"
        SyncPathRules.hasUnsafeRelativePathSegments(path) -> "本地路径不能包含 . 或 .. 相对路径段：$normalized"
        SyncPathRules.isLocalTrashPath(normalized) -> "本地文件路径不能位于 .slidebox_trash 回收目录：$normalized"
        SyncPathRules.isLocalInternalPath(normalized) -> "本地文件路径不能使用 Slidebox 内部文件名：$normalized"
        else -> null
    }
}

internal fun finalizeLocalTrashCopy(
    deleteSource: () -> Boolean,
    cleanupTrashCopy: () -> Boolean
): Result<Unit> {
    if (runCatching(deleteSource).getOrDefault(false)) return Result.success(Unit)
    val cleaned = runCatching(cleanupTrashCopy).getOrDefault(false)
    val message = if (cleaned) {
        "本地源文件删除失败，已清理新建的回收副本"
    } else {
        "本地源文件删除失败，且新建的回收副本清理失败"
    }
    return Result.failure(IllegalStateException(message))
}
