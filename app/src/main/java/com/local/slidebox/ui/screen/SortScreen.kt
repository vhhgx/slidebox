package com.local.slidebox.ui.screen

import android.app.PendingIntent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.data.model.PhotoItem
import com.local.slidebox.data.model.PhotoSourceType
import com.local.slidebox.ui.component.AlbumBottomBar
import com.local.slidebox.ui.component.CreateAlbumDialog
import com.local.slidebox.ui.component.GesturePhotoCard
import com.local.slidebox.ui.component.LightSystemBarsEffect
import com.local.slidebox.ui.component.LinearColors
import com.local.slidebox.ui.component.LinearIconButton
import com.local.slidebox.ui.component.linearGridBackground
import com.local.slidebox.viewmodel.SortUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class ConfirmSheetMode { FINISH, CANCEL }

private val LinearOrganizeColors = LinearColors

@Composable
fun SortScreen(
    state: SortUiState,
    onBack: () -> Unit,
    onSelectSource: (PhotoSourceType, String?) -> Unit,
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
    val snackbarHostState = remember { SnackbarHostState() }
    var showCreateDialog by remember { mutableStateOf(false) }
    var showTrashPage by remember { mutableStateOf(false) }
    var confirmSheet by remember { mutableStateOf<ConfirmSheetMode?>(null) }
    var highlightedAlbumId by remember { mutableStateOf<String?>(null) }
    var pendingSourceSwitch by remember { mutableStateOf<Pair<PhotoSourceType, String?>?>(null) }

    LightSystemBarsEffect()

    LaunchedEffect(state.targetAlbums) {
        if (highlightedAlbumId == null && state.targetAlbums.isNotEmpty()) {
            highlightedAlbumId = state.targetAlbums.first().id
        }
    }

    BackHandler(enabled = !showTrashPage) {
        when {
            state.isApplying -> Unit
            confirmSheet != null -> confirmSheet = null
            state.queuedActions.isNotEmpty() -> confirmSheet = ConfirmSheetMode.CANCEL
            else -> onBack()
        }
    }
    LaunchedEffect(state.shouldReturnAfterApply) {
        if (state.shouldReturnAfterApply) onBack()
    }

    LaunchedEffect(state.message, state.error) {
        val text = state.error ?: state.message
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

    pendingSourceSwitch?.let { (targetSource, targetAlbumId) ->
        AlertDialog(
            onDismissRequest = { pendingSourceSwitch = null },
            containerColor = Color.White,
            titleContentColor = LinearOrganizeColors.TextMain,
            textContentColor = LinearOrganizeColors.TextMuted,
            title = { Text("切换整理来源？") },
            text = { Text("当前有 ${state.queuedActions.size} 个待处理更改，切换相册将放弃这些未提交的操作。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingSourceSwitch = null
                        onSelectSource(targetSource, targetAlbumId)
                    }
                ) { Text("放弃并切换", color = LinearOrganizeColors.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { pendingSourceSwitch = null }) {
                    Text("取消", color = LinearOrganizeColors.TextMuted)
                }
            }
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .linearGridBackground()
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                OrganizeTopBar(
                    sourceType = state.sourceType,
                    selectedAlbumId = state.selectedAlbumId,
                    sourceAlbums = state.sourceAlbums,
                    metaText = formatProgressMeta(state.progressText, state.currentPhoto),
                    canUndo = state.canUndo,
                    queuedDeleteCount = state.queuedDeleteCount,
                    onSelectSource = { targetType, targetAlbumId ->
                        val normalizedAlbumId = if (targetType == PhotoSourceType.ALBUM) targetAlbumId else null
                        if (targetType == state.sourceType && normalizedAlbumId == state.selectedAlbumId) {
                            return@OrganizeTopBar
                        }
                        if (state.queuedActions.isNotEmpty()) {
                            pendingSourceSwitch = targetType to normalizedAlbumId
                        } else {
                            onSelectSource(targetType, normalizedAlbumId)
                        }
                    },
                    onUndoClick = onUndoLastQueuedAction,
                    onTrashClick = { showTrashPage = true }
                )
            },
            bottomBar = {
                if (confirmSheet == null) {
                    SortBottomPanel(
                        state = state,
                        highlightedAlbumId = highlightedAlbumId,
                        onMoveToAlbum = { album ->
                            highlightedAlbumId = album.id
                            onMoveToAlbum(album)
                        },
                        onCreateAlbumClick = { showCreateDialog = true },
                        onCancel = {
                            if (state.queuedActions.isEmpty()) onBack() else confirmSheet = ConfirmSheetMode.CANCEL
                        },
                        onDone = { confirmSheet = ConfirmSheetMode.FINISH }
                    )
                }
            }
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                when {
                    state.isLoading && state.photos.isEmpty() -> {
                        CircularProgressIndicator(
                            modifier = Modifier.align(Alignment.Center),
                            color = LinearOrganizeColors.Accent
                        )
                    }
                    state.isFinished -> FinishedContent(state = state)
                    else -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 20.dp)
                    ) {
                        GesturePhotoCard(
                            photo = state.currentPhoto,
                            previousPhoto = state.previousPhoto,
                            nextPhoto = state.nextPhoto,
                            onSwipeLeft = onPrevious,
                            onSwipeRight = onNext,
                            onSwipeTopRight = onDelete,
                            onTopRightCommitted = {},
                            cardCornerRadius = 18.dp,
                            cardBackgroundColor = Color.Transparent,
                            cardBorderColor = LinearOrganizeColors.CardBorder,
                            underlayMaskColor = LinearOrganizeColors.Background
                        )
                    }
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

@Composable
private fun OrganizeTopBar(
    sourceType: PhotoSourceType,
    selectedAlbumId: String?,
    sourceAlbums: List<AlbumItem>,
    metaText: String,
    canUndo: Boolean,
    queuedDeleteCount: Int,
    onSelectSource: (PhotoSourceType, String?) -> Unit,
    onUndoClick: () -> Unit,
    onTrashClick: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val displayTitle = activeSourceTitle(sourceType, selectedAlbumId, sourceAlbums)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        LinearIconButton(
            onClick = onUndoClick,
            size = 36.dp,
            enabled = canUndo,
            borderColor = LinearOrganizeColors.CardBorder,
            contentColor = LinearOrganizeColors.TextMain
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.Undo,
                contentDescription = "撤回上一张",
                modifier = Modifier.size(18.dp)
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(100.dp))
                        .background(LinearOrganizeColors.DropdownBg)
                        .clickable { menuExpanded = true }
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = displayTitle,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = LinearOrganizeColors.TextMain,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "切换相册",
                        modifier = Modifier.size(14.dp),
                        tint = LinearOrganizeColors.TextMain
                    )
                }

                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    containerColor = Color.White,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, LinearOrganizeColors.CardBorder),
                    modifier = Modifier.widthIn(min = 196.dp, max = 260.dp)
                ) {
                    val builtInSources = listOf(
                        PhotoSourceType.RECENT to "最近的",
                        PhotoSourceType.UNCATEGORIZED to "所有未分类",
                        PhotoSourceType.ALL to "所有"
                    )
                    builtInSources.forEach { (type, label) ->
                        val isSelected = sourceType == type
                        SourceMenuItem(
                            label = label,
                            count = null,
                            selected = isSelected,
                            onClick = {
                                menuExpanded = false
                                onSelectSource(type, null)
                            }
                        )
                    }

                    if (sourceAlbums.isNotEmpty()) {
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 4.dp),
                            thickness = 1.dp,
                            color = LinearOrganizeColors.Divider
                        )
                        sourceAlbums.forEach { album ->
                            val isSelected = sourceType == PhotoSourceType.ALBUM &&
                                (selectedAlbumId == album.id || selectedAlbumId == album.relativePath)
                            SourceMenuItem(
                                label = album.name,
                                count = album.photoCount,
                                selected = isSelected,
                                onClick = {
                                    menuExpanded = false
                                    onSelectSource(PhotoSourceType.ALBUM, album.id)
                                }
                            )
                        }
                    }
                }
            }
            Text(
                text = metaText,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                letterSpacing = (-0.3).sp,
                color = LinearOrganizeColors.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Box {
            LinearIconButton(
                onClick = onTrashClick,
                size = 36.dp,
                enabled = true,
                borderColor = LinearOrganizeColors.DangerBorder,
                contentColor = LinearOrganizeColors.Danger
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "回收站",
                    modifier = Modifier.size(18.dp)
                )
            }
            if (queuedDeleteCount > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 5.dp, y = (-5).dp)
                        .clip(CircleShape)
                        .background(LinearOrganizeColors.Danger)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = queuedDeleteCount.toString(),
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 12.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun SortBottomPanel(
    state: SortUiState,
    highlightedAlbumId: String?,
    onMoveToAlbum: (AlbumItem) -> Unit,
    onCreateAlbumClick: () -> Unit,
    onCancel: () -> Unit,
    onDone: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(LinearOrganizeColors.BottomBarBg)
            .navigationBarsPadding()
    ) {
        HorizontalDivider(thickness = 1.dp, color = LinearOrganizeColors.CardBorder)

        if (!state.isFinished) {
            Spacer(Modifier.height(14.dp))
            Text(
                text = "转移到相册..",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = LinearOrganizeColors.TextMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            AlbumBottomBar(
                albums = state.targetAlbums,
                onAlbumClick = onMoveToAlbum,
                onCreateAlbumClick = onCreateAlbumClick,
                highlightedAlbumId = highlightedAlbumId
            )
            Spacer(Modifier.height(14.dp))
        }

        HorizontalDivider(thickness = 1.dp, color = LinearOrganizeColors.Divider)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "取消",
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = LinearOrganizeColors.TextMuted,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onCancel)
                    .padding(horizontal = 4.dp, vertical = 4.dp)
            )
            Text(
                text = if (state.queuedActions.isEmpty()) {
                    "无待处理更改"
                } else {
                    "${state.queuedActions.size} 个待处理更改"
                },
                fontSize = 12.sp,
                color = if (state.queuedActions.isEmpty()) {
                    LinearOrganizeColors.TextPlaceholder
                } else {
                    LinearOrganizeColors.TextMuted
                },
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "完成",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = LinearOrganizeColors.Accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onDone)
                    .padding(horizontal = 4.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun FinishedContent(state: SortUiState) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "已整理完成",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            color = LinearOrganizeColors.TextMain
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = "待移动 ${state.queuedMoveCount} 张 · 待删除 ${state.queuedDeleteCount} 张",
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace,
            color = LinearOrganizeColors.TextMuted
        )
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
            .background(Color.Black.copy(alpha = 0.36f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = false, onClick = {}),
            color = Color.White,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            border = BorderStroke(1.dp, LinearOrganizeColors.CardBorder)
        ) {
            Column(
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(24.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (mode == ConfirmSheetMode.FINISH) "是否结束整理?" else "是否取消整理?",
                        modifier = Modifier.weight(1f),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = LinearOrganizeColors.TextMain
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "关闭",
                            tint = LinearOrganizeColors.TextMuted
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (mode == ConfirmSheetMode.FINISH) {
                        "确认更改至画廊。系统将显示确认提示。"
                    } else {
                        "${state.queuedActions.size} 个待处理更改将被放弃"
                    },
                    fontSize = 13.sp,
                    color = LinearOrganizeColors.TextMuted
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "• 删除 ${state.queuedDeleteCount} 张照片",
                    fontSize = 14.sp,
                    color = LinearOrganizeColors.TextMain
                )
                if (state.queuedMoveCount > 0) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "• 移动 ${state.queuedMoveCount} 张照片",
                        fontSize = 14.sp,
                        color = LinearOrganizeColors.TextMain
                    )
                }
                Spacer(Modifier.height(22.dp))
                Button(
                    onClick = if (mode == ConfirmSheetMode.FINISH) onConfirmFinish else onConfirmCancel,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (mode == ConfirmSheetMode.FINISH) {
                            LinearOrganizeColors.Accent
                        } else {
                            LinearOrganizeColors.Danger
                        },
                        contentColor = Color.White
                    )
                ) {
                    Text(
                        text = if (mode == ConfirmSheetMode.FINISH) {
                            "确认更改 (${state.queuedActions.size})"
                        } else {
                            "取消更改 (${state.queuedActions.size})"
                        },
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun TrashQueuePage(
    state: SortUiState,
    onClose: () -> Unit,
    onRestore: (Set<Long>) -> Unit,
    onKeepDelete: (Set<Long>) -> Unit
) {
    var selected by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var confirmKeepDelete by remember { mutableStateOf(false) }
    BackHandler(enabled = true) {
        if (selected.isEmpty()) onClose() else selected = emptySet()
    }

    if (confirmKeepDelete) {
        val count = selected.size
        AlertDialog(
            onDismissRequest = { confirmKeepDelete = false },
            containerColor = Color.White,
            titleContentColor = LinearOrganizeColors.TextMain,
            textContentColor = LinearOrganizeColors.TextMuted,
            title = { Text("确认删除 $count 张照片？") },
            text = { Text("这些照片将在点击“完成”时随同步一起移入系统回收站。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmKeepDelete = false
                        onKeepDelete(selected)
                        selected = emptySet()
                    }
                ) { Text("标记删除", color = LinearOrganizeColors.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmKeepDelete = false }) {
                    Text("取消", color = LinearOrganizeColors.TextMuted)
                }
            }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .linearGridBackground()
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    LinearIconButton(
                        onClick = onClose,
                        size = 36.dp,
                        enabled = true,
                        borderColor = LinearOrganizeColors.CardBorder,
                        contentColor = LinearOrganizeColors.TextMain
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Text(
                        text = "回收站",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = LinearOrganizeColors.TextMain
                    )
                    Spacer(Modifier.size(36.dp))
                }
            },
            bottomBar = {
                if (selected.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(LinearOrganizeColors.BottomBarBg)
                            .navigationBarsPadding()
                    ) {
                        HorizontalDivider(thickness = 1.dp, color = LinearOrganizeColors.CardBorder)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    onRestore(selected)
                                    selected = emptySet()
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, LinearOrganizeColors.CardBorder),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = LinearOrganizeColors.TextMain)
                            ) { Text("恢复 (${selected.size})") }
                            Button(
                                onClick = { confirmKeepDelete = true },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = LinearOrganizeColors.Danger,
                                    contentColor = Color.White
                                )
                            ) { Text("删除 (${selected.size})") }
                        }
                    }
                }
            }
        ) { padding ->
            if (state.queuedDeleteActions.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentAlignment = Alignment.Center
                ) {
                    Text("没有待删除照片", color = LinearOrganizeColors.TextMuted, fontSize = 13.sp)
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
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
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TrashQueueRow(
    photo: PhotoItem,
    selected: Boolean,
    onToggle: () -> Unit
) {
    Surface(
        color = LinearOrganizeColors.CardBg,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, LinearOrganizeColors.CardBorder),
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onToggle, onLongClick = onToggle)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AsyncImage(
                model = photo.uri,
                contentDescription = photo.displayName,
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(10.dp)),
                contentScale = ContentScale.Crop
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp)
            ) {
                Text(
                    text = photo.displayName,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = LinearOrganizeColors.TextMain
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "待删除",
                    color = LinearOrganizeColors.TextMuted,
                    fontSize = 12.sp
                )
            }
            Checkbox(
                checked = selected,
                onCheckedChange = { onToggle() },
                colors = CheckboxDefaults.colors(
                    checkedColor = LinearOrganizeColors.Accent,
                    uncheckedColor = LinearOrganizeColors.TextPlaceholder
                )
            )
        }
    }
}

