package com.local.slidebox.data.sync

import android.app.PendingIntent

enum class SyncProtocol { SMB, FTP }

enum class SyncTargetType { ALBUM, LOCAL_DIRECTORY }

enum class SyncMode {
    PHONE_TO_REMOTE_MOVE,
    REMOTE_TO_PHONE_MOVE,
    TWO_WAY
}

enum class SyncRunStatus { IDLE, TESTING, PLANNING, RUNNING, COMPLETED, FAILED }

data class SyncAccount(
    val id: String,
    val name: String,
    val protocol: SyncProtocol,
    val host: String,
    val port: Int,
    val share: String?,
    val domain: String?,
    val username: String,
    val password: String,
    val defaultRemoteRoot: String?,
    val createdAt: Long,
    val updatedAt: Long
)

data class SyncTarget(
    val id: String,
    val type: SyncTargetType,
    val name: String,
    val albumId: String?,
    val relativePath: String?,
    val treeUri: String?,
    val createdAt: Long
)

data class SyncRule(
    val id: String,
    val accountId: String,
    val targetId: String,
    val targetType: SyncTargetType,
    val targetName: String,
    val albumId: String?,
    val localRelativePath: String?,
    val localTreeUri: String?,
    val remotePath: String,
    val mode: SyncMode,
    val enabled: Boolean,
    val lastSyncAt: Long?
)

data class SyncFileState(
    val id: String,
    val ruleId: String,
    val localKey: String?,
    val remotePath: String,
    val displayName: String,
    val size: Long,
    val modifiedAt: Long,
    val contentHash: String?,
    val lastSyncedAt: Long
)

data class SyncAccountDraft(
    val id: String? = null,
    val name: String,
    val protocol: SyncProtocol,
    val host: String,
    val port: Int,
    val share: String? = null,
    val domain: String? = null,
    val username: String,
    val password: String,
    val defaultRemoteRoot: String? = null
)

data class SyncRuleDraft(
    val accountId: String,
    val target: SyncTarget,
    val remotePath: String,
    val mode: SyncMode,
    val enabled: Boolean = true
)

data class SyncConnectionTestResult(
    val success: Boolean,
    val message: String
)

data class SyncPlanSummary(
    val uploads: Int = 0,
    val downloads: Int = 0,
    val localTrash: Int = 0,
    val remoteTrash: Int = 0,
    val deletes: Int = 0,
    val conflicts: Int = 0,
    val skipped: Int = 0
)


data class SyncPreview(
    val accountId: String?,
    val targetId: String?,
    val summary: SyncPlanSummary = SyncPlanSummary(),
    val warnings: List<String> = emptyList(),
    val errors: List<String> = emptyList()
)

data class SyncRunResult(
    val accountId: String?,
    val targetId: String?,
    val status: SyncRunStatus,
    val summary: SyncPlanSummary = SyncPlanSummary(),
    val message: String? = null,
    val errors: List<String> = emptyList(),
    val pendingTrashIntent: PendingIntent? = null,
    val pendingTrashCount: Int = 0
)
