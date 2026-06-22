package com.local.slidebox.ui.screen

import android.app.PendingIntent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.data.model.PhotoItem
import com.local.slidebox.data.model.PhotoSourceType
import com.local.slidebox.ui.component.AlbumBottomBar
import com.local.slidebox.ui.component.CreateAlbumDialog
import com.local.slidebox.ui.component.GesturePhotoCard
import com.local.slidebox.viewmodel.QueuedSortAction
import com.local.slidebox.viewmodel.SortUiState

private enum class ConfirmSheetMode { FINISH, CANCEL }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SortScreen(
    state: SortUiState,
    onBack: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onDelete: () -> Unit,
    onMoveToAlbum: (AlbumItem) -> Unit,
    onCreateAlbum: (String) -> Unit,
    onRefresh: () -> Unit,
    onClearMessages: () -> Unit,
    onScopedStorageRequest: (PendingIntent, (Boolean) -> Unit) -> Unit,
    onScopedStorageResult: (Boolean) -> Unit,
    onConfirmPendingActions: () -> Unit,
    onUndoLastQueuedAction: () -> Unit,
    onRestoreQueuedDelete: (Long) -> Unit,
    onRestoreQueuedDeletes: (Set<Long>) -> Unit,
    onKeepQueuedDeletes: (Set<Long>) -> Unit,
    onDiscardPendingActions: () -> Unit
) {
    BackHandler(enabled = true) { }

    val snackbarHostState = remember { SnackbarHostState() }
    var showCreateDialog by remember { mutableStateOf(false) }
    var showTrashPage by remember { mutableStateOf(false) }
    var confirmSheet by remember { mutableStateOf<ConfirmSheetMode?>(null) }
    LaunchedEffect(state.shouldReturnAfterApply) {
        if (state.shouldReturnAfterApply) onBack()
    }

    LaunchedEffect(state.message, state.error) {
        val text = state.error
        if (text != null) {
            snackbarHostState.showSnackbar(text)
            onClearMessages()
        }
    }

    LaunchedEffect(state.pendingPermissionRequest?.pendingIntent) {
        val pending = state.pendingPermissionRequest ?: return@LaunchedEffect
        onScopedStorageRequest(pending.pendingIntent) { granted -> onScopedStorageResult(granted) }
    }

    if (showCreateDialog) {
        CreateAlbumDialog(
            existingAlbums = state.targetAlbums,
            onDismiss = { showCreateDialog = false },
            onCreate = onCreateAlbum
        )
    }

    if (showTrashPage) {
        TrashQueuePage(
            state = state,
            onClose = { showTrashPage = false },
            onRestore = onRestoreQueuedDeletes,
            onKeepDelete = onKeepQueuedDeletes
        )
        return
    }

    Scaffold(
        containerColor = Color.Black,
        topBar = {
            TopAppBar(
                title = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(28.dp)
                        ) {
                            Text(
                                text = sourceTitle(state.sourceType),
                                modifier = Modifier.padding(horizontal = 44.dp, vertical = 10.dp),
                                style = MaterialTheme.typography.titleSmall,
                                textAlign = TextAlign.Center
                            )
                        }
                        Text(
                            text = state.progressText,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onUndoLastQueuedAction, enabled = state.canUndo) {
                        Icon(Icons.Default.Restore, contentDescription = "撤回上一张")
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { showTrashPage = true }) {
                            Icon(Icons.Default.Delete, contentDescription = "回收站")
                        }
                        if (state.queuedDeleteCount > 0) {
                            Surface(
                                color = Color.Red,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.align(Alignment.TopEnd).padding(top = 5.dp, end = 5.dp)
                            ) {
                                Text(
                                    text = state.queuedDeleteCount.toString(),
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Black)
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (confirmSheet == null) SortBottomPanel(
                state = state,
                onMoveToAlbum = onMoveToAlbum,
                onCreateAlbumClick = { showCreateDialog = true },
                onCancel = {
                    if (state.queuedActions.isEmpty()) onBack() else confirmSheet = ConfirmSheetMode.CANCEL
                },
                onDone = { confirmSheet = ConfirmSheetMode.FINISH }
            )
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                state.isLoading && state.photos.isEmpty() -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                state.isFinished -> FinishedContent(state = state)
                else -> Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        GesturePhotoCard(
                            photo = state.currentPhoto,
                            previousPhoto = state.previousPhoto,
                            nextPhoto = state.nextPhoto,
                            onSwipeLeft = onPrevious,
                            onSwipeRight = onNext,
                            onSwipeTopRight = onDelete,
                            onTopRightCommitted = {}
                        )
                    }
                }
            }

            confirmSheet?.let { mode ->
                ConfirmActionSheet(
                    mode = mode,
                    state = state,
                    onDismiss = { confirmSheet = null },
                    onConfirmFinish = {
                        confirmSheet = null
                        onConfirmPendingActions()
                    },
                    onConfirmCancel = {
                        confirmSheet = null
                        onDiscardPendingActions()
                        onBack()
                    }
                )
            }
        }
    }
}

