package com.local.slidebox.data.sync

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.concurrent.TimeUnit

private val Context.syncPreferencesDataStore by preferencesDataStore(name = "sync_preferences")

// WorkManager can enforce cost, but only RuleScheduling.allowed can also check the transport.
internal fun SyncScheduleSettings.requiredNetworkType(
    reason: WakeReason,
    rules: List<SyncRule> = emptyList(),
    action: EventAction = EventAction.CHECK
): NetworkType {
    if (reason == WakeReason.EVENT && action != EventAction.CHECK) return NetworkType.NOT_REQUIRED
    if (!wifiOnly || reason == WakeReason.CUSTOM) return NetworkType.CONNECTED
    // A shared wake must not block independent rules. The worker checks each rule again.
    if (reason == WakeReason.MEDIA || reason == WakeReason.EVENT) {
        val now = System.currentTimeMillis()
        val hasIndependentRule = rules.any {
            RuleScheduling.eligible(it, globalEnabled = false) && RuleScheduling.due(it, reason, now)
        }
        if (hasIndependentRule) return NetworkType.CONNECTED
    }
    return NetworkType.UNMETERED
}

object SyncScheduler {
    private const val WORK_NAME = "slidebox-background-two-way-sync"
    private const val IMMEDIATE_WORK_NAME = "slidebox-background-two-way-sync-now"
    private val enabledKey = booleanPreferencesKey("background_two_way_sync_enabled")
    private val intervalMinutesKey = intPreferencesKey("background_two_way_sync_interval_minutes")
    private val wifiOnlyKey = booleanPreferencesKey("background_two_way_sync_wifi_only")
    private val chargingOnlyKey = booleanPreferencesKey("background_two_way_sync_charging_only")

    /**
     * Emits the persisted background-sync schedule. Missing or invalid values use
     * [SyncScheduleSettings.DEFAULT], preserving the original 15-minute behaviour.
     */
    fun observeScheduleSettings(context: Context): Flow<SyncScheduleSettings> =
        context.syncPreferencesDataStore.data.map { preferences ->
            SyncScheduleSettings(
                interval = SyncInterval.fromMinutes(preferences[intervalMinutesKey]),
                wifiOnly = preferences[wifiOnlyKey] ?: false,
                chargingOnly = preferences[chargingOnlyKey] ?: false
            )
        }

    suspend fun getScheduleSettings(context: Context): SyncScheduleSettings =
        observeScheduleSettings(context).first()

    /**
     * Persists all schedule options and updates an existing periodic job when
     * background sync is enabled. Changing options does not trigger an extra run.
     */
    suspend fun setScheduleSettings(context: Context, settings: SyncScheduleSettings) {
        context.syncPreferencesDataStore.edit { preferences ->
            preferences[intervalMinutesKey] = settings.interval.minutes
            preferences[wifiOnlyKey] = settings.wifiOnly
            preferences[chargingOnlyKey] = settings.chargingOnly
        }
        if (observeEnabled(context).first()) {
            enqueuePeriodic(context, settings)
        }
    }

    suspend fun setInterval(context: Context, interval: SyncInterval) {
        setScheduleSettings(context, getScheduleSettings(context).copy(interval = interval))
    }

    suspend fun setWifiOnly(context: Context, enabled: Boolean) {
        setScheduleSettings(context, getScheduleSettings(context).copy(wifiOnly = enabled))
    }

    suspend fun setChargingOnly(context: Context, enabled: Boolean) {
        setScheduleSettings(context, getScheduleSettings(context).copy(chargingOnly = enabled))
    }

    fun observeEnabled(context: Context): Flow<Boolean> =
        context.syncPreferencesDataStore.data.map { preferences -> preferences[enabledKey] ?: false }

    suspend fun setEnabled(context: Context, enabled: Boolean) {
        context.syncPreferencesDataStore.edit { preferences -> preferences[enabledKey] = enabled }
        if (enabled) {
            val settings = getScheduleSettings(context)
            enqueuePeriodic(context, settings)
            enqueueImmediate(context, settings)
        } else {
            cancel(context)
        }
    }

    /**
     * Backwards-compatible scheduling entry point using the original defaults.
     * New callers should use [schedulePersisted] or the explicit-settings
     * overload when they need persisted constraints.
     */
    fun schedule(context: Context) {
        enqueuePeriodic(context, SyncScheduleSettings.DEFAULT)
    }

    /** Schedules periodic work using the currently persisted options. */
    suspend fun schedulePersisted(context: Context) {
        enqueuePeriodic(context, getScheduleSettings(context))
    }

    fun schedule(context: Context, settings: SyncScheduleSettings) {
        enqueuePeriodic(context, settings)
    }

    private fun enqueuePeriodic(context: Context, settings: SyncScheduleSettings) {
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            periodicRequest(settings)
        )
    }

    internal fun periodicRequest(settings: SyncScheduleSettings) =
        PeriodicWorkRequestBuilder<SyncWorker>(settings.interval.minutes.toLong(), TimeUnit.MINUTES)
            // setEnabled separately schedules the first pass. Avoid two runs on activation.
            .setInitialDelay(settings.interval.minutes.toLong(), TimeUnit.MINUTES)
            .setConstraints(buildConstraints(settings))
            .setBackoffCriteria(
                androidx.work.BackoffPolicy.EXPONENTIAL,
                30,
                TimeUnit.SECONDS
            )
            .build()

    fun cancel(context: Context) {
        WorkManager.getInstance(context.applicationContext).apply {
            cancelUniqueWork(WORK_NAME)
            cancelUniqueWork(IMMEDIATE_WORK_NAME)
        }
    }

    private fun enqueueImmediate(context: Context, settings: SyncScheduleSettings) {
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            IMMEDIATE_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            immediateRequest(settings)
        )
    }

    internal fun immediateRequest(settings: SyncScheduleSettings) =
        OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(buildConstraints(settings))
            .setBackoffCriteria(
                androidx.work.BackoffPolicy.EXPONENTIAL,
                30,
                TimeUnit.SECONDS
            )
            .build()

    private fun buildConstraints(settings: SyncScheduleSettings): Constraints =
        Constraints.Builder()
            .setRequiredNetworkType(settings.requiredNetworkType(WakeReason.GLOBAL))
            .setRequiresCharging(settings.chargingOnly)
            .build()
}
