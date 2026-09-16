package com.local.slidebox

import com.local.slidebox.data.sync.SyncMode
import com.local.slidebox.data.sync.isBackupMode
import com.local.slidebox.data.sync.runsInBackground
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncModeTest {
    @Test
    fun backupModesNeverIncludeMoveModes() {
        assertTrue(SyncMode.PHONE_TO_REMOTE_BACKUP.isBackupMode())
        assertTrue(SyncMode.REMOTE_TO_PHONE_BACKUP.isBackupMode())
        assertFalse(SyncMode.PHONE_TO_REMOTE_MOVE.isBackupMode())
        assertFalse(SyncMode.REMOTE_TO_PHONE_MOVE.isBackupMode())
        assertFalse(SyncMode.TWO_WAY.isBackupMode())
    }

    @Test
    fun backgroundRunsBackupsAndTwoWayButExcludesMoves() {
        assertTrue(SyncMode.PHONE_TO_REMOTE_BACKUP.runsInBackground())
        assertTrue(SyncMode.REMOTE_TO_PHONE_BACKUP.runsInBackground())
        assertTrue(SyncMode.TWO_WAY.runsInBackground())
        assertFalse(SyncMode.PHONE_TO_REMOTE_MOVE.runsInBackground())
        assertFalse(SyncMode.REMOTE_TO_PHONE_MOVE.runsInBackground())
    }
}
