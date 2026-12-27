package com.local.slidebox.data.sync

import com.local.slidebox.data.sync.remote.normalizeRemotePath
import java.util.UUID

val SyncMode.moving get() = this == SyncMode.PHONE_TO_REMOTE_MOVE || this == SyncMode.REMOTE_TO_PHONE_MOVE
val SyncMode.inbound get() = this == SyncMode.REMOTE_TO_PHONE_MOVE || this == SyncMode.REMOTE_TO_PHONE_BACKUP

internal fun SyncRuleDraft.asRule(existing: SyncRule? = null): SyncRule {
    val safeOptions = options.copy(
        name = options.name.trim(),
        ssid = options.ssid.trim(),
        times = options.times.distinct().sorted(),
        archive = if (mode == SyncMode.TWO_WAY) ArchiveMode.ORIGINAL else options.archive,
        frequency = if (mode.moving) RuleFrequency.MANUAL else options.frequency,
        instant = options.instant && !mode.inbound && !mode.moving,
        batch = options.batch && !mode.moving
    )
    return SyncRule(
        id ?: UUID.randomUUID().toString(), accountId, target.id, target.type, target.name,
        target.albumId, target.relativePath, target.treeUri, remotePath.trim(), mode, conflictPolicy,
        enabled = enabled && !options.archived, lastSyncAt = existing?.lastSyncAt, options = safeOptions
    )
}

internal fun SyncRule.validateOptions(): String? = when {
    options.invalid -> "规则配置损坏，请重新配置"
    targetType == SyncTargetType.ALBUM && FileKind.IMAGE !in options.filter.kinds ->
        "手机相册仅支持照片，请包含照片或改用系统目录"
    options.encryptionKey == SyncConfigSnapshot.KEY_REQUIRED && enabled -> "请在高级选项中重新填写恢复密钥"
    options.encryptionKey.isNotBlank() && mode != SyncMode.PHONE_TO_REMOTE_BACKUP -> "仅支持对上传备份加密"
    options.aiOnly && (mode != SyncMode.PHONE_TO_REMOTE_BACKUP || targetType != SyncTargetType.ALBUM) ->
        "请为 AI 截图归档选择截图相册和手机向远端备份"
    mode == SyncMode.TWO_WAY && options.archive != ArchiveMode.ORIGINAL -> "双向同步需保留原目录"
    else -> options.validate()
}

internal fun SyncRule.sameLocation(other: SyncRule) =
    accountId == other.accountId && targetId == other.targetId &&
        normalizeRemotePath(remotePath) == normalizeRemotePath(other.remotePath)

internal fun SyncRule.needsNewSnapshot(old: SyncRule): Boolean =
    !sameLocation(old) || mode != old.mode || targetType != old.targetType || albumId != old.albumId ||
        localRelativePath != old.localRelativePath || localTreeUri != old.localTreeUri ||
        options.archive != old.options.archive || options.encryptionKey != old.options.encryptionKey ||
        options.aiOnly != old.options.aiOnly || (mode == SyncMode.TWO_WAY && options.filter != old.options.filter)

internal fun List<SyncRule>.batchRules(): List<SyncRule> =
    filter { it.active && it.options.batch && !it.mode.moving }.sortedBy { it.options.priority }

internal fun SyncRule.storedSize(plainSize: Long): Long = if (options.encryptionKey.isEmpty()) plainSize
    else Math.addExact(plainSize, com.local.slidebox.data.sync.security.EncryptedCopy.OVERHEAD.toLong())

internal val SyncPreview.requiresReview: Boolean
    get() = hasBlockingErrors() || deletionItems.isNotEmpty() || conflictItems.isNotEmpty() ||
        deletionGuard.requiresConfirmation || operations.any {
            it.destinationSize != null || it.riskType == SyncRiskType.SOURCE_TRASH || it.riskType == SyncRiskType.CONFLICT
        }


/** Moving originals is explicit and always requires a reviewed manual run. */
internal fun SyncRule.forManualSync(): SyncRule = if (!movesPhotos) this else copy(
    options = options.copy(frequency = RuleFrequency.MANUAL, instant = false, batch = false)
)

/** Manual runs stop once after the scan. Snapshot bookkeeping alone needs no prompt. */
internal fun SyncExecutionPlan.needsDecision(): Boolean = oneWayConflicts.isNotEmpty() || operations.any {
    it.type != SyncOperationType.WRITE_SNAPSHOT
}

// Only new uploads can reuse the scan. Source identity and the destination are checked
// again per file by syncOneWayCopies and stagedUpload before anything is committed.
internal fun SyncExecutionPlan.canReuseUploads(rules: List<SyncRule>): Boolean =
    errors.isEmpty() && oneWayConflicts.isEmpty() && summary.uploads > 0 &&
        rules.all { it.mode == SyncMode.PHONE_TO_REMOTE_BACKUP && !it.options.aiOnly } &&
        operations.all { op ->
            op.type == SyncOperationType.WRITE_SNAPSHOT ||
                (op.type == SyncOperationType.UPLOAD_LOCAL_TO_REMOTE && op.riskType == SyncRiskType.COPY &&
                    op.destinationSize == null && op.destinationModifiedAt == null &&
                    op.conflictPath == null && op.replacedAlbumKey == null && op.sourceModifiedAt != null)
        }
