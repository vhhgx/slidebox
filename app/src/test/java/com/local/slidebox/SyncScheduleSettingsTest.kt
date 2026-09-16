package com.local.slidebox

import com.local.slidebox.data.sync.SyncInterval
import com.local.slidebox.data.sync.SyncScheduleSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncScheduleSettingsTest {
    @Test
    fun defaultsPreserveOriginalBackgroundSyncBehaviour() {
        assertEquals(SyncInterval.EVERY_15_MINUTES, SyncScheduleSettings.DEFAULT.interval)
        assertFalse(SyncScheduleSettings.DEFAULT.wifiOnly)
        assertFalse(SyncScheduleSettings.DEFAULT.chargingOnly)
    }

    @Test
    fun supportedIntervalsRoundTripByMinutes() {
        SyncInterval.entries.forEach { interval ->
            assertEquals(interval, SyncInterval.fromMinutes(interval.minutes))
            assertTrue(interval.minutes >= 15)
        }
    }

    @Test
    fun unknownOrMissingIntervalFallsBackToFifteenMinutes() {
        assertEquals(SyncInterval.EVERY_15_MINUTES, SyncInterval.fromMinutes(null))
        assertEquals(SyncInterval.EVERY_15_MINUTES, SyncInterval.fromMinutes(0))
        assertEquals(SyncInterval.EVERY_15_MINUTES, SyncInterval.fromMinutes(45))
    }

    @Test
    fun settingsCopyCanExpressNetworkAndChargingConstraintsTogether() {
        val settings = SyncScheduleSettings(
            interval = SyncInterval.EVERY_6_HOURS,
            wifiOnly = true,
            chargingOnly = true
        )

        assertEquals(360, settings.interval.minutes)
        assertTrue(settings.wifiOnly)
        assertTrue(settings.chargingOnly)
    }
}
