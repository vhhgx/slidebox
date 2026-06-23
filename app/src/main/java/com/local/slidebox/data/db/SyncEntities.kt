package com.local.slidebox.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.local.slidebox.data.sync.SyncAccount
import com.local.slidebox.data.sync.SyncFileState
import com.local.slidebox.data.sync.SyncMode
import com.local.slidebox.data.sync.SyncProtocol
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
    indices = [Index(value = ["accountId", "targetId"], unique = true)]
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
    val enabled: Boolean,
    val lastSyncAt: Long?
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
    val lastSyncedAt: Long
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
    val message: String?,
    val createdAt: Long
)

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
    enabled = enabled,
    lastSyncAt = lastSyncAt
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
    enabled = enabled,
    lastSyncAt = lastSyncAt
)
