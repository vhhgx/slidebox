package com.local.slidebox.viewmodel

import android.app.PendingIntent
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.local.slidebox.data.AlbumRepository
import com.local.slidebox.data.MediaRepository
import com.local.slidebox.data.uncategorizedCount
import com.local.slidebox.data.SortHistoryRepository
import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.data.model.MediaOperationResult
import com.local.slidebox.data.model.PhotoItem
import com.local.slidebox.data.model.PhotoSourceType
import com.local.slidebox.data.model.SortAction
import com.local.slidebox.data.model.SortActionType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class PendingOperationType { MOVE, LEGACY_DELETE, BATCH_MOVE, BATCH_TRASH }

data class QueuedSortAction(
    val photo: PhotoItem,
    val actionType: SortActionType,
    val targetAlbum: AlbumItem? = null,
    val failureReason: String? = null
)

data class PendingMediaRequest(
    val pendingIntent: PendingIntent,
    val type: PendingOperationType,
    val photo: PhotoItem,
    val targetAlbum: AlbumItem? = null
)

data class SortUiState(
    val isLoading: Boolean = false,
    val isApplying: Boolean = false,
    val pageFailed: Boolean = false,
    val sourceType: PhotoSourceType = PhotoSourceType.RECENT,
    val selectedAlbumId: String? = null,
    val sourceAlbums: List<AlbumItem> = emptyList(),
    val photos: List<PhotoItem> = emptyList(),
    val currentIndex: Int = 0,
    val targetAlbums: List<AlbumItem> = emptyList(),
    val queuedActions: List<QueuedSortAction> = emptyList(),
    val appliedCount: Int = 0,
    val totalCount: Int = 0,
    val message: String? = null,
    val error: String? = null,
    val pendingPermissionRequest: PendingMediaRequest? = null,
    val isFinished: Boolean = false,
    val shouldReturnAfterApply: Boolean = false
) {
    val currentPhoto: PhotoItem? = photos.getOrNull(currentIndex)
    val previousPhoto: PhotoItem? = photos.getOrNull(currentIndex - 1) ?: photos.lastOrNull { it.id != currentPhoto?.id }
    val nextPhoto: PhotoItem? = photos.getOrNull(currentIndex + 1) ?: photos.firstOrNull { it.id != currentPhoto?.id }
    val queuedMoveCount: Int = queuedActions.count { it.actionType == SortActionType.MOVE }
    val queuedDeleteCount: Int = queuedActions.count { it.actionType == SortActionType.DELETE }
    val queuedDeleteActions: List<QueuedSortAction> = queuedActions.filter { it.actionType == SortActionType.DELETE }
    val canUndo: Boolean = queuedActions.isNotEmpty() && !isApplying
    val failedCount: Int = queuedActions.count { it.failureReason != null }
    private val resultCounts = "成功 ${appliedCount} 项，失败 ${failedCount} 项"
    val progressText: String = if (!isApplying && failedCount > 0) {
        resultCounts
    } else if (photos.isEmpty()) {
        "${queuedActions.size} / $totalCount"
    } else {
        "${queuedActions.size + currentIndex + 1} / $totalCount"
    }

    internal fun startApplying() = copy(
        isApplying = true,
        appliedCount = 0,
        queuedActions = queuedActions.map { if (it.failureReason == null) it else it.copy(failureReason = null) },
        message = null,
        error = null,
        shouldReturnAfterApply = false
    )

    // A failed action stays editable, but only a new confirmation can retry it.
    internal fun actionsToApply() = queuedActions.filter { it.failureReason == null }

    internal fun applied(actions: List<QueuedSortAction>): SortUiState {
        val ids = actions.mapTo(hashSetOf()) { it.photo.id }
        val remaining = queuedActions.filterNot { it.photo.id in ids }
        return copy(
            queuedActions = remaining,
            appliedCount = appliedCount + (queuedActions.size - remaining.size)
        )
    }

    internal fun failed(actions: List<QueuedSortAction>, reason: String): SortUiState {
        val ids = actions.mapTo(hashSetOf()) { it.photo.id }
        return copy(queuedActions = queuedActions.map {
            if (it.photo.id in ids) it.copy(failureReason = reason.ifBlank { "操作失败，原因未知" }) else it
        })
    }

    internal fun finishApplying(interruption: String? = null): SortUiState {
        if (queuedActions.isEmpty()) return copy(isApplying = false, message = resultCounts, error = null)

        val reasons = queuedActions.mapNotNull { it.failureReason }.distinct()
        val unprocessed = queuedActions.size - failedCount
        val summary = buildString {
            append(resultCounts)
            if (unprocessed > 0) append("，${unprocessed} 项未执行")
            if (interruption != null) append("。$interruption")
            if (reasons.isNotEmpty()) append("。").append(reasons.joinToString("；"))
            append("。点“完成”重试")
        }
        return copy(isApplying = false, message = null, error = summary, shouldReturnAfterApply = false)
    }

    internal fun clearMessages() = copy(
        message = null,
        error = null,
        // SortScreen clears the snackbar after it has been shown.
        shouldReturnAfterApply = message != null && appliedCount > 0 && queuedActions.isEmpty() && !isApplying
    )
}

