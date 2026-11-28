package com.local.slidebox.viewmodel

import android.app.PendingIntent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.local.slidebox.data.AlbumRepository
import com.local.slidebox.data.MediaRepository
import com.local.slidebox.data.SortHistoryRepository
import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.data.model.MediaOperationResult
import com.local.slidebox.data.model.PhotoItem
import com.local.slidebox.data.model.PhotoSourceType
import com.local.slidebox.data.model.SortAction
import com.local.slidebox.data.model.SortActionType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class PendingOperationType { MOVE, DELETE, BATCH_MOVE, BATCH_DELETE }

data class QueuedSortAction(
    val photo: PhotoItem,
    val actionType: SortActionType,
    val targetAlbum: AlbumItem? = null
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
    val sourceType: PhotoSourceType = PhotoSourceType.RECENT,
    val selectedAlbumId: String? = null,
    val sourceAlbums: List<AlbumItem> = emptyList(),
    val photos: List<PhotoItem> = emptyList(),
    val currentIndex: Int = 0,
    val targetAlbums: List<AlbumItem> = emptyList(),
    val queuedActions: List<QueuedSortAction> = emptyList(),
    val appliedCount: Int = 0,
    val failedCount: Int = 0,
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
    val progressText: String = if (photos.isEmpty()) {
        "${queuedActions.size} / $totalCount"
    } else {
        "${queuedActions.size + currentIndex + 1} / $totalCount"
    }
}

