package com.local.slidebox.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.data.sync.SyncRunResult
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
    onConfirmSyncAlbum: () -> Unit,
    onClearSyncPreview: () -> Unit,
    onClearSyncResult: () -> Unit,
    onClearError: () -> Unit
) {
    state.selectedSyncAlbum?.takeIf { state.syncPreview == null }?.let { album ->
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
        AlertDialog(
            onDismissRequest = onClearSyncPreview,
            title = { Text("确认同步") },
            text = {
                Text(
                    "将上传 ${summary.uploads}，下载 ${summary.downloads}，本地进回收站 ${summary.localTrash}，远程进回收站 ${summary.remoteTrash}，冲突 ${summary.conflicts}。" +
                        if (preview.warnings.isNotEmpty()) "\n${preview.warnings.joinToString("\n")}" else ""
                )
            },
            confirmButton = { Button(onClick = onConfirmSyncAlbum) { Text("开始同步") } },
            dismissButton = { TextButton(onClick = onClearSyncPreview) { Text("取消") } }
        )
    }

    state.lastSyncResult?.let { result ->
        AlertDialog(
            onDismissRequest = onClearSyncResult,
            title = { Text("同步结果") },
            text = { Text(syncRunText(result)) },
            confirmButton = { TextButton(onClick = onClearSyncResult) { Text("确定") } }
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
        if (state.isLoading || state.isSyncing) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(state.albums, key = { it.id }) { album ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { AlbumCard(album = album, onClick = { onOpenAlbum(album) }) }
                        IconButton(onClick = { onOpenSyncChooser(album) }, modifier = Modifier.padding(end = 12.dp)) {
                            Icon(Icons.Default.Sync, contentDescription = "同步相册")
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

private fun syncRunText(result: SyncRunResult): String {
    val summary = result.summary
    val base = result.message ?: "同步完成"
    val counts = "上传 ${summary.uploads}，下载 ${summary.downloads}，本地进回收站 ${summary.localTrash}，远程进回收站 ${summary.remoteTrash}，冲突 ${summary.conflicts}。"
    val errors = if (result.errors.isEmpty()) "" else "\n${result.errors.joinToString("\n")}"
    return "$base\n$counts$errors"
}
