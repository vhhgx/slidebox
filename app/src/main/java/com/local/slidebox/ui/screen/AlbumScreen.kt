@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.local.slidebox.ui.screen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.data.sync.SyncConflictItem
import com.local.slidebox.data.sync.SyncConflictPolicy
import com.local.slidebox.data.sync.SyncDeletionApproval
import com.local.slidebox.data.sync.SyncDeletionItem
import com.local.slidebox.data.sync.SyncProgress
import com.local.slidebox.data.sync.SyncRunResult
import com.local.slidebox.data.sync.SyncTrashSide
import com.local.slidebox.data.sync.formatBytes
import com.local.slidebox.data.sync.hasBlockingErrors
import com.local.slidebox.data.sync.hasRetryableOperations
import com.local.slidebox.data.sync.isReadyToExecute
import com.local.slidebox.data.sync.toChineseSentence
import com.local.slidebox.data.sync.toDescription
import com.local.slidebox.data.sync.toDisplayLabel
import com.local.slidebox.data.sync.toDisplayText
import com.local.slidebox.ui.component.LightSystemBarsEffect
import com.local.slidebox.ui.component.LinearBottomNavBar
import com.local.slidebox.ui.component.LinearBottomNavTab
import com.local.slidebox.ui.component.LinearColors
import com.local.slidebox.ui.component.LinearCountBadge
import com.local.slidebox.ui.component.LinearGlassHeader
import com.local.slidebox.ui.component.LinearGroupedCard
import com.local.slidebox.ui.component.LinearIconButton
import com.local.slidebox.ui.component.SyncAccountChooserBottomSheet
import com.local.slidebox.ui.component.formatCount
import com.local.slidebox.ui.component.linearGridBackground
import com.local.slidebox.viewmodel.AlbumSyncBadgeInfo
import com.local.slidebox.viewmodel.AlbumUiState
import kotlin.math.abs

private enum class SyncChipState { SYNCED, PENDING, IDLE }

