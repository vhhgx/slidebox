package com.local.slidebox.data.sync.remote

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.share.DiskShare
import com.local.slidebox.data.sync.SyncAccount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.EnumSet

class SmbRemoteFileClient(
    private val account: SyncAccount
) : RemoteFileClient {
    override suspend fun testConnection(): Result<Unit> = withShare { }

    override suspend fun listFiles(path: String): Result<List<RemoteFileEntry>> = withShare { share ->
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

    override suspend fun upload(path: String, input: InputStream, size: Long): Result<Unit> = withShare { share ->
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

    override suspend fun download(path: String): Result<InputStream> = withShare { share ->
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

    override suspend fun ensureDirectory(path: String): Result<Unit> = withShare { share ->
        ensureDirectoryInternal(share, path)
    }

    override suspend fun moveToTrash(path: String): Result<Unit> = withShare { share ->
        val normalized = normalizeRemotePath(path)
        val parent = normalized.substringBeforeLast('/', "/")
        val trashDir = childRemotePath(parent, ".slidebox_trash")
        ensureDirectoryInternal(share, trashDir)
        val targetPath = uniqueRemotePath(childRemotePath(trashDir, normalized.substringAfterLast('/'))) { candidate ->
            share.fileExists(smbPath(candidate))
        }
        val target = smbPath(targetPath)
        share.openFile(
            smbPath(normalized),
            EnumSet.of(AccessMask.DELETE, AccessMask.GENERIC_READ, AccessMask.GENERIC_WRITE),
            null,
            SMB2ShareAccess.ALL,
            SMB2CreateDisposition.FILE_OPEN,
            EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE)
        ).use { file ->
            file.rename(target, false)
        }
    }

    override suspend fun delete(path: String): Result<Unit> = withShare { share ->
        share.rm(smbPath(path))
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

    private fun smbPath(path: String): String = normalizeRemotePath(path).trim('/').replace('/', '\\')

    private companion object {
        const val DIRECTORY_ATTRIBUTE = 0x10L
    }
}
