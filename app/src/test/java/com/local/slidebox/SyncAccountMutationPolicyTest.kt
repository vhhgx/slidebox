package com.local.slidebox

import com.local.slidebox.data.screenshots.ScreenshotConfig
import com.local.slidebox.data.sync.SyncAccount
import com.local.slidebox.data.sync.SyncAccountDraft
import com.local.slidebox.data.sync.SyncRemoteEndpointIdentity
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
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
    fun screenshotOnlyAccountCannotChangeIdentityOrBeDeleted() {
        val existing = account()
        val boundId = ScreenshotConfig(enabled = true, accountId = existing.id).activeRemoteAccountId
        for (changed in listOf(
            existing.copy(host = "other.local"), existing.copy(port = 1445),
            existing.copy(protocol = SyncProtocol.FTP), existing.copy(share = "new"),
            existing.copy(domain = "new"), existing.copy(username = "other")
        )) {
            assertNotNull(SyncAccountMutationPolicy.blockingReason(existing, changed, emptyList(), 0, boundId))
        }
        assertNotNull(SyncAccountMutationPolicy.screenshotBlockingReason(existing.id, boundId))
        val rotated = existing.copy(name = "家庭", password = "new", defaultRemoteRoot = "/elsewhere")
        assertNull(SyncAccountMutationPolicy.blockingReason(existing, rotated, emptyList(), 0, boundId))
    }

    @Test
    fun disablingSwitchingToLocalOrRebindingReleasesTheOldAccount() {
        val existing = account()
        val enabled = ScreenshotConfig(enabled = true, accountId = existing.id)
        val rebound = enabled.copy(accountId = "second")
        for (config in listOf(enabled.copy(enabled = false), enabled.copy(accountId = ""), rebound)) {
            val boundId = config.activeRemoteAccountId
            assertNull(SyncAccountMutationPolicy.screenshotBlockingReason(existing.id, boundId))
            assertNull(SyncAccountMutationPolicy.blockingReason(
                existing, existing.copy(host = "new.local"), emptyList(), 0, boundId
            ))
        }
        assertNotNull(SyncAccountMutationPolicy.screenshotBlockingReason("second", rebound.activeRemoteAccountId))
    }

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

    @Test
    fun editedEndpointCannotReuseSavedCredentials() {
        val saved = account()
        val draft = SyncAccountDraft(
            id = saved.id, name = saved.name, protocol = saved.protocol, host = saved.host,
            port = saved.port, share = saved.share, domain = saved.domain, username = saved.username,
            password = saved.password, passwordEndpoint = SyncRemoteEndpointIdentity.from(saved)
        )
        assertTrue(draft.credentialsMatch())
        assertTrue(draft.copy(name = "改名", host = " NAS.LOCAL ", defaultRemoteRoot = "/other").credentialsMatch())
        for (changed in listOf(
            draft.copy(host = "other.local"), draft.copy(protocol = SyncProtocol.FTP),
            draft.copy(port = 1445), draft.copy(username = "other"), draft.copy(share = "new"),
            draft.copy(domain = "other")
        )) {
            assertFalse(changed.credentialsMatch())
            assertFalse(changed.copy(password = "", passwordEndpoint = null).credentialsMatch())
            assertTrue(changed.copy(
                password = "new", passwordEndpoint = SyncRemoteEndpointIdentity.from(changed)
            ).credentialsMatch())
        }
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
