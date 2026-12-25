package com.local.slidebox.util

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

enum class PhotoReadAccess {
    FULL,
    PARTIAL,
    NONE
}

object PermissionHelper {
    fun requiredReadPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            )
        } else {
            arrayOf(requiredReadPermission())
        }

    fun requiredReadPermission(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    fun photoReadAccess(context: Context): PhotoReadAccess {
        val fullAccess = ContextCompat.checkSelfPermission(
            context,
            requiredReadPermission()
        ) == PackageManager.PERMISSION_GRANTED
        val selectedAccess = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            ) == PackageManager.PERMISSION_GRANTED
        return resolvePhotoReadAccess(Build.VERSION.SDK_INT, fullAccess, selectedAccess)
    }

    fun hasPhotoReadPermission(context: Context): Boolean =
        photoReadAccess(context) == PhotoReadAccess.FULL

    fun hasAnyPhotoReadPermission(context: Context): Boolean =
        photoReadAccess(context) != PhotoReadAccess.NONE

    fun shouldShowRationale(activity: Activity): Boolean =
        requiredReadPermissions().any { permission ->
            ActivityCompat.shouldShowRequestPermissionRationale(activity, permission)
        }

    fun canManageMedia(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && MediaStore.canManageMedia(context)

    /** Without special access Android owns the confirmation. Android 10 deletes permanently. */
    fun confirmTrashInApp(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.R || canManageMedia(context)

    fun openMediaManagement(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        val action = Settings.ACTION_REQUEST_MANAGE_MEDIA
        val app = Uri.fromParts("package", context.packageName, null)
        // Some vendors only expose the list and reject the per-application deep link.
        return listOf(Intent(action, app), Intent(action)).any { intent ->
            runCatching { context.startActivity(intent) }.isSuccess
        }
    }

    fun appSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
        }
}

internal fun resolvePhotoReadAccess(
    sdkInt: Int,
    fullAccessGranted: Boolean,
    selectedAccessGranted: Boolean
): PhotoReadAccess = when {
    fullAccessGranted -> PhotoReadAccess.FULL
    sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && selectedAccessGranted -> PhotoReadAccess.PARTIAL
    else -> PhotoReadAccess.NONE
}