@Composable
fun AlbumScreen(
    state: AlbumUiState,
    onRefresh: () -> Unit,
    onOpenHome: () -> Unit,
    onOpenMore: () -> Unit,
    onOpenAlbum: (AlbumItem) -> Unit,
    onOpenSyncSettings: () -> Unit,
    onOpenSyncChooser: (AlbumItem) -> Unit,
    onDismissSyncChooser: () -> Unit,
    onPreviewSyncAlbum: (String?) -> Unit,
    onConfirmSyncAlbum: (SyncDeletionApproval?) -> Unit,
    onSetConflictPolicy: (String, SyncConflictPolicy) -> Unit,
    onCancelSync: () -> Unit,
    onPrepareRetryPlan: () -> Unit,
    onClearSyncPreview: () -> Unit,
    onClearSyncResult: () -> Unit,
    onClearError: () -> Unit
) {
    var isGridView by remember { mutableStateOf(false) }

    LightSystemBarsEffect()

    state.selectedSyncAlbum?.takeIf { state.syncPreview == null && !state.isSyncing }?.let { album ->
        SyncAccountChooserBottomSheet(
            title = "同步 ${album.name}",
            subtitle = "选择用于同步此相册的远程服务器",
            accounts = state.syncAccounts,
            showAllAccountsOption = state.syncAccounts.size > 1,
            onSelectAll = { onPreviewSyncAlbum(null) },
            onSelectAccount = { account -> onPreviewSyncAlbum(account.id) },
            onAddNewAccount = {
                onDismissSyncChooser()
                onOpenSyncSettings()
            },
            onDismiss = onDismissSyncChooser
        )
    }

    state.syncPreview?.let { preview ->
        val summary = preview.summary
        var deletionConfirmed by remember(preview) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = onClearSyncPreview,
            containerColor = Color.White,
            titleContentColor = LinearColors.TextMain,
            textContentColor = LinearColors.TextMain,
            title = { Text("确认同步") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        buildString {
                            append("将${summary.toChineseSentence()}")
                            if (preview.warnings.isNotEmpty()) append("\n${preview.warnings.joinToString("\n")}")
                            if (preview.errors.isNotEmpty()) append("\n${preview.errors.joinToString("\n")}")
                        },
                        color = if (preview.hasBlockingErrors()) LinearColors.Danger else LinearColors.TextMain
                    )
                    if (preview.conflictItems.isNotEmpty()) {
                        Text("逐文件冲突处理", style = MaterialTheme.typography.titleSmall, color = LinearColors.TextMain)
                        LazyColumn(
                            modifier = Modifier.heightIn(max = 300.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(preview.conflictItems, key = { it.selectionKey }) { item ->
                                AlbumConflictChoice(
                                    item = item,
                                    selectedPolicy = state.conflictPolicies[item.selectionKey] ?: item.policy,
                                    onSelected = { policy -> onSetConflictPolicy(item.selectionKey, policy) }
                                )
                            }
                        }
                    }
                    if (preview.deletionItems.isNotEmpty()) {
                        AlbumDeletionItemsList(preview.deletionItems)
                    }
                    if (preview.deletionGuard.requiresConfirmation) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = deletionConfirmed,
                                onCheckedChange = { deletionConfirmed = it },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = LinearColors.Accent,
                                    uncheckedColor = LinearColors.TextPlaceholder
                                )
                            )
                            Text(
                                "我已检查这 ${preview.deletionGuard.deleteCount} 个回收操作，确认继续",
                                color = LinearColors.TextMain
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !preview.hasBlockingErrors() &&
                        (!preview.deletionGuard.requiresConfirmation || deletionConfirmed),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = LinearColors.Accent,
                        contentColor = Color.White
                    ),
                    onClick = {
                        onConfirmSyncAlbum(
                            preview.deletionGuard.approval()
                                .takeIf { preview.deletionGuard.requiresConfirmation && deletionConfirmed }
                        )
                    }
                ) {
                    Text(
                        when {
                            preview.hasBlockingErrors() -> "预检未通过"
                            preview.deletionGuard.requiresConfirmation -> "确认删除并同步"
                            else -> "开始同步"
                        }
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = onClearSyncPreview) {
                    Text("取消", color = LinearColors.TextMuted)
                }
            }
        )
    }

    state.lastSyncResult?.let { result ->
        AlertDialog(
            onDismissRequest = onClearSyncResult,
            containerColor = Color.White,
            titleContentColor = LinearColors.TextMain,
            textContentColor = LinearColors.TextMuted,
            title = { Text(if (result.deletionGuard.requiresConfirmation) "同步已暂停" else "同步结果") },
            text = { Text(syncRunText(result)) },
            confirmButton = {
                TextButton(onClick = onClearSyncResult) {
                    Text("确定", color = LinearColors.Accent)
                }
            },
            dismissButton = {
                if (result.hasRetryableOperations()) {
                    TextButton(onClick = onPrepareRetryPlan) {
                        Text(
                            if (result.retryPlan?.isReadyToExecute() == true) "执行重试" else "检查重试",
                            color = LinearColors.TextMain
                        )
                    }
                }
            }
        )
    }

    state.error?.let { error ->
        val needsSyncSettings = error.contains("同步配置") || error.contains("同步模块")
        AlertDialog(
            onDismissRequest = onClearError,
            containerColor = Color.White,
            titleContentColor = LinearColors.TextMain,
            textContentColor = LinearColors.TextMuted,
            title = { Text(if (needsSyncSettings) "需要配置同步" else "操作失败") },
            text = { Text(error) },
            confirmButton = {
                Button(
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = LinearColors.Accent,
                        contentColor = Color.White
                    ),
                    onClick = {
                        onClearError()
                        if (needsSyncSettings) onOpenSyncSettings()
                    }
                ) { Text(if (needsSyncSettings) "去配置" else "确定") }
            },
            dismissButton = if (needsSyncSettings) {
                {
                    TextButton(onClick = onClearError) {
                        Text("取消", color = LinearColors.TextMuted)
                    }
                }
            } else null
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
                LinearGlassHeader(title = "相册") {
                    LinearIconButton(onClick = { isGridView = !isGridView }) {
                        Icon(
                            imageVector = if (isGridView) Icons.AutoMirrored.Rounded.FormatListBulleted else Icons.Rounded.GridView,
                            contentDescription = if (isGridView) "切换列表视图" else "切换网格视图",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    LinearIconButton(onClick = onRefresh) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "刷新",
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            },
            bottomBar = {
                LinearBottomNavBar(
                    selectedTab = LinearBottomNavTab.ALBUMS,
                    onSelectHome = onOpenHome,
                    onSelectAlbums = {},
                    onSelectMore = onOpenMore
                )
            }
        ) { padding ->
            if (state.isLoading && state.albums.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = LinearColors.Accent)
                }
            } else {
                val configuredCount = state.albums.count { it.id in state.configuredSyncAlbumIds }
                val pendingSyncCount = state.albums.count { album ->
                    val info = state.albumSyncInfo[album.id]
                    info != null && info.configured && !info.hasSynced
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item(key = "summary_strip") {
                        AlbumSummaryStrip(
                            totalAlbums = state.albums.size,
                            configuredCount = configuredCount,
                            pendingSyncCount = pendingSyncCount,
                            onClickSyncSettings = onOpenSyncSettings
                        )
                    }

                    if (state.isSyncing) {
                        item(key = "sync_status_card") {
                            AlbumSyncStatusCard(
                                text = state.syncStatusText ?: state.selectedSyncAlbum?.name ?: "正在准备同步",
                                progress = state.syncProgress,
                                canCancel = state.syncProgress?.canCancel == true,
                                onCancel = onCancelSync
                            )
                        }
                    }

                    if (isGridView) {
                        val rows = state.albums.chunked(3)
                        items(rows, key = { row -> row.joinToString("|") { it.id } }) { rowAlbums ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                rowAlbums.forEach { album ->
                                    val info = state.albumSyncInfo[album.id]
                                    val chipState = resolveChipState(
                                        configured = album.id in state.configuredSyncAlbumIds,
                                        info = info
                                    )
                                    AlbumGridTile(
                                        album = album,
                                        chipState = chipState,
                                        syncing = state.syncingAlbumId == album.id,
                                        onOpen = { onOpenAlbum(album) },
                                        onSyncClick = { onOpenSyncChooser(album) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat(3 - rowAlbums.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    } else if (state.albums.isNotEmpty()) {
                        item(key = "album_grouped_list") {
                            LinearGroupedCard {
                                state.albums.forEachIndexed { index, album ->
                                    val info = state.albumSyncInfo[album.id]
                                    val configured = album.id in state.configuredSyncAlbumIds
                                    val chipState = resolveChipState(configured = configured, info = info)
                                    AlbumListRow(
                                        album = album,
                                        subtitle = info?.subtitle ?: formatAlbumSubtitle(album),
                                        chipState = chipState,
                                        syncing = state.syncingAlbumId == album.id,
                                        onOpen = { onOpenAlbum(album) },
                                        onSyncClick = { onOpenSyncChooser(album) }
                                    )
                                    if (index < state.albums.lastIndex) {
                                        HorizontalDivider(thickness = 1.dp, color = LinearColors.Divider)
                                    }
                                }
                            }
                        }
                    }

                    item(key = "sync_settings_footer") {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(onClick = onOpenSyncSettings),
                            shape = RoundedCornerShape(14.dp),
                            color = LinearColors.CardBg,
                            border = BorderStroke(1.dp, LinearColors.CardBorder)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Tune,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = LinearColors.Accent
                                )
                                Text(
                                    text = "配置同步账号和相册位置",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = LinearColors.TextMain,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "设置 →",
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = LinearColors.Accent
                                )
                            }
                        }
                    }

                    item(key = "bottom_spacer") {
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun AlbumSummaryStrip(
    totalAlbums: Int,
    configuredCount: Int,
    pendingSyncCount: Int,
    onClickSyncSettings: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = 4.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.04f),
                spotColor = Color.Black.copy(alpha = 0.04f)
            )
            .clip(shape)
            .clickable(onClick = onClickSyncSettings),
        shape = shape,
        color = LinearColors.CardBg,
        border = BorderStroke(1.dp, LinearColors.CardBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = buildAnnotatedString {
                    append("共 ")
                    withStyle(
                        SpanStyle(
                            color = LinearColors.TextMain,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace
                        )
                    ) {
                        append(totalAlbums.toString())
                    }
                    append(" 个本地目录")
                },
                fontSize = 12.sp,
                color = LinearColors.TextMuted
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(LinearColors.Accent)
                )
                Text(
                    text = when {
                        pendingSyncCount > 0 -> "$pendingSyncCount 待同步"
                        configuredCount > 0 -> "$configuredCount 已绑定同步"
                        else -> "配置同步"
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = FontFamily.Monospace,
                    color = LinearColors.Accent
                )
            }
        }
    }
}

@Composable
private fun AlbumListRow(
    album: AlbumItem,
    subtitle: String,
    chipState: SyncChipState,
    syncing: Boolean,
    onOpen: () -> Unit,
    onSyncClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .padding(end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            AlbumThumbnail(album = album, size = 36.dp)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = album.name,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = LinearColors.TextMain,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = (-0.2).sp,
                    color = LinearColors.TextPlaceholder,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            LinearCountBadge(count = album.photoCount)
            SyncStatusChip(
                state = chipState,
                syncing = syncing,
                onClick = onSyncClick
            )
        }
    }
}

@Composable
private fun AlbumGridTile(
    album: AlbumItem,
    chipState: SyncChipState,
    syncing: Boolean,
    onOpen: () -> Unit,
    onSyncClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(16.dp)
    Surface(
        modifier = modifier
            .shadow(
                elevation = 5.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.04f),
                spotColor = Color.Black.copy(alpha = 0.05f)
            )
            .clip(shape)
            .clickable(onClick = onOpen),
        shape = shape,
        color = LinearColors.CardBg,
        border = BorderStroke(1.dp, LinearColors.CardBorder)
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(11.dp))
            ) {
                if (album.coverUri != null) {
                    AsyncImage(
                        model = album.coverUri,
                        contentDescription = album.name,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    AlbumInitialFallback(album = album, modifier = Modifier.fillMaxSize())
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                ) {
                    SyncStatusChip(
                        state = chipState,
                        syncing = syncing,
                        onClick = onSyncClick,
                        size = 24.dp
                    )
                }
            }
            Spacer(Modifier.height(7.dp))
            Text(
                text = album.name,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = LinearColors.TextMain,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = formatCount(album.photoCount),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = LinearColors.TextMuted
            )
        }
    }
}

