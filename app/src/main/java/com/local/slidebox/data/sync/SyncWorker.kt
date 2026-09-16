package com.local.slidebox.data.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.local.slidebox.PhotoSorterApp

class SyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? PhotoSorterApp ?: return Result.failure()
        val notifier = SyncNotificationNotifier(applicationContext)
        return try {
            val scheduleSettings = SyncScheduler.getScheduleSettings(applicationContext)
            if (
                scheduleSettings.wifiOnly &&
                !SyncWorkerNetworkPolicy.canRun(
                    wifiOnly = true,
                    network = AndroidSyncNetworkSnapshotProvider(applicationContext).current()
                )
            ) {
                return Result.retry()
            }
            val result = app.syncRepository.syncEnabledTwoWayRules()
            notifier.notify(result)
            if (result.shouldRetryBackgroundWork()) Result.retry() else Result.success()
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Throwable) {
            notifier.notifyUnexpectedFailure(error)
            Result.retry()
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
        !pendingAuthorization &&
        !deletionGuard.requiresConfirmation
}
