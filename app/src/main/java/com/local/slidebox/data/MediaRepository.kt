package com.local.slidebox.data

import android.app.PendingIntent
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
import com.local.slidebox.data.sync.SyncScanSafety
import com.local.slidebox.util.FileMoveHelper
import com.local.slidebox.util.MediaStoreHelper
import com.local.slidebox.util.PermissionHelper
import com.local.slidebox.util.PhotoReadAccess
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MediaRepository(
    private val context: Context
) {
    private val resolver = context.contentResolver

    private val albumLock = Mutex()
    private val changes = MutableStateFlow(0L)
    val albumChanges = changes.asStateFlow()
    private var cachedAlbums: List<AlbumItem>? = null
    private var cachedVersion = -1L
    private var cachedAccess: PhotoReadAccess? = null

    // One observer on the application repository. Batch camera and MediaStore bursts.
    fun observeAlbumChanges() {
        val handler = Handler(Looper.getMainLooper())
        val notify = Runnable { invalidateAlbums() }
        resolver.registerContentObserver(MediaStoreHelper.imageCollection, true, object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                handler.removeCallbacks(notify)
                handler.postDelayed(notify, 300L)
            }
        })
    }

    fun invalidateAlbums() { changes.update { it + 1 } }

    suspend fun loadAlbums(): Result<List<AlbumItem>> = withContext(Dispatchers.IO) {
        albumLock.withLock {
            val version = changes.value
            val access = PermissionHelper.photoReadAccess(context)
            if (access == PhotoReadAccess.NONE) {
                cachedAlbums = null
                cachedAccess = null
                return@withLock Result.success(emptyList())
            }
            if (access == PhotoReadAccess.FULL && cachedAccess == access && cachedVersion == version) {
                cachedAlbums?.let { return@withLock Result.success(it) }
            }
            runCatching { readAlbumIndex() }.onSuccess {
                cachedVersion = version
                cachedAccess = access
                cachedAlbums = it
            }
        }
    }

    /** Keep one cover and one counter per album, without materializing every photo. */
    private fun readAlbumIndex(): List<AlbumItem> {
        val columns = arrayOf(MediaStore.Images.Media.RELATIVE_PATH, MediaStore.Images.Media.BUCKET_ID,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME, MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_MODIFIED)
        val index = mutableMapOf<String, AlbumCover>()
        val rows = resolver.query(MediaStoreHelper.imageCollection, columns, null, null, null)
            ?: error("媒体库未返回相册信息")
        rows.use {
            while (it.moveToNext()) {
                val path = it.getString(0)
                val key = path ?: it.getString(1) ?: "unknown"
                val cover = index.getOrPut(key) { AlbumCover() }
                cover.count++
                val modified = it.getLong(4)
                val id = it.getLong(3)
                if (modified > cover.modified || (modified == cover.modified && id > cover.id)) {
                    cover.id = id
                    cover.modified = modified
                    cover.name = it.getString(2) ?: key.trim('/').substringAfterLast('/').ifBlank { "其他相册" }
                }
            }
        }
        return index.map { (key, cover) ->
            AlbumItem(key, cover.name, key, cover.count, ContentUris.withAppendedId(MediaStoreHelper.imageCollection, cover.id),
                coverModified = cover.modified)
        }.sortedWith(compareByDescending<AlbumItem> { it.photoCount }.thenBy { it.name })
    }

    private class AlbumCover(var name: String = "", var count: Int = 0, var modified: Long = -1, var id: Long = -1)

    suspend fun countAllPhotos() = loadAlbums().map { albums -> albums.sumOf { it.photoCount } }

    suspend fun countRecentPhotos(limit: Int = RECENT_LIMIT) = countAllPhotos().map { minOf(it, limit) }

    suspend fun countUncategorizedPhotos(targetPaths: Set<String>) = loadAlbums().map { albums ->
        albums.uncategorizedCount(targetPaths)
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
            queryPhotos(limit = limit, offset = offset,
                excludedPaths = targetPaths.mapTo(hashSetOf()) { it.albumKey() })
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

    internal suspend fun unchangedForUpload(photo: PhotoItem): Boolean = withContext(Dispatchers.IO) {
        PermissionHelper.hasPhotoReadPermission(context) &&
            queryPhotos("${MediaStore.Images.Media._ID} = ?", arrayOf(photo.id.toString()), 1).singleOrNull() == photo
    }

    suspend fun scanAlbumForSync(
        albumId: String, destinationRoot: String? = null, onlyNames: Set<String>? = null
    ): Result<List<PhotoItem>> = withContext(Dispatchers.IO) {
        runCatching {
            require(PermissionHelper.photoReadAccess(context) == PhotoReadAccess.FULL) {
                "同步完整相册需要允许访问所有照片"
            }
            // Only inbound archives include subfolders. Never expand the source of an upload or move.
            val prefix = destinationRoot?.takeIf { it.isNotBlank() }?.trimEnd('/')?.plus("/")
            val albumSelection = "(${MediaStore.Images.Media.RELATIVE_PATH} = ? OR ${MediaStore.Images.Media.BUCKET_ID} = ?)"
            val photos = when {
                onlyNames != null -> {
                    require(prefix == null)
                    onlyNames.chunked(128).flatMap { names ->
                        val placeholders = names.joinToString(",") { "?" }
                        queryPhotos(
                            "$albumSelection AND ${MediaStore.Images.Media.DISPLAY_NAME} IN ($placeholders)",
                            arrayOf(albumId, albumId, *names.toTypedArray()), Int.MAX_VALUE
                        ).filter { it.displayName in onlyNames }
                    }
                }
                prefix == null -> queryPhotos(albumSelection, arrayOf(albumId, albumId), Int.MAX_VALUE)
                else -> queryPhotos(
                    selection = "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?",
                    selectionArgs = arrayOf("$prefix%"),
                    limit = Int.MAX_VALUE
                ).filter { it.relativePath?.startsWith(prefix, ignoreCase = true) == true }
            }
            check(PermissionHelper.photoReadAccess(context) == PhotoReadAccess.FULL) {
                "照片权限在扫描过程中发生变化，请重新授权后再同步"
            }
            SyncScanSafety.uniqueIndex(
                items = photos,
                keyOf = { it.syncKey(prefix) },
                sourceLabel = "相册"
            ).getOrThrow()
            photos
        }
    }

    suspend fun refresh(): Result<List<AlbumItem>> {
        invalidateAlbums()
        return loadAlbums()
    }

    private suspend fun loadPhotosBySelection(
        selection: String,
        selectionArgs: Array<String>,
        limit: Int,
        offset: Int
    ): Result<List<PhotoItem>> = withContext(Dispatchers.IO) {
        runCatching { queryPhotos(selection, selectionArgs, limit, offset) }
    }


    suspend fun insertImage(relativePath: String, displayName: String, input: InputStream, expectedSize: Long? = null): Result<PhotoItem?> = withContext(Dispatchers.IO) {
        runCatching {
            val targetPath = relativePath.ifBlank { "Pictures/Slidebox/" }.let { if (it.endsWith("/")) it else "$it/" }
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, mimeTypeFor(displayName))
                put(MediaStore.Images.Media.RELATIVE_PATH, targetPath)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStoreHelper.imageCollection, values) ?: error("无法创建本地图片")
            var published = false
            try {
                val size = resolver.openOutputStream(uri)?.use { output -> input.copyTo(output) } ?: error("无法写入本地图片")
                check(expectedSize == null || expectedSize == size) { "下载文件大小与计划不符，已取消写入" }
                val assigned = resolver.query(uri, arrayOf(MediaStore.Images.Media.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
                check(assigned == displayName) { "下载期间目标文件名已被占用，已保留原文件" }
                check(resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null) == 1)
                published = true
                queryPhotos("${MediaStore.Images.Media._ID} = ?", arrayOf(ContentUris.parseId(uri).toString()), limit = 1).firstOrNull()
            } finally {
                if (!published) runCatching { resolver.delete(uri, null, null) }
            }
        }
    }

    suspend fun createBatchTrashRequest(photos: List<PhotoItem>): MediaOperationResult = withContext(Dispatchers.IO) {
        if (photos.isEmpty()) return@withContext MediaOperationResult.Success
        createTrashRequestForUris(photos.map { it.uri })
    }

    suspend fun createTrashRequestForUris(uris: List<android.net.Uri>): MediaOperationResult = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) return@withContext MediaOperationResult.Success
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                MediaOperationResult.PermissionRequired(
                    MediaStore.createTrashRequest(resolver, uris, true)
                )
            }.getOrElse { error ->
                MediaOperationResult.Failed(error.message ?: "无法创建系统回收站请求")
            }
        } else {
            MediaOperationResult.Failed("Android 10 不支持可恢复的同步回收，已保留手机原文件")
        }
    }

    /** Read only the requested image rows. Missing rows and vendor-specific URIs still need
     * the individual query, since a provider may silently omit some results in collection queries. */
    internal suspend fun knownTrashStates(uris: Collection<android.net.Uri>): Map<android.net.Uri, MediaTrashState> =
        withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || uris.size < 2) return@withContext emptyMap()
            val collection = MediaStoreHelper.imageCollection
            val ids = uris.mapNotNull { uri ->
                val id = uri.lastPathSegment?.toLongOrNull() ?: return@mapNotNull null
                id.takeIf { ContentUris.withAppendedId(collection, it) == uri }
            }.toSet()
            val found = mutableMapOf<android.net.Uri, MediaTrashState>()
            val projection = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.IS_TRASHED)
            for (batch in ids.chunked(400)) {
                val args = Bundle().apply {
                    putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
                    putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "_id IN (${batch.joinToString { "?" }})")
                    putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, batch.map(Long::toString).toTypedArray())
                }
                try {
                    resolver.query(collection, projection, args, null)?.use { cursor ->
                        val idIndex = cursor.getColumnIndexOrThrow(projection[0])
                        val trashIndex = cursor.getColumnIndexOrThrow(projection[1])
                        while (cursor.moveToNext()) {
                            val id = cursor.getLong(idIndex)
                            if (id !in ids || cursor.isNull(trashIndex)) continue
                            val uri = ContentUris.withAppendedId(collection, id)
                            found[uri] = if (cursor.getInt(trashIndex) == 1) MediaTrashState.TRASHED else MediaTrashState.VISIBLE
                        }
                    }
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    // Use queryTrashState for any URI that could not be verified here.
                }
            }
            found
        }

    suspend fun queryTrashState(uri: android.net.Uri): Result<MediaTrashState> = withContext(Dispatchers.IO) {
        runCatching {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) error("当前 Android 版本不支持系统回收站状态查询")
            val queryArgs = Bundle().apply {
                putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
            }
            val cursor = resolver.query(
                uri,
                arrayOf(MediaStore.Images.Media._ID, MediaStore.MediaColumns.IS_TRASHED),
                queryArgs,
                null
            ) ?: error("系统回收站状态查询失败，未返回游标")
            cursor.use {
                if (!cursor.moveToFirst()) {
                    MediaTrashState.MISSING
                } else {
                    val trashed = cursor.getInt(
                        cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.IS_TRASHED)
                    ) != 0
                    if (trashed) MediaTrashState.TRASHED else MediaTrashState.VISIBLE
                }
            }
        }
    }

    suspend fun createBatchRestoreRequest(uris: List<android.net.Uri>): MediaOperationResult =
        withContext(Dispatchers.IO) {
            if (uris.isEmpty()) return@withContext MediaOperationResult.Success
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                return@withContext MediaOperationResult.Failed("Android 11 以下不支持从系统回收站恢复")
            }
            runCatching {
                MediaOperationResult.PermissionRequired(
                    MediaStore.createTrashRequest(resolver, uris, false)
                )
            }.getOrElse { error ->
                MediaOperationResult.Failed(error.message ?: "无法创建系统回收站恢复请求")
            }
        }

    suspend fun copyPhotoToAlbum(photo: PhotoItem, destination: AlbumItem): Boolean = withContext(Dispatchers.IO) {
        val path = mediaDestinationPath(destination.relativePath) ?: return@withContext false
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.RELATIVE_PATH, path)
            put(MediaStore.MediaColumns.DISPLAY_NAME, photo.displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, photo.mimeType ?: resolver.getType(photo.uri) ?: "image/jpeg")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStoreHelper.imageCollection, values) ?: return@withContext false
        var published = false
        try {
            val bytes = requireNotNull(resolver.openInputStream(photo.uri)).use { input ->
                requireNotNull(resolver.openOutputStream(uri)).use { input.copyTo(it) }
            }
            check(bytes > 0 && bytes == photo.size)
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            published = resolver.update(uri, values, null, null) == 1
            published
        } finally {
            if (!published) resolver.delete(uri, null, null)
        }
    }

    suspend fun movePhotoToAlbum(photo: PhotoItem, destination: AlbumItem): MediaOperationResult =
        withContext(Dispatchers.IO) {
            val path = mediaDestinationPath(destination.relativePath)
                ?: return@withContext MediaOperationResult.Failed("无法直接移入此目录")
            if (photo.relativePath?.albumKey() == path.albumKey()) {
                return@withContext MediaOperationResult.Failed("照片已在此相册")
            }
            tryMovePhotoToAlbum(photo, path).also { if (it == MediaOperationResult.Success) invalidateAlbums() }
        }

    suspend fun createBatchWriteRequest(photos: List<PhotoItem>): MediaOperationResult = withContext(Dispatchers.IO) {
        if (photos.isEmpty()) return@withContext MediaOperationResult.Success
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                MediaOperationResult.PermissionRequired(
                    MediaStore.createWriteRequest(resolver, photos.map { it.uri })
                )
            }.getOrElse { error -> MediaOperationResult.Failed(error.message ?: "无法申请照片移动权限") }
        } else {
            MediaOperationResult.Success
        }
    }

    /** Only for the explicit permanent-delete confirmation on Android 10. */
    internal suspend fun deleteLegacyPhoto(photo: PhotoItem): MediaOperationResult = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return@withContext MediaOperationResult.Failed("请使用系统回收站")
        }
        try {
            if (resolver.delete(photo.uri, null, null) > 0) {
                invalidateAlbums()
                MediaOperationResult.Success
            } else MediaOperationResult.Failed("图片不存在或已被删除")
        } catch (exception: SecurityException) {
            recoverPermission(exception) ?: MediaOperationResult.Failed(exception.message ?: "删除失败")
        } catch (exception: Exception) {
            MediaOperationResult.Failed(exception.message ?: "删除失败")
        }
    }

    private fun tryMovePhotoToAlbum(photo: PhotoItem, targetPath: String): MediaOperationResult {
        val displayName = FileMoveHelper.uniqueDisplayName(photo.displayName) { candidate ->
            displayNameExists(targetPath, candidate, photo.id)
        }
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.RELATIVE_PATH, targetPath)
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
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

    private fun displayNameExists(targetPath: String, displayName: String, movingPhotoId: Long): Boolean {
        val selection = "${MediaStore.Images.Media.RELATIVE_PATH} = ? AND " +
            "${MediaStore.Images.Media.DISPLAY_NAME} = ? AND " +
            "${MediaStore.Images.Media._ID} <> ?"
        return resolver.query(
            MediaStoreHelper.imageCollection,
            arrayOf(MediaStore.Images.Media._ID),
            selection,
            arrayOf(targetPath, displayName, movingPhotoId.toString()),
            null
        )?.use { cursor -> cursor.moveToFirst() } ?: false
    }

    private fun recoverPermission(exception: SecurityException): MediaOperationResult.PermissionRequired? {
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
            val recoverable = exception as? android.app.RecoverableSecurityException
            val pendingIntent: PendingIntent? = recoverable?.userAction?.actionIntent
            if (pendingIntent != null) return MediaOperationResult.PermissionRequired(pendingIntent)
        }
        return null
    }

    private fun mimeTypeFor(displayName: String): String {
        val ext = displayName.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "image/jpeg"
    }

    private fun queryPhotos(
        selection: String? = null,
        selectionArgs: Array<String>? = null,
        limit: Int = PAGE_SIZE,
        offset: Int = 0,
        excludedPaths: Set<String> = emptySet()
    ): List<PhotoItem> {
        val cappedLimit = if (limit == Int.MAX_VALUE) Int.MAX_VALUE else limit.coerceIn(1, 2_000)
        val sortOrder = "${MediaStore.Images.Media.DATE_MODIFIED} DESC, ${MediaStore.Images.Media.DATE_ADDED} DESC, ${MediaStore.Images.Media._ID} DESC"
        val queryArgs = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, sortOrder)
            selection?.let { putString(ContentResolver.QUERY_ARG_SQL_SELECTION, it) }
            selectionArgs?.let { putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, it) }
            if (cappedLimit != Int.MAX_VALUE && excludedPaths.isEmpty()) {
                putInt(ContentResolver.QUERY_ARG_LIMIT, cappedLimit)
                putInt(ContentResolver.QUERY_ARG_OFFSET, offset.coerceAtLeast(0))
            }
        }

        val result = mutableListOf<PhotoItem>()
        val cursor = resolver.query(
            MediaStoreHelper.imageCollection,
            MediaStoreHelper.imageProjection,
            queryArgs,
            null
        ) ?: error("媒体库查询失败，未返回照片游标")
        cursor.use {
            // Filter before counting the offset. Read only the path for rows outside the page,
            // instead of creating a PhotoItem and a content URI for every image in the library.
            val pathColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.RELATIVE_PATH)
            var skip = if (excludedPaths.isEmpty()) 0 else offset.coerceAtLeast(0)
            while (result.size < cappedLimit && cursor.moveToNext()) {
                if (excludedPaths.isNotEmpty() && cursor.getString(pathColumn)?.albumKey() in excludedPaths) continue
                if (skip > 0) {
                    skip--
                    continue
                }
                result += MediaStoreHelper.photoFromCursor(cursor)
            }
        }
        return result
    }

    companion object {
        const val PAGE_SIZE = 250
        const val RECENT_LIMIT = 250
    }
}

enum class MediaTrashState {
    VISIBLE,
    TRASHED,
    MISSING
}

internal fun List<AlbumItem>.uncategorizedCount(targetPaths: Set<String>): Int {
    val targets = targetPaths.mapTo(hashSetOf()) { it.albumKey() }
    return sumOf { if (it.relativePath.albumKey() in targets) 0 else it.photoCount }
}

internal fun PhotoItem.syncKey(root: String?): String {
    if (root.isNullOrBlank()) return displayName
    val prefix = root.trimEnd('/') + "/"
    val folder = relativePath.orEmpty()
    check(folder.startsWith(prefix, ignoreCase = true)) { "照片不在预期目录内" }
    return folder.drop(prefix.length) + displayName
}
