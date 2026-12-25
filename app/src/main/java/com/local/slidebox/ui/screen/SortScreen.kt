package com.local.slidebox.ui.screen

import android.app.PendingIntent
import android.os.Build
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.semantics.Role
import com.local.slidebox.ui.component.*
import com.local.slidebox.viewmodel.SortUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class ConfirmSheetMode { FINISH, CANCEL }

private val LinearOrganizeColors = LinearColors

private val recoverableTrash get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
private val removalAction get() = if (recoverableTrash) "回收" else "永久删除"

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
    onRestoreQueuedDeletes: (Set<Long>) -> Unit,
    onKeepQueuedDeletes: (Set<Long>) -> Unit,
    onDiscardPendingActions: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    var showTrashPage by remember { mutableStateOf(false) }
    var confirmSheet by remember { mutableStateOf<ConfirmSheetMode?>(null) }
    var highlightedAlbumId by remember { mutableStateOf<String?>(null) }
    var pendingSourceSwitch by remember { mutableStateOf<Pair<PhotoSourceType, String?>?>(null) }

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
        SlideSheet("切换整理来源", { pendingSourceSwitch = null }, dock = {
            SlideButton("取消", primary = false) { pendingSourceSwitch = null }
            SlideButton("放弃并切换", Modifier.weight(1f), danger = true) {
                pendingSourceSwitch = null
                onSelectSource(targetSource, targetAlbumId)
            }
        }) {
            SlideNotice("切换相册将放弃当前 ${state.queuedActions.size} 个待处理更改。原文件会保留。", true)
        }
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
                    onDone = {
                        if (state.queuedActions.isEmpty()) onBack() else confirmSheet = ConfirmSheetMode.FINISH
                    }
                )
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
                    state.pageFailed && state.photos.isEmpty() -> SlideButton(
                        "重试读取照片", Modifier.align(Alignment.Center), onClick = onRefresh
                    )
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

        if (state.isApplying) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(.15f)).clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null, onClick = {}
            ), Alignment.Center) {
                Row(Modifier.slideSurface().padding(15.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = LinearOrganizeColors.Accent, strokeWidth = 2.dp)
                    SlideText("正在应用更改", 13, 600)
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

                if (menuExpanded) {
                    SortSourceSheet(sourceType, selectedAlbumId, sourceAlbums, { menuExpanded = false }) { type, album ->
                        menuExpanded = false
                        onSelectSource(type, album)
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
                    contentDescription = if (recoverableTrash) "回收站" else "待删除照片",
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
            val currentPath = state.currentPhoto?.relativePath
            val targets = remember(state.targetAlbums, currentPath) {
                state.targetAlbums.filterNot { it.relativePath.equals(currentPath, true) }
            }
            var showTargets by rememberSaveable { mutableStateOf(false) }
            if (showTargets) {
                AlbumDestinationSheet(targets, { showTargets = false },
                    onNew = { showTargets = false; onCreateAlbumClick() }) {
                    showTargets = false
                    onMoveToAlbum(it)
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                SlideText("移到相册", 12, 600, LinearOrganizeColors.TextMuted)
                SlideText("全部相册 ›", 12, 600, Color(0xFFC54C08), Modifier.clickable { showTargets = true }.padding(4.dp))
            }
            Spacer(Modifier.height(8.dp))
            AlbumBottomBar(
                albums = targets,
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
            text = "待移动 ${state.queuedMoveCount} 张 · 待$removalAction ${state.queuedDeleteCount} 张",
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
    val finish = mode == ConfirmSheetMode.FINISH
    val permanent = finish && state.queuedDeleteCount > 0 && !recoverableTrash
    val count = state.queuedActions.size
    val byDestination = remember(state.queuedActions) {
        state.queuedActions.mapNotNull { it.targetAlbum }.groupingBy { it.relativePath }.eachCount()
    }
    SlideSheet(if (finish) "确认整理" else "取消整理", onDismiss, dock = {
        SlideButton("继续整理", primary = false, onClick = onDismiss)
        SlideButton(when {
            !finish -> "放弃更改 ($count)"
            permanent -> "确认永久删除 ${state.queuedDeleteCount} 张"
            else -> "确认更改 ($count)"
        }, Modifier.weight(1f),
            danger = !finish || state.queuedDeleteCount > 0, enabled = !state.isApplying,
            onClick = if (finish) onConfirmFinish else onConfirmCancel)
    }) {
        if (finish) {
            SlideNotice(when {
                permanent -> "Android 10 没有系统回收站。确认后将永久删除所选照片，无法恢复。"
                state.queuedDeleteCount > 0 -> "请核对移动目录和回收数量。Android 可能会请求操作授权。"
                else -> "请核对移动目录和照片数量。Android 可能会请求操作授权。"
            }, state.queuedDeleteCount > 0)
        } else SlideNotice("将放弃以下更改，照片保留在原位置。", true)
        if (state.queuedDeleteCount > 0) SlideGroup {
            SlideRow("$removalAction ${state.queuedDeleteCount} 张照片",
                if (recoverableTrash) "移入系统回收站" else "无法恢复", SlideIcons.Trash, danger = true)
        }
        if (byDestination.isNotEmpty()) {
            SlideLabel("移动 ${state.queuedMoveCount} 张照片")
            SlideGroup {
                byDestination.entries.forEachIndexed { i, (path, size) ->
                    if (i > 0) SlideDivider()
                    SlideRow(path.trimEnd('/').substringAfterLast('/'), path, SlideIcons.Folder, trailing = {
                        SlideText("$size 张", 12, 600, LinearOrganizeColors.AccentText)
                    })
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
        SlideSheet("标记$removalAction", { confirmKeepDelete = false }, dock = {
            SlideButton("取消", primary = false) { confirmKeepDelete = false }
            SlideButton("确认标记 ($count)", Modifier.weight(1f), danger = true) {
                confirmKeepDelete = false
                onKeepDelete(selected)
                selected = emptySet()
            }
        }) {
            SlideNotice(if (recoverableTrash) "这 $count 张照片将在完成整理并确认后移入系统回收站。"
                else "完成整理并确认后，这 $count 张照片将被永久删除，无法恢复。", true)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .linearGridBackground()
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                SyncSubHeader("待${removalAction}照片", onClose) {
                    SlideText("${state.queuedDeleteCount} 张", 12, 500, LinearOrganizeColors.TextMuted)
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
                        Row(Modifier.fillMaxWidth().padding(18.dp, 10.dp, 18.dp, 14.dp), Arrangement.spacedBy(10.dp)) {
                            SlideButton("恢复 (${selected.size})", Modifier.weight(1f), primary = false) {
                                onRestore(selected)
                                selected = emptySet()
                            }
                            SlideButton("标记$removalAction (${selected.size})", Modifier.weight(1f), danger = true) {
                                confirmKeepDelete = true
                            }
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
                    Text("没有待${removalAction}照片", color = LinearOrganizeColors.TextMuted, fontSize = 13.sp)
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
                    text = "待$removalAction",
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
private fun SortSourceSheet(
    sourceType: PhotoSourceType,
    selectedId: String?,
    albums: List<AlbumItem>,
    dismiss: () -> Unit,
    choose: (PhotoSourceType, String?) -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    val shown = remember(query, albums) {
        val term = query.trim()
        albums.filter { it.photoCount > 0 && (term.isEmpty() || it.name.contains(term, true) || it.relativePath.contains(term, true)) }
    }
    SlideSheet("切换整理来源", dismiss, scrollable = false) {
        SlideField(query, "搜索相册名称或目录") { query = it }
        Spacer(Modifier.height(12.dp))
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
            if (query.isBlank()) item(key = "ranges") {
                SlideGroup {
                    listOf(PhotoSourceType.UNCATEGORIZED, PhotoSourceType.RECENT, PhotoSourceType.ALL)
                        .forEachIndexed { i, type ->
                            if (i > 0) SlideDivider()
                            SlideChoice(activeSourceTitle(type, null, emptyList()), selected = type == sourceType) {
                                choose(type, null)
                            }
                        }
                }
            }
            item(key = "caption") { SlideLabel("整理指定相册 · ${shown.size}") }
            items(shown, key = { it.id }, contentType = { "source" }) { album ->
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button) {
                    choose(PhotoSourceType.ALBUM, album.id)
                }.padding(vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    AlbumThumbnail(album, Modifier.size(38.dp))
                    Column(Modifier.weight(1f)) {
                        SlideText(album.name, 13.5, 600)
                        SlideText(album.relativePath, 11.5, color = LinearOrganizeColors.TextMuted, lines = 3)
                    }
                    SlideText("${album.photoCount} 张", 12, color = LinearOrganizeColors.TextMuted)
                    if (sourceType == PhotoSourceType.ALBUM && (album.id == selectedId || album.relativePath == selectedId)) {
                        Icon(SlideIcons.Check, "已选择", Modifier.size(16.dp), LinearOrganizeColors.AccentText)
                    }
                }
                SlideDivider()
            }
            if (shown.isEmpty()) item { SlideNotice("没有匹配的相册") }
        }
    }
}

private fun activeSourceTitle(
    type: PhotoSourceType,
    selectedAlbumId: String?,
    sourceAlbums: List<AlbumItem>
): String = when (type) {
    PhotoSourceType.RECENT -> "最新照片"
    PhotoSourceType.ALL -> "全部照片"
    PhotoSourceType.UNCATEGORIZED -> "未归类照片"
    PhotoSourceType.ALBUM -> sourceAlbums.firstOrNull {
        it.id == selectedAlbumId || it.relativePath == selectedAlbumId
    }?.name ?: selectedAlbumId?.trim('/')?.substringAfterLast('/')?.ifBlank { null } ?: "相册"
}
