package com.local.slidebox

import com.local.slidebox.data.sync.SyncTrashFileExpectation
import com.local.slidebox.data.sync.trashFileIdentityError
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SyncTrashFileIdentityTest {
    @Test
    fun matchingSizeAndTimestampAllowPurge() {
        assertNull(
            trashFileIdentityError(
                actualSize = 42L,
                actualModifiedAt = 100L,
                expectation = SyncTrashFileExpectation(42L, 100L)
            )
        )
    }

    @Test
    fun replacedFileIsBlockedBySizeOrTimestamp() {
        assertNotNull(trashFileIdentityError(43L, 100L, SyncTrashFileExpectation(42L, 100L)))
        assertNotNull(trashFileIdentityError(42L, 101L, SyncTrashFileExpectation(42L, 100L)))
    }

    @Test
    fun missingTimestampExpectationStillEnforcesSize() {
        assertNull(trashFileIdentityError(42L, 999L, SyncTrashFileExpectation(42L)))
        assertNotNull(trashFileIdentityError(41L, 999L, SyncTrashFileExpectation(42L)))
    }
}
