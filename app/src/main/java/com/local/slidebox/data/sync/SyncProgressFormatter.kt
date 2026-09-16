package com.local.slidebox.data.sync

import java.util.Locale

fun SyncProgress.toDisplayText(): String {
    val phaseText = when (phase) {
        SyncProgressPhase.PLANNING -> "正在生成同步计划"
        SyncProgressPhase.UPLOADING -> "正在上传"
        SyncProgressPhase.DOWNLOADING -> "正在下载"
        SyncProgressPhase.TRASHING_LOCAL -> "正在回收本地源文件"
        SyncProgressPhase.TRASHING_REMOTE -> "正在回收远程源文件"
        SyncProgressPhase.WRITING_SNAPSHOT -> "正在写入同步快照"
        SyncProgressPhase.COMPLETED -> "同步完成"
        SyncProgressPhase.FAILED -> "同步失败"
        SyncProgressPhase.CANCELLED -> "同步已取消"
    }
    val context = listOfNotNull(
        currentTargetName?.takeIf { it.isNotBlank() },
        currentAccountName?.takeIf { it.isNotBlank() }
    ).joinToString(" · ").takeIf { it.isNotBlank() }?.let { "$it · " }.orEmpty()
    val count = if (totalOps > 0) " $completedOps/$totalOps" else ""
    val bytes = if (totalBytes > 0) {
        " · ${formatBytes(completedBytes)}/${formatBytes(totalBytes)}"
    } else {
        ""
    }
    val file = currentFileName?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
    return "$context$phaseText$count$bytes$file"
}

internal fun formatBytes(bytes: Long): String {
    val normalized = bytes.coerceAtLeast(0L)
    if (normalized < 1024L) return "$normalized B"

    val units = listOf("KB", "MB", "GB", "TB")
    var value = normalized.toDouble() / 1024.0
    var unitIndex = 0
    while (value >= 1024.0 && unitIndex < units.lastIndex) {
        value /= 1024.0
        unitIndex += 1
    }
    return String.format(Locale.US, "%.1f %s", value, units[unitIndex])
}
