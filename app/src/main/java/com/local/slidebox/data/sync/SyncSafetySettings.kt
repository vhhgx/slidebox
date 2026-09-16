package com.local.slidebox.data.sync

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.syncSafetyPreferencesDataStore by preferencesDataStore(name = "sync_safety_preferences")

enum class SyncTrashRetention(val days: Int) {
    SEVEN_DAYS(7),
    THIRTY_DAYS(30),
    NINETY_DAYS(90);

    fun displayLabel(): String = when (this) {
        SEVEN_DAYS -> "7 天"
        THIRTY_DAYS -> "30 天"
        NINETY_DAYS -> "90 天"
    }

    companion object {
        fun fromDays(days: Int?): SyncTrashRetention =
            entries.firstOrNull { it.days == days } ?: THIRTY_DAYS
    }
}

data class SyncSafetySettings(
    val deletionGuardEnabled: Boolean = true,
    val maxDeleteCount: Int = DEFAULT_MAX_DELETE_COUNT,
    val maxDeletePercent: Int = DEFAULT_MAX_DELETE_PERCENT,
    val trashRetention: SyncTrashRetention = SyncTrashRetention.THIRTY_DAYS
) {
    fun normalized(): SyncSafetySettings = copy(
        maxDeleteCount = maxDeleteCount.coerceIn(MIN_DELETE_COUNT, MAX_DELETE_COUNT),
        maxDeletePercent = maxDeletePercent.coerceIn(MIN_DELETE_PERCENT, MAX_DELETE_PERCENT)
    )

    companion object {
        const val MIN_DELETE_COUNT = 5
        const val MAX_DELETE_COUNT = 100
        const val DEFAULT_MAX_DELETE_COUNT = 20
        const val MIN_DELETE_PERCENT = 5
        const val MAX_DELETE_PERCENT = 100
        const val DEFAULT_MAX_DELETE_PERCENT = 25
        val DEFAULT = SyncSafetySettings()
    }
}

object SyncSafetyPreferences {
    private val deletionGuardEnabledKey = booleanPreferencesKey("deletion_guard_enabled")
    private val maxDeleteCountKey = intPreferencesKey("max_delete_count")
    private val maxDeletePercentKey = intPreferencesKey("max_delete_percent")
    private val trashRetentionDaysKey = intPreferencesKey("trash_retention_days")

    fun observe(context: Context): Flow<SyncSafetySettings> =
        context.syncSafetyPreferencesDataStore.data.map { preferences ->
            SyncSafetySettings(
                deletionGuardEnabled = preferences[deletionGuardEnabledKey] ?: true,
                maxDeleteCount = preferences[maxDeleteCountKey]
                    ?: SyncSafetySettings.DEFAULT_MAX_DELETE_COUNT,
                maxDeletePercent = preferences[maxDeletePercentKey]
                    ?: SyncSafetySettings.DEFAULT_MAX_DELETE_PERCENT,
                trashRetention = SyncTrashRetention.fromDays(preferences[trashRetentionDaysKey])
            ).normalized()
        }

    suspend fun get(context: Context): SyncSafetySettings = observe(context).first()

    suspend fun set(context: Context, settings: SyncSafetySettings) {
        val normalized = settings.normalized()
        context.syncSafetyPreferencesDataStore.edit { preferences ->
            preferences[deletionGuardEnabledKey] = normalized.deletionGuardEnabled
            preferences[maxDeleteCountKey] = normalized.maxDeleteCount
            preferences[maxDeletePercentKey] = normalized.maxDeletePercent
            preferences[trashRetentionDaysKey] = normalized.trashRetention.days
        }
    }
}
