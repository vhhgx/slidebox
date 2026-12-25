package com.local.slidebox

import com.local.slidebox.data.db.SyncAccountEntity
import com.local.slidebox.data.sync.*
import com.local.slidebox.data.sync.security.EncryptedCopy
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SyncFeedbackTest {
    private val rule = SyncRule("rule", "account", "target", SyncTargetType.ALBUM, "私人相册", "id",
        "DCIM/Camera/", null, "/backup", SyncMode.PHONE_TO_REMOTE_BACKUP, enabled = true, lastSyncAt = 42L,
        options = SyncRuleOptions(encryptionKey = "sealedKey", encryptedHook = "sealedHook"))
    private val account = SyncAccountEntity("account", "远端", "WEBDAV", "https://example.test", 443,
        null, null, "qa", "sealedPassword", "/dav", 1L, 2L)

    @Test fun callbacksAreRestrictedToConfiguredHttpsEndpoints() {
        assertNull(SyncFeedback.endpoint("http://example.test"))
        assertNull(SyncFeedback.endpoint("https://me:pass@example.test/api"))
        assertNull(SyncFeedback.endpoint("https://example.test/api#secret"))
        assertNotNull(SyncFeedback.endpoint("https://example.test/hooks/abc?token=1"))
    }

    @Test fun eventBodyExcludesOtherRulesPathsAndErrors() {
        fun upload(ruleId: String, success: Boolean = true) = SyncOperationResult(SyncOperation(
            type = SyncOperationType.UPLOAD_LOCAL_TO_REMOTE, riskType = SyncRiskType.COPY,
            ruleId = ruleId, accountId = "secret", targetId = "t", targetName = "私密",
            sourcePath = "secret.png", destinationPath = "/secret", displayName = "secret", size = 12),
            if (success) SyncOperationStatus.SUCCESS else SyncOperationStatus.FAILED)
        val result = SyncRunResult(null, null, SyncRunStatus.FAILED, errors = listOf("private error"),
            operationResults = listOf(upload("a"), upload("b"), upload("a", false)))
        val json = JSONObject(SyncFeedback.payload(result, "a"))
        assertEquals(setOf("status", "uploads", "downloads", "remoteTrash", "localTrash"), json.keys().asSequence().toSet())
        assertEquals("FAILED", json.getString("status"))
        assertEquals(1, json.getInt("uploads"))
        assertEquals(0, json.getInt("downloads"))
    }

    @Test fun backupExcludesCredentialsAndRestoresPausedWithARequiredKey() {
        val snapshot = SyncConfigSnapshot(1234L, listOf(account), listOf(rule), SyncScheduleSettings(wifiOnly = true),
            SyncSafetySettings(), SyncAdvanced(automation = true, wifi = "home", workers = 2, debug = true))
        val json = snapshot.encode()
        assertFalse(json.contains("sealed"))
        val recovered = SyncConfigSnapshot.decode(json)
        assertFalse(recovered.advanced.automation)
        assertFalse(recovered.advanced.debug)
        assertEquals(2, recovered.advanced.workers)
        assertTrue(recovered.schedule.wifiOnly)
        assertEquals("", recovered.accounts.single().encryptedPassword)
        val restored = recovered.rules.single()
        assertNull(restored.lastSyncAt)
        assertFalse(restored.enabled)
        assertEquals("", restored.options.encryptedHook)
        assertEquals(SyncConfigSnapshot.KEY_REQUIRED, restored.options.encryptionKey)
        assertNotNull(restored.copy(enabled = true).validateOptions())
        assertFalse(EncryptedCopy.validKey(restored.options.encryptionKey))
        assertTrue(EncryptedCopy.validKey(EncryptedCopy.generateKey()))
        assertEquals(snapshot.safety, recovered.safety)
    }

    @Test fun verifierUsesUniqueSaltsAndFailsClosed() {
        val a = PinVerifier.create("8424")
        assertNotEquals(a, PinVerifier.create("8424"))
        assertTrue(PinVerifier.verify(a, "8424"))
        assertFalse(PinVerifier.verify(a, "8423"))
        assertFalse(PinVerifier.verify("bad", "8424"))
        assertTrue(runCatching { PinVerifier.create("123") }.isFailure)
    }
}
