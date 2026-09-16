package com.local.slidebox.ui.screen

import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.data.model.PhotoSourceType
import com.local.slidebox.viewmodel.HomeUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    state: HomeUiState,
    hasPartialPhotoAccess: Boolean,
    onRefresh: () -> Unit,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSort: (PhotoSourceType, String?) -> Unit,
    onOpenAlbums: () -> Unit,
    onOpenMore: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("整理", modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
                actions = { IconButton(onClick = onRefresh) { Icon(Icons.Default.Refresh, contentDescription = "刷新") } }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(selected = true, onClick = {}, icon = { Icon(Icons.Default.Home, null) }, label = { Text("整理") })
                NavigationBarItem(selected = false, onClick = onOpenAlbums, icon = { Icon(Icons.Default.PhotoLibrary, null) }, label = { Text("相册") })
                NavigationBarItem(selected = false, onClick = onOpenMore, icon = { Icon(Icons.Default.MoreHoriz, null) }, label = { Text("更多") })
            }
        }
    ) { padding ->
        when {
            !state.hasPermission -> PermissionContent(
                modifier = Modifier.padding(padding),
                hasPartialPhotoAccess = hasPartialPhotoAccess,
                onRequestPermission = onRequestPermission,
                onOpenSettings = onOpenSettings
            )
            state.isLoading -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item { SectionTitle("未分类区域") }
                item { EntryCard("最近的", state.recentCount, Icons.Default.Image) { onOpenSort(PhotoSourceType.RECENT, null) } }
                item { EntryCard("所有", state.allPhotoCount, Icons.Default.Collections) { onOpenSort(PhotoSourceType.ALL, null) } }
                item { EntryCard("所有未分类", state.uncategorizedCount, Icons.Default.PhotoLibrary) { onOpenSort(PhotoSourceType.UNCATEGORIZED, null) } }
                item {
                    val camera = state.albums.firstOrNull { it.relativePath.equals("DCIM/Camera/", ignoreCase = true) }
                    AlbumCard(
                        album = camera ?: AlbumItem("DCIM/Camera/", "相机", "DCIM/Camera/", state.cameraCount, null),
                        onClick = { onOpenSort(PhotoSourceType.ALBUM, "DCIM/Camera/") }
                    )
                }
                item { SectionTitle("其他相册") }
                items(state.albums.filterNot { it.relativePath.equals("DCIM/Camera/", ignoreCase = true) }, key = { it.id }) { album ->
                    AlbumCard(album = album, onClick = { onOpenSort(PhotoSourceType.ALBUM, album.id) })
                }
                if (state.targetAlbums.isNotEmpty()) {
                    item { SectionTitle("目标相册") }
                    items(state.targetAlbums, key = { "target-${it.id}" }) { album ->
                        AlbumCard(album = album, onClick = { onOpenSort(PhotoSourceType.ALBUM, album.id) })
                    }
                }
                item { Spacer(Modifier.height(12.dp)) }
            }
        }
    }
}

@Composable
private fun PermissionContent(
    modifier: Modifier,
    hasPartialPhotoAccess: Boolean,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            if (hasPartialPhotoAccess) {
                "当前只允许访问部分照片。整理和同步完整相册需要允许访问所有照片。"
            } else {
                "需要照片访问权限才能整理本地图片。"
            },
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(Modifier.height(16.dp))
        TextButton(onClick = onRequestPermission) {
            Text(if (hasPartialPhotoAccess) "允许访问所有照片" else "授权访问照片")
        }
        TextButton(onClick = onOpenSettings) { Text("打开系统设置") }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.bodyMedium
    )
}

@Composable
private fun EntryCard(title: String, count: Int, _icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).clickable(onClick = onClick),
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            CountPill(count)
        }
    }
}

@Composable
fun AlbumCard(album: AlbumItem, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).clickable(onClick = onClick),
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(album.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            CountPill(album.photoCount)
        }
    }
}

@Composable
private fun CountPill(count: Int) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(18.dp)
    ) {
        Text(
            text = count.toString(),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
            style = MaterialTheme.typography.titleSmall
        )
    }
}
