package com.local.slidebox

import com.local.slidebox.data.sync.*
import org.junit.Assert.*
import org.junit.Test

class OneWayDestinationsTest {
    private val rule = SyncRule("r", "a", "t", SyncTargetType.ALBUM, "壁纸", "1",
        "Pictures/Wall/", null, "/wall", SyncMode.PHONE_TO_REMOTE_BACKUP, enabled = true, lastSyncAt = null)
    private val source = SourceFile("path/a.jpg", 18, 1_760_000_000_000)
    private val prior = SourceFile("JPG/a.jpg", 3, 1_740_000_000_000)
    private val conflicts = mutableListOf<SyncConflictItem>()
    private val skipped = mutableListOf<SyncSkipItem>()

    private fun planner(policy: SyncConflictPolicy, r: SyncRule = rule) =
        OneWayDestinations(r, mapOf(prior.key to prior),
            mapOf(SyncConflictSelection.key(r.id, source.key) to policy), "qa", conflicts, skipped)

    @Test fun destinationWinsAndSkipDoNotScheduleAnyCopy() {
        for (policy in listOf(SyncConflictPolicy.SKIP, SyncConflictPolicy.PREFER_REMOTE)) {
            assertNull(planner(policy).allocate(source, prior.key))
            assertEquals(policy, conflicts.last().policy)
            assertEquals(source.key, skipped.last().path)
        }
    }

    @Test fun flattenedArchivesHaveIndependentUniqueSpareNames() {
        val p = planner(SyncConflictPolicy.KEEP_BOTH)
        val a = p.allocate(source, prior.key)!!
        val b = p.allocate(source.copy(key = "b/a.jpg"), prior.key)!!
        assertEquals(3, setOf(prior.key, a.path, b.path).size)
        assertNull(a.replaced)
        assertNull(b.replaced)
        assertEquals(source.key, a.conflict)
    }

    @Test fun exactLookupProbesOnlyTheSpareNamesNeededForKeepBoth() = kotlinx.coroutines.test.runTest {
        val move = rule.copy(mode = SyncMode.PHONE_TO_REMOTE_MOVE)
        val planner = planner(SyncConflictPolicy.KEEP_BOTH, move)
        val probed = mutableListOf<String>()
        val first = planner.allocateUpload(source, prior.key) { probed += it; it.endsWith("a_1.jpg") }
        val second = planner.allocateUpload(source, prior.key) { probed += it; false }
        assertEquals(listOf("JPG/a_1.jpg", "JPG/a_2.jpg", "JPG/a_3.jpg"), probed)
        assertEquals("JPG/a_2.jpg", first?.path)
        assertEquals("JPG/a_3.jpg", second?.path)
        assertNull(first?.replaced)
    }

    @Test fun uploadCanOnlyReplaceAPreexistingDestinationOnce() {
        val p = planner(SyncConflictPolicy.PREFER_LOCAL)
        val upload = p.allocate(source, prior.key)!!
        assertEquals(prior, upload.replaced)
        assertEquals(prior.key, upload.path)
        val second = p.allocate(source.copy(key = "b/a.jpg"), prior.key)!!
        assertNotEquals(prior.key, second.path)
        assertNull(second.replaced)
    }

    private val download = SyncOperation(type = SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL,
        riskType = SyncRiskType.COPY, ruleId = "r", accountId = "a", targetId = "t", targetName = "现场",
        displayName = "a.jpg", size = source.size, sourcePath = "/remote/a.jpg", destinationPath = "a (2).jpg",
        conflictPath = source.key, replacedAlbumKey = prior.key)
    private val trash = download.copy(id = "trash", type = SyncOperationType.TRASH_LOCAL, riskType = SyncRiskType.CONFLICT,
        sourcePath = prior.key, destinationPath = null, prerequisiteOperationIds = setOf(download.id))

    @Test fun albumReplacementNeedsADistinctDownloadForThatExactOldTarget() {
        val inbound = rule.copy(mode = SyncMode.REMOTE_TO_PHONE_BACKUP)
        val dest = planner(SyncConflictPolicy.PREFER_REMOTE, inbound).allocate(source, prior.key)!!
        assertNotEquals(prior.key, dest.path)
        assertEquals(prior, dest.replaced)
        fun check(d: SyncOperation, t: SyncOperation = trash, mode: SyncMode = inbound.mode) =
            SyncBackupPolicy.destructiveOperationErrors(SyncExecutionPlan(listOf(d, t),
                ruleModesById = mapOf("r" to mode))).size
        assertEquals(0, check(download))
        assertEquals(1, check(download.copy(accountId = "other")))
        assertEquals(1, check(download.copy(destinationPath = prior.key)))
        assertEquals(1, check(download.copy(replacedAlbumKey = null)))
        assertEquals(1, check(download, trash.copy(prerequisiteOperationIds = emptySet())))
        assertEquals(1, check(download, trash.copy(type = SyncOperationType.TRASH_REMOTE)))
        assertEquals(1, check(download, mode = SyncMode.PHONE_TO_REMOTE_BACKUP))
    }

    @Test fun parallelTransfersStopAtOverwriteAndPrerequisiteBarriers() {
        val copies = List(8) { download.copy(id = "$it", destinationPath = "photo-$it", replacedAlbumKey = null) }.toMutableList()
        copies[3] = copies[3].copy(destinationSize = 1)
        copies[6] = copies[6].copy(prerequisiteOperationIds = setOf("1"))
        val batches = independentTransfers(copies, false).toList()
        assertEquals(copies, batches.flatten())
        assertEquals(listOf(3, 1, 2, 1, 1), batches.map { it.size })
        assertTrue(independentTransfers(copies, true).all { it.size == 1 })
        copies[2] = copies[2].copy(destinationPath = "PHOTO-0")
        assertEquals(listOf(2, 1, 1, 2, 1, 1), independentTransfers(copies, false).map { it.size }.toList())
    }
}
