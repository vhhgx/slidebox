package com.local.slidebox.data.sync

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import androidx.work.*
import com.local.slidebox.PhotoSorterApp
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.concurrent.TimeUnit

@Suppress("DEPRECATION")
internal fun Context.ruleConditions(): RuleConditions {
    val cm = getSystemService(ConnectivityManager::class.java)
    val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
    val wifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    val ssid = if (wifi && ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
        runCatching {
            applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo?.ssid
                ?.removeSurrounding("\"")?.takeUnless { it.isBlank() || it == "<unknown ssid>" }
        }.getOrNull()
    } else null
    val roaming = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true &&
        !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING)
    return RuleConditions(
        connected = caps != null, wifi = wifi, ssid = ssid,
        unmetered = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true,
        charging = getSystemService(BatteryManager::class.java)?.isCharging == true,
        vpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true, roaming = roaming
    )
}

/** Custom schedules, debounced MediaStore changes and event rules are independent of the legacy global interval. */
internal object RuleScheduler {
    const val REASON = "slidebox.reason"
    const val EVENT = "slidebox.event"
    private const val PERIODIC = "slidebox-custom-schedule"
    private const val MEDIA = "slidebox-media-trigger"
    private const val EVENTS = "slidebox-observe-event"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private data class Jobs(val schedule: Boolean, val instant: Boolean, val event: EventTrigger?, val wifi: String)
    private var current: Jobs? = null

    fun observe(app: PhotoSorterApp) {
        scope.launch {
            combine(app.syncRepository.rules, app.syncRepository.backgroundTwoWaySyncEnabled, SyncPreferences.observe(app)) {
                rules, global, prefs ->
                val enabled = rules.filter { RuleScheduling.eligible(it, global) }
                val event = prefs.trigger.takeIf { prefs.enabled && it != EventTrigger.OPEN }
                Jobs(enabled.any { it.options.frequency != RuleFrequency.GLOBAL },
                    enabled.any { it.options.instant && !it.mode.inbound }, event,
                    if (event == EventTrigger.WIFI) prefs.wifi else "")
            }.distinctUntilChanged().collectLatest { jobs ->
                val wm = WorkManager.getInstance(app)
                if (jobs.schedule) {
                    wm.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
                        PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
                            .setInputData(workDataOf(REASON to WakeReason.CUSTOM.name))
                            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                            .setInitialDelay(15, TimeUnit.MINUTES).build())
                } else if (current?.schedule != false) wm.cancelUniqueWork(PERIODIC)
                if (jobs.instant) arm(app, false) else if (current?.instant != false) wm.cancelUniqueWork(MEDIA)
                current = jobs
                if (jobs.event == null) {
                    wm.cancelUniqueWork(EVENTS)
                    return@collectLatest
                }
                wm.enqueueUniquePeriodicWork(EVENTS, ExistingPeriodicWorkPolicy.KEEP,
                    PeriodicWorkRequestBuilder<EventObservationWorker>(15, TimeUnit.MINUTES).build())
                watchEvent(app, jobs.event)
            }
        }
    }

    fun arm(context: Context, append: Boolean) {
        val constraint = Constraints.Builder().addContentUriTrigger(Uri.parse("content://media/"), true)
            .setTriggerContentUpdateDelay(3, TimeUnit.SECONDS).setTriggerContentMaxDelay(15, TimeUnit.SECONDS).build()
        WorkManager.getInstance(context).enqueueUniqueWork(MEDIA,
            if (append) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<RuleMediaWorker>().setConstraints(constraint).build())
    }

    fun onOpen(app: PhotoSorterApp) {
        scope.launch {
            val value = SyncPreferences.get(app)
            if (value.enabled && value.trigger == EventTrigger.OPEN) enqueue(app, WakeReason.EVENT, value)
        }
    }

    suspend fun enqueue(context: Context, reason: WakeReason, event: SyncAdvanced? = null) {
        val action = event?.action ?: EventAction.CHECK
        val settings = if (action == EventAction.CHECK) {
            SyncScheduler.getScheduleSettings(context)
        } else SyncScheduleSettings.DEFAULT
        val rules = if (settings.wifiOnly) {
            (context.applicationContext as PhotoSorterApp).syncRepository.rules.first()
        } else emptyList()
        val request = wakeRequest(reason, settings, rules, event)
        WorkManager.getInstance(context).enqueueUniqueWork("slidebox-wake-${reason.name}", ExistingWorkPolicy.KEEP, request)
    }

    internal fun wakeRequest(
        reason: WakeReason,
        settings: SyncScheduleSettings,
        rules: List<SyncRule>,
        event: SyncAdvanced? = null
    ): OneTimeWorkRequest {
        val network = settings.requiredNetworkType(reason, rules, event?.action ?: EventAction.CHECK)
        return OneTimeWorkRequestBuilder<SyncWorker>()
            .setInputData(workDataOf(REASON to reason.name, EVENT to event?.trigger?.name.orEmpty()))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build()).build()
    }

    private suspend fun watchEvent(app: PhotoSorterApp, trigger: EventTrigger) {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        var update: Job? = null
        fun refresh() {
            update?.cancel()
            update = scope.launch { delay(800); poll(app) }
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = refresh()
            override fun onLost(network: Network) = refresh()
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = refresh()
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) = refresh()
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        try {
            if (trigger == EventTrigger.WIFI) cm?.registerDefaultNetworkCallback(callback)
            else ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            refresh()
            awaitCancellation()
        } finally {
            update?.cancel()
            runCatching {
                if (trigger == EventTrigger.WIFI) cm?.unregisterNetworkCallback(callback) else app.unregisterReceiver(receiver)
            }
        }
    }

    private val eventLock = Any()
    suspend fun poll(context: Context) {
        val prefs = SyncPreferences.get(context)
        if (!prefs.enabled || prefs.trigger == EventTrigger.OPEN) return
        val status = context.ruleConditions()
        val now = if (prefs.trigger == EventTrigger.WIFI) status.wifi && status.ssid == prefs.wifi else status.charging
        val store = context.getSharedPreferences("sync_event_state", Context.MODE_PRIVATE)
        val identity = prefs.trigger.name + "/" + prefs.action.name + "/" + prefs.wifi.hashCode()
        val triggered = synchronized(eventLock) {
            val previous = store.getBoolean("active", false)
            val unchanged = store.getString("trigger", "") == identity
            store.edit().putBoolean("active", now).putString("trigger", identity).apply()
            now && !previous && unchanged
        }
        if (triggered) enqueue(context, WakeReason.EVENT, prefs)
    }
}

class EventObservationWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        RuleScheduler.poll(applicationContext)
        return Result.success()
    }
}

class RuleMediaWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as PhotoSorterApp
        val enabled = app.syncRepository.backgroundTwoWaySyncEnabled.first()
        if (app.syncRepository.rules.first().any { it.options.instant && RuleScheduling.eligible(it, enabled) }) {
            RuleScheduler.arm(app, true)
            RuleScheduler.enqueue(app, WakeReason.MEDIA)
        }
        return Result.success()
    }
}
