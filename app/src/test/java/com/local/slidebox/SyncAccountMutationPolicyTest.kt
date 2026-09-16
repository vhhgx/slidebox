package com.local.slidebox

import com.local.slidebox.data.sync.SyncAccount
import com.local.slidebox.data.sync.SyncAccountMutationPolicy
import com.local.slidebox.data.sync.SyncConflictPolicy
import com.local.slidebox.data.sync.SyncMode
import com.local.slidebox.data.sync.SyncProtocol
import com.local.slidebox.data.sync.SyncRule
import com.local.slidebox.data.sync.SyncTargetType
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SyncAccountMutationPolicyTest {
    @Test
    fun endpointChangeIsBlockedWhileRulesExist() {
        val existing = account()
        val changed = existing.copy(host = "other-nas.local")

        assertNotNull(
            SyncAccountMutationPolicy.blockingReason(existing, changed, listOf(rule()), 0)
        )
    }

    @Test
    fun endpointChangeIsBlockedWhileRemoteTrashIsProtected() {
        val existing = account()
        val changed = existing.copy(username = "other-user")

        assertNotNull(
            SyncAccountMutationPolicy.blockingReason(existing, changed, emptyList(), 1)
        )
    }

    @Test
    fun passwordAndDefaultRootCanBeUpdated() {
        val existing = account()
        val changed = existing.copy(password = "new-secret", defaultRemoteRoot = "/new-default")

        assertNull(
            SyncAccountMutationPolicy.blockingReason(existing, changed, listOf(rule()), 2)
        )
    }

    @Test
    fun accountNameChangeIsBlockedWhenTemplateUsesAccountToken() {
        val existing = account()
        val changed = existing.copy(name = "家庭 NAS")

        assertNotNull(
            SyncAccountMutationPolicy.blockingReason(
                existing,
                changed,
                listOf(rule().copy(remotePath = "/photos/{account}")),
                0
            )
        )
    }

    private fun account() = SyncAccount(
        id = "account-1",
        name = "NAS",
        protocol = SyncProtocol.SMB,
        host = "nas.local",
        port = 445,
        share = "photos",
        domain = null,
        username = "user",
        password = "secret",
        defaultRemoteRoot = "/backup",
        createdAt = 1L,
        updatedAt = 1L
    )

    private fun rule() = SyncRule(
        id = "rule-1",
        accountId = "account-1",
        targetId = "album:camera",
        targetType = SyncTargetType.ALBUM,
        targetName = "Camera",
        albumId = "DCIM/Camera/",
        localRelativePath = "DCIM/Camera/",
        localTreeUri = null,
        remotePath = "/photos/camera",
        mode = SyncMode.TWO_WAY,
        conflictPolicy = SyncConflictPolicy.KEEP_BOTH,
        enabled = true,
        lastSyncAt = null
    )
}
