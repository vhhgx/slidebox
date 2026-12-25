package com.local.slidebox

import com.local.slidebox.data.MediaTrashState
import com.local.slidebox.data.db.SyncTrashRecordEntity
import com.local.slidebox.data.sync.SyncRepository.MediaRestoreRecovery
import com.local.slidebox.data.sync.SyncTrashSide
import com.local.slidebox.data.sync.SyncTrashStatus
import com.local.slidebox.data.sync.blocksSyncForTrash
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncMediaRestoreRecoveryTest {
    private val records = mutableMapOf<String, SyncTrashRecordEntity>()
    private val states = mutableMapOf<String, Result<MediaTrashState>>()

    private fun recovery() = MediaRestoreRecovery(
        getById = { records[it] },
        save = { records[it.id] = it },
        query = { states.getValue(it) }
    )

    private fun pending(id: String, state: MediaTrashState) {
        val path = "content://media/external/images/media/$id"
        states[path] = Result.success(state)
        records[id] = SyncTrashRecordEntity(
            id = id, operationId = id, authorizationBatchId = null, logId = null,
            side = SyncTrashSide.LOCAL_MEDIA.name, accountId = "account", accountName = null,
            ruleId = "rule", ruleName = null, targetId = "target", targetName = "Pictures",
            treeUri = null, originalPath = "Pictures/$id.jpg", trashPath = path,
            restoredPath = null, displayName = "$id.jpg", size = 100L, contentHash = null,
            status = SyncTrashStatus.PENDING_RESTORE_AUTHORIZATION.name,
            createdAt = 1L, trashedAt = 2L, expiresAt = null, restoredAt = null,
            purgedAt = null, updatedAt = 100L, lastError = null
        )
    }

    @Test
    fun restartChecksFreshPendingRecordsWithoutInterruptingALiveDialog() = runBlocking {
        pending("1", MediaTrashState.VISIBLE)
        val original = recovery()
        original.requested("1")
        original.recover(records.values.toList(), now = 101L, staleAfterMillis = 600_000L)
        assertTrue(records.getValue("1").blocksSyncForTrash())

        pending("2", MediaTrashState.TRASHED)
        pending("3", MediaTrashState.MISSING)
        recovery().recover(records.values.toList(), now = 102L, staleAfterMillis = 600_000L)

        val restored = records.getValue("1")
        assertEquals(SyncTrashStatus.RESTORED.name, restored.status)
        assertEquals(restored.originalPath, restored.restoredPath)
        assertEquals(102L, restored.restoredAt)
        assertNull(restored.lastError)
        assertEquals(SyncTrashStatus.AVAILABLE.name, records.getValue("2").status)
        assertEquals(SyncTrashStatus.MISSING.name, records.getValue("3").status)
        assertFalse(records.values.any { it.blocksSyncForTrash() })
    }

    @Test
    fun lostCallbackExpiresWithoutReleasingUnrelatedTrashOperations() = runBlocking {
        pending("1", MediaTrashState.TRASHED)
        val current = recovery()
        current.requested("1")
        current.recover(records.values.toList(), now = 600_100L, staleAfterMillis = 600_000L)
        val record = records.getValue("1")
        assertEquals(SyncTrashStatus.AVAILABLE.name, record.status)
        assertFalse(record.blocksSyncForTrash())
        assertTrue(record.copy(status = SyncTrashStatus.PENDING_AUTHORIZATION.name).blocksSyncForTrash())
    }

    @Test
    fun cancelledAuthorizationAllowsAnotherRequestAndRespectsVisibleMedia() = runBlocking {
        pending("1", MediaTrashState.TRASHED)
        val current = recovery()
        current.requested("1")
        val result = current.resolve(setOf("1"), granted = false)
        assertFalse(result.success)
        assertEquals(SyncTrashStatus.AVAILABLE.name, records.getValue("1").status)
        assertFalse(records.getValue("1").blocksSyncForTrash())

        pending("1", MediaTrashState.VISIBLE)
        current.requested("1")
        assertTrue(current.resolve(setOf("1"), granted = false).success)
        assertEquals(SyncTrashStatus.RESTORED.name, records.getValue("1").status)
        assertFalse(records.getValue("1").blocksSyncForTrash())
    }

    @Test
    fun failedQueryKeepsOnlyUnverifiedIdsRetryableAndDoesNotBlockSync() = runBlocking {
        pending("1", MediaTrashState.VISIBLE)
        pending("2", MediaTrashState.TRASHED)
        val path = requireNotNull(records.getValue("2").trashPath)
        states[path] = Result.failure(IllegalStateException("query failed"))
        val current = recovery()
        val result = current.resolve(setOf("1", "2"), granted = true, now = 150L)
        assertEquals(setOf("2"), result.pendingRecordIds)
        val restarted = recovery()
        restarted.recover(records.values.toList(), now = 200L, staleAfterMillis = 600_000L)
        val failed = records.getValue("2")
        assertEquals(SyncTrashStatus.PENDING_RESTORE_AUTHORIZATION.name, failed.status)
        assertTrue(failed.lastError.orEmpty().contains("query failed"))
        assertFalse(records.values.any { it.blocksSyncForTrash() })

        states[path] = Result.success(MediaTrashState.VISIBLE)
        assertTrue(restarted.resolve(result.pendingRecordIds).success)
        assertEquals(SyncTrashStatus.RESTORED.name, records.getValue("2").status)
        assertNull(records.getValue("2").lastError)
        assertFalse(records.values.any { it.blocksSyncForTrash() })
    }
}
