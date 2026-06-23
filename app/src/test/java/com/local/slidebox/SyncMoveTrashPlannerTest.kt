package com.local.slidebox

import com.local.slidebox.data.sync.SyncMoveTrashPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncMoveTrashPlannerTest {
    @Test
    fun returnsOnlyPhotosUploadedByEveryExpectedRule() {
        val result = SyncMoveTrashPlanner.commonPhotoIds(
            uploadedIdsByRule = listOf(setOf(1L, 2L, 3L), setOf(2L, 3L), setOf(3L, 4L)),
            expectedRuleCount = 3
        )

        assertEquals(setOf(3L), result)
    }

    @Test
    fun returnsEmptyWhenSomeExpectedRuleDidNotRun() {
        val result = SyncMoveTrashPlanner.commonPhotoIds(
            uploadedIdsByRule = listOf(setOf(1L, 2L)),
            expectedRuleCount = 2
        )

        assertTrue(result.isEmpty())
    }

    @Test
    fun returnsOnlyPathsUploadedByEveryExpectedRule() {
        val result = SyncMoveTrashPlanner.commonLocalPaths(
            uploadedPathsByRule = listOf(setOf("a.jpg", "b.jpg"), setOf("b.jpg", "c.jpg")),
            expectedRuleCount = 2
        )

        assertEquals(setOf("b.jpg"), result)
    }
}
