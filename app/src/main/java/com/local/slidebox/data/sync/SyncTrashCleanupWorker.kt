package com.local.slidebox.data.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.local.slidebox.PhotoSorterApp
import java.util.concurrent.TimeUnit

class SyncTrashCleanupWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? PhotoSorterApp ?: return Result.failure()
        if (
            !SyncWorkerNetworkPolicy.canRun(
                wifiOnly = true,
                network = AndroidSyncNetworkSnapshotProvider(applicationContext).current()
            )
        ) {
            return Result.retry()
        }
        return try {
            val cleanup = app.syncRepository.cleanupExpiredTrash()
            SyncNotificationNotifier(applicationContext).notifyCleanup(cleanup)
            if (cleanup.deferred) Result.retry() else Result.success()
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Throwable) {
            SyncNotificationNotifier(applicationContext).notifyCleanup(
                SyncTrashCleanupResult(
                    failed = 1,
                    errors = listOf(error.message ?: "后台回收站清理发生错误")
                )
            )
            Result.success()
        }
    }
}

object SyncTrashCleanupScheduler {
    private const val WORK_NAME = "slidebox-trash-cleanup"

    fun schedule(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.UNMETERED)
            .setRequiresCharging(true)
            .build()
        val request = PeriodicWorkRequestBuilder<SyncTrashCleanupWorker>(24, TimeUnit.HOURS)
            .setConstraints(constraints)
            .setBackoffCriteria(
                androidx.work.BackoffPolicy.EXPONENTIAL,
                30,
                TimeUnit.SECONDS
            )
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }
}
