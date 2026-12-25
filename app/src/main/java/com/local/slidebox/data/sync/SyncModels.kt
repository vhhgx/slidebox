package com.local.slidebox.data.sync

import android.app.PendingIntent

enum class SyncProtocol(val label: String, val defaultPort: Int) {
    SMB("SMB", 445), WEBDAV("WebDAV", 443), FTP("FTP", 21)
}

enum class SyncTargetType { ALBUM, LOCAL_DIRECTORY }

enum class SyncMode {
    PHONE_TO_REMOTE_BACKUP,
    REMOTE_TO_PHONE_BACKUP,
    PHONE_TO_REMOTE_MOVE,
    REMOTE_TO_PHONE_MOVE,
    TWO_WAY
}

fun SyncMode.isBackupMode(): Boolean =
    this == SyncMode.PHONE_TO_REMOTE_BACKUP || this == SyncMode.REMOTE_TO_PHONE_BACKUP

fun SyncMode.runsInBackground(): Boolean =
    isBackupMode() || this == SyncMode.TWO_WAY

enum class SyncConflictPolicy {
    KEEP_BOTH,
    PREFER_LOCAL,
    PREFER_REMOTE,
    SKIP
}

enum class SyncConflictResolution {
    KEEP_BOTH,
    PREFER_LOCAL,
    PREFER_REMOTE,
    SKIP
}

fun SyncConflictPolicy.toResolution(): SyncConflictResolution = when (this) {
    SyncConflictPolicy.KEEP_BOTH -> SyncConflictResolution.KEEP_BOTH
    SyncConflictPolicy.PREFER_LOCAL -> SyncConflictResolution.PREFER_LOCAL
    SyncConflictPolicy.PREFER_REMOTE -> SyncConflictResolution.PREFER_REMOTE
    SyncConflictPolicy.SKIP -> SyncConflictResolution.SKIP
}

fun SyncConflictPolicy.toDisplayLabel(): String = when (this) {
    SyncConflictPolicy.KEEP_BOTH -> "保留两份"
    SyncConflictPolicy.PREFER_LOCAL -> "优先本地"
    SyncConflictPolicy.PREFER_REMOTE -> "优先远程"
    SyncConflictPolicy.SKIP -> "跳过冲突"
}

/**
 * Short, user-facing explanation of the side effects of each conflict policy.
 * Keep this next to the enum so the settings screen and any future conflict
 * detail surface cannot drift apart in their wording.
 */
fun SyncConflictPolicy.toDescription(): String = when (this) {
    SyncConflictPolicy.KEEP_BOTH ->
        "手机和 NAS 都保留：NAS 版本另存为 *_remote，手机版本上传为 *_local。"
    SyncConflictPolicy.PREFER_LOCAL ->
        "以手机版本为准，覆盖 NAS 上的同名文件。"
    SyncConflictPolicy.PREFER_REMOTE ->
        "以 NAS 版本为准；相册中的手机旧版本会进入回收站。"
    SyncConflictPolicy.SKIP ->
        "两边都不修改，等待你手动处理这个冲突。"
}

enum class SyncRunStatus {
    IDLE,
    TESTING,
    PLANNING,
    RUNNING,
    AWAITING_DELETION_APPROVAL,
    ORIGINALS_KEPT,
    COMPLETED,
    FAILED
}

enum class SyncProgressPhase {
    PLANNING,
    UPLOADING,
    DOWNLOADING,
    TRASHING_LOCAL,
    TRASHING_REMOTE,
    WRITING_SNAPSHOT,
    COMPLETED,
    FAILED,
    CANCELLED
}

data class SyncProgress(
    val currentTargetName: String? = null,
    val currentAccountName: String? = null,
    val phase: SyncProgressPhase = SyncProgressPhase.PLANNING,
    val completedOps: Int = 0,
    val totalOps: Int = 0,
    val completedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val currentFileName: String? = null,
    val canCancel: Boolean = true
)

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
    val conflictPolicy: SyncConflictPolicy = SyncConflictPolicy.KEEP_BOTH,
    val enabled: Boolean,
    val lastSyncAt: Long?,
    val options: SyncRuleOptions = SyncRuleOptions()
) {
    val displayName: String get() = options.name.ifBlank { targetName }
    val active: Boolean get() = enabled && !options.archived && !options.invalid

    fun toDraft() = SyncRuleDraft(
        accountId = accountId,
        target = SyncTarget(targetId, targetType, targetName, albumId, localRelativePath, localTreeUri, 0L),
        remotePath = remotePath, mode = mode, conflictPolicy = conflictPolicy, enabled = enabled,
        id = id, options = options
    )
}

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
    val passwordEndpoint: SyncRemoteEndpointIdentity?,
    val defaultRemoteRoot: String? = null
) {
    fun credentialsMatch(): Boolean =
        passwordEndpoint != null && passwordEndpoint == SyncRemoteEndpointIdentity.from(this)
}

