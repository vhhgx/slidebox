package com.local.slidebox

import android.app.Activity
import android.app.PendingIntent
import android.content.IntentSender
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.local.slidebox.ui.navigation.AppNavGraph
import com.local.slidebox.ui.theme.PhotoSorterTheme
import com.local.slidebox.util.PermissionHelper

val LocalAppContainer = staticCompositionLocalOf<PhotoSorterApp> {
    error("PhotoSorterApp is not available")
}

class MainActivity : ComponentActivity() {
    private var hasPhotoPermission by mutableStateOf(false)
    private var onPhotoPermissionChanged: ((Boolean) -> Unit)? = null
    private var onScopedStorageResult: ((Boolean) -> Unit)? = null

    private val readPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPhotoPermission = granted
        onPhotoPermissionChanged?.invoke(granted)
    }

    private val scopedStorageLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result -> onScopedStorageResult?.invoke(result.resultCode == Activity.RESULT_OK) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hasPhotoPermission = PermissionHelper.hasPhotoReadPermission(this)
        val app = application as PhotoSorterApp
        setContent {
            CompositionLocalProvider(LocalAppContainer provides app) {
                PhotoSorterTheme {
                    AppNavGraph(
                        hasPermission = hasPhotoPermission,
                        requestPermission = { onResult ->
                            onPhotoPermissionChanged = onResult
                            readPermissionLauncher.launch(PermissionHelper.requiredReadPermission())
                        },
                        openSettings = { startActivity(PermissionHelper.appSettingsIntent(this)) },
                        launchScopedStorageRequest = { pendingIntent, onResult ->
                            onScopedStorageResult = onResult
                            launchPendingIntent(pendingIntent)
                        }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hasPhotoPermission = PermissionHelper.hasPhotoReadPermission(this)
    }

    private fun launchPendingIntent(pendingIntent: PendingIntent) {
        try {
            scopedStorageLauncher.launch(
                IntentSenderRequest.Builder(pendingIntent.intentSender).build()
            )
        } catch (_: IntentSender.SendIntentException) {
            onScopedStorageResult?.invoke(false)
        }
    }
}
