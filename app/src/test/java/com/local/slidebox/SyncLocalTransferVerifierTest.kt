package com.local.slidebox

import com.local.slidebox.data.sync.SyncLocalTransferVerifier
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncLocalTransferVerifierTest {
    @Test
    fun albumPhotoMatchRequiresDisplayNameAndSize() {
        assertTrue(SyncLocalTransferVerifier.albumTargetMatches("a.jpg", 12L, "a.jpg", 12L))
        assertTrue(SyncLocalTransferVerifier.albumTargetMatches("a.jpg", 12L, "Camera/a.jpg", 12L))
        assertFalse(SyncLocalTransferVerifier.albumTargetMatches("a.jpg", 12L, "b.jpg", 12L))
        assertFalse(SyncLocalTransferVerifier.albumTargetMatches("a.jpg", 12L, "a.jpg", 13L))
        assertFalse(SyncLocalTransferVerifier.albumTargetMatches("a.jpg", 12L, "", 12L))
    }

    @Test
    fun localTreeFileMatchNormalizesSafePathAndRequiresSize() {
        assertTrue(SyncLocalTransferVerifier.localTreeEntryMatches("Album/a.jpg", 12L, "/Album//a.jpg", 12L))
        assertFalse(SyncLocalTransferVerifier.localTreeEntryMatches("Album/a.jpg", 12L, "Album/a.jpg", 13L))
        assertFalse(SyncLocalTransferVerifier.localTreeEntryMatches("Album/a.jpg", 12L, "Album/b.jpg", 12L))
    }

    @Test
    fun localTreeFileMatchRejectsUnsafeAndInternalPaths() {
        assertFalse(SyncLocalTransferVerifier.localTreeEntryMatches("../a.jpg", 12L, "../a.jpg", 12L))
        assertFalse(SyncLocalTransferVerifier.localTreeEntryMatches(".slidebox_trash/a.jpg", 12L, ".slidebox_trash/a.jpg", 12L))
        assertFalse(SyncLocalTransferVerifier.localTreeEntryMatches("a.jpg.slidebox_tmp", 12L, "a.jpg.slidebox_tmp", 12L))
    }
}
