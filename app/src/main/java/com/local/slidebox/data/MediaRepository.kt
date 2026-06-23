package com.local.slidebox.data

import android.app.PendingIntent
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.data.model.MediaOperationResult
import com.local.slidebox.data.model.PhotoItem
import com.local.slidebox.util.FileMoveHelper
import com.local.slidebox.util.MediaStoreHelper
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MediaRepository(
    private val context: Context
) {
    private val resolver = context.contentResolver

    suspend fun loadAlbums(): Result<List<AlbumItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val photos = queryPhotos(limit = Int.MAX_VALUE)
            photos
                .groupBy { it.relativePath ?: it.bucketId ?: "unknown" }
                .map { (key, items) ->
                    val cover = items.maxByOrNull { it.dateModified }
                    AlbumItem(
                        id = key,
                        name = cover?.bucketName ?: key.trim('/').substringAfterLast('/').ifBlank { "其他相册" },
                        relativePath = cover?.relativePath ?: key,
                        photoCount = items.size,
                        coverUri = cover?.uri
                    )
                }
                .sortedWith(compareByDescending<AlbumItem> { it.photoCount }.thenBy { it.name })
        }
    }

    suspend fun countAllPhotos(): Result<Int> = withContext(Dispatchers.IO) {
        runCatching { countPhotos() }
    }

    suspend fun countRecentPhotos(limit: Int = RECENT_LIMIT): Result<Int> = withContext(Dispatchers.IO) {
        runCatching { minOf(countPhotos(), limit) }
    }

    suspend fun countUncategorizedPhotos(targetPaths: Set<String>): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            queryPhotos(limit = Int.MAX_VALUE)
                .count { photo -> !photo.isInTargetAlbum(targetPaths) }
        }
    }

    suspend fun loadRecentPhotos(limit: Int = RECENT_LIMIT, offset: Int = 0): Result<List<PhotoItem>> =
        withContext(Dispatchers.IO) {
            runCatching { queryPhotos(limit = limit, offset = offset) }
        }

    suspend fun loadAllPhotos(limit: Int = PAGE_SIZE, offset: Int = 0): Result<List<PhotoItem>> =
        withContext(Dispatchers.IO) {
            runCatching { queryPhotos(limit = limit, offset = offset) }
        }

    suspend fun loadUncategorizedPhotos(
        targetPaths: Set<String>,
        limit: Int = PAGE_SIZE,
        offset: Int = 0
    ): Result<List<PhotoItem>> = withContext(Dispatchers.IO) {
        runCatching {
            queryPhotos(limit = Int.MAX_VALUE)
                .asSequence()
                .filter { photo -> !photo.isInTargetAlbum(targetPaths) }
                .drop(offset)
                .take(limit)
                .toList()
        }
    }

    suspend fun loadCameraPhotos(limit: Int = PAGE_SIZE, offset: Int = 0): Result<List<PhotoItem>> =
        loadPhotosBySelection(
            selection = "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ? OR ${MediaStore.Images.Media.BUCKET_DISPLAY_NAME} = ?",
            selectionArgs = arrayOf("DCIM/Camera/%", "Camera"),
            limit = limit,
            offset = offset
        )

    suspend fun loadPhotos(
        albumId: String,
        limit: Int = PAGE_SIZE,
        offset: Int = 0
    ): Result<List<PhotoItem>> {
        val selection = "${MediaStore.Images.Media.RELATIVE_PATH} = ? OR ${MediaStore.Images.Media.BUCKET_ID} = ?"
        return loadPhotosBySelection(selection, arrayOf(albumId, albumId), limit, offset)
    }

    suspend fun refresh(): Result<List<AlbumItem>> = loadAlbums()

    private suspend fun loadPhotosBySelection(
        selection: String,
        selectionArgs: Array<String>,
        limit: Int,
        offset: Int
    ): Result<List<PhotoItem>> = withContext(Dispatchers.IO) {
        runCatching { queryPhotos(selection, selectionArgs, limit, offset) }
    }


    suspend fun insertImage(relativePath: String, displayName: String, input: InputStream): Result<PhotoItem?> = withContext(Dispatchers.IO) {
        runCatching {
            val targetPath = relativePath.ifBlank { "Pictures/Slidebox/" }.let { if (it.endsWith("/")) it else "$it/" }
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, mimeTypeFor(displayName))
                put(MediaStore.Images.Media.RELATIVE_PATH, targetPath)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStoreHelper.imageCollection, values) ?: error("无法创建本地图片")
            resolver.openOutputStream(uri)?.use { output -> input.copyTo(output) } ?: error("无法写入本地图片")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            }
            queryPhotos("${MediaStore.Images.Media._ID} = ?", arrayOf(ContentUris.parseId(uri).toString()), limit = 1).firstOrNull()
        }
    }

    suspend fun createBatchTrashRequest(photos: List<PhotoItem>): MediaOperationResult = withContext(Dispatchers.IO) {
        if (photos.isEmpty()) return@withContext MediaOperationResult.Success
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            MediaOperationResult.PermissionRequired(
                MediaStore.createTrashRequest(resolver, photos.map { it.uri }, true)
            )
        } else {
            deletePhotosSequentially(photos)
        }
    }

    suspend fun movePhotoToAlbum(photo: PhotoItem, albumName: String): MediaOperationResult =
        withContext(Dispatchers.IO) {
            tryMovePhotoToAlbum(photo, albumName)
        }

    suspend fun createBatchDeleteRequest(photos: List<PhotoItem>): MediaOperationResult = withContext(Dispatchers.IO) {
        if (photos.isEmpty()) return@withContext MediaOperationResult.Success
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            MediaOperationResult.PermissionRequired(
                MediaStore.createDeleteRequest(resolver, photos.map { it.uri })
            )
        } else {
            MediaOperationResult.Success
        }
    }

    suspend fun createBatchWriteRequest(photos: List<PhotoItem>): MediaOperationResult = withContext(Dispatchers.IO) {
        if (photos.isEmpty()) return@withContext MediaOperationResult.Success
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            MediaOperationResult.PermissionRequired(
                MediaStore.createWriteRequest(resolver, photos.map { it.uri })
            )
        } else {
            MediaOperationResult.Success
        }
    }

    suspend fun deletePhoto(photo: PhotoItem): MediaOperationResult = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return@withContext MediaOperationResult.PermissionRequired(
                MediaStore.createDeleteRequest(resolver, listOf(photo.uri))
            )
        }

        try {
            val deleted = resolver.delete(photo.uri, null, null)
            if (deleted > 0) MediaOperationResult.Success else MediaOperationResult.Failed("图片不存在或已被删除")
        } catch (exception: SecurityException) {
            recoverPermission(exception) ?: MediaOperationResult.Failed(exception.message ?: "删除失败")
        }
    }

    private fun tryMovePhotoToAlbum(photo: PhotoItem, albumName: String): MediaOperationResult {
        val targetPath = FileMoveHelper.normalizePicturesPath(albumName)
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.RELATIVE_PATH, targetPath)
            put(MediaStore.Images.Media.DISPLAY_NAME, FileMoveHelper.uniqueDisplayName(photo.displayName))
        }
        return try {
            val updated = resolver.update(photo.uri, values, null, null)
            if (updated > 0) MediaOperationResult.Success else MediaOperationResult.Failed("图片不存在或无法移动")
        } catch (exception: SecurityException) {
            recoverPermission(exception) ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                MediaOperationResult.PermissionRequired(
                    MediaStore.createWriteRequest(resolver, listOf(photo.uri))
                )
            } else {
                MediaOperationResult.Failed(exception.message ?: "移动失败")
            }
        } catch (exception: Exception) {
            MediaOperationResult.Failed(exception.message ?: "移动失败")
        }
    }

    private fun recoverPermission(exception: SecurityException): MediaOperationResult.PermissionRequired? {
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
            val recoverable = exception as? android.app.RecoverableSecurityException
            val pendingIntent: PendingIntent? = recoverable?.userAction?.actionIntent
            if (pendingIntent != null) return MediaOperationResult.PermissionRequired(pendingIntent)
        }
        return null
    }

    private fun deletePhotosSequentially(photos: List<PhotoItem>): MediaOperationResult {
        photos.forEach { photo ->
            try {
                val deleted = resolver.delete(photo.uri, null, null)
                if (deleted <= 0) return MediaOperationResult.Failed("图片不存在或已被删除：${photo.displayName}")
            } catch (exception: SecurityException) {
                return recoverPermission(exception) ?: MediaOperationResult.Failed(exception.message ?: "删除失败：${photo.displayName}")
            } catch (exception: Exception) {
                return MediaOperationResult.Failed(exception.message ?: "删除失败：${photo.displayName}")
            }
        }
        return MediaOperationResult.Success
    }

    private fun mimeTypeFor(displayName: String): String {
        val ext = displayName.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "image/jpeg"
    }

    private fun countPhotos(): Int {
        resolver.query(
            MediaStoreHelper.imageCollection,
            arrayOf(MediaStore.Images.Media._ID),
            null,
            null,
            null
        )?.use { cursor -> return cursor.count }
        return 0
    }

    private fun queryPhotos(
        selection: String? = null,
        selectionArgs: Array<String>? = null,
        limit: Int = PAGE_SIZE,
        offset: Int = 0
    ): List<PhotoItem> {
        val cappedLimit = if (limit == Int.MAX_VALUE) Int.MAX_VALUE else limit.coerceIn(1, 2_000)
        val sortOrder = "${MediaStore.Images.Media.DATE_MODIFIED} DESC, ${MediaStore.Images.Media.DATE_ADDED} DESC"
        val queryArgs = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, sortOrder)
            selection?.let { putString(ContentResolver.QUERY_ARG_SQL_SELECTION, it) }
            selectionArgs?.let { putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, it) }
            if (cappedLimit != Int.MAX_VALUE) {
                putInt(ContentResolver.QUERY_ARG_LIMIT, cappedLimit)
                putInt(ContentResolver.QUERY_ARG_OFFSET, offset.coerceAtLeast(0))
            }
        }

        val result = mutableListOf<PhotoItem>()
        resolver.query(
            MediaStoreHelper.imageCollection,
            MediaStoreHelper.imageProjection,
            queryArgs,
            null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                result += MediaStoreHelper.photoFromCursor(cursor)
            }
        }
        return result
    }

    private fun PhotoItem.isInTargetAlbum(paths: Set<String>): Boolean =
        paths.any { target -> relativePath.equals(target, ignoreCase = true) }

    companion object {
        const val PAGE_SIZE = 250
        const val RECENT_LIMIT = 250
    }
}
