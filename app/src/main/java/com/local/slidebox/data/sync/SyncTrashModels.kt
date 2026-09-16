package com.local.slidebox.data.sync

import android.app.PendingIntent
import com.local.slidebox.data.db.SyncTrashRecordEntity

enum class SyncTrashSide {
    LOCAL_MEDIA,
    LOCAL_TREE,
    REMOTE
}

enum class SyncTrashStatus {
    MOVING,
    PENDING_AUTHORIZATION,
    AVAILABLE,
    RESTORING,
    PENDING_RESTORE_AUTHORIZATION,
    PURGING,
    RESTORED,
    PURGED,
    CANCELLED,
    MISSING,
    FAILED
}

fun SyncTrashRecordEntity.sideValue(): SyncTrashSide? =
    runCatching { SyncTrashSide.valueOf(side) }.getOrNull()

fun SyncTrashRecordEntity.statusValue(): SyncTrashStatus? =
    runCatching { SyncTrashStatus.valueOf(status) }.getOrNull()

fun SyncTrashRecordEntity.isActiveTrash(): Boolean = when (statusValue()) {
    SyncTrashStatus.MOVING,
    SyncTrashStatus.PENDING_AUTHORIZATION,
    SyncTrashStatus.AVAILABLE,
    SyncTrashStatus.RESTORING,
    SyncTrashStatus.PENDING_RESTORE_AUTHORIZATION,
    SyncTrashStatus.PURGING -> true
    SyncTrashStatus.RESTORED,
    SyncTrashStatus.PURGED,
    SyncTrashStatus.CANCELLED,
    SyncTrashStatus.MISSING,
    SyncTrashStatus.FAILED,
    null -> false
}

data class SyncTrashActionResult(
    val success: Boolean,
    val message: String,
    val pendingIntent: PendingIntent? = null,
    val pendingRecordIds: Set<String> = emptySet()
)

data class SyncTrashCleanupResult(
    val purged: Int = 0,
    val failed: Int = 0,
    val errors: List<String> = emptyList(),
    val deferred: Boolean = false
) {
    val success: Boolean get() = failed == 0
}

internal fun retentionExpiry(now: Long, settings: SyncSafetySettings): Long =
    now + settings.trashRetention.days.toLong() * 24L * 60L * 60L * 1_000L
