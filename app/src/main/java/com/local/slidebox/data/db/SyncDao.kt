package com.local.slidebox.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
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

    @Query(
        "DELETE FROM sync_file_states WHERE ruleId IN (SELECT id FROM sync_rules WHERE accountId = :accountId)"
    )
    suspend fun deleteFileStatesForAccount(accountId: String)

    @Query("DELETE FROM sync_rules WHERE accountId = :accountId")
    suspend fun deleteRulesForAccount(accountId: String)

    @Query("DELETE FROM sync_accounts WHERE id = :accountId")
    suspend fun deleteAccountById(accountId: String)

    @Transaction
    suspend fun deleteCascade(accountId: String) {
        deleteFileStatesForAccount(accountId)
        deleteRulesForAccount(accountId)
        deleteAccountById(accountId)
    }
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
    suspend fun allRules(): List<SyncRuleEntity>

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

    @Query("DELETE FROM sync_file_states WHERE ruleId = :ruleId")
    suspend fun clearFileStates(ruleId: String)

    @Transaction
    suspend fun upsertResettingState(rule: SyncRuleEntity, resetState: Boolean) {
        if (resetState) clearFileStates(rule.id)
        upsert(rule)
    }

    @Delete
    suspend fun delete(rule: SyncRuleEntity)

    @Transaction
    suspend fun deleteAndClear(rule: SyncRuleEntity) {
        clearFileStates(rule.id)
        delete(rule)
    }

    @Query("DELETE FROM sync_rules WHERE accountId = :accountId")
    suspend fun deleteForAccount(accountId: String)

    @Query("UPDATE sync_rules SET enabled = :enabled WHERE targetId = :targetId")
    suspend fun setEnabledForTarget(targetId: String, enabled: Boolean): Int

    @Query("DELETE FROM sync_rules WHERE accountId = :accountId AND targetId = :targetId")
    suspend fun deleteForAccountAndTarget(accountId: String, targetId: String)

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

    @Transaction
    suspend fun replaceForRule(ruleId: String, states: List<SyncFileStateEntity>) {
        clearForRule(ruleId)
        if (states.isNotEmpty()) upsertAll(states)
    }
}

@Dao
interface SyncLogDao {
    // Keep every actionable trash authorization reachable even after its log ages out.
    @Query(
        """
        SELECT * FROM (
            SELECT * FROM sync_logs ORDER BY createdAt DESC LIMIT :limit
        )
        UNION
        SELECT * FROM sync_logs WHERE id IN (
            SELECT logId FROM sync_trash_records
            WHERE status = 'PENDING_AUTHORIZATION' AND logId IS NOT NULL
        )
        ORDER BY createdAt DESC
        """
    )
    fun observeLogs(limit: Int = 50): Flow<List<SyncLogEntity>>

    // Existing logs already store the real error per operation, even when the run message
    // was overwritten after MediaStore confirmation. Never load all successful rows for the list.
    @Query("""
        SELECT logId, COUNT(*) AS failed,
            SUM(CASE WHEN operationType = 'UPLOAD_LOCAL_TO_REMOTE' THEN 1 ELSE 0 END) AS uploads,
            SUM(CASE WHEN operationType = 'DOWNLOAD_REMOTE_TO_LOCAL' THEN 1 ELSE 0 END) AS downloads,
            MIN(message) AS reason,
            CASE WHEN COUNT(DISTINCT ruleId) = 1 THEN MIN(ruleId) ELSE NULL END AS ruleId
        FROM sync_log_details
        WHERE logId IN (SELECT id FROM sync_logs ORDER BY createdAt DESC LIMIT :limit)
          AND status = 'FAILED'
        GROUP BY logId
    """)
    fun observeFailureCounts(limit: Int = 50): Flow<List<com.local.slidebox.data.sync.SyncFailureCount>>

    @Query("SELECT * FROM sync_log_details WHERE logId = :logId ORDER BY sortOrder ASC")
    suspend fun getDetailsForLog(logId: String): List<SyncLogDetailEntity>

    @Query("""SELECT * FROM sync_log_details WHERE logId = :logId AND status = 'FAILED'
        AND operationType = 'UPLOAD_LOCAL_TO_REMOTE' ORDER BY sortOrder ASC""")
    suspend fun failedUploads(logId: String): List<SyncLogDetailEntity>

    @Query("SELECT * FROM sync_logs WHERE id = :logId")
    suspend fun getLog(logId: String): SyncLogEntity?

    @Query(
        """
        UPDATE sync_trash_records
        SET logId = :logId,
            updatedAt = :updatedAt
        WHERE operationId IN (:operationIds)
          AND status != 'PENDING_AUTHORIZATION'
        """
    )
    suspend fun attachLog(
        logId: String,
        operationIds: List<String>,
        updatedAt: Long
    ): Int

    @Query("""
        UPDATE sync_trash_records SET logId = :logId, updatedAt = :updatedAt
        WHERE operationId IN (:operationIds) AND side = 'LOCAL_MEDIA'
          AND status = 'PENDING_AUTHORIZATION' AND authorizationBatchId IS NOT NULL AND logId IS NULL
    """)
    suspend fun attachPendingLog(logId: String, operationIds: List<String>, updatedAt: Long): Int

    @Transaction
    suspend fun insertRun(log: SyncLogEntity, details: List<SyncLogDetailEntity>, trashIds: List<String>) {
        insert(log)
        if (details.isNotEmpty()) insertDetails(details)
        val pending = details.asSequence()
            .filter { it.operationType == "TRASH_LOCAL" && it.status == "PENDING_AUTHORIZATION" }
            .map { it.operationId }.toSet()
        check(pending.size == log.pendingAuthorization) { "回收授权明细与待处理数量不一致" }
        pending.chunked(400).forEach { ids ->
            check(attachPendingLog(log.id, ids, log.createdAt) == ids.size) { "待授权批次与日志关联失败" }
        }
        trashIds.filterNot { it in pending }.chunked(400).forEach { ids ->
            attachLog(log.id, ids, log.createdAt)
        }
    }

