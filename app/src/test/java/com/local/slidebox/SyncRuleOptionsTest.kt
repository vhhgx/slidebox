package com.local.slidebox

import com.local.slidebox.data.sync.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class SyncRuleOptionsTest {
    private val now = 1_760_000_000_000L

    @Test fun captureDateUnderstandsExifOffsetsAndRejectsNonexistentDates() {
        val utc = ZoneId.of("UTC")
        val expected = LocalDateTime.of(2024, 3, 31, 16, 25, 12).atZone(utc).toInstant().toEpochMilli()
        assertEquals(expected, PhotoCaptureTime.parse("2024:04:01 00:25:12", "+08:00", utc))
        assertEquals(expected, PhotoCaptureTime.parse("2024:03:31 16:25:12", null, utc))
        assertNull(PhotoCaptureTime.parse("2023:02:29 12:00:00", null))
        assertNull(PhotoCaptureTime.parse(null, ""))
    }

    @Test fun existingRulesRemainUnfilteredAndNewSettingsRoundTrip() {
        val legacy = SyncRuleOptions.decode("{}")
        assertEquals(SyncRuleOptions(), legacy)
        assertTrue(legacy.filter.accepts("raw/foo.bin", 0, 0, now))
        val custom = SyncRuleOptions(name = "旅游", frequency = RuleFrequency.WEEKLY,
            days = setOf(1, 6), times = listOf("07:05", "18:10"), network = RuleNetwork.SSID, ssid = "Home",
            filter = RuleFilter(setOf(FileKind.IMAGE, FileKind.VIDEO), 4, 7, "temp/,*.dng"),
            charging = true, vpn = true, roaming = true, instant = true, archive = ArchiveMode.TAKEN,
            priority = RulePriority.HIGH, notify = RuleNotice.FAILURE, batch = false, archived = true,
            ignoreRemoved = true, propagate = false, encryptedHook = "ciphertext", encryptionKey = "sealed",
            aiOnly = true)
        assertEquals(custom, SyncRuleOptions.decode(custom.encode()))
    }

    @Test fun filtersCheckDirectoriesExtensionsSizeAndModificationTime() {
        val f = RuleFilter(setOf(FileKind.IMAGE), 2, 7, "/temp/, .dng，*.JPG")
        assertFalse(f.accepts("A/temp/f.png", 2048, now, now))
        assertTrue(f.accepts("A/templates/f.png", 2048, now, now))
        assertFalse(f.accepts("f.DNG", 2048, now, now))
        assertFalse(f.accepts("file.jpg", 2048, now, now))
        assertFalse(f.accepts("file.gif", 2047, now, now))
        assertFalse(f.accepts("file.heic", 2048, now - 8 * 86400000L, now))
        assertFalse(f.accepts("file.mov", 2048, now, now))
        assertTrue(f.accepts("file.heic", 2048, now - 6 * 86400000L, now))
    }

    @Test fun archivePreservesLeafAndUsesTakenDateWithFallback() {
        val modified = LocalDateTime.of(2024, 8, 1, 0, 1).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val taken = LocalDateTime.of(2022, 12, 25, 0, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals("2022/12/a.jpg", ArchiveMode.TAKEN.target("family/a.jpg", modified, taken, now))
        assertEquals("2024/08/a.jpg", ArchiveMode.TAKEN.target("family/a.jpg", modified, null, now))
        assertEquals("family/a.jpg", ArchiveMode.ORIGINAL.target("family/a.jpg", modified, taken, now))
        assertEquals("JPG/a.jpg", ArchiveMode.TYPE.target("family/a.jpg", modified, null, now))
    }

    @Test fun incompleteSettingsNeverEnableAnUnexpectedMoveOrDeletion() {
        assertTrue(SyncRuleOptions.decode("{").invalid)
        assertTrue(SyncRuleOptions.decode("""{"frequency":"unsupported"}""").invalid)
        assertTrue(SyncRuleOptions.decode("""{"kinds":[]}""").invalid)
        assertFalse(SyncRuleOptions.decode("{}").invalid)
    }
}
