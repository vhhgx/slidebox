package com.local.slidebox

import com.local.slidebox.data.sync.*
import com.local.slidebox.ui.screen.reviewedPhotoMoves
import org.junit.Assert.*
import org.junit.Test

class ReviewedAlbumTest {
    private val batch = ReviewedAlbum(mapOf("a.png" to 41L, "b.png" to 42L))
    private val rule = SyncRule("r", "a", "t", SyncTargetType.ALBUM, "Screenshots",
        "Pictures/Screenshots/", "Pictures/Screenshots/", null, "/Screenshots",
        SyncMode.PHONE_TO_REMOTE_MOVE, enabled = true, lastSyncAt = null)
    private val copy = SyncOperation(
        "u", SyncOperationType.UPLOAD_LOCAL_TO_REMOTE, SyncRiskType.COPY,
        rule.id, rule.accountId, "Home", rule.targetId, rule.targetName, "a.png", "/Screenshots/a.png",
        "a.png", 123, 42
    )
    private val trash = copy.copy(id = "x", type = SyncOperationType.TRASH_LOCAL,
        riskType = SyncRiskType.SOURCE_TRASH, destinationPath = null, prerequisiteOperationIds = setOf(copy.id))
    private val plan = SyncExecutionPlan(operations = listOf(copy, trash),
        reviewedAlbums = mapOf(rule.id to batch), protectedItemCountsByRule = mapOf(rule.id to 2))

    @Test fun manualMoveStaysExplicitAndBackupNeverAllowsRemoval() {
        val movement = rule.forManualSync()
        assertEquals(SyncMode.PHONE_TO_REMOTE_MOVE, movement.mode)
        assertFalse(movement.options.batch)
        val backup = movement.copy(mode = SyncMode.PHONE_TO_REMOTE_BACKUP).forManualSync()
        assertEquals(SyncMode.PHONE_TO_REMOTE_BACKUP, backup.mode)
        assertEquals(RuleFrequency.MANUAL, backup.options.frequency)
        assertFalse(backup.options.instant)
        assertFalse(backup.options.batch)
        assertEquals(SyncMode.PHONE_TO_REMOTE_MOVE, rule.mode)
        val regular = plan.copy(operations = listOf(copy))
        assertTrue(regular.needsDecision())
        assertTrue(regular.canReuseUploads(listOf(backup)))
        assertFalse(plan.canReuseUploads(listOf(backup)))
        assertFalse(regular.canReuseUploads(listOf(rule)))
        assertFalse(regular.copy(operations = listOf(copy.copy(destinationSize = 10))).canReuseUploads(listOf(backup)))
        assertFalse(regular.copy(operations = listOf(copy.copy(type = SyncOperationType.WRITE_SNAPSHOT,
            riskType = SyncRiskType.SNAPSHOT))).needsDecision())
    }

    @Test fun onlyUnrelatedAdditionsCanBeSetAside() {
        assertTrue(batch.matches(mapOf("b.png" to 42L, "c.png" to 43L, "a.png" to 41L)))
        assertFalse(batch.matches(mapOf("b.png" to 42L)))
        assertFalse(batch.matches(mapOf("a.png" to 43L, "b.png" to 42L)))
        assertFalse(batch.matches(mapOf("b.png" to 41L, "a.png" to 42L)))
    }

    @Test fun previewBindsTheWholeOriginalScopeIncludingFilteredOutRows() {
        val before = SyncPlanFingerprint.from(plan)
        val after = plan.copy(deferredPhotos = 3,
            reviewedAlbums = mapOf(rule.id to ReviewedAlbum(mapOf("b.png" to 42L, "a.png" to 41L))))
        assertEquals(before, SyncPlanFingerprint.from(after))
        assertNotEquals(before, SyncPlanFingerprint.from(plan.copy(
            reviewedAlbums = mapOf(rule.id to ReviewedAlbum(mapOf("a.png" to 41L, "b.png" to 100L))))))
        assertNotEquals(before, SyncPlanFingerprint.from(plan.copy(reviewedAlbums = emptyMap())))
        assertEquals(batch, SyncPreviewBuilder.fromPlan(listOf(rule), plan).reviewedAlbums[rule.id])
    }

    @Test fun manualPhotoMoveCoversOnlyPairedNewUploadsFromThatExactAlbum() {
        assertTrue(plan.matchesPhotoMove(rule))
        assertTrue(plan.needsDecision())
        assertTrue(SyncDeletionGuard.evaluate(plan, SyncSafetySettings.DEFAULT).requiresConfirmation)
        assertFalse(plan.matchesPhotoMove(rule.copy(mode = SyncMode.TWO_WAY)))
        assertFalse(plan.matchesPhotoMove(rule.copy(targetType = SyncTargetType.LOCAL_DIRECTORY)))
        assertFalse(plan.matchesPhotoMove(rule.copy(accountId = "other")))
        assertFalse(plan.copy(reviewedAlbums = emptyMap()).matchesPhotoMove(rule))
        for (changed in listOf(
            listOf(copy), listOf(trash), listOf(copy, trash.copy(type = SyncOperationType.TRASH_REMOTE)),
            listOf(copy, trash.copy(sourceModifiedAt = 11)), listOf(copy, trash.copy(size = 1024)),
            listOf(copy, trash.copy(ruleId = "other")), listOf(copy, trash.copy(accountId = "other")),
            listOf(copy.copy(destinationSize = 0), trash), listOf(copy.copy(destinationPath = "/else/new.png"), trash),
            listOf(copy, trash.copy(prerequisiteOperationIds = setOf("other"))),
            listOf(copy, trash, trash.copy(id = "more"))
        )) assertFalse(plan.copy(operations = changed).matchesPhotoMove(rule))
    }

    @Test fun displayPairsMovesWithoutReducingGuardScopeOrHidingOverwrites() {
        val rules = listOf(rule)
        val preview = SyncPreviewBuilder.fromPlan(rules, plan)
        assertEquals(listOf(copy), preview.reviewedPhotoMoves(rules))
        assertTrue(preview.requiresReview)
        assertEquals(1, preview.deletionItems.size)
        assertEquals(1, preview.deletionGuard.deleteCount)
        assertEquals(2, preview.operations.size)
        val risks = listOf(
            listOf(copy, trash.copy(sourcePath = "b.png")),
            listOf(copy.copy(destinationSize = 9L), trash),
            listOf(copy, trash.copy(prerequisiteOperationIds = emptySet())),
            listOf(copy, trash, trash.copy(id = "second")),
            listOf(copy, trash.copy(riskType = SyncRiskType.CONFLICT))
        )
        for (ops in risks) assertNull(preview.copy(operations = ops).reviewedPhotoMoves(rules))
        assertNull(preview.reviewedPhotoMoves(listOf(rule, rule.copy(id = "other"))))
        assertNull(preview.reviewedPhotoMoves(listOf(rule.copy(mode = SyncMode.TWO_WAY))))
        assertNull(preview.copy(errors = listOf("blocked")).reviewedPhotoMoves(rules))
    }
}
