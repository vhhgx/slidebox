package com.local.slidebox.data.sync.remote

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.share.DiskShare
import com.local.slidebox.data.sync.RemoteTrashPath
import com.local.slidebox.data.sync.SyncAccount
import com.local.slidebox.data.sync.SyncTrashFileExpectation
import com.local.slidebox.data.sync.TrashRestoreConflictPolicy
import com.local.slidebox.data.sync.TrashRestoreStatus
import com.local.slidebox.data.sync.trashFileIdentityError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.EnumSet
import java.util.UUID

class SmbRemoteFileClient(
    private val account: SyncAccount
) : RemoteFileClient {
    override suspend fun testConnection(): Result<Unit> = withShare { }

    override suspend fun listFiles(path: String): Result<List<RemoteFileEntry>> {
        remotePathSafetyFailure<List<RemoteFileEntry>>(path)?.let { return it }
        return withShare { share ->
            val base = smbPath(path)
            if (base.isNotBlank() && !share.folderExists(base)) {
                emptyList()
            } else {
                share.list(base).filterNot { it.fileName == "." || it.fileName == ".." }.map { file ->
                    RemoteFileEntry(
                        path = childRemotePath(path, file.fileName),
                        name = file.fileName,
                        isDirectory = file.fileAttributes and DIRECTORY_ATTRIBUTE != 0L,
                        size = file.endOfFile,
                        modifiedAt = file.changeTime.toEpochMillis()
                    )
                }
            }
        }
    }

    override suspend fun upload(path: String, input: InputStream, size: Long): Result<Unit> {
        remoteSyncFilePathSafetyFailure<Unit>(path)?.let { return it }
        return withShare { share ->
            val normalized = normalizeRemotePath(path)
            val parent = normalized.substringBeforeLast('/', "/")
            ensureDirectoryInternal(share, parent)
            share.openFile(
                smbPath(normalized),
                EnumSet.of(AccessMask.GENERIC_WRITE),
                null,
                SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OVERWRITE_IF,
                EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE)
            ).use { file ->
                file.outputStream.use { output -> input.copyTo(output) }
            }
        }
    }

    override suspend fun download(path: String): Result<InputStream> {
        remoteSyncFilePathSafetyFailure<InputStream>(path)?.let { return it }
        return withShare { share ->
            val temp = createRemoteDownloadTempFile()
            try {
                share.openFile(
                    smbPath(path),
                    EnumSet.of(AccessMask.GENERIC_READ),
                    null,
                    SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_OPEN,
                    EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE)
                ).use { file ->
                    temp.outputStream().use { output -> file.inputStream.use { it.copyTo(output) } }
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
        return withShare { share ->
            ensureDirectoryInternal(share, path)
        }
    }

    override suspend fun probeTrashDirectory(path: String): Result<Unit> {
        remotePathSafetyFailure<Unit>(path)?.let { return it }
        val normalized = normalizeRemotePath(path)
        if (!RemoteTrashPath.isTrashPath(normalized)) {
            return Result.failure(IllegalArgumentException("远程回收目录必须位于 .slidebox_trash：$normalized"))
        }
        return withShare { share ->
            ensureDirectoryInternal(share, normalized)
            val probePath = childRemotePath(normalized, ".slidebox_probe_${UUID.randomUUID()}.tmp")
            share.openFile(
                smbPath(probePath),
                EnumSet.of(AccessMask.GENERIC_WRITE),
                null,
                SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OVERWRITE_IF,
                EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE)
            ).use { file ->
                file.outputStream.use { output -> output.write(ByteArray(0)) }
            }
            runCatching {
                share.rm(smbPath(probePath))
            }.getOrElse { error ->
                throw IllegalStateException("远程回收目录写入探测清理失败：${error.message ?: error::class.java.simpleName}", error)
            }
        }
    }

    override suspend fun moveToTrash(path: String): Result<Unit> =
        moveToTrashTracked(path).map { Unit }

    override suspend fun moveToTrashTracked(path: String): Result<RemoteTrashMoveResult> {
        remoteSyncFilePathSafetyFailure<RemoteTrashMoveResult>(path)?.let { return it }
        return withShare { share ->
            moveToTrashInternal(share, normalizeRemotePath(path))
        }
    }

    override suspend fun restoreFromTrash(
        trashPath: String,
        destinationPath: String,
        conflictPolicy: TrashRestoreConflictPolicy
    ): Result<RemoteTrashRestoreResult> {
        remoteTrashFilePathSafetyFailure<RemoteTrashRestoreResult>(trashPath)?.let { return it }
        remoteSyncFilePathSafetyFailure<RemoteTrashRestoreResult>(destinationPath)?.let { return it }
        return withShare { share ->
            val normalizedTrashPath = normalizeRemotePath(trashPath)
            val normalizedDestinationPath = normalizeRemotePath(destinationPath)
            if (!share.fileExists(smbPath(normalizedTrashPath))) {
                error("远程回收文件不存在：$normalizedTrashPath")
            }
            ensureDirectoryInternal(share, normalizedDestinationPath.substringBeforeLast('/', "/"))
            val target = planRemoteTrashRestoreTarget(
                destinationPath = normalizedDestinationPath,
                conflictPolicy = conflictPolicy,
                exists = { candidate -> pathExists(share, candidate) }
            )
            if (target.status == TrashRestoreStatus.SKIPPED) {
                return@withShare RemoteTrashRestoreResult(
                    trashPath = normalizedTrashPath,
                    status = TrashRestoreStatus.SKIPPED
                )
            }
            val restoredPath = checkNotNull(target.path)
            val replaced = if (target.replaceExisting) {
                if (share.folderExists(smbPath(normalizedDestinationPath))) {
                    error("恢复目标是目录，不能覆盖：$normalizedDestinationPath")
                }
                moveToTrashInternal(share, normalizedDestinationPath)
            } else {
                null
            }
            try {
                renameFile(share, normalizedTrashPath, restoredPath)
            } catch (restoreError: Throwable) {
                if (replaced != null) {
                    runCatching {
                        if (pathExists(share, normalizedDestinationPath)) {
                            error("恢复失败后目标路径已被占用：$normalizedDestinationPath")
                        }
                        renameFile(share, replaced.trashPath, normalizedDestinationPath)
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
        return withShare { share ->
            val normalized = normalizeRemotePath(path)
            if (share.folderExists(smbPath(normalized))) {
                error("远程回收路径是目录，不能按文件清理：$normalized")
            }
            if (!share.fileExists(smbPath(normalized))) {
                error("远程回收文件不存在：$normalized")
            }
            expectation?.let { expected ->
                val parent = normalized.substringBeforeLast('/', "/")
                val fileName = normalized.substringAfterLast('/')
                val entry = share.list(smbPath(parent))
                    .firstOrNull { it.fileName == fileName }
                    ?: error("无法读取远程回收文件元数据：$normalized")
                trashFileIdentityError(
                    actualSize = entry.endOfFile,
                    actualModifiedAt = entry.changeTime.toEpochMillis(),
                    expectation = expected
                )?.let(::error)
            }
            share.rm(smbPath(normalized))
        }
    }

    override suspend fun delete(path: String): Result<Unit> {
        remoteSyncFilePathSafetyFailure<Unit>(path)?.let { return it }
        return withShare { share ->
            share.rm(smbPath(path))
        }
    }

    private suspend fun <T> withShare(block: (DiskShare) -> T): Result<T> = withContext(Dispatchers.IO) {
        runCatching {
            val shareName = account.share?.trim()?.ifBlank { null } ?: error("SMB 共享名不能为空")
            SMBClient().use { client ->
                client.connect(account.host, account.port).use { connection ->
                    val auth = AuthenticationContext(account.username, account.password.toCharArray(), account.domain)
                    val session = connection.authenticate(auth)
                    (session.connectShare(shareName) as DiskShare).use { share -> block(share) }
                }
            }
        }
    }

    private fun ensureDirectoryInternal(share: DiskShare, path: String) {
        val normalized = normalizeRemotePath(path)
        if (normalized == "/") return
        var current = ""
        normalized.trim('/').split('/').filter { it.isNotBlank() }.forEach { segment ->
            current = if (current.isBlank()) segment else "$current\\$segment"
            if (!share.folderExists(current)) share.mkdir(current)
        }
    }

    private fun moveToTrashInternal(share: DiskShare, path: String): RemoteTrashMoveResult {
        val normalized = normalizeRemotePath(path)
        if (share.folderExists(smbPath(normalized))) {
            error("远程回收源是目录，不能按文件回收：$normalized")
        }
        if (!share.fileExists(smbPath(normalized))) {
            error("远程回收源文件不存在：$normalized")
        }
        val trashDir = RemoteTrashPath.directoryForSource(normalized)
        ensureDirectoryInternal(share, trashDir)
        val targetPath = uniqueRemotePath(RemoteTrashPath.defaultPathForSource(normalized)) { candidate ->
            pathExists(share, candidate)
        }
        renameFile(share, normalized, targetPath)
        return RemoteTrashMoveResult(originalPath = normalized, trashPath = targetPath)
    }

    private fun renameFile(share: DiskShare, sourcePath: String, destinationPath: String) {
        share.openFile(
            smbPath(sourcePath),
            EnumSet.of(AccessMask.DELETE, AccessMask.GENERIC_READ, AccessMask.GENERIC_WRITE),
            null,
            SMB2ShareAccess.ALL,
            SMB2CreateDisposition.FILE_OPEN,
            EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE)
        ).use { file ->
            file.rename(smbPath(destinationPath), false)
        }
    }

    private fun pathExists(share: DiskShare, path: String): Boolean {
        val sharePath = smbPath(path)
        return share.fileExists(sharePath) || share.folderExists(sharePath)
    }

    private fun smbPath(path: String): String {
        requireSafeRemotePath(path)
        return normalizeRemotePath(path).trim('/').replace('/', '\\')
    }

    private companion object {
        const val DIRECTORY_ATTRIBUTE = 0x10L
    }
}
