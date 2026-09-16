package com.local.slidebox.data.sync.remote

import com.local.slidebox.data.sync.RemoteTrashPath
import com.local.slidebox.data.sync.SyncAccount
import com.local.slidebox.data.sync.SyncTrashFileExpectation
import com.local.slidebox.data.sync.TrashRestoreConflictPolicy
import com.local.slidebox.data.sync.TrashRestoreStatus
import com.local.slidebox.data.sync.trashFileIdentityError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPFile
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.UUID

class FtpRemoteFileClient(
    private val account: SyncAccount
) : RemoteFileClient {
    override suspend fun testConnection(): Result<Unit> = withClient { }

    override suspend fun listFiles(path: String): Result<List<RemoteFileEntry>> {
        remotePathSafetyFailure<List<RemoteFileEntry>>(path)?.let { return it }
        return withClient { client ->
            val base = normalizeRemotePath(path)
            client.listFiles(base).filterNot { it.name == "." || it.name == ".." }.map { file ->
                RemoteFileEntry(
                    path = childRemotePath(base, file.name),
                    name = file.name,
                    isDirectory = file.isDirectory,
                    size = file.size,
                    modifiedAt = file.timestamp?.timeInMillis ?: 0L
                )
            }
        }
    }

    override suspend fun upload(path: String, input: InputStream, size: Long): Result<Unit> {
        remoteSyncFilePathSafetyFailure<Unit>(path)?.let { return it }
        return withClient { client ->
            val normalized = normalizeRemotePath(path)
            ensureDirectoryInternal(client, normalized.substringBeforeLast('/', "/"))
            if (!client.storeFile(normalized, input)) error(client.replyString.ifBlank { "FTP 上传失败" })
        }
    }

    override suspend fun download(path: String): Result<InputStream> {
        remoteSyncFilePathSafetyFailure<InputStream>(path)?.let { return it }
        return withClient { client ->
            val temp = createRemoteDownloadTempFile()
            try {
                temp.outputStream().use { output ->
                    if (!client.retrieveFile(normalizeRemotePath(path), output)) {
                        error(client.replyString.ifBlank { "FTP 下载失败" })
                    }
                }
                TempFileInputStream(temp)
            } catch (error: Throwable) {
                temp.delete()
                throw error
            }
        }
    }

    override suspend fun ensureDirectory(path: String): Result<Unit> {
        remotePathSafetyFailure<Unit>(path)?.let { return it }
        return withClient { client ->
            ensureDirectoryInternal(client, normalizeRemotePath(path))
        }
    }

    override suspend fun probeTrashDirectory(path: String): Result<Unit> {
        remotePathSafetyFailure<Unit>(path)?.let { return it }
        val normalized = normalizeRemotePath(path)
        if (!RemoteTrashPath.isTrashPath(normalized)) {
            return Result.failure(IllegalArgumentException("远程回收目录必须位于 .slidebox_trash：$normalized"))
        }
        return withClient { client ->
            ensureDirectoryInternal(client, normalized)
            val probePath = childRemotePath(normalized, ".slidebox_probe_${UUID.randomUUID()}.tmp")
            if (!client.storeFile(probePath, ByteArrayInputStream(ByteArray(0)))) {
                error("远程回收目录不可写：${client.replyString.ifBlank { "FTP 上传探针失败" }}")
            }
            if (!client.deleteFile(probePath)) {
                error("远程回收目录写入探测清理失败：${client.replyString.ifBlank { "FTP 删除探针失败" }}")
            }
        }
    }

    override suspend fun moveToTrash(path: String): Result<Unit> =
        moveToTrashTracked(path).map { Unit }

    override suspend fun moveToTrashTracked(path: String): Result<RemoteTrashMoveResult> {
        remoteSyncFilePathSafetyFailure<RemoteTrashMoveResult>(path)?.let { return it }
        return withClient { client ->
            moveToTrashInternal(client, normalizeRemotePath(path))
        }
    }

    override suspend fun restoreFromTrash(
        trashPath: String,
        destinationPath: String,
        conflictPolicy: TrashRestoreConflictPolicy
    ): Result<RemoteTrashRestoreResult> {
        remoteTrashFilePathSafetyFailure<RemoteTrashRestoreResult>(trashPath)?.let { return it }
        remoteSyncFilePathSafetyFailure<RemoteTrashRestoreResult>(destinationPath)?.let { return it }
        return withClient { client ->
            val normalizedTrashPath = normalizeRemotePath(trashPath)
            val normalizedDestinationPath = normalizeRemotePath(destinationPath)
            val trashEntry = entryForPath(client, normalizedTrashPath)
                ?: error("远程回收文件不存在：$normalizedTrashPath")
            if (trashEntry.isDirectory) {
                error("远程回收路径是目录，不能按文件恢复：$normalizedTrashPath")
            }
            ensureDirectoryInternal(client, normalizedDestinationPath.substringBeforeLast('/', "/"))
            val target = planRemoteTrashRestoreTarget(
                destinationPath = normalizedDestinationPath,
                conflictPolicy = conflictPolicy,
                exists = { candidate -> entryForPath(client, candidate) != null }
            )
            if (target.status == TrashRestoreStatus.SKIPPED) {
                return@withClient RemoteTrashRestoreResult(
                    trashPath = normalizedTrashPath,
                    status = TrashRestoreStatus.SKIPPED
                )
            }
            val restoredPath = checkNotNull(target.path)
            val replaced = if (target.replaceExisting) {
                val existing = entryForPath(client, normalizedDestinationPath)
                    ?: error("恢复目标在冲突处理前消失：$normalizedDestinationPath")
                if (existing.isDirectory) {
                    error("恢复目标是目录，不能覆盖：$normalizedDestinationPath")
                }
                moveToTrashInternal(client, normalizedDestinationPath)
            } else {
                null
            }
            try {
                renameFile(client, normalizedTrashPath, restoredPath, "FTP 回收恢复失败")
            } catch (restoreError: Throwable) {
                if (replaced != null) {
                    runCatching {
                        if (entryForPath(client, normalizedDestinationPath) != null) {
                            error("恢复失败后目标路径已被占用：$normalizedDestinationPath")
                        }
                        renameFile(client, replaced.trashPath, normalizedDestinationPath, "FTP 恢复回滚失败")
                    }.exceptionOrNull()?.let(restoreError::addSuppressed)
                }
                throw IllegalStateException("远程回收恢复失败：$normalizedTrashPath", restoreError)
            }
            RemoteTrashRestoreResult(
                trashPath = normalizedTrashPath,
                status = TrashRestoreStatus.RESTORED,
                restoredPath = restoredPath,
                replacedTrashPath = replaced?.trashPath
            )
        }
    }

    override suspend fun purgeTrash(
        path: String,
        expectation: SyncTrashFileExpectation?
    ): Result<Unit> {
        remoteTrashFilePathSafetyFailure<Unit>(path)?.let { return it }
        return withClient { client ->
            val normalized = normalizeRemotePath(path)
            val entry = entryForPath(client, normalized)
                ?: error("远程回收文件不存在：$normalized")
            if (entry.isDirectory) {
                error("远程回收路径是目录，不能按文件清理：$normalized")
            }
            expectation?.let { expected ->
                trashFileIdentityError(
                    entry.size,
                    entry.timestamp?.timeInMillis,
                    expected
                )?.let(::error)
            }
            if (!client.deleteFile(normalized)) {
                error(client.replyString.ifBlank { "FTP 回收永久清理失败：$normalized" })
            }
        }
    }

    override suspend fun delete(path: String): Result<Unit> {
        remoteSyncFilePathSafetyFailure<Unit>(path)?.let { return it }
        return withClient { client ->
            if (!client.deleteFile(normalizeRemotePath(path))) error(client.replyString.ifBlank { "FTP 删除失败" })
        }
    }

    private suspend fun <T> withClient(block: (FTPClient) -> T): Result<T> = withContext(Dispatchers.IO) {
        runCatching {
            val client = FTPClient()
            client.connect(account.host, account.port)
            if (!client.login(account.username, account.password)) error(client.replyString.ifBlank { "FTP 登录失败" })
            client.enterLocalPassiveMode()
            client.setFileType(FTP.BINARY_FILE_TYPE)
            try {
                block(client)
            } finally {
                runCatching { client.logout() }
                runCatching { client.disconnect() }
            }
        }
    }

    private fun ensureDirectoryInternal(client: FTPClient, path: String) {
        val normalized = normalizeRemotePath(path)
        requireSafeRemotePath(normalized)
        if (normalized == "/") return
        var current = ""
        normalized.trim('/').split('/').filter { it.isNotBlank() }.forEach { segment ->
            current += "/$segment"
            if (!client.changeWorkingDirectory(current)) {
                if (!client.makeDirectory(current)) error(client.replyString.ifBlank { "FTP 创建目录失败：$current" })
            }
        }
        client.changeWorkingDirectory("/")
    }

    private fun moveToTrashInternal(client: FTPClient, path: String): RemoteTrashMoveResult {
        val normalized = normalizeRemotePath(path)
        val source = entryForPath(client, normalized)
            ?: error("远程回收源文件不存在：$normalized")
        if (source.isDirectory) {
            error("远程回收源是目录，不能按文件回收：$normalized")
        }
        val trashDir = RemoteTrashPath.directoryForSource(normalized)
        ensureDirectoryInternal(client, trashDir)
        val target = uniqueRemotePath(RemoteTrashPath.defaultPathForSource(normalized)) { candidate ->
            entryForPath(client, candidate) != null
        }
        renameFile(client, normalized, target, "FTP 移入回收目录失败")
        return RemoteTrashMoveResult(originalPath = normalized, trashPath = target)
    }

    private fun renameFile(client: FTPClient, sourcePath: String, destinationPath: String, fallbackMessage: String) {
        if (!client.rename(normalizeRemotePath(sourcePath), normalizeRemotePath(destinationPath))) {
            error(client.replyString.ifBlank { fallbackMessage })
        }
    }

    private fun entryForPath(client: FTPClient, path: String): FTPFile? {
        val normalized = normalizeRemotePath(path)
        if (normalized == "/" || normalized.endsWith('/')) return null
        val parent = normalized.substringBeforeLast('/', "/").ifBlank { "/" }
        val fileName = normalized.substringAfterLast('/')
        return client.listFiles(parent)
            .firstOrNull { entry -> entry.name == fileName && entry.name != "." && entry.name != ".." }
    }
}
