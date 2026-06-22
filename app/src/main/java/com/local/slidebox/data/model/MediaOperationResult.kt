package com.local.slidebox.data.model

import android.app.PendingIntent

sealed interface MediaOperationResult {
    data object Success : MediaOperationResult
    data class PermissionRequired(val pendingIntent: PendingIntent) : MediaOperationResult
    data class Failed(val message: String) : MediaOperationResult
}
