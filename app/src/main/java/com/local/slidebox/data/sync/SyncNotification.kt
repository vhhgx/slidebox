package com.local.slidebox.data.sync

import android.annotation.SuppressLint
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.local.slidebox.R
import com.local.slidebox.MainActivity

/**
 * A small, platform-independent representation of the notification we want to post.
 * Keeping this mapping separate makes the user-visible wording testable without a
 * device or a notification service.
 */
data class SyncNotificationContent(
    val title: String,
    val body: String,
    val kind: Kind
) {
    enum class Kind {
        COMPLETED,
        FAILED,
        PENDING_AUTHORIZATION,
        DELETION_REVIEW,
        CLEANUP_COMPLETED,
        CLEANUP_FAILED
    }

    companion object {
        fun from(result: SyncRunResult): SyncNotificationContent? {
            val pendingCount = maxOf(
                result.pendingTrashCount,
                result.pendingTrashRequests.sumOf { it.count },
                result.summary.pendingAuthorization,
                result.operationResults.count { it.status == SyncOperationStatus.PENDING_AUTHORIZATION }
            )
            val hasPendingAuthorization = pendingCount > 0 || result.pendingTrashIntent != null
            val failures = result.operationResults.failureCount()
            val summary = result.summary.toSlashSeparatedText()
            val primary = result.message
                ?.takeIf { it.isNotBlank() }
                ?: result.errors.firstOrNull()?.takeIf { it.isNotBlank() }
            val hasVisibleChanges = with(result.summary) {
                uploads + downloads + localTrash + remoteTrash + deletes + conflicts > 0
            }

            return when {
                result.deletionGuard.requiresConfirmation -> SyncNotificationContent(
                    title = "同步已暂停，请检查删除",
                    body = (
                        result.deletionGuard.warningText()
                            ?: "检测到高风险批量删除，请打开应用检查后确认。"
                        ).trimToNotificationLimit(),
                    kind = Kind.DELETION_REVIEW
                )

                hasPendingAuthorization && failures != null -> SyncNotificationContent(
                    title = "${failures.label} · 待确认回收",
                    body = "有 ${pendingCount.coerceAtLeast(1)} 项待确认回收，请打开同步页。\n${failures.hint}",
                    kind = Kind.PENDING_AUTHORIZATION
                )

                hasPendingAuthorization -> SyncNotificationContent(
                    title = "需要确认同步删除",
                    body = buildString {
                        append("有 ")
                        append(pendingCount.coerceAtLeast(1))
                        append(" 个文件等待系统回收站确认，请打开应用完成授权。")
                        append("\n")
                        append(summary)
                    }.trimToNotificationLimit(),
                    kind = Kind.PENDING_AUTHORIZATION
                )

                failures != null && result.status == SyncRunStatus.FAILED -> SyncNotificationContent(
                    title = if (result.hasCompletedWork) "同步部分完成 · ${failures.label}" else "同步失败 · ${failures.label}",
                    body = with(result.summary) {
                        failures.summary(uploads, downloads, localTrash + remoteTrash) +
                            "\n${failures.hint}。打开同步页查看详情。"
                    },
                    kind = Kind.FAILED
                )

                result.status == SyncRunStatus.ORIGINALS_KEPT -> SyncNotificationContent(
                    title = "已上传，保留原图",
                    body = "已上传 ${result.summary.uploads} 项，已回收 ${result.summary.localTrash} 项。取消回收的原图仍在手机上。",
                    kind = Kind.COMPLETED
                )

                result.status == SyncRunStatus.COMPLETED && hasVisibleChanges -> SyncNotificationContent(
                    title = "同步完成",
                    body = listOfNotNull(
                        primary ?: "手机与 NAS 已完成同步",
                        summary
                    ).joinToString("\n").trimToNotificationLimit(),
                    kind = Kind.COMPLETED
                )

                result.status == SyncRunStatus.FAILED -> SyncNotificationContent(
                    title = "同步失败",
                    body = listOfNotNull(
                        primary ?: "同步过程中发生错误",
                        summary
                    ).joinToString("\n").trimToNotificationLimit(),
                    kind = Kind.FAILED
                )

                else -> null
            }
        }

        fun fromCleanup(result: SyncTrashCleanupResult): SyncNotificationContent? = when {
            result.deferred -> null
            result.failed > 0 -> SyncNotificationContent(
                title = "回收站自动清理失败",
                body = listOfNotNull(
                    "已清理 ${result.purged} 个，失败 ${result.failed} 个。",
                    result.errors.firstOrNull()
                ).joinToString("\n").trimToNotificationLimit(),
                kind = Kind.CLEANUP_FAILED
            )
            result.purged > 0 -> SyncNotificationContent(
                title = "回收站清理完成",
                body = "已永久清理 ${result.purged} 个到期文件。",
                kind = Kind.CLEANUP_COMPLETED
            )
            else -> null
        }

        private const val MAX_BODY_LENGTH = 1_500

        private fun String.trimToNotificationLimit(): String =
            if (length <= MAX_BODY_LENGTH) this else take(MAX_BODY_LENGTH - 1) + "…"
    }
}

/** Posts background sync outcomes when Android allows notifications. */
class SyncNotificationNotifier(private val context: Context) {
    private val appContext = context.applicationContext

    fun remind() {
        notify(SyncNotificationContent("检查同步变化", "打开同步页，预览各条规则的文件变化。", SyncNotificationContent.Kind.COMPLETED))
    }

    fun notify(result: SyncRunResult) {
        SyncNotificationContent.from(result)?.let(::notify)
    }

