package com.local.slidebox

import com.local.slidebox.data.sync.SyncSafetySettings
import com.local.slidebox.data.sync.SyncTrashRetention
import com.local.slidebox.data.sync.retentionExpiry
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncTrashModelsTest {
    @Test
    fun `retention expiry uses persisted day option`() {
        val day = 24L * 60L * 60L * 1_000L
        assertEquals(
            90L * day,
            retentionExpiry(
                now = 0L,
                settings = SyncSafetySettings(trashRetention = SyncTrashRetention.NINETY_DAYS)
            )
        )
    }
}
