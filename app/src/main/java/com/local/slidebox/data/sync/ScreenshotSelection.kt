package com.local.slidebox.data.sync

import com.local.slidebox.data.db.ScreenshotItem
import com.local.slidebox.data.sync.remote.normalizeRemotePath

/** Reuse the screenshot worker's decisions, without sending an image to the model during preview. */
internal object ScreenshotSelection {
    fun skipReason(enabled: Boolean, decision: ScreenshotItem?, added: Long?, hash: () -> String?): String? {
        if (!enabled) return "AI 截图分析已关闭"
        if (decision == null || decision.added != added) return "尚未分析 · 保留原图"
        return when (decision.status) {
            ScreenshotItem.KEPT -> "AI 判定保留在相册"
            ScreenshotItem.FAILED -> "分析失败 · 保留原图"
            ScreenshotItem.PENDING, ScreenshotItem.COPIED ->
                if (decision.hash.isBlank() || hash() != decision.hash) "原图已变化 · 保留原图" else null
            else -> "未通过 AI 归档筛选"
        }
    }

    /** The automatic archive is already a copy for this exact folder. Do not also
     * upload the original under its phone filename, or replace an unrelated file. */
    fun existingName(rule: SyncRule, decision: ScreenshotItem?): String? {
        if (!rule.options.aiOnly || rule.options.archive != ArchiveMode.ORIGINAL ||
            rule.options.encryptionKey.isNotEmpty() || decision?.account != rule.accountId) return null
        val path = normalizeRemotePath(decision.path)
        if (path.substringBeforeLast('/') != normalizeRemotePath(rule.remotePath).trimEnd('/')) return null
        return path.substringAfterLast('/').takeIf { it.startsWith("capture_") }
    }
}
