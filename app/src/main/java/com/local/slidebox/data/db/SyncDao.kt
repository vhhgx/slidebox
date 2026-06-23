package com.local.slidebox.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SyncAccountDao {
    @Query("SELECT * FROM sync_accounts ORDER BY updatedAt DESC")
    fun observeAccounts(): Flow<List<SyncAccountEntity>>

    @Query("SELECT * FROM sync_accounts ORDER BY updatedAt DESC")
    suspend fun getAccounts(): List<SyncAccountEntity>

    @Query("SELECT * FROM sync_accounts WHERE id = :id LIMIT 1")
    suspend fun getAccount(id: String): SyncAccountEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(account: SyncAccountEntity)

    @Delete
    suspend fun delete(account: SyncAccountEntity)
}

@Dao
interface SyncTargetDao {
    @Query("SELECT * FROM sync_targets ORDER BY name COLLATE NOCASE")
    fun observeTargets(): Flow<List<SyncTargetEntity>>

    @Query("SELECT * FROM sync_targets ORDER BY name COLLATE NOCASE")
    suspend fun getTargets(): List<SyncTargetEntity>

    @Query("SELECT * FROM sync_targets WHERE id = :id LIMIT 1")
    suspend fun getTarget(id: String): SyncTargetEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(target: SyncTargetEntity)

    @Delete
    suspend fun delete(target: SyncTargetEntity)
}

@Dao
interface SyncRuleDao {
    @Query("SELECT * FROM sync_rules ORDER BY targetName COLLATE NOCASE")
    fun observeRules(): Flow<List<SyncRuleEntity>>

    @Query("SELECT * FROM sync_rules WHERE accountId = :accountId ORDER BY targetName COLLATE NOCASE")
    fun observeRulesForAccount(accountId: String): Flow<List<SyncRuleEntity>>

    @Query("SELECT * FROM sync_rules WHERE accountId = :accountId ORDER BY targetName COLLATE NOCASE")
    suspend fun getRulesForAccount(accountId: String): List<SyncRuleEntity>

    @Query("SELECT * FROM sync_rules WHERE targetId = :targetId AND enabled = 1 ORDER BY targetName COLLATE NOCASE")
    suspend fun getEnabledRulesForTarget(targetId: String): List<SyncRuleEntity>

    @Query("SELECT * FROM sync_rules WHERE accountId = :accountId AND targetId = :targetId LIMIT 1")
    suspend fun getRule(accountId: String, targetId: String): SyncRuleEntity?

    @Query("SELECT * FROM sync_rules WHERE id = :id LIMIT 1")
    suspend fun getRuleById(id: String): SyncRuleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: SyncRuleEntity)

    @Delete
    suspend fun delete(rule: SyncRuleEntity)

    @Query("DELETE FROM sync_rules WHERE accountId = :accountId")
    suspend fun deleteForAccount(accountId: String)

    @Query("UPDATE sync_rules SET lastSyncAt = :timestamp WHERE id = :ruleId")
    suspend fun markSynced(ruleId: String, timestamp: Long)
}

@Dao
interface SyncFileStateDao {
    @Query("SELECT * FROM sync_file_states WHERE ruleId = :ruleId")
    suspend fun getStatesForRule(ruleId: String): List<SyncFileStateEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(states: List<SyncFileStateEntity>)

    @Query("DELETE FROM sync_file_states WHERE ruleId = :ruleId")
    suspend fun clearForRule(ruleId: String)

    @Query("DELETE FROM sync_file_states WHERE ruleId IN (:ruleIds)")
    suspend fun clearForRules(ruleIds: List<String>)
}

@Dao
interface SyncLogDao {
    @Query("SELECT * FROM sync_logs ORDER BY createdAt DESC LIMIT :limit")
    fun observeLogs(limit: Int = 50): Flow<List<SyncLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: SyncLogEntity)
}
