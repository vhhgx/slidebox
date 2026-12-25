package com.local.slidebox

import com.local.slidebox.data.sync.*
import com.local.slidebox.data.sync.remote.*
import org.junit.Assert.*
import org.junit.Test

class SyncIntegrityRegressionTest {
    @Test fun uploadedFilesHaveTwoIndependentClocks() {
        val local = 1700003600000L
        val remote = 1700000000000L
        fun decide(l: Long, r: Long, oldL: Long?, oldR: Long?) =
            SyncChangePlanner.decide(SyncTargetType.ALBUM, 100, l, 100, r, oldL?.let { 100L }, oldL, oldR)
        assertEquals(SyncChangeDecision.UPLOAD_LOCAL, decide(local, remote, null, null))
        assertEquals(SyncChangeDecision.NONE, decide(local, remote, local, remote))
        assertEquals(SyncChangeDecision.UPLOAD_LOCAL, decide(local + 1, remote, local, remote))
        assertEquals(SyncChangeDecision.DOWNLOAD_CONFLICT_COPY, decide(local, remote, local, null))
    }

    @Test fun changedOrUnknownVersionCannotPropagateDelete() {
        assertFalse(SyncPairing.unchanged(10, 50, 10, null))
        assertFalse(SyncPairing.unchanged(10, 0, 10, 0))
        assertFalse(SyncPairing.unchanged(10, 51, 10, 50))
        assertFalse(SyncPairing.unchanged(11, 50, 10, 50))
        assertTrue(SyncPairing.unchanged(10, 50, 10, 50))
    }

    private fun file(path: String, size: Long = 10) = RemoteFileEntry(path, path.substringAfterLast('/'), false, size, 50)

    @Test fun albumMappingSurvivesNestedDuplicatesAndRescan() {
        val files = listOf(file("/a/sub/a.jpg"), file("/a/other/a.jpg"), file("/a/a.jpg"))
        val initial = SyncPairing.remoteByLocalKey("/a", true, files, emptySet(), emptyMap())
        assertEquals(setOf("a.jpg", "a_1.jpg", "a_2.jpg"), initial.keys)
        assertEquals("/a/a.jpg", initial.getValue("a.jpg").path)
        val previous = initial.entries.associate { it.value.path to it.key }
        assertEquals(initial, SyncPairing.remoteByLocalKey("/a", true, files.reversed(), initial.keys, previous))
    }

    @Test fun sameLengthReplacementFailsPurge() {
        val ready = SyncTrashFileExpectation(1024, hash = "original")
        assertTrue(runCatching { ready.verifyHash { "different" } }.isFailure)
    }

    @Test fun failedUploadsNeverDestroyPreviousTarget() {
        val old = file("/a.jpg")
        for (scenario in listOf("existing", "truncated", "interrupted", "rename", "ok")) {
            val files = mutableMapOf(old.path to old)
            val outcome = runCatching {
                stagedUpload(old.path, 15, if (scenario == "existing") null else old,
                    stat = files::get,
                    write = {
                        files[it] = file(it, if (scenario == "truncated") 11 else 15)
                        if (scenario == "interrupted") error("disconnect")
                    },
                    rename = { from, to ->
                        if (scenario == "rename" && from.endsWith(".tmp")) error("rename failed")
                        files[to] = files.remove(from)!!.copy(path = to, name = to.substringAfterLast('/'))
                    },
                    remove = { files.remove(it) })
            }
            assertEquals(scenario, scenario == "ok", outcome.isSuccess)
            assertEquals(mapOf(old.path to if (scenario == "ok") file(old.path, 15) else old), files)
        }
    }
}