    fun notifyManual(result: SyncRunResult) {
        if (result.message == "同步已取消") return
        val content = SyncNotificationContent.from(result) ?: return
        // A device can be locked when the notification arrives. Leave file names, paths and
        // server diagnostics behind the application's sync screen / PIN.
        val safe = when {
            content.kind == SyncNotificationContent.Kind.FAILED && result.operationResults.none { it.status == SyncOperationStatus.FAILED } ->
                content.copy(body = syncFailureHint(result.errors.firstOrNull() ?: result.message))
            content.kind == SyncNotificationContent.Kind.DELETION_REVIEW ->
                content.copy(body = "打开同步页查看待确认的操作")
            else -> content
        }
        notify(safe, manual = true)
    }

    fun notifyCleanup(result: SyncTrashCleanupResult) {
        SyncNotificationContent.fromCleanup(result)?.let(::notify)
    }

    /** Used for an unexpected Worker exception, where no SyncRunResult exists. */
    fun notifyUnexpectedFailure(error: Throwable) {
        notify(
            SyncNotificationContent(
                title = "同步失败",
                body = (error.message?.takeIf { it.isNotBlank() } ?: "后台同步过程中发生错误")
                    .trimToNotificationLimit(),
                kind = SyncNotificationContent.Kind.FAILED
            )
        )
    }

    @SuppressLint("MissingPermission")
    private fun notify(content: SyncNotificationContent, manual: Boolean = false) {
        if (!canPostNotifications()) return
        runCatching {
            ensureChannels()
            val channelId = when (content.kind) {
                SyncNotificationContent.Kind.PENDING_AUTHORIZATION,
                SyncNotificationContent.Kind.DELETION_REVIEW,
                SyncNotificationContent.Kind.CLEANUP_FAILED -> SAFETY_CHANNEL_ID
                else -> CHANNEL_ID
            }
            val builder = NotificationCompat.Builder(appContext, channelId)
                .setSmallIcon(R.drawable.ic_stat_sync)
                .setContentTitle(content.title)
                .setContentText(content.body.lineSequence().firstOrNull().orEmpty())
                .setStyle(NotificationCompat.BigTextStyle().bigText(content.body))
                .setAutoCancel(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setCategory(
                    when (content.kind) {
                        SyncNotificationContent.Kind.FAILED,
                        SyncNotificationContent.Kind.PENDING_AUTHORIZATION,
                        SyncNotificationContent.Kind.DELETION_REVIEW,
                        SyncNotificationContent.Kind.CLEANUP_FAILED -> NotificationCompat.CATEGORY_ERROR
                        SyncNotificationContent.Kind.COMPLETED,
                        SyncNotificationContent.Kind.CLEANUP_COMPLETED -> NotificationCompat.CATEGORY_STATUS
                    }
                )
                .setPriority(
                    when (content.kind) {
                        SyncNotificationContent.Kind.PENDING_AUTHORIZATION -> NotificationCompat.PRIORITY_HIGH
                        SyncNotificationContent.Kind.DELETION_REVIEW -> NotificationCompat.PRIORITY_HIGH
                        SyncNotificationContent.Kind.CLEANUP_FAILED -> NotificationCompat.PRIORITY_DEFAULT
                        SyncNotificationContent.Kind.FAILED -> NotificationCompat.PRIORITY_DEFAULT
                        SyncNotificationContent.Kind.COMPLETED,
                        SyncNotificationContent.Kind.CLEANUP_COMPLETED -> NotificationCompat.PRIORITY_LOW
                    }
                )

            launchIntent()?.let { intent ->
                val pendingIntent = PendingIntent.getActivity(
                    appContext,
                    REQUEST_CODE,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.setContentIntent(pendingIntent)
            }
            val notificationId = when (content.kind) {
                SyncNotificationContent.Kind.PENDING_AUTHORIZATION,
                SyncNotificationContent.Kind.DELETION_REVIEW -> SAFETY_NOTIFICATION_ID
                SyncNotificationContent.Kind.CLEANUP_COMPLETED,
                SyncNotificationContent.Kind.CLEANUP_FAILED -> CLEANUP_NOTIFICATION_ID
                else -> NOTIFICATION_ID
            }
            NotificationManagerCompat.from(appContext).notify(if (manual) MANUAL_ID else notificationId, builder.build())
        }.onFailure { error ->
            // Notification delivery must never make a sync Worker fail. In particular,
            // OEM notification implementations may still throw after the permission check.
            if (error is SecurityException) return@onFailure
        }
    }

    private fun canPostNotifications(): Boolean {
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return runCatching {
            NotificationManagerCompat.from(appContext).areNotificationsEnabled()
        }.getOrDefault(false)
    }

    private fun ensureChannels() {
        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "同步结果",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "手机与 NAS 后台同步及回收站清理结果"
                }
            )
        }
        if (manager.getNotificationChannel(SAFETY_CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    SAFETY_CHANNEL_ID,
                    "同步安全提醒",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "批量删除、系统回收站授权和安全清理失败提醒"
                }
            )
        }
    }

    private fun launchIntent(): Intent =
        Intent(appContext, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(MainActivity.EXTRA_OPEN_SYNC_SETTINGS, true)
        }

    private fun String.trimToNotificationLimit(): String =
        if (length <= MAX_BODY_LENGTH) this else take(MAX_BODY_LENGTH - 1) + "…"

    companion object {
        const val CHANNEL_ID = "sync_results"
        const val SAFETY_CHANNEL_ID = "sync_safety"
        const val NOTIFICATION_ID = 4_201
        const val MANUAL_ID = 4_205
        const val SAFETY_NOTIFICATION_ID = 4_203
        const val CLEANUP_NOTIFICATION_ID = 4_204
        private const val REQUEST_CODE = 4_202
        private const val MAX_BODY_LENGTH = 1_500
    }
}
