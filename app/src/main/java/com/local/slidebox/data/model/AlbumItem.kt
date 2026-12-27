package com.local.slidebox.data.model

import android.net.Uri

data class AlbumItem(
    val id: String,
    val name: String,
    val relativePath: String,
    val photoCount: Int,
    val coverUri: Uri?,
    val resident: Boolean = false,
    val pinned: Boolean = false,
    val coverModified: Long = 0
)
