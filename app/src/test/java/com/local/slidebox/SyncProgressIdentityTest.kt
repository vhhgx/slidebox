package com.local.slidebox

import com.local.slidebox.data.sync.SyncProgressIdentity
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncProgressIdentityTest {
    @Test
    fun accountDisplayNameUsesCachedAccountName() {
        assertEquals(
            "Home NAS",
            SyncProgressIdentity.accountDisplayName("a1", mapOf("a1" to "Home NAS"))
        )
    }

    @Test
    fun accountDisplayNameFallsBackToIdWhenNameIsMissingOrBlank() {
        assertEquals("a1", SyncProgressIdentity.accountDisplayName("a1", emptyMap()))
        assertEquals("a1", SyncProgressIdentity.accountDisplayName("a1", mapOf("a1" to "")))
    }
}
