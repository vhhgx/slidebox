package com.local.slidebox.data.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

data class SyncNetworkSnapshot(
    val hasActiveNetwork: Boolean,
    val hasWifiTransport: Boolean
) {
    companion object {
        val UNAVAILABLE = SyncNetworkSnapshot(
            hasActiveNetwork = false,
            hasWifiTransport = false
        )
    }
}

object SyncWorkerNetworkPolicy {
    fun canRun(wifiOnly: Boolean, network: SyncNetworkSnapshot): Boolean =
        !wifiOnly || (network.hasActiveNetwork && network.hasWifiTransport)
}

fun interface SyncNetworkSnapshotProvider {
    fun current(): SyncNetworkSnapshot
}

class AndroidSyncNetworkSnapshotProvider(context: Context) : SyncNetworkSnapshotProvider {
    private val appContext = context.applicationContext

    override fun current(): SyncNetworkSnapshot {
        return try {
            val connectivityManager = appContext.getSystemService(ConnectivityManager::class.java)
                ?: return SyncNetworkSnapshot.UNAVAILABLE
            val activeNetwork = connectivityManager.activeNetwork
                ?: return SyncNetworkSnapshot.UNAVAILABLE
            val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork)
                ?: return SyncNetworkSnapshot.UNAVAILABLE
            SyncNetworkSnapshot(
                hasActiveNetwork = true,
                hasWifiTransport = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            )
        } catch (_: SecurityException) {
            SyncNetworkSnapshot.UNAVAILABLE
        }
    }
}