@Composable
private fun AlbumThumbnail(
    album: AlbumItem,
    size: Dp
) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .border(BorderStroke(1.dp, LinearColors.CardBorder), shape),
        contentAlignment = Alignment.Center
    ) {
        if (album.coverUri != null) {
            AsyncImage(
                model = album.coverUri,
                contentDescription = album.name,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            AlbumInitialFallback(album = album, modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun AlbumInitialFallback(
    album: AlbumItem,
    modifier: Modifier = Modifier
) {
    val gradients = remember {
        listOf(
            Color(0xFFFB923C) to Color(0xFFF97316),
            Color(0xFFF59E0B) to Color(0xFFD97706),
            Color(0xFFEF4444) to Color(0xFFDC2626),
            Color(0xFF64748B) to Color(0xFF475569),
            Color(0xFF34D399) to Color(0xFF10B981),
            Color(0xFF38BDF8) to Color(0xFF0284C7),
            Color(0xFFF472B6) to Color(0xFFDB2777),
            Color(0xFF818CF8) to Color(0xFF6366F1)
        )
    }
    val (start, end) = gradients[abs(album.name.hashCode()) % gradients.size]
    val initials = album.name.trim().take(1).uppercase().ifBlank { "A" }

    Box(
        modifier = modifier.background(Brush.linearGradient(listOf(start, end))),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = initials,
            color = Color.White.copy(alpha = 0.92f),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun SyncStatusChip(
    state: SyncChipState,
    syncing: Boolean,
    onClick: () -> Unit,
    size: Dp = 30.dp
) {
    val shape = RoundedCornerShape(9.dp)
    val bgColor = when {
        syncing -> LinearColors.AccentLight
        state == SyncChipState.SYNCED -> LinearColors.SuccessBg
        state == SyncChipState.PENDING -> LinearColors.WarningBg
        else -> LinearColors.IconTileBg
    }
    val borderColor = when {
        syncing -> LinearColors.AccentBorder
        state == SyncChipState.SYNCED -> LinearColors.SuccessBorder
        state == SyncChipState.PENDING -> LinearColors.WarningBorder
        else -> LinearColors.CardBorder
    }
    val iconTint = when {
        syncing -> LinearColors.Accent
        state == SyncChipState.SYNCED -> LinearColors.Success
        state == SyncChipState.PENDING -> LinearColors.Warning
        else -> LinearColors.TextPlaceholder
    }

    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .background(bgColor)
            .border(BorderStroke(1.dp, borderColor), shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (syncing) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 2.dp,
                color = LinearColors.Accent
            )
        } else {
            Icon(
                imageVector = when (state) {
                    SyncChipState.SYNCED -> Icons.Rounded.Check
                    SyncChipState.PENDING -> Icons.Rounded.Sync
                    SyncChipState.IDLE -> Icons.Rounded.ErrorOutline
                },
                contentDescription = when (state) {
                    SyncChipState.SYNCED -> "已同步"
                    SyncChipState.PENDING -> "待同步"
                    SyncChipState.IDLE -> "未配置同步"
                },
                modifier = Modifier.size(15.dp),
                tint = iconTint
            )
        }
    }
}

private fun resolveChipState(configured: Boolean, info: AlbumSyncBadgeInfo?): SyncChipState = when {
    info?.hasSynced == true -> SyncChipState.SYNCED
    configured -> SyncChipState.PENDING
    else -> SyncChipState.IDLE
}

private fun formatAlbumSubtitle(album: AlbumItem): String {
    val path = album.relativePath.trim('/')
    return if (path.isBlank()) "未绑定远程目录" else "/$path"
}

@Composable
private fun AlbumDeletionItemsList(items: List<SyncDeletionItem>) {
    Text("计划回收文件 ${items.size} 个", style = MaterialTheme.typography.titleSmall, color = LinearColors.TextMain)
    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 220.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(
            items = items,
            key = { item -> "${item.ruleId}:${item.side}:${item.sourcePath}" }
        ) { item ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(item.displayName, style = MaterialTheme.typography.bodyMedium, color = LinearColors.TextMain)
                Text(
                    "${albumTrashSideLabel(item.side)} · ${item.targetName} · ${formatBytes(item.size)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = LinearColors.TextMuted
                )
                Text(
                    item.sourcePath,
                    style = MaterialTheme.typography.bodySmall,
                    color = LinearColors.TextPlaceholder
                )
            }
        }
    }
}

private fun albumTrashSideLabel(side: SyncTrashSide): String = when (side) {
    SyncTrashSide.LOCAL_MEDIA -> "手机系统回收站"
    SyncTrashSide.LOCAL_TREE -> "本地目录回收站"
    SyncTrashSide.REMOTE -> "NAS 回收站"
}

@Composable
private fun AlbumConflictChoice(
    item: SyncConflictItem,
    selectedPolicy: SyncConflictPolicy,
    onSelected: (SyncConflictPolicy) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(item.displayName, style = MaterialTheme.typography.titleSmall, color = LinearColors.TextMain)
        Text(selectedPolicy.toDescription(), style = MaterialTheme.typography.bodySmall, color = LinearColors.TextMuted)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SyncConflictPolicy.entries.forEach { policy ->
                FilterChip(
                    selected = selectedPolicy == policy,
                    onClick = { onSelected(policy) },
                    label = { Text(policy.toDisplayLabel()) }
                )
            }
        }
    }
}

