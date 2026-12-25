package com.local.slidebox

import androidx.test.platform.app.InstrumentationRegistry
import com.local.slidebox.data.sync.SyncAccount
import com.local.slidebox.data.sync.SyncRemoteFileScanner
import com.local.slidebox.data.sync.SyncTransferVerifier
import com.local.slidebox.data.sync.SyncProtocol
import com.local.slidebox.data.sync.TrashRestoreConflictPolicy
import com.local.slidebox.data.sync.remote.RemoteClientFactory
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Run only on the QA emulator with -e slideboxLocalFixtures true and loopback test servers.
 * All contents are generated in a unique test folder. Never opens a saved user account.
 */
class RemoteFixtureTest {
    @Before fun requireLocalFixtures() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("slideboxLocalFixtures") == "true")
        check(InstrumentationRegistry.getInstrumentation().targetContext.packageName.endsWith(".qa"))
    }

    @Test fun smbRoundTrip() {
        roundTrip(SyncProtocol.SMB, 18710)
        val fixture = InstrumentationRegistry.getArguments().getString("slideboxSmbSample") ?: return
        // An opt-in, pre-seeded loopback folder for measuring per-file checks in a large directory.
        val folder = "/Incoming/load-${UUID.fromString(fixture)}"
        runBlocking {
            val client = RemoteClientFactory().create(SyncAccount("fixture", "QA", SyncProtocol.SMB,
                "127.0.0.1", 18710, "Demo", null, "qa", "qa", "/", 1, 1))
            val files = client.listFiles(folder).getOrThrow()
            check(files.size >= 7_000)
            val bytes = ByteArray(512 * 1024) { (it % 247).toByte() }
            val times = (1..5).map {
                val path = "$folder/测试_${UUID.randomUUID()}.jpg"
                val start = System.nanoTime()
                client.upload(path, bytes.inputStream(), bytes.size.toLong()).getOrThrow()
                assertTrue(SyncTransferVerifier.remoteFileMatches(client, path, bytes.size.toLong()))
                val elapsed = (System.nanoTime() - start) / 1_000_000
                assertArrayEquals(bytes, client.download(path).getOrThrow().use { it.readBytes() })
                client.delete(path).getOrThrow()
                elapsed
            }
            android.util.Log.i("SlideboxSmbSample", "files=${files.size}, ms=$times, median=${times.sorted()[2]}")
        }
    }
    @Test fun ftpRoundTrip() = roundTrip(SyncProtocol.FTP, 18720)
    @Test fun davRoundTrip() = roundTrip(SyncProtocol.WEBDAV, 18694)

    private fun roundTrip(protocol: SyncProtocol, port: Int) = runBlocking {
        val host = if (protocol == SyncProtocol.WEBDAV) "http://127.0.0.1:$port" else "127.0.0.1"
        val account = SyncAccount("fixture", "QA", protocol, host, port, if (protocol == SyncProtocol.SMB) "Demo" else null,
            null, "qa", "qa", "/", 1, 1)
        val client = RemoteClientFactory().create(account)
        val root = "/Incoming/run-${UUID.randomUUID()}"
        val folder = "$root/中文 目录"
        val path = "$folder/照片 1.jpg"
        val original = ByteArray(66005) { (it % 251).toByte() }
        val replacement = original.copyOf(60123)
        client.testConnection().getOrThrow()
        client.ensureDirectory(folder).getOrThrow()
        val found = client.listFiles(root).getOrThrow()
        assertTrue("Unexpected directory names for $protocol: $found", found.any { it.path == folder && it.isDirectory })
        client.upload(path, original.inputStream(), original.size.toLong()).getOrThrow()
        suspend fun checkContents(expected: ByteArray) {
            val matches = SyncRemoteFileScanner.destinations(client, folder, listOf(
                path, "$folder/missing.jpg", "$folder/new-folder/${UUID.randomUUID()}.jpg"))
            assertEquals(listOf(path), matches.map { it.path })
            assertTrue(SyncTransferVerifier.remoteFileMatches(client, path, expected.size.toLong()))
            assertFalse(SyncTransferVerifier.remoteFileMatches(client, path, expected.size + 1L))
            assertFalse(SyncTransferVerifier.remoteFileMatches(client, "$folder/不存在.jpg", expected.size.toLong()))
            val names = client.listFiles(folder).getOrThrow().filterNot { it.isDirectory }
            assertEquals(listOf(path), names.map { it.path })
            assertEquals(expected.size.toLong(), names.single().size)
            assertArrayEquals(expected, client.download(path).getOrThrow().use { it.readBytes() })
        }
        checkContents(original)
        assertTrue(client.upload(path, replacement.inputStream(), replacement.size.toLong()).isFailure)
        checkContents(original)
        val before = client.listFiles(folder).getOrThrow().single()
        assertEquals(before, client.fileEntry(path).getOrThrow())
        client.uploadReplacing(before, replacement.inputStream(), replacement.size.toLong()).getOrThrow()
        checkContents(replacement)
        val moved = client.moveToTrashTracked(path).getOrThrow()
        assertTrue(SyncRemoteFileScanner.listFiles(client, folder).getOrThrow().isEmpty())
        val restored = client.restoreFromTrash(moved.trashPath, path, TrashRestoreConflictPolicy.KEEP_BOTH).getOrThrow()
        assertEquals(path, restored.restoredPath)
        checkContents(replacement)
    }
}
