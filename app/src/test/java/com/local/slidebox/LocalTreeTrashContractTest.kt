package com.local.slidebox

import com.local.slidebox.data.sync.finalizeLocalTrashCopy
import com.local.slidebox.data.sync.localTrashFilePathSafetyError
import com.local.slidebox.data.sync.localVisibleFilePathSafetyError
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalTreeTrashContractTest {
    @Test
    fun trashAndVisiblePathValidatorsKeepOperationsOnOppositeSides() {
        assertNull(localTrashFilePathSafetyError(".slidebox_trash/Trips/a.jpg"))
        assertNotNull(localTrashFilePathSafetyError("Trips/a.jpg"))
        assertNotNull(localTrashFilePathSafetyError(".slidebox_trash"))

        assertNull(localVisibleFilePathSafetyError("Trips/a.jpg"))
        assertNotNull(localVisibleFilePathSafetyError(".slidebox_trash/Trips/a.jpg"))
        assertNotNull(localVisibleFilePathSafetyError("Trips/../a.jpg"))
    }

    @Test
    fun sourceDeleteFailureCleansNewTrashCopy() {
        var cleanupCalled = false

        val result = finalizeLocalTrashCopy(
            deleteSource = { false },
            cleanupTrashCopy = {
                cleanupCalled = true
                true
            }
        )

        assertTrue(result.isFailure)
        assertTrue(cleanupCalled)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("已清理"))
    }

    @Test
    fun sourceDeleteSuccessDoesNotRemoveTrashCopy() {
        var cleanupCalled = false

        val result = finalizeLocalTrashCopy(
            deleteSource = { true },
            cleanupTrashCopy = {
                cleanupCalled = true
                true
            }
        )

        assertTrue(result.isSuccess)
        assertFalse(cleanupCalled)
    }

    @Test
    fun cleanupFailureIsReportedExplicitly() {
        val result = finalizeLocalTrashCopy(
            deleteSource = { false },
            cleanupTrashCopy = { false }
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("清理失败"))
    }
}
