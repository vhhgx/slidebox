package com.local.slidebox

import com.local.slidebox.data.sync.SyncRemoteFileScanner
import com.local.slidebox.data.sync.SyncRemoteScanProgress
import com.local.slidebox.data.sync.remote.RemoteFileClient
import com.local.slidebox.data.sync.remote.RemoteFileEntry
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncRemoteFileScannerTest {
    @Test
    fun listsNestedFilesUnderRoot() = runTest {
        val client = FakeScannerRemoteFileClient(
            mapOf(
                "/Camera" to listOf(directory("/Camera/Trips")),
                "/Camera/Trips" to listOf(file("/Camera/Trips/a.jpg"))
            )
        )

        val files = SyncRemoteFileScanner.listFiles(client, "/Camera").getOrThrow()

        assertEquals(listOf("/Camera/Trips/a.jpg"), files.map { it.path })
        assertEquals(listOf("/Camera", "/Camera/Trips"), client.listCalls)
    }

    @Test
    fun skipsOutOfRootAndTrashEntries() = runTest {
        val client = FakeScannerRemoteFileClient(
            mapOf(
                "/Camera" to listOf(
                    file("/Camera/a.jpg"),
                    file("/Camera/../Outside/b.jpg"),
                    file("/Camera/.slidebox_trash/c.jpg"),
                    directory("/Camera/.slidebox_trash"),
                    directory("/CameraBackup")
                ),
                "/Camera/.slidebox_trash" to listOf(file("/Camera/.slidebox_trash/d.jpg")),
                "/CameraBackup" to listOf(file("/CameraBackup/e.jpg"))
            )
        )

        val files = SyncRemoteFileScanner.listFiles(client, "/Camera").getOrThrow()

        assertEquals(listOf("/Camera/a.jpg"), files.map { it.path })
        assertEquals(listOf("/Camera"), client.listCalls)
    }

    @Test
    fun skipsFileEntryThatPointsToScanRootItself() = runTest {
        val client = FakeScannerRemoteFileClient(
            mapOf(
                "/Camera" to listOf(
                    file("/Camera"),
                    file("/Camera/a.jpg")
                )
            )
        )

        val files = SyncRemoteFileScanner.listFiles(client, "/Camera").getOrThrow()

        assertEquals(listOf("/Camera/a.jpg"), files.map { it.path })
    }

    @Test
    fun doesNotRecurseForeverWhenDirectoryPointsToItself() = runTest {
        val client = FakeScannerRemoteFileClient(
            mapOf(
                "/Camera" to listOf(directory("/Camera/Loop"), file("/Camera/a.jpg")),
                "/Camera/Loop" to listOf(directory("/Camera/Loop"), file("/Camera/Loop/b.jpg"))
            )
        )

        val files = SyncRemoteFileScanner.listFiles(client, "/Camera").getOrThrow()

        assertEquals(listOf("/Camera/Loop/b.jpg", "/Camera/a.jpg"), files.map { it.path })
        assertEquals(listOf("/Camera", "/Camera/Loop"), client.listCalls)
    }

    @Test
    fun propagatesListFailure() = runTest {
        val client = FakeScannerRemoteFileClient(
            entriesByPath = mapOf("/Camera" to listOf(directory("/Camera/Broken"))),
            failedPaths = setOf("/Camera/Broken")
        )

        val result = SyncRemoteFileScanner.listFiles(client, "/Camera")

        assertTrue(result.isFailure)
        assertEquals("list failed: /Camera/Broken", result.exceptionOrNull()?.message)
    }

    @Test
    fun reportsDirectoryAndFileScanProgress() = runTest {
        val client = FakeScannerRemoteFileClient(
            mapOf(
                "/Camera" to listOf(directory("/Camera/Trips"), file("/Camera/a.jpg")),
                "/Camera/Trips" to listOf(file("/Camera/Trips/b.jpg"))
            )
        )
        val progress = mutableListOf<SyncRemoteScanProgress>()

        SyncRemoteFileScanner.listFiles(client, "/Camera") { progress += it }.getOrThrow()

        assertEquals(1, progress.first().visitedDirectories)
        assertEquals(0, progress.first().discoveredFiles)
        assertEquals(2, progress.maxOf { it.discoveredFiles })
        assertTrue(progress.any { it.currentPath == "/Camera/Trips/b.jpg" })
    }

    private fun file(path: String) = RemoteFileEntry(
        path = path,
        name = path.substringAfterLast('/'),
        isDirectory = false,
        size = 10L,
        modifiedAt = 1L
    )

    private fun directory(path: String) = RemoteFileEntry(
        path = path,
        name = path.substringAfterLast('/'),
        isDirectory = true,
        size = 0L,
        modifiedAt = 1L
    )
}

private class FakeScannerRemoteFileClient(
    private val entriesByPath: Map<String, List<RemoteFileEntry>>,
    private val failedPaths: Set<String> = emptySet()
) : RemoteFileClient {
    val listCalls = mutableListOf<String>()

    override suspend fun testConnection(): Result<Unit> = Result.success(Unit)

    override suspend fun listFiles(path: String): Result<List<RemoteFileEntry>> {
        listCalls += path
        return if (path in failedPaths) {
            Result.failure(IllegalStateException("list failed: $path"))
        } else {
            Result.success(entriesByPath[path].orEmpty())
        }
    }

    override suspend fun upload(path: String, input: InputStream, size: Long): Result<Unit> = Result.success(Unit)

    override suspend fun download(path: String): Result<InputStream> =
        Result.success(ByteArrayInputStream(ByteArray(0)))

    override suspend fun ensureDirectory(path: String): Result<Unit> = Result.success(Unit)

    override suspend fun moveToTrash(path: String): Result<Unit> = Result.success(Unit)

    override suspend fun delete(path: String): Result<Unit> = Result.success(Unit)
}
