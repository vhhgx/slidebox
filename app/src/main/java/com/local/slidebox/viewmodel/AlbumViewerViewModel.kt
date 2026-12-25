package com.local.slidebox.viewmodel

import android.app.PendingIntent
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.local.slidebox.data.AlbumRepository
import com.local.slidebox.data.MediaRepository
import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.data.model.MediaOperationResult
import com.local.slidebox.data.model.PhotoItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal class AlbumViewerViewModel(
    private val albumId: String,
    private val media: MediaRepository,
    private val albums: AlbumRepository
) : ViewModel() {
    var totalCount by mutableIntStateOf(0)
        private set
    var photos by mutableStateOf(emptyList<PhotoItem>())
        private set
    var destinations by mutableStateOf(emptyList<AlbumItem>())
        private set
    var loading by mutableStateOf(false)
        private set
    var endReached by mutableStateOf(false)
        private set
    var loadError by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
    var pendingIntent by mutableStateOf<PendingIntent?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    private var job: Job? = null
    private var pending: Operation? = null
    private data class Operation(val photo: PhotoItem, val destination: AlbumItem?)

    fun refresh() {
        if (busy) return
        job?.cancel()
        endReached = false
        loading = false
        loadMore(reset = true)
        viewModelScope.launch {
            totalCount = media.loadAlbums().getOrNull()?.firstOrNull { it.id == albumId }?.photoCount ?: 0
        }
    }

    fun loadMore(reset: Boolean = false) {
        if (loading || endReached || busy) return
        loading = true
        loadError = null
        val offset = if (reset) 0 else photos.size
        job = viewModelScope.launch {
            media.loadPhotos(albumId, PAGE_SIZE, offset).onSuccess { page ->
                val merged = if (reset) page else (photos + page).distinctBy { it.id }
                endReached = page.size < PAGE_SIZE || merged.size <= offset
                photos = merged
                if (endReached) totalCount = merged.size
            }.onFailure { loadError = if (reset) "无法读取相册" else "加载更多失败" }
            loading = false
        }
    }

    fun loadDestinations() {
        viewModelScope.launch {
            destinations = albums.library.first().merge(media.loadAlbums().getOrDefault(emptyList()), forSorting = true)
                .filterNot { it.id.equals(albumId, ignoreCase = true) }
        }
    }

    fun move(photo: PhotoItem, target: AlbumItem) = execute(Operation(photo, target))
    fun trash(photo: PhotoItem) = execute(Operation(photo, null))

    private fun execute(op: Operation, retry: Boolean = false) {
        if (busy || photos.none { it.id == op.photo.id }) return
        busy = true
        job?.cancel()
        loading = false
        viewModelScope.launch {
            val result = try {
                when {
                    op.destination != null -> media.movePhotoToAlbum(op.photo, op.destination)
                    Build.VERSION.SDK_INT >= 30 -> media.createBatchTrashRequest(listOf(op.photo))
                    else -> media.deleteLegacyPhoto(op.photo)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                MediaOperationResult.Failed("操作失败，请检查照片访问权限")
            }
            when (result) {
                MediaOperationResult.Success -> complete(op)
                is MediaOperationResult.Failed -> { busy = false; message = result.message }
                is MediaOperationResult.PermissionRequired -> if (!retry) {
                    pending = op
                    pendingIntent = result.pendingIntent
                } else {
                    busy = false
                    message = "系统未允许此操作"
                }
            }
        }
    }

    fun requestLaunched() { pendingIntent = null }

    fun permissionResult(granted: Boolean) {
        val op = pending ?: return
        pendingIntent = null
        pending = null
        busy = false
        when {
            !granted -> message = "已取消"
            op.destination == null && Build.VERSION.SDK_INT >= 30 -> complete(op)
            else -> execute(op, retry = true)
        }
    }

    private fun complete(op: Operation) {
        if (op.destination == null) media.invalidateAlbums()
        busy = false
        totalCount = (totalCount - 1).coerceAtLeast(0)
        photos = photos.filterNot { it.id == op.photo.id }
        message = when {
            op.destination != null -> "已移至 ${op.destination.name}"
            Build.VERSION.SDK_INT >= 30 -> "已移入回收站"
            else -> "已删除"
        }
        if (photos.isEmpty() && !endReached) loadMore()
    }

    private companion object { const val PAGE_SIZE = 120 }
}