class SortViewModel(
    private val mediaRepository: MediaRepository,
    private val albumRepository: AlbumRepository,
    private val sortHistoryRepository: SortHistoryRepository,
    initialSourceType: PhotoSourceType,
    initialAlbumId: String?,
    private val picked: List<PhotoItem> = emptyList()
) : ViewModel() {
    private var activeSourceType: PhotoSourceType = initialSourceType
    private var activeAlbumId: String? = initialAlbumId

    private val _uiState = MutableStateFlow(
        SortUiState(
            sourceType = initialSourceType,
            selectedAlbumId = initialAlbumId
        )
    )
    val uiState: StateFlow<SortUiState> = _uiState.asStateFlow()

    private val executionQueue = ArrayDeque<QueuedSortAction>()
    private var pendingPermissionAction: QueuedSortAction? = null
    private var pendingPermissionActions: List<QueuedSortAction> = emptyList()

    private val sources = MutableStateFlow<List<AlbumItem>>(emptyList())
    private var loadJob: Job? = null
    private var targetPaths: Set<String> = emptySet()
    private val seen = hashSetOf<Long>()
    private var nextOffset = 0
    private var more = true

    init {
        viewModelScope.launch {
            combine(sources, albumRepository.library) { media, library ->
                media to library.merge(media, forSorting = true)
            }.flowOn(Dispatchers.Default).collect { (media, targets) ->
                _uiState.update { it.copy(sourceAlbums = media, targetAlbums = targets) }
            }
        }
        load()
    }

    fun selectSource(sourceType: PhotoSourceType, albumId: String? = null) {
        val normalizedAlbumId = if (sourceType == PhotoSourceType.ALBUM) albumId else null
        if (uiState.value.isApplying || (activeSourceType == sourceType && activeAlbumId == normalizedAlbumId)) return
        activeSourceType = sourceType
        activeAlbumId = normalizedAlbumId
        loadFirstPage()
    }

    fun load() {
        if (uiState.value.isApplying) return
        if (uiState.value.pageFailed && nextOffset > 0) {
            fetchPage()
        } else {
            loadFirstPage()
        }
    }

    private fun loadFirstPage() {
        loadJob?.cancel()
        executionQueue.clear()
        pendingPermissionAction = null
        pendingPermissionActions = emptyList()
        seen.clear()
        nextOffset = 0
        more = true
        _uiState.update {
            SortUiState(isLoading = true, sourceType = activeSourceType, selectedAlbumId = activeAlbumId,
                sourceAlbums = it.sourceAlbums, targetAlbums = it.targetAlbums)
        }
        fetchPage()
    }

    // Keep the source snapshot fixed while sorting. A move or an undo changes the visible
    // list, but cannot shift the next MediaStore offset until actions are actually applied.
    private fun fetchPage() {
        if (!more || loadJob?.isActive == true || uiState.value.isApplying) return
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, pageFailed = false, error = null) }
            try {
                if (nextOffset == 0) {
                    targetPaths = albumRepository.targetAlbums.first().mapTo(hashSetOf()) { it.relativePath }
                    val media = mediaRepository.loadAlbums().getOrThrow()
                    sources.value = media
                    val count = when (activeSourceType) {
                        PhotoSourceType.RECENT -> media.sumOf { it.photoCount }.coerceAtMost(MediaRepository.RECENT_LIMIT)
                        PhotoSourceType.ALL -> media.sumOf { it.photoCount }
                        PhotoSourceType.UNCATEGORIZED -> media.uncategorizedCount(targetPaths)
                        PhotoSourceType.ALBUM -> if (activeAlbumId == "@selected") picked.size else media.firstOrNull { it.id == activeAlbumId }?.photoCount ?: 0
                    }
                    _uiState.update { it.copy(totalCount = count) }
                }
                do {
                    val rows = when (activeSourceType) {
                        PhotoSourceType.RECENT -> mediaRepository.loadRecentPhotos()
                        PhotoSourceType.ALL -> mediaRepository.loadAllPhotos(offset = nextOffset)
                        PhotoSourceType.UNCATEGORIZED -> mediaRepository.loadUncategorizedPhotos(targetPaths, offset = nextOffset)
                        PhotoSourceType.ALBUM -> if (activeAlbumId == "@selected") Result.success(picked) else mediaRepository.loadPhotos(activeAlbumId.orEmpty(), offset = nextOffset)
                    }.getOrThrow()
                    nextOffset += rows.size
                    val fresh = rows.filter { seen.add(it.id) }
                    more = activeSourceType != PhotoSourceType.RECENT && rows.size == MediaRepository.PAGE_SIZE &&
                        nextOffset < uiState.value.totalCount
                    _uiState.update { state ->
                        val photos = state.photos + fresh
                        state.copy(
                            photos = photos,
                            isLoading = more && fresh.isEmpty(),
                            totalCount = if (more) state.totalCount else seen.size,
                            isFinished = photos.isEmpty() && !more
                        )
                    }
                } while (more && fresh.isEmpty())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.update { it.copy(isLoading = false, pageFailed = true, error = error.message ?: "读取照片失败") }
            }
        }
    }

    private fun prefetch() {
        val state = uiState.value
        if (state.photos.size - state.currentIndex <= 12) fetchPage()
    }

    fun previousPhoto() {
        _uiState.update { state ->
            val size = state.photos.size
            if (size <= 1) state.copy(currentIndex = 0) else state.copy(currentIndex = (state.currentIndex - 1 + size) % size)
        }
        prefetch()
    }

    fun nextPhoto() {
        _uiState.update { state ->
            val size = state.photos.size
            when {
                size <= 1 -> state.copy(currentIndex = 0)
                state.currentIndex == size - 1 && more -> state
                else -> state.copy(currentIndex = (state.currentIndex + 1) % size)
            }
        }
        prefetch()
    }

    fun moveCurrentPhoto(album: AlbumItem) {
        val photo = uiState.value.currentPhoto ?: return
        stageAction(QueuedSortAction(photo = photo, actionType = SortActionType.MOVE, targetAlbum = album))
    }

    fun deleteCurrentPhoto() {
        val photo = uiState.value.currentPhoto ?: return
        stageAction(QueuedSortAction(photo = photo, actionType = SortActionType.DELETE))
    }

    fun undoLastQueuedAction() {
        val action = uiState.value.queuedActions.lastOrNull() ?: return
        restoreQueuedAction(action)
    }

    fun restoreQueuedDeletes(photoIds: Set<Long>) {
        val actions = uiState.value.queuedActions.filter {
            it.actionType == SortActionType.DELETE && it.photo.id in photoIds
        }
        if (actions.isEmpty()) return
        _uiState.update { state ->
            val restored = state.photos.toMutableList().apply {
                addAll(state.currentIndex.coerceIn(0, size), actions.map { it.photo })
            }
            state.copy(
                photos = restored,
                queuedActions = state.queuedActions.filterNot { it.actionType == SortActionType.DELETE && it.photo.id in photoIds },
                isFinished = false,
                message = null,
                error = null
            )
        }
    }

    fun keepQueuedDeletes(photoIds: Set<Long>) {
        if (photoIds.isEmpty()) return
        _uiState.update { state ->
            val kept = state.queuedDeleteActions.count { it.photo.id in photoIds }
            if (kept == 0) return@update state
            state.copy(
                message = "已将 $kept 张照片标记为删除，点击“完成”后生效",
                error = null
            )
        }
    }

    fun discardPendingActions() {
        val actions = uiState.value.queuedActions
        if (actions.isEmpty()) return
        _uiState.update { state ->
            val restoredPhotos = state.photos.toMutableList().apply {
                addAll(state.currentIndex.coerceIn(0, size), actions.map { it.photo })
            }
            state.copy(
                photos = restoredPhotos,
                queuedActions = emptyList(),
                isFinished = false,
                message = null,
                error = null
            )
        }
    }

    fun confirmPendingActions() {
        val actions = uiState.value.queuedActions
        if (actions.isEmpty()) {
            _uiState.update { it.copy(error = "没有待执行操作") }
            return
        }
        if (uiState.value.isApplying) return

        executionQueue.clear()
        pendingPermissionAction = null
        pendingPermissionActions = emptyList()
        _uiState.update { it.startApplying() }
        viewModelScope.launch { beginBatchExecution() }
    }

    fun createAlbum(name: String) {
        viewModelScope.launch {
            albumRepository.createAlbum(name)
                .onSuccess {
                    _uiState.update { it.copy(message = null, error = null) }
                }
                .onFailure { error -> _uiState.update { it.copy(error = error.message ?: "创建相册失败") } }
        }
    }

    fun onScopedStorageResult(granted: Boolean) {
        val request = uiState.value.pendingPermissionRequest ?: return
        val batchActions = pendingPermissionActions
        val singleAction = pendingPermissionAction
        pendingPermissionAction = null
        pendingPermissionActions = emptyList()
        _uiState.update { it.copy(pendingPermissionRequest = null) }

        if (!granted) {
            _uiState.update { it.finishApplying("系统授权请求已取消，待执行操作已保留") }
            return
        }

        viewModelScope.launch {
            when (request.type) {
                PendingOperationType.BATCH_TRASH -> {
                    // Android has already performed the operation. Never issue a follow-up delete.
                    mediaRepository.invalidateAlbums()
                    _uiState.update { it.applied(batchActions) }
                    sortHistoryRepository.recordBatch(batchActions.map { it.historyEntry() })
                    beginBatchExecution()
                }
                PendingOperationType.BATCH_MOVE -> {
                    executionQueue.clear()
                    batchActions.forEach { executionQueue.addLast(it) }
                    processNextQueuedAction()
                }
                PendingOperationType.LEGACY_DELETE -> singleAction?.let {
                    // Android 10's recoverable security exception grants permission only.
                    executeLegacyDelete(it, retry = true)
                }
                PendingOperationType.MOVE -> singleAction?.let { executeMoveAfterPermission(it) }
            }
        }
    }

    fun clearMessages() {
        _uiState.update { it.clearMessages() }
    }

    private suspend fun beginBatchExecution() {
        val actions = uiState.value.actionsToApply()
        if (actions.isEmpty()) {
            _uiState.update { it.finishApplying() }
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            executionQueue.clear()
            executionQueue.addAll(actions)
            processNextQueuedAction()
            return
        }
        val deletes = actions.asSequence().filter { it.actionType == SortActionType.DELETE }
            .take(MEDIA_REQUEST_LIMIT).toList()
        if (deletes.isEmpty()) {
            requestBatchWrite(actions.take(MEDIA_REQUEST_LIMIT))
            return
        }

        when (val result = mediaRepository.createBatchTrashRequest(deletes.map { it.photo })) {
            MediaOperationResult.Success -> _uiState.update { it.finishApplying("未收到系统回收确认") }
            is MediaOperationResult.PermissionRequired -> {
                pendingPermissionActions = deletes
                _uiState.update {
                    it.copy(
                        pendingPermissionRequest = PendingMediaRequest(
                            pendingIntent = result.pendingIntent,
                            type = PendingOperationType.BATCH_TRASH,
                            photo = deletes.first().photo
                        )
                    )
                }
            }
            is MediaOperationResult.Failed -> _uiState.update { it.failed(deletes, result.message).finishApplying() }
        }
    }

    private suspend fun requestBatchWrite(moves: List<QueuedSortAction>) {
        when (val result = mediaRepository.createBatchWriteRequest(moves.map { it.photo })) {
            MediaOperationResult.Success -> {
                executionQueue.clear()
                moves.forEach { executionQueue.addLast(it) }
                processNextQueuedAction()
            }
            is MediaOperationResult.PermissionRequired -> {
                pendingPermissionActions = moves
                _uiState.update {
                    it.copy(
                        pendingPermissionRequest = PendingMediaRequest(
                            pendingIntent = result.pendingIntent,
                            type = PendingOperationType.BATCH_MOVE,
                            photo = moves.first().photo
                        )
                    )
                }
            }
            is MediaOperationResult.Failed -> _uiState.update { it.failed(moves, result.message).finishApplying() }
        }
    }

    private fun stageAction(action: QueuedSortAction) {
        if (uiState.value.isApplying) return
        _uiState.update { state ->
            val nextPhotos = state.photos.filterNot { it.id == action.photo.id }
            val nextIndex = state.currentIndex.coerceAtMost((nextPhotos.size - 1).coerceAtLeast(0))
            state.copy(
                photos = nextPhotos,
                currentIndex = nextIndex,
                queuedActions = state.queuedActions + action,
                isFinished = nextPhotos.isEmpty() && !more,
                message = null,
                error = null
            )
        }
        prefetch()
    }

    private fun restoreQueuedAction(action: QueuedSortAction) {
        _uiState.update { state ->
            val restoredPhotos = state.photos.toMutableList().apply {
                add(state.currentIndex.coerceIn(0, size), action.photo)
            }
            state.copy(
                photos = restoredPhotos,
                queuedActions = state.queuedActions.removeAction(action),
                isFinished = false,
                message = null,
                error = null
            )
        }
    }

    private suspend fun processNextQueuedAction() {
        val action = if (executionQueue.isEmpty()) null else executionQueue.removeFirst()
        if (action == null) {
            beginBatchExecution()
            return
        }

        when (action.actionType) {
            SortActionType.MOVE -> executeMove(action)
            SortActionType.DELETE -> executeLegacyDelete(action)
        }
    }

    private suspend fun executeMove(action: QueuedSortAction) {
        val album = action.targetAlbum
        if (album == null) {
            markActionFailed(action, "移动失败：目标相册不存在")
            processNextQueuedAction()
            return
        }

        when (val result = mediaRepository.movePhotoToAlbum(action.photo, album)) {
            MediaOperationResult.Success -> {
                recordAction(action)
                markActionApplied(action)
                processNextQueuedAction()
            }
            is MediaOperationResult.PermissionRequired -> {
                pendingPermissionAction = action
                _uiState.update {
                    it.copy(
                        pendingPermissionRequest = PendingMediaRequest(
                            pendingIntent = result.pendingIntent,
                            type = PendingOperationType.MOVE,
                            photo = action.photo,
                            targetAlbum = album
                        )
                    )
                }
            }
            is MediaOperationResult.Failed -> {
                markActionFailed(action, result.message)
                processNextQueuedAction()
            }
        }
    }

    private suspend fun executeMoveAfterPermission(action: QueuedSortAction) {
        val album = action.targetAlbum
        if (album == null) {
            markActionFailed(action, "移动失败：目标相册不存在")
            processNextQueuedAction()
            return
        }

        when (val result = mediaRepository.movePhotoToAlbum(action.photo, album)) {
            MediaOperationResult.Success -> {
                recordAction(action)
                markActionApplied(action)
                processNextQueuedAction()
            }
            is MediaOperationResult.PermissionRequired -> {
                _uiState.update { it.failed(listOf(action), "移动仍需要系统授权").finishApplying() }
            }
            is MediaOperationResult.Failed -> {
                markActionFailed(action, result.message)
                processNextQueuedAction()
            }
        }
    }

    private suspend fun executeLegacyDelete(action: QueuedSortAction, retry: Boolean = false) {
        when (val result = mediaRepository.deleteLegacyPhoto(action.photo)) {
            MediaOperationResult.Success -> {
                recordAction(action)
                markActionApplied(action)
                processNextQueuedAction()
            }
            is MediaOperationResult.PermissionRequired -> {
                if (retry) {
                    _uiState.update { it.failed(listOf(action), "系统未授权删除").finishApplying() }
                    return
                }
                pendingPermissionAction = action
                _uiState.update {
                    it.copy(
                        pendingPermissionRequest = PendingMediaRequest(
                            pendingIntent = result.pendingIntent,
                            type = PendingOperationType.LEGACY_DELETE,
                            photo = action.photo
                        )
                    )
                }
            }
            is MediaOperationResult.Failed -> {
                markActionFailed(action, result.message)
                processNextQueuedAction()
            }
        }
    }

    private suspend fun recordAction(action: QueuedSortAction) {
        sortHistoryRepository.record(action.historyEntry())
    }

    private fun QueuedSortAction.historyEntry() = SortAction(
        photoId = photo.id,
        sourceAlbum = photo.bucketName ?: photo.relativePath,
        targetAlbum = targetAlbum?.name,
        actionType = actionType
    )

    private companion object {
        // Bound the URI payload independently of the number of photos staged across pages.
        const val MEDIA_REQUEST_LIMIT = 500
    }

    private fun markActionApplied(action: QueuedSortAction) {
        _uiState.update { it.applied(listOf(action)) }
    }

    private fun markActionFailed(action: QueuedSortAction, message: String) {
        _uiState.update { it.failed(listOf(action), message) }
    }

    private fun List<QueuedSortAction>.removeAction(action: QueuedSortAction): List<QueuedSortAction> {
        var removed = false
        return filterNot { queued ->
            val match = !removed && queued.photo.id == action.photo.id &&
                queued.actionType == action.actionType &&
                queued.targetAlbum?.id == action.targetAlbum?.id
            if (match) removed = true
            match
        }
    }
}
