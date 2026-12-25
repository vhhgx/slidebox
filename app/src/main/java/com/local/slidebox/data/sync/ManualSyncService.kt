package com.local.slidebox.data.sync

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.local.slidebox.MainActivity
import com.local.slidebox.PhotoSorterApp
import com.local.slidebox.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** A manual run can outlive its activity. A killed process must never restart a move. */
class ManualSyncService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var owner: ManualSync? = null
    private var token: String? = null
    private val manager by lazy { getSystemService(NotificationManager::class.java) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val run = (application as PhotoSorterApp).activeTransfer
        val id = intent?.action
        if (run == null || !run.matches(id)) {
            if (owner == null) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (owner != null) return START_NOT_STICKY
        owner = run
        token = id
        try {
            manager.createNotificationChannel(NotificationChannel(
                CHANNEL, "同步进度", NotificationManager.IMPORTANCE_LOW
            ).apply { setShowBadge(false) })
            ServiceCompat.startForeground(this, PROGRESS, notification(Display("正在准备同步")),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (_: RuntimeException) {
            interrupt("系统未允许启动后台传输，请返回同步页重试")
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        scope.launch {
            val updates = launch {
                combine(run.repository.liveTransfer, run.repository.syncProgress) { live, progress ->
                    display(live, progress)
                }.distinctUntilChanged().conflate().collect { info ->
                    delay(700L)
                    runCatching { manager.notify(PROGRESS, notification(info)) }
                }
            }
            try {
                run.run()
            } finally {
                updates.cancel()
                if (run.matches(id)) interrupt("传输已中断，请查看同步记录后重试")
                owner = null
                token = null
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelfResult(startId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        interrupt("后台传输达到系统时限，请返回同步页检查剩余文件")
        stopSelf()
    }

    override fun onDestroy() {
        interrupt("传输已中断，请查看同步记录后重试")
        scope.cancel()
        super.onDestroy()
    }

    private fun interrupt(message: String) {
        owner?.takeIf { it.matches(token) }?.let {
            it.cancel()
            it.failed(message)
        }
        owner = null
        token = null
    }

    private data class Display(val text: String, val percent: Int? = null)

    private fun display(live: LiveTransfer?, progress: SyncProgress?): Display {
        if (live != null) {
            if (live.paused) return Display("已暂停 · 点按返回同步页", live.percent)
            if (live.finished.size == live.items.size) return Display("正在核对传输结果")
            return Display("已处理 ${live.finished.size}/${live.items.size} · ${live.activeBytes.size} 项传输中", live.percent)
        }
        return Display(when (progress?.phase) {
            SyncProgressPhase.PLANNING -> "正在检查同步文件"
            SyncProgressPhase.CANCELLED -> "正在停止同步"
            else -> "正在处理同步任务"
        })
    }

    private fun notification(info: Display): Notification {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_OPEN_SYNC_SETTINGS, true)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_sync)
            .setContentTitle("Slidebox · 同步")
            .setContentText(info.text)
            .setContentIntent(PendingIntent.getActivity(this, PROGRESS, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            .setProgress(100, info.percent ?: 0, info.percent == null)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        internal const val CHANNEL = "manual_sync_progress"
        private const val PROGRESS = 4206
    }
}
