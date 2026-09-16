package com.local.slidebox.data.sync

data class SyncSnapshotIndexes<T>(
    val primaryByKey: Map<String, T>,
    val lookupByKey: Map<String, T>
)

object SyncSnapshotIndex {
    fun <T> build(
        states: List<T>,
        localKey: (T) -> String?,
        remotePath: (T) -> String,
        remoteRelativePath: (String) -> String,
        isRemotePathInScope: (String) -> Boolean = { true }
    ): SyncSnapshotIndexes<T> {
        val scopedStates = states.filter { state -> isRemotePathInScope(remotePath(state)) }
        val primaryByKey = linkedMapOf<String, T>()
        scopedStates.forEach { state ->
            primaryKey(state, localKey, remotePath, remoteRelativePath)?.let { key ->
                primaryByKey[key] = state
            }
        }

        val lookupByKey = LinkedHashMap(primaryByKey)
        scopedStates.forEach { state ->
            localKey(state)?.takeIf { it.isNotBlank() }?.let { key ->
                lookupByKey.putIfAbsent(key, state)
            }
            remoteRelativePath(remotePath(state)).takeIf { it.isNotBlank() }?.let { key ->
                lookupByKey.putIfAbsent(key, state)
            }
        }

        return SyncSnapshotIndexes(
            primaryByKey = primaryByKey,
            lookupByKey = lookupByKey
        )
    }

    private fun <T> primaryKey(
        state: T,
        localKey: (T) -> String?,
        remotePath: (T) -> String,
        remoteRelativePath: (String) -> String
    ): String? =
        localKey(state)
            ?.takeIf { it.isNotBlank() }
            ?: remoteRelativePath(remotePath(state)).takeIf { it.isNotBlank() }
}
