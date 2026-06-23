package com.local.slidebox.data.sync.remote

import com.local.slidebox.data.sync.SyncAccount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import java.io.InputStream

class FtpRemoteFileClient(
    private val account: SyncAccount
) : RemoteFileClient {
    override suspend fun testConnection(): Result<Unit> = withClient { }

    override suspend fun listFiles(path: String): Result<List<RemoteFileEntry>> = withClient { client ->
        val base = normalizeRemotePath(path)
        client.listFiles(base).map { file ->
            RemoteFileEntry(
                path = childRemotePath(base, file.name),
                name = file.name,
                isDirectory = file.isDirectory,
                size = file.size,
                modifiedAt = file.timestamp?.timeInMillis ?: 0L
            )
        }
    }

    override suspend fun upload(path: String, input: InputStream, size: Long): Result<Unit> = withClient { client ->
        val normalized = normalizeRemotePath(path)
        ensureDirectoryInternal(client, normalized.substringBeforeLast('/', "/"))
        if (!client.storeFile(normalized, input)) error(client.replyString.ifBlank { "FTP 上传失败" })
    }

    override suspend fun download(path: String): Result<InputStream> = withClient { client ->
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

    override suspend fun ensureDirectory(path: String): Result<Unit> = withClient { client ->
        ensureDirectoryInternal(client, normalizeRemotePath(path))
    }

    override suspend fun moveToTrash(path: String): Result<Unit> = withClient { client ->
        val normalized = normalizeRemotePath(path)
        val parent = normalized.substringBeforeLast('/', "/")
        val trashDir = childRemotePath(parent, ".slidebox_trash")
        ensureDirectoryInternal(client, trashDir)
        val target = uniqueRemotePath(childRemotePath(trashDir, normalized.substringAfterLast('/'))) { candidate ->
            client.listFiles(candidate).isNotEmpty()
        }
        if (!client.rename(normalized, target)) error(client.replyString.ifBlank { "FTP 移入回收目录失败" })
    }

    override suspend fun delete(path: String): Result<Unit> = withClient { client ->
        if (!client.deleteFile(normalizeRemotePath(path))) error(client.replyString.ifBlank { "FTP 删除失败" })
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
}
