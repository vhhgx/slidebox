package com.local.slidebox.data.model

import android.net.Uri

data class PhotoItem(
    val id: Long,
    val uri: Uri,
    val displayName: String,
    val dateAdded: Long,
    val dateModified: Long,
    val size: Long,
    val width: Int?,
    val height: Int?,
    val bucketId: String?,
    val bucketName: String?,
    val relativePath: String?,
    val takenAtMillis: Long? = null,
    val mimeType: String? = null
)
