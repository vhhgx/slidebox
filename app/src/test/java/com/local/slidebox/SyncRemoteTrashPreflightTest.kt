package com.local.slidebox

import com.local.slidebox.data.sync.RemoteTrashPreflightTarget
import com.local.slidebox.data.sync.SyncOperation
import com.local.slidebox.data.sync.SyncOperationType
import com.local.slidebox.data.sync.SyncRemoteTrashPreflight
import com.local.slidebox.data.sync.SyncRiskType
import com.local.slidebox.data.sync.remote.RemoteFileClient
import com.local.slidebox.data.sync.remote.RemoteFileEntry
import com.local.slidebox.data.sync.remote.childRemotePath
import com.local.slidebox.data.sync.remote.normalizeRemotePath
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncRemoteTrashPreflightTest {
    @Test
    fun trashDirectoryIsDerivedFromRemoteSourceParent() {
        assertEquals(
            "/Camera/.slidebox_trash",
            SyncRemoteTrashPreflight.trashDirectoryForRemoteSource("/Camera/a.jpg")
        )
        assertEquals(
            "/Camera/Trips/.slidebox_trash",
            SyncRemoteTrashPreflight.trashDirectoryForRemoteSource("\\Camera\\Trips\\a.jpg")
        )
    }

    @Test
    fun requiredTrashDirectoriesAreDeduplicatedPerRuleAndDirectory() {
        val first = operation("/Camera/a.jpg")
        val second = operation("/Camera/b.jpg")

        val targets = SyncRemoteTrashPreflight.requiredTrashDirectories(listOf(first, second))

        assertEquals(1, targets.size)
        assertEquals("/Camera/.slidebox_trash", targets.single().directoryPath)
    }

    @Test
    fun writableTrashDirectoryPassesAndCleansProbeFile() = runTest {
        val client = FakeTrashPreflightRemoteFileClient()

        val error = SyncRemoteTrashPreflight.verifyWritable(client, target("/Camera/.slidebox_trash"))

        assertNull(error)
        assertEquals(listOf("/Camera/.slidebox_trash"), client.ensuredDirectories)
        assertTrue(client.files.isEmpty())
    }

    @Test
    fun createFailureIsReportedAsPlanError() = runTest {
        val client = FakeTrashPreflightRemoteFileClient(failEnsure = true)

        val error = SyncRemoteTrashPreflight.verifyWritable(client, target("/Camera/.slidebox_trash"))

        assertEquals(
            "Camera · Home NAS：/Camera/.slidebox_trash：远程回收：远程回收目录不可创建：mkdir denied",
            error?.format()
        )
    }

    @Test
    fun uploadFailureIsReportedAsPlanError() = runTest {
        val client = FakeTrashPreflightRemoteFileClient(failUpload = true)

        val error = SyncRemoteTrashPreflight.verifyWritable(client, target("/Camera/.slidebox_trash"))

        assertEquals(
            "Camera · Home NAS：/Camera/.slidebox_trash：远程回收：远程回收目录不可写：write denied",
            error?.format()
        )
    }

    @Test
    fun cleanupFailureIsReportedAsPlanError() = runTest {
        val client = FakeTrashPreflightRemoteFileClient(failDelete = true)

        val error = SyncRemoteTrashPreflight.verifyWritable(client, target("/Camera/.slidebox_trash"))

        assertEquals(
            "Camera · Home NAS：/Camera/.slidebox_trash：远程回收：远程回收目录写入探测清理失败：delete denied",
            error?.format()
        )
    }

    private fun target(directoryPath: String) = RemoteTrashPreflightTarget(
        directoryPath = directoryPath,
        accountId = "account-1",
        accountName = "Home NAS",
        targetId = "album:camera",
        targetName = "Camera",
        ruleId = "rule-1"
    )

    private fun operation(sourcePath: String) = SyncOperation(
        type = SyncOperationType.TRASH_REMOTE,
        riskType = SyncRiskType.SOURCE_TRASH,
        ruleId = "rule-1",
        accountId = "account-1",
        accountName = "Home NAS",
        targetId = "album:camera",
        targetName = "Camera",
        sourcePath = sourcePath,
        destinationPath = null,
        displayName = sourcePath.substringAfterLast('/'),
        size = 10L
    )
}

private class FakeTrashPreflightRemoteFileClient(
    private val failEnsure: Boolean = false,
    private val failUpload: Boolean = false,
    private val failDelete: Boolean = false
) : RemoteFileClient {
    val ensuredDirectories = mutableListOf<String>()
    val files = mutableMapOf<String, ByteArray>()

    override suspend fun testConnection(): Result<Unit> = Result.success(Unit)

    override suspend fun listFiles(path: String): Result<List<RemoteFileEntry>> = Result.success(emptyList())

    override suspend fun upload(path: String, input: InputStream, size: Long): Result<Unit> = runCatching {
        if (failUpload) error("write denied")
        files[normalizeRemotePath(path)] = input.readBytes()
    }

    override suspend fun download(path: String): Result<InputStream> = runCatching {
        ByteArrayInputStream(files[normalizeRemotePath(path)] ?: error("missing"))
    }

    override suspend fun ensureDirectory(path: String): Result<Unit> = runCatching {
        if (failEnsure) error("mkdir denied")
        ensuredDirectories += normalizeRemotePath(path)
    }

    override suspend fun probeTrashDirectory(path: String): Result<Unit> = runCatching {
        val normalized = normalizeRemotePath(path)
        if (failUpload) error("远程回收目录不可写：write denied")
        val probePath = childRemotePath(normalized, ".slidebox_probe.tmp")
        files[probePath] = ByteArray(0)
        if (failDelete) error("远程回收目录写入探测清理失败：delete denied")
        files.remove(probePath) ?: error("missing probe")
    }

    override suspend fun moveToTrash(path: String): Result<Unit> = Result.success(Unit)

    override suspend fun delete(path: String): Result<Unit> = runCatching {
        if (failDelete) error("delete denied")
        files.remove(normalizeRemotePath(path)) ?: error("missing")
    }
}
