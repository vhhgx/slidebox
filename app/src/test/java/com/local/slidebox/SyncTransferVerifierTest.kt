package com.local.slidebox

import com.local.slidebox.data.sync.SyncTransferVerifier
import com.local.slidebox.data.sync.remote.RemoteFileClient
import com.local.slidebox.data.sync.remote.RemoteFileEntry
import com.local.slidebox.data.sync.remote.childRemotePath
import com.local.slidebox.data.sync.remote.normalizeRemotePath
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncTransferVerifierTest {
    @Test
    fun remoteFileMatchesRequiresExpectedSize() = runTest {
        val client = FakeRemoteFileClient()
        client.put("/Album/a.jpg", ByteArray(12))

        assertTrue(SyncTransferVerifier.remoteFileMatches(client, "/Album/a.jpg", 12L))
        assertFalse(SyncTransferVerifier.remoteFileMatches(client, "/Album/a.jpg", 13L))
        assertFalse(SyncTransferVerifier.remoteFileMatches(client, "/Album/missing.jpg", 12L))
    }

    @Test
    fun remoteFileMatchesAcceptsBackslashEntryPath() = runTest {
        val client = FakeRemoteFileClient()
        client.put("/Album/nested/a.jpg", ByteArray(12), entryPath = "\\Album\\nested\\a.jpg")

        assertTrue(SyncTransferVerifier.remoteFileMatches(client, "/Album/nested/a.jpg", 12L))
    }

    @Test
    fun remoteFileMatchesRejectsSameNameWhenEntryPathIsDifferentDirectory() = runTest {
        val client = FakeRemoteFileClient()
        client.put("/Album/a.jpg", ByteArray(12), entryPath = "/Other/a.jpg")

        assertFalse(SyncTransferVerifier.remoteFileMatches(client, "/Album/a.jpg", 12L))
    }

    @Test
    fun remoteFileMatchesRejectsMatchingNameWhenEntryPathIsDifferentFile() = runTest {
        val client = FakeRemoteFileClient()
        client.put("/Album/a.jpg", ByteArray(12), entryPath = "/Album/b.jpg")

        assertFalse(SyncTransferVerifier.remoteFileMatches(client, "/Album/a.jpg", 12L))
    }

    @Test
    fun remoteFileMatchesRejectsUnsafePathBeforeListingRemoteDirectory() = runTest {
        val client = FakeRemoteFileClient()
        client.put("/Outside/a.jpg", ByteArray(12))

        assertFalse(SyncTransferVerifier.remoteFileMatches(client, "/Album/../Outside/a.jpg", 12L))
        assertFalse(SyncTransferVerifier.remoteFileMatches(client, "/Album/a.jpg", -1L))
        assertTrue(client.listCalls.isEmpty())
    }

    @Test
    fun remoteFileMatchesRejectsPathWithoutFileNameBeforeListingRemoteDirectory() = runTest {
        val client = FakeRemoteFileClient()
        client.put("/Album/a.jpg", ByteArray(12))

        assertFalse(SyncTransferVerifier.remoteFileMatches(client, "/Album/", 12L))
        assertFalse(SyncTransferVerifier.remoteFileMatches(client, "/", 12L))
        assertTrue(client.listCalls.isEmpty())
    }

    @Test
    fun remoteFileMatchesRejectsTrashPathEvenWhenFileExists() = runTest {
        val client = FakeRemoteFileClient()
        client.put("/Album/.slidebox_trash/a.jpg", ByteArray(12))

        assertFalse(SyncTransferVerifier.remoteFileMatches(client, "/Album/.slidebox_trash/a.jpg", 12L))
        assertTrue(client.listCalls.isEmpty())
    }

    @Test
    fun remoteFileMatchesIgnoresUnsafeOrTrashEntriesReturnedByServer() = runTest {
        val client = FakeRemoteFileClient()
        client.put("/Album/a.jpg", ByteArray(12), entryPath = "/Album/../Outside/a.jpg")
        client.put("/Album/b.jpg", ByteArray(12), entryPath = "/Album/.slidebox_trash/b.jpg")

        assertFalse(SyncTransferVerifier.remoteFileMatches(client, "/Album/a.jpg", 12L))
        assertFalse(SyncTransferVerifier.remoteFileMatches(client, "/Album/b.jpg", 12L))
    }

    @Test
    fun remoteFileMatchesIgnoresEntriesWithoutFilePathEvenWhenNameMatches() = runTest {
        val client = FakeRemoteFileClient()
        client.put("/Album/a.jpg", ByteArray(12), entryPath = "/Album/")

        assertFalse(SyncTransferVerifier.remoteFileMatches(client, "/Album/a.jpg", 12L))
    }

    @Test
    fun remoteFileMatchesIgnoresBlankEntryPathAtRootEvenWhenNameMatches() = runTest {
        val client = FakeRemoteFileClient()
        client.put("/a.jpg", ByteArray(12), entryPath = "")

        assertFalse(SyncTransferVerifier.remoteFileMatches(client, "/a.jpg", 12L))
    }

    @Test
    fun failedRemoteTrashKeepsSourceFile() = runTest {
        val client = FakeRemoteFileClient(failMoveToTrash = true)
        client.put("/Album/a.jpg", ByteArray(8))

        val result = client.moveToTrash("/Album/a.jpg")

        assertTrue(result.isFailure)
        assertTrue(SyncTransferVerifier.remoteFileMatches(client, "/Album/a.jpg", 8L))
        assertFalse(SyncTransferVerifier.remoteFileMatches(client, "/Album/.slidebox_trash/a.jpg", 8L))
    }
}