@Composable
private fun SortBottomPanel(
    state: SortUiState,
    onMoveToAlbum: (AlbumItem) -> Unit,
    onCreateAlbumClick: () -> Unit,
    onCancel: () -> Unit,
    onDone: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.Black)
            .padding(bottom = 10.dp)
    ) {
        if (!state.isFinished) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "转移到相册..",
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 12.dp)
                    )
                    AlbumBottomBar(
                        albums = state.targetAlbums,
                        onAlbumClick = onMoveToAlbum,
                        onCreateAlbumClick = onCreateAlbumClick
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onCancel) { Text("取消") }
            Text(
                text = "${state.queuedActions.size}个待处理更改",
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
            )
            TextButton(onClick = onDone) { Text("完成") }
        }
    }
}

@Composable
private fun FinishedContent(state: SortUiState) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text("已整理完成", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(12.dp))
        Text("待移动 ${state.queuedMoveCount} 张，待删除 ${state.queuedDeleteCount} 张")
    }
}

@Composable
private fun ConfirmActionSheet(
    mode: ConfirmSheetMode,
    state: SortUiState,
    onDismiss: () -> Unit,
    onConfirmFinish: () -> Unit,
    onConfirmCancel: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.68f)),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 0.dp, topEnd = 0.dp, bottomEnd = 0.dp, bottomStart = 0.dp)
        ) {
            Column(Modifier.padding(24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (mode == ConfirmSheetMode.FINISH) "是否结束整理?" else "是否取消整理?",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.headlineSmall
                    )
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "关闭") }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = if (mode == ConfirmSheetMode.FINISH) {
                        "确认更改至画廊。系统将显示确认提示。"
                    } else {
                        "${state.queuedActions.size}个待处理更改"
                    },
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
                )
                Spacer(Modifier.height(18.dp))
                Text("• 删除${state.queuedDeleteCount}张照片")
                if (state.queuedMoveCount > 0) Text("• 移动${state.queuedMoveCount}张照片")
                Spacer(Modifier.height(24.dp))
                Button(
                    onClick = if (mode == ConfirmSheetMode.FINISH) onConfirmFinish else onConfirmCancel,
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = if (mode == ConfirmSheetMode.FINISH) Color.Black else Color(0xFFD84D57)
                    )
                ) {
                    Text(if (mode == ConfirmSheetMode.FINISH) "确认更改 (${state.queuedActions.size})" else "取消更改 (${state.queuedActions.size})")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrashQueuePage(
    state: SortUiState,
    onClose: () -> Unit,
    onRestore: (Set<Long>) -> Unit,
    onKeepDelete: (Set<Long>) -> Unit
) {
    BackHandler(enabled = true) { }
    var selected by remember { mutableStateOf<Set<Long>>(emptySet()) }

    Scaffold(
        containerColor = Color.Black,
        topBar = {
            TopAppBar(
                title = { Text("回收站", modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.Default.ArrowBack, contentDescription = "返回") } },
                actions = { Spacer(Modifier.size(48.dp)) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Black)
            )
        },
        bottomBar = {
            if (selected.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            onRestore(selected)
                            selected = emptySet()
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("恢复 (${selected.size})") }
                    Button(
                        onClick = {
                            onKeepDelete(selected)
                            selected = emptySet()
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("删除 (${selected.size})") }
                }
            }
        }
    ) { padding ->
        if (state.queuedDeleteActions.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text("没有待删除照片", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f))
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(state.queuedDeleteActions, key = { it.photo.id }) { action ->
                    TrashQueueRow(
                        photo = action.photo,
                        selected = action.photo.id in selected,
                        onToggle = {
                            selected = if (action.photo.id in selected) {
                                selected - action.photo.id
                            } else {
                                selected + action.photo.id
                            }
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TrashQueueRow(
    photo: PhotoItem,
    selected: Boolean,
    onToggle: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onToggle, onLongClick = onToggle)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AsyncImage(
                model = photo.uri,
                contentDescription = photo.displayName,
                modifier = Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)),
                contentScale = ContentScale.Crop
            )
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(photo.displayName, maxLines = 1)
                Text("待删除", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f), style = MaterialTheme.typography.bodySmall)
            }
            Checkbox(checked = selected, onCheckedChange = { onToggle() })
        }
    }
}

private fun sourceTitle(type: PhotoSourceType): String = when (type) {
    PhotoSourceType.RECENT -> "最近的"
    PhotoSourceType.ALL -> "所有"
    PhotoSourceType.UNCATEGORIZED -> "所有未分类"
    PhotoSourceType.ALBUM -> "相册"
}