class SortViewModel(
    private val mediaRepository: MediaRepository,
    private val albumRepository: AlbumRepository,
    private val sortHistoryRepository: SortHistoryRepository,
    initialSourceType: PhotoSourceType,
    initialAlbumId: String?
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

    init {
        viewModelScope.launch {
            albumRepository.targetAlbums.collect { targets ->
                val existing = _uiState.value.targetAlbums
                _uiState.update { it.copy(targetAlbums = mergeAlbums(existing, targets).filter { album -> album.relativePath.startsWith("Pictures/") }) }
            }
        }
        load()
    }

    fun selectSource(sourceType: PhotoSourceType, albumId: String? = null) {
        val normalizedAlbumId = if (sourceType == PhotoSourceType.ALBUM) albumId else null
        if (activeSourceType == sourceType && activeAlbumId == normalizedAlbumId) return
        activeSourceType = sourceType
        activeAlbumId = normalizedAlbumId
        _uiState.update {
            it.copy(
                sourceType = sourceType,
                selectedAlbumId = normalizedAlbumId
            )
        }
        load()
    }

    fun load() {
        executionQueue.clear()
        pendingPermissionAction = null
        pendingPermissionActions = emptyList()
        val currentSourceType = activeSourceType
        val currentAlbumId = activeAlbumId
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = true,
                    isApplying = false,
                    sourceType = currentSourceType,
                    selectedAlbumId = currentAlbumId,
                    error = null,
                    message = null,
                    pendingPermissionRequest = null,
                    queuedActions = emptyList(),
                    appliedCount = 0,
                    failedCount = 0,
                    shouldReturnAfterApply = false
                )
            }
            val savedTargets = albumRepository.targetAlbums.first()
            val mediaAlbums = mediaRepository.loadAlbums().getOrDefault(emptyList())
            _uiState.update {
                it.copy(
                    sourceAlbums = mediaAlbums,
                    targetAlbums = mergeAlbums(mediaAlbums, savedTargets).filter { album -> album.relativePath.startsWith("Pictures/") }
                )
            }

            val photosResult = when (currentSourceType) {
                PhotoSourceType.RECENT -> mediaRepository.loadRecentPhotos()
                PhotoSourceType.ALL -> mediaRepository.loadAllPhotos()
                PhotoSourceType.UNCATEGORIZED -> mediaRepository.loadUncategorizedPhotos(savedTargets.map { it.relativePath }.toSet())
                PhotoSourceType.ALBUM -> mediaRepository.loadPhotos(currentAlbumId.orEmpty())
            }
            val photos = photosResult.getOrElse { error ->
                _uiState.update { it.copy(isLoading = false, error = error.message ?: "读取照片失败") }
                return@launch
            }
            val total = when (currentSourceType) {
                PhotoSourceType.ALL -> mediaRepository.countAllPhotos().getOrDefault(photos.size)
                PhotoSourceType.RECENT -> mediaRepository.countRecentPhotos().getOrDefault(photos.size)
                PhotoSourceType.UNCATEGORIZED -> mediaRepository.countUncategorizedPhotos(savedTargets.map { it.relativePath }.toSet()).getOrDefault(photos.size)
                PhotoSourceType.ALBUM -> photos.size
            }
            _uiState.update {
                it.copy(
                    isLoading = false,
                    photos = photos,
                    currentIndex = 0,
                    totalCount = total,
                    isFinished = photos.isEmpty(),
                    error = null
                )
            }
        }
    }

    fun previousPhoto() {
        _uiState.update { state ->
            val size = state.photos.size
            if (size <= 1) state.copy(currentIndex = 0) else state.copy(currentIndex = (state.currentIndex - 1 + size) % size)
        }
    }

    fun nextPhoto() {
        _uiState.update { state ->
            val size = state.photos.size
            if (size <= 1) state.copy(currentIndex = 0) else state.copy(currentIndex = (state.currentIndex + 1) % size)
        }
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

    fun restoreQueuedDelete(photoId: Long) {
        val action = uiState.value.queuedActions.lastOrNull {
            it.photo.id == photoId && it.actionType == SortActionType.DELETE
        } ?: return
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
                queuedActions = state.queuedActions.filterNot { queued -> actions.any { it.photo.id == queued.photo.id } },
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
        _uiState.update { it.copy(isApplying = true, error = null, message = null, shouldReturnAfterApply = false) }
        viewModelScope.launch { beginBatchExecution(actions) }
    }

    fun createAlbum(name: String) {
        viewModelScope.launch {
            albumRepository.createAlbum(name)
                .onSuccess { album ->
                    _uiState.update { it.copy(targetAlbums = mergeAlbums(it.targetAlbums, listOf(album)).filter { target -> target.relativePath.startsWith("Pictures/") }, message = null, error = null) }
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
            _uiState.update { it.copy(isApplying = false, error = "系统授权请求已取消，待执行操作已保留") }
            return
        }

        viewModelScope.launch {
            when (request.type) {
                PendingOperationType.BATCH_DELETE -> {
                    batchActions.forEach { action ->
                        recordAction(action)
                        markActionApplied(action)
                    }
                    requestBatchWriteForRemainingMoves()
                }
                PendingOperationType.BATCH_MOVE -> {
                    executionQueue.clear()
                    batchActions.forEach { executionQueue.addLast(it) }
                    processNextQueuedAction()
                }
                PendingOperationType.DELETE -> singleAction?.let {
                    recordAction(it)
                    markActionApplied(it)
                    processNextQueuedAction()
                }
                PendingOperationType.MOVE -> singleAction?.let { executeMoveAfterPermission(it) }
            }
        }
    }

    fun clearMessages() {
        _uiState.update { it.copy(message = null, error = null) }
    }

    private suspend fun beginBatchExecution(actions: List<QueuedSortAction>) {
        val deletes = actions.filter { it.actionType == SortActionType.DELETE }
        if (deletes.isEmpty()) {
            requestBatchWrite(actions.filter { it.actionType == SortActionType.MOVE })
            return
        }

        when (val result = mediaRepository.createBatchDeleteRequest(deletes.map { it.photo })) {
            MediaOperationResult.Success -> {
                executionQueue.clear()
                actions.forEach { executionQueue.addLast(it) }
                processNextQueuedAction()
            }
            is MediaOperationResult.PermissionRequired -> {
                pendingPermissionActions = deletes
                _uiState.update {
                    it.copy(
                        pendingPermissionRequest = PendingMediaRequest(
                            pendingIntent = result.pendingIntent,
                            type = PendingOperationType.BATCH_DELETE,
                            photo = deletes.first().photo
                        )
                    )
                }
            }
            is MediaOperationResult.Failed -> _uiState.update { it.copy(isApplying = false, error = result.message) }
        }
    }

    private suspend fun requestBatchWriteForRemainingMoves() {
        requestBatchWrite(uiState.value.queuedActions.filter { it.actionType == SortActionType.MOVE })
    }

    private suspend fun requestBatchWrite(moves: List<QueuedSortAction>) {
        if (moves.isEmpty()) {
            finishExecutionIfDone()
            return
        }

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
            is MediaOperationResult.Failed -> _uiState.update { it.copy(isApplying = false, error = result.message) }
        }
    }

    private fun stageAction(action: QueuedSortAction) {
        _uiState.update { state ->
            val nextPhotos = state.photos.filterNot { it.id == action.photo.id }
            val nextIndex = state.currentIndex.coerceAtMost((nextPhotos.size - 1).coerceAtLeast(0))
            state.copy(
                photos = nextPhotos,
                currentIndex = nextIndex,
                queuedActions = state.queuedActions + action,
                isFinished = nextPhotos.isEmpty(),
                message = null,
                error = null
            )
        }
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
            finishExecutionIfDone()
            return
        }

        when (action.actionType) {
            SortActionType.MOVE -> executeMove(action)
            SortActionType.DELETE -> executeDelete(action)
        }
    }

    private fun finishExecutionIfDone() {
        _uiState.update { it.copy(isApplying = false, message = null, shouldReturnAfterApply = true) }
    }

    private suspend fun executeMove(action: QueuedSortAction) {
        val album = action.targetAlbum
        if (album == null) {
            markActionFailed(action, "移动失败：目标相册不存在")
            processNextQueuedAction()
            return
        }

        when (val result = mediaRepository.movePhotoToAlbum(action.photo, album.name)) {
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

        when (val result = mediaRepository.movePhotoToAlbum(action.photo, album.name)) {
            MediaOperationResult.Success -> {
                recordAction(action)
                markActionApplied(action)
                processNextQueuedAction()
            }
            is MediaOperationResult.PermissionRequired -> {
                _uiState.update { it.copy(isApplying = false, error = "移动仍需要系统授权，待执行操作已保留") }
            }
            is MediaOperationResult.Failed -> {
                markActionFailed(action, result.message)
                processNextQueuedAction()
            }
        }
    }

    private suspend fun executeDelete(action: QueuedSortAction) {
        when (val result = mediaRepository.deletePhoto(action.photo)) {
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
                            type = PendingOperationType.DELETE,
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
        sortHistoryRepository.record(
            SortAction(
                photoId = action.photo.id,
                sourceAlbum = action.photo.bucketName ?: action.photo.relativePath,
                targetAlbum = action.targetAlbum?.name,
                actionType = action.actionType
            )
        )
    }

    private fun markActionApplied(action: QueuedSortAction) {
        _uiState.update { state ->
            state.copy(
                queuedActions = state.queuedActions.removeAction(action),
                appliedCount = state.appliedCount + 1,
                error = null
            )
        }
    }

    private fun markActionFailed(action: QueuedSortAction, message: String) {
        _uiState.update { state ->
            state.copy(
                queuedActions = state.queuedActions.removeAction(action),
                failedCount = state.failedCount + 1,
                error = message
            )
        }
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

    private fun mergeAlbums(primary: List<AlbumItem>, secondary: List<AlbumItem>): List<AlbumItem> =
        (primary + secondary)
            .distinctBy { it.relativePath.lowercase() }
            .sortedWith(compareByDescending<AlbumItem> { it.photoCount }.thenBy { it.name.lowercase() })
}
