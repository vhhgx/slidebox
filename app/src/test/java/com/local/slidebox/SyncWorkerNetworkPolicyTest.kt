package com.local.slidebox

import com.local.slidebox.data.sync.SyncNetworkSnapshot
import com.local.slidebox.data.sync.SyncWorkerNetworkPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncWorkerNetworkPolicyTest {
    @Test
    fun `network policy allows any scheduled network when wifi only is disabled`() {
        assertTrue(
            SyncWorkerNetworkPolicy.canRun(
                wifiOnly = false,
                network = SyncNetworkSnapshot.UNAVAILABLE
            )
        )
    }

    @Test
    fun `network policy allows an active wifi transport when wifi only is enabled`() {
        assertTrue(
            SyncWorkerNetworkPolicy.canRun(
                wifiOnly = true,
                network = SyncNetworkSnapshot(
                    hasActiveNetwork = true,
                    hasWifiTransport = true
                )
            )
        )
    }

    @Test
    fun `network policy rejects a non wifi active network when wifi only is enabled`() {
        assertFalse(
            SyncWorkerNetworkPolicy.canRun(
                wifiOnly = true,
                network = SyncNetworkSnapshot(
                    hasActiveNetwork = true,
                    hasWifiTransport = false
                )
            )
        )
    }

    @Test
    fun `network policy rejects stale wifi capabilities without an active network`() {
        assertFalse(
            SyncWorkerNetworkPolicy.canRun(
                wifiOnly = true,
                network = SyncNetworkSnapshot(
                    hasActiveNetwork = false,
                    hasWifiTransport = true
                )
            )
        )
    }
}
