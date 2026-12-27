package com.local.slidebox.data.sync.remote

import com.local.slidebox.data.sync.RemoteTrashPath
import com.local.slidebox.data.sync.SyncContentHasher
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
import java.io.OutputStream
import java.util.UUID

class FtpRemoteFileClient(
    private val account: SyncAccount
) : RemoteFileClient {
    override suspend fun testConnection(): Result<Unit> = withClient { }

    override suspend fun listFiles(path: String): Result<List<RemoteFileEntry>> {
        remotePathSafetyFailure<List<RemoteFileEntry>>(path)?.let { return it }
        return withClient(path) { client ->
            val base = normalizeRemotePath(path)
            checkedList(client, base).filterNot { it.name == "." || it.name == ".." }.map { file ->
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

    override suspend fun fileEntry(path: String) =
        fileEntries(listOf(path)).map { it.singleOrNull() }

    override suspend fun fileEntries(paths: List<String>): Result<List<RemoteFileEntry>> {
        paths.forEach { remoteSyncFilePathSafetyFailure<List<RemoteFileEntry>>(it)?.let { failure -> return failure } }
        return withClient(*paths.toTypedArray()) { client ->
            val parents = hashMapOf<String, Map<String, FTPFile>>()
            paths.mapNotNull { path ->
                val normalized = normalizeRemotePath(path)
                val name = normalized.substringAfterLast('/')
                val file = exactFile(client, normalized) {
                    // Servers without MLST need at most one listing per relevant directory.
                    val parent = normalized.substringBeforeLast('/').ifBlank { "/" }
                    parents.getOrPut(parent) { directoryEntries(client, parent) }[name]
                }
                file?.let { RemoteFileEntry(normalized, name, it.isDirectory, it.size, it.timestamp?.timeInMillis ?: 0L) }
            }
        }
    }

    override suspend fun upload(path: String, input: InputStream, size: Long) =
        uploadChecked(path, input, size, null)

    override suspend fun uploadReplacing(expected: RemoteFileEntry, input: InputStream, size: Long) =
        uploadChecked(expected.path, input, size, expected)

    private suspend fun uploadChecked(path: String, input: InputStream, size: Long, expected: RemoteFileEntry?): Result<Unit> {
        remoteSyncFilePathSafetyFailure<Unit>(path)?.let { return it }
        val target = normalizeRemotePath(path)
        val parent = target.substringBeforeLast('/', "/").ifBlank { "/" }
        return withClient(path) { client ->
            ensureDirectoryInternal(client, parent)
            stagedUpload(target, size, expected,
                stat = { candidate ->
                    entryForPath(client, candidate)?.let {
                        RemoteFileEntry(candidate, it.name, it.isDirectory, it.size, it.timestamp?.timeInMillis ?: 0L)
                    }
                },
                write = { check(client.storeFile(it, input)) { "FTP 上传失败" } },
                rename = { from, to -> renameFile(client, from, to, "FTP 提交文件失败") },
                remove = { client.deleteFile(it) }
            )
        }
    }

    private fun fileHash(client: FTPClient, path: String): String {
        val input = client.retrieveFileStream(path) ?: error("无法校验远程文件")
        val hash = input.use(SyncContentHasher::sha256)
        check(client.completePendingCommand()) { "FTP 文件读取不完整" }
        return hash
    }

    override suspend fun download(path: String): Result<InputStream> = download(path) { it }

    override suspend fun download(path: String, monitor: (OutputStream) -> OutputStream): Result<InputStream> {
        remoteSyncFilePathSafetyFailure<InputStream>(path)?.let { return it }
        return withClient(path) { client ->
            val temp = createRemoteDownloadTempFile()
            try {
                temp.outputStream().use { output ->
                    if (!client.retrieveFile(normalizeRemotePath(path), monitor(output))) {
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
        return withClient(path) { client ->
            ensureDirectoryInternal(client, normalizeRemotePath(path))
        }
    }

    override suspend fun probeTrashDirectory(path: String): Result<Unit> {
        remotePathSafetyFailure<Unit>(path)?.let { return it }
        val normalized = normalizeRemotePath(path)
        if (!RemoteTrashPath.isTrashPath(normalized)) {
            return Result.failure(IllegalArgumentException("远程回收目录必须位于 .slidebox_trash：$normalized"))
        }
        return withClient(path) { client ->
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
        return withClient(path) { client ->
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
        return withClient(trashPath, destinationPath) { client ->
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
        return withClient(path) { client ->
            val normalized = normalizeRemotePath(path)
            val entry = entryForPath(client, normalized)
                ?: error("远程回收文件不存在：$normalized")
            if (entry.isDirectory) {
                error("远程回收路径是目录，不能按文件清理：$normalized")
            }
            expectation?.let { expected ->
                expected.verifyHash { fileHash(client, normalized) }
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
        return withClient(path) { client ->
            if (!client.deleteFile(normalizeRemotePath(path))) error(client.replyString.ifBlank { "FTP 删除失败" })
        }
    }

    private suspend fun <T> withClient(vararg paths: String, block: (FTPClient) -> T): Result<T> = withContext(Dispatchers.IO) {
        runCatching {
            val client = FTPClient()
            // Commons Net defaults to Latin-1. Negotiate UTF-8 when the server advertises
            // it, and never let an unrepresentable path silently become a different name.
            client.setAutodetectUTF8(true)
            client.connectTimeout = 15_000
            client.defaultTimeout = 30_000
            client.setDataTimeout(java.time.Duration.ofSeconds(45))
            try {
                client.connect(account.host, account.port)
                if (!client.login(account.username, account.password)) error(client.replyString.ifBlank { "FTP 登录失败" })
                if (paths.isNotEmpty()) {
                    val encoder = charset(client.controlEncoding).newEncoder()
                    require(paths.all { encoder.canEncode(it) }) { "FTP 服务器不支持此目录或文件名，请启用 UTF-8" }
                }
                client.enterLocalPassiveMode()
                check(client.setFileType(FTP.BINARY_FILE_TYPE)) { "无法启用二进制传输" }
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
                if (!client.makeDirectory(current)) {
                    val reason = client.replyString
                    // Another independent upload may have just created this directory.
                    if (!client.changeWorkingDirectory(current)) error(reason.ifBlank { "FTP 创建目录失败：$current" })
                }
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
        val sourceSize = source.size
        val hash = fileHash(client, normalized)
        val trashDir = RemoteTrashPath.directoryForSource(normalized)
        ensureDirectoryInternal(client, trashDir)
        val target = uniqueRemotePath(RemoteTrashPath.defaultPathForSource(normalized)) { candidate ->
            entryForPath(client, candidate) != null
        }
        renameFile(client, normalized, target, "FTP 移入回收目录失败")
        return RemoteTrashMoveResult(originalPath = normalized, trashPath = target, size = sourceSize, hash = hash)
    }

    private fun renameFile(client: FTPClient, sourcePath: String, destinationPath: String, fallbackMessage: String) {
        if (!client.rename(normalizeRemotePath(sourcePath), normalizeRemotePath(destinationPath))) {
            error(client.replyString.ifBlank { fallbackMessage })
        }
    }

    private fun directoryEntries(client: FTPClient, parent: String): Map<String, FTPFile> {
        // A missing archive subdirectory is safe only if a readable ancestor confirms it.
        var current = parent
        while (!client.changeWorkingDirectory(current)) {
            check(current != "/") { "FTP 目标目录不可访问" }
            val child = current.substringAfterLast('/')
            current = current.substringBeforeLast('/').ifBlank { "/" }
            if (client.changeWorkingDirectory(current)) {
                check(checkedList(client, current).none { it.name == child }) { "FTP 目标目录不可访问" }
                return emptyMap()
            }
        }
        return checkedList(client, parent).associateBy { it.name }
    }

    private fun checkedList(client: FTPClient, directory: String): Array<FTPFile> {
        // MLSD and MLST expose the same UTC timestamp. LIST often loses the seconds
        // and would make the exact pre-replacement version comparison fail.
        if (client.hasFeature("MLST")) {
            val detailed = client.mlistDir(directory)
            if (client.replyCode in 200..299) return detailed
            check(client.replyCode in setOf(500, 501, 502, 504)) { "FTP 目录查询失败 (${client.replyCode})" }
        }
        val entries = client.listFiles(directory)
        check(client.replyCode in 200..299) { "FTP 目录读取失败：$directory (${client.replyCode})" }
        return entries
    }

    private fun entryForPath(client: FTPClient, path: String): FTPFile? {
        val normalized = normalizeRemotePath(path)
        if (normalized == "/" || normalized.endsWith('/')) return null
        val parent = normalized.substringBeforeLast('/', "/").ifBlank { "/" }
        val fileName = normalized.substringAfterLast('/')
        return exactFile(client, normalized) {
            checkedList(client, parent).firstOrNull { it.name == fileName }
        }
    }

    private fun exactFile(client: FTPClient, path: String, fallback: () -> FTPFile?): FTPFile? {
        if (!client.hasFeature("MLST")) return fallback()
        val entry = client.mlistFile(path)
        if (entry == null) {
            // 550 can mean "not found" or "permission denied". Confirm against a readable parent.
            check(client.replyCode in setOf(500, 501, 502, 504, 550)) { "FTP 文件查询失败 (${client.replyCode})" }
            return fallback()
        }
        val name = path.substringAfterLast('/')
        check(entry.name == path || entry.name == name) { "FTP 返回的文件名与目标不一致" }
        return entry.apply { this.name = name }
    }
}
