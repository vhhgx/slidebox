package com.local.slidebox.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.local.slidebox.data.sync.SyncAccount
import com.local.slidebox.data.sync.SyncConflictPolicy
import com.local.slidebox.data.sync.SyncFileState
import com.local.slidebox.data.sync.SyncMode
import com.local.slidebox.data.sync.SyncRuleOptions
import com.local.slidebox.data.sync.SyncOperationResult
import com.local.slidebox.data.sync.SyncOperationStatus
import com.local.slidebox.data.sync.SyncOperationType
import com.local.slidebox.data.sync.SyncProtocol
import com.local.slidebox.data.sync.SyncRiskType
import com.local.slidebox.data.sync.SyncRule
import com.local.slidebox.data.sync.SyncRunStatus
import com.local.slidebox.data.sync.SyncTarget
import com.local.slidebox.data.sync.SyncTargetType

@Entity(tableName = "sync_accounts")
data class SyncAccountEntity(
    @PrimaryKey val id: String,
    val name: String,
    val protocol: String,
    val host: String,
    val port: Int,
    val share: String?,
    val domain: String?,
    val username: String,
    val encryptedPassword: String,
    val defaultRemoteRoot: String?,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(tableName = "sync_targets")
data class SyncTargetEntity(
    @PrimaryKey val id: String,
    val type: String,
    val name: String,
    val albumId: String?,
    val relativePath: String?,
    val treeUri: String?,
    val createdAt: Long
)

@Entity(
    tableName = "sync_rules",
    indices = [Index(value = ["accountId", "targetId"])]
)
data class SyncRuleEntity(
    @PrimaryKey val id: String,
    val accountId: String,
    val targetId: String,
    val targetType: String,
    val targetName: String,
    val albumId: String?,
    val localRelativePath: String?,
    val localTreeUri: String?,
    val remotePath: String,
    val mode: String,
    @ColumnInfo(defaultValue = "KEEP_BOTH")
    val conflictPolicy: String = SyncConflictPolicy.KEEP_BOTH.name,
    val enabled: Boolean,
    val lastSyncAt: Long?,
    @ColumnInfo(defaultValue = "'{}'") val optionsJson: String = "{}"
)

@Entity(
    tableName = "sync_file_states",
    indices = [Index(value = ["ruleId", "remotePath"], unique = true)]
)
data class SyncFileStateEntity(
    @PrimaryKey val id: String,
    val ruleId: String,
    val localKey: String?,
    val remotePath: String,
    val displayName: String,
    val size: Long,
    val modifiedAt: Long,
    val contentHash: String?,
    val lastSyncedAt: Long,
    val remoteModifiedAt: Long? = null
)

@Entity(tableName = "sync_logs")
data class SyncLogEntity(
    @PrimaryKey val id: String,
    val accountId: String?,
    val targetId: String?,
    val status: String,
    val uploads: Int,
    val downloads: Int,
    val localTrash: Int,
    val remoteTrash: Int,
    val deletes: Int,
    val conflicts: Int,
    val skipped: Int,
    @ColumnInfo(defaultValue = "0")
    val pendingAuthorization: Int = 0,
    @ColumnInfo(defaultValue = "0")
    val pendingAuthorizationResolved: Boolean = false,
    val message: String?,
    val createdAt: Long
)

@Entity(
    tableName = "sync_log_details",
    indices = [Index(value = ["logId"])]
)
data class SyncLogDetailEntity(
    @PrimaryKey val id: String,
    val logId: String,
    val sortOrder: Int,
    val operationId: String,
    val ruleId: String,
    val accountId: String,
    val accountName: String?,
    val targetId: String,
    val targetName: String,
    val operationType: String,
    val riskType: String,
    val status: String,
    val displayName: String,
    val sourcePath: String?,
    val destinationPath: String?,
    val size: Long,
    val prerequisiteOperationIds: String,
    val message: String?,
    val sourceModifiedAt: Long? = null
)

@Entity(
    tableName = "sync_trash_records",
    indices = [
        Index(value = ["operationId"], unique = true),
        Index(value = ["logId"]),
        Index(value = ["status", "expiresAt"]),
        Index(value = ["accountId"]),
        Index(value = ["authorizationBatchId"])
    ]
)
data class SyncTrashRecordEntity(
    @PrimaryKey val id: String,
    val operationId: String,
    val authorizationBatchId: String?,
    val logId: String?,
    val side: String,
    val accountId: String,
    val accountName: String?,
    val ruleId: String,
    val ruleName: String?,
    val targetId: String,
    val targetName: String,
    val treeUri: String?,
    val originalPath: String,
    val trashPath: String?,
    val restoredPath: String?,
    val displayName: String,
    val size: Long,
    val contentHash: String?,
    val status: String,
    val createdAt: Long,
    val trashedAt: Long?,
    val expiresAt: Long?,
    val restoredAt: Long?,
    val purgedAt: Long?,
    val updatedAt: Long,
    val lastError: String?
)

fun SyncOperationResult.shouldPersistAsLogDetail(): Boolean =
    status != SyncOperationStatus.SUCCESS || operation.type == SyncOperationType.CONFLICT_COPY

fun List<SyncOperationResult>.toLogDetailEntities(logId: String): List<SyncLogDetailEntity> {
    val uniqueResults = distinctBy { it.operation }
    val resultsByOperationId = uniqueResults.associateBy { it.operation.id }
    val prerequisiteIds = uniqueResults
        .filter { it.status != SyncOperationStatus.SUCCESS && it.operation.riskType == SyncRiskType.SOURCE_TRASH }
        .flatMap { it.operation.prerequisiteOperationIds }
        .toSet()
    return uniqueResults
        .filter { result ->
            result.shouldPersistAsLogDetail() ||
                (result.operation.id in prerequisiteIds && resultsByOperationId[result.operation.id]?.status == SyncOperationStatus.SUCCESS)
        }
        .mapIndexed { index, result -> result.toLogDetailEntity(logId, index) }
}

fun SyncOperationResult.toLogDetailEntity(
    logId: String,
    sortOrder: Int
): SyncLogDetailEntity = SyncLogDetailEntity(
    id = "$logId:${operation.id}:$sortOrder",
    logId = logId,
    sortOrder = sortOrder,
    operationId = operation.id,
    ruleId = operation.ruleId,
    accountId = operation.accountId,
    accountName = operation.accountName,
    targetId = operation.targetId,
    targetName = operation.targetName,
    operationType = operation.type.name,
    riskType = operation.riskType.name,
    status = status.name,
    displayName = operation.displayName,
    sourcePath = operation.sourcePath,
    destinationPath = operation.destinationPath,
    size = operation.size,
    sourceModifiedAt = operation.sourceModifiedAt,
    prerequisiteOperationIds = operation.prerequisiteOperationIds.joinToString("\n"),
    message = message
)

fun SyncLogDetailEntity.toOperationResult(): SyncOperationResult? {
    val type = runCatching { SyncOperationType.valueOf(operationType) }.getOrNull() ?: return null
    val risk = runCatching { SyncRiskType.valueOf(riskType) }.getOrNull() ?: return null
    val operationStatus = runCatching { SyncOperationStatus.valueOf(status) }.getOrNull() ?: return null
    return SyncOperationResult(
        operation = com.local.slidebox.data.sync.SyncOperation(
            id = operationId,
            type = type,
            riskType = risk,
            ruleId = ruleId,
            accountId = accountId,
            accountName = accountName,
            targetId = targetId,
            targetName = targetName,
            sourcePath = sourcePath,
            destinationPath = destinationPath,
            displayName = displayName,
            size = size,
            sourceModifiedAt = sourceModifiedAt,
            prerequisiteOperationIds = prerequisiteOperationIds
                .lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toSet()
        ),
        status = operationStatus,
        message = message
    )
}

fun SyncAccountEntity.toModel(password: String): SyncAccount = SyncAccount(
    id = id,
    name = name,
    protocol = SyncProtocol.valueOf(protocol),
    host = host,
    port = port,
    share = share,
    domain = domain,
    username = username,
    password = password,
    defaultRemoteRoot = defaultRemoteRoot,
    createdAt = createdAt,
    updatedAt = updatedAt
)

fun SyncTargetEntity.toModel(): SyncTarget = SyncTarget(
    id = id,
    type = SyncTargetType.valueOf(type),
    name = name,
    albumId = albumId,
    relativePath = relativePath,
    treeUri = treeUri,
    createdAt = createdAt
)

fun SyncRuleEntity.toModel(): SyncRule = SyncRule(
    id = id,
    accountId = accountId,
    targetId = targetId,
    targetType = SyncTargetType.valueOf(targetType),
    targetName = targetName,
    albumId = albumId,
    localRelativePath = localRelativePath,
    localTreeUri = localTreeUri,
    remotePath = remotePath,
    mode = SyncMode.valueOf(mode),
    conflictPolicy = runCatching { SyncConflictPolicy.valueOf(conflictPolicy) }.getOrDefault(SyncConflictPolicy.KEEP_BOTH),
    enabled = enabled,
    lastSyncAt = lastSyncAt,
    options = SyncRuleOptions.decode(optionsJson)
)

fun SyncFileStateEntity.toModel(): SyncFileState = SyncFileState(
    id = id,
    ruleId = ruleId,
    localKey = localKey,
    remotePath = remotePath,
    displayName = displayName,
    size = size,
    modifiedAt = modifiedAt,
    contentHash = contentHash,
    lastSyncedAt = lastSyncedAt
)

fun SyncAccount.toEntity(encryptedPassword: String): SyncAccountEntity = SyncAccountEntity(
    id = id,
    name = name,
    protocol = protocol.name,
    host = host,
    port = port,
    share = share,
    domain = domain,
    username = username,
    encryptedPassword = encryptedPassword,
    defaultRemoteRoot = defaultRemoteRoot,
    createdAt = createdAt,
    updatedAt = updatedAt
)

fun SyncTarget.toEntity(): SyncTargetEntity = SyncTargetEntity(
    id = id,
    type = type.name,
    name = name,
    albumId = albumId,
    relativePath = relativePath,
    treeUri = treeUri,
    createdAt = createdAt
)

fun SyncRule.toEntity(): SyncRuleEntity = SyncRuleEntity(
    id = id,
    accountId = accountId,
    targetId = targetId,
    targetType = targetType.name,
    targetName = targetName,
    albumId = albumId,
    localRelativePath = localRelativePath,
    localTreeUri = localTreeUri,
    remotePath = remotePath,
    mode = mode.name,
    conflictPolicy = conflictPolicy.name,
    enabled = enabled,
    lastSyncAt = lastSyncAt,
    optionsJson = options.encode()
)
