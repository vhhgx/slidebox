package com.local.slidebox.data.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import java.util.concurrent.atomic.AtomicInteger

/** The key of a conflict is always the source path relative to its rule, even for renamed archives. */
internal class OneWayDestinations(
    private val rule: SyncRule,
    private val existing: Map<String, SourceFile>,
    private val choices: Map<String, SyncConflictPolicy>,
    private val accountName: String,
    private val conflicts: MutableList<SyncConflictItem>,
    private val skipped: MutableList<SyncSkipItem>
) {
    private val used = existing.keys.toMutableSet()
    private val reserved = hashSetOf<String>()

    data class Destination(val path: String, val replaced: SourceFile? = null, val conflict: String? = null)

    fun allocate(source: SourceFile, requested: String): Destination? {
        val prior = existing[requested]
        if (prior == null && requested !in used) return reserve(Destination(requested))
        // If two source paths map to the same archive name, neither can displace another
        // file from this same run. Only a known, pre-existing destination can be replaced.
        if (prior == null || requested in reserved) return reserve(Destination(spare(requested, source)))
        val policy = SyncConflictSelection.resolve(rule.id, source.key, rule.conflictPolicy, choices)
        conflicts += SyncConflictItem(rule.id, rule.accountId, accountName, rule.targetId, rule.targetName,
            source.key.substringAfterLast('/'), source.key, policy)
        val prefersSource = if (rule.mode.inbound) policy == SyncConflictPolicy.PREFER_REMOTE
            else policy == SyncConflictPolicy.PREFER_LOCAL
        return when {
            policy == SyncConflictPolicy.KEEP_BOTH -> reserve(Destination(spare(requested, source), conflict = source.key))
            prefersSource -> {
                val album = rule.mode.inbound && rule.targetType == SyncTargetType.ALBUM
                reserved += requested
                reserve(Destination(if (album) spare(requested, source) else requested, prior, source.key))
            }
            else -> {
                val reason = when {
                    policy == SyncConflictPolicy.SKIP -> "同名冲突 · 等待处理"
                    rule.mode.inbound -> "保留手机现有文件"
                    else -> "保留远端现有文件"
                }
                skipped += SyncSkipItem(rule.id, source.key, source.size, reason)
                null
            }
        }
    }

    /** With an exact-path index the spare names are initially unknown. Probe them lazily
     * and keep every occupied candidate reserved for the rest of this batch. */
    suspend fun allocateUpload(
        source: SourceFile, requested: String, exists: suspend (String) -> Boolean
    ): Destination? {
        var output = allocate(source, requested) ?: return null
        if (output.path != requested) {
            while (exists(output.path)) output = reserve(output.copy(path = spare(requested, source)))
        }
        return output
    }

    private fun spare(key: String, source: SourceFile): String =
        if (rule.mode.isBackupMode()) SyncBackupPolicy.conflictPath(key, source.modified, used)
        else SyncPathRules.uniquePath(key) { it in used }

    private fun reserve(output: Destination): Destination {
        used += output.path
        reserved += output.path
        return output
    }
}


/** Split at ordering barriers. Even differently cased names may refer to the same SMB file. */
internal fun independentTransfers(
    operations: List<SyncOperation>,
    serializeDirectoryWrites: Boolean
): Sequence<List<SyncOperation>> = sequence {
    val destinations = hashSetOf<String>()
    var start = 0
    for ((index, op) in operations.withIndex()) {
        val path = op.destinationPath.orEmpty().lowercase()
        val isolated = serializeDirectoryWrites || !op.transfer || op.destinationSize != null ||
            op.replacedAlbumKey != null || op.prerequisiteOperationIds.isNotEmpty() || path.isBlank()
        if (isolated || path in destinations) {
            if (start < index) yield(operations.subList(start, index))
            destinations.clear()
            start = index
        }
        if (isolated) {
            yield(listOf(op))
            start = index + 1
        } else destinations.add(path)
    }
    if (start < operations.size) yield(operations.subList(start, operations.size))
}

/** A free worker immediately takes the next file. Each result has a single writer.
 * The caller merges the audit and trash candidates in plan order once the workers join. */
internal suspend fun copyIndependentFiles(
    operations: List<SyncOperation>,
    workers: Int,
    cancelled: () -> Boolean,
    copy: suspend (SyncOperation) -> SyncOperationResult
): List<SyncOperationResult> {
    require(workers in transferCounts)
    if (operations.size == 1) return if (cancelled()) emptyList() else listOf(copy(operations.single()))
    val results = arrayOfNulls<SyncOperationResult>(operations.size)
    val next = AtomicInteger()
    coroutineScope {
        List(minOf(operations.size, workers)) {
            async(Dispatchers.IO) {
                while (isActive && !cancelled()) {
                    val index = next.getAndIncrement()
                    if (index >= operations.size) break
                    results[index] = copy(operations[index])
                }
            }
        }.awaitAll()
    }
    return results.filterNotNull()
}
