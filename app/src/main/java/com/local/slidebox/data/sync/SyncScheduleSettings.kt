package com.local.slidebox.data.sync

/**
 * Supported intervals for background two-way synchronization.
 * WorkManager requires periodic work to run at least every 15 minutes, so all
 * values intentionally stay at or above that lower bound.
 */
enum class SyncInterval(val minutes: Int) {
    EVERY_15_MINUTES(15),
    EVERY_30_MINUTES(30),
    EVERY_HOUR(60),
    EVERY_6_HOURS(360);

    companion object {
        /** Returns the matching interval, or the original default for unknown data. */
        fun fromMinutes(minutes: Int?): SyncInterval =
            entries.firstOrNull { it.minutes == minutes } ?: EVERY_15_MINUTES
    }
}

/** Persisted options used when scheduling background two-way synchronization. */
data class SyncScheduleSettings(
    val interval: SyncInterval = SyncInterval.EVERY_15_MINUTES,
    val wifiOnly: Boolean = false,
    val chargingOnly: Boolean = false
) {
    companion object {
        val DEFAULT = SyncScheduleSettings()
    }
}
