package com.local.slidebox.data.sync

import com.local.slidebox.data.db.SyncLogEntity
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Count actual failures, not skipped dependent actions such as trash or snapshot writes. */
data class SyncFailureCount(
    val logId: String,
    val failed: Int,
    val uploads: Int,
    val downloads: Int,
    val reason: String?,
    val ruleId: String? = null
) {
    val label: String get() = when {
        uploads == failed -> "上传失败 $failed 项"
        downloads == failed -> "下载失败 $failed 项"
        else -> "失败 $failed 项"
    }

    fun summary(uploaded: Int, downloaded: Int, recycled: Int): String = buildList {
        if (uploaded > 0) add("已上传 $uploaded")
        if (downloaded > 0) add("已下载 $downloaded")
        if (recycled > 0) add("已回收 $recycled")
        add(label)
    }.joinToString(" · ")

    val hint: String get() = if (failed == 1) syncFailureHint(reason) else "点开失败详情查看每项原因"
}

internal fun List<SyncOperationResult>.failureCount(): SyncFailureCount? {
    val problems = filter { it.status == SyncOperationStatus.FAILED }.distinctBy { it.operation.id }
    if (problems.isEmpty()) return null
    return SyncFailureCount("", problems.size,
        problems.count { it.operation.type == SyncOperationType.UPLOAD_LOCAL_TO_REMOTE },
        problems.count { it.operation.type == SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL },
        problems.first().message)
}

internal val SyncRunResult.hasCompletedWork: Boolean
    get() = with(summary) { uploads + downloads + localTrash + remoteTrash + deletes > 0 }

internal val SyncLogEntity.hasCompletedWork: Boolean
    get() = uploads + downloads + localTrash + remoteTrash + deletes > 0

internal val SyncLogEntity.failedRun: Boolean
    get() = status == SyncRunStatus.FAILED.name && (pendingAuthorization == 0 || pendingAuthorizationResolved) &&
        message?.startsWith("同步已取消") != true

internal fun SyncLogEntity.failureTitle(): String = when {
    message?.startsWith("同步未开始 · ") == true -> "未开始"
    hasCompletedWork -> "部分完成"
    else -> "同步失败"
}

private fun connectionInterrupted(text: String) = "broken pipe" in text || "connection reset" in text ||
    "econnreset" in text || "epipe" in text

internal fun Throwable.isInterruptedUpload(): Boolean =
    generateSequence(this) { it.cause }.take(8).any {
        it is java.io.IOException && connectionInterrupted(it.message.orEmpty().lowercase())
    }

/** Notification and overview text must never contain raw server messages, paths or credentials. */
internal fun syncFailureHint(error: String?): String {
    val text = error.orEmpty().lowercase()
    return when {
        "broken pipe" in text -> "连接中断（Broken pipe），请稍后重试"
        connectionInterrupted(text) || "connection closed" in text || "connection loss" in text ->
            "与服务器的连接已断开，请检查网络后重试"
        "timeout" in text || "timed out" in text || "超时" in text -> "连接超时，请检查网络和服务器状态"
        "refused" in text || "unreachable" in text || "unknownhost" in text ||
            "no route to host" in text || "无法连接" in text -> "无法连接服务器，请检查网络、地址和端口"
        "no space" in text || "disk_full" in text || "enospc" in text || "空间不足" in text ->
            "存储空间不足，请清理空间后重试"
        "access_denied" in text || "permission denied" in text || "权限" in text || "forbidden" in text ->
            "访问被拒绝，请检查文件和目录权限"
        "logon_failure" in text || "authentication" in text || "unauthorized" in text -> "登录失败，请检查存储账号"
        "已变化" in text || "已被替换" in text || "已存在" in text -> "文件或目标已变化，请检查后重试"
        "校验" in text -> "文件校验未通过，请检查目标副本"
        else -> "请查看同步明细，检查未完成的操作"
    }
}

private val secret = Regex("""(?i)\b(password|passwd|pwd|api[_-]?key|token|secret|authorization)\s*[:=]\s*(?:bearer\s+|basic\s+)?[^\s,&;]+""")
private val endpoint = Regex("""(?i)(?:https?|smb|ftp|content)://\S+""")
internal fun syncErrorDetail(message: String?): String? = message?.trim()?.takeIf { it.isNotBlank() }
    ?.let { endpoint.replace(it, "[地址已隐藏]") }?.let { secret.replace(it, "[凭据已隐藏]") }?.take(1200)

private val screenshotStamp = Regex("""(?i)^screenshot[_-](\d{4})[-_]?(\d{2})[-_]?(\d{2})[-_ ](\d{2})[-_]?(\d{2})[-_]?(\d{2})(?!\d)""")
private val screenshotTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

internal fun readableSyncName(name: String): String {
    val parts = screenshotStamp.find(name)?.groupValues ?: return name
    return runCatching {
        val time = LocalDateTime.of(parts[1].toInt(), parts[2].toInt(), parts[3].toInt(),
            parts[4].toInt(), parts[5].toInt(), parts[6].toInt())
        "截图 · " + time.format(screenshotTime)
    }.getOrDefault(name)
}
