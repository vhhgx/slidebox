package com.local.slidebox.util

import android.content.ContentUris
import android.database.Cursor
import android.net.Uri
import android.provider.MediaStore
import com.local.slidebox.data.model.PhotoItem

object MediaStoreHelper {
    val imageCollection: Uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

    val imageProjection: Array<String> = arrayOf(
        MediaStore.Images.Media._ID,
        MediaStore.Images.Media.DISPLAY_NAME,
        MediaStore.Images.Media.DATE_ADDED,
        MediaStore.Images.Media.DATE_TAKEN,
        MediaStore.Images.Media.MIME_TYPE,
        MediaStore.Images.Media.DATE_MODIFIED,
        MediaStore.Images.Media.SIZE,
        MediaStore.Images.Media.WIDTH,
        MediaStore.Images.Media.HEIGHT,
        MediaStore.Images.Media.BUCKET_ID,
        MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
        MediaStore.Images.Media.RELATIVE_PATH
    )

    fun photoFromCursor(cursor: Cursor): PhotoItem {
        val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID))
        return PhotoItem(
            id = id,
            uri = ContentUris.withAppendedId(imageCollection, id),
            displayName = cursor.getStringOrNull(MediaStore.Images.Media.DISPLAY_NAME) ?: "Image $id",
            takenAtMillis = cursor.getLongOrZero(MediaStore.Images.Media.DATE_TAKEN).takeIf { it > 0 },
            mimeType = cursor.getStringOrNull(MediaStore.Images.Media.MIME_TYPE),
            dateAdded = cursor.getLongOrZero(MediaStore.Images.Media.DATE_ADDED),
            dateModified = cursor.getLongOrZero(MediaStore.Images.Media.DATE_MODIFIED) * 1_000L,
            size = cursor.getLongOrZero(MediaStore.Images.Media.SIZE),
            width = cursor.getIntOrNull(MediaStore.Images.Media.WIDTH),
            height = cursor.getIntOrNull(MediaStore.Images.Media.HEIGHT),
            bucketId = cursor.getStringOrNull(MediaStore.Images.Media.BUCKET_ID),
            bucketName = cursor.getStringOrNull(MediaStore.Images.Media.BUCKET_DISPLAY_NAME),
            relativePath = cursor.getStringOrNull(MediaStore.Images.Media.RELATIVE_PATH)
        )
    }

    private fun Cursor.getStringOrNull(column: String): String? {
        val index = getColumnIndex(column)
        return if (index >= 0 && !isNull(index)) getString(index) else null
    }

    private fun Cursor.getLongOrZero(column: String): Long {
        val index = getColumnIndex(column)
        return if (index >= 0 && !isNull(index)) getLong(index) else 0L
    }

    private fun Cursor.getIntOrNull(column: String): Int? {
        val index = getColumnIndex(column)
        return if (index >= 0 && !isNull(index)) getInt(index) else null
    }
}
