package com.local.slidebox.data.sync

object SyncProgressCalculator {
    fun completedOps(results: List<SyncOperationResult>): Int =
        results.distinctBy { it.operation }.size

    fun completedBytes(results: List<SyncOperationResult>): Long =
        results
            .filter { it.status == SyncOperationStatus.SUCCESS }
            .distinctBy { it.operation }
            .sumOf { it.operation.size }
}
