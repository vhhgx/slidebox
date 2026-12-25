package com.local.slidebox.data.sync

import android.content.Intent
import androidx.annotation.MainThread
import androidx.core.content.ContextCompat
import com.local.slidebox.PhotoSorterApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

internal data class ManualRequest(
    val rules: List<SyncRule>,
    val runAt: Long,
    val policies: Map<String, SyncConflictPolicy> = emptyMap(),
    val confirmed: SyncPreview? = null,
    val approval: SyncDeletionApproval? = null,
    val retry: SyncRetryPlan? = null,
    // Set only by a user tap on the explicit upload-and-recycle or failed-photo retry button.
    val moveRuleId: String? = null,
    val failedUploadLogId: String? = null,
    val id: String = UUID.randomUUID().toString()
)

internal sealed interface ManualState {
    data class Running(val checking: Boolean, val retrying: Boolean) : ManualState
    sealed interface Outcome : ManualState
    data class Review(val request: ManualRequest, val preview: SyncPreview) : Outcome
    data class Finished(val result: SyncRunResult) : Outcome
}

/**
 * Owned by the repository so a newly-created activity can reattach to the same transfer.
 * Only the opaque request id travels through Android. No password, file list or reusable
 * approval is written to a service intent or a worker queue.
 */
@MainThread
internal class ManualSync(private val app: PhotoSorterApp, val repository: SyncRepository) {
    private val current = MutableStateFlow<ManualState?>(null)
    val state = current.asStateFlow()
    private var request: ManualRequest? = null
    private var notice = RuleNotice.NEVER
    @Volatile internal var cancelled = false
        private set

    fun start(next: ManualRequest) {
        if (app.activeTransfer != null) {
            if (app.activeTransfer !== this) failed("已有同步任务正在运行")
            return
        }
        app.activeTransfer = this
        request = next
        cancelled = false
        notice = when {
            next.rules.any { it.options.notify == RuleNotice.ALWAYS } -> RuleNotice.ALWAYS
            next.rules.any { it.options.notify == RuleNotice.FAILURE } -> RuleNotice.FAILURE
            else -> RuleNotice.NEVER
        }
        current.value = ManualState.Running(next.confirmed != null, next.retry != null || next.failedUploadLogId != null)
        try {
            ContextCompat.startForegroundService(app, Intent(app, ManualSyncService::class.java).setAction(next.id))
                ?: failed("无法启动后台传输，请返回同步页重试")
        } catch (_: RuntimeException) {
            failed("系统限制了后台传输。请回到同步页重新开始。")
        }
    }

    fun matches(id: String?) = id != null && request?.id == id

    fun dismiss() {
        if (request == null) current.value = null
    }

    fun cancel() {
        cancelled = true
        repository.cancelCurrentSync()
    }

    fun failed(message: String) {
        release()
        val result = SyncRunResult(null, null, SyncRunStatus.FAILED, message = message, errors = listOf(message))
        publish(result)
    }

    private fun release() {
        if (app.activeTransfer === this) app.activeTransfer = null
        request = null
    }

    fun publish(result: SyncRunResult) {
        current.value = ManualState.Finished(result)
        if (notice == RuleNotice.ALWAYS || (notice == RuleNotice.FAILURE && result.status == SyncRunStatus.FAILED)) {
            runCatching { SyncNotificationNotifier(app).notifyManual(result) }
        }
    }

    suspend fun run() {
        val task = request ?: return
        try {
            if (cancelled) return failed("同步已取消")
            val outcome = when {
                task.retry != null -> ManualState.Finished(repository.executeRetryPlan(task.retry))
                task.confirmed != null -> {
                    val plan = task.confirmed
                    check(!plan.hasBlockingErrors() && plan.deletionGuard.isApprovedBy(task.approval))
                    ManualState.Finished(repository.executeSelection(task.rules, task.policies, task.approval,
                        plan.planFingerprint, task.runAt, plan.reviewedAlbums))
                }
                else -> repository.runManual(task)
            }
            currentCoroutineContext().ensureActive()
            if (request !== task) return
            release()
            when (outcome) {
                is ManualState.Review -> if (cancelled) failed("同步已取消") else current.value = outcome
                is ManualState.Finished -> publish(outcome.result)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            if (request === task) failed(error.message ?: "同步未完成，请查看同步记录")
        }
    }
}
