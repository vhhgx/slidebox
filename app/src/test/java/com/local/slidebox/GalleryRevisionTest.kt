package com.local.slidebox

import com.local.slidebox.data.sync.*
import com.local.slidebox.ui.screen.rangeSelection
import org.junit.Assert.*
import org.junit.Test

class GalleryRevisionTest {
    @Test fun dragAcrossPageAndBackPreservesOlderSelection() {
        val ids = (1L..260L).toList()
        val previous = setOf(5L, 121L)
        assertEquals(previous + (119L..126L).toList(), rangeSelection(previous, ids, 118, 125))
        assertEquals(previous + 119L, rangeSelection(previous, ids, 118, 118))
        assertEquals(setOf(5L), rangeSelection(previous, ids, 120, 110))
        assertEquals(previous, rangeSelection(previous, ids, 120, -1))
    }

    @Test fun existingCopyIsNotAnUploadAndStillRequiresConfirmation() {
        val rule = SyncRule("r", "a", "t", SyncTargetType.ALBUM, "Shots",
            "Pictures/Shots/", "Pictures/Shots/", null, "/Shots",
            SyncMode.PHONE_TO_REMOTE_MOVE, enabled = true, lastSyncAt = null)
        val checked = SyncOperation("verify", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE, SyncRiskType.COPY,
            "r", "a", "Home", "t", "Shots", "a.png", "/Shots/a.png", "a.png", 128,
            matchingRemoteHash = "verified", destinationSize = 128)
        val trash = SyncPlanSafety.localTrashOperationsAfterAllUploads(mapOf("r" to listOf(checked)), mapOf("r" to rule)).single()
        assertNull(trash.matchingRemoteHash)
        assertEquals(setOf("verify"), trash.prerequisiteOperationIds)
        val plan = SyncExecutionPlan(operations = listOf(checked, trash))
        assertTrue(plan.needsDecision())
        assertEquals(1, plan.summary.localTrash)
        assertEquals(0, plan.summary.uploads)
        assertFalse(checked.transfer)
        assertNotEquals(SyncPlanFingerprint.from(plan),
            SyncPlanFingerprint.from(plan.copy(operations = listOf(checked.copy(matchingRemoteHash = "changed"), trash))))
    }
}
