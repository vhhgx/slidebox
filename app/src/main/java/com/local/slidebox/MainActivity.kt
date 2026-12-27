package com.local.slidebox

import android.app.Activity
import android.app.PendingIntent
import android.content.IntentSender
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.local.slidebox.ui.navigation.AppNavGraph
import com.local.slidebox.ui.theme.PhotoSorterTheme
import com.local.slidebox.util.PermissionHelper
import com.local.slidebox.util.PhotoReadAccess

val LocalAppContainer = staticCompositionLocalOf<PhotoSorterApp> {
    error("PhotoSorterApp is not available")
}

class MainActivity : ComponentActivity() {
    private var photoReadAccess by mutableStateOf(PhotoReadAccess.NONE)
    private var onPhotoPermissionChanged: ((Boolean) -> Unit)? = null
    private var onScopedStorageResult: ((Boolean) -> Unit)? = null
    private var screenshotRequestId by mutableLongStateOf(0L)
    private var syncSettingsRequestId by mutableLongStateOf(0L)

    private val readPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        photoReadAccess = PermissionHelper.photoReadAccess(this)
        onPhotoPermissionChanged?.invoke(photoReadAccess == PhotoReadAccess.FULL)
    }

    private val scopedStorageLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result -> onScopedStorageResult?.invoke(result.resultCode == Activity.RESULT_OK) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        photoReadAccess = PermissionHelper.photoReadAccess(this)
        handleLaunchIntent(intent)
        val app = application as PhotoSorterApp
        if (savedInstanceState == null) com.local.slidebox.data.sync.RuleScheduler.onOpen(app)
        setContent {
            CompositionLocalProvider(LocalAppContainer provides app) {
                com.local.slidebox.ui.component.AppTextScale { PhotoSorterTheme {
                    AppNavGraph(
                        photoReadAccess = photoReadAccess,
                        requestPermission = { onResult ->
                            onPhotoPermissionChanged = onResult
                            readPermissionLauncher.launch(PermissionHelper.requiredReadPermissions())
                        },
                        openSettings = { startActivity(PermissionHelper.appSettingsIntent(this)) },
                        launchScopedStorageRequest = { pendingIntent, onResult ->
                            onScopedStorageResult = onResult
                            launchPendingIntent(pendingIntent)
                        },
                        screenshotRequestId = screenshotRequestId,
                        syncSettingsRequestId = syncSettingsRequestId
                    )
                } }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        photoReadAccess = PermissionHelper.photoReadAccess(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
    }

    private fun handleLaunchIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(OPEN_SCREENSHOTS, false) == true) {
            screenshotRequestId++
            intent.removeExtra(OPEN_SCREENSHOTS)
        }
        if (intent?.getBooleanExtra(EXTRA_OPEN_SYNC_SETTINGS, false) == true) {
            syncSettingsRequestId += 1
            intent.removeExtra(EXTRA_OPEN_SYNC_SETTINGS)
        }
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

    companion object {
        const val OPEN_SCREENSHOTS = "com.local.slidebox.OPEN_SCREENSHOTS"
        const val EXTRA_OPEN_SYNC_SETTINGS = "com.local.slidebox.OPEN_SYNC_SETTINGS"
    }
}
