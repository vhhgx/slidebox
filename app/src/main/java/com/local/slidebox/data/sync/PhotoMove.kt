package com.local.slidebox.data.sync

import com.local.slidebox.data.db.SyncLogDetailEntity
import com.local.slidebox.data.sync.remote.normalizeRemotePath
import com.local.slidebox.data.sync.remote.remoteSyncFilePathSafetyError

internal val SyncRule.movesPhotos: Boolean
    get() = targetType == SyncTargetType.ALBUM && mode == SyncMode.PHONE_TO_REMOTE_MOVE

/**
 * A tap on "上传并回收" covers only the originals paired with new uploads in that album.
 * No other deletion, replacement, or independent trash operation inherits this action.
 */
internal fun SyncExecutionPlan.matchesPhotoMove(rule: SyncRule): Boolean {
    if (!rule.movesPhotos || errors.isNotEmpty()) return false
    val album = reviewedAlbums[rule.id] ?: return false
    val uploads = hashMapOf<String, SyncOperation>()
    val trash = hashMapOf<String, SyncOperation>()
    for (op in operations) {
        if (op.ruleId != rule.id || op.targetId != rule.targetId || op.accountId != rule.accountId ||
            op.destinationSize != null || op.destinationModifiedAt != null || op.replacedAlbumKey != null) return false
        when (op.type) {
            SyncOperationType.UPLOAD_LOCAL_TO_REMOTE -> {
                val source = op.sourcePath ?: return false
                val dest = op.destinationPath ?: return false
                if (op.riskType != SyncRiskType.COPY || op.prerequisiteOperationIds.isNotEmpty() ||
                    source !in album.idsByName || op.sourceModifiedAt == null || op.size < 0 ||
                    !SyncPathRules.isRemotePathUnderRoot(rule.remotePath, dest) ||
                    remoteSyncFilePathSafetyError(dest) != null || uploads.put(op.id, op) != null) return false
            }
            SyncOperationType.TRASH_LOCAL -> {
                val id = op.prerequisiteOperationIds.singleOrNull() ?: return false
                if (op.riskType != SyncRiskType.SOURCE_TRASH || op.destinationPath != null || trash.put(id, op) != null)
                    return false
            }
            SyncOperationType.WRITE_SNAPSHOT -> if (op.riskType != SyncRiskType.SNAPSHOT) return false
            else -> return false
        }
    }
    return uploads.isNotEmpty() && uploads.keys == trash.keys && uploads.all { (id, upload) ->
        val original = trash.getValue(id)
        original.sourcePath == upload.sourcePath && original.size == upload.size &&
            original.sourceModifiedAt == upload.sourceModifiedAt && original.displayName == upload.displayName
    }
}

/** Retry the exact failed copies from a log, never today's entire album or an old trash request. */
internal class FailedPhotoUploads(rule: SyncRule, rows: List<SyncLogDetailEntity>, val failedAt: Long) {
    val files = rows.associateBy { it.displayName }

    init {
        require(rule.movesPhotos && files.isNotEmpty() && files.size == rows.size && rows.all {
            it.ruleId == rule.id && it.accountId == rule.accountId && it.targetId == rule.targetId &&
                it.operationType == SyncOperationType.UPLOAD_LOCAL_TO_REMOTE.name &&
                it.status == SyncOperationStatus.FAILED.name && it.riskType == SyncRiskType.COPY.name &&
                it.displayName.isNotBlank() && it.sourcePath == it.displayName && it.sourceModifiedAt != null &&
                !it.destinationPath.isNullOrBlank()
        }) { "这条记录没有可单独重试的照片，未改动原图" }
    }

    fun checkDestination(name: String, path: String) {
        check(normalizeRemotePath(requireNotNull(files.getValue(name).destinationPath)) == path) {
            "上传目标已变化，请检查同步规则。原图已保留"
        }
    }
}