@Composable
private fun AlbumSyncStatusCard(
    text: String,
    progress: SyncProgress?,
    canCancel: Boolean,
    onCancel: () -> Unit
) {
    val shape = RoundedCornerShape(16.dp)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = Color.White.copy(alpha = 0.92f),
        border = BorderStroke(1.dp, LinearColors.AccentBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    strokeWidth = 2.5.dp,
                    color = LinearColors.Accent
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = LinearColors.TextMain,
                        maxLines = 2
                    )
                    progress?.currentFileName?.takeIf { it.isNotBlank() }?.let { fileName ->
                        Text(
                            text = fileName,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = LinearColors.TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (canCancel) {
                    TextButton(onClick = onCancel) {
                        Text("取消", color = LinearColors.Danger)
                    }
                }
            }
            progress?.let { state ->
                val fraction = if (state.totalOps > 0) {
                    (state.completedOps.toFloat() / state.totalOps).coerceIn(0f, 1f)
                } else {
                    0f
                }
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(4.dp)),
                    color = LinearColors.Accent,
                    trackColor = LinearColors.AccentLight
                )
                Text(
                    text = buildString {
                        if (state.totalOps > 0) append("操作 ${state.completedOps}/${state.totalOps}")
                        if (state.totalBytes > 0) {
                            if (isNotEmpty()) append(" · ")
                            append("数据 ${formatBytes(state.completedBytes)}/${formatBytes(state.totalBytes)}")
                        }
                    }.ifBlank { "正在准备操作" },
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = LinearColors.TextMuted
                )
            }
        }
    }
}

private fun syncRunText(result: SyncRunResult): String = result.toDisplayText()
