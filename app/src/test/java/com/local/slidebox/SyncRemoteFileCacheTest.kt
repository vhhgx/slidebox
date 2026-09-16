package com.local.slidebox

import com.local.slidebox.data.sync.SyncRemoteFileCache
import com.local.slidebox.data.sync.remote.RemoteFileEntry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncRemoteFileCacheTest {
    @Test
    fun reusesSuccessfulEntryUntilTtlExpires() = runTest {
        var now = 100L
        var loads = 0
        val cache = SyncRemoteFileCache(ttlMillis = 10L, nowMillis = { now })
        val loader = suspend {
            loads++
            Result.success(listOf(file("/Camera/a.jpg")))
        }

        cache.getOrLoad("account", "/Camera", loader).getOrThrow()
        cache.getOrLoad("account", "/Camera", loader).getOrThrow()
        assertEquals(1, loads)

        now = 111L
        cache.getOrLoad("account", "/Camera", loader).getOrThrow()
        assertEquals(2, loads)
    }

    @Test
    fun failedLoadsAreNotCachedAndInvalidationIsScoped() = runTest {
        var loads = 0
        val cache = SyncRemoteFileCache(nowMillis = { 100L })
        var fail = true
        val loader = suspend {
            loads++
            if (fail) Result.failure(IllegalStateException("offline")) else Result.success(listOf(file("/Camera/a.jpg")))
        }

        assertTrue(cache.getOrLoad("account-1", "/Failed", loader).isFailure)
        fail = false
        cache.getOrLoad("account-1", "/Failed", loader).getOrThrow()
        assertEquals(2, loads)

        val successLoader = suspend {
            loads++
            Result.success(listOf(file("/Camera/a.jpg")))
        }
        cache.getOrLoad("account-1", "/Camera", successLoader).getOrThrow()
        cache.getOrLoad("account-2", "/Camera", successLoader).getOrThrow()
        cache.invalidateAccount("account-1")
        cache.getOrLoad("account-2", "/Camera", successLoader).getOrThrow()
        assertEquals(4, loads)

        cache.invalidate("account-2", "/Camera")
        cache.getOrLoad("account-2", "/Camera", successLoader).getOrThrow()
        assertEquals(5, loads)
    }

    private fun file(path: String) = RemoteFileEntry(
        path = path,
        name = path.substringAfterLast('/'),
        isDirectory = false,
        size = 10L,
        modifiedAt = 1L
    )
}
