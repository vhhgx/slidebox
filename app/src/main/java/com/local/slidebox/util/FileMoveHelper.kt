package com.local.slidebox.util

object FileMoveHelper {
    fun normalizePicturesPath(albumName: String): String =
        "Pictures/${albumName.trim().trim('/')}/"

    fun uniqueDisplayName(original: String): String =
        uniqueDisplayName(original, exists = { false })

    /**
     * Returns [original] when the target album does not already contain that name,
     * otherwise the first free `name_1.ext`, `name_2.ext`, ... variant.
     * Callers pass a predicate that queries the destination album so a move can
     * never silently overwrite an unrelated photo.
     */
    fun uniqueDisplayName(original: String, exists: (String) -> Boolean): String {
        val fallback = original.ifBlank { "image_${System.currentTimeMillis()}.jpg" }
        if (!exists(fallback)) return fallback
        val base = fallback.substringBeforeLast('.', fallback)
        val ext = fallback.substringAfterLast('.', "")
        var index = 1
        while (true) {
            val candidate = if (ext.isBlank() || ext == fallback) {
                "${base}_$index"
            } else {
                "${base}_$index.$ext"
            }
            if (!exists(candidate)) return candidate
            index++
        }
    }
}
