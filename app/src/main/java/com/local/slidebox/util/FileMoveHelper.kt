package com.local.slidebox.util

object FileMoveHelper {
    fun normalizePicturesPath(albumName: String): String =
        "Pictures/${albumName.trim().trim('/')}/"

    fun uniqueDisplayName(original: String): String = original.ifBlank { "image_${System.currentTimeMillis()}.jpg" }
}
