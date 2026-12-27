package com.local.slidebox

import com.local.slidebox.data.screenshots.ScreenshotConfig
import com.local.slidebox.data.screenshots.ScreenshotPolicy
import com.local.slidebox.data.sync.SyncAccount
import com.local.slidebox.data.sync.SyncProtocol
import org.junit.Assert.*
import org.junit.Test

class ScreenshotPolicyTest {
    private val account = SyncAccount(
        id = "archive", name = "NAS", protocol = SyncProtocol.SMB, host = "nas.local", port = 445,
        share = "photos", domain = null, username = "user", password = "secret",
        defaultRemoteRoot = "/backup", createdAt = 1L, updatedAt = 1L
    )
    private val legacy = ScreenshotConfig(enabled = true, accountId = account.id, remoteDirectory = "/Shots")
    private val confirmed = legacy.copy(confirmedTarget = ScreenshotPolicy.targetKey(account, legacy.remoteDirectory))

    @Test fun unconfirmedRemoteSettingsDoNotScheduleWork() {
        assertFalse(legacy.canSchedule)
        assertTrue(confirmed.canSchedule)
        assertFalse(confirmed.copy(enabled = false).canSchedule)
        assertTrue(legacy.copy(accountId = "", tree = "content://local").canSchedule)
    }

    @Test fun unconfirmedMissingOrChangedTargetCannotReceiveScreenshots() {
        assertFalse(legacy.matchesTarget(account))
        assertFalse(confirmed.matchesTarget(null))
        assertTrue(confirmed.matchesTarget(account))
        for (changed in listOf(
            account.copy(id = "other"), account.copy(protocol = SyncProtocol.FTP),
            account.copy(host = "other.local"), account.copy(port = 1445),
            account.copy(share = "shared"), account.copy(domain = "other"), account.copy(username = "guest")
        )) {
            assertFalse(confirmed.matchesTarget(changed))
        }
        assertTrue(confirmed.matchesTarget(account.copy(
            host = " NAS.LOCAL ", name = "新名称", password = "rotated", defaultRemoteRoot = "/new"
        )))
    }

    @Test fun rebindRequiresConfirmationOfTheNewAccountServerAndDirectory() {
        val moved = account.copy(host = "new.local")
        val rebound = confirmed.copy(confirmedTarget = ScreenshotPolicy.targetKey(moved, "/Shots"))
        assertTrue(rebound.matchesTarget(moved))
        assertFalse(rebound.matchesTarget(account))
        assertFalse(rebound.copy(remoteDirectory = "/Elsewhere").matchesTarget(moved))

        val other = moved.copy(id = "second")
        val selected = rebound.copy(accountId = other.id)
        assertFalse(selected.matchesTarget(other))
        val saved = selected.copy(confirmedTarget = ScreenshotPolicy.targetKey(other, selected.remoteDirectory))
        assertTrue(saved.matchesTarget(other))
        assertFalse(saved.matchesTarget(moved))
    }

    @Test fun webDavPathCaseAndFieldBoundariesArePreserved() {
        val dav = account.copy(protocol = SyncProtocol.WEBDAV, host = "https://nas.local/Photos")
        val key = ScreenshotPolicy.targetKey(dav, "/Shots")
        assertNotEquals(key, ScreenshotPolicy.targetKey(dav.copy(host = dav.host.lowercase()), "/Shots"))
        assertNotEquals(
            ScreenshotPolicy.targetKey(account.copy(domain = "a:b", username = "c"), "/Shots"),
            ScreenshotPolicy.targetKey(account.copy(domain = "a", username = "b:c"), "/Shots")
        )
    }

    @Test fun identifiesOnlyNewSystemScreenshotCandidates() {
        assertTrue(ScreenshotPolicy.matches("Pictures/Screenshots/", "Screenshot_20261217-180010.png"))
        assertTrue(ScreenshotPolicy.matches("DCIM/Screenshots/", "Screenshot 2026-12-17.png"))
        assertTrue(ScreenshotPolicy.matches("Pictures/截屏/", "截屏_2026.png"))
        assertFalse(ScreenshotPolicy.matches("DCIM/Camera/", "Screenshot_123.jpg"))
        assertFalse(ScreenshotPolicy.matches("Pictures/Screenshots/", "private.jpg"))
        assertFalse(ScreenshotPolicy.matches(null, "Screenshot_123.jpg"))
    }

    @Test fun archivedNamesDoNotFeedBackIntoClassification() {
        val name = ScreenshotPolicy.archiveName(123, "a".repeat(64), "image/png")
        assertFalse(ScreenshotPolicy.matches("Pictures/Screenshots/", name))
        assertTrue(name.endsWith(".png"))
        assertNotEquals(name, ScreenshotPolicy.archiveName(123, "b".repeat(64), "image/png"))
    }

    @Test fun onlyExactPositiveAnswerCanArchive() {
        assertTrue(ScreenshotPolicy.shouldArchive(" ARCHIVE\n"))
        for (answer in listOf("KEEP", "archive", "NOT ARCHIVE", "", "ARCHIVE or KEEP", "ARCHIVE\nhttp://example.com")) {
            assertFalse(ScreenshotPolicy.shouldArchive(answer))
        }
    }

    @Test fun endpointRejectsCleartextAndEmbeddedSecrets() {
        val url = "https://example.org/v1/chat/completions"
        assertEquals("https://example.org", ScreenshotPolicy.endpoint("https://example.org", customApi = true))
        assertEquals("https://example.org/api/chat", ScreenshotPolicy.endpoint("https://example.org/api/chat", customApi = true))
        assertEquals(url, ScreenshotPolicy.endpoint("https://example.org"))
        assertEquals(url, ScreenshotPolicy.endpoint("https://example.org/v1/"))
        assertEquals(url, ScreenshotPolicy.endpoint(url))
        assertEquals("http://example.org/v1/models", ScreenshotPolicy.modelsUrl("http://example.org"))
        assertEquals("https://example.org/v1/models", ScreenshotPolicy.modelsUrl(url))
        assertEquals("http://lan:11434/api/models", ScreenshotPolicy.modelsUrl("http://lan:11434/api/chat", true))
        for (endpoint in listOf("", "ftp://example.org", "https://a:b@example.org", "$url?key=abc", "$url#data")) {
            assertTrue(runCatching { ScreenshotPolicy.endpoint(endpoint) }.isFailure)
        }
    }
}
