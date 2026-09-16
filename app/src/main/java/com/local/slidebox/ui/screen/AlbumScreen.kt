@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.local.slidebox.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SyncProblem
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.data.sync.SyncRunResult
import com.local.slidebox.data.sync.SyncConflictItem
import com.local.slidebox.data.sync.SyncConflictPolicy
import com.local.slidebox.data.sync.SyncDeletionApproval
import com.local.slidebox.data.sync.SyncDeletionItem
import com.local.slidebox.data.sync.SyncProgress
import com.local.slidebox.data.sync.SyncTrashSide
import com.local.slidebox.data.sync.formatBytes
import com.local.slidebox.data.sync.hasBlockingErrors
import com.local.slidebox.data.sync.hasRetryableOperations
import com.local.slidebox.data.sync.isReadyToExecute
import com.local.slidebox.data.sync.toChineseSentence
import com.local.slidebox.data.sync.toDisplayText
import com.local.slidebox.data.sync.toDescription
import com.local.slidebox.data.sync.toDisplayLabel
import com.local.slidebox.viewmodel.AlbumUiState

@OptIn(ExperimentalMaterial3Api::class)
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
    state.selectedSyncAlbum?.takeIf { state.syncPreview == null && !state.isSyncing }?.let { album ->
        AlertDialog(
            onDismissRequest = onDismissSyncChooser,
            title = { Text("同步 ${album.name}") },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.syncAccounts.size > 1) {
                        item {
                            Button(
                                onClick = {
                                    onPreviewSyncAlbum(null)
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("全部账号同步") }
                        }
                    }
                    items(state.syncAccounts, key = { it.id }) { account ->
                        Button(
                            onClick = {
                                onPreviewSyncAlbum(account.id)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("使用 ${account.name}")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onDismissSyncChooser) { Text("取消") } }
        )
    }

    state.syncPreview?.let { preview ->
        val summary = preview.summary
        var deletionConfirmed by remember(preview) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = onClearSyncPreview,
            title = { Text("确认同步") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        buildString {
                            append("将${summary.toChineseSentence()}")
                            if (preview.warnings.isNotEmpty()) append("\n${preview.warnings.joinToString("\n")}")
                            if (preview.errors.isNotEmpty()) append("\n${preview.errors.joinToString("\n")}")
                        },
                        color = if (preview.hasBlockingErrors()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                    )
                    if (preview.conflictItems.isNotEmpty()) {
                        Text("逐文件冲突处理", style = MaterialTheme.typography.titleSmall)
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
                                onCheckedChange = { deletionConfirmed = it }
                            )
                            Text("我已检查这 ${preview.deletionGuard.deleteCount} 个回收操作，确认继续")
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !preview.hasBlockingErrors() &&
                        (!preview.deletionGuard.requiresConfirmation || deletionConfirmed),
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
            dismissButton = { TextButton(onClick = onClearSyncPreview) { Text("取消") } }
        )
    }

    state.lastSyncResult?.let { result ->
        AlertDialog(
            onDismissRequest = onClearSyncResult,
            title = { Text(if (result.deletionGuard.requiresConfirmation) "同步已暂停" else "同步结果") },
            text = { Text(syncRunText(result)) },
            confirmButton = { TextButton(onClick = onClearSyncResult) { Text("确定") } },
            dismissButton = {
                if (result.hasRetryableOperations()) {
                    TextButton(onClick = onPrepareRetryPlan) {
                        Text(if (result.retryPlan?.isReadyToExecute() == true) "执行重试" else "检查重试")
                    }
                }
            }
        )
    }

    state.error?.let { error ->
        val needsSyncSettings = error.contains("同步配置") || error.contains("同步模块")
        AlertDialog(
            onDismissRequest = onClearError,
            title = { Text(if (needsSyncSettings) "需要配置同步" else "操作失败") },
            text = { Text(error) },
            confirmButton = {
                Button(
                    onClick = {
                        onClearError()
                        if (needsSyncSettings) onOpenSyncSettings()
                    }
                ) { Text(if (needsSyncSettings) "去配置" else "确定") }
            },
            dismissButton = if (needsSyncSettings) {
                { TextButton(onClick = onClearError) { Text("取消") } }
            } else null
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("相册") },
                actions = { IconButton(onClick = onRefresh) { Icon(Icons.Default.Refresh, contentDescription = "刷新") } }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(selected = false, onClick = onOpenHome, icon = { Icon(Icons.Default.Home, null) }, label = { Text("整理") })
                NavigationBarItem(selected = true, onClick = {}, icon = { Icon(Icons.Default.PhotoLibrary, null) }, label = { Text("相册") })
                NavigationBarItem(selected = false, onClick = onOpenMore, icon = { Icon(Icons.Default.MoreHoriz, null) }, label = { Text("更多") })
            }
        }
    ) { padding ->
        if (state.isLoading) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (state.isSyncing) {
                    item {
                        AlbumSyncStatusCard(
                            text = state.syncStatusText ?: state.selectedSyncAlbum?.name ?: "正在准备同步",
                            progress = state.syncProgress,
                            canCancel = state.syncProgress?.canCancel == true,
                            onCancel = onCancelSync
                        )
                    }
                }
                items(state.albums, key = { it.id }) { album ->
                    val configured = state.configuredSyncAlbumIds.contains(album.id)
                    val syncing = state.syncingAlbumId == album.id
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { AlbumCard(album = album, onClick = { onOpenAlbum(album) }) }
                        IconButton(
                            onClick = { onOpenSyncChooser(album) },
                            modifier = Modifier.padding(end = 12.dp)
                        ) {
                            if (syncing) {
                                CircularProgressIndicator(modifier = Modifier.size(22.dp))
                            } else {
                                Icon(
                                    if (configured) Icons.Default.Sync else Icons.Default.SyncProblem,
                                    contentDescription = if (configured) "同步相册" else "配置同步",
                                    tint = if (configured) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.56f)
                                )
                            }
                        }
                    }
                }
                item {
                    TextButton(onClick = onOpenSyncSettings, modifier = Modifier.padding(horizontal = 16.dp)) {
                        Text("配置同步账号和相册位置")
                    }
                }
            }
        }
    }
}

