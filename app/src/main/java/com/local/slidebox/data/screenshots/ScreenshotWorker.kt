package com.local.slidebox.data.screenshots

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.*
import com.local.slidebox.MainActivity
import com.local.slidebox.PhotoSorterApp
import com.local.slidebox.R
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

object ScreenshotScheduler {
    internal const val WATCH = "screenshot-watch"
    private const val CHECK = "screenshot-catchup"
    private const val SCAN = "screenshot-analyze"

    fun configure(context: Context, enabled: Boolean) {
        val wm = WorkManager.getInstance(context)
        wm.cancelAllWorkByTag(WATCH)
        wm.cancelUniqueWork(SCAN)
        wm.cancelUniqueWork("screenshot-delay")
        if (!enabled) {
            wm.cancelUniqueWork(CHECK)
            return
        }
        watch(context)
        wm.enqueueUniquePeriodicWork(CHECK, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<ScreenshotWakeWorker>(15, TimeUnit.MINUTES).build())
        scan(context)
    }

    fun watch(context: Context) {
        val trigger = Constraints.Builder().addContentUriTrigger(Uri.parse("content://media/"), true)
            .setTriggerContentUpdateDelay(2, TimeUnit.SECONDS)
            .setTriggerContentMaxDelay(8, TimeUnit.SECONDS).build()
        WorkManager.getInstance(context).enqueue(OneTimeWorkRequestBuilder<ScreenshotWakeWorker>()
            .setConstraints(trigger).addTag(WATCH).build())
    }

    fun later(context: Context, seconds: Long) {
        WorkManager.getInstance(context).enqueueUniqueWork("screenshot-delay", ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<ScreenshotWakeWorker>().setInitialDelay(seconds.coerceAtLeast(1), TimeUnit.SECONDS).build())
    }

    fun scan(context: Context) {
        val wifi = ScreenshotStore(context).current().wifiOnly
        WorkManager.getInstance(context).enqueueUniqueWork(SCAN, ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<ScreenshotWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(if (wifi) NetworkType.UNMETERED else NetworkType.CONNECTED).build())
                .build())
    }
}

class ScreenshotWakeWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (ScreenshotStore(applicationContext).current().canSchedule) {
            if (ScreenshotScheduler.WATCH in tags) ScreenshotScheduler.watch(applicationContext)
            ScreenshotScheduler.scan(applicationContext)
        }
        return Result.success()
    }
}

class ScreenshotWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as PhotoSorterApp
        return try {
            val pending = ScreenshotArchive(app).scan()
            val prefs = app.getSharedPreferences("screenshot_settings", Context.MODE_PRIVATE)
            val now = System.currentTimeMillis() / 1000
            val due = app.database.screenshots().dueCount(prefs.getLong("lastDueCheck", 0), now)
            if (pending || due > 0) runCatching { notifyPending(app) }
            if (due > 0) prefs.edit().putLong("lastDueCheck", now).apply()
            Result.success()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }

    private fun notifyPending(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = ctx.getSystemService(NotificationManager::class.java)
        val channel = "screenshot-review"
        manager.createNotificationChannel(NotificationChannel(channel, "截图归档", NotificationManager.IMPORTANCE_DEFAULT))
        val intent = Intent(ctx, MainActivity::class.java).putExtra(MainActivity.OPEN_SCREENSHOTS, true)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val open = PendingIntent.getActivity(ctx, 416, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        manager.notify(416, NotificationCompat.Builder(ctx, channel).setSmallIcon(R.drawable.ic_stat_sync)
            .setContentTitle("截图整理待确认").setContentText("查看待移动或待回收的截图")
            .setContentIntent(open).setAutoCancel(true).build())
    }
}
