package com.local.slidebox

import androidx.work.NetworkType
import com.local.slidebox.data.sync.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class RuleSchedulingTest {
    private val now = Instant.parse("2026-03-03T00:30:00Z").toEpochMilli() // Tuesday
    private val zone = ZoneId.of("UTC")
    private val rule = SyncRule("rule", "account", "target", SyncTargetType.ALBUM, "相册", "id",
        "DCIM/Camera/", null, "/backup", SyncMode.PHONE_TO_REMOTE_BACKUP, enabled = true, lastSyncAt = null)
    private val weekly = rule.copy(options = SyncRuleOptions(
        frequency = RuleFrequency.WEEKLY, times = listOf("12:05", "23:20"), days = setOf(1)
    ))
    private val global = SyncScheduleSettings(wifiOnly = true, chargingOnly = true)
    private val home = RuleConditions(true, true, "home", true, true, true, false)

    @Test fun mondayOverMidnightRunsOnceAndNotAfterTheWindow() {
        fun due(r: SyncRule, at: Long = now) = RuleScheduling.due(r, WakeReason.CUSTOM, at, zone)
        assertTrue(due(weekly))
        assertFalse(due(weekly.copy(lastSyncAt = now - 30_000)))
        assertFalse(due(weekly.copy(options = weekly.options.copy(days = setOf(2)))))
        assertFalse(due(weekly, now + 60 * 60_000L))
        assertTrue(due(weekly, now - 12 * 60 * 60_000L))
    }

    @Test fun aManualDisabledArchivedOrMoveRuleIsNeverRunByAnEvent() {
        for (r in listOf(rule.copy(enabled = false), rule.copy(mode = SyncMode.REMOTE_TO_PHONE_MOVE),
            rule.copy(mode = SyncMode.PHONE_TO_REMOTE_MOVE), rule.copy(options = SyncRuleOptions(archived = true)),
            rule.copy(options = SyncRuleOptions(frequency = RuleFrequency.MANUAL, instant = true)))) {
            assertFalse(RuleScheduling.eligible(r, true))
            for (wake in WakeReason.entries) assertFalse(RuleScheduling.due(r, wake, now, zone))
        }
        assertFalse(RuleScheduling.eligible(rule, false))
        assertTrue(RuleScheduling.eligible(weekly, false))
        assertFalse(RuleScheduling.due(weekly, WakeReason.GLOBAL, now))
        assertFalse(RuleScheduling.due(rule, WakeReason.CUSTOM, now))
        assertTrue(RuleScheduling.due(rule, WakeReason.GLOBAL, now))
    }

    @Test fun mediaEventsOnlyTriggerAnOptedInLocalSource() {
        val instant = weekly.copy(options = weekly.options.copy(instant = true))
        assertTrue(RuleScheduling.due(instant, WakeReason.MEDIA, now))
        assertFalse(RuleScheduling.due(weekly, WakeReason.MEDIA, now))
        assertFalse(RuleScheduling.due(instant.copy(mode = SyncMode.REMOTE_TO_PHONE_BACKUP), WakeReason.MEDIA, now))
        val hourly = weekly.copy(options = SyncRuleOptions(frequency = RuleFrequency.HOURLY))
        assertTrue(RuleScheduling.due(hourly.copy(lastSyncAt = now - 3_600_000), WakeReason.CUSTOM, now))
        assertFalse(RuleScheduling.due(hourly.copy(lastSyncAt = now - 900_000), WakeReason.CUSTOM, now))
    }

    @Test fun periodicAndImmediateSyncRequireUnmeteredWifi() {
        // Both SyncScheduler requests use the worker's default GLOBAL wake.
        assertGlobalNetworkPolicy(WakeReason.GLOBAL)
    }

    @Test fun mediaAndEventSyncRequireUnmeteredWifi() {
        assertGlobalNetworkPolicy(WakeReason.MEDIA)
        assertGlobalNetworkPolicy(WakeReason.EVENT)
    }

    private fun assertGlobalNetworkPolicy(reason: WakeReason) {
        val instant = rule.copy(options = SyncRuleOptions(instant = true, network = RuleNetwork.ANY))
        val restricted = SyncScheduleSettings(wifiOnly = true)
        val unrestricted = SyncScheduleSettings.DEFAULT
        assertTrue(RuleScheduling.eligible(instant, globalEnabled = true))
        assertTrue(RuleScheduling.due(instant, reason, now))
        assertEquals(NetworkType.UNMETERED, restricted.requiredNetworkType(reason, listOf(instant)))
        assertEquals(NetworkType.CONNECTED, unrestricted.requiredNetworkType(reason, listOf(instant)))

        val networks = listOf(
            home.copy(unmetered = false) to false,
            home to true,
            home.copy(wifi = false, ssid = null) to false,
            home.copy(connected = false, wifi = false, ssid = null, unmetered = false) to false
        )
        for ((conditions, allowed) in networks) {
            assertEquals("$reason restricted: $conditions", allowed,
                RuleScheduling.allowed(instant, restricted, conditions))
            assertEquals("$reason unrestricted: $conditions", conditions.connected,
                RuleScheduling.allowed(instant, unrestricted, conditions))
        }
    }

    @Test fun sharedWakesKeepIndependentRulesAndLocalActionsAvailable() {
        val instant = rule.copy(options = SyncRuleOptions(instant = true, network = RuleNetwork.ANY))
        val custom = weekly.copy(options = weekly.options.copy(instant = true, network = RuleNetwork.ANY))
        val metered = home.copy(unmetered = false)
        for (reason in listOf(WakeReason.MEDIA, WakeReason.EVENT)) {
            assertEquals(NetworkType.CONNECTED, global.requiredNetworkType(reason, listOf(instant, custom)))
            assertFalse(RuleScheduling.allowed(instant, global, metered))
            assertTrue(RuleScheduling.allowed(custom, global, metered))
        }
        // A custom rule without media changes enabled does not share the media wake.
        assertEquals(NetworkType.UNMETERED, global.requiredNetworkType(WakeReason.MEDIA, listOf(instant, weekly)))
        for (action in listOf(EventAction.REMIND, EventAction.BACKUP)) {
            assertEquals(NetworkType.NOT_REQUIRED, global.requiredNetworkType(WakeReason.EVENT, listOf(instant), action))
        }
    }

    @Test fun unknownWifiAndUnmetConstraintsDoNotPermitTransfer() {
        val limited = weekly.copy(options = weekly.options.copy(network = RuleNetwork.SSID, ssid = "home",
            charging = true, vpn = true))
        assertTrue(RuleScheduling.allowed(limited, global, home))
        for (offline in listOf(home.copy(ssid = null), home.copy(ssid = "other"), home.copy(connected = false),
            home.copy(vpn = false), home.copy(charging = false), home.copy(roaming = true), home.copy(wifi = false))) {
            assertFalse(RuleScheduling.allowed(limited, global, offline))
        }
        assertFalse(RuleScheduling.allowed(rule, global, home.copy(charging = false)))
        assertFalse(RuleScheduling.allowed(rule, global, home.copy(wifi = false)))
        assertTrue(RuleScheduling.allowed(weekly, global, home.copy(charging = false)))
        assertFalse(RuleScheduling.allowed(weekly.copy(options = weekly.options.copy(network = RuleNetwork.UNMETERED)),
            global, home.copy(unmetered = false)))
    }
}
