package com.local.slidebox.data.sync

import com.local.slidebox.data.sync.remote.RemoteFileEntry

/** Keep the assigned album name even when several remote directories contain the same basename. */
object SyncPairing {
    fun remoteByLocalKey(
        root: String,
        album: Boolean,
        remote: List<RemoteFileEntry>,
        localKeys: Set<String>,
        prior: Map<String, String>
    ): Map<String, RemoteFileEntry> {
        val priorKeys = prior.values.toSet()
        val occupied = (localKeys + priorKeys).toMutableSet()
        // Reserve root names before flattening subdirectories, regardless of sort order.
        if (album) remote.map { SyncPathRules.relativeRemotePath(root, it.path) }
            .filterTo(occupied) { '/' !in it }
        val result = linkedMapOf<String, RemoteFileEntry>()
        for (file in remote.sortedBy { it.path }) {
            val relative = SyncPathRules.relativeRemotePath(root, file.path)
            val previous = prior[file.path]
            val key = when {
                previous != null -> previous
                relative !in priorKeys && (!album || '/' !in relative) && relative !in result -> relative
                else -> SyncPathRules.uniquePath(if (album) file.name else relative) { it in occupied }
            }
            check(result.put(key, file) == null) { "同步路径重复：$key" }
            occupied += key
        }
        return result
    }

    fun unchanged(size: Long, modifiedAt: Long, oldSize: Long, oldModifiedAt: Long?): Boolean =
        oldModifiedAt != null && oldModifiedAt > 0 && size == oldSize && modifiedAt == oldModifiedAt
}
