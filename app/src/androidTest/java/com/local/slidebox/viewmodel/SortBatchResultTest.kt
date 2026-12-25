package com.local.slidebox.viewmodel

import android.net.Uri
import com.local.slidebox.data.model.PhotoItem
import com.local.slidebox.data.model.SortActionType
import org.junit.Assert.*
import org.junit.Test

class SortBatchResultTest {
    private val items = (1L..4L).map { id ->
        QueuedSortAction(
            PhotoItem(id, Uri.parse("content://test/$id"), "$id.jpg", 0, 0, 40, null, null, null, null, null),
            SortActionType.DELETE
        )
    }

    private fun scenario(vararg failedIds: Long) {
        var state = SortUiState(queuedActions = items, totalCount = items.size).startApplying()
        val seen = mutableListOf<Long>()
        while (state.actionsToApply().isNotEmpty()) {
            val item = state.actionsToApply().first()
            val id = item.photo.id
            assertFalse("重复执行 $id", id in seen)
            seen += id
            state = if (id in failedIds) state.failed(listOf(item), "受限 $id") else state.applied(listOf(item))
        }
        state = state.finishApplying()
        assertEquals(items.map { it.photo.id }, seen)
        assertEquals(failedIds.toList(), state.queuedActions.map { it.photo.id })
        assertEquals(items.size - failedIds.size, state.appliedCount)
        assertEquals(failedIds.size, state.failedCount)
        assertTrue(state.progressText.contains("成功 ${state.appliedCount} 项"))
        assertTrue(state.progressText.contains("失败 ${state.failedCount} 项"))
        failedIds.forEach { assertTrue(state.error!!.contains("受限 $it")) }
        state = state.clearMessages()
        assertFalse(state.shouldReturnAfterApply)
        assertTrue(state.actionsToApply().isEmpty())
        state = state.startApplying()
        val retried = state.actionsToApply()
        assertEquals(failedIds.toList(), retried.map { it.photo.id })
        assertTrue(retried.none { it.failureReason != null })
        state = state.applied(retried).finishApplying()
        assertEquals(failedIds.size, state.appliedCount)
        assertEquals(0, state.failedCount)
        assertTrue(state.queuedActions.isEmpty())
        assertTrue(state.clearMessages().shouldReturnAfterApply)
    }

    @Test fun firstFails() = scenario(1L)
    @Test fun lastFails() = scenario(4L)
    @Test fun everyAttemptFails() = scenario(1L, 2L, 3L, 4L)
    @Test fun mixedOutcome() = scenario(1L, 3L)
}