    @Transaction
    suspend fun saveAuthorizationResult(log: SyncLogEntity, changes: List<SyncLogDetailEntity>) {
        insertDetails(changes)
        insert(log)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: SyncLogEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDetails(details: List<SyncLogDetailEntity>)
}

@Dao
interface SyncTrashDao {
    @Query("SELECT * FROM sync_trash_records ORDER BY COALESCE(trashedAt, createdAt) DESC, createdAt DESC")
    fun observeAll(): Flow<List<SyncTrashRecordEntity>>

    @Query(
        """
        SELECT * FROM sync_trash_records
        WHERE status IN ('MOVING', 'PENDING_AUTHORIZATION', 'AVAILABLE', 'RESTORING', 'PENDING_RESTORE_AUTHORIZATION', 'PURGING')
        ORDER BY COALESCE(trashedAt, createdAt) DESC, createdAt DESC
        """
    )
    fun observeActive(): Flow<List<SyncTrashRecordEntity>>

    @Query("SELECT * FROM sync_trash_records WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): SyncTrashRecordEntity?

    @Query("SELECT * FROM sync_trash_records WHERE operationId = :operationId LIMIT 1")
    suspend fun getByOperationId(operationId: String): SyncTrashRecordEntity?

    @Query("SELECT * FROM sync_trash_records WHERE operationId IN (:operationIds)")
    suspend fun getByOperationIds(operationIds: List<String>): List<SyncTrashRecordEntity>

    @Upsert
    suspend fun upsertAll(records: List<SyncTrashRecordEntity>)

    @Query(
        """
        SELECT * FROM sync_trash_records
        WHERE authorizationBatchId = :authorizationBatchId
        ORDER BY createdAt ASC
        """
    )
    suspend fun getByAuthorizationBatchId(authorizationBatchId: String): List<SyncTrashRecordEntity>

    @Query(
        """
        SELECT COUNT(*) FROM sync_trash_records
        WHERE accountId = :accountId
          AND side = 'REMOTE'
          AND (
            status IN ('MOVING', 'PENDING_AUTHORIZATION', 'AVAILABLE', 'RESTORING', 'PENDING_RESTORE_AUTHORIZATION', 'PURGING')
            OR (status = 'FAILED' AND trashPath IS NOT NULL)
          )
        """
    )
    suspend fun countProtectedRemoteTrash(accountId: String): Int

    @Query(
        """
        UPDATE sync_trash_records
        SET expiresAt = trashedAt + :retentionMillis
        WHERE side IN ('REMOTE', 'LOCAL_TREE')
          AND trashedAt IS NOT NULL
          AND status IN ('AVAILABLE', 'RESTORING', 'PURGING')
          AND (expiresAt IS NULL OR expiresAt != trashedAt + :retentionMillis)
        """
    )
    suspend fun updateActiveRetention(retentionMillis: Long): Int

    @Upsert
    suspend fun upsert(record: SyncTrashRecordEntity)

    @Query(
        """
        UPDATE sync_trash_records
        SET status = :newStatus,
            updatedAt = :updatedAt,
            lastError = :lastError
        WHERE id = :id AND status = :expectedStatus
        """
    )
    suspend fun compareAndSetStatus(
        id: String,
        expectedStatus: String,
        newStatus: String,
        updatedAt: Long,
        lastError: String? = null
    ): Int

    @Query(
        """
        UPDATE sync_trash_records
        SET status = :newStatus,
            updatedAt = :updatedAt,
            lastError = :lastError
        WHERE authorizationBatchId = :authorizationBatchId
          AND status = :expectedStatus
        """
    )
    suspend fun compareAndSetAuthorizationBatchStatus(
        authorizationBatchId: String,
        expectedStatus: String,
        newStatus: String,
        updatedAt: Long,
        lastError: String? = null
    ): Int

    @Query(
        """
        SELECT * FROM sync_trash_records
        WHERE status = 'AVAILABLE'
          AND expiresAt IS NOT NULL
          AND expiresAt <= :now
        ORDER BY expiresAt ASC, id ASC
        LIMIT :limit
        """
    )
    suspend fun getExpiredAvailable(now: Long, limit: Int = 100): List<SyncTrashRecordEntity>

    @Query(
        """
        SELECT * FROM sync_trash_records
        WHERE status = 'AVAILABLE'
          AND expiresAt IS NOT NULL
          AND expiresAt <= :now
          AND (
            expiresAt > :afterExpiresAt
            OR (expiresAt = :afterExpiresAt AND id > :afterId)
          )
        ORDER BY expiresAt ASC, id ASC
        LIMIT :limit
        """
    )
    suspend fun getExpiredAvailableAfter(
        now: Long,
        afterExpiresAt: Long,
        afterId: String,
        limit: Int = 100
    ): List<SyncTrashRecordEntity>

    @Query("""
        SELECT t.operationId FROM sync_trash_records AS t
        WHERE t.side = 'LOCAL_MEDIA' AND t.status = 'PENDING_AUTHORIZATION'
          AND NOT EXISTS (
              SELECT 1 FROM sync_logs AS l JOIN sync_log_details AS d ON d.logId = l.id
              WHERE l.id = t.logId AND l.pendingAuthorization > 0 AND l.pendingAuthorizationResolved = 0
                AND d.operationId = t.operationId AND d.operationType = 'TRASH_LOCAL'
                AND d.status = 'PENDING_AUTHORIZATION'
          )
    """)
    suspend fun unlinkedMediaOperationIds(): List<String>
}