private class FakeRemoteFileClient(
    private val failMoveToTrash: Boolean = false
) : RemoteFileClient {
    private val files = linkedMapOf<String, ByteArray>()
    private val entryPaths = mutableMapOf<String, String>()
    val listCalls = mutableListOf<String>()

    fun put(path: String, bytes: ByteArray, entryPath: String = normalizeRemotePath(path)) {
        val normalized = normalizeRemotePath(path)
        files[normalized] = bytes
        entryPaths[normalized] = entryPath
    }

    override suspend fun testConnection(): Result<Unit> = Result.success(Unit)

    override suspend fun listFiles(path: String): Result<List<RemoteFileEntry>> {
        listCalls += path
        return Result.success(
            files
                .filterKeys { it.substringBeforeLast('/', "/") == normalizeRemotePath(path).trimEnd('/').ifBlank { "/" } }
                .map { (filePath, bytes) ->
                    RemoteFileEntry(
                        path = entryPaths[filePath] ?: filePath,
                        name = filePath.substringAfterLast('/'),
                        isDirectory = false,
                        size = bytes.size.toLong(),
                        modifiedAt = 1L
                    )
                }
        )
    }

    override suspend fun upload(path: String, input: InputStream, size: Long): Result<Unit> = runCatching {
        files[normalizeRemotePath(path)] = input.readBytes()
    }

    override suspend fun download(path: String): Result<InputStream> = runCatching {
        ByteArrayInputStream(files[normalizeRemotePath(path)] ?: error("missing"))
    }

    override suspend fun ensureDirectory(path: String): Result<Unit> = Result.success(Unit)

    override suspend fun moveToTrash(path: String): Result<Unit> = runCatching {
        if (failMoveToTrash) error("trash failed")
        val normalized = normalizeRemotePath(path)
        val bytes = files[normalized] ?: error("missing")
        val parent = normalized.substringBeforeLast('/', "/")
        val trashPath = childRemotePath(childRemotePath(parent, ".slidebox_trash"), normalized.substringAfterLast('/'))
        files[trashPath] = bytes
        files.remove(normalized)
    }

    override suspend fun delete(path: String): Result<Unit> = runCatching {
        files.remove(normalizeRemotePath(path)) ?: error("missing")
    }
}