@Composable
private fun AlbumDeletionItemsList(items: List<SyncDeletionItem>) {
    Text("计划回收文件 ${items.size} 个", style = MaterialTheme.typography.titleSmall)
    LazyColumn(
        modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(
            items = items,
            key = { item -> "${item.ruleId}:${item.side}:${item.sourcePath}" }
        ) { item ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(item.displayName, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "${albumTrashSideLabel(item.side)} · ${item.targetName} · ${formatBytes(item.size)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                )
                Text(
                    item.sourcePath,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f)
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
        Text(item.displayName, style = MaterialTheme.typography.titleSmall)
        Text(selectedPolicy.toDescription(), style = MaterialTheme.typography.bodySmall)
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
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator()
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(text, style = MaterialTheme.typography.titleSmall, maxLines = 2)
                    progress?.currentFileName?.takeIf { it.isNotBlank() }?.let { fileName ->
                        Text(fileName, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    }
                }
                if (canCancel) {
                    TextButton(onClick = onCancel) { Text("取消") }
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
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    buildString {
                        if (state.totalOps > 0) append("操作 ${state.completedOps}/${state.totalOps}")
                        if (state.totalBytes > 0) {
                            if (isNotEmpty()) append(" · ")
                            append("数据 ${formatBytes(state.completedBytes)}/${formatBytes(state.totalBytes)}")
                        }
                    }.ifBlank { "正在准备操作" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
                )
            }
        }
    }
}

private fun syncRunText(result: SyncRunResult): String {
    return result.toDisplayText()
}
