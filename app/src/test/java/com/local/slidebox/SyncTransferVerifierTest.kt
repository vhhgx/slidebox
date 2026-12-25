package com.local.slidebox

import com.local.slidebox.data.sync.MoveContentCheck
import com.local.slidebox.data.sync.MoveRemoteFile
import com.local.slidebox.data.sync.SyncTransferVerifier
import com.local.slidebox.data.sync.requestVerifiedMoveTrash
import com.local.slidebox.data.sync.remote.RemoteFileClient
import com.local.slidebox.data.sync.remote.RemoteFileEntry
import com.local.slidebox.data.sync.remote.childRemotePath
import com.local.slidebox.data.sync.remote.normalizeRemotePath
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncTransferVerifierTest {
    @Test
    fun moveUsesExactLookupAndChecksTheReturnedPathBeforeReading() = runTest {
        val original = byteArrayOf(1, 2, 3)
        val target = "/Album/a.jpg"
        val backing = FakeRemoteFileClient().apply { put(target, original) }
        val lookups = mutableListOf<String>()
        val downloads = mutableListOf<String>()
        var returnedPath = target
        val client = object : RemoteFileClient by backing {
            override suspend fun listFiles(path: String): Result<List<RemoteFileEntry>> =
                error("An exact lookup must not require directory enumeration")

            override suspend fun fileEntry(path: String): Result<RemoteFileEntry?> {
                lookups += path
                return Result.success(RemoteFileEntry(returnedPath, "a.jpg", false, 3L, 1L))
            }

            override suspend fun download(path: String): Result<InputStream> {
                downloads += path
                return backing.download(path)
            }
        }
        val check = MoveContentCheck(listOf(MoveRemoteFile(client, target)), 3L) { original.inputStream() }
        assertTrue(check.verifiedHash() != null)
        returnedPath = "/Other/a.jpg"
        assertTrue(check.verifiedHash() == null)
        assertEquals(listOf(target, target), lookups)
        assertEquals(listOf(target), downloads)
    }

    @Test
    fun equalSizeReplacementAfterUploadDoesNotRequestOriginalTrash() = runTest {
        val client = FakeRemoteFileClient()
        val original = byteArrayOf(1, 2, 3)
        val path = "/Album/a.jpg"
        client.upload(path, original.inputStream(), 3L).getOrThrow()
        client.put(path, byteArrayOf(1, 2, 4))
        assertTrue(SyncTransferVerifier.remoteFileMatches(client, path, 3L))

        val rejected = mutableListOf<String>()
        requestVerifiedMoveTrash(
            candidates = listOf(path),
            checkFor = { MoveContentCheck(listOf(MoveRemoteFile(client, it)), 3L) { original.inputStream() } },
            onRejected = { rejected += it }
        ) { throw AssertionError("Corrupt copy must not trigger a trash request") }

        assertEquals(listOf(path), rejected)
    }

    @Test
    fun onlyOriginalsMatchingEveryDestinationReachTrashRequest() = runTest {
        val first = FakeRemoteFileClient()
        val second = FakeRemoteFileClient()
        val original = byteArrayOf(1, 2, 3)
        val paths = listOf("/Album/a.jpg", "/Album/b.jpg", "/Album/c.jpg")
        paths.forEach { path ->
            first.put(path, original)
            second.put(path, original)
        }
        second.put(paths[1], byteArrayOf(3, 2, 1))
        val requests = mutableListOf<Set<String>>()
        val rejected = mutableListOf<String>()
        requestVerifiedMoveTrash(
            candidates = paths,
            checkFor = { path ->
                MoveContentCheck(listOf(MoveRemoteFile(first, path), MoveRemoteFile(second, path)), 3L) {
                    if (path == paths[2]) null else original.inputStream()
                }
            },
            onRejected = { rejected += it }
        ) { requests += it.keys }

        assertEquals(listOf(setOf(paths[0])), requests)
        assertEquals(paths.drop(1), rejected)
    }

    @Test
    fun unreadableOrTruncatedCopiesDoNotRequestOriginalTrash() = runTest {
        val client = FakeRemoteFileClient()
        val paths = listOf("/Album/unreadable.jpg", "/Album/short.jpg")
        paths.forEach { client.put(it, ByteArray(3)) }
        val broken = object : RemoteFileClient by client {
            override suspend fun download(path: String): Result<InputStream> =
                if (path == paths.first()) Result.failure(java.io.IOException("offline"))
                else Result.success(ByteArray(2).inputStream())
        }
        val rejected = mutableListOf<String>()
        requestVerifiedMoveTrash(
            candidates = paths,
            checkFor = { path ->
                MoveContentCheck(listOf(MoveRemoteFile(broken, path)), 3L) { ByteArray(2).inputStream() }
            },
            onRejected = { rejected += it }
        ) { throw AssertionError("Unverified data must not trigger a trash request") }

        assertEquals(paths, rejected)
    }

    @Test
    fun cancellationDuringVerificationDoesNotRequestTrashForVerifiedItems() = runTest {
        val client = FakeRemoteFileClient()
        val bytes = ByteArray(2 * DEFAULT_BUFFER_SIZE + 1) { it.toByte() }
        val path = "/Album/a.jpg"
        client.put(path, bytes)
        var cancelled = false
        requestVerifiedMoveTrash(
            candidates = listOf(path),
            cancelled = { cancelled },
            checkFor = {
                MoveContentCheck(listOf(MoveRemoteFile(client, it)), bytes.size.toLong()) {
                    cancelled = true
                    bytes.inputStream()
                }
            },
            onRejected = { throw AssertionError("Identical content should match") }
        ) { throw AssertionError("Cancelled move must not trigger a trash request") }
        assertTrue(cancelled)
    }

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
