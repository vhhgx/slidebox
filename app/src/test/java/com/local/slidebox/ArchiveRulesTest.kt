package com.local.slidebox

import com.local.slidebox.data.screenshots.*
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class ArchiveRulesTest {
    private val rules = listOf(
        ArchiveRule("票据", "付款记录", ShotAction.MOVE, "Pictures/Receipts/"),
        ArchiveRule("聊天", "对话记录", ShotAction.UPLOAD, "/private-folder", "nas-id", "identity", OriginalPolicy.TRASH),
        ArchiveRule("临时", "临时分享", ShotAction.CLEAN, days = 3)
    )

    @Test fun rulesRoundTripWithoutChangingOrderOrActions() {
        assertEquals(rules, ArchiveRule.decode(ArchiveRule.encode(rules)))
        assertTrue(ArchiveRule.decode("").isEmpty())
        assertTrue(runCatching { ArchiveRule.decode("[{}]") }.isFailure)
    }

    @Test fun destinationDetailsStayOffTheWire() {
        val cfg = ScreenshotConfig(model = "vision", rules = rules)
        val json = VisionPayload.request(cfg, "base64").toString()
        assertTrue(json.contains("RULE_0") && json.contains("付款记录") && json.contains("RULE_2"))
        listOf("Receipts", "private-folder", "nas-id", "identity", "TRASH").forEach { assertFalse(json.contains(it)) }
    }

    @Test fun onlyExplicitKnownRulesCanAct() {
        fun decision(text: String) = VisionPayload.decision("""{"choices":[{"message":{"content":"$text"}}]}""", 3)
        assertEquals(0, decision("RULE_0"))
        assertEquals(2, decision(" RULE_2 "))
        assertNull(decision("KEEP"))
        listOf("ARCHIVE", "RULE_3", "RULE_-1", "RULE_02", "RULE_1 or KEEP", "rule_0").forEach {
            assertTrue(runCatching { decision(it) }.isFailure)
        }
    }

    @Test fun legacyAndMultipleRemoteBindingsAreSeparated() {
        val cfg = ScreenshotConfig(enabled = true, accountId = "old", rules = rules +
            rules[1].copy(name = "邮件", account = "mail"))
        assertEquals(setOf("nas-id", "mail"), cfg.remoteIds)
        assertTrue(cfg.canSchedule)
        assertFalse(cfg.copy(rules = listOf(rules[1].copy(target = ""))).canSchedule)
        assertTrue(cfg.copy(enabled = false).remoteIds.isEmpty())
        assertEquals(setOf("old"), cfg.copy(rules = emptyList()).remoteIds)
    }

    @Test fun delayAndDailyCutoffUseLocalClock() {
        val zone = ZoneId.of("Asia/Shanghai")
        val at = Instant.parse("2026-12-27T18:00:00Z").epochSecond
        assertEquals(at + 1800, ArchiveTiming.due(at, 30, zone))
        assertEquals(at, ArchiveTiming.due(at - 1, ArchiveTiming.DAILY, zone))
        assertEquals(at + 86400, ArchiveTiming.due(at, ArchiveTiming.DAILY, zone))
        assertEquals(at, ArchiveTiming.due(at, 0, zone))
    }
}
