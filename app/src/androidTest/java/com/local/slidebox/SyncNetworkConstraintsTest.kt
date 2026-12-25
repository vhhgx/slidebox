package com.local.slidebox

import android.annotation.SuppressLint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.NetworkType
import com.local.slidebox.data.sync.EventTrigger
import com.local.slidebox.data.sync.RuleConditions
import com.local.slidebox.data.sync.RuleNetwork
import com.local.slidebox.data.sync.RuleScheduler
import com.local.slidebox.data.sync.RuleScheduling
import com.local.slidebox.data.sync.SyncAdvanced
import com.local.slidebox.data.sync.SyncMode
import com.local.slidebox.data.sync.SyncRule
import com.local.slidebox.data.sync.SyncRuleOptions
import com.local.slidebox.data.sync.SyncScheduleSettings
import com.local.slidebox.data.sync.SyncScheduler
import com.local.slidebox.data.sync.SyncTargetType
import com.local.slidebox.data.sync.WakeReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SyncNetworkConstraintsTest {
    // Inspect requests before enqueueing so this test never starts a real sync.
    @SuppressLint("RestrictedApi")
    @Test fun allFourRequestsCarryTheGlobalNetworkConstraint() {
        val event = SyncAdvanced(automation = true, trigger = EventTrigger.OPEN)
        val rule = SyncRule("rule", "account", "target", SyncTargetType.ALBUM, "相册", "id",
            "DCIM/Camera/", null, "/backup", SyncMode.PHONE_TO_REMOTE_BACKUP, enabled = true,
            lastSyncAt = null, options = SyncRuleOptions(instant = true, network = RuleNetwork.ANY))
        val wifi = RuleConditions(connected = true, wifi = true, ssid = "home", unmetered = true,
            charging = true, vpn = false, roaming = false)
        val mobile = wifi.copy(wifi = false, ssid = null)
        val offline = mobile.copy(connected = false, unmetered = false)
        for (wifiOnly in listOf(true, false)) {
            val settings = SyncScheduleSettings(wifiOnly = wifiOnly)
            val expected = if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
            val networks = listOf(
                wifi.copy(unmetered = false) to !wifiOnly,
                wifi to true,
                mobile to !wifiOnly,
                offline to false
            )
            val requests = listOf(
                Triple("periodic", WakeReason.GLOBAL, SyncScheduler.periodicRequest(settings)),
                Triple("immediate", WakeReason.GLOBAL, SyncScheduler.immediateRequest(settings)),
                Triple("media", WakeReason.MEDIA, RuleScheduler.wakeRequest(WakeReason.MEDIA, settings, listOf(rule))),
                Triple("event", WakeReason.EVENT, RuleScheduler.wakeRequest(WakeReason.EVENT, settings, listOf(rule), event))
            )
            for ((trigger, expectedReason, request) in requests) {
                assertEquals(trigger, expected, request.workSpec.constraints.requiredNetworkType)
                val input = request.workSpec.input
                val reason = WakeReason.valueOf(input.getString(RuleScheduler.REASON) ?: WakeReason.GLOBAL.name)
                assertEquals(trigger, expectedReason, reason)
                if (reason == WakeReason.EVENT) {
                    assertEquals(trigger, event.trigger.name, input.getString(RuleScheduler.EVENT))
                }
                assertTrue(trigger, RuleScheduling.due(rule, reason, System.currentTimeMillis()))
                for ((network, allowed) in networks) {
                    assertEquals("$trigger wifiOnly=$wifiOnly $network", allowed,
                        RuleScheduling.allowed(rule, settings, network))
                }
            }
        }
    }
}
