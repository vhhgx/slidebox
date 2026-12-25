package com.local.slidebox

import com.local.slidebox.data.sync.SyncMode
import com.local.slidebox.data.sync.SyncOperation
import com.local.slidebox.data.sync.SyncOperationType
import com.local.slidebox.data.sync.SyncRemoteDirectoryPreflight
import com.local.slidebox.data.sync.SyncRule
import com.local.slidebox.data.sync.SyncRiskType
import com.local.slidebox.data.sync.SyncTargetType
import com.local.slidebox.data.sync.remote.RemoteFileClient
import com.local.slidebox.data.sync.remote.RemoteFileEntry
import com.local.slidebox.data.sync.remote.normalizeRemotePath
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncRemoteDirectoryPreflightTest {
    @Test
    fun availableRemoteDirectoryPassesPreflight() = runTest {
        val client = FakeDirectoryPreflightRemoteFileClient()

        val error = SyncRemoteDirectoryPreflight.verifyAvailable(client, rule(), "Home NAS")

        assertNull(error)
        assertEquals(listOf("/Camera"), client.ensuredDirectories)
    }

    @Test
    fun unavailableRemoteDirectoryReturnsPlanError() = runTest {
        val client = FakeDirectoryPreflightRemoteFileClient(failEnsure = true)

        val error = SyncRemoteDirectoryPreflight.verifyAvailable(client, rule(), "Home NAS")

        assertEquals(
            "Camera · Home NAS：/Camera：远程目录不可用：mkdir denied",
            error?.format()
        )
    }

    @Test
    fun uploadWriteDirectoryIsDerivedFromRemoteFileParent() {
        assertEquals(
            "/Camera",
            SyncRemoteDirectoryPreflight.writeDirectoryForRemoteFile("/Camera/a.jpg")
        )
        assertEquals(
            "/Camera/Trips",
            SyncRemoteDirectoryPreflight.writeDirectoryForRemoteFile("\\Camera\\Trips\\a.jpg")
        )
    }

    @Test
    fun requiredWriteDirectoriesAreDeduplicatedPerRuleAndDirectory() {
        val first = uploadOperation("/Camera/a.jpg")
        val second = uploadOperation("/Camera/b.jpg")

        val targets = SyncRemoteDirectoryPreflight.requiredWriteDirectories(listOf(first, second))

        assertEquals(1, targets.size)
        assertEquals("/Camera", targets.single().directoryPath)
    }

    @Test
    fun writableUploadDirectoryPassesAndCleansProbeFile() = runTest {
        val client = FakeDirectoryPreflightRemoteFileClient()

        val error = SyncRemoteDirectoryPreflight.verifyWritable(client, SyncRemoteDirectoryPreflight.requiredWriteDirectories(listOf(uploadOperation("/Camera/a.jpg"))).single())

        assertNull(error)
        assertEquals(listOf("/Camera"), client.ensuredDirectories)
        assertEquals(emptyMap<String, ByteArray>(), client.files)
    }

    @Test
    fun cancellationWhileProbeWriteIsReturningStillDeletesOnlyThatProbe() = runTest {
        val written = CompletableDeferred<Unit>()
        val response = CompletableDeferred<Unit>()
        val client = FakeDirectoryPreflightRemoteFileClient(afterWrite = {
            written.complete(Unit)
            response.await()
        })
        val existing = "/Camera/already-there.jpg"
        client.files[existing] = byteArrayOf(7)
        val target = SyncRemoteDirectoryPreflight.requiredWriteDirectories(
            listOf(uploadOperation("/Camera/a.jpg"))
        ).single()
        var continued = false
        val preview = launch {
            SyncRemoteDirectoryPreflight.verifyWritable(client, target)
            continued = true
        }
        written.await()
        assertEquals(2, client.files.size)
        preview.cancel()
        response.complete(Unit)
        preview.join()

        assertTrue(preview.isCancelled)
        assertTrue(!continued)
        assertEquals(setOf(existing), client.files.keys)
    }

    @Test
    fun uploadDirectoryCreateFailureIsReportedAsPlanError() = runTest {
        val client = FakeDirectoryPreflightRemoteFileClient(failEnsure = true)

        val error = SyncRemoteDirectoryPreflight.verifyWritable(client, SyncRemoteDirectoryPreflight.requiredWriteDirectories(listOf(uploadOperation("/Camera/a.jpg"))).single())

        assertEquals(
            "Camera · Home NAS：/Camera：上传：远程上传目录不可创建：mkdir denied",
            error?.format()
        )
    }

    @Test
    fun uploadDirectoryWriteFailureIsReportedAsPlanError() = runTest {
        val client = FakeDirectoryPreflightRemoteFileClient(failUpload = true)

        val error = SyncRemoteDirectoryPreflight.verifyWritable(client, SyncRemoteDirectoryPreflight.requiredWriteDirectories(listOf(uploadOperation("/Camera/a.jpg"))).single())

        assertEquals(
            "Camera · Home NAS：/Camera：上传：远程上传目录不可写：write denied",
            error?.format()
        )
    }

    @Test
    fun uploadDirectoryCleanupFailureIsReportedAsPlanError() = runTest {
        val client = FakeDirectoryPreflightRemoteFileClient(failDelete = true)

        val error = SyncRemoteDirectoryPreflight.verifyWritable(client, SyncRemoteDirectoryPreflight.requiredWriteDirectories(listOf(uploadOperation("/Camera/a.jpg"))).single())

        assertEquals(
            "Camera · Home NAS：/Camera：上传：远程上传目录写入探测清理失败：delete denied",
            error?.format()
        )
    }

    private fun rule() = SyncRule(
        id = "rule-1",
        accountId = "account-1",
        targetId = "album:camera",
        targetType = SyncTargetType.ALBUM,
        targetName = "Camera",
        albumId = "album-camera",
        localRelativePath = "DCIM/Camera/",
        localTreeUri = null,
        remotePath = "/Camera",
        mode = SyncMode.TWO_WAY,
        enabled = true,
        lastSyncAt = null
    )

    private fun uploadOperation(destinationPath: String) = SyncOperation(
        type = SyncOperationType.UPLOAD_LOCAL_TO_REMOTE,
        riskType = SyncRiskType.COPY,
        ruleId = "rule-1",
        accountId = "account-1",
        accountName = "Home NAS",
        targetId = "album:camera",
        targetName = "Camera",
        sourcePath = "a.jpg",
        destinationPath = destinationPath,
        displayName = "a.jpg",
        size = 10L
    )
}

