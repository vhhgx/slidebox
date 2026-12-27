package com.local.slidebox.data.sync.remote

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.share.DiskShare
import com.local.slidebox.data.sync.RemoteTrashPath
import com.local.slidebox.data.sync.SyncContentHasher
import com.local.slidebox.data.sync.SyncAccount
import com.local.slidebox.data.sync.SyncTrashFileExpectation
import com.local.slidebox.data.sync.TrashRestoreConflictPolicy
import com.local.slidebox.data.sync.TrashRestoreStatus
import com.local.slidebox.data.sync.trashFileIdentityError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream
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
                error("远程目录不存在或无法访问：$path")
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

    override suspend fun fileEntry(path: String): Result<RemoteFileEntry?> {
        remoteSyncFilePathSafetyFailure<RemoteFileEntry?>(path)?.let { return it }
        return withShare { share -> lookup(share, normalizeRemotePath(path)) }
    }

    override suspend fun fileEntries(paths: List<String>): Result<List<RemoteFileEntry>> {
        paths.forEach { remoteSyncFilePathSafetyFailure<List<RemoteFileEntry>>(it)?.let { failure -> return failure } }
        // One authenticated share per batch, even for a large camera roll. Archive subdirectories
        // may not have been created yet. Do not turn access or transport errors into missing files.
        return withShare { share ->
            val parents = hashMapOf<String, Boolean>()
            paths.mapNotNull { path ->
                val normalized = normalizeRemotePath(path)
                val parent = smbPath(normalized.substringBeforeLast('/'))
                if (parent.isNotEmpty() && !parents.getOrPut(parent) { share.folderExists(parent) }) null
                else lookup(share, normalized)
            }
        }
    }

    private fun lookup(share: DiskShare, path: String): RemoteFileEntry? {
        val parent = path.substringBeforeLast('/').ifBlank { "/" }
        val name = path.substringAfterLast('/')
        // SMB QUERY_DIRECTORY accepts a search pattern. Use a literal name and still verify the
        // spelling returned by the server, including on case-insensitive shares.
        require(name.isNotBlank() && name.none { it in "*?<>\"" }) { "SMB 文件名不能包含通配符" }
        val matches = share.list(smbPath(parent), name)
        if (matches.isEmpty()) return null
        val file = matches.singleOrNull { it.fileName == name }
            ?: error("SMB 返回的文件名与目标不一致，请检查大小写或重名文件")
        return RemoteFileEntry(path, file.fileName, file.fileAttributes and DIRECTORY_ATTRIBUTE != 0L,
            file.endOfFile, file.changeTime.toEpochMillis())
    }

    override suspend fun upload(path: String, input: InputStream, size: Long) =
        uploadChecked(path, input, size, null)

    override suspend fun uploadReplacing(expected: RemoteFileEntry, input: InputStream, size: Long) =
        uploadChecked(expected.path, input, size, expected)

    private suspend fun uploadChecked(path: String, input: InputStream, size: Long, expected: RemoteFileEntry?): Result<Unit> {
        remoteSyncFilePathSafetyFailure<Unit>(path)?.let { return it }
        val target = normalizeRemotePath(path)
        val parent = target.substringBeforeLast('/', "/").ifBlank { "/" }
        return withShare { share ->
            ensureDirectoryInternal(share, parent)
            stagedUpload(target, size, expected,
                stat = { candidate -> lookup(share, candidate) },
                write = { temp ->
                    share.openFile(smbPath(temp), EnumSet.of(AccessMask.GENERIC_WRITE), null,
                        SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_CREATE,
                        EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE)).use { file ->
                        file.outputStream.use { input.copyTo(it) }
                    }
                },
                rename = { from, to -> renameFile(share, from, to) },
                remove = { if (share.fileExists(smbPath(it))) share.rm(smbPath(it)) }
            )
        }
    }

    private fun fileHash(share: DiskShare, path: String): String =
        share.openFile(smbPath(path), EnumSet.of(AccessMask.GENERIC_READ), null,
            SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN,
            EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE)).use { file ->
            file.inputStream.use(SyncContentHasher::sha256)
        }

    override suspend fun download(path: String): Result<InputStream> = download(path) { it }

    override suspend fun download(path: String, monitor: (OutputStream) -> OutputStream): Result<InputStream> {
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
                    temp.outputStream().use { output -> file.inputStream.use { it.copyTo(monitor(output)) } }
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
                replacedTrashPath = replaced?.trashPath,
                replacement = replaced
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
                expected.verifyHash { fileHash(share, normalized) }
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
            if (!share.folderExists(current)) {
                try {
                    share.mkdir(current)
                } catch (error: com.hierynomus.mssmb2.SMBApiException) {
                    // A second upload can have created this same archive subdirectory.
                    if (error.status != com.hierynomus.mserref.NtStatus.STATUS_OBJECT_NAME_COLLISION ||
                        !share.folderExists(current)) throw error
                }
            }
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
        val sourceSize = share.getFileInformation(smbPath(normalized)).standardInformation.endOfFile
        val hash = fileHash(share, normalized)
        val trashDir = RemoteTrashPath.directoryForSource(normalized)
        ensureDirectoryInternal(share, trashDir)
        val targetPath = uniqueRemotePath(RemoteTrashPath.defaultPathForSource(normalized)) { candidate ->
            pathExists(share, candidate)
        }
        renameFile(share, normalized, targetPath)
        return RemoteTrashMoveResult(originalPath = normalized, trashPath = targetPath, size = sourceSize, hash = hash)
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
