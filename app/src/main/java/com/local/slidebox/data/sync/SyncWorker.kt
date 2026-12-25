package com.local.slidebox.data.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.local.slidebox.PhotoSorterApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

class SyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? PhotoSorterApp ?: return Result.failure()
        val notifier = SyncNotificationNotifier(app)
        val reasonName = inputData.getString(RuleScheduler.REASON) ?: WakeReason.GLOBAL.name
        val reason = WakeReason.entries.firstOrNull { it.name == reasonName } ?: return Result.failure()
        return try {
            val global = SyncScheduler.observeEnabled(app).first()
            if (!global && reason == WakeReason.GLOBAL) return Result.success()
            val env = app.ruleConditions()
            val schedule = SyncScheduler.getScheduleSettings(app)
            if (reason == WakeReason.EVENT) {
                val prefs = SyncPreferences.get(app)
                if (!prefs.enabled || inputData.getString(RuleScheduler.EVENT) != prefs.trigger.name ||
                    (prefs.trigger == EventTrigger.WIFI && prefs.wifi != env.ssid) ||
                    (prefs.trigger == EventTrigger.CHARGING && !env.charging)) return Result.success()
                when (prefs.action) {
                    EventAction.BACKUP -> {
                        SyncConfigBackup.create(app)
                        return Result.success()
                    }
                    EventAction.REMIND -> {
                        notifier.remind()
                        return Result.success()
                    }
                    EventAction.CHECK -> Unit
                }
            }
            val now = System.currentTimeMillis()
            val eligible = app.syncRepository.rules.first()
                .filter { RuleScheduling.eligible(it, global) && RuleScheduling.due(it, reason, now) }
                .sortedBy { it.options.priority }
            val ready = eligible.filter { RuleScheduling.allowed(it, schedule, env) }
            if (ready.isEmpty()) {
                if (eligible.isNotEmpty() && reason == WakeReason.MEDIA && runAttemptCount < 4) return Result.retry()
                return Result.success()
            }
            val result = app.syncRepository.executeSelection(ready, runAt = now)
            if (ready.any { rule -> rule.options.notify == RuleNotice.ALWAYS ||
                    (rule.options.notify == RuleNotice.FAILURE && result.status != SyncRunStatus.COMPLETED) }) {
                notifier.notify(result)
            }
            if (result.shouldRetryBackgroundWork() && runAttemptCount < 4) Result.retry() else Result.success()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            notifier.notifyUnexpectedFailure(error)
            if (runAttemptCount < 4) Result.retry() else Result.failure()
        }
    }
}

fun SyncRunResult.shouldRetryBackgroundWork(): Boolean {
    val pendingAuthorization = pendingTrashIntent != null ||
        pendingTrashRequests.isNotEmpty() ||
        pendingTrashCount > 0 ||
        summary.pendingAuthorization > 0 ||
        operationResults.any { it.status == SyncOperationStatus.PENDING_AUTHORIZATION }
    return status == SyncRunStatus.FAILED &&
        message != "同步已取消" &&
        !pendingAuthorization &&
        !deletionGuard.requiresConfirmation
}