private class FakeDirectoryPreflightRemoteFileClient(
    private val failEnsure: Boolean = false,
    private val failUpload: Boolean = false,
    private val failDelete: Boolean = false,
    private val afterWrite: suspend () -> Unit = {}
) : RemoteFileClient {
    val ensuredDirectories = mutableListOf<String>()
    val files = mutableMapOf<String, ByteArray>()

    override suspend fun testConnection(): Result<Unit> = Result.success(Unit)

    override suspend fun listFiles(path: String): Result<List<RemoteFileEntry>> = Result.success(emptyList())

    override suspend fun upload(path: String, input: InputStream, size: Long): Result<Unit> = runCatching {
        if (failUpload) error("write denied")
        files[normalizeRemotePath(path)] = input.readBytes()
        afterWrite()
    }

    override suspend fun download(path: String): Result<InputStream> = Result.success(ByteArrayInputStream(ByteArray(0)))

    override suspend fun ensureDirectory(path: String): Result<Unit> = runCatching {
        if (failEnsure) error("mkdir denied")
        ensuredDirectories += normalizeRemotePath(path)
    }

    override suspend fun moveToTrash(path: String): Result<Unit> = Result.success(Unit)

    override suspend fun delete(path: String): Result<Unit> = runCatching {
        if (failDelete) error("delete denied")
        files.remove(normalizeRemotePath(path)) ?: error("missing")
    }
}
