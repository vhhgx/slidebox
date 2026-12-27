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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import com.local.slidebox.data.MediaTrashState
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

    var selected by mutableStateOf(emptySet<Long>())
    var dragging = false
    var selecting by mutableStateOf(false)
    var progress by mutableStateOf("")
    private var authorization: CompletableDeferred<Boolean>? = null
    fun clearSelection() { selected = emptySet(); selecting = false }
    fun toggle(id: Long) {
        if (busy) return
        selecting = true
        selected = if (id in selected) selected - id else selected + id
    }

    private suspend fun page(limit: Int, offset: Int) = when (albumId) {
        "@ALL" -> media.loadAllPhotos(limit, offset)
        "@RECENT" -> if (offset >= MediaRepository.RECENT_LIMIT) Result.success(emptyList())
            else media.loadRecentPhotos(minOf(limit, MediaRepository.RECENT_LIMIT - offset), offset)
        "@UNCATEGORIZED" -> media.loadUncategorizedPhotos(albums.targetAlbums.first().map { it.relativePath }.toSet(), limit, offset)
        else -> media.loadPhotos(albumId, limit, offset)
    }

    fun selectAll(invert: Boolean = false) {
        if (busy) return
        job?.cancel()
        loading = false
        busy = true
        progress = "读取整个相册…"
        val before = selected
        viewModelScope.launch {
            try {
                val (rows, ids) = withContext(Dispatchers.Default) {
                    val rows = page(Int.MAX_VALUE, 0).getOrThrow().distinctBy { it.id }
                    rows to rows.mapNotNullTo(hashSetOf()) { if (invert && it.id in before) null else it.id }
                }
                photos = rows
                totalCount = rows.size
                endReached = true
                selected = ids
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = "无法读取整个相册" }
            finally { busy = false; progress = "" }
        }
    }

    fun newDestination(name: String, copy: Boolean) {
        viewModelScope.launch {
            albums.createAlbum(name).onSuccess { batch(it, copy) }.onFailure { message = it.message }
        }
    }

    private suspend fun authorize(request: MediaOperationResult): Boolean = when (request) {
        MediaOperationResult.Success -> true
        is MediaOperationResult.Failed -> error(request.message)
        is MediaOperationResult.PermissionRequired -> {
            val answer = CompletableDeferred<Boolean>()
            authorization = answer
            pendingIntent = request.pendingIntent
            try { answer.await() } finally { authorization = null }
        }
    }

    fun batch(destination: AlbumItem?, copy: Boolean = false) {
        if (busy || selected.isEmpty()) return
        val targets = photos.filter { it.id in selected }
        job?.cancel()
        busy = true
        loading = false
        progress = "准备处理 ${targets.size} 张"
        viewModelScope.launch {
            val completed = hashSetOf<Long>()
            var problem: String? = null
            try {
                val modern = Build.VERSION.SDK_INT >= 30
                for (chunk in targets.chunked(400)) {
                    ensureActive()
                    val batch = chunk.filter { media.unchangedForUpload(it) }
                    if (batch.isEmpty()) continue
                    if (modern && !copy) {
                        val request = if (destination == null) media.createBatchTrashRequest(batch)
                            else media.createBatchWriteRequest(batch)
                        if (!authorize(request)) { problem = "已取消授权"; break }
                    }
                    val states = if (modern && destination == null) media.knownTrashStates(batch.map { it.uri }) else emptyMap()
                    for (photo in batch) {
                        ensureActive()
                        val ok = try {
                            when {
                                copy -> media.copyPhotoToAlbum(photo, requireNotNull(destination))
                                modern && destination == null -> (states[photo.uri] ?: media.queryTrashState(photo.uri).getOrNull()) == MediaTrashState.TRASHED
                                else -> {
                                    suspend fun applyOne() = if (destination == null) media.deleteLegacyPhoto(photo)
                                        else media.movePhotoToAlbum(photo, destination)
                                    val result = applyOne()
                                    if (!modern && result is MediaOperationResult.PermissionRequired) {
                                        if (!authorize(result)) error("已取消授权")
                                        applyOne() == MediaOperationResult.Success
                                    } else result == MediaOperationResult.Success
                                }
                            }
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { if (e.message == "已取消授权") throw e else false }
                        if (ok) completed.add(photo.id)
                        progress = "已完成 ${completed.size} / ${targets.size}"
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { problem = e.message ?: "操作中断" }
            finally {
                media.invalidateAlbums()
                if (!copy) {
                    photos = photos.filterNot { it.id in completed }
                    totalCount = (totalCount - completed.size).coerceAtLeast(photos.size)
                }
                selected = selected - completed
                selecting = selected.isNotEmpty()
                message = listOfNotNull(problem, "完成 ${completed.size} 张",
                    "未处理 ${selected.size} 张，已保留选择".takeIf { selecting }).joinToString(" · ")
                busy = false
                progress = ""
            }
        }
    }

    fun refresh() {
        if (busy || selecting) return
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
            page(if (reset) maxOf(PAGE_SIZE, photos.size.coerceAtMost(2000)) else PAGE_SIZE, offset).onSuccess { page ->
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
        authorization?.let { it.complete(granted); return }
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
