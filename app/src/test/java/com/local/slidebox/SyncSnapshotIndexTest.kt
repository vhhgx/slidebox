package com.local.slidebox

import com.local.slidebox.data.sync.SyncSnapshotIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class SyncSnapshotIndexTest {
    @Test
    fun primaryIndexUsesLocalKeyWhenAvailable() {
        val state = state(localKey = "local.jpg", remotePath = "/Camera/remote.jpg")

        val index = SyncSnapshotIndex.build(
            states = listOf(state),
            localKey = { it.localKey },
            remotePath = { it.remotePath },
            remoteRelativePath = { it.removePrefix("/Camera/") }
        )

        assertEquals(setOf("local.jpg"), index.primaryByKey.keys)
        assertSame(state, index.primaryByKey["local.jpg"])
    }

    @Test
    fun lookupIndexIncludesRemoteRelativePathAlias() {
        val state = state(localKey = "remote_conflict.jpg", remotePath = "/Camera/original.jpg")

        val index = SyncSnapshotIndex.build(
            states = listOf(state),
            localKey = { it.localKey },
            remotePath = { it.remotePath },
            remoteRelativePath = { it.removePrefix("/Camera/") }
        )

        assertSame(state, index.lookupByKey["remote_conflict.jpg"])
        assertSame(state, index.lookupByKey["original.jpg"])
    }

    @Test
    fun remoteAliasDoesNotOverrideExistingLocalKey() {
        val localOriginal = state(localKey = "original.jpg", remotePath = "/Camera/original_local_conflict.jpg")
        val remoteOriginal = state(localKey = "original_remote_conflict.jpg", remotePath = "/Camera/original.jpg")

        val index = SyncSnapshotIndex.build(
            states = listOf(localOriginal, remoteOriginal),
            localKey = { it.localKey },
            remotePath = { it.remotePath },
            remoteRelativePath = { it.removePrefix("/Camera/") }
        )

        assertSame(localOriginal, index.lookupByKey["original.jpg"])
        assertSame(remoteOriginal, index.lookupByKey["original_remote_conflict.jpg"])
        assertSame(localOriginal, index.lookupByKey["original_local_conflict.jpg"])
    }

    @Test
    fun stateWithoutLocalKeyUsesRemoteRelativePathAsPrimaryKey() {
        val state = state(localKey = null, remotePath = "/Camera/remote-only.jpg")

        val index = SyncSnapshotIndex.build(
            states = listOf(state),
            localKey = { it.localKey },
            remotePath = { it.remotePath },
            remoteRelativePath = { it.removePrefix("/Camera/") }
        )

        assertEquals(setOf("remote-only.jpg"), index.primaryByKey.keys)
        assertSame(state, index.primaryByKey["remote-only.jpg"])
        assertSame(state, index.lookupByKey["remote-only.jpg"])
    }

    @Test
    fun outOfScopeRemotePathIsIgnoredEvenWhenLocalKeyExists() {
        val inScope = state(localKey = "inside.jpg", remotePath = "/Camera/inside.jpg")
        val outOfScope = state(localKey = "outside.jpg", remotePath = "/CameraBackup/outside.jpg")

        val index = SyncSnapshotIndex.build(
            states = listOf(inScope, outOfScope),
            localKey = { it.localKey },
            remotePath = { it.remotePath },
            remoteRelativePath = { it.removePrefix("/Camera/") },
            isRemotePathInScope = { it == "/Camera" || it.startsWith("/Camera/") }
        )

        assertEquals(setOf("inside.jpg"), index.primaryByKey.keys)
        assertEquals(setOf("inside.jpg"), index.lookupByKey.keys)
        assertSame(inScope, index.lookupByKey["inside.jpg"])
    }

    private fun state(localKey: String?, remotePath: String) = SnapshotState(
        localKey = localKey,
        remotePath = remotePath
    )

    private data class SnapshotState(
        val localKey: String?,
        val remotePath: String
    )
}
