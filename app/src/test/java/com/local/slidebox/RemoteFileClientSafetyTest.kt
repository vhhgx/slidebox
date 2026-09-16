package com.local.slidebox

import com.local.slidebox.data.sync.SyncAccount
import com.local.slidebox.data.sync.SyncProtocol
import com.local.slidebox.data.sync.TrashRestoreConflictPolicy
import com.local.slidebox.data.sync.remote.FtpRemoteFileClient
import com.local.slidebox.data.sync.remote.RemoteFileClient
import com.local.slidebox.data.sync.remote.RemoteFileEntry
import com.local.slidebox.data.sync.remote.SmbRemoteFileClient
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteFileClientSafetyTest {
    @Test
    fun ftpClientRejectsTrashFileOperationsBeforeConnecting() = runTest {
        assertTrashFileOperationsFailBeforeIo(FtpRemoteFileClient(account(SyncProtocol.FTP)))
    }

    @Test
    fun smbClientRejectsTrashFileOperationsBeforeConnecting() = runTest {
        assertTrashFileOperationsFailBeforeIo(SmbRemoteFileClient(account(SyncProtocol.SMB)))
    }

    @Test
    fun trashDirectoryProbeRejectsNonTrashDirectoriesBeforeConnecting() = runTest {
        assertIllegalArgumentFailure(FtpRemoteFileClient(account(SyncProtocol.FTP)).probeTrashDirectory("/Album"))
        assertIllegalArgumentFailure(SmbRemoteFileClient(account(SyncProtocol.SMB)).probeTrashDirectory("/Album"))
    }

    @Test
    fun defaultTrashDirectoryProbeFailsWhenClientDoesNotImplementWritableProbe() = runTest {
        val result = MinimalRemoteFileClient().probeTrashDirectory("/Album/.slidebox_trash")

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is UnsupportedOperationException)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("写入探针未实现"))
    }

    @Test
    fun defaultTrackedTrashOperationsFailAsUnsupportedAfterPathValidation() = runTest {
        val client = MinimalRemoteFileClient()

        assertUnsupported(client.moveToTrashTracked("/Album/a.jpg"))
        assertUnsupported(
            client.restoreFromTrash(
                "/Album/.slidebox_trash/a.jpg",
                "/Album/a.jpg",
                TrashRestoreConflictPolicy.KEEP_BOTH
            )
        )
        assertUnsupported(client.purgeTrash("/Album/.slidebox_trash/a.jpg"))
    }

    private suspend fun assertTrashFileOperationsFailBeforeIo(client: RemoteFileClient) {
        val path = "/Album/.slidebox_trash/a.jpg"

        assertIllegalArgumentFailure(client.upload(path, ByteArrayInputStream(byteArrayOf(1)), 1L))
        assertIllegalArgumentFailure(client.download(path))
        assertIllegalArgumentFailure(client.moveToTrash(path))
        assertIllegalArgumentFailure(client.moveToTrashTracked(path))
        assertIllegalArgumentFailure(client.delete(path))
        assertIllegalArgumentFailure(
            client.restoreFromTrash(
                "/Album/a.jpg",
                "/Album/restored.jpg",
                TrashRestoreConflictPolicy.KEEP_BOTH
            )
        )
        assertIllegalArgumentFailure(
            client.restoreFromTrash(
                path,
                "/Album/.slidebox_trash/restored.jpg",
                TrashRestoreConflictPolicy.KEEP_BOTH
            )
        )
        assertIllegalArgumentFailure(client.purgeTrash("/Album/a.jpg"))
    }

    private fun assertIllegalArgumentFailure(result: Result<*>) {
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains(".slidebox_trash"))
    }

    private fun assertUnsupported(result: Result<*>) {
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is UnsupportedOperationException)
    }

    private fun account(protocol: SyncProtocol) = SyncAccount(
        id = "account-1",
        name = "Test",
        protocol = protocol,
        host = "127.0.0.1",
        port = if (protocol == SyncProtocol.FTP) 21 else 445,
        share = "share",
        domain = null,
        username = "user",
        password = "password",
        defaultRemoteRoot = null,
        createdAt = 1L,
        updatedAt = 1L
    )
}

private class MinimalRemoteFileClient : RemoteFileClient {
    override suspend fun testConnection(): Result<Unit> = Result.success(Unit)

    override suspend fun listFiles(path: String): Result<List<RemoteFileEntry>> = Result.success(emptyList())

    override suspend fun upload(path: String, input: InputStream, size: Long): Result<Unit> = Result.success(Unit)

    override suspend fun download(path: String): Result<InputStream> = Result.success(ByteArrayInputStream(ByteArray(0)))

    override suspend fun ensureDirectory(path: String): Result<Unit> = Result.success(Unit)

    override suspend fun moveToTrash(path: String): Result<Unit> = Result.success(Unit)

    override suspend fun delete(path: String): Result<Unit> = Result.success(Unit)
}