private fun formatProgressMeta(progressText: String, photo: PhotoItem?): String {
    val rawTimestamp = photo?.let { if (it.dateModified > 0L) it.dateModified else it.dateAdded } ?: 0L
    if (rawTimestamp <= 0L) return progressText
    val millis = if (rawTimestamp < 1_000_000_000_000L) rawTimestamp * 1000L else rawTimestamp
    val formatted = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date(millis))
    return "$progressText · $formatted"
}

@Composable
private fun SourceMenuItem(
    label: String,
    count: Int?,
    selected: Boolean,
    onClick: () -> Unit
) {
    DropdownMenuItem(
        text = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = label,
                    modifier = Modifier.weight(1f),
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) LinearOrganizeColors.Accent else LinearOrganizeColors.TextMain,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (count != null) {
                    Text(
                        text = count.toString(),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = if (selected) LinearOrganizeColors.Accent else LinearOrganizeColors.TextPlaceholder
                    )
                }
                if (selected) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                        tint = LinearOrganizeColors.Accent
                    )
                }
            }
        },
        onClick = onClick
    )
}

private fun activeSourceTitle(
    type: PhotoSourceType,
    selectedAlbumId: String?,
    sourceAlbums: List<AlbumItem>
): String = when (type) {
    PhotoSourceType.RECENT -> "最近的"
    PhotoSourceType.ALL -> "所有"
    PhotoSourceType.UNCATEGORIZED -> "所有未分类"
    PhotoSourceType.ALBUM -> sourceAlbums.firstOrNull {
        it.id == selectedAlbumId || it.relativePath == selectedAlbumId
    }?.name ?: selectedAlbumId?.trim('/')?.substringAfterLast('/')?.ifBlank { null } ?: "相册"
}
