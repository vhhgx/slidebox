package com.local.slidebox

import com.local.slidebox.data.sync.SyncContentMatcher
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncContentMatcherTest {
    @Test
    fun rejectsDifferentSize() {
        assertFalse(SyncContentMatcher.matchesSnapshot(10L, "a", 11L, "a"))
    }

    @Test
    fun requiresHashWhenBothSidesHaveHash() {
        assertTrue(SyncContentMatcher.matchesSnapshot(10L, "a", 10L, "a"))
        assertFalse(SyncContentMatcher.matchesSnapshot(10L, "b", 10L, "a"))
    }

    @Test
    fun fallsBackToSizeWhenHashIsUnavailable() {
        assertTrue(SyncContentMatcher.matchesSnapshot(10L, null, 10L, "a"))
        assertTrue(SyncContentMatcher.matchesSnapshot(10L, "a", 10L, null))
    }
}
