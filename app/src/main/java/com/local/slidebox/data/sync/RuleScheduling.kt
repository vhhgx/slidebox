package com.local.slidebox.data.sync

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** Independent of Android, so alarms and time zone changes can be exercised deterministically. */
internal data class RuleConditions(
    val connected: Boolean,
    val wifi: Boolean,
    val ssid: String?,
    val unmetered: Boolean,
    val charging: Boolean,
    val vpn: Boolean,
    val roaming: Boolean
)

internal enum class WakeReason { GLOBAL, CUSTOM, MEDIA, EVENT }

internal object RuleScheduling {
    fun eligible(rule: SyncRule, globalEnabled: Boolean): Boolean {
        if (!rule.active || !rule.mode.runsInBackground()) return false
        return when (rule.options.frequency) {
            RuleFrequency.GLOBAL -> globalEnabled
            RuleFrequency.MANUAL -> false
            else -> true
        }
    }

    fun allowed(rule: SyncRule, global: SyncScheduleSettings, conditions: RuleConditions): Boolean {
        val o = rule.options
        if (!conditions.connected || (!o.roaming && conditions.roaming) ||
            (o.vpn && !conditions.vpn) || (o.charging && !conditions.charging)) return false
        if (o.frequency == RuleFrequency.GLOBAL) {
            if (global.wifiOnly && (!conditions.wifi || !conditions.unmetered)) return false
            if (global.chargingOnly && !conditions.charging) return false
        }
        return when (o.network) {
            RuleNetwork.ANY -> true
            RuleNetwork.WIFI -> conditions.wifi
            RuleNetwork.UNMETERED -> conditions.unmetered
            RuleNetwork.SSID -> conditions.wifi && !o.ssid.isBlank() && conditions.ssid == o.ssid
        }
    }

    fun due(rule: SyncRule, wake: WakeReason, now: Long, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        val o = rule.options
        if (!rule.active || rule.mode.moving || o.frequency == RuleFrequency.MANUAL) return false
        when (wake) {
            WakeReason.MEDIA -> return o.instant && !rule.mode.inbound
            WakeReason.EVENT -> return true
            WakeReason.GLOBAL -> return o.frequency == RuleFrequency.GLOBAL
            WakeReason.CUSTOM -> Unit
        }
        val last = rule.lastSyncAt?.takeIf { it <= now } ?: 0L
        return when (o.frequency) {
            RuleFrequency.QUARTER -> now - last >= 15L * 60_000 - 30_000
            RuleFrequency.HOURLY -> now - last >= 60L * 60_000 - 30_000
            RuleFrequency.DAILY, RuleFrequency.WEEKLY -> {
                val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
                // Include yesterday for a job deferred across midnight by Android.
                (0L..1L).any { ago ->
                    val day = today.minusDays(ago)
                    (o.frequency != RuleFrequency.WEEKLY || day.dayOfWeek.value in o.days) && o.times.any { time ->
                        val scheduled = day.atTime(LocalTime.parse(time)).atZone(zone).toInstant().toEpochMilli()
                        scheduled > last && now - scheduled in 0L until 2 * 3_600_000L
                    }
                }
            }
            else -> false
        }
    }
}