data class SyncRuleDraft(
    val accountId: String,
    val target: SyncTarget,
    val remotePath: String,
    val mode: SyncMode,
    val conflictPolicy: SyncConflictPolicy = SyncConflictPolicy.KEEP_BOTH,
    val enabled: Boolean = true,
    val id: String? = null,
    val options: SyncRuleOptions = SyncRuleOptions()
)

data class SyncConnectionTestResult(
    val success: Boolean,
    val message: String
)

/**
 * A single conflict discovered while building a preview. The executor still
 * applies the rule-level policy; exposing these items lets the user inspect
 * exactly which files are affected before confirming a run.
 */
data class SyncConflictItem(
    val ruleId: String,
    val accountId: String,
    val accountName: String? = null,
    val targetId: String,
    val targetName: String,
    val displayName: String,
    val relativePath: String? = null,
    val policy: SyncConflictPolicy = SyncConflictPolicy.KEEP_BOTH
) {
    val selectionKey: String
        get() = SyncConflictSelection.key(ruleId, relativePath ?: displayName)
}

data class SyncDeletionItem(
    val ruleId: String,
    val accountId: String,
    val accountName: String? = null,
    val targetId: String,
    val targetName: String,
    val side: SyncTrashSide,
    val displayName: String,
    val sourcePath: String,
    val size: Long,
    val sourceModifiedAt: Long?
)

object SyncConflictSelection {
    fun key(ruleId: String, relativePath: String): String = "$ruleId\u0000$relativePath"

    fun resolve(
        ruleId: String,
        relativePath: String,
        defaultPolicy: SyncConflictPolicy,
        selections: Map<String, SyncConflictPolicy>
    ): SyncConflictPolicy = selections[key(ruleId, relativePath)] ?: defaultPolicy
}

data class SyncPlanSummary(
    val uploads: Int = 0,
    val downloads: Int = 0,
    val localTrash: Int = 0,
    val remoteTrash: Int = 0,
    val deletes: Int = 0,
    val conflicts: Int = 0,
    val skipped: Int = 0,
    val pendingAuthorization: Int = 0
)


data class SyncPreview(
    val accountId: String?,
    val targetId: String?,
    val summary: SyncPlanSummary = SyncPlanSummary(),
    val warnings: List<String> = emptyList(),
    val errors: List<String> = emptyList(),
    val conflictItems: List<SyncConflictItem> = emptyList(),
    val deletionItems: List<SyncDeletionItem> = emptyList(),
    val planFingerprint: String = "",
    val operations: List<SyncOperation> = emptyList(),
    val skippedFiles: List<SyncSkipItem> = emptyList(),
    val deletionGuard: SyncDeletionGuardDecision = SyncDeletionGuardDecision.NONE,
    val screenshotsToReview: Int = 0,
    val reviewedAlbums: Map<String, ReviewedAlbum> = emptyMap()
)

data class SyncRunResult(
    val accountId: String?,
    val targetId: String?,
    val status: SyncRunStatus,
    val summary: SyncPlanSummary = SyncPlanSummary(),
    val message: String? = null,
    val errors: List<String> = emptyList(),
    val pendingTrashIntent: PendingIntent? = null,
    val pendingTrashCount: Int = 0,
    val pendingTrashRequests: List<SyncPendingTrashRequest> = emptyList(),
    val operationResults: List<SyncOperationResult> = emptyList(),
    val retryPlan: SyncRetryPlan? = null,
    val deletionGuard: SyncDeletionGuardDecision = SyncDeletionGuardDecision.NONE,
    val screenshotsToReview: Int = 0,
    val deferredPhotos: Int = 0,
    val recheckRuleIds: Set<String> = emptySet(),
    val logId: String? = null
)

data class SyncPendingTrashRequest(
    val batchId: String,
    val pendingIntent: PendingIntent,
    val operationIds: Set<String>
) {
    val count: Int get() = operationIds.size
}
