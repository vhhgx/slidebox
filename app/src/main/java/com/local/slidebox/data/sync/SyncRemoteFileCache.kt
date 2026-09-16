package com.local.slidebox.data.sync

import com.local.slidebox.data.sync.remote.RemoteFileEntry

class SyncRemoteFileCache(
    private val ttlMillis: Long = DEFAULT_TTL_MILLIS,
    private val nowMillis: () -> Long = { System.currentTimeMillis() }
) {
    private data class CacheKey(val accountId: String, val remotePath: String)
    private data class CacheEntry(val files: List<RemoteFileEntry>, val createdAt: Long)

    private val entries = mutableMapOf<CacheKey, CacheEntry>()

    suspend fun getOrLoad(
        accountId: String,
        remotePath: String,
        loader: suspend () -> Result<List<RemoteFileEntry>>
    ): Result<List<RemoteFileEntry>> {
        val key = CacheKey(accountId, remotePath)
        val now = nowMillis()
        synchronized(entries) {
            val cached = entries[key]
            if (cached != null && now - cached.createdAt in 0..ttlMillis) {
                return Result.success(cached.files)
            }
            if (cached != null) entries.remove(key)
        }

        val loaded = loader()
        if (loaded.isSuccess) {
            val files = loaded.getOrThrow().toList()
            synchronized(entries) {
                entries[key] = CacheEntry(files, nowMillis())
            }
            return Result.success(files)
        }
        return loaded
    }

    fun invalidateAccount(accountId: String) {
        synchronized(entries) {
            entries.keys.removeAll { it.accountId == accountId }
        }
    }

    fun invalidate(accountId: String, remotePath: String) {
        synchronized(entries) {
            entries.remove(CacheKey(accountId, remotePath))
        }
    }

    fun clear() {
        synchronized(entries) { entries.clear() }
    }

    companion object {
        const val DEFAULT_TTL_MILLIS = 10_000L
    }
}
