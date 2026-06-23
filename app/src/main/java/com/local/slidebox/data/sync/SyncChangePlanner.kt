package com.local.slidebox.data.sync

enum class SyncChangeDecision {
    NONE,
    UPLOAD_LOCAL,
    DOWNLOAD_REMOTE,
    DOWNLOAD_REMOTE_AND_TRASH_LOCAL,
    DOWNLOAD_CONFLICT_COPY
}

object SyncChangePlanner {
    fun decide(
        targetType: SyncTargetType,
        localSize: Long,
        localModifiedAt: Long,
        remoteSize: Long,
        remoteModifiedAt: Long,
        oldSize: Long?,
        oldModifiedAt: Long?
    ): SyncChangeDecision {
        val hasSnapshot = oldSize != null && oldModifiedAt != null
        val localChanged = hasSnapshot && hasChanged(localSize, localModifiedAt, oldSize, oldModifiedAt)
        val remoteChanged = hasSnapshot && hasChanged(remoteSize, remoteModifiedAt, oldSize, oldModifiedAt)
        return when {
            localChanged && remoteChanged -> SyncChangeDecision.DOWNLOAD_CONFLICT_COPY
            localChanged && !remoteChanged -> SyncChangeDecision.UPLOAD_LOCAL
            remoteChanged && !localChanged -> remoteDownloadDecision(targetType)
            !hasSnapshot && hasDifferentContent(localSize, localModifiedAt, remoteSize, remoteModifiedAt) -> {
                if (localModifiedAt >= remoteModifiedAt) SyncChangeDecision.UPLOAD_LOCAL else remoteDownloadDecision(targetType)
            }
            else -> SyncChangeDecision.NONE
        }
    }

    private fun remoteDownloadDecision(targetType: SyncTargetType): SyncChangeDecision =
        if (targetType == SyncTargetType.ALBUM) {
            SyncChangeDecision.DOWNLOAD_REMOTE_AND_TRASH_LOCAL
        } else {
            SyncChangeDecision.DOWNLOAD_REMOTE
        }

    private fun hasChanged(size: Long, modifiedAt: Long, oldSize: Long, oldModifiedAt: Long): Boolean =
        size != oldSize || modifiedAt != oldModifiedAt

    private fun hasDifferentContent(leftSize: Long, leftModifiedAt: Long, rightSize: Long, rightModifiedAt: Long): Boolean =
        leftSize != rightSize || leftModifiedAt != rightModifiedAt
}
